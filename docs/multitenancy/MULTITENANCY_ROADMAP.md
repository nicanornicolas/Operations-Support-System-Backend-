# IBS Multi-Tenancy Roadmap

**Audience:** development team, operations, finance, stakeholders · **Updated:** 2026-09-29 · **Owner:** Nicanor
**Detail lives in:** `multitenancy1.5review.md` (blueprint v1.5), `docs/multitenancy/production-database-plan.md`,
`docs/multitenancy/migration-reconciliation-plan.md`

---

## 1. The target

IBS serves several ISPs ("companies", the **tenants**) from one system. The work makes that safe and repeatable:

1. **A company can never see or change another company's data**, enforced three times over: database constraints, database row security (RLS), and the application.
2. **Adding a company is a data operation**: a SYSADMIN fills in a form; no code change, no deploy.
3. **Each company has its own books** (ledger, periods, numbering) and **revenue is tracked per payment per router**.
4. **SYSADMIN** sees every company from one dashboard and switches between them instantly (audited).
5. **Investors** see everything that concerns the routers they own: revenue, their agreements, charges, statements and payables, router status and outages. Nothing about other investors, customers' personal data or unrelated company finances.
6. **Every subscriber and end device** (hotspot client, PPPoE router/CPE) is visible on the dashboards and manageable by SYSADMIN, company admin or staff, as each role allows.

Current companies: **Bedak** (`CMP-BDK-001`) and **Adrinold** (`CMP-ADR-001`) active; **BeeSmart** (`CMP-BSM-001`) inactive.

## 2. Why now

A payment was credited to the wrong company. Root causes: companies identified by free-text codes instead of real keys; the portal found the router by the customer's IP (which overlaps between companies); some tables (PPPoE packages, customer devices, RADIUS) carry no company at all; isolation lives only in application code, so one missed filter leaks data.

## 3. Done so far (2026-09-24 → 2026-09-29)

| Area | What was done | Why it matters to you |
|---|---|---|
| Payment blocker | Fixed; router identity now sent from the portal | Payments flow again |
| Tenancy groundwork (R0) | Single tenant context, company-code registry, RLS self-check (log only), M-Pesa env-credential fallback behind a flag with a usage counter | Foundation every later stage builds on |
| Data audit | Real production data inspected; decisions taken (below) | Backfill rules are based on facts, not guesses |
| Legacy cleanup | Dummy company `CMPNSNSN` and alias `COMPANY-001` removed; 2 unused PPPoE packages removed | They can never become tenants |
| Schema gaps | `refunds`, `invoices`, `pppoe_packages.max_devices`, `pppoe_accounts.station_id` fixed on production | Refunds, invoices and PPPoE package creation work |
| Unshared migrations | Brian's 9 migrations reconciled, rehearsed and run on production | Production matches the `dev` code |
| **Migration history reset** | Old migrations could not build a database (the core tables were made by hand). Replaced by one **baseline** of production's exact schema + reference data. Verified on an empty DB, a production copy and staging-like copy | A clean production can be built from the repo; Flyway becomes trustworthy |
| Safe local environment | Local copy of production (`ibsdb_rehearsal`), `scripts/dev/run-prodcopy.sh`, switch `ibs.scheduling.enabled` | Work on real data **without** touching real routers, customers or Daraja |

**Decisions taken:** simple naming (company slug `bedak`, router `bedak-mombasa-town`, no initials) · role `01` = company admin (always one company) · SYSADMIN lives outside any company · customer care = role `03` · platform events go to a separate `platform_audit_log` · legacy tables are kept until usage is confirmed · **investor screens show their own financials and agreements, not just revenue (2026-09-29, supersedes blueprint D-35/D-36)** · **all subscriber types managed from one place with real backend actions (2026-09-29)**.

## 4. Stages ahead

Each stage ships on its own and can be rolled back. **Application behaviour does not change until R2.**

