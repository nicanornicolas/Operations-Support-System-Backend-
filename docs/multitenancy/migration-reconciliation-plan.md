# Migration Reconciliation Plan: `foreign migrations` + tenancy R0/R1

Status: 2026-09-28 · Related: `production-database-plan.md`, `multitenancy1.5review.md`

## 1. What we found

Nine migrations in `foreign migrations/` (Brian, 26–27 Sep) belong to code that is **already on
`dev`** (TV payment safety, vouchers, equipment, IP pools, runtime fixes; e.g. commits `14bdf00`,
`d80f12a`, `4d14922`, `a369684`). The SQL files never reached git because `.gitignore` drops `*.sql`.
The `multitenancy` branch is **57 commits behind `dev`** and has nothing `dev` lacks.

State of each migration in the production copy (`ibsdb_prodcopy_20260926`):

| Version | Purpose | In prod copy? | Tenancy impact |
|---|---|---|---|
| 2026092601 | `invoices.company_id/customer_idxno`; `pppoe_payments.account_id` bigint → uuid (old kept as `account_id_legacy_bigint`) | No | `invoices` joins the company_id backfill. `pppoe_payments.account_id` is NULL on all 10 rows, so they cannot inherit a tenant from the account and go to quarantine or another path |
| 2026092602 | `radacct` gigawords columns | **Yes** (no-op) | none |
| 2026092610 | TV payment safety columns on `trigger_payments` | Partly (1 of 9 columns + unique index) | none |
| 2026092611 | `api_idempotency_cache` made reproducible, `body_hash` | Table yes, column no | Class P (per-principal cache; never tenant-scoped) |
| 2026092612 | `orphaned_mpesa_callbacks` evidence columns | No | Class P: the "unrouted gateway events" table of blueprint 5.2 |
| 2026092620 | voucher batch linkage; new `voucher_idempotency_keys (company_id NOT NULL)` | No | New class-T table, added to M3 |
| 2026092630 | `asset_item`, `asset_item_history` (reproduces hand-built tables) | **Yes** (0 rows) | Class T (`company_id`); `asset_tag`/`serial_number` global uniques stay global (physical hardware identity) |
| 2026092631 | asset data quality + case-insensitive uniques | No (0 rows, no collisions) | none; references `db/audit/pre_deploy_audit.sql`, which is in no repo, but there are no rows to audit |
| 2026092632 | `network_ip_pool.company_id` | No | Class T. All 3 pools (`hs-pool-magunas`, `pppoe-pool-residential`, `wireguard-tunnel-pool`) have no device and no company, so they go to quarantine for a human decision |

**Version collision (fixed):** the tenancy R0 migrations had used `V2026092601`/`V2026092602`. They
are renumbered to `V2026092801__r0_app_schema_and_grants.sql` and
`V2026092802__r0_retire_legacy_companies_and_unused_packages.sql`. All tenancy migrations from now on
use `V202609280x`+ and are checked against `foreign migrations/` and every developer's folder before
merging.

## 2. Action plan (in order)

| # | Action | Who | Done when |
|---|---|---|---|
| 1 | Confirm with Brian: (a) are these nine the complete set of unshared migrations; (b) which environments (his dev, staging, **real production**) already ran them; (c) share `pre_deploy_audit.sql` | Nicanor + Brian | Written answer; list of any further files |
| 2 | Stop the local `ibs-api` (or run it only with `dev,prodcopy`) so the production copy never drives real routers | Nicanor | `docker ps` shows it stopped or restarted with the safe profile |
| 3 | Bring `multitenancy` up to `dev` (fast-forward: no divergence, 0 commits ahead) and re-apply the uncommitted local changes (`SchedulingConfig`, `IbsApiApplication`, `application-prodcopy.properties`) | Claude, after approval | `git rev-list --count multitenancy..dev` = 0; build compiles |
| 4 | Move the nine files into `src/main/resources/db/migration/`; keep `foreign migrations/` only as an inbox, emptied after each move | Claude | Folder empty; all nine versions present once |
| 5 | Rehearse on `ibsdb_rehearsal`: apply the nine foreign migrations in version order, then `V2026092502` (quarantine), `V2026092801`, `V2026092802`, by hand with `psql -v ON_ERROR_STOP=1` (Flyway stays off until step 7) | Claude | Every file applies cleanly twice (idempotency proven); log saved |
| 6 | Boot the app on the `dev` code with `SPRING_PROFILES_ACTIVE=dev,prodcopy` against `ibsdb_rehearsal`; hit the dashboards named in 2026092601 (`/subscribers/hub`, `/dashboard/admin`, `/analytics/unified`, operations cockpit) | Claude + Nicanor | No schema errors in logs; pages load |
| 7 | Flyway baseline on the rehearsal copy: prove parity (production plan Phase 0 step 4), rename `flyway_schema_history` → `flyway_schema_history_legacy`, baseline at the highest verified version, then enable Flyway and confirm `flyway info` shows nothing pending or failed | Claude | Clean `flyway info` on `ibsdb_rehearsal` |
| 8 | Apply the same steps 5–7 to staging, then real production, in a maintenance window, with a `pg_dump` taken first | Nicanor (ops) | Same clean result per environment |
| 9 | Start tenancy R1 on `ibsdb_rehearsal`: M1 helpers, M2 config (+ `platform_audit_log`, company `slug`), M3 nullable `tenant_id`, including the new tables `voucher_idempotency_keys`, `asset_item`, `network_ip_pool`, `invoices` | Claude | M3 applied; inventory updated |
| 10 | Backfill + quarantine rehearsal until M5 is zero, then M6 constraints; quarantine list reviewed by the owner (includes 64 payments, 46 postings, 10 PPPoE payments, 3 IP pools, 5 company admins, MWAIMA location) | Claude + owner | Quarantine has no OPEN rows |

