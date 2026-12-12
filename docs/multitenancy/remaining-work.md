# Multi-tenancy + RBAC — Where We Are and What Is Left

**Updated:** 2026-10-06 · **For:** the team taking on parts of this work.
**Design:** `multitenancy1.5review.md`. **Ops steps:** `docs/multitenancy/tier2-ops-guide.md`. **Order and reasons:** `.kilo/plans/r2-rbac-pecking-order.md`.

"Company" means one ISP on the platform (Adrinold, Bedak, BeeSmart). "Live" means running in production.

**Keep section 0 current after every piece of work.**

---

## 0. Status board

**Status 2026-10-12 (newer than the table below, which dates from 2026-10-05).**
Live: company mandatory (D2); app runs as `ibs_app`, not a superuser (D3); row security waves 1-6, 58 tables; hotspot router identity on `REQUIRE`; writes need a selected company (`ENFORCE`); investor register, attribution and platform fees; permissions in `SHADOW`. Wave 7 (RADIUS): 7.0, 7.1, 7.4 live; 7.2 in shadow since 2026-10-11 (switch on or after 2026-10-18); 7.3 preparation live since 2026-10-12, switch built and rehearsed; 7.5 not started.
Left, in order: (1) wave 7 to the end: 7.3 switch, 7.2 switch, 7.5; (2) permissions: classify SHADOW denials, annotate controllers, ENFORCE module by module (cannot finish before one billing cycle of SHADOW); (3) codes and business names unique per company (step 7.1); (4) shared site above per-company stations (choice 15); (5) subscriber and device management (step 6); (6) clean-up (step 8). Side items: PPPoE customers at the switched sites to recreate; router API login cannot see `/ppp` (cause not pinned).

Everything built up to 2026-10-05 is live, backend and frontend.

| Chunk | State | What is still pending |
|---|---|---|
| A. Company on every piece of work | **Live** | TV orphan-callback matching step (S); accounting senders to include the router address |
| B. Module-by-module company checks | **Live** (all seven modules) | Investor billing subscriber count; manual payment service (low priority) |
| C. Permissions | Gate built, switched **off** | All of C1–C6; the observation clock has not started |
| D. Database guarantees | D1 **live**; D3 rehearsed, ready for production (ops guide Part H); "writes need a selected company" built, log-only | D2 (after package 27 is deleted), D3 on production, D4–D6 |
| E. Hotspot router identity | **Live** | Re-issue each router's login page, then switch to `REQUIRE` |
| F. Frontend | F1, F4, F5 **live**; F2 partly | F2 sweep, F3, F6, F7, and five small screens (section 3, step 1) |
| G. Ops | — | G1–G6 |

**What this means today.** A user of one company can no longer read or change another company's data through the application: every list, every read or write by id, every scheduled job, every payment callback and every RADIUS request is tied to one company. What is **not** there yet is the second wall: the database itself still trusts the application. That is chunk D, and it is the main work left.

---

## 1. What "complete" means, and how far each goal is

| # | Goal | State |
|---|---|---|
| 1 | A user of one company cannot read or change another company's data, even if the application has a mistake | Application: **done**. Database enforcement: not started (D3, D4) |
| 2 | Every record must have a company; the database refuses one without | Column on 49 tables, filled. Not yet mandatory (D2) |
| 3 | Every screen and API action is allowed or refused by the role's permissions | Built, switched off (C) |
| 4 | SYSADMIN can work across companies or inside one, and every such action is recorded | **Done**: switcher, refusal of unknown companies, platform audit log |
| 5 | The old text company column and the transition code are removed | Not started (D6) |

---

## 2. What is live