| Stage | Goal | Main changes | Exit gate |
|---|---|---|---|
| **R0 Prep** *(done 2026-09-29)* | Ground work | Database roles (`ibs_app`, `ibs_migrator`, …); app connects as a non-privileged role; production switched to the new migration baseline | Production on the new baseline; app runs as `ibs_app` in staging |
| **R1 Expand** *(next — starting)* | Every company-owned row carries a real company key | Add `tenant_id` (UUID) to ~40 tables; fill it from existing data; rows that cannot be assigned go to a **quarantine** for a human decision; then make it mandatory with database constraints | Quarantine empty; zero rows without a company |
| **R2 App cutover** | The application uses the new key everywhere | Entities stamp/filter the company automatically; login token carries it; SYSADMIN context switch validated and audited; portal identifies the router by a signed id; background jobs run per company; new naming convention | One full billing cycle with zero unbound transactions; all companies' payment flows green |
| **R3 Row security** | The database itself enforces isolation | RLS switched on in 7 waves: finance → payments → customers → network → investors → misc → RADIUS | Per wave: cross-company access tests pass; no unexplained empty screens |
| **R4 Contract** | Remove the old way | Drop the text `company_id` columns and transition code; remove the env-credential fallback | Two clean releases |
| **Clean production** | A fresh production built from the repo | Build from migrations + curated data copy; verify; cut over with a rollback window | Timed for the end of R1 |
| **Ledger & revenue** | Each company's own books; revenue per router | Per-company ledger accounts, periods, numbering; immutable revenue facts per payment | Each company's trial balance reconciles |
| **Network & RADIUS** | Company decided by the router's tunnel address | NAS entries per company, per-router secrets, FreeRADIUS in shadow mode first, hub firewall | Shadow differences = 0 for 7 days |
| **Onboarding** | New company in one step | Provisioning service (SYSADMIN only), activation checks, notification to other SYSADMINs | A test 4th company onboarded with no code change |
| **Platform fee** | IBS bills companies its maintenance fee (3% hotspot, KSh 25 per PPPoE user) | Versioned rates, monthly bill per company, separate platform collection gateway | Bills and collections reconcile |
| **Subscriber & CPE management** | Manage every subscriber and end device, per company | One subscriber list (hotspot + PPPoE) with real actions: activate/deactivate, change package, reset password, disconnect session, extend/compensate, archive/delete. One company-owned device registry fed by RADIUS accounting and hotspot sessions, linked to subscriber, router and station dashboards | Each action works per role and never crosses companies |
| **Investor view** | Investors see everything about the routers they own | Router revenue, own agreements and rules, charges, statements and payables, router status and outages; read-only; per company plus a combined portfolio view | Investor sees only own routers and own financials; zero rows from other investors or customer data |

## 5. What this means for each team

**Backend developers — rules from today**
- New migrations: version **after `V2026092904`**, idempotent (`IF NOT EXISTS`, guarded blocks), and `git add -f` them (`*.sql` is gitignored). Check no one else uses the version. **No hand-run SQL on production.**
- A new table holding company data needs a `company_id` column now (it gets `tenant_id` in R1). Tell the tenancy owner so it joins the inventory.
- Never pick a "default" company when one is missing: fail instead. Never trust a company value sent by the client.
- Background jobs and `@Async` work must know which company they run for (becomes mandatory in R2).
- Cache keys include the company.

**Frontend**
- SYSADMIN company switch keeps using the `X-Company-Context` header / cookie; "ALL" = read-only overview.
- R2: the hotspot portal passes a signed router id (`rid`, `sig`) instead of relying on the client IP.
- R2: router/company names follow the new convention (slug-based).
- Customer Directory lists **customers only** (role `05`) from 2026-09-29; staff and investors belong under System Users / Investors. Delete returns a clear message when a customer cannot be deleted (use Deactivate).
- Subscriber & CPE stage: one subscriber screen for hotspot and PPPoE with action buttons wired to backend endpoints; device lists on subscriber, router and station pages.