Steps 1 and 2 need nothing from anyone else and should happen today. Step 8 must not run before
step 1(b) is answered: if real production already ran some of these, its baseline version differs.

### Progress (2026-09-28)

- Step 1: answered — all nine were run by hand on **real production** on 2026-09-28 (so production is
  ahead of the 2026-09-26 backup); `pre_deploy_audit.sql` received and moved to `db/audit/`.
- Step 2: local `ibs-api` stopped. Safe start: `scripts/dev/run-prodcopy.sh`.
- Step 3: `multitenancy` fast-forwarded to `dev` (`35dd643`).
- Step 4: nine files moved to `db/migration/`; no duplicate versions.
- Step 5: on `ibsdb_rehearsal`, `V2026092503`, the nine, `V2026092701` (missed in the first list),
  `V2026092502`, `V2026092801`, `V2026092802` each applied cleanly twice. `V2026092502` was made
  idempotent (`CREATE TABLE IF NOT EXISTS`). Pre-deploy audit: 0 equipment collisions, 3 unowned IP pools.
- Step 6: `dev` code boots on the rehearsal copy (scheduling off, no scheduler thread activity).
  Entity-vs-schema comparison (Hibernate-generated model vs rehearsal) found gaps that **real
  production also has**:

| Gap | Rows | Effect | Proposed fix |
|---|---|---|---|
| `refunds` table missing (`V43` exists on disk, never applied) | – | refund endpoints fail | apply `V43` (after reading it for idempotency) |
| `invoices` is a legacy shape (`idxno` PK, `package_id bigint`); entity expects `id uuid`, `customer_id`, `subscription_id`, `payment_reference`, `created_by_username`, `package_id uuid` | 0 | any invoice write fails | new migration reshaping the empty table to the entity (owner/Brian sign-off) |
| `pppoe_packages.max_devices` missing | 0 after cleanup | package create fails — blocks the "new PPPoE package works end-to-end" requirement | `ADD COLUMN IF NOT EXISTS max_devices int NOT NULL DEFAULT 1` |
| `pppoe_accounts.station_id` is varchar, entity `Long` | 1 | reading that account fails | fold into the station-code/`stations.idxno` cleanup (R1) |
| timestamptz vs timestamp, numeric vs double on ~15 columns | – | works at runtime; blocks `ddl-auto=validate` | decide one convention before enabling validation |

