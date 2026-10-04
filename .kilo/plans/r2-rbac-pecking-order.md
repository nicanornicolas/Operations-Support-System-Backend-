# R2 + RBAC — Combined Pecking Order

**Date:** 2026-10-04 · **Repo state:** `dev` at `bb0bba0` (1 commit ahead of upstream, 3 merge commits behind), tree clean, tests compile.
**Inputs:** `multitenancy1.5review.md` (tenancy blueprint), `RBAC_MULTITENANCY_REPORT.md`, `1791000503464-rbac-multitenant-audit-plan.md`, `1789536746112-multitenancy-regression-analysis.md` (original audit, superseded where the two newer documents differ).

## How the order was chosen

1. **Live risk first** — anything that can mis-file data or wrongly admit a user today.
2. **Start the clocks early** — steps that need days of observation run while code is being written.
3. **Shared foundations before features** — one piece (binding the company to every request and transaction) unblocks three later ones.
4. **Payment path changes alone** — never bundled with anything else.
5. **Rules that came from incidents stay rules:** never edit an applied migration (2026-10-03 outage); rehearse on `ibsdb_rehearsal`; one concern per deploy; back up before data changes.

## Where things stand

| Track | Done | Not done |
|---|---|---|
| Tenancy | R0, R1 (M1–M5), M6a company-aware keys, R2 step 1 (company admins see only their company) | M6b mandatory `tenant_id`; R2 steps 2–5; R3 row security; R4 |
| RBAC | RB-0 … RB-5.1 code + migrations `V2026100302–0310`; permission gate built, **OFF** | SHADOW soak, ENFORCE per module, 24 unannotated controllers, RB-3b tenant narrowing, RB-6 cleanup |
| Both need | — | company bound to every request/transaction (`app.tenant_id`); nothing sets it today, so row-security policies and `tenant_role_permissions` scoping are inert |

## The order

### Tier 0 — Establish the facts (today, read-only)
| # | Item | Why first |
|---|---|---|
| 0.1 | Run `scripts/db/verify_state.sql` on production; send the output | Every later decision depends on it: which migrations are applied, who holds role `01`, whether the M6b watch stayed clean |
| 0.2 | Sync `dev` with upstream (`git pull --ff-only` is not possible with 1 local commit: rebase or merge), then deploy `bb0bba0` + `V2026100310` | Nothing new should be built on an unsynced branch |

### Tier 1 — Close live gaps (small, one deploy)
| # | Item | Why |
|---|---|---|
| 1.1 ✅ written 2026-10-04 (`V2026100401`, rehearsed) | **Investor exemption uses the old role code.** `app.backfill_tenants()` and `verify_r1.sql` exempt investors with `role <> 'INVESTOR'`; investors are stored as `04` since `V2026100301`. The next backfill run quarantines every investor account (reproduced on the rehearsal copy). Fix with a **new** migration that redefines the function on `role_key`; update the script | Would block M6b and pollute the quarantine |
| 1.2 ✅ decided + written (`V2026100401`): the five `01` accounts are retired test accounts; retired/soft-deleted accounts are exempt and the rule validates | **Binding rule vs retired admins.** `chk_platform_role_no_company` cannot be validated while role-`01` accounts have no company. R1 retired five such accounts; the RBAC report treats five `01` users as live company admins. Decide from 0.1: assign each a company (real admins) or keep retired and exempt inactive accounts in a new constraint | Two documents disagree; the data decides |
| 1.3 ✅ 2026-10-04: 122 gates checked, none lists `ADMIN` without `01`; the two role-string checks that treated `ADMIN` as platform-wide now accept SYSADMIN only | **`ROLE_ADMIN` alias audit.** Stored code `01` is granted `ROLE_ADMIN`, so every `hasRole('ADMIN')` gate that omits `01` now admits company admins. List them, decide each | Possible unintended access today |
| 1.4 ✅ 2026-10-04: investors resolve to no staff scope; company admin recognised under every label (`01`, `ADMIN`, `COMPANY_ADMIN`); `SecurityUtilsDataScopeTest` in the CI gate | Model the investor in `currentDataScope()` (audit item A12): role `04` should resolve to an investor scope, not fall through to company/none | Consistency between the tenancy rule and RBAC |

### Tier 2 — Start the clocks (ops only, runs in the background) — guide: `docs/multitenancy/tier2-ops-guide.md`
| # | Item | Duration |
|---|---|---|
| 2.1 | RBAC `SHADOW` on production (`RBAC_ENFORCEMENT=SHADOW`): logs would-be denials, changes nothing | One full billing cycle |
| 2.2 | M6b watch: `verify_state.sql` section 4 daily; must stay empty apart from the planned exceptions | 2–3 clean days after 1.1 |

### Tier 3 — The shared foundation (largest code item; no user-visible change)
| # | Item | Unblocks |
|---|---|---|
| 3.1 ◐ first part written 2026-10-04 (see "Tier 3.1 status" below) | **Bind the company to every request and transaction:** resolve tenant for all users (not only the SYSADMIN switch), `set_config('app.tenant_id' / 'app.scope' / 'app.investor_id', …, true)` in the transaction manager, carry it into `@Async` work, run scheduled jobs per company. Log-only mode first (`tenancy.strictBinding=log`) | RB-3b, R3 row security, investor row scoping |
| 3.2 | SYSADMIN company switch: validate the company, record each switch in `platform_audit_log`; move the company-less audit rows there; audit screen shows both | `audit_log.tenant_id` mandatory; D-RB4/RB-4 item 2 |

