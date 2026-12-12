# 5-Day Sprint: To-Do

**Updated:** 2026-10-14 (evening) · **Plan:** https://claude.ai/code/artifact/62bec153-b7be-40f7-8f19-b9c545cf57c1

`[x]` means merged to `upstream/dev` (backend) or `upstream/main` (frontend). A push to dev deploys to production, but a deploy is only counted as confirmed once its check under "Checks on production" is ticked.

Backend dev is at `d71bdc5`. Frontend main was last checked at `3ae8426` plus six later commits (platform fees, sign-in, network health).

**Keep this file current: tick a line in the same change that finishes it.**

---

## 1. Backend

Order: largest first; payment-path changes are deployed alone.

### Done

- [x] **BE-01** A customer login cannot assign a package or renew a subscription. `6708b88`
- [x] **BE-02** Role rules on the customer register, the package catalogue and tickets. `c6ceded`
  - [x] A customer sees and writes only their own tickets. `e4407e9` (landed separately on 13 Oct)
- [x] **BE-03** Merge the pushed branches: startup fixes (#305), provider writes SYSADMIN only (#308), permission on every action with SHADOW results kept in `app.permission_shadow` (#309). Brian's two migrations are in.
- [x] **BE-04** Account recovery: unlock, administrator password reset, change own password, SYSADMIN unlock; the emailed reset code clears the lock. `a683c7b`
- [x] **BE-06** Wave 7 Deploy B migration: `V2026101351__row_security_wave7_radius.sql`. `ad74e73`
- [x] ~~**BE-05** Staff-user actions under `/api/v1`~~ Dropped 12 Oct: not broken, the dashboard calls it server to server.

### To do, in this order
- [ ] **BE-32** PPPoE second expiry skipped (found 3 Nov, live on a rehearsal copy with jobs on): renewal never clears `disconnect_attempted_at/confirmed_at/attempt_count`, so the 5-minute DisconnectScheduler skips the customer at the next expiry (only the midnight job catches it) and keeps retrying the old disconnect every 5 min without limit (size S) **Built 3 Nov** on backend `feat/pppoe-self-renewal` (`fce62dc6`, guide `docs/pppoe/customer-account-numbers.md`) and frontend `feat/pppoe-self-renewal` (`9d65436`), not pushed; tested live on a rehearsal copy with jobs on.
- [ ] **BE-33** Payment while a PPPoE subscription is paused loses the paid days: renewal sets ACTIVE and +30 days but keeps `paused_at`/`paused_remaining_days`; a later Resume resets expiry to today + remembered days (tested: 23 Dec became 23 Nov) (size S) **Built 3 Nov** on backend `feat/pppoe-self-renewal` (`fce62dc6`, guide `docs/pppoe/customer-account-numbers.md`) and frontend `feat/pppoe-self-renewal` (`9d65436`), not pushed; tested live on a rehearsal copy with jobs on.
- [ ] **BE-34** PPPoE expiry in RADIUS: `Session-Timeout` is a fixed number of seconds written at renewal and re-sent on every login, so it does not stop service at the expiry date; only the jobs do. Write an `Expiration` radcheck entry (as hotspot already does) so FreeRADIUS refuses after the date and caps each session (size S) **Built 3 Nov** on backend `feat/pppoe-self-renewal` (`fce62dc6`, guide `docs/pppoe/customer-account-numbers.md`) and frontend `feat/pppoe-self-renewal` (`9d65436`), not pushed; tested live on a rehearsal copy with jobs on.
- [ ] **BE-35** PPPoE reminders: no "how to pay" (paybill, account number, amount, link); sent 10 and 8 days before (a weekly package gets none; 10-day one is called "Final Warning"); the expiry-day text at 09:00 says "will be suspended" though service stopped at midnight; nothing after expiry (size S) **Built 3 Nov** on backend `feat/pppoe-self-renewal` (`fce62dc6`, guide `docs/pppoe/customer-account-numbers.md`) and frontend `feat/pppoe-self-renewal` (`9d65436`), not pushed; tested live on a rehearsal copy with jobs on.
- [ ] **BE-36** PPPoE self-service renewal: a customer cannot renew without staff today (only staff can send the M-Pesa prompt; a paybill payment with an account number is not matched to a PPPoE customer and lands in reconciliation as "manual review"). Needs owner decisions on the channel (size M-L) **Built 3 Nov** on backend `feat/pppoe-self-renewal` (`fce62dc6`, guide `docs/pppoe/customer-account-numbers.md`) and frontend `feat/pppoe-self-renewal` (`9d65436`), not pushed; tested live on a rehearsal copy with jobs on.
- [ ] **BE-37** SECURITY: `application.properties` carries a live NotifyHub API key as the default for `notifyhub.api-key` (since `ceeec1d9`); any local or test run can send real SMS/email. Rotate the key at NotifyHub and remove the default (size S)
- [ ] **BE-31** PPPoE dates (23 Oct, branch `feat/pppoe-correct-dates`, `e25da6b0`, pushed to the fork): administrators (SYSADMIN/ADMIN/01) correct start and expiry of an active subscription with a reason and audit line (can shorten, no payment; expiry today or earlier ends it now); customer response gets `startDate` and PPPoE `lastActiveDate` (Overview showed N/A / Never); suspend and pause no longer fail when the router is unreachable. Tested through the API on a rehearsal copy as `ibs_app`. Tracked tests 458/459 (same `CompanyRequiredInterceptorTest` failure as upstream/dev) (size S)
- [ ] **BE-30** PPPoE accounts (19 Oct, branch `fix/pppoe-account-endpoint-removed`, worktree `../internet-billing-systemb-pppoe`, commits `c4e20ab7` + `0f8ba4d4`, not pushed): `POST /pppoe/accounts` removed (made unbilled logins such as FAIZAA); usernames as the router dials them (spaces, `@ . _ - : /`, 64, unique ignoring capitals, not an existing RADIUS login); `PATCH /customers/{id}/pppoe-username` renames customer, account and RADIUS together; change password keeps speed limit and expiry; Delete customer refused while a PPPoE subscription runs, otherwise removes the account and RADIUS login (deleted customers kept getting online). Tested through the API on a rehearsal copy as `ibs_app` (13 cases). Tracked tests 396/397: `CompanyRequiredInterceptorTest.thePlatformActionListIsExactlyThis` fails on upstream/dev too (size M)

- [x] **BE-17** Sign-in code by email, staff included, staged. Merged 14 Oct (#324: `c6f71eb` + `833418e`, migration `V2026101441`); ships as `OFF`
  - [x] Email sender reports a failed send for sign-in codes; the code is never written to the log (`EmailSenderService.sendStrict`)
  - [x] One setting: `OFF`, `SYSADMIN`, `LOG`, `ALL`; ships as `OFF` (`AUTH_SIGNIN_CODE`)
  - [x] Two-step sign-in restored for System Admins
  - [x] `LOG` mode for staff: a once-a-day delivery check per account, written to the audit log as `SENT`, `NO_EMAIL` or `SEND_FAILED`; staff sign in as today
  - [x] `ALL` mode for staff: second step `POST /api/v1/auth/userlogin/verify`
  - [x] Sign-in codes kept apart from password-reset codes, stored as a hash, five wrong codes end one
  - [ ] Rollout on production (after FE-12): test email arrives; `SYSADMIN` with one session kept open; `LOG` for a week; `ALL` once the audit shows no `NO_EMAIL` or `SEND_FAILED`
- [x] **BE-09** Payment confirmation SMS for hotspot, TV, PPPoE and manual payments; one per receipt, after commit. Merged 14 Oct (`c39afc2`); no migration; `PAYMENT_CONFIRMATION_SMS` default on. Payment path
  - [x] TV orphan-callback matcher writes under the payment's company (remaining-work item 1.6); same change. Found: since wave 2 the sweep could not link anything, because it wrote in platform scope
- [x] **BE-11** Rename Region (SYSADMIN only), Location and Station; company-wide lists of locations and stations. Merged 14 Oct (`bb4826a`); no migration
- [x] **BE-18** Tunnel and WinBox on/off for System Admin and Company Admin only. Merged 14 Oct (`98625a2`); no migration
- [x] **BE-14** Forgot-password answers the same whether or not the email is registered. Merged 14 Oct (`68ba6b7`); no migration
- [ ] **BE-07** Sidebar matches the API: finance gets Analytics (read only) and loses the equipment menu and package writes; investor keeps only investor screens; customer loses customer-register actions; the duplicate `/system/packages` entry is hidden. **Built 14 Oct, PR to open:** `feat/navigation-matches-api` (`4268ca9`), migration `V2026101461` (rehearsed on `ibsdb_rehearsal`, rolled back). Already landed earlier: reconciliation for 01; tickets, dashboards and router views for 02 (`0cdf337`, `13255ed`)
- [ ] **BE-08** Investor live monthly figure uses each agreement's rules (investor agreements, else the company's standing agreement), like month-end. **Built 14 Oct, PR to open:** `fix/investor-live-figure-uses-agreement` (`de210eb`); no migration
- [x] **BE-10** Email the customer when a ticket goes into progress, is resolved, closed or reopened. **Built 14 Oct, PR to open:** `feat/ticket-status-email` (`ef407ed`); no migration **PR #345** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [ ] **TV fee guard** Fee suspension also stops TV purchases (`TV_SALES_PAUSED`). **Built 14 Oct; now carried in `feat/tv-packages-and-vouchers` (TV-01..04 below), so `fix/fee-suspension-covers-tv` need not be opened separately.** No migration; no unit test, proven by the DO-09 drill
- [ ] **BE-12** `/auth/userlogin` checks the organisation; branding resolves code, short name or subdomain. **Built 14 Oct, PR to open:** `fix/signin-organisation-checked` (`d0e9951`); no migration. The frontend must send `organisation` in the sign-in body (FE-12)
- [ ] **BE-13** SMS to company admins (01) when a router has been down 10 minutes, once per outage. **Built 14 Oct, PR to open:** `feat/router-down-alert-admins` (`c87a001`); no migration; `OUTAGE_ADMIN_ALERT_ENABLED` default on
- [ ] **BE-19** Sign-in: the account-type check answers `INVESTOR` for an investor's login with no company, so the page lets it in without an organisation (owner question 14 Oct; recommended option). **Built 14 Oct, PR to open:** `feat/account-type-investor` (`6ac21af`); no migration

---

## 1b. Multi-tenancy, RADIUS (wave 7) and permissions

Carried over from `docs/multitenancy/remaining-work.md` on 14 Oct. Each `[x]` was checked against `upstream/dev` at `d71bdc5` the same day.

### Done

- [x] **MT-01** Wave 7 stages 7.0, 7.1 and 7.4: company on the RADIUS tables, FreeRADIUS on its own database user, one rotated secret. Live 10 and 11 Oct
- [x] **MT-02** Wave 7 stage 7.3 preparation: login entries follow the company that rewrites them, write shadow, retention per company. `V2026101201`, #303
- [x] **MT-03** Wave 7 stage 7.3 switch: row security on the six RADIUS tables. `V2026101351`, `ad74e73` (same item as BE-06)
- [x] **MT-04** Permission catalogue: the owner's eight decisions of 13 Oct. `V2026101341`, `0cdf337`
- [x] **MT-05** Permission keys for the synced screens come from a migration; customers may view and create tickets. `V2026101361`, `V2026101362`, `13255ed`
- [x] **MT-06** Stage 7.5, first part: asset tags and expense numbers unique per company. `V2026101371`, `4302021`
- [x] **MT-07** Stage 7.5: the same device may be registered with more than one company. `V2026101381`, `d3a603f`
- [x] **MT-08** Notification providers: role rule added (#307), then changes and the API key for SYSADMIN only (#308, `ba154e0`)
- [x] **MT-09** `CompanyRequiredInterceptorTest` lists the five platform-fee actions; all tracked tests pass. `119be3f`
- [x] **MT-10** Company list loads on first use (first telemetry cycle no longer skips every router); router refusals logged with their reason. `8bfcef5`, #305

### To do

- [ ] **MT-11** Merge `ops/radius-7-2-switch` (`f3fe424`): the script for DO-06. A script only; merging changes nothing in the application. Not in `upstream/dev` on 14 Oct (size S)
- [ ] **MT-12** Stage 7.5, second part: the same voucher code in two companies. Login entries keyed by company, FreeRADIUS matching strictly by company, every lookup by voucher code company-aware. Only after DO-06 is stable (size L)
- [ ] **MT-13** Read `app.permission_shadow` weekly and settle what it shows; needed before permissions go to `ENFORCE` (section 5) (size S, recurring)
- [ ] **MT-14** Router API login cannot read `/ppp/active/print` ("no such command prefix") on all four routers. PPP is present on the routers; the cause is not found yet. Next check: which user and group the application uses on ADRINOLD-WESTLANDS (size S)
- [ ] **MT-15** A serial number already held by another company surfaces as a database error on the equipment screen; it should be a plain "already in use" (size S)
- [x] **MT-17** How the two Tukutane routers relate: two Beesmart companies serving the same site, each with its own customers (owner, 17 Oct). "Beesmart C - Tukutane" (CMP-BST-003, 10.8.16.6) and "Beesmart K - Tukutane" (CMP-BST-006, 10.8.16.7), both added 16 Oct. A customer of one refused on the other's router is correct. K's users of the last 7 days: 167 with a K entry, 157 expired, 1 with a C entry (the 16 Oct device)
- [x] **MT-18** Merge `ops/radius-7-2-switch` again: rebased on dev and extended 17 Oct (`cd5ee60`). The pre-check accepts refusals the owner has confirmed, as `ACCEPT='user@router'`; anything not acknowledged still stops the switch. Tested on the copy: stops without it, switches with it, refuses unsafe text (replaces MT-11's commit; size S) **PR #346** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **MT-19** (merged 18 Oct, #337, `abc37ee`) Live router reads (`/network/monitoring/router/{id}/interfaces` and `/sessions`, polled by the router drawer every 5 s and 15 s): one read per router shared for 10 s, a second request waits for a read under way, and the request holds no database connection while it waits for the router. Branch `fix/router-live-calls-shared` (`abc37ee`), pushed, not merged. Rehearsed with 3 pooled connections and six drawers on a router that never answers: an ordinary page went from 503 after 20 s to 200 in 0.02 s; the router was asked once instead of six times (size S)
- [x] **MT-20** Optional next step for MT-19, owner asked 18 Oct: the API only ever returns stored readings, refreshed every 10 s in the background for routers someone is watching (size M) **Built 18 Oct:** backend branch `feat/router-uplink` (`17c26de`): watched routers re-read every 10 s on two threads; a reading older than 30 s is never served **PR #341** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [ ] **MT-21** `CompanyRequiredInterceptorTest` fails again on dev: `CompanyLoginDomainController.set` and `EodController.run` are marked `@PlatformWrite` but not in the test's list. Whoever owns those two confirms they are intended and adds them (size S)
- [ ] **MT-22** The rehearsal tools `scripts/db/rls/rehearsal/compare_reads.sh` and `mint_token.py` were removed from the main checkout (they were untracked). Commit them so a clean-up cannot remove them again (size S)
- [ ] **MT-23** Router onboarding investigation (owner, 20 Oct): the two Tukutane routers (10.8.16.6, 10.8.16.7) were re-onboarded on another billing system after losing contact; 6 of 9 routers offline. Found in code so far: the sidebar "Link MikroTik" and the "Direct API Link" button both open the old direct-IP wizard (`/network/routers/onboard`), ZTP is only behind the "Link MikroTik (ZTP)" button (`/network/routers/setup`); server tunnel peers are restored only when the API starts; routers provisioned before 15 Oct lack the RADIUS re-arm after a reboot. Waiting for the production evidence, then a written root cause and an onboarding runbook for the 25 new routers (size L)
  - [x] Evidence read 20 Oct: our server kept every tunnel (wg0 not restarted since 21 Sep); Tukutane tunnels stayed up until about 01:20 on 20 Oct while management stopped 17 Oct 15:46 and customer sign-ins 17 Oct 21:09 (changed on site); Kona Mbaya, same technician and Telcoptics link (102.204.179.18), silent since 16 Oct; 10.8.2.1, 10.8.3.1, 10.8.4.1 are developers' PCs
  - [ ] **Fault found and fixed, not merged:** the health check saved whole router records it had read at the start of its round, undoing changes made meanwhile; Beesmart K - Tukutane (67) and Beesmart-Westlands (61) lost their tunnel key and status. K could not be restored after a tunnel restart nor linked again ("address already held"). Branch `fix/ztp-router-record-kept` (`79177d3a`): health check writes only its columns; re-linking removes the stale peer. Plus the one-off repair of record 67 (SQL in the reply of 20 Oct)
  - [ ] **Menu built, not merged:** "Link MikroTik" opens ZTP; old wizard and "Direct API Link" SYSADMIN only. Backend migration `V2026102041` in `fix/ztp-router-record-kept`; frontend `fix/link-mikrotik-opens-ztp` (`5e8bc05`, worktree `~/Desktop/internet-billing-systemf-ztpmenu`). Deploy backend, then frontend straight after
  - [ ] Record 61 "Beesmart-Westlands": owner decided 20 Oct to retire it. Delete from the Routers page after the fix branch is deployed (removes its stale peer for 10.8.16.2). Record 68 "Beesmart C Ukunda": new command at the next site visit
  - [x] Root-cause document and runbook written 20 Oct: https://claude.ai/artifact/AZHKyW3gGFb7Wfshxa4LfE
  - [ ] Bench test with power and internet cuts; Tukutane C, then K, then Kona Mbaya re-linked under the same names, 48 h watch each
  - [ ] **Per-router contact panel built, not merged:** backend `feat/router-contact-panel` (`49cf6ad1`, worktree `~/Desktop/internet-billing-systemb-contact`, `GET /api/v1/network/uplink/router/{id}/contact`, no migration); frontend `feat/router-contact-panel` (`1949f8f`, worktree `~/Desktop/internet-billing-systemf-contact`). Deploy backend first
- [ ] **MT-16** Tests that exist only on this machine: 12 of 621 do not pass. Four classes cannot load a Spring context (`SecurityConfigTest`, `HotspotPublicControllerTest`, `JpaQueryValidationTest`, `HotspotControllerActivateVoucherTest`); `HotspotRadiusServiceTest` (one case); `MikrotikMaintenanceActionServiceTest` (login-page sync, one case). `RemoteAccessTunnelServiceTest` fails now and then: it needs a free port. Belongs with DO-01 (size M)

---

## 1d. TV packages and TV vouchers (added 18 Oct)

Owner decisions 18 Oct: TV packages are created in the dashboard and kept apart from hotspot ones; TV follows per-router packages; a voucher on a TV that already has time extends it; a TV voucher is redeemed only on the TV portal at the router it was sold for, or by staff from the dashboard against a typed MAC.

**Built 18 Oct, PR to open:** backend `feat/tv-packages-and-vouchers` (worktree `~/Desktop/internet-billing-systemb-tv`, 4 commits on `upstream/dev` 51fe3d2f), frontend `feat/tv-packages-and-vouchers` (worktree `~/Desktop/internet-billing-systemf-tv`, 2 commits on `origin/main` 02cba9f). No migration. Deploy backend before frontend.

- [ ] **TV-01** Create a TV package from the dashboard: "Sold as" Hotspot / TV on the package form, fixed after creation (409 `PACKAGE_SERVICE_FIXED`); packages page lists Hotspot and TV packages separately
- [ ] **TV-02** TV packages follow the per-router package selection on the TV portal (list and purchase, 409 `PACKAGE_NOT_OFFERED_HERE`). The hotspot purchase no longer accepts TV packages (it filled a missing MAC with the paying phone's)
- [ ] **TV-03** TV fee guard (the line in section 1, carried in this branch)
- [ ] **TV-04** TV vouchers: mint and sell TV voucher batches (sale posts Cr 4130, service type TV); `POST /api/v1/tv/vouchers/redeem` from the TV portal ("I have a TV voucher") or by staff (vouchers page, "Redeem TV Voucher", typed MAC + phone). Grants the same TV entitlement as a purchase; time is added to a TV that has some; router-locked vouchers refused elsewhere (`TV_VOUCHER_WRONG_SITE`); a TV voucher is refused on the hotspot voucher box (`TV_VOUCHER_USE_TV_SETUP`)
- [ ] **TV-05** Live test after deploy, with DO-10: create a TV package, mint one TV voucher for ADRINOLD-WESTLANDS, redeem it on a real TV through the portal; redeem a second by staff for the same TV and confirm the expiry moved out; check the TV stays online past the first 15 minutes
- [ ] **TV-06** Known gap: revoking or disconnecting a redeemed TV voucher from the vouchers screen removes the TV's MAC login although the TV entitlement stays active. Decide whether revoking a TV voucher should also end the entitlement (size S)

## 1c. Performance, router uplink, promotional messaging (added 18 Oct)

Owner's order (18 Oct): performance first, then stored router readings with the uplink dashboard, then promotional SMS. Zabbix is parked. Evidence and production measurements: https://claude.ai/code/artifact/ba2e3a31-3bdd-4e2e-8608-c2620b53d8f8

### Performance: backend

- [x] **BE-20** Server quick fixes: scheduler pool larger than 1 (36 jobs share one thread; telemetry runs late by up to 3 min 53 s, 14% of runs); `RestTemplate` connect/read timeouts; SMS balance call moved out of the cockpit transaction and cached; Hikari leak detection on (one connection held since the 15 Oct start) (size S) **Built 18 Oct, not pushed:** branch `perf/server-quick-fixes` (`0278259` + fix `be481ea`); router jobs moved to their own 4-thread scheduler instead of a bigger shared pool, so business jobs still never overlap **PR #339** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **BE-21** Live sessions: router found by a plain join instead of the `OR` lateral (18.7 million scans of `network_device`), rows, count and KPIs in one pass, KPIs cached 15 s for the dashboards (size M) **Built 18 Oct, not pushed:** same branch (`e1aa22a`); identical results to the old query on a 600-session synthetic copy, 43 ms -> 10 ms per run, and one run per request instead of three **PR #339** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **BE-22** Index migration: drop the never-used and duplicate indexes (6 on `radacct`, `idx_hs_mac`, `idx_hs_mpesa_ref`, `idx_snapshot_router_time`), adopt the production-only `ix_radacct_*`, add the missing audit-log and MAC indexes (size S) **Built 18 Oct, not pushed:** same branch (`b000444`, `V2026101811`); keeps `idx_hs_mpesa_ref` (payment path) and the production-only `ix_radacct_*` until their definitions are known **PR #339** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **BE-23** Customer list: one query per page instead of up to 4 per row; honour the `isActive` and `custtype` filters (size S) **Built 18 Oct, not pushed:** same branch (`c71746a`); also fixes the ignored search box; list is newest first **PR #339** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **BE-24** Paging for the audit logs (platform log has 48 818 rows, all loaded per view), tickets and devices (size S) **Built 18 Oct (audit logs only):** backend `feat/audit-log-paging` (migration `V2026101841`) and frontend `feat/audit-log-paging` (on `perf/page-loads`): 50 rows at a time, search and filters on the server. Tickets and devices still to do **PR #343 + frontend #146** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [ ] **BE-25** Cockpit and admin dashboard: independent queries cached briefly, revenue in one query (size S)

### Performance: frontend

- [x] **FE-13** One session read and one menu fetch per render (`cache()`), layout calls together, vouchers and audit pages in parallel, the 11 missing `loading.tsx`, `apiFetch` 10 s with no automatic GET retry, polls pause in hidden tabs, live-session tables refresh their own data instead of the whole page (size M) **Built 18 Oct, not pushed:** frontend branch `perf/page-loads` (`322ed0f`); also fixes the live-session table, which never showed refreshed rows **PR merged (frontend)** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [ ] **FE-14** Routers page: one call for all routers' latest readings instead of one per router; router page loads only its own router (needs MT-20) (size S)
- [ ] **FE-15** Charts and animation load only on the pages that use them (size S)

### Performance: server

Step-by-step guide for each, with backups, checks and the way back: `docs/ops/server-performance-runbook.md` (18 Oct).


- [x] **DO-18** Nginx: browsers may cache `/_next/static/` for a year; `no-store` stays on pages (frontend container has sent 30.9 GB) **Built 18 Oct, not pushed:** repo copy of the site config on `perf/server-quick-fixes` (`d25aecc`); apply on the server by hand **PR #339 (repo copy)** (18 Oct) **Done on the server 19 Oct 04:32** (owner output): `/_next/static/` now `public, max-age=31536000, immutable`, pages still `no-store`; backup `~/nginx-site.bak-20261019-0432`. Also removed the stray `sites-enabled/api.beesmartbedak.com.pre-api-fix.20260928T175555Z` link (Nginx loaded the API site twice); `nginx -t` clean, API answers
- [x] **DO-19** Postgres settings in one restart: `shared_buffers` 512 MB, slow-query log at 500 ms, `pg_stat_statements`, `track_io_timing` **Settings live 19 Oct ~04:37** (owner output): shared_buffers 512 MB, pg_stat_statements preloaded, slow-query log 500 ms, track_io_timing on; restart clean (API reconnected, RADIUS accepting). Backup `~/postgresql.auto.conf.bak-20261019-0436`. Left: `CREATE EXTENSION pg_stat_statements` confirmed, then tick **Done 19 Oct:** pg_stat_statements created and recording (84 queries tracked)
- [ ] **DO-20** API heap limit (`-Xmx`) and a memory limit per container (2 vCPU, 3.8 GiB, swap in use) **Owner 18 Oct:** limits from a week of readings (runbook DO-20 B1 records them three times a day) **Part A done 19 Oct 05:04** (owner output): `JAVA_TOOL_OPTIONS=-Xmx768m -XX:+ExitOnOutOfMemoryError` in the server `.env`, picked up at start, API answers. Backup `~/ibs-api.env.bak-20261019-0504`. Left: part B (limits from a week of readings, runbook B1)
- [ ] **DO-21** `radpostauth`: retention period (420 158 rows, 75 MB) and the 89% rejected logins (28 599 a day): list the devices behind them **Owner 18 Oct:** rejects kept 24 h, accepts 30 days, anything else 90 days (automatic with BE-29; runbook part B for a one-off clean-up now)
- [x] **BE-29** Nightly clean-up deletes `radpostauth` rows older than the agreed period (30 days proposed in the runbook, DO-21 part B), like the radacct retention of 8 Oct (size S) **Built 18 Oct:** backend `feat/signin-retention` (in the nightly clean-up, no migration) and frontend `fix/pppoe-failures-24h` (tile label); checked on a database copy **PR #344 + frontend #147** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)

- [x] **BE-28** Routers page: a router that went silent showed the RADIUS rows it left open as "sessions" (Tukutane, 18 Oct: 96 and 129 next to Offline). Branch `fix/router-list-stale-sessions`, pushed, PR to open; 4 new tests **PR #340** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [ ] **DO-22** WireGuard peers silent on 18 Oct 09:00 (server `wg show`): Beesmart K - Tukutane 10.8.16.7 (12 h, outage open since 17 Oct 21:10), Beesmart C - Tukutane 10.8.16.6 (no RADIUS since 21:09; brief handshake 08:05), BEDAK - KONA MBAYA 10.8.16.1 (47 h, outage open since 16 Oct 10:09), BEESMART C - WESTLANDS 10.8.16.3 (27 h, outage open since 17 Oct 05:57), unnamed 10.8.4.1 (9 days) and 10.8.2.1 (9 h), 10.8.16.2 never connected. Router-side check sent to the Tukutane technicians (interface enabled, peer key `uEyzb3X1...` for .7, endpoint 92.205.59.234, keepalive 25s)

### Router uplink (internet source) dashboard

- [ ] **MT-20** Stored router readings (owner chose "split by need" 18 Oct): a collector on its own threads; every router checked every 60 s for uplink; interfaces and sessions every 10 s only for routers someone has open; APIs return stored readings with their age (size M)
- [x] **BE-26** Uplink check per router: WireGuard handshake age and public endpoint from the server, provider by ipinfo.io cached 24 h, and from inside the router: default route, WAN link, 3 pings to the internet, WAN throughput. Verdict UP, DEGRADED (under 0.1 Mbps or failing pings) or DOWN; history kept; "Check now" runs the in-router test on demand (size M) **Built 18 Oct:** same branch (`f45e2e6`, migration `V2026101821`): checks every minute on its own threads; verdicts UP / DEGRADED / TUNNEL_FAULT / DOWN / UNKNOWN; "Check now" for SYSADMIN, 01, 02 **PR #341** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **FE-16** Uplink dashboard: every router's verdict, provider, last contact, WAN rate and recent history; failed hotspot purchases per router beside it (size M) **Built 18 Oct:** frontend branch `feat/router-uplink`, on top of `perf/page-loads` (FE-13 first): "Internet uplink" panel on the Routers page; tunnel age, provider, pings, WAN rate, failed/unconfirmed purchases, 24 h changes, Check now **PR frontend #145** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)

### Promotional messaging

- [x] **BE-27** Turn on the bulk-alerts module: tables by migration, row security, sending through NotifyHub like the rest of the app, every promotional message ends with an opt-out, opted-out numbers never sent to. Audiences: all customers, hotspot buyers including those before hotspot accounts (owner, 18 Oct) (size M) **Built 18 Oct:** branch `feat/promo-sms` (migration `V2026101831`). Owner chose (18 Oct) the normal SMS queue through NotifyHub instead of turning on the bulk-alerts module (left off, untouched): priority after operational SMS, 08:00-19:00, 300 of the 1000 daily kept for operational, call/WhatsApp opt-out line from the company support phone, 01 and SYSADMIN send. Open: per-SMS price for the cost estimate (`SMS_PROMO_COST_PER_SMS`); confirm Africa's Talking opt-out rules with their support **PR #342** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **FE-17** Campaign screens on the bulk-alerts API: audience with a count preview, message with the opt-out shown, schedule, delivery history, opt-out list (size M) **Built 18 Oct:** frontend branch `feat/promo-sms`, on top of `perf/page-loads`: "Promotional SMS" tab on the Bulk Email page **PR merged (frontend)** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)

---

## 2. Frontend

### Done

- [x] **FE-01** Built screens merged: alert providers SYSADMIN only (#135), payment readiness and Replace credentials, login page download, No investor linked, sign-in tabs, `roleCode` fix

### PPPoE usernames (19 Oct)
- [ ] **FE-18** Branch `fix/pppoe-usernames` (`0767fbf`, worktree `../internet-billing-systemf-pppoe`, not pushed): new-customer username accepts spaces and `@ . _ - : /`, no password minimum; change password URL-encoded and no minimum; "Change username" on the customer page; delete dialog explains the PPPoE rule. Needs BE-30 deployed first. tsc and eslint clean, 431 tests pass (the one unhandled error, TvCustomers.tsx:72, also on upstream/main)
- [ ] **FE-19** Branch `feat/pppoe-correct-dates` (`02b9ba8`, pushed): "Correct dates" in the PPPoE subscription dialog for SYSADMIN/ADMIN/01. Needs BE-31 first. tsc, eslint clean; 441 tests pass

### Built 14 Oct, PRs to open (all merge cleanly with each other and type-check together)

- [x] **FE-09 + FE-10** Plain package cards (no Mbps, no speed sort, the wrong "Data Amount" row gone) and a "How to connect" / "How to set up your TV" panel. `feat/hotspot-plain-cards-and-help` (`e0c8350`) **PR frontend #150** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **FE-12** Sign-in: code-entry step when the server asks for one; organisation sent to the server; an investor with no company signs in without an organisation. `feat/signin-code-step` (`975c177`). Needs BE-12 and BE-19 merged first; works with `AUTH_SIGNIN_CODE=OFF` as today **PR frontend #154** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **FE-04** System > Users: Locked marker, Unlock, Reset password (re-authentication); "Unlock an administrator"; profile menu "Change my password". `feat/account-recovery-screens` (`64a98a3`) **PR frontend #149** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **FE-11** Purchase history in the hotspot subscriber dialog (last 20 by phone). `feat/hotspot-subscriber-history` (`93c0847`) **PR frontend #151** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **FE-06** Investor revenue table never shows an internal id as the router. `feat/router-deactivate` (`d12be28`). The Deactivate item is not needed: Remove already retires a router with history **PR frontend #153** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **FE-07** Rename regions (SYSADMIN only), locations and stations. `feat/rename-sites` (`0045919`) **PR frontend #152** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)
- [x] **FE-03** WinBox, web console and the WinBox toggle shown to 01 and SYSADMIN only; Bulk Email says it cannot send yet; Alert Channels says who receives what. Finance's package and customer buttons follow BE-07. `fix/hide-what-the-api-refuses` (`36ab77e`) **PR frontend #148** (18 Oct) **Merged and deployed 19 Oct** (migrations 2026101811-41 applied 02:41-03:11)

### To do (by hand, after the merges deploy)

- [ ] **FE-02** Role screen pass: coverage matrix for all six roles (needs DO-03)
- [ ] **FE-05** Sidebar check per role after BE-07 is live
- [ ] **FE-08** Regression pass with the role test users; release notes

---

## 3. DevOps

- [ ] **DO-01** Staging target and backend tests in CI; the dev/production split is switched on after the sprint
- [ ] **DO-02** Daily watch (one line per day): `RADIUS_SHADOW mismatches=0`, row-level security refusals 0, `TENANCY_UNBOUND caller=authenticated` none, denials from `app.permission_shadow`
- [ ] **DO-03** Test accounts for roles 02, 03, 04 and 05 in one company
- [ ] **DO-04** Wave 7 Deploy B on production
  - [x] Migration `2026101351` applied; RADIUS tables secured 6 of 6; FreeRADIUS connected as `ibs_radius` (13 Oct)
  - [x] First day: logins accepted and sessions updated after the deploy, 0 row-level security lines in the log (13 Oct, read twice)
  - [ ] Startup line `ROW_SECURITY tables_secured=… tables_open=0` seen (it had not been printed yet when the log was read; the figure is no longer 64, later work added tables)
  - [ ] Second day without a refusal
- [ ] **DO-05** Recreate the PPPoE customers at the switched sites (FAIZA ABDALLAH, SHABAN CHAPU, mogada); must finish before DO-06
  - 19 Oct, production data: SHABAN.CHAPU works since his router was changed to the dotted name (38,070 refusals as "SHABAN CHAPU" before); silent since 02:13 19 Oct (`Lost-Carrier`, router not dialing: on site). FATMA.AHMED: no attempt under any name in 3 days (router not dialing our PPPoE server: on site). Faiza online as `FAIZAA` (account of deleted customer 68, subscription to 12 Dec, no speed limit) while her billed account `FAIZA.ABDALLAH` (to 14 Nov) is unused: data fix waits for the payment query (which subscription was paid). mogada: no PPPoE account yet.
  - [x] Faiza: `FAIZAA` merged into customer 70 on production 21 Oct (kept the 14 Nov subscription, 12 Dec one cancelled: neither had a recorded payment; 5M/5M and expiry in RADIUS; `FAIZA.ABDALLAH` removed). Output pasted by the owner. Session drop on BEDAK-NEWYORK still to do.
  - [ ] Fatma, Shaban: check their routers on site (MAC `B4:0F:3B:87:86:F0` for Shaban)
- [ ] **DO-06** Run `radius_7_2_switch.sh` on or after Sun 18 Oct, before 06:00 EAT, after seven clean shadow days
  - [x] Clean shadow days so far (`mismatches=0`, `router_unknown=0`): 11, 12, 13, 14 Oct
  - [x] 15 Oct: every reading seen was clean (one before the deploy, the evening ones after it; the deploy emptied the log in between)
  - [x] 16 Oct: one mismatch at 16:23, decided correct (MT-17), so it counts as clean. Run the switch with `ACCEPT='36:4C:E4:61:7B:71@10.8.16.7'` until 23 Oct. Device `36:4C:E4:61:7B:71` bought from CMP-BST-003 on router "Beesmart C - Tukutane" at 14:58, then had a 2-minute session (16:17-16:19) on router 10.8.16.7 "Beesmart K - Tukutane" of CMP-BST-006, added the same day at 11:19.
  - [x] 17 Oct: two more refusals of Beesmart C customers on K's router at Tukutane (`4A:C2:24:E2:DC:07` 06:55, `2E:27:08:96:8C:7E` 20:38, both entry CMP-BST-003), correct under MT-17. ACCEPT now holds all three devices
  - [ ] Script copied to the server and its checksum matched (`8cacf2a6b2dceb46`, commit `cd5ee60`)
  - [ ] Switch run, then `MODE=verify` ten minutes later. 18 Oct attempt: the pre-check stopped, nothing changed. Over 7 days 11 devices crossed between companies' routers: Beesmart C customers on K's router and K customers on C's router at Tukutane, and one K customer on Bedak router 10.8.16.1. Held until the Tukutane network names are settled (MT-17)
- [ ] **DO-07** Infra alerting: API down, FreeRADIUS down, WireGuard peer down, M-Pesa callback errors
- [ ] **DO-08** Housekeeping: router signing key in the password store; delete `~/radius-untraceable-20261011.csv`; confirm a clean week as `ibs_app`
- [ ] **DO-09** Turn on fee suspension; include a TV purchase in the drill
- [ ] **DO-10** One TV purchase on a real TV per live router (ADRINOLD-WESTLANDS, BEDAK-NEWYORK); "Reprovision Router" first on a router linked before the MAC-login fix-up
- [ ] **DO-11** WinBox from outside the tunnel network: allocate, open, release, lease gone within 5 minutes
- [x] **DO-17** Production deploys fail since 15 Oct 07:21 UTC: the server's own `docker-compose.yml` no longer parses ("mapping key "volumes" already defined at line 39", second at line 107). The running containers keep running, but nothing merged since then reaches production. Fix the file on the server (backup first, never copy the repo file), then redeploy and re-check which "Checks on production" still hold Fixed 18 Oct: the two `volumes:` sections of `ibs-api` merged into one (backup `docker-compose.yml.bak-before-volumes-fix`), `docker compose config` clean, deploy re-run: `ibs-api` started 01:59 UTC and is up. Production had not fallen behind: the one failed deploy (#336) changed no files
- [ ] **DO-12** Rotate the SMS provider API key: until 12 Oct any signed-in account could read it (MT-08)
- [ ] **DO-13** "Reprovision Router" on the two standby routers when they come up, so they take the RADIUS secret rotated on 11 Oct
- [ ] **DO-14** GitHub Actions on the fork (`nicanornicolas`): every job fails in seconds with "recent account payments have failed or your spending limit needs to be increased". Upstream is not affected and deploys. Fix under Billing & plans
- [ ] **DO-15** GitHub moves `ubuntu-latest` to Ubuntu 26 from 19 Oct: watch the first build and deploy after that date
- [ ] **DO-16** ADRINOLD-WESTLANDS stopped reporting sessions at about 21:25 on 13 Oct (23 sessions left open, one device heard again at 04:13): check the outage record

---

## 4. Checks on production for what is merged

Confirmed so far: BE-03 and the MT lines below. The rest is open.

- [x] MT-03: see DO-04 (applied, 6 of 6 secured, first day clean on 13 Oct)
- [x] MT-04 to MT-06: three deploys on 13 Oct; after them 9 logins accepted and 48 sessions updated in 15 minutes, no row-level security or duplicate-entry line in the log
- [ ] MT-07: `V2026101381` applied on production (merged; no production output seen yet)
- [ ] MT-08: a company admin sees the Alert Channels list without the API key and without add, edit or delete
- [ ] BE-01: a customer (05) token gets 403 on `POST /api/v1/pppoe/subscriptions/renew` and `/activate`; the same token still starts its own M-Pesa prompt
- [ ] BE-02: a customer token gets 403 on `GET /api/v1/customers`; an investor (04) token gets 403 on `GET /api/v1/tickets`; a Finance (03) token gets 403 on creating a package and still lists packages
- [x] BE-03: `app.permission_shadow` has rows (13 Oct: 490 allowed, 0 refused)
- [ ] BE-04: lock a test account with five wrong passwords, unlock it from the API, sign in
- [ ] BE-04: administrator reset asks for re-authentication, then the new password works
- [ ] BE-04: change own password as staff and as System Admin
- [ ] BE-04: an investor (04) changes their own password. Not proven: investor logins have no company, and row security may refuse the write. Try on `ibsdb_rehearsal` first
- [ ] FE-01: each of the six merged screens seen working

---

## 5. Decided, not in this sprint

- ~~A voucher that activates a TV: future sprint (decided 13 Oct).~~ Brought into this sprint by the owner on 18 Oct: section 1d
- Permissions to `ENFORCE`: after the 1 Nov month-end run
- From the multi-tenancy plan, after the sprint: a shared site above per-company stations (decided 6 Oct, not built); one place to manage subscribers and their devices (needs the delete policy); the final clean-up (old text company column, M-Pesa environment fallback, empty legacy tables)
- Customer self-service portal: no customer logins this quarter
- Bulk email, one-off SMS, editable templates; investor payouts and statement export; company rename and suspend; package change mid-period; refund money-back; manual journal and period close

## 6. Open question

- Finance (03) can still edit, renew and suspend customers; the decision named only create and delete. Read-only instead?
- May a customer close their own ticket? Since 13 Oct only staff change a ticket's status.
