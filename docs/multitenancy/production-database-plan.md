# Clean Production Database Plan

Status: DRAFT 2026-09-26 · Owner: platform team · Related: `multitenancy1.5review.md` (blueprint v1.5)

## 1. Why a new database, and the one rule

The current database (`ibsdb`, PostgreSQL 16) is **staging**. It was partly built by Hibernate
(`ddl-auto`) before Flyway was authoritative, it contains tables no code in this repo creates,
test payments, dummy companies and rows with no company. Production must not inherit any of that.

**Rule: production is built from migrations plus curated data, never from a staging dump.**
If production can only be reproduced by copying staging, it cannot be rebuilt after a disaster
and every staging defect ships with it.

## 2. What staging taught us (audit of 2026-09-26)

| Finding | Consequence for production |
|---|---|
| ~22 tables exist that no entity, raw SQL or migration in this repo creates (`hotspot_new_sessions`, `ledger_entries`, `mikrotik_routers`, `payments`, `sessions`, `vouchers`, `notification_*`, …); most never appear in git history | Flyway alone does not reproduce staging. Each table needs a decision in the legacy register (Phase 1) before production is built |
| Dev profile runs with `spring.flyway.enabled=false`; a comment notes V17 fails on the pre-built schema | Nobody has proven that `flyway migrate` builds the schema from empty. Phase 0 proves it |
| `COMPANY-001` (legacy alias) and `CMPNSNSN` (dummy) companies | Removed by `V2026092903`; never created in production |
| Only `CMP-BDK-001` and `CMP-ADR-001` are active; BeeSmart inactive with no payment account | Production seeds the active tenants; BeeSmart is decided explicitly (§7) |
| 64 `trigger_payments` and 46 `account_postings` with no company (incl. 25 paid-but-not-provisioned, 1 KES tests 12–15 Sep) | Resolved or quarantined on staging first. **Nothing with an unresolved tenant is copied** |
| 7 `network_routers` rows named `UNREGISTERED` (10.50.50.x, 192.168.1.1) with no station/company; location `MWAIMA` has no company although its routers are Adrinold | Hierarchy is repaired on staging (or re-entered) before copy |
| Lowercase `bdk` company values in `users`/`subscribers` | Mapped to `CMP-BDK-001` in the backfill alias map |
| Only 5 of 87 migration files are in git (`.gitignore` excludes `*.sql` and `db/migration/`) | Migrations exist only on individual machines; recovered and committed in Phase 0 step 0 |
| App connects as the table owner (`ibsuser`); no tenancy roles | Production uses `ibs_app` / `ibs_migrator` / `ibs_owner` from day one |

### Local rehearsal environment (2026-09-27)

Production backup of 2026-09-26 restored in the `ibs-postgres` container (port 5433):

| Database | Purpose |
|---|---|
| `ibsdb` | original restore; the running `ibs-api` container points here |
| `ibsdb_prodcopy_20260926` | untouched reference copy; never connect the app to it |
| `ibsdb_rehearsal` | working copy for R1 rehearsals; drop and recreate from the reference copy at will |

Run the app against it with `SPRING_PROFILES_ACTIVE=dev,prodcopy`
(`application-prodcopy.properties`): no Flyway, no `@Scheduled` jobs (`ibs.scheduling.enabled=false`),
no company seeding, no env-credential payments, WireGuard mocked.

## 3. Target end state

- Schema built by Flyway from an empty database, as `ibs_migrator`, with
  `outOfOrder=false`, `validateOnMigrate=true`, no `repair-on-migrate`, `baselineOnMigrate=false`.
- All objects owned by `ibs_owner`; the application connects as `ibs_app` (NOSUPERUSER, NOBYPASSRLS);
  FreeRADIUS as `ibs_radius`. `RlsEffectivenessVerifier` reports a non-privileged role.
- **Born at the post-R1 schema**: every tenant-owned table already has `tenant_id uuid NOT NULL`,
  composite FKs and per-tenant uniques. The data copy writes `tenant_id` directly, so production
  never runs a backfill and never has a quarantine.
- Fresh secrets (JWT, AES payment-credential key, RADIUS per-router secrets, Daraja credentials).
- PITR backups enabled before the first real payment.

### Timing

Cut over at the **end of R1 / start of R2**. By then staging has done the hard work (backfill,
quarantine resolution, constraint validation), and production starts with the tenant key enforced.
Building production earlier means running the backfill twice; later means running R2+ against
the dirty database longer.

## 4. Phases

### Phase 0 — Prove the migrations build the schema (no production yet)

**Status 2026-09-28: done differently than planned.** The historical migrations cannot build a
database (Flyway fails at V7: `hotspot_session` was never created by a migration). They are archived
and replaced by `V2026092900__baseline_production_schema.sql` (production schema, verified by full
`pg_dump` diff) plus `V2026092904__reference_data.sql`. An empty database now builds with Flyway alone.
Details and the production switch order: `migration-reconciliation-plan.md`. The steps below remain
as the record of the original approach.