#### Tier 3.1 status (2026-10-04)
Written and rehearsed on `ibsdb_rehearsal` (app run with Flyway on; requests as SYSADMIN, company admin, investor, anonymous):
- Every signed-in request carries one binding (`CompanyContextFilter` + `TenantBindingResolver`): staff/customers their company, SYSADMIN platform scope or the selected company (unknown company = no company, never "all"), investors their investor id.
- The binding is sent to the database on **every connection checkout** (`TenantAwareDataSource`: `app.tenant_id`, `app.scope`, `app.investor_id`), not in the transaction manager. Reason found in rehearsal: many read paths (e.g. the customers list) run without a transaction and would have reached the database unbound.
- `@Async` work inherits the submitter's binding; scheduled jobs start with platform scope (`TenantTaskDecorator`); `TenantRunner.forEachTenant` runs work per company.
- `tenancy.strict-binding` = `OFF | LOG | ENFORCE` (env `TENANCY_STRICT_BINDING`, default `LOG`). LOG blocks nothing; each origin that works without a binding is logged once as `TENANCY_UNBOUND origin="…"`.
- `V2026100404`: user accounts never take the company of the session (SYSADMIN / investor accounts stay company-less).

Still open in 3.1 (next):
1. Convert the 22 scheduled jobs to per-company runs with `TenantRunner`, one job at a time (today they run cross-company with platform scope, exactly as before).
2. Bind the anonymous paths from the `TENANCY_UNBOUND` list: hotspot portal and payment callbacks (company from the router / payment account), RADIUS ingest. Overlaps Tier 5.1.
3. Own thread pools that do not inherit the binding yet: `OmniSearchService`, `HotspotSessionService.mikrotikCleanupExecutor`, `RemoteAccessTunnelService`.
4. `ENFORCE` only after the unbound list is empty for a full cycle.

Leaks found by the M6b watch on 2026-10-04 and closed in the same change: expenses and packages created by a SYSADMIN viewing all companies (now "Choose the company", via `CompanyAssignment`); MAC history of a device that used two companies (`V2026100403`).

### Tier 4 — Finish the R1 guarantees
| # | Item | Depends on |
|---|---|---|
| 4.1 | PPPoE packages owned by a company (package screen sets it; then company-aware keys to packages) | — |
| 4.2 | **M6b:** `tenant_id` mandatory on every company-owned table; `users` exception written on `role_key` (investors, retired accounts) | 1.1, 1.2, 2.2 clean, 3.2, 4.1 |

### Tier 5 — Payment path (alone, with frontend + router rollout)
| # | Item | Notes |
|---|---|---|
| 5.1 | Signed router id in the hotspot portal (`rid` + `sig`), host check; retire lookup by client IP | Needs the Next.js portal change and re-rendered router login pages; M6a already blocks cross-company sessions at the database, so this is hardening, not an emergency |

### Tier 6 — RBAC enforcement (after the SHADOW cycle)
| # | Item | Depends on |
|---|---|---|
| 6.1 | Classify every SHADOW denial; fix catalog gaps with new seed migrations | 2.1 |
| 6.2 | Mark every public endpoint `@PublicEndpoint`; annotate the 24 remaining controllers | — |
| 6.3 | ENFORCE one module at a time: systemsetup → finance → vouchers → customers → network (OQ-W) | 6.1, 6.2 |
| 6.4 | RB-3b: company admin narrows staff permissions (never widens); permission cache keyed by tenant | 3.1, 6.3 soaked |

### Tier 7 — Database row security and cleanup
| # | Item | Depends on |
|---|---|---|
| 7.1 | App connects as `ibs_app`, Flyway as `ibs_migrator`, ownership to `ibs_owner` | 3.1 soaked |
| 7.2 | R3: row security in waves (finance → payments → customers → network → investor → misc → RADIUS) | 7.1, 4.2 |
| 7.3 | Per-company unique keys with company-aware login (M6c) | 3.1, RADIUS stage |
| 7.4 | R4 contract (drop text `company_id`, transition code) and RB-6 cleanup (alias retirement, context-load tests, blocking ArchUnit gate) | two clean releases |

## Decisions superseded since 2026-09-29 (recorded so nobody acts on the old ones)

| Earlier | Now (RBAC, 2026-10-04) |
|---|---|
| Customer care = role `03` | `03` = FINANCE_MANAGER; customer service is an alias of `02` (MANAGEMENT) until it gets its own code |
| Investor role code `INVESTOR` | Stored code `04`, `role_key = INVESTOR` |
| Investors see own agreements and statements | Role `04` sees `/routers` and full `/revenue` (fees, net payout); agreements and billing snapshots are SYSADMIN-only (OQ-V1) |
| Investor ↔ company through `company_investors` | Through `investor_agreements` / `users.investor_id`; `company_investors` not built |

## Production facts (verify_state.sql, 2026-10-04)

- Flyway at `2026100309`, no failures; `V2026100310` and `V2026100401` pending deploy.
- Users: 5 retired `01`, 5 retired `05`, 1 Bedak customer, 2 investors (one without a company, neither linked to an investor id yet). No active account lacks a company.
- 29/29 company-aware keys validated; catalog complete (59 menus, 0 without a key).
- Companies: Adrinold, Bedak (active), Beesmart `CMP-BSM-001` (inactive) **and a new `CMP-BST-001` "BEESMART" (active, slug `beesmart-2`)** — duplicate to resolve.

## Known traps

- `V2026093008` adds a check on all `radacct` rows but only repairs open sessions; it fails on a database that has closed sessions with a negative interval (it failed on the 26 Sep copy). Applied in production, so it is not editable; the clean-production build must repair those rows before that migration runs.
- Never edit an applied migration; the CI guard blocks it. Fixes are new migrations.