**Network / NOC**
- Router names will be generated (`<company>-<station>`); a one-time rename is planned with router identity updated at the same time.
- Network & RADIUS stage: per-router RADIUS secrets and tunnel address blocks per company; maintenance windows per router.

**Finance**
- Quarantined payments/postings need your decision on which company they belong to (includes 32 real-money payments with no company).
- Ledger stage: opening balances per company need sign-off; investor-charge direction (OQ-F) to confirm.

**Operations / database**
- Production database changes go through migrations only.
- Upcoming ops tasks: create database roles (`scripts/db/r0_create_roles_pgadmin.sql`), switch production to the new migration baseline (exact order in `migration-reconciliation-plan.md`), backups before each stage.

## 6. Open items and owners

| Item | Owner | Needed before |
|---|---|---|
| Confirm whether production currently runs Flyway at startup | Ops (Nicanor) | Baseline switch |
| Remove/update `SPRING_FLYWAY_*` overrides on the production server | Ops | Baseline switch |
| Decide on tracking migrations/tests/docs in git (`.gitignore`, backlog §7) | Team | Before CI checks are enabled |
| Assign quarantined rows (payments, postings, 5 company admins, 3 IP pools, location MWAIMA) | Finance + Network | End of R1 |
| Confirm who uses the ~22 tables with no code in this repo | All teams | Clean production |
| Financial history in the clean production: full history or opening balances | Finance | Clean production |
| Stale local test files (gitignored) fail to compile | Backend | Before CI checks are enabled |
| Assign a company to the 5 company admins (role `01`) with none; roles `01`/`02` currently bypass the company check in 15 places | Nicanor | R2 |
| Confirm staff (`03`) actions and the subscriber delete policy (`subscriber-cpe-management.md`) | Product + Finance | Subscriber & CPE stage |

## 7. How we keep this safe

- Every stage is rehearsed first on a copy of production data, then staging, then production.
- Every production change is preceded by a backup and has a written rollback.
- Nothing is guessed: rows that cannot be placed with certainty wait for a person to decide.
- Isolation is tested automatically: a user of one company must get zero rows from another.

## 8. Current to-dos — Nicanor (updated 2026-09-29)

**Before the production baseline switch (in this order)**
- [ ] Check the production app's startup log: does Flyway run? (`Schema "public" is up to date` / `Flyway is disabled`)
- [ ] Remove or update `SPRING_FLYWAY_*` overrides on the production server
- [ ] Review the working-tree changes, then commit with the SQL files force-added:
      `git add -f src/main/resources/db/migration/*.sql src/main/resources/db/migration-archive/*.sql src/main/resources/db/audit/*.sql`
- [ ] Confirm the CI-built jar contains `db/migration/V2026092900..V2026092904`
- [ ] `pg_dump` production → rename `flyway_schema_history` and its 2 indexes (pgAdmin) → deploy
      (exact statements: `migration-reconciliation-plan.md`)

**Roles and access**
- [ ] Run `scripts/db/r0_create_roles_pgadmin.sql` on staging, send the role check output; production after
- [ ] Confirm whether `UPDATE roles SET role_code='03' WHERE role_code='CS'` has been run on production

**Team and decisions**
- [ ] Tell Brian and the team the migration rules (versions after `V2026092904`, idempotent, `git add -f`, no hand-run SQL on production)
- [ ] Get a product decision on investor access (story 3 vs D-35/D-36)
- [ ] Ask all teams who uses the ~22 tables with no code in this repo
- [ ] Decide the `.gitignore` fix (backlog §7)
- [ ] Clean production: full financial history or opening balances (D-P1); BeeSmart now or later (D-P2)

**Hygiene**
- [ ] Keep the local `ibs-api` container stopped; use `scripts/dev/run-prodcopy.sh` against the production copy