### A. Company on every piece of work
- **Requests.** Every signed-in request is bound to one company before its first database query (staff and customers: their own; SYSADMIN: the selected company or all; investors: their investor id).
- **Scheduled jobs.** 20 jobs run one company at a time. Three stay platform-wide on purpose (idempotency cache purge, live-telemetry heartbeat, tunnel cleanup).
- **Requests with no signed-in user.** Hotspot portal (signed router id), payment callbacks (company of the stored payment), RADIUS authentication and accounting (company of the router, else of the subscriber's record).
- **SYSADMIN switch.** An unknown company is refused; every change of selection is written to the platform audit log; events that belong to no company are stored there, not in the company audit log.
- **Guard.** A company switch attempted after a request has started using the database fails with `Company switch refused…` instead of silently running under the first company.

Two rules found on the way, which every new piece of code must follow:
1. **Jobs:** open the transaction inside the per-company callback. A transaction that is already open keeps the company it started with.
2. **Requests:** the company must be bound before the request's first query. To discover a company mid-request use plain JDBC (its own short connection); to work for several companies, run the loop on another thread.

### B. Company checks, module by module
One shared check, `CompanyAccess`, answers "may this work touch a record of this company?". A record of another company is answered "not found".

| Module | What was closed |
|---|---|
| Finance | Invoices, expenses and customer statements by id; statements are filed under the customer's company |
| Payments | A company is onboarded for M-Pesa from the dashboard alone (key, secret and passkey); credentials can be replaced; one company per paybill / till; callbacks settle under the payment's company; Daraja reconciliation runs one company at a time; `GET /api/v1/companies/payment-readiness` |
| Customers | PPPoE payment requests, package assignment, renewals, subscription and account lists, registered devices; bulk import files rows under one chosen company |
| Network | Tunnels to routers; delete of routers, stations and locations; PPPoE provisioning; RADIUS settings pushed to a router |
| Vouchers, TV, sessions | Payment progress by id; portal "saved devices"; the rest was already correct |
| Dashboards | Analytics totals and the three-way reconciliation report showed every company's figures to any company admin; now per company |
| Tickets | Read, assign, status change and comments by id; attachments; counts. A ticket takes the caller's company |

Also fixed on the way: usage counters were not being recorded for voucher customers; the customer-device billing sync job was refusing itself.

### D1. PPPoE packages
Owned by a company; name unique per company; the database refuses a subscription that points at another company's package.

### E. Hotspot router identity
Each router has a public id signed by the platform. The backend issues the login page per router, with the company's name. The purchase page shows that company's name, logo, colours and support phone. Routers still serving the old page keep working and are logged.

### F. Frontend
| Item | State |
|---|---|
| F1 Company switcher; "choose a company" on create forms; a selection the backend refuses is cleared | Live. Forms covered: customers, tickets, stations, routers, packages, staff users, equipment, IP mappings |
| F4 Investor screens limited to the investor's own data; payout and maintenance figures visible (choice 7) | Live |
| F5 Audit screen with company and platform views | Live |
| Hotspot purchase page follows the router's company | Live |
| Payment account form with passkey | Live |
| System users: create and list use `/api/system-users`; password at least 12 characters | Live |
| Network Partner accounts: investor record on create, link / change, "No investor linked" marker | Built 2026-10-06, not deployed |
| Finance > Investors: register, agreements and rules, router ownership, month-end statements; investor picker reads the register | Live |
| Sign-in page with organisation and account-type tabs | Built 2026-10-06, not deployed |

---

## 3. What is left — the approach

### Final order (agreed 2026-10-06)

The eight steps below stay as written. This table is the order they run in, with the four pieces the playbook asked for that had no step (findings 8–11).

| Stage | What | Steps below | Waits for |
|---|---|---|---|
| 1 | Close the prerequisites: selected company for writes (deploy log-only, then enforce); company column mandatory; permission observation clock on; tidy items 1.3, 1.6, 1.7 | 1, 2, 3a | Package 27 deleted |
| 2 | **Investor structure** (new, step 9 below) | 9 | Nothing; runs beside stage 3 |
| 3 | Row security waves 1–4: finance, payments, customers, network | 4 | Stage 1 |
| 4 | **Each payment attributed to router, station and investor when it is posted** (playbook 4.7, 14.4); month-end charge reads that. On the payment path: deployed alone | 9, part C | Stage 2 |
| 5 | Row security waves 5–6 (investor; communication and audit). Permissions switched on module by module | 4, 5 | Stage 2; one billing cycle of observation |
| 6 | Uniqueness per company; RADIUS separation; **network hardening** (hub firewall, per-router secrets, tunnel address blocks, secret rotation: playbook PH-5, PH-0) | 7 | Stage 3 |
| 7 | **Company lifecycle** (playbook PH-6): a fourth test company set up end to end with no code change; suspension; offboarding; per-company limits. Subscriber and device management | 6 | Stage 5 |
| 8 | **Per-company ledger accounts** (rest of playbook PH-4); clean-up; lint check blocking in CI | 8 | Two clean releases with row security on |

### Step 9 — Investor structure (stage 2 and stage 4)

**Goal:** an investor can be registered, tied to a company, given routers, and is then credited with what those routers earn. Today none of this can be entered (findings 8–10). The investor tables are empty on production (checked 2026-10-06: 0 agreements, 0 rules, 0 ownership rows, 0 snapshots; two investor accounts from earlier trials, neither linked), so the shape can be corrected with no data to move.

Decided by the owner, 2026-10-06:
- One investor per router at a time.
- Only a SYSADMIN registers investors and links them to a company. A SYSADMIN or a company admin assigns routers to an investor (a company admin: only their company's routers, only to investors linked to their company).
- "One station = one MikroTik" (playbook D-16) is withdrawn: a station is a point of presence and holds several MikroTiks. Ownership is per router, so this does not change the investor model. Whether one station may hold routers of different companies is choice 15.

**LIVE on production 2026-10-06, backend and frontend.** Rehearsed end to end on `ibsdb_rehearsal` (migrations run as `ibs_migrator`, application as `ibs_app`): register investor → agreement with rules → company admin assigns a router → voucher sale through that router credited to the investor and agreement → investor login sees router, agreement, revenue → month-end statement (KSh 100 hotspot at 3% = KSh 3) with its ledger entries → second run makes no duplicate.

**Part A — database** ✅ `V2026100601` (register and rules), `V2026100602` (sidebar entry and permissions).
1. `investors`: the register (code `INV-000001` issued by the database, name unique). A platform table.
2. `company_investors`: which investor works with which company.
3. An agreement must belong to a linked (company, investor) pair; an ownership row must point at its agreement and that agreement's investor, in the router's company.
4. One owner per router at a time: the database refuses overlapping periods (trigger `app.router_single_owner`, since the `btree_gist` extension is not installed).
5. **Ownership points at the MikroTik (`network_device`)**, the id every payment carries in the ledger. It used to point at `network_routers`, which most MikroTiks have no row in, while the month-end job already read it as a MikroTik id.
6. One statement per **agreement** and month (was per company, investor and month, which lost the second agreement of an investor with two router groups on different terms).
7. Ledger entries carry the agreement next to the investor (`account_postings.investor_agreement_id`).
8. The migration refuses to run if the investor tables hold rows (they are empty on production).

**Part B — actions and screens** ✅ `InvestorRegistryController`, `/api/v1/investors/**`; screen Finance > Investors.

| Action | Who | Needs a selected company |
|---|---|---|
| Register / edit / retire an investor | SYSADMIN | No (platform action) |
| Link an investor to a company; end the link | SYSADMIN | Yes |
| Create an agreement with its charge rules (links the investor to that company if not yet); end it; replace its rules | SYSADMIN | Yes |
| Assign a router to an investor from a date; end an assignment | SYSADMIN or company admin (own company only) | Yes for SYSADMIN |
| Make month-end statements now for a month that has ended | SYSADMIN | Yes |
| List investors / one investor | SYSADMIN: all, or those of the selected company. Company admin: those linked to their company | — |
| `GET /api/v1/investors/parties` (item 1.10) | SYSADMIN | — |

- Linking a login account checks the register. An investor needs no agreement or router to get a login. The staff-account form and the edit sheet both pick from the register.
- A router or agreement of another company is answered "not found". A second owner is answered 409. Ownership cannot start before its agreement; an ended agreement takes no new router; an agreement with routers still assigned cannot be ended; an investor who still owns routers cannot be retired.
- A rule is written for hotspot or for PPPoE (not "all"); a percentage is at most 100.
- An investor (role 04) now reads their own agreements and month-end statements as well as routers and revenue (owner, 2026-10-06; replaces "SYSADMIN only").

**Part C — attribution** ✅ in `AccountingService`: every ledger entry that names a router and no investor is stamped with whoever owned that router at that moment, and with the agreement. A router with no owner is the company's own. The month-end charge reads those entries per agreement, and counts PPPoE subscribers per agreement on the routers held at month end (closes finding 7). Earlier payments are not re-attributed.

Still to do:
1. ✅ Deployed 2026-10-06.
2. Set up the real investors (ops guide, Part J).
3. The investor revenue screen's per-router table shows an internal id in its "router" column (old defect, cosmetic).
4. A statement stays `DRAFT`: there is no "finalise" or "paid" action yet.

**Part D — row security for investors (stage 5):** an investor login sees only rows of routers they own; decide then whether an investor of two companies picks a company or sees both read-only. `investors` is a platform table; `company_investors`, agreements, rules, ownership and statements join the investor wave.

**Done when:** a SYSADMIN registers an investor, a company admin assigns a router, a test payment through that router shows on the investor's revenue screen, and the month-end snapshot charges it.

Eight steps, in this order. Steps 1 and 2 can start today. Step 5 (permissions) runs alongside steps 3 and 4 because most of it is waiting time.

```
1 Tidy and watch ──► 2 Company mandatory ──► 3 Selected company for writes ──► 4 Row security, wave by wave ──► 7 Uniqueness + RADIUS ──► 8 Clean-up
                                             + restricted database user
        └────────────► 5 Permissions (observation clock runs one billing cycle) ─────────────────────────────►
                                             6 Subscriber and device management (after its backend actions exist)
```

### Step 1 — Tidy up after the deploy and start the clocks (this week)

**Goal:** confirm production behaves as built, close the small mismatches, and start the two waiting periods that nothing can shorten.

Ops checks (ops guide, Parts F and G):
- [ ] Payment readiness: Bedak and Adrinold `ready`; BeeSmart `NOT_READY` until its account is added.
  `docker logs --since 24h ibs-api 2>&1 | grep -E "Payment-account startup validation|PAYMENT_ACCOUNT_NOT_READY"`
- [ ] Usage counters are being recorded again for voucher customers:
  `SELECT count(*) FILTER (WHERE data_downloaded_bytes > 0), count(*) FROM hotspot_session WHERE created_at > now() - interval '1 day';`
- [ ] No refused company switches: `docker logs --since 24h ibs-api 2>&1 | grep -c "Company switch refused"` must be 0. Any hit is a defect: send it the same day.
- [ ] Work reaching the database with no company: `grep TENANCY_UNBOUND`. Lines with `caller=authenticated` are defects. Expected remaining lines: hotspot portal calls from routers that still serve the old login page.
- [ ] Re-issue each router's login page, one router at a time (Part F2). When `HOTSPOT_LEGACY_ROUTER_RESOLUTION` has been silent for a week, set `HOTSPOT_ROUTER_ID_MODE=REQUIRE`.
- [ ] Add BeeSmart's payment account from the dashboard (Part G2).
- [ ] **Start the permission observation clock** (Part C): `RBAC_ENFORCEMENT=SHADOW`. It must cover one full billing cycle.
- [ ] **Start the daily company watch** (Part B): three clean days are needed before step 2.

Backend and frontend mismatches to close:

| # | What | Why | Size |
|---|---|---|---|
| 1.1 | ✅ built 2026-10-05; confirmed in the frontend repository 2026-10-06 (committed, `LocationClient`). Add Location asks for a company again: only regions are shared; a location, its stations and routers belong to one company | — | — |
| 1.2 | ✅ built 2026-10-05; confirmed in the frontend repository 2026-10-06 (committed: `ExpenseTable`, `StatementExplorer`, `VouchersClient`, `VoucherBatchLedger`). Company prompt on expenses, statements, voucher minting and voucher batches | — | — |
| 1.3 | Finance manager (role 03) cannot open Statements (choice 14) | Two backend changes: a seed migration granting view on `/finance/statements`, and adding `03` to the `/api/v1/statements/**` rule in `SecurityConfig`. No frontend change | S |
| 1.4 | ◐ built 2026-10-06 (frontend, not deployed): System > Companies shows whether each company can take payments and why not, and "Replace credentials" on each paybill / till (blank field keeps what is stored; re-authentication required). The router login page download was added 2026-10-09 (Network > Routers, Action menu > Download hotspot login page; frontend, not deployed). Was: no screen for: downloading a router's login page; payment readiness; replacing a payment account's credentials | The backend endpoints are live (`GET /network-devices/{id}/hotspot-login-page`, `GET /companies/payment-readiness`, `PUT /companies/{code}/payment-accounts/{id}`); ops currently needs a token and curl | M |
| 1.5 | ✅ confirmed 2026-10-06: on production the staff list loads and a create request reaches `/api/system-users` (its own validation message came back) | — | — |
| 1.6 | TV orphan-callback matcher: its matching step still runs across companies | Last of the 21 jobs | S |
| 1.7 | Four jobs take a database lock and release it with separate statements (PPPoE disconnect, PPPoE expiry, quota watcher, RADIUS ingest); the lock can stay held and silently stop the job until restart | Move them to the per-company lock that is released with its transaction, as entitlement expiry already does | S |
| 1.8 | Force-add the tests the CI permission gate needs (choice 11: `.gitignore` is not changed) | The gate runs 17 named test classes; any of them left untracked is simply not run | S |
| 1.9 | ✅ built 2026-10-06 (frontend, not deployed). Creating a Network Partner sends the investor record the backend requires; SYSADMIN can link or change it on an existing account; an account with no investor shows "No investor linked" | Closes G3 from the dashboard once deployed | — |
| 1.12 | ✅ fixed 2026-10-06 (not deployed). Changing a staff account's role from System > Users always failed with "Validation failed": the screen sent `role`, the backend reads `roleCode`. Frontend sends `roleCode`; backend accepts both. Switching an account to Network Partner now asks for the investor and links it in the same save; an account that leaves that role loses its investor link | Found on production by the owner | — |
| 1.10 | No endpoint lists investor parties | The form can only offer investors already linked to an account; any other is typed in by id. Needs `GET /api/v1/investor/parties` (SYSADMIN): distinct investor ids from agreements and router ownership, with agreement names | S |
| 1.11 | ✅ built 2026-10-06 (frontend, not deployed). Sign-in page asks for the organisation (short name or code), with "Company account" and "Platform admin" tabs; an account of another company is refused like a wrong password | Two backend follow-ups: the public branding endpoint should resolve a company by short name directly (today the page uses a placeholder-host workaround that needs the company's subdomain to be set), and `/auth/userlogin` should accept and check the organisation itself, so the check does not live only in the dashboard | S |

**Done when:** every box above is ticked and both clocks are running.

### Step 2 — The company becomes mandatory (D2)

**Goal:** the database refuses a record without a company.

**2a. LIVE on production 2026-10-06** (`COMPANY_MANDATORY tables_made_mandatory=41 tables_skipped=0`; no refusals at start). Re-check `null value in column "tenant_id"` after a full day. `V2026100603__company_mandatory.sql`. Rehearsed on `ibsdb_rehearsal` as `ibs_migrator`: 41 tables made mandatory, `users` given its rule, then tickets, an expense, a paid voucher batch (sessions and ledger entries) and the investor chain were written through the application as `ibs_app` with no refusal.

- Every table with a company column (41) becomes `NOT NULL`. No long lock: the rule is added unchecked, checked, then the column is made mandatory.
- `users` gets the rule `chk_users_company_required`: a company is required unless the account is a SYSADMIN, an investor's login, deleted, or retired (inactive and cannot log in).
- Company-less audit rows are moved to the platform audit log first.
- **It cannot stop the application from starting.** A table that still holds a row without a company, or is busy, is left as it is and reported in the start-up log as `COMPANY_NOT_MANDATORY table=… reason=…`. (Decided against "refuse to run and list the rows": a failed migration keeps production down, as on 2026-10-03.)
- Not rehearsed: the scheduled jobs (switched off on the copy). Every company-owned table fills the column by trigger, and the daily watch has found no row without a company since 2026-10-04.

To deploy (alone):
1. Before: run section 4 of `scripts/db/verify_state.sql` (first statement). Expected: one row, `users | 11`.
2. Deploy. Then: `docker logs --since 10m ibs-api 2>&1 | grep -E "COMPANY_MANDATORY|COMPANY_NOT_MANDATORY"`. Expected: one line `COMPANY_MANDATORY tables_made_mandatory=41 tables_skipped=0` (the count may differ by one or two if tables were added). Any `COMPANY_NOT_MANDATORY` line: send it.
3. Watch for a day: `docker logs --since 24h ibs-api 2>&1 | grep -c 'null value in column "tenant_id"'` must be 0. A hit is a piece of work that reaches the database with no company and was silently filing rows nowhere before; send the line.
4. Section 4b of `verify_state.sql` lists any table not yet mandatory. Expected: none.

**2b. LIVE on production 2026-10-07** (`V2026100604` applied; `verify_state.sql` 2026-10-07: users rule in place, no account without a company outside the allowed cases, 30 of 30 company-aware keys valid). `V2026100604`, and one code change. Rehearsed on `ibsdb_rehearsal`.

The nine tables that held company data with no company column:

| Table | Decision |
|---|---|
| `mpesa_transaction_status_audit`, `payment_gateway_events` | Company column, filled from the payment the row refers to (checkout request id or receipt), else from the company the work runs under. **Optional by design:** an answer for a reference that matches no payment has no company and is for SYSADMIN only. Old pull answers (no reference in them) stay without a company |
| `pppoe_radius_logs` | Company column, from the PPPoE account with that username. Mandatory if every existing row matches an account; otherwise left optional and reported |
| `network_credentials` | Company column, from the routers that use the login profile; mandatory |
| `orphaned_mpesa_callbacks` | Platform table: a callback that matched no payment has no company. Already shown to SYSADMIN only (dashboard counter and reconciliation list checked) |
| `user_notifications`, `notification_logs`, `notification_campaigns`, `notification_templates` | No code reads or writes them. Legacy: removed in step 8 |

Found on the way and closed: `POST /api/v1/payments/mpesa/status` (M-Pesa status of one transaction, with the stored raw answers including the payer's phone) was open to any signed-in user, a customer included, for any company's payment. Now staff only, and a payment of another company is "not found"; a reference that matches no payment is for SYSADMIN. The dashboard does not call this endpoint.

To deploy (alone; it is on the payments side but changes no payment): then
`docker logs --since 10m ibs-api 2>&1 | grep -E "COMPANY_EVIDENCE|COMPANY_NOT_MANDATORY|Successfully applied"`.
`COMPANY_NOT_MANDATORY table=pppoe_radius_logs` is acceptable (old log lines for usernames that no longer exist); anything else: send it.

**Done when:** `verify_state.sql` section 4b lists no table, and inserting a row without a company fails on production.

### Step 3 — Selected company for every write, and a restricted database user (D3)

**Goal:** remove the two things that would make row security either useless or break the dashboard.

**3a. Writes need a selected company** — built 2026-10-05, backend and frontend, not deployed.

- Backend: a request that changes data, made by a SYSADMIN with "all companies" selected, is answered `400` with code `COMPANY_REQUIRED` and the message "Choose the company this record belongs to." Reads are untouched; staff, customers, callbacks and RADIUS are never affected.
- The only exceptions are actions marked as belonging to the platform (`@PlatformWrite`, with the reason written on it). The full list is pinned by a test, so adding one is a deliberate, reviewed change:
  sign-in and session actions; companies and their payment accounts; regions; notification providers; platform settings; roles and menu permissions; investor / administrator / staff accounts (checked per record); tunnel peers on the management hub; the "reconcile every company" triggers and pull registration.
- Setting: `TENANCY_COMPANY_REQUIRED_WRITES` = `OFF`, `LOG` or `ENFORCE` (any other value stops the application). **It ships as `LOG`:** nothing is refused; each write that would be refused is logged as `COMPANY_REQUIRED would-refuse …`.
- Frontend: the "choose a company" prompt added to the forms that lacked it (Add Location, expenses, statements, voucher minting, voucher batches); the dashboard now reads the refusal code wherever the backend puts it.
- Checked on the production copy in `ENFORCE`: SYSADMIN on all companies refused on ticket, expense and router delete (the router was untouched); reads fine; a platform action (create region) let through; SYSADMIN inside Bedak and a Bedak admin worked normally.

Still to do:
1. Deploy backend and frontend together.
2. Watch for a few days: `docker logs --since 72h ibs-api 2>&1 | grep "COMPANY_REQUIRED would-refuse"`. Each line is either a form that still needs the prompt (fix in the frontend) or a platform action that is not marked yet (mark it, with its reason).
3. When the log is quiet: set `TENANCY_COMPANY_REQUIRED_WRITES=ENFORCE` (ops guide Part I). This must be done before the first row-security wave.
4. Known follow-up for row security: staff accounts created by a SYSADMIN under "all companies" name their company in the request. The accounts table needs a policy that allows that, or staff creation moves under a selected company too.

**3b. The application stops connecting as a privileged user.** **LIVE on production 2026-10-06**: the application connects as `ibs_app`, Flyway as `ibs_migrator`, zero permission errors at start. Still to do: watch for `permission denied` for a week, then make `RlsEffectivenessVerifier` stop the start in prod when the application user is privileged. (The switch itself was clean; the outage that day came from replacing the server's `docker-compose.yml` with the repository's, see the warning at the top of ops guide Part H.)

Found: production connects as `postgres`, a superuser that bypasses row security, and that same user owns every table.

Rehearsed on the local production copy:
- the five database users created (`scripts/db/r0_create_roles.sql`);
- every table, sequence, view, type and function in `public` and `app` handed to `ibs_owner` (`scripts/db/d3_transfer_ownership.sql`, new, safe to run again; 139 objects on the copy);
- `ibs_app` can read and write rows but cannot alter or drop a table or touch the migration history; `ibs_migrator` can do both and what it creates is usable by `ibs_app` at once;
- the application started as `ibs_app` with migrations as `ibs_migrator`, and every screen, write, payment callback, RADIUS request and portal call answered with no permission error.

One thing learned: when migrations use a different user, they also need their own connection address (`SPRING_FLYWAY_URL`), otherwise the application does not start. `docker-compose.yml` in the repository now takes `DB_APP_USERNAME` / `DB_MIGRATOR_USERNAME` and falls back to today's user while they are unset, so merging it changes nothing until ops sets them.

Still to do:
1. Run ops guide Part H on production, alone, in a quiet hour. Not rehearsed: the scheduled jobs (switched off on the copy); watch the log for the first day.
2. After a clean week: make the startup check (`RlsEffectivenessVerifier`) refuse to start in production when the application user is privileged, so it can never silently go back.
3. FreeRADIUS still connects with its own, separate login; moving it to `ibs_radius` belongs to step 7.

**Done when:** production runs as `ibs_app`, and a SYSADMIN on "all companies" cannot change a company record without choosing a company.

### Step 4 — Row security, one wave at a time (D4)

**Goal:** the database itself returns only the caller's company's rows, whatever the application asks.
**Steps 2 and 3 are live, so this is now the work in hand.**

**Foundation: LIVE 2026-10-08** (`V2026100701__row_security_foundation.sql`; changes no behaviour, no table is secured by it).
- `app.secure_tenant_table('t')`: a company sees and changes only its own rows; platform scope (SYSADMIN on "all companies", scheduled reads) sees every row and changes none; work with no company bound sees nothing and changes nothing. Refuses a table whose company column is not mandatory.
- `app.allow_investor_read('t', 'investor_id')`: on top, an investor's login reads the rows that carry its investor id.
- The support login `ibs_readonly_platform` may read every secured table, never change one.
- `app.unsecure_tenant_table('t')`: the way back for one table.
- `app.rls_gaps()`: company tables not fully secured yet. The application logs it at start: `ROW_SECURITY tables_secured=… tables_open=…`.
- `scripts/db/rls/check_wave.sql`: proves one table as the application's database user (rehearsal copy only).

**Wave 1, finance: LIVE on production 2026-10-08** (`V2026100802`; `ROW_SECURITY tables_secured=8 tables_open=46`). To do: the screen checks and one real payment the same day; `grep -c "row-level security"` must stay 0 for two days (ops guide, Part K). Rehearsed 2026-10-07 on `ibsdb_rehearsal`, application running as `ibs_app`. Script: `scripts/db/rls/wave1_finance.sql` (it is moved into the migrations folder on release). Tables: `account_postings` (plus investor read), `expenses`, `invoices`, `statements`, `refunds`, `write_offs`, `service_credits`.

**Defect found on production the same day, by the owner:** the trial balance, the chart-of-accounts balances and "active accounts" were empty for every user. They read the view `v_account_balance`; a view is read with its owner's rights, and the owner has no policy on the secured table. Ledger entries, payments and revenue were not affected, and the first payment after the release posted correctly. Fix: `ALTER VIEW v_account_balance SET (security_invoker = true);` (one statement in pgAdmin, effective at once), made permanent by `V2026100803`, which also makes `app.secure_tenant_table` switch every view over a table it secures. **The rehearsal read that screen and missed it because it had no "before" figure.**

**Rule for every later wave (added to the wave checklist):** read every screen of the module for each kind of caller twice on the copy, row security on and off, and compare the answers. Done for finance on 2026-10-08 after the fix: 16 endpoints × 5 callers (SYSADMIN on all companies, SYSADMIN inside Bedak, Adrinold admin, Bedak admin, Bedak finance manager), 80 answers, no difference apart from row order and one field that is random on every call (the id in the investor revenue per-router table, an old defect).

Also to check before a wave: views over the wave's tables (handled by the helper since `V2026100803`) and functions marked `SECURITY DEFINER` that read them (today: `app.company_id_for_code`, `app.company_code_for_id`, which read `companies`; they must be dealt with in the wave that secures `companies`).

What was proved on the copy:
- Database: with no company bound nothing is visible; company A sees only its rows and cannot change or delete B's; platform scope sees all and changes nothing (24 checks, all ok).
- Screens: profit and loss, trial balance, ledger entries, transactions and invoices read as SYSADMIN (all companies, and inside Bedak), Bedak admin and Adrinold admin. Profit and loss: all companies = Bedak + Adrinold, each admin sees only their own figure.
- Writes: expense as company admin and as SYSADMIN inside a company; refused for SYSADMIN on all companies; another company's expense by id is "not found".
- Payment path: a successful M-Pesa callback for a pending hotspot payment completed the payment and wrote both ledger entries under the payment's company. A paid voucher batch wrote its entries.
- Investor chain: attribution, the investor's own revenue screen (reads through the investor rule), month-end statement and its entries.
- No `row-level security` or `Company switch refused` line in the log.

Not proved on the copy (scheduled jobs are off there; no M-Pesa credentials): the Daraja reconciliation run, PPPoE payment callbacks, the invoice generation job, manual payments. They all post through the same `AccountingService` under a bound company.

**Cleared for release 2026-10-07.** Work with no company on production (72 hours): start-up, the two sign-in endpoints, account-type lookup, public branding, and the hotspot portal (`initiate`, `vouchers/{code}`, `packages`, `portal-context`). None of them reads or writes a finance table (checked in the code). Release file: `V2026100802__row_security_wave1_finance.sql`, deployed alone after the foundation (ops guide, Part K, with the way back per table).

Those same origins **do** matter for later waves and must be bound first:
- `POST /hotspot/initiate`, `GET /hotspot/vouchers/{code}`, `/hotspot/packages` from routers still serving the old login page: they create payments and read sessions and packages. Before wave 2 (payments) and wave 3 (customers): every router on its signed login page and `HOTSPOT_ROUTER_ID_MODE=REQUIRE`.
- `POST /auth/userlogin`, `/auth/account-type`: they look an account up before anyone is signed in. Before wave 3 (customers, which holds `users`): the lookup runs in platform scope (read-only).
- `GET /public/branding`: reads `companies` and settings; before the wave that secures them.

**Finance manager (role 03): LIVE 2026-10-08** (owner decision). The role now works the whole finance module: ledger, trial balance, reports, expenses, statements, invoices, revenue, voucher batches, manual payments, M-Pesa reconciliation (read and force-post). `V2026100702` seeds the matching sidebar permissions; the API rules are opened in `SecurityConfig` and the finance controllers. Still SYSADMIN / admin / management only: analytics dashboards and the "reconcile every company" trigger. This closes item 1.3.

**Wave 2, payments: rehearsed 2026-10-09 on `ibsdb_rehearsal` as `ibs_app`. NOT released; one prerequisite is open.** Script: `scripts/db/rls/wave2_payments.sql`. Tables: `payment_accounts`, `payment_intents`, `service_orders`, `trigger_payments`, `pppoe_payments`, `mpesa_reconciliation_entry`, and with the optional-company shape (`V2026100901`, helper only) `mpesa_transaction_status_audit`, `payment_gateway_events`.

Found by the on/off comparison and fixed before release (code, not deployed):
1. The start-up payment check ran with no company and would have reported every company as unable to take payments. It now reads in platform scope.
2. A SYSADMIN working inside one company could not open another company's paybills on the Companies page, and adding a payment account from "all companies" would have been refused (platform scope writes nothing). Now an address that names a company (`/api/v1/companies/{code}/…`) binds the SYSADMIN's request to that company. A company admin is never moved by the address.
3. An existing leak that row security closes: `GET /payments/mpesa/reconciliation?date=` returned every company's entries to any company admin. Also fixed in the application.

Proved on the copy after the fixes: 17 endpoints × 5 callers, on and off, no difference (apart from a running clock field). A signed hotspot purchase creates its payment and session under the router's company; a successful callback completes the payment and writes both ledger entries; a callback matching no payment is kept as unmatched evidence; the Companies page cases; payment readiness.

**Open prerequisite (ops): every hotspot router on its signed login page, then `HOTSPOT_ROUTER_ID_MODE=REQUIRE`.** Status 2026-10-09: **ADRINOLD-WESTLANDS, which takes all current hotspot sales, still serves the old page** (`HOTSPOT_LEGACY_ROUTER_RESOLUTION via=client-ip`). The dashboard had no button to download the signed page; added 2026-10-09 (frontend, not deployed). Proved on the copy: a purchase from a page with no signed router id is refused by the database once wave 2 is on (`new row violates row-level security policy for table "trigger_payments"`, the customer sees an error). Status on production:
`docker logs --since 72h ibs-api 2>&1 | grep -c "HOTSPOT_LEGACY_ROUTER_RESOLUTION"` must be 0 for a week, and the unbound list must no longer show `/hotspot/initiate`.

Also needed first: the frontend change that makes the after-payment voucher check carry the signed router id (`lib/hotspotPublicClient.ts`, built 2026-10-09, not deployed). Not needed for wave 2 itself, but for wave 3 (sessions), and it removes one line from the unbound list now.

Not rehearsed: PPPoE payment callbacks (the copy has no PPPoE payment to clone), the Daraja pull job, creating a payment account through the API (needs a re-authentication token).

Rehearsal tools, kept in the repository since the scratch copies kept disappearing: `scripts/db/rls/rehearsal/compare_reads.sh` (the on/off comparison), `mint_token.py`, and one endpoint list per wave.

**Status 2026-10-09 (later):** ADRINOLD-WESTLANDS is on its signed login page (a customer bought and connected through it at 02:02). The one-week count towards `HOTSPOT_ROUTER_ID_MODE=REQUIRE` starts 2026-10-09; wave 2 follows it.

**Wave 3, customers: both prerequisites built and rehearsed 2026-10-09 (code, not deployed; no table secured).**

*Sign-in under the account's company.* `AccountCompanyLookup` finds the account's company first (a short platform-scope read with plain JDBC) and the rest runs bound to it: `/auth/userlogin`, `/auth/account-type`, `/auth/forgot-password`, `/auth/reset-password`. An account with no company (an investor's login, a retired account) or an unknown name runs in platform scope.
*Staff-account administration by a SYSADMIN.* An address that names an account (`/api/system-users/{id}/…`) binds the request to that account's company. Creating an account runs under the new account's own company whatever is selected in the switcher (on another thread when the selection differs, because a request cannot change company once it has used the database).
*Rehearsed with `users` secured on the copy* (`scripts/db/rls/wave3_accounts.sql`: the optional-company shape plus an investor reading their own account), real passwords: sign-in for a customer with a company, an investor without one and an investor with one; wrong password counted and reset; unknown user refused the same way; SYSADMIN creating staff for any company from any selection; company admin creating own staff and refused for another company; role change by id from "all companies" and from another company's selection; a company admin cannot read another company's account; the three lists show the right accounts. No `row-level security` or `Company switch refused` line.
Not rehearsed: password reset by email (no mail server on the copy), SYSADMIN sign-in (its accounts are in `apiuser`, not in this wave).

*MAC history, one row per company* (choice 5): `V2026100906`. Key is now (company, phone, MAC); a new row is filed under the company of the purchase; the application reads and updates its own company's row. Rehearsed: a device already known to Bedak bought twice through an Adrinold router: Adrinold got its own row (used 2), Bedak's row untouched.

**Wave 3, the rest of its tables: rehearsed 2026-10-09 on the copy with waves 1, 2 and 3 all on. NOT released.** Script: `scripts/db/rls/wave3_customers.sql` (customers, subscribers, customer devices and notes, MAC history, hotspot sessions, packages, voucher batches, PPPoE packages / accounts / subscriptions / alert settings / RADIUS log, entitlements, session accounting policies, tickets and comments).

- On/off comparison: 20 endpoints × 5 callers. One real finding: **old sales that point at a package now owned by another company** (packages became company-owned on 2026-10-05; on the copy 92 sessions and 112 payments). With row security on the payments list lost the package name for those rows. Fixed for good by `V2026100907`: a payment keeps the name and category of the package it was sold with (existing rows filled by the migration, new ones by a trigger), as sessions already do. After the fix: no difference.
- One accepted difference: for those same old sessions the "validity" label now comes from the session's own duration ("1 Hour") instead of the package's current definition ("1 Week", or a junk value such as "1 String"). The session's own value is what was sold.
- Customer flow with everything on: packages on the portal (signed: the company's 9; unsigned: none), signed purchase, voucher check (signed: found; unsigned: not found), callback: payment completed, session active, two ledger entries, voucher shows active.
- Staff: ticket and paid voucher batch created; another company's package by id is "not found"; lists per company correct.
- **Scheduled jobs, run for the first time on the copy** (SMS and email providers switched off there first): four minutes with every job on and all three waves secured: no `row-level security`, `Company switch refused` or `permission denied` line. Session expiry expired a session and removed its RADIUS users; RADIUS accounting ingest processed rows.
- Not proved: PPPoE screens with data (the copy has no PPPoE accounts or subscriptions), the monthly and daily jobs that did not fire in four minutes (investor billing, invoice generation, Daraja reconciliation, retention), RADIUS authentication requests from a real router.

Seen while rehearsing, to look at in the network wave: `[job:router-telemetry] skipped 3 record(s) that belong to no known company` on the copy.

To release wave 3 (order): deploy `V2026100907` with the payments-list change (alone; it is on the payments screen); `HOTSPOT_ROUTER_ID_MODE=REQUIRE`; wave 2; then wave 3 as one migration made from `wave3_accounts.sql` + `wave3_customers.sql`.

**Wave 4, network: rehearsed 2026-10-09 on the copy with waves 1 to 4 all on. NOT released.** Script: `scripts/db/rls/wave4_network.sql` (locations, stations, router records, MikroTiks, IP pools, outages, router logins, health readings, provisioning sessions, tunnel address blocks, equipment). New helper `V2026100908` (`app.allow_investor_read_where`, helper only): an investor's login reads the MikroTiks they own or owned, and those routers' station, router record and health readings, nothing else.

- On/off comparison: 16 endpoints × 5 callers, no difference, apart from one router name on old payments (below).
- Flows: portal context and packages for a signed router; a router's login page downloaded by its own admin, "not found" for another company's admin; investor set up, router assigned by the company admin, the investor's router screen shows that router with its station and health reading, an investor who owns nothing sees an empty list, the investor is refused on the staff router list; RADIUS accounting webhook accepted.
- Scheduled jobs, four minutes, four waves secured: no `row-level security`, `Company switch refused` or `permission denied`. Telemetry wrote 21 new health readings; the outage job ran.
- Found on the copy, to check on production before the wave (query in the reply of 2026-10-09): 5 payments of one company whose router is recorded under another company (their router name disappears from the payments list), and `[job:router-telemetry] skipped 3 record(s) that belong to no known company`. Both are data, not code: a router filed under the wrong company.
- Not proved: router provisioning (the bootstrap script a new router fetches with its token), WireGuard and tunnel actions, discovery, the remaining anonymous branding files, and equipment writes. Provisioning needs its own rehearsal before this wave: it runs with no signed-in user.
- Not built: the shared "site" above per-company stations (choice 15). It does not block the wave: stations stay company-owned.

**Wave 4, router provisioning: rehearsed 2026-10-09** on a throw-away copy with every router address on loopback and throw-away ZTP settings: a company admin's bootstrap command, the anonymous script fetch (served, no error), the completion report, the spent token refused, a forged token refused, another company's admin "not found" on the status. No refusal in the log. WireGuard in mock mode.

**Wave 5, investors and the platform fee book: rehearsed 2026-10-09 with waves 1 to 5 all on. NOT released.** Script: `scripts/db/rls/wave5_investors.sql` (company links, agreements, charge rules, router ownership, month-end statements, fee entries; the investor register gets its own rules: platform reads and writes, a company reads its linked investors, an investor reads itself).
- Code needed first (built, not deployed): `CompanyWork` runs a write under the company it belongs to (on its own thread inside a web request). Used for: recording a fee payment, changing a company's fee terms, the standing refresh (now company by company), and the investor register (registered, updated and looked up in platform scope even while a company is selected).
- Proved: register (from all companies), agreement inside a company, router assignment by the company admin, month-end statement and its fee charge, fee payment and terms from "all companies", refresh, lists per company (Bedak sees none of Adrinold's), the investor's routers / agreements / statements / fees owed, another investor sees nothing. On/off comparison: 13 endpoints × 5 callers; one expected difference: a SYSADMIN working inside Bedak no longer sees an Adrinold investor's statements.
- Needs `TENANCY_COMPANY_REQUIRED_WRITES=ENFORCE` before release: investor writes by id from "all companies" would otherwise reach the database with no company and be refused there with an error instead of the "choose a company" message.

**Incident 2026-10-09, during this rehearsal:** minting a paid voucher batch logs in to the router to read its RADIUS settings (`/radius/print`, `/ip/hotspot/print`). The rehearsal database still held real router addresses, and this machine reaches routers over wg0, so rehearsal runs since 2026-10-06 logged in to ADRINOLD-WESTLANDS and read those two lists. Read-only; nothing was changed on the router. `ibsdb_rehearsal` now has every router address on loopback; re-do that after any refresh of the copy.

Left: wave 6 (`audit_log`, `sms_messages`, `tenant_settings`; `tenant_role_permissions` is already secured on production but not on the copy) and wave 7 (RADIUS tables).

**Wave 2, payments: LIVE on production 2026-10-09** (`V2026100909`, 16 tables secured). Defect on release: the start-up payment-account seeder ran with no company, saw no account, tried to create one and the database refused, so the application did not start (about 30 minutes; recovered by switching `payment_accounts` back off). Fixed: the seeder works under each account's company (`703d0e0`); `payment_accounts` secured again the same day and a restart proved the start. `HOTSPOT_ROUTER_ID_MODE=REQUIRE` was already in force with no refused portal request; `TENANCY_COMPANY_REQUIRED_WRITES=ENFORCE` set the same day (72-hour would-refuse list was empty).

**New rule for every wave (from that defect):** besides the on/off comparison, rehearse a production-like start: profile `prod`, every scheduled job and the seeder on, throw-away secrets, router addresses on loopback, SMS providers off; let it run five minutes with the wave secured and check for refusals. Done for waves 1 to 5 together on 2026-10-09: clean.

**Wave 3 release file ready:** `V2026100910__row_security_wave3_accounts_and_customers.sql` (users + 19 customer tables). Deploy alone.

Seen in the production-like run: routers recorded under the retired company `CMP-BSM-001` (RTR-BDK-MWI-…); the telemetry job skips them. Data to correct before wave 4.

**Wave 3 LIVE 2026-10-10** (`V2026100910`, 35 tables). **Wave 4 LIVE 2026-10-10** (`V2026101001`, 46 tables; WireGuard restored 2 peers at start). Production data checked: no router under a retired or unknown company.

**Wave 5 release file ready:** `V2026101002__row_security_wave5_investors.sql` (deploy alone; `ENFORCE` confirmed 2026-10-10).

**Wave 6, audit log, SMS queue, company settings, company role permissions: rehearsed 2026-10-10. NOT released.** Code first (built, not deployed): audit lines and queued SMS are written under their own company (`AuditLogService`, `SmsService`), an audit line that cannot be written is logged as `AUDIT_WRITE_FAILED` and never fails the action; `CompanyWork` also uses its own connection inside an open transaction. Company settings: platform scope may add a new company's settings row (the trigger on `companies`), nothing more. Rehearsed with all six waves on, production-like start, five minutes of jobs: company created, sign-in, wrong password, expense, fee terms and branding from "all companies", audit screens per caller (SYSADMIN sees the sum of the companies). No refusal. Not proved: an SMS queued through the service (the copy has no PPPoE customers to compensate). Release file: `V2026101003__row_security_wave6_audit_sms_settings.sql`. After it, `app.rls_gaps()` is empty: every table with a company column is secured.

Lesson from this rehearsal: the IDE's own compiler had written a broken class into `target/` and `mvnw compile` reported success; rehearsal builds now use `mvnw clean compile`.

**Waves 5 and 6 LIVE 2026-10-10** (56 tables, `tables_open=0`: every table with a company column is secured).

### Wave 7, RADIUS: the plan (2026-10-10, for approval; nothing built)

**Facts on production (2026-10-10):** FreeRADIUS 3.2.5 runs on the host (not in Docker), stock `queries.conf` (authorize by username only), clients from the `nas` table plus one shared secret for the whole tunnel network `10.8.0.0/16`, and it connects to the database as **`postgres`, a superuser that bypasses row security**. 2,154 usernames / 9,743 rows in `radcheck`; accounting from 1 router in the last 7 days. On the copy: 63 of 64 accounting rows match a router by address; 19 of 39 `radcheck` usernames can be traced to a company (the rest are old tests and expired entries).

**Stages, each deployed alone, each with a one-step way back:**
| # | What | Way back |
|---|---|---|
| 7.0 | Company column on `radcheck`, `radreply`, `radacct`, `radpostauth`, `radusergroup`, `nas`: filled from the session / PPPoE account (login entries) and from the router address (accounting). New rows filled by trigger: the app writes under its company; FreeRADIUS's own rows take the company of the router that sent them. Optional (unmatched old rows stay without a company and are visible to the platform only). No behaviour change. | none needed (columns only) |
| 7.1 | FreeRADIUS logs in as `ibs_radius` (reads login entries and routers, writes accounting and post-auth, nothing else) instead of `postgres`. | put `login = "postgres"` back in `mods-enabled/sql`, restart FreeRADIUS |
| 7.2 | Company-aware lookups in **shadow**: a job compares each accepted login with the company of the router that asked; 7 days with no mismatch. Then FreeRADIUS's lookups add "and the entry belongs to the router's company". | restore the saved `queries.conf`, restart |
| 7.3 | Application side: row security on the RADIUS tables for `ibs_app` (optional-company shape); the three jobs that work by username or MAC (entitlement expiry, quota watcher, hotspot orphan check) work per company. `ibs_radius` keeps reading every company. | `CALL app.unsecure_tenant_table(…)` |
| 7.4 | Per-router RADIUS secrets: each router's own secret in `nas`; the shared `10.8.0.0/16` client removed last. Needs a change on every router, one at a time. | keep / put back the shared client |
| 7.5 | Only after 7.2: usernames and voucher codes may repeat across companies (step 7 uniqueness). | — |

**Owner decisions 2026-10-10:** per-router secrets now (one live router, two onboarded but not connected), then settle how new routers are onboarded with their own secret; FreeRADIUS restarts before 06:00 EAT; untraceable old login entries removed after a review list (login entries are not records: accounting and login results keep the history).
Production sizing 2026-10-10: 2,134 of 2,154 usernames traceable; **4 usernames used by two companies** (to list and settle before 7.2).

**7.0 built and rehearsed 2026-10-10, not deployed:** `V2026101004__radius_company_columns.sql`. Rows written the way FreeRADIUS writes them (superuser, no company) take the router's company; the application's take its binding; a failed lookup stores the row without a company and never blocks RADIUS. Deploy in the before-06:00 window (it adds columns to tables FreeRADIUS writes every few seconds; brief locks). After deploy: `docker logs --since 10m ibs-api 2>&1 | grep RADIUS_COMPANY` gives the filled / not filled counts.
**7.0 LIVE 2026-10-10** (05:32 EAT): login entries 2,135 usernames with a company / 20 without; accounting 3,909 / 0; login results 22,817 / 58,013 (old refused logins with unknown usernames: history, platform-only); routers in `nas` 0 / 2 (the two stale `nas` rows: 192.168.88.1 and 0.0.0.0, to review in 7.4).
**7.1 built and rehearsed 2026-10-10, not deployed:** `V2026101005__radius_user_can_fill_companies.sql` (fill lookups run with the migration user's rights; sequences and helper functions granted to `ibs_radius`) and `scripts/ops/radius_7_1_switch.sh` (run on the server: new password, config checked before restart, automatic way back on failure, `MODE=back`). Rehearsed with a real FreeRADIUS 3.2 logged in as `ibs_radius` against a copy: good password accepted, wrong one refused, accounting start / interim / stop written, login results written, every row filed under the router's company, no permission error.
**7.1 LIVE 2026-10-10:** FreeRADIUS connected as `ibs_radius`; accounting rows filed under a company (11/11 in the first 10 minutes).
**7.2 shadow check built 2026-10-10, not deployed:** `RadiusCompanyShadowCheck`, hourly at :07 EAT, compares the router's company with the login entry's company for every session reported in the last hour; logs `RADIUS_SHADOW checked=… mismatches=…` and one `RADIUS_SHADOW_MISMATCH` line per user. Rehearsed: one matching and one mismatching login, both counted correctly. Switch FreeRADIUS's lookups only after 7 days with `mismatches=0`.
**Before the 7.2 switch, built 2026-10-10 (not deployed):** `V2026101006`: all login entries of a username belong to one company, the latest one written (the app rewrites entries one setting at a time; without this a customer moving company could have the password under the new company and the expiry under the old, and company-aware lookups would then skip the expiry). Rehearsed: a device moved from Adrinold to Bedak with only its password rewritten: both entries now Bedak. Production 2026-10-10: 4 usernames used by both companies (2 phone numbers, 2 devices, test purchases); they follow their latest purchase.
**7.4 decided 2026-10-10: keep one shared RADIUS secret for the tunnel network** (WireGuard already binds each router to its address, and per-router secrets would need a FreeRADIUS restart for every new router). Instead: rotate the shared secret once; remove the stale `nas` rows (`192.168.88.1`, `0.0.0.0`); RADIUS ports open to the tunnel network only.
**7.4 facts 2026-10-10 (fingerprints only):** firewall already done (UFW: 1812/1813 only on `wg0` from `10.8.0.0/16`, default deny; FreeRADIUS runs on the host, so Docker does not bypass it). V2026101006 applied on production. The secret existed in three values: FreeRADIUS `clients.conf` = `RADIUS_CLIENT_SECRET` = CoA secret of devices 38/55 (`84c5ac2a`); `RADIUS_SHARED_SECRET` = `RADIUS_NAS_SECRET` (`f8118759`, used by nothing that works); `RADIUS_COA_DEFAULT_SECRET` (`dc0c4567`, used for disconnects to devices 54, 61, 62, 63, which have no CoA secret of their own, so those disconnects cannot be authenticated by the routers). Fixed in code (not deployed): `ServicePlaneOrchestrator` read `RADIUS_NAS_SECRET` and would have replaced a working router's RADIUS entry with a rejected secret; it now reads `RADIUS_CLIENT_SECRET` first like ZTP and maintenance. "Reprovision Router" now also updates the secret of an existing RADIUS entry (it only added a missing one), so it is the way a rotated secret reaches a router. Rotation script `scripts/ops/radius_7_4_rotate.sh` (one new value in all four keys, per-router CoA secrets cleared, stale `nas` rows removed, `MODE=verify`, `MODE=back`). Separate finding WITHDRAWN 2026-10-12: `DeviceResponse` holds `coaSecret` in a private field with no getter, so it is not serialized; nothing is sent to the browser.
**7.4 LIVE 2026-10-11 (04:10 EAT):** one new secret (`844eedd4`) in FreeRADIUS and all four app keys; `nas` empty; no per-router CoA secrets; ADRINOLD-WESTLANDS (10.8.1.11) and BEDAK-NEWYORK (10.8.16.5) reprovisioned, accounting accepted from both, 0 secret errors. Saved state on the server: `/root/ibs-radius-7.4-20261011-040928`. Standby routers get the secret through "Reprovision Router" when brought up. **7.2 shadow day 1 (2026-10-11 04:07):** checked=29 mismatches=0 router_unknown=0 entry_without_company=2. `docker logs` is wiped by every deploy: read the shadow lines before deploying.
**Untraceable login entries removed 2026-10-11:** the 20 usernames without a company (19 never connected, one device last seen 2026-09-18): 37 radcheck rows and 44 radreply rows deleted, saved first to `~/radius-untraceable-20261011.csv` on the server (holds passwords; delete when not missed). radcheck entries without a company: 0. The shadow line's `entry_without_company` counts sessions whose username has no login entry at all, not these.
**7.3 in two deploys (started 2026-10-11).** Merged to dev 2026-10-12 (PR #303); renumbered to `V2026101201` in `f7f3adc` because `V2026101101` was taken by `device_router_link_kept_by_the_database` (build guard failed, nothing deployed). *Deploy A, preparation, secures nothing:* `V2026101201` adds `app.radius_claim_usernames` (a username's login entries move to the company about to rewrite them; radcheck has a unique key on username+attribute, so without it a customer buying from a second company would fail once companies cannot see each other's entries; called before every delete-then-insert rewrite in `RadiusUserService`, `HotspotRadiusService`, `CustomerDeviceService`, never before a delete alone) and a write shadow (`app.radius_write_shadow`, row triggers on the five tables, records only application writes that row security would refuse or skip; hourly log `RADIUS_WRITE_SHADOW kinds=… seen_last_hour=…`). `SessionRecordRetention` handles radacct per company, platform only rows without a company. Rehearsed on the copy as `ibs_migrator`: own-company rewrite and claimed rewrite record nothing; unclaimed cross-company delete, platform delete of a company row and unbound insert are each recorded; FreeRADIUS writes record nothing; claim tested through the JDBC driver. Tracked tests 219 pass; local-only `HotspotRadiusServiceTest.provisioningUsesPhoneAsLegacyVoucher…` fails with and without this change. Start rehearsal done 2026-10-12 (profile prod, Flyway applied 1006/1007/1101, jobs on): one device activated an Adrinold voucher then a Bedak voucher, its entries moved to Bedak, no duplicate-key error; retention closed and deleted per company and the row without a company; `RADIUS_WRITE_SHADOW kinds=0` throughout. Rebased on dev `0577ca2` as `1667a64`, 236 tracked tests pass. NOT pushed: the machine's GitHub login had expired. *Deploy B, after clean shadow days:* row security on radcheck, radreply, radusergroup, radacct, radpostauth, nas (optional shape, all-rows policy for `ibs_radius`), shadow triggers dropped; readers still to review (list: grep of rad tables in `src/main/java`, 30 files).
**Deploy A LIVE 2026-10-12 04:20** (`V2026101201`; startup `tables_secured=58 tables_open=6`). Daily: `RADIUS_SHADOW … mismatches=0` and `RADIUS_WRITE_SHADOW kinds=0`.
**Deploy B built and rehearsed 2026-10-12, not released.** Worktree `~/Desktop/internet-billing-systemb-radius-rls`, branch `feat/radius-row-security-switch`, commit `85cf3c5` (local): `scripts/db/rls/wave7_radius.sql` (six tables in the optional shape; policy `radius_server_all` for `ibs_radius`; investors read radacct rows of routers they may see; shadow triggers and function dropped) and `scripts/db/rls/rehearsal/wave7_radius.endpoints`. Rehearsed on the copy: check_wave ok on all six (the "platform changes nothing" line fails by design: platform may change rows without a company); FreeRADIUS role reads all login entries, writes accounting start/interim/stop and login results, cannot delete login entries; company B sees none of A's entries or sessions; B deleting alone leaves A's entries; B rewriting without the claim is refused by the unique key, with the claim it works; app start `tables_secured=64 tables_open=0`; two-company voucher activation on one device, retention per company, accounting ingest all work; on/off comparison of 20 screens x 5 callers: no difference except one explained by the copy (its router addresses are on loopback, so 34 old accounting rows have no company and a company admin no longer sees them: "connected" evidence for an old payment). **Before release, on production:** `select count(*) from radacct where tenant_id is null` must be 0 (it was 0 at 7.0) and stay 0; name the migration with the release day's date after a fresh fetch; drop or keep `reportWriteShadow` (the table stays, the log line would read kinds=0 forever: remove it in the same change).
**7.2 switch script built and rehearsed 2026-10-12:** `scripts/ops/radius_7_2_switch.sh` (branch `ops/radius-7-2-switch`, `f3fe424`, pushed to the fork; worktree `~/Desktop/internet-billing-systemb-radius72`). Adds to `authorize_check_query`, `authorize_reply_query`, `group_membership_query`: `AND (tenant_id IS NULL OR tenant_id = coalesce(app.tenant_for_router_address(NULLIF('%{NAS-IP-Address}', '')), tenant_id))`. Refuses to switch if anyone online in the last 7 days would be refused; `freeradius -C` before the restart; `MODE=verify`, `MODE=back`. Rehearsed on a real FreeRADIUS 3.2.10 as `ibs_radius` against the copy (RADIUS tables under row security): before, any router accepts any entry; after, A's entry via A's router accepted, via B's router refused, and the reverse; unknown router, no router address, and an entry without a company all still accepted; going back restores the old behaviour. Production runs 3.2.5 with the stock queries file (confirmed 2026-10-10); the script stops without changing anything if the three queries do not have the expected shape. Run on or after 2026-10-18, before 06:00 EAT.
**Scheduled jobs already run in platform scope** (`TenancyConfig.tenantSchedulerCustomizer`): they read every row under row security and need no change; only their writes to a company's rows need a company (retention fixed in deploy A; the write shadow shows any other).
**Startup fixes pushed 2026-10-12, not merged:** branch `fix/startup-company-list-and-router-refusals` (`8bfcef5`): `TenantRegistry` loads on first use (jobs started before it was filled: first telemetry cycle after every start skipped every router) and no longer empties during a refresh; router telemetry logs the router's reason for refusing `/ppp/active/print`, once per reason. After its deploy: read the reason from the log.
**Permissions groundwork started 2026-10-12.** Inventory: 327 API actions; 209 ask for a permission, 20 marked public, 97 neither (26 controllers). Worklist with a proposed permission per action and the roles that would lose access: `docs/multitenancy/permissions-worklist.md` (computed against the rehearsal copy's catalogue: 48 actions, 22 permission/action pairs, mostly role 02 on network, settings, dashboards and reconciliation; role 01 on M-Pesa reconciliation). Worktree `~/Desktop/internet-billing-systemb-rbac`, branch `feat/permissions-controller-inventory` (nothing committed yet). Found and fixed: `NotificationProviderController` had no role rule and no URL rule, so any signed-in account (customer, investor) could list the SMS/email providers with their API key and change them after re-entering its own password; branch `fix/notification-providers-role-gate` (`1425a65`, pushed): SYSADMIN and company admin only. Open: `TicketController` is "any signed-in account" for all nine actions (investors included). Facts: a `@RequiresPermission` key missing from `menu_items` warns in SHADOW and stops start-up in ENFORCE; `nav-*` keys come from no migration. `docker logs` loses the `RBAC_SHADOW` lines at every deploy, so the denials seen so far are not kept: proposal, record them in a table like the RADIUS write shadow.
**Permissions, 2026-10-12 (later).** Production's catalogue pasted by the owner: same grants as the rehearsal copy, all `nav-*` keys used below exist there; the worklist's gaps stand. Owner decision: only SYSADMIN changes an SMS/email provider. Built and pushed, not merged: (1) backend `fix/notification-providers-sysadmin-writes` (`ba154e0`): create/update/delete SYSADMIN only, API key returned to SYSADMIN only; (2) frontend `fix/alert-providers-sysadmin-only` (`c6bf30b`): add/edit/delete controls hidden from everyone else (type-checked); (3) backend `feat/permissions-controller-inventory` (`aff080a`, worktree `~/Desktop/internet-billing-systemb-rbac`): permission or public marking on all 97 remaining actions (controller guard waiver list now empty; `NotificationProviderController` still has role rules only, add `nav-settings_alerts` after (1) merges), and `V2026101231` + `PermissionShadowRecorder`: SHADOW decisions kept in `app.permission_shadow` (role, permission, action, decision, method, endpoint pattern, times), flushed every minute and on shutdown. Rehearsed in SHADOW on the copy: 15 screens x 4 roles, nothing refused that was not refused before, 20 would-be refusals recorded exactly as the worklist predicts, public endpoints answer as before. Reading it on production: `select role_code, menu, action, sum(times), string_agg(distinct path, ' ') from app.permission_shadow where decision='DENY' group by 1,2,3 order by 1,2`. Next: owner decides the 22 permission/action pairs from that table (C2); before ENFORCE, a seed migration for the `nav-*` keys (they come from no migration and a missing key stops start-up in ENFORCE).
**Permissions, 2026-10-13.** `feat/permissions-controller-inventory` is live (PR #309): production's `app.permission_shadow` showed allow=490 deny=0 on its first reading (SHADOW is on; the affected roles had not used the screens yet). Owner accepted all eight recommendations on the 22 permission/action pairs. Built, rehearsed, pushed, not merged: `feat/permissions-catalogue-decisions` (`V2026101341` + two annotations; worktree `~/Desktop/internet-billing-systemb-rbac2`). Granted: 01 reconciliation view+create; 02 tickets view/create/edit, view of admin dashboard, operations cockpit, payments list, live sessions, routers, companies, and equipment view/create/edit; 03 view of customers (hub, search) and operations cockpit. Decided against (not granted): 02 settings and Link MikroTik, 02 trigger/force-post reconciliation (query status re-marked as VIEW so 02 keeps it), 03 tickets, add time/pause and pending routers, 04 tickets. Search now follows `CUSTOMERS`. Rehearsal: 15 screens x 4 roles, no unexpected answer; the only shadow refusals left are the decided-against ones and roles the code refuses anyway. **Still to build:** a customer (05) limited to creating and viewing their own tickets (list, search, get, comments, create-for-someone-else), then the 05 grant; `nav-settings_alerts` on `NotificationProviderController`; a seed migration for the `nav-*` keys before ENFORCE. A view grant also shows the screen in that role's sidebar. **Not mine, found 2026-10-13:** on upstream `dev`, tracked test `CompanyRequiredInterceptorTest.thePlatformActionListIsExactlyThis` fails: the platform-fee work added five `@PlatformWrite` actions on `PlatformFeeController` (chooseReceivingAccount, ensureCompanyAgreements, payNow, runReminders, syncLedger) without adding them to the test's list. CI compiles tests but does not run them.
**7.3 switch prepared 2026-10-13, local only, NOT pushed:** worktree `~/Desktop/internet-billing-systemb-wave7` (the earlier `-radius-rls` folder was removed by another session's clean-up; the branch survived), branch `feat/radius-row-security-switch`, commit `5a8db13`: `V2026101351__row_security_wave7_radius.sql` (the rehearsed script, plus `DROP TABLE app.radius_write_shadow`) and `reportWriteShadow` removed. Start rehearsal with Flyway applying it: `tables_secured=66 tables_open=0`, two-company voucher activation on one device, no duplicate-key, row-security or permission error. The platform-fee commits merged since (#310) add no write to the RADIUS tables. Production reading 2026-10-13: write shadow kinds 0, radacct without a company 0, radcheck without a company 0. Rebased on dev `e621932` and PUSHED as `ad74e73` for the owner to merge and deploy alone. 7.2 shadow: clean readings 2026-10-11, 12, 13.
**7.3 LIVE 2026-10-13** (`V2026101351`): RADIUS tables secured 6 of 6, FreeRADIUS connected as `ibs_radius`, 7 logins accepted and 32 sessions updated in the 15 minutes after, no row-security or duplicate-key error in the application log. Every table with a company column is now under row security. Way back per table: `CALL app.unsecure_tenant_table('<table>')`. Left in wave 7: the 7.2 switch (on or after 2026-10-18, `scripts/ops/radius_7_2_switch.sh` on branch `ops/radius-7-2-switch`), then 7.5.
**Tickets, customers limited to their own (built 2026-10-13, pushed, not merged):** branch `fix/customers-see-own-tickets` (`e4407e9`, worktree `~/Desktop/internet-billing-systemb-tickets`), `TicketService` only. Tested through the API on the copy as two customers of one company, a company admin and an investor: each customer lists and searches only their own; another's ticket and its comments are 404; a ticket or comment is stored under the caller's own account even when the request names someone else; status change and assign are 403; metrics are empty for a customer; the company admin still sees all three; the investor sees none. Open: the catalogue grant for role 05 on `CUSTOMERS_TICKETS` (view, create) is NOT made yet: a view grant also puts the staff "Support Tickets" screen in that role's sidebar; check how the customer portal shows tickets before granting (needed only before ENFORCE). A customer cannot close their own ticket (decide if wanted).
**2026-10-13 (later), three branches pushed, none merged.** All earlier branches of this session are merged (`dev` = `0f0cdc4`), their worktrees and local branches removed; only `ops/radius-7-2-switch` (the script for the 18th) is unmerged.
(1) `fix/platform-action-list-test` (`119be3f`): `CompanyRequiredInterceptorTest` lists the five platform-fee actions; no branch or worktree had it fixed. With it all 244 tracked tests pass. Local-only tests (39 untracked paths, 621 tests in all): 12 do not pass, in six classes: four that cannot load a Spring context (`SecurityConfigTest`, `HotspotPublicControllerTest`, `JpaQueryValidationTest`, `HotspotControllerActivateVoucherTest`: the known G5 group), `HotspotRadiusServiceTest.provisioningUsesPhoneAsLegacyVoucher…` (fails with and without this session's changes) and `MikrotikMaintenanceActionServiceTest.syncHotspotFilesRequiresBrandingBaseUrl` (login-page sync, router-operations work).
(2) `feat/permissions-nav-keys-and-customer-tickets` (`13255ed`): `V2026101361` creates the eighteen `nav-*` keys where missing (SYSADMIN only on a created key; no change on production), `V2026101362` grants role 05 view+create on `CUSTOMERS_TICKETS`. Rehearsed on the copy, including a simulated database lacking two keys. The frontend has no customer ticket screen of its own: tickets appear only on the staff page `/customers/tickets` and the customer-360 tab, so the grant makes that page show for customers (their own tickets only).
(3) `feat/codes-unique-per-company` (`4302021`): `V2026101371`, 7.5 first part: `asset_item.asset_tag` and `expenses.expense_number` unique per company; expense number redrawn on a clash. API test on the copy: Adrinold and Bedak both add equipment tagged the same, a repeat inside one company is 409. Review of every unique key: usernames, e-mails, phones, serials, MACs, network addresses and keys, M-Pesa references stay platform-wide; invoice and batch numbers already carry the company code; tickets use one sequence; chart of accounts (no company column, 52 shared rows), regions, roles, companies, investors are platform registers. **7.5 second part, after the 7.2 switch:** voucher codes per company needs `radcheck`/`radreply`/`radusergroup` keyed by (company, username, …), FreeRADIUS lookups without the "no company" and "unknown router" allowances, and every app lookup by voucher code made company-aware (`hotspot_session.voucher_code` has no unique key today; uniqueness is in the app). Open decision: `customer_devices.mac_address` is unique across the platform, so a device can be registered with one company only (choice 5 says a device's MAC history is per company).
**2026-10-13 (evening).** The three branches above are merged and deployed (#314-#316, `dev` = `3323a5d`). Before the deploys the 7.2 shadow read `mismatches=0` twice (41 and 46 sessions); after them 9 logins accepted and 48 sessions updated in 15 minutes, no row-security or duplicate-key line. 7.2 shadow clean on 11, 12, 13 October. Owner decision: the same device may be registered with more than one company. Built, pushed, not merged: `feat/device-registrable-per-company` (`V2026101381`: `customer_devices` unique on (tenant_id, mac_address) instead of mac_address; `CustomerDeviceRepository.findInBoundCompany` replaces the four lookups by address). Rehearsed: two companies register the same address, a repeat inside one company is refused, each company sees one; app starts and the TV package lookup answers. RADIUS unchanged: a device registered with two companies is online with the one that provisioned it last, until login entries are keyed by company (7.5 second part, after 7.2). Flaky tracked test noted: `RemoteAccessTunnelServiceTest.aRefusedPortIsReleasedSoTheNextTryGetsAnother` failed once in a full run and passed alone (depends on a free port on the machine).
**2026-10-14.** `dev` = `3bd810d` on fork and upstream; `feat/device-registrable-per-company` is merged (`V2026101381` in dev). 7.2 shadow: 15 hourly readings, `mismatches=0`, `router_unknown=0` (clean on 11, 12, 13, 14 October). `entry_without_company` rose to 10 at the evening peak: radcheck entries without a company = 0; 35 usernames had a session in 24 h and no login entry now, 23 of them still open, all on ADRINOLD-WESTLANDS (10.8.1.11), started 20:30-21:58 on the 13th and last heard at about 21:25: the router stopped reporting then, the short packages expired and their entries were removed, and the rows never got a stop (retention closes them after 24 h silent). Not a 7.2 risk. **Red checks on the fork are not code:** all three jobs on `nicanornicolas/internet-billing-systemb` fail in 3 seconds with "The job was not started because recent account payments have failed or your spending limit needs to be increased"; the same commit on upstream (`alexkemboi`) passes all three and deployed. The three migration guards also pass when run locally on `3bd810d`. Note from GitHub: `ubuntu-latest` moves to Ubuntu 26 from 2026-10-19.
**PPPoE customers not yet recreated (owner confirmed 2026-10-11):** at the switched sites only hotspot customers were moved; PPPoE customers' routers dial with usernames the system does not have (`FAIZA ABDALLAH` still retrying every 2-3 s, `SHABAN CHAPU`, `mogada`). To recreate with the same username and password, before the 7.2 switch. Follow-ups: a migration step for existing PPPoE customers at router onboarding; a report of unknown usernames that keep retrying.

**Brian's two migrations (branch `brian/brian`), rehearsed on the copy 2026-10-09: sound.** `users.userid` widened to 36 characters; customer links on `tickets`, `ticket_comments` and `customer_devices` repointed from the empty legacy `customers` table to `users`, plain and company-aware keys both, all validated, key names unchanged. It fixes ticket creation for a customer. Before merging they must be renumbered above everything on `dev` (which is at `V2026100903`): `V2026100904__users_userid_fits_uuid.sql`, `V2026100905__remap_stale_customer_fks_to_users.sql`, with `git mv`, after merging `dev` into the branch.

Before the first wave:
- Build choice 5 (decided): a device's MAC history becomes one row per company, so each company sees only its own row. Migration plus the two places that write that table.
- Write the three policy shapes once and reuse them: company tables (own company; platform scope may read, never write); the `companies` table (own row); investor tables (rows of the investor's own routers).
- Add the lint check: every table with a company column must have row security on, forced, with its four policies. Report-only at first.

The waves, in order: **finance → payments → customers → network → investor → other (communication, audit) → RADIUS.**

The same checklist for every wave:
1. List the wave's tables; confirm each is mandatory (step 2) and its module's checks are live (chunk B: done for all).
2. One migration: `CALL app.secure_tenant_table('…')` per table.
3. Tests on PostgreSQL as `ibs_app`: unbound connection sees nothing and cannot insert; company A cannot read, change or delete company B's rows; platform scope reads all and writes nothing.
4. Rehearse on the copy: every screen of that module as company admin, staff, SYSADMIN (selected company and all), investor; every scheduled job of that module once.
5. Deploy that wave alone. Watch for empty screens and database refusals for a few days.
6. If something breaks: `ALTER TABLE … DISABLE ROW LEVEL SECURITY` on that table (the other two walls stay), fix, add a test, re-enable.

After the first wave is stable: decide whether to switch `open-in-view` off (section 6, item 5).

**Done when:** all seven waves are live and the lint check is blocking in CI.

### Step 5 — Permissions (C), in parallel

**Goal:** every screen and API action is allowed or refused by the role's permissions, not by hard-coded role lists.
**The observation period cannot be shortened: one full billing cycle from the day SHADOW is switched on (step 1).**

| # | Task | Waits for |
|---|---|---|
| C1 | SHADOW on production; collect would-be denials weekly (ops guide Part C) | — |
| C3 | Put a permission on the 26 controllers that have none; mark public endpoints | — (do during the wait) |
| C2 | Classify every denial: a real violation (nothing to fix) or a gap in the catalogue (new seed migration). Known gaps to settle here: company admin cannot view M-Pesa Reconciliation; finance manager cannot view Expenses, Chart of Accounts, Invoices; customer can view the staff Subscribers page; investor can view the customer directory | C1 + one billing cycle |
| C4 | Switch on blocking one module at a time: system setup → finance → vouchers → customers → network | C2, C3 |
| C5 | Company admin can narrow (never widen) what their staff may do | C4 |
| C6 | Remove the old role-name aliases and hard-coded role lists | C4 on all modules |

Same-company gaps found during chunk B. They are not company leaks, so they belong here:
- A customer (role 05) can list or delete devices of another customer of the same company, and read other tickets of their company. Customers must be limited to their own records.
- Any company admin can create or delete a region, although regions are shared by all companies. Region changes should be SYSADMIN only.
- Customer-care staff keep the management role (choice 8, decided): no separate role is built. What management may do on customer screens is therefore what customer care may do; check that list when classifying the SHADOW denials.

Frontend, following the backend: F2 (finish hiding what the API will refuse, screen by screen), F6 (permission administration for company admins, after C5), F7 (sidebar built from the database, after C2).

**Done when:** `RBAC_ENFORCEMENT=ENFORCE` for all five modules and the role lists are gone from `SecurityConfig`.

### Step 6 — Subscriber and device management (F3)

**Goal:** one place to see and manage every subscriber (hotspot and PPPoE) and their devices, per company. Design: `subscriber-cpe-management.md`.

The earlier blocker (company checks on the customer services) is gone: chunk B is live. What is missing is the backend actions themselves. Order:

1. Backend: `GET /api/v1/subscribers` — hotspot and PPPoE subscribers in one list, per company, filterable by station, router, service type, status. (Today: a read-only `/subscribers/hub`.)
2. Backend actions, each audited and company-checked with `CompanyAccess`: activate / deactivate; change package; reset password or voucher; disconnect live session; extend expiry / compensation; block / unblock a device; archive (delete only when there is no payment or ticket history).
3. Backend: one device registry. `customer_devices` becomes the company-owned list of end devices, fed by RADIUS accounting and hotspot sessions; the CPE job writes there instead of into the routers table.
4. Frontend: the subscriber screen with action buttons; device lists on subscriber, router and station pages.
5. Decide first: the delete policy (with finance). Customer-care staff use the management role (choice 8), so they get every action management gets.

**Done when:** each action works per role and a company's staff cannot reach another company's subscriber.

### Step 7 — Uniqueness per company, and RADIUS separation (D5, wave 7)

**Goal:** two companies can use the same package name, station name, voucher code or username without colliding, and RADIUS data is tied to a company.

1. Choice 6 (decided): usernames stay unique across the platform (simpler login); codes and business names become unique per company. 33 unique keys are platform-wide today: go through them and change every one that is a code or a business name (package, station, location, voucher, batch and invoice numbers), leave usernames, phone logins and paybill / till numbers.
2. Before usernames or vouchers may repeat across companies, RADIUS must stop identifying a subscriber by username or MAC alone:
   - accounting senders include the router address (`nasIpAddress`), so the router always decides the company;
   - a company column on `radcheck`, `radreply`, `radacct`, `radpostauth`, `nas`;
   - FreeRADIUS queries include the company (run in shadow mode first, compare, then switch);
   - per-router RADIUS secrets.
3. The three jobs that read or delete RADIUS rows by username or MAC alone (entitlement expiry, quota watcher, hotspot orphan check) switch to company-aware queries.

**Done when:** the same voucher code can exist in two companies and each router authenticates only its own.

### Step 8 — Clean-up (D6, C6, G)

After two clean releases with row security on:
- Remove the text company column and the code that keeps it in step with the new one.
- Remove the `MPESA_<COMPANY>_*` environment fallback and the seeder, once `LEGACY_ENV_FALLBACK_USED` has stayed silent.
- Drop the legacy tables that have no rows and no company column, after confirming nobody uses them.
- G1 server compose file under control; G3 link the two investor accounts; G5 the five test classes that fail for old reasons (run them on PostgreSQL in CI, choice 12); G6 collation warning.
- Investor billing counts PPPoE subscribers by investor only, not by company.
- Airtel Money: not integrated. The payment account records its provider; building the client needs Airtel's API credentials and callback contract.

---

## 4. Choices

**Decided**

| # | Choice | Decision |
|---|---|---|
| 1 | Packages with no company | None: every package belongs to one company (live) |
| 2 | Scheduled jobs | Run once per company (live) |
| 3 | How the hotspot portal knows the company | Signed router id (live) |
| 4 | Row security rollout | Seven waves by module |
| 7 | What investors see | Routers, revenue, payout and maintenance figures on their own login (live) |
| 13 | Sidebar layout | Static layout + database visibility now; database for both after the SHADOW cycle (F7) |
| 5 | A device's MAC history when it roams between companies | One row per company (decided 2026-10-05). To build before row security reaches that table |
| 6 | Usernames and codes | Usernames stay unique across the platform; codes and business names become unique per company (decided 2026-10-05) |
| 8 | Customer-care staff | Same role as management; no separate role (decided 2026-10-05) |
| — | Investors | One investor per router at a time; SYSADMIN registers investors; SYSADMIN or company admin assigns routers (decided 2026-10-06) |
| — | Station and MikroTik | A station is a point of presence with several MikroTiks; playbook D-16 (one each) withdrawn (decided 2026-10-06) |
| 9 | Company admin editing staff permissions | After everything else (C5) |
| 10 | Clean production database | Keep the current one until the move to the production database |
| 11 | Migrations, tests and docs ignored by git | `.gitignore` stays as it is until the move to the production database. Only the migrations and tests that are needed are force-added (decided 2026-10-05) |
| 12 | Failing context tests | Run them on PostgreSQL in CI |
| — | Writes by a SYSADMIN viewing all companies | Refused; a company must be selected (step 3a) |
| — | `open-in-view` | Stays on, with the switch guard; revisit after the first row-security wave |

**Still open**

| # | Choice | Options | Recommendation | Needed by |
|---|---|---|---|---|
| 15 | **Decided 2026-10-06: (a).** May one station hold routers of different companies? (owner, 2026-10-06: a Westlands station can house a Bedak MikroTik and an Adrinold MikroTik). Today a station, and its location, belongs to one company and the database refuses a router of another company in it | (a) add a shared **site** (the physical point of presence); each company keeps its own station record at that site. (b) make stations and locations shared by all companies, like regions | (a): nothing live changes, each company's station keeps its own revenue history and staff scope, and a company never sees who else is at the site. (b) reverses rules that are live (company prompt on Add Location, station scope of staff, station delete checks) and makes every station report split by company | Stage 3, wave 4 (network) |
| 14 | Catalogue gaps (who may view what) | listed under C2 | Settle each from the SHADOW log; role 03 on Statements is already decided (1.3) | C2 |

---

## 5. Needed from the owner

**1. Delete package 27 "HOTSPOT INUA"** (decided 2026-10-05: a 1-shilling test package from before packages belonged to a company; never sold). In pgAdmin, this one statement:
```sql
DELETE FROM net_packages WHERE idxno = 27;
```
Expected: `DELETE 1`. If it answers with an error instead, nothing was changed: send the message.

Then run the table list again (first statement of section 4 of `verify_state.sql`, on its own). Expected: one row, `users | 11`. That is the investor and the retired accounts, which are allowed, and it means step 2 can start.

**2. Run ops guide Part H** in a quiet hour (the application stops connecting as a superuser). All commands are in the guide, complete.

**Done 2026-10-05**
- Expense `EXP-2026-119310`: a test entry with nothing posted to the books; deleted.
- Table list checked: only `users` (allowed) and package 27 were left without a company.
- Production's database user checked: `postgres`, a superuser that bypasses row security.

**Soon:** the delete policy for subscribers (with finance).

---

## 6. Open findings

| # | Finding | Handled in |
|---|---|---|
| 1 | Nine tables hold company data and have no company column: `payment_gateway_events`, `orphaned_mpesa_callbacks`, `mpesa_transaction_status_audit`, `pppoe_radius_logs`, `network_credentials`, `user_notifications`, `notification_logs`, `notification_campaigns`, `notification_templates` | step 2 |
| 2 | RADIUS tables have no company column; three jobs touch them by username or MAC alone | step 7 |
| 3 | Four jobs can leave a database lock held | step 1 (1.7) |
| 5 | `open-in-view` is on: a request's connection and company are fixed at its first query. Switching it off needs a pass over lazily loaded fields in responses | after step 4, wave 1 |
| 6 | Legacy tables with no rows and no company column (`payments`, `vouchers`, `hotspot_vouchers`, `sessions`, `ledger_entries`, `network_devices`, `mikrotik_routers`, …) | step 8 |
| 7 | Investor billing counts PPPoE subscribers by investor only | step 8 |
| 8 | ✅ live 2026-10-06 (step 9). **Investors could not be set up from the application.** There is no investor register: an investor is a bare id. Nothing in the code creates an agreement, a charge rule or a router-ownership row, so those three tables can only be filled by SQL (all empty on the local copy). An investor account can only be linked to an id that already appears in one of them | playbook section 14; not in any step yet |
| 9 | ✅ live 2026-10-06 (step 9, part C). **A payment was never attributed to an investor.** `RevenueAllocationEngine` (owner of a router at a date) is never called; only the month-end job's own entries carry an investor. The investor revenue screen and the hotspot base of the month-end charge therefore stay at zero even when ownership rows exist | playbook sections 4.7 and 14.4; not in any step yet |
| 10 | ✅ ownership rules built 2026-10-06 (step 9, part A); D-16 withdrawn by the owner, shared stations are choice 15 (decided: a shared site above per-company stations). "One station = one MikroTik" (playbook D-16) was not enforced; the local copy has a station with two routers. Ownership rows have no link to their agreement and nothing stops two investors owning one router at the same time. One snapshot per (company, investor, month) is not enforced | playbook section 14.2–14.3; not in any step yet |
| 12 | `platform_fee_entries` (added 2026-10-09 by the platform-fee work) carries a company and is written by a SYSADMIN in platform scope (`PlatformFeeController.recordPayment`, `refresh`, `updateTerms`, all marked `@PlatformWrite`). Under row security platform scope writes nothing, so before this table is secured those writes must run bound to the company they are for (as the Companies page does: the company is in the address or the request). The three markers were missing from the pinned list in `CompanyRequiredInterceptorTest`, which was failing on `dev`; added 2026-10-09 | the wave that secures it (finance follow-up) |
| 11 | Playbook phases with no step in this document: per-company ledger accounts and revenue at router level (PH-4); hub firewall, per-router secrets, tunnel address blocks (PH-5); company provisioning, suspension, offboarding and per-company limits (PH-6); secret rotation and the report-only lint check (PH-0) | to be placed in the final plan |

---

## 7. Who does what

| Person | Now | Next |
|---|---|---|
| Ops | Step 1 checks; router login pages; BeeSmart account; SHADOW on; daily watch | Weekly logs; step 3b on production; each row-security wave |
| Backend (tenancy) | 1.3, 1.6, 1.7; step 2 migration | Step 3, then step 4 wave by wave |
| Backend (second) | C3 (annotate 26 controllers) | Step 6 backend actions; C2 seed migrations |
| Frontend | 1.4 (1.1, 1.2 done); deploy 1.9 and 1.11 | Step 3a prompts; F2 sweep; step 6 screens |
| Owner | Section 5: who owns package 27; a quiet hour for ops guide Part H | Review of SHADOW denials (C2) |

**Outage 2026-10-08, 02:08–02:17 EAT (about 9 minutes, 66 restarts).** A migration was renamed from version 704 to 801 and the old file stayed in git, so two files had version `2026100704`; Flyway refuses to start with a duplicate. The database was not touched. Fixed by deleting the leftover file. The deploy workflow now refuses to build when two migration files share a version (`.github/scripts/check-unique-migration-versions.sh`).

**Rules for everyone**
- Never edit a migration that has been applied: add a new one.
- One file per migration version. To renumber a migration that has not been deployed, rename it with `git mv` so the old name leaves git.
- Rehearse every database change on `ibsdb_rehearsal` first.
- One concern per deploy. Payment-path changes are deployed alone.
- A new table that holds company data gets a company column, a company-aware key to its parent, and joins the next row-security wave.
- Read or write by id: check the record's company with `CompanyAccess`. Create: take the company from `CompanyAssignment`, never from the request body.