- `V2026092701` confirmed run on real production. Production has 96 tables (= the 2026-09-26
  backup's 95 + `voucher_idempotency_keys`).
- **Fix written: `V2026092803__fix_entity_schema_gaps.sql`** — `refunds` (V43's definition),
  `invoices` rebuilt to V63's shape only while empty (raises if it has rows), `pppoe_packages.max_devices`,
  `pppoe_accounts.station_id` → bigint (raises on non-numeric values instead of V54's silent NULL).
  Applied twice on `ibsdb_rehearsal`; the entity-vs-schema comparison now shows **no missing table or
  column**. Production goes from 96 to 97 tables (+`refunds`). Remaining differences are type flavours
  only (timestamptz vs timestamp, numeric vs double, text vs varchar) and work at runtime.
- Pattern to remember: `V43` and `V54` exist on disk but never ran on production. Step 7's parity proof
  must check every on-disk migration, not only the recent ones.

### Step 7 result (2026-09-28): the on-disk migrations cannot build a database

Flyway on an empty database stops at the 8th file, `V7__add_company_id_columns.sql`:
`relation "hotspot_session" does not exist`. The core tables were built by hand and no migration
creates them. Replaying history is therefore impossible; the schema needs a **new baseline**.

Proven in scratch (nothing in the repo moved yet):
- `prod_mirror` = 26 Sep backup + exactly the migrations run on production since → 97 tables, same as production.
- `V2026092900__baseline_production_schema.sql` = `pg_dump --schema-only` of `prod_mirror`
  (96 tables, 1 view, 3 enums, 1 trigger function, `pgcrypto`, `pg_trgm`; session `search_path` reset removed).
  Rebuilding from it reproduces production exactly (only difference: PostgreSQL's printing of one equivalent CHECK).
- Flyway with `baseline-on-migrate=true`, `baseline-version=2026092900`, `out-of-order=false`,
  `validate-on-migrate=true`:
  - empty database → runs the baseline, then R0 (renumbered `V2026092901..03`) → 98 tables;
  - production copy with its old history renamed → "Successfully baselined 2026092900", runs only R0.
  - Both end states are identical.

**Switch done 2026-09-28 (approved).** Migrations ≤ `V2026092803` moved to `db/migration-archive/`
(95 files, kept, not run). `db/migration/` now holds `V2026092900` baseline, `V2026092901..03` (R0,
renumbered) and `V2026092904__reference_data.sql` (roles incl. `03`, menus, permissions, chart of
accounts, sys parameters, regions, app settings; `ON CONFLICT DO NOTHING`; no `apiuser` rows).
Config: `baseline-version=2026092900`, `baseline-on-migrate=true`, `validate-on-migrate=true`,
`out-of-order=false`; `repair-on-migrate` removed. Verified end to end with the repo's own config on an
empty database (5 migrations applied), a production copy and `ibsdb_rehearsal` (baselined + 4 applied).

**Production switch completed 2026-09-29 19:03** (PR #175): baselined at 2026092900, 2026092901–04 applied, legacy companies removed. Incident: the first start crash-looped for ~25 min because the two history indexes had not been renamed; fixed by renaming them.

**Production deploy order — must not be changed:**
1. Commit with the migration files force-added (they are gitignored):
   `git add -f src/main/resources/db/migration/*.sql src/main/resources/db/migration-archive/*.sql src/main/resources/db/audit/*.sql`
   Check the CI-built jar contains `db/migration/V2026092900..04` before deploying.
2. On the production server, remove or update any `SPRING_FLYWAY_*` environment overrides
   (the local `.env` sets `OUT_OF_ORDER=true`, `VALIDATE_ON_MIGRATE=false`, `REPAIR_ON_MIGRATE=true`).
3. `pg_dump` production.
4. pgAdmin, production: rename the history table and its two indexes (statements below).
5. Deploy. Expect in the log: `Successfully baselined schema with version: 2026092900`, then 4 migrations applied.
If the deploy happens before step 4, the app refuses to start (validation finds recorded migrations it
no longer has): downtime, no damage. Do step 4, then restart.

Proposed switch (as approved):
1. Move every migration ≤ `V2026092803` to `src/main/resources/db/migration-archive/` (kept, not run).
2. Add the baseline file; renumber R0 to `V2026092901..03`; all future migrations > `2026092903`.
3. Config: `spring.flyway.baseline-version=2026092900`, `baseline-on-migrate=true`, `out-of-order=false`,
   `validate-on-migrate=true`, drop `repair-on-migrate`.
4. Production (pgAdmin, in a window, after `pg_dump`):
   `ALTER TABLE flyway_schema_history RENAME TO flyway_schema_history_legacy;`
   `ALTER INDEX flyway_schema_history_pk RENAME TO flyway_schema_history_legacy_pk;`
   `ALTER INDEX flyway_schema_history_s_idx RENAME TO flyway_schema_history_legacy_s_idx;`
   then deploy with Flyway enabled; it baselines and applies R0.
5. Follow-up: a reference-data migration (roles, menus, permissions, chart of accounts, sys parameters)
   so an empty database is usable, not only structurally correct.

## 3. Rules that prevent this happening again

- One migration folder: `src/main/resources/db/migration/`. Nothing is applied by hand to a shared
  database any more; hand-applied changes are how the history drifted.
- Before merging a migration, check its version is unused in every open branch and in
  `foreign migrations/`.
- Until the `.gitignore` fix (backlog §7 "To-Do (database)") lands, migration files are shared
  through this inbox folder and announced in the PR description with their versions.
- Every migration stays idempotent and self-guarding, as all nine foreign ones already are.