0. **Put the migrations under version control.** `.gitignore` ignores `*.sql`, `**/db/migration/`,
   `docs/`, `**/*.md` and `**/*Test.java`; on 2026-09-26 only 5 of 87 migration files and 1 of 41
   test classes were tracked. Production cannot be built from a repository that does not contain
   its migrations. Fix the ignore rules, collect the migration folders from every developer machine
   and the staging deploy artifact, reconcile them against staging's `flyway_schema_history`
   (version + checksum), and commit the reconciled set.
1. Start an empty PostgreSQL 16 (same minor version as staging) in Docker.
2. Run `r0_create_roles.sql`, then `flyway migrate` as `ibs_migrator` with the production settings above.
3. Record every failing migration. Fix with **new forward migrations or guards**, never by
   editing an applied migration (staging has already applied them and checksums would break).
4. Diff the rebuilt schema against staging:
   ```bash
   pg_dump --schema-only --no-owner --no-privileges "$STAGING_URL"  > staging.sql
   pg_dump --schema-only --no-owner --no-privileges "$REBUILT_URL"  > rebuilt.sql
   # or: migra "$REBUILT_URL" "$STAGING_URL"   (lists the DDL that turns rebuilt into staging)
   ```
5. **Existing databases have a foreign Flyway history.** The production backup (restored locally
   2026-09-27) records only `V1..V8` from a different migration lineage (applied twice, March and
   July) plus two July versions; this repo's later migrations were applied by hand and are not
   recorded (e.g. `trigger_payments.station_code` exists, `_tenant_quarantine` does not). Enabling
   Flyway there would try to re-run ~80 migrations. For existing databases (staging, the current
   production until cutover): prove schema parity with step 4, rename the table to
   `flyway_schema_history_legacy`, and `flyway baseline` at the highest repo version whose effects
   are verified present; later versions then apply normally. The new production is built from empty.
6. Every difference is either (a) a missing migration to add, (b) staging drift to correct on
   staging with a migration, or (c) a legacy table handled in Phase 1.

Exit: rebuilt schema == staging schema, except the entries the legacy register marks excluded.

### Phase 1 — Legacy table register (owner decision: keep until confirmed)

1. Run `scripts/db/audit_legacy_tables.sql` on staging; save the output.
2. Observe for 7–14 days including a month-end, re-run, diff the counters.
3. Ask every team with DB access (frontend/Next.js, any older service or scripts, n8n/automation,
   Brian's/Alex's forks) whether they read or write each table.
4. Record per table in `docs/multitenancy/legacy-table-register.md`:

   | table | owner / consumer | evidence (reads/writes in window) | decision | tenancy class |
   |---|---|---|---|---|
   | e.g. `hotspot_new_sessions` | ? | 0 / 0 | KEEP-FUTURE / KEEP-ACTIVE / ARCHIVE | T / G / P |

5. For every KEEP table: write a real `CREATE TABLE IF NOT EXISTS` migration from the staging DDL
   (so production gets it from Flyway), and classify it. A kept table holding company data is class
   **T** and follows the full tenant pattern; it is not exempt because it is old.
6. ARCHIVE tables are exported to a dated archive (`pg_dump -t`) and not created in production.
   Nothing is dropped from staging without the owner's sign-off.

### Phase 2 — Roles, ownership, configuration

1. Provision the production cluster (managed or self-hosted) with PITR and encrypted backups.
2. Run `scripts/db/r0_create_roles.sql` as superuser with new passwords from the secret store.
3. `spring.datasource.*` → `ibs_app`; `spring.flyway.user/password` → `ibs_migrator`.
4. Production profile: `spring.flyway.out-of-order=false`, `validate-on-migrate=true`,
   remove `repair-on-migrate`, `mpesa.legacy-env-fallback.enabled=false`,
   `mpesa.seed-companies-on-startup=false` (tenants are provisioned, not seeded).
5. Generate new JWT secret and AES key. Payment credentials are **re-entered** through the
   payment-accounts API under the new key, never copied as ciphertext.
6. Network: allow the DB port only from the app hosts and the FreeRADIUS host.

### Phase 3 — Reference data (global, class G)

Seeded by migration or a reviewed seed script, not copied blindly:
`regions`, `roles`, permission catalog, `menu_items`, `role_menu_permissions`, `chart_of_accounts`,
`sys_parameters`, `app_settings`, `notification_providers` (without secrets), RADIUS group tables
(`radgroupcheck`, `radgroupreply`) if used. Each is diffed against staging and the differences reviewed.

### Phase 4 — Tenant data (curated copy)

Pre-condition: on staging, R1 is complete — M5 audits are zero and `_tenant_quarantine` has no OPEN rows.

| Category | Tables | Carry over? |
|---|---|---|
| Tenants | `companies` (Bedak, Adrinold; BeeSmart per §7), `tenant_settings` | Yes, same UUIDs |
| Network hierarchy | `locations`, `stations`, `network_routers`, `network_device`, `nas` | Yes, after repair; `UNREGISTERED` discovery rows are **not** copied (rediscovered) |
| Customers & staff | `customers`, `users`, `subscribers`, `customer_devices` | Yes; staff with no tenant go to platform users per the users decision |
| Products | `net_packages`, `pppoe_packages` | Yes (tenant-owned) |
| Service state | `pppoe_accounts`, `pppoe_subscriptions`, active `hotspot_session`, `service_entitlements` | Active and future-dated only |
| RADIUS | `radcheck`, `radreply`, `radusergroup` | **Regenerated** from the service state by the app, not copied; `radacct`/`radpostauth` start empty (staging kept as archive) |
| Payments & ledger | `trigger_payments`, `pppoe_payments`, `payment_intents`, `service_orders`, `account_postings`, `invoices`, `expenses` | Finance decision D-P1 (§7) |
| Investors | `investor_agreements`, `revenue_share_rules`, `router_ownership_history` | Yes, after the section 14 model is in place |
| Logs | `audit_log`, `platform_audit_log`, `router_health_snapshots`, `mpesa_transaction_status_audit` | No; archived with staging |

Mechanism: one export script per table with an explicit column list
(`\copy (SELECT … ) TO 'x.csv'`), imported as `ibs_migrator` in FK order
(companies → locations → stations → routers → devices → customers → …), each file row-counted
on both sides. Sequences are reset with `setval(max(id))` after import.

### Phase 5 — Verification before any traffic

1. Row counts per table and per tenant: staging (filtered) = production.
2. M5 audit queries: zero NULL `tenant_id`, zero parent/child mismatches.
3. Per-tenant trial balance in production = the finance-approved figure from staging (§7).
4. `RlsEffectivenessVerifier` clean; app role is not privileged.
5. Golden flows per active tenant, on production with test numbers: hotspot STK payment → RADIUS
   → internet; PPPoE package create → subscribe → **connect** (owner requirement); voucher;
   M-Pesa callback idempotency; SYSADMIN context switch.
6. T-16 migration rehearsal passes on a copy of the production build.

### Phase 6 — Cutover runbook

1. Announce a window (low traffic, not month-end). Rehearse the full runbook once on a throwaway
   cluster first; record timings.
2. Freeze: stop app writes on staging (maintenance mode), let in-flight STK callbacks drain
   (≥ 5 minutes), stop FreeRADIUS accounting writes.
3. Final delta export of rows created since the rehearsal snapshot; import; re-verify counts.
4. Point the app and FreeRADIUS datasources at production; start; watch logs for
   `LEGACY_ENV_FALLBACK_USED`, RLS denials, unbound transactions, callback errors.
5. Smoke-test one real payment per tenant.
6. **Rollback:** staging is kept intact and read-only for 14 days. If a blocking defect appears,
   switch datasources back; payments taken in production during that window are replayed into
   staging from `payment_gateway_events` (documented replay script prepared in advance).

### Phase 7 — After cutover

- Staging is rebuilt from production (anonymized) so the two never drift again.
- Staging's database is archived (`pg_dump -Fc`) for the retention period before being dropped.

## 5. Decisions needed

| ID | Question | Recommendation |
|---|---|---|
| D-P1 | Financial history in production: full history, or opening balances per tenant at cutover? | Carry real, reconciled payments (receipt present in the M-Pesa statement); exclude never-paid/failed/test rows; post one opening-balance entry per tenant signed off by finance. Staging archive keeps the full raw history |
| D-P2 | BeeSmart (inactive, no payment account): provision in production now or later? | Provision it later through `TenantProvisioningService` — it is the first real test of "new company = data operation" |
| D-P3 | Managed PostgreSQL or self-hosted? | Either; must support PITR, PG ≥ 15, and roles without superuser for the app |
| D-P4 | The 25 paid-but-not-provisioned payments | Resolve on staging before cutover (provision or refund); never carry an open customer-money problem into a fresh database |

## 6. Checklist

- [ ] Phase 0: empty-database Flyway build passes; schema diff reviewed
- [ ] Phase 1: legacy register complete, owner sign-off, KEEP tables have migrations
- [ ] Phase 2: roles, ownership, config, secrets, backups
- [ ] Phase 3: reference data reviewed and seeded
- [ ] R1 complete on staging (quarantine empty, M5 zero)
- [ ] Phase 4: curated copy, row counts match
- [ ] Phase 5: verification and golden flows green
- [ ] Phase 6: rehearsal done, cutover done, rollback window open
- [ ] Phase 7: staging rebuilt from production, archive stored
