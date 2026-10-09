# Tier 2 Ops Guide — start the two clocks

**For:** whoever operates production (`92.205.59.234`, user `ibsadmin`, app directory `/home/ibsadmin/ibs-api`).
**Purpose:** two observation periods that must run before later work can proceed:
1. **M6b watch** — prove no screen or job still saves a record without a company (2–3 clean days).
2. **RBAC SHADOW** — log what the permission gate *would* deny, without blocking anyone (one full billing cycle).

Nothing in this guide changes what users can do. Containers: `ibs-api` (app), `ibs-postgres` (database `ibsdb`, user `postgres`).

---

## Part 0 — Before you start

- [ ] The latest `dev` is deployed. Check the migration level (expect `2026100402`; `2026100404` once the Tier 3.1 change is deployed; no failures):
  ```bash
  docker exec ibs-postgres psql -U postgres -d ibsdb -Atc \
    "SELECT max(version), count(*) FILTER (WHERE NOT success) FROM flyway_schema_history;"
  ```
- [ ] The deploy log shows the binding rule validated and the BeeSmart merge:
  ```bash
  docker logs --since 2h ibs-api 2>&1 | grep -E "binding rule|beesmart merge|Successfully applied|Started IbsApiApplication"
  ```
  Expected: `binding rule chk_platform_role_no_company validated`, `beesmart merge: … row(s) moved`, `retired company CMP-BSM-001`.

---

## Part A — How to run a script against the production database

The scripts live in the repository (`scripts/db/*.sql`), not on the server. They are **read-only** unless their header says otherwise. Three ways, pick one.

**A1. From your laptop, piping the script over SSH (nothing is copied to the server)**
```bash
cd ~/Desktop/internet-billing-systemb
ssh ibsadmin@92.205.59.234 "docker exec -i ibs-postgres psql -U postgres -d ibsdb -X" \
  < scripts/db/verify_state.sql | tee ~/verify_state_$(date +%F).txt
```

**A2. On the server, after copying the script**
```bash
# laptop
scp scripts/db/verify_state.sql ibsadmin@92.205.59.234:/home/ibsadmin/ibs-api/
# server
cd /home/ibsadmin/ibs-api
docker exec -i ibs-postgres psql -U postgres -d ibsdb -X < verify_state.sql | tee verify_state_$(date +%F).txt
```

**A3. One query, typed directly**
```bash
docker exec ibs-postgres psql -U postgres -d ibsdb -c "SELECT code, slug, is_active FROM companies ORDER BY code;"
```

Notes
- `-i` is required when the script comes from a file or a pipe (`<`); without it nothing runs and nothing is printed.
- `-X` ignores any personal psql settings; add `-v ON_ERROR_STOP=1` to stop at the first error.
- pgAdmin works too: open the file in the Query Tool and press F5. It shows only the **last** result when several statements run together; run them one at a time there.
- Never run a file from `src/main/resources/db/migration/` by hand. Migrations are applied by the app (Flyway) at startup only.

---

## Part B — M6b watch (daily, 2–3 days)

- [ ] **Each day**, run the status check and keep the output:
  ```bash
  ssh ibsadmin@92.205.59.234 "docker exec -i ibs-postgres psql -U postgres -d ibsdb -X" \
    < scripts/db/verify_state.sql | tee ~/verify_state_$(date +%F).txt
  ```
- [ ] **Section 4** ("tables holding rows without a company") may list only:
  `audit_log`, `users`, `pppoe_packages`. Any other table = a screen or job is saving without a company → send the output; do not continue to M6b.
- [ ] The line `users without company that are neither investor nor retired` must be `0`.
- [ ] **Section 5**: quarantine has no `OPEN` rows; company-aware keys `not_validated = 0`.
- [ ] Quick daily one-liner (prints only problem tables; empty output = clean):
  ```bash
  docker exec ibs-postgres psql -U postgres -d ibsdb -At -c "
    SELECT b.t || ': ' || b.n FROM (
      SELECT c.relname::text AS t,
             (xpath('/row/n/text()', query_to_xml(format('SELECT count(*) AS n FROM public.%I WHERE tenant_id IS NULL', c.relname), false, true, '')))[1]::text::bigint AS n
        FROM pg_class c JOIN pg_namespace ns ON ns.oid = c.relnamespace AND ns.nspname = 'public'
        JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'tenant_id' AND NOT a.attisdropped
       WHERE c.relkind = 'r') b
     WHERE b.n > 0 AND b.t NOT IN ('audit_log','users','pppoe_packages');"
  ```

**Done when:** three consecutive days with normal use (payments, new customers, tickets, expenses, SMS) and no unexpected table.

---

## Part C — Switch RBAC to SHADOW

`RBAC_ENFORCEMENT` accepts exactly `OFF`, `SHADOW` or `ENFORCE`. **Any other value stops the app at startup** (`Invalid rbac.enforcement=…`). SHADOW blocks nothing.

### C1. Let the container receive the setting (one time)

The server's `docker-compose.yml` is edited by hand and does not yet pass the RBAC variables to the app.

- [ ] Back up the file:
  ```bash
  cd /home/ibsadmin/ibs-api && cp docker-compose.yml docker-compose.yml.bak-$(date +%F)
  ```
- [ ] Under `services: → ibs-api: → environment:` add these two lines (same indentation as the other entries, e.g. after `HOTSPOT_BRANDING_BASE_URL`):
  ```yaml
        RBAC_ENFORCEMENT: ${RBAC_ENFORCEMENT:-OFF}
        RBAC_ENFORCE_MODULES: ${RBAC_ENFORCE_MODULES:-}
  ```
- [ ] Check the file still parses and shows the default:
  ```bash
  docker compose config ibs-api | grep RBAC_
  # RBAC_ENFORCE_MODULES: ""
  # RBAC_ENFORCEMENT: "OFF"
  ```

### C2. Turn SHADOW on

- [ ] Add the setting to the server's `.env` (same directory):
  ```bash
  cd /home/ibsadmin/ibs-api
  grep -q '^RBAC_ENFORCEMENT=' .env && sed -i 's/^RBAC_ENFORCEMENT=.*/RBAC_ENFORCEMENT=SHADOW/' .env || echo 'RBAC_ENFORCEMENT=SHADOW' >> .env
  grep '^RBAC_' .env
  ```
- [ ] Recreate only the app container (about 1 minute of restart):
  ```bash
  docker compose up -d --no-deps ibs-api
  ```
- [ ] Confirm it started and received the value:
  ```bash
  docker logs --since 3m ibs-api 2>&1 | grep -E "Started IbsApiApplication|Invalid rbac.enforcement|APPLICATION FAILED"
  docker exec ibs-api env | grep '^RBAC_'          # RBAC_ENFORCEMENT=SHADOW
  docker ps --filter name=ibs-api --format '{{.Status}}'   # "Up …", and the time keeps growing
  ```
- [ ] Use the app for a minute (open a few screens), then confirm decisions are being logged:
  ```bash
  docker logs --since 5m ibs-api 2>&1 | grep -c "RBAC_SHADOW"      # a number above 0
  ```

**If the app does not start:** set `RBAC_ENFORCEMENT=OFF` in `.env` and run `docker compose up -d --no-deps ibs-api` again. That is also the way to switch SHADOW off at any time.

### C3. Collect the would-be denials (daily during the soak)

Each gated request logs one line: `RBAC_SHADOW decision=ALLOW|DENY role=… menu=… action=… path=…`. Only `DENY` matters.

- [ ] Save the day's denials (container logs rotate, so keep your own copy):
  ```bash
  mkdir -p ~/rbac-shadow
  docker logs --since 24h ibs-api 2>&1 | grep "RBAC_SHADOW decision=DENY" > ~/rbac-shadow/$(date +%F).log
  wc -l ~/rbac-shadow/$(date +%F).log
  ```
- [ ] Summarise them by role, permission and endpoint (ids in paths collapsed):
  ```bash
  sed -E 's/.*RBAC_SHADOW //; s/ requestId=.*//; s#/[0-9a-fA-F-]{8,}#/{id}#g; s#/[0-9]+#/{n}#g' ~/rbac-shadow/*.log \
    | sort | uniq -c | sort -rn | head -50
  ```
- [ ] Send the summary weekly. Each distinct line is classified as either
  **a real violation** (the role should not do that: nothing to fix) or
  **a catalog gap** (the role should be allowed: fixed with a new seed migration).

**Done when:** one full billing cycle has passed (it must include a month-end run) and every distinct `DENY` line is classified. Only then is a module switched to `ENFORCE`, one at a time, in this order: systemsetup → finance → vouchers → customers → network.

---

## Part E — Company binding log (after the Tier 3.1 deploy)

From this deploy the app tells the database which company each piece of work belongs to. It runs in `LOG` mode: nothing is blocked. Work that reaches the database **without** a company is logged once per origin.

- [ ] After the deploy, confirm the mode and that the app started:
  ```bash
  docker logs --since 10m ibs-api 2>&1 | grep -E "\[Tenancy\]|Started IbsApiApplication|Invalid tenancy"
  # [Tenancy] tenancy.strict-binding=LOG
  ```
- [ ] Weekly, collect the origins that work without a company and send the list:
  ```bash
  docker logs --since 168h ibs-api 2>&1 | grep "TENANCY_UNBOUND" | sed -E 's/.*TENANCY_UNBOUND //' | sort | uniq -c | sort -rn
  ```
  `caller=none` lines (hotspot portal, payment callbacks, background threads) are the expected to-do list.
  A `caller=authenticated` line is a defect: send it the same day.
- [ ] Switch it off only if asked (`OFF` sends nothing to the database). The server's `docker-compose.yml` needs this line under `ibs-api: → environment:` first, then set the value in `.env` and recreate the app as in C2:
  ```yaml
        TENANCY_STRICT_BINDING: ${TENANCY_STRICT_BINDING:-LOG}
  ```
  Accepted values: `OFF`, `LOG`, `ENFORCE`. **Any other value stops the app at startup.** Do not use `ENFORCE` yet.

New behaviour users may notice: a SYSADMIN viewing **all companies** who creates an expense or a package is asked to choose a company first ("Choose the company this record belongs to.").

---

## Part F — Hotspot router identity (deployed 2026-10-05)

Each router gets its own login page carrying a signed router id; the purchase page then knows the router and its company for certain and shows that company's name. Routers that still have the old page keep working and are logged.

**F1. Server settings (done at deploy)**
`HOTSPOT_ROUTER_SIGNING_KEY` in `.env` (keep a copy in the password store: if it is lost or changed, every router page must be issued again), and in `docker-compose.yml` under `ibs-api: → environment:` the lines for `HOTSPOT_ROUTER_SIGNING_KEY`, `HOTSPOT_ROUTER_ID_MODE` (default `ACCEPT`), `HOTSPOT_ROUTER_HOST_CHECK` (default `LOG`), `HOTSPOT_PORTAL_BASE_URL`.
```bash
docker logs --since 10m ibs-api 2>&1 | grep "hotspot.router-id.mode"
# [Hotspot] hotspot.router-id.mode=ACCEPT signingKey=set
```

**F2. Per router (one at a time, a quiet hour)**
- [ ] In the dashboard: Network > Routers (Edge), the router's **Action** menu (⋯) > **Download hotspot login page**. It saves `login.html`, signed for that router only (never upload it to another router). SYSADMIN, company admin or management. (Without the dashboard: `GET /api/v1/network-devices/{id}/hotspot-login-page` with an admin token.)
- [ ] Keep a copy of the router's current `hotspot/login.html`, then upload the new file in its place (WinBox → Files), or run the maintenance action "Sync hotspot files" if `HOTSPOT_BRANDING_BASE_URL` is set.
- [ ] Connect a phone to that hotspot: the purchase page must show the company's name and its packages. Buy the cheapest package once.

**F3. Watch**
```bash
docker logs --since 24h ibs-api 2>&1 | grep -E "HOTSPOT_LEGACY_ROUTER_RESOLUTION|HOTSPOT_HOST_MISMATCH|Refused portal request" | sed -E 's/^.{60}//' | sort | uniq -c
```
- `HOTSPOT_LEGACY_ROUTER_RESOLUTION router=…`: that router still serves the old page.
- `HOTSPOT_HOST_MISMATCH`: a customer's address is outside the hotspot subnet recorded for the router. Usually the recorded subnet is wrong: correct it on the router's record.
- `Refused portal request`: a wrong or copied router id. Send it if it repeats.

**F4. Later, only when the legacy line has not appeared for a week:** set `HOTSPOT_ROUTER_ID_MODE=REQUIRE` and, if F3 showed no mismatches, `HOTSPOT_ROUTER_HOST_CHECK=ENFORCE`, then recreate the app as in C2. To go back, set `ACCEPT` / `LOG`.

Accepted values: mode `OFF`, `ACCEPT`, `REQUIRE`; host check `OFF`, `LOG`, `ENFORCE`. **Any other mode value stops the app at startup**, as does `REQUIRE` without a key.

---

## Part G — Payment accounts

**G1. Right after a deploy: are the companies ready?**
```bash
docker logs --since 10m ibs-api 2>&1 | grep -E "Payment-account startup validation|PAYMENT_ACCOUNT_NOT_READY"
```
Expected: `… CMP-BDK-001 ready (MPESA PAYBILL 4328053)`, the same for Adrinold, and `finished: N of M active companies ready`.
- `PAYMENT_ACCOUNT_NOT_READY company=CMP-BST-001 problem="No default active PAYBILL or TILL payment account"` is expected until BeeSmart's account is added (G2).
- `problem="The … is missing or cannot be read"` for Bedak or Adrinold means `ENCRYPTION_SECRET_KEY` on the server is not the key the credentials were saved with. **Do not continue; send the line.** Customers of that company cannot pay until it is fixed.
- If the deploy itself fails with `active short codes used more than once`, two active accounts share a paybill / till number: send the message.

The same answer is available at `GET /api/v1/companies/payment-readiness`.

**G2. Give a company its payment account (BeeSmart now, any new company later)**
- [ ] Dashboard → System → Companies → the company → Add payment account. Enter the paybill (or till) number, **consumer key, consumer secret and passkey** from Safaricom's Daraja portal. The first account becomes the default.
- [ ] Press "Test" on the company: it asks Safaricom for a token with those credentials.
- [ ] Run G1's readiness check again: the company must now be `ready`.
- [ ] Buy the cheapest package once on one of that company's hotspots.

No environment variable and no restart is needed. To replace a credential later, edit the account and enter only the value that changed.

---

## Part H — The application stops connecting as a privileged database user (deploy alone)

> **Never copy the repository's `docker-compose.yml` over the server's.** The server file is its own file; edit it in place and keep a copy first (`cp docker-compose.yml docker-compose.yml.bak.$(date +%Y%m%d-%H%M%S)`).
> On 2026-10-06 replacing it stopped production: settings in `.env` no longer reached the application (`TV_PORTAL_TOKEN_SECRET must be set…`).
> If it happens again: `ssh ibsadmin@92.205.59.234 'bash -s' < scripts/ops/compose_recover.sh`. The server now also has `docker-compose.override.yml`, which hands every `.env` setting to `ibs-api`; leave it there.

Checked on production 2026-10-05: the application connects as `postgres`, a superuser. Nothing is wrong today, but database row security cannot protect anything while that is so. After this part the application connects as `ibs_app` (may only read and write rows) and migrations run as `ibs_migrator`.

Rehearsed on the local production copy: the application started and served every screen, payment callback and RADIUS request as `ibs_app` with no permission error. Not rehearsed: the scheduled jobs (they are switched off on the copy), so watch the log for the first day (H5).

Nothing here changes data. Each step can be undone (H6). All commands are run from your laptop, in `~/Desktop/internet-billing-systemb`, exactly as written.

**How the scripts get run.** The two SQL scripts (`scripts/db/r0_create_roles.sql`, `scripts/db/d3_transfer_ownership.sql`) are not migrations: a deploy never runs them. The commands in H2 and H3 send each script from your laptop straight into the production database over SSH (`< scripts/db/…` at the end of the line); nothing is copied to the server. So before you start:
```bash
cd ~/Desktop/internet-billing-systemb && ls scripts/db/r0_create_roles.sql scripts/db/d3_transfer_ownership.sql && ssh ibsadmin@92.205.59.234 'docker ps --filter name=ibs-postgres --format "{{.Names}} {{.Status}}"'
```
Expected: the two file names, then `ibs-postgres Up …`. Do H1 to H5 in one sitting, in order; do not deploy anything else in between.

**If the application does not start during this part** (log: `password authentication failed for user "postgres"`): the new users' passwords are in `.env` but their names are not, so it logs in as the old user with a new password. This happened on 2026-10-06, when the server's compose file was replaced by the repository's between H1 and H4. One command from the laptop looks at what is in place and either finishes the switch or goes back, whichever is safe; it changes only `.env` and restarts only `ibs-api`:
```bash
cd ~/Desktop/internet-billing-systemb && ssh ibsadmin@92.205.59.234 'bash -s' < scripts/ops/d3_recover.sh
```

**Before H4, run H3's second command again** if any deploy happened since H3: a table created by a later migration still belongs to the old user until it is handed over.

**H1. Passwords for the new users (kept only in the server's `.env`)**
```bash
ssh ibsadmin@92.205.59.234 'cd /home/ibsadmin/ibs-api && cp .env .env.bak-d3 && for v in DB_APP_PASSWORD DB_MIGRATOR_PASSWORD IBS_RADIUS_PASSWORD IBS_READONLY_PASSWORD; do grep -q "^$v=" .env || echo "$v=$(openssl rand -hex 24)" >> .env; done; grep -c "_PASSWORD=" .env'
```

**H2. Create the users** (safe to run again)
```bash
ssh ibsadmin@92.205.59.234 'cd /home/ibsadmin/ibs-api && p(){ grep "^$1=" .env | cut -d= -f2-; } && docker exec -i ibs-postgres psql -U postgres -d ibsdb -X -v ON_ERROR_STOP=1 -v app_password="$(p DB_APP_PASSWORD)" -v migrator_password="$(p DB_MIGRATOR_PASSWORD)" -v radius_password="$(p IBS_RADIUS_PASSWORD)" -v readonly_password="$(p IBS_READONLY_PASSWORD)" -v db_name=ibsdb' < scripts/db/r0_create_roles.sql
```
Expected last lines: `ibs_app | f | f | t` and `ibs_migrator | f | t | t`.

**H3. Keep a copy of the structure, then hand the tables to `ibs_owner`** (safe to run again; owners and grants only)
```bash
ssh ibsadmin@92.205.59.234 'docker exec ibs-postgres pg_dump -U postgres -d ibsdb --schema-only > ~/ibsdb-structure-before-d3.sql && ls -la ~/ibsdb-structure-before-d3.sql'
```
```bash
ssh ibsadmin@92.205.59.234 "docker exec -i ibs-postgres psql -U postgres -d ibsdb -X -v ON_ERROR_STOP=1" < scripts/db/d3_transfer_ownership.sql
```
Expected: `NOTICE:  D3: … object(s) now owned by ibs_owner`. The application keeps running as before: a superuser is not affected by who owns the tables.

**H4. Switch the application** (about one minute of restart; choose a quiet hour)
- [ ] In the server's `docker-compose.yml`, under `ibs-api: → environment:`, replace the two lines `SPRING_DATASOURCE_USERNAME` and `SPRING_DATASOURCE_PASSWORD` with these five (same indentation):
  ```yaml
        SPRING_DATASOURCE_USERNAME: ${DB_APP_USERNAME:-${DB_USERNAME}}
        SPRING_DATASOURCE_PASSWORD: ${DB_APP_PASSWORD:-${DB_PASSWORD}}
        SPRING_FLYWAY_URL: ${SPRING_DATASOURCE_URL:-jdbc:postgresql://127.0.0.1:5433/ibsdb}
        SPRING_FLYWAY_USER: ${DB_MIGRATOR_USERNAME:-${DB_USERNAME}}
        SPRING_FLYWAY_PASSWORD: ${DB_MIGRATOR_PASSWORD:-${DB_PASSWORD}}
  ```
  If the server's `SPRING_DATASOURCE_URL` line shows a different address, use that same address in `SPRING_FLYWAY_URL`.
- [ ] Name the two users and restart the application only:
  ```bash
  ssh ibsadmin@92.205.59.234 'cd /home/ibsadmin/ibs-api && grep -q "^DB_APP_USERNAME=" .env || printf "DB_APP_USERNAME=ibs_app\nDB_MIGRATOR_USERNAME=ibs_migrator\n" >> .env; docker compose up -d --no-deps ibs-api'
  ```

**H5. Confirm**
```bash
ssh ibsadmin@92.205.59.234 'sleep 90; docker logs --since 3m ibs-api 2>&1 | grep -E "Started IbsApiApplication|APPLICATION FAILED|permission denied|must be owner|is superuser|has BYPASSRLS"'
```
Expected: one line, `Started IbsApiApplication`. Then in pgAdmin:
```sql
SELECT a.usename AS connects_as, r.rolsuper AS is_superuser, r.rolbypassrls AS bypasses_row_security, count(*) AS connections
  FROM pg_stat_activity a JOIN pg_roles r ON r.rolname = a.usename
 WHERE a.datname = current_database() AND a.application_name ILIKE '%JDBC%'
 GROUP BY 1, 2, 3;
```
Expected: `ibs_app | false | false`. For the first day, twice:
```bash
ssh ibsadmin@92.205.59.234 'docker logs --since 12h ibs-api 2>&1 | grep -ciE "permission denied|must be owner"'
```
Expected: `0`. Any other number: run it without `-c` and send the lines.

**H6. Going back** (if the application does not start, or permission errors appear)
```bash
ssh ibsadmin@92.205.59.234 'cd /home/ibsadmin/ibs-api && sed -i "s/^DB_APP_/#DB_APP_/; s/^DB_MIGRATOR_/#DB_MIGRATOR_/" .env && docker compose up -d --no-deps ibs-api'
```
This switches off all four new settings (both user names and both passwords: they only work together), so the application connects as before. The users and the ownership change can stay; they harm nothing. To switch on again later:
```bash
ssh ibsadmin@92.205.59.234 'cd /home/ibsadmin/ibs-api && sed -i "s/^#DB_APP_/DB_APP_/; s/^#DB_MIGRATOR_/DB_MIGRATOR_/" .env && docker compose up -d --no-deps ibs-api'
```

---

## Part I — "All companies" becomes read-only for company data

A system administrator viewing all companies may read everything, but must select a company before changing a company's data. The dashboard asks for the company; the backend refuses a change that arrives without one. It ships switched to `LOG`: nothing is refused yet.

**I1. After the deploy** — add this line to the server's `docker-compose.yml` under `ibs-api: → environment:` (next to `TENANCY_STRICT_BINDING`), then confirm the mode:
```yaml
      TENANCY_COMPANY_REQUIRED_WRITES: ${TENANCY_COMPANY_REQUIRED_WRITES:-LOG}
```
```bash
ssh ibsadmin@92.205.59.234 'docker logs --since 10m ibs-api 2>&1 | grep "company-required-writes"'
```
Expected: `[Tenancy] tenancy.company-required-writes=LOG`.

**I2. Watch for a few days of normal use** (create, edit and delete things as a system administrator, both with a company selected and on "all companies"):
```bash
ssh ibsadmin@92.205.59.234 'docker logs --since 72h ibs-api 2>&1 | grep "COMPANY_REQUIRED would-refuse" | sed -E "s/.*would-refuse //; s/ user=.*//" | sort | uniq -c'
```
Each line is an action that would be refused. Send the list: every line is either a form that still needs the "choose a company" prompt, or a platform action that must be marked as one.

**I3. Switch on, only when I2 has printed nothing for three days**
```bash
ssh ibsadmin@92.205.59.234 'cd /home/ibsadmin/ibs-api && (grep -q "^TENANCY_COMPANY_REQUIRED_WRITES=" .env && sed -i "s/^TENANCY_COMPANY_REQUIRED_WRITES=.*/TENANCY_COMPANY_REQUIRED_WRITES=ENFORCE/" .env || echo "TENANCY_COMPANY_REQUIRED_WRITES=ENFORCE" >> .env) && docker compose up -d --no-deps ibs-api && sleep 90 && docker logs --since 3m ibs-api 2>&1 | grep -E "company-required-writes|Started IbsApiApplication|APPLICATION FAILED"'
```
Expected: `tenancy.company-required-writes=ENFORCE` and `Started IbsApiApplication`.

**I4. Going back**
```bash
ssh ibsadmin@92.205.59.234 'cd /home/ibsadmin/ibs-api && sed -i "s/^TENANCY_COMPANY_REQUIRED_WRITES=.*/TENANCY_COMPANY_REQUIRED_WRITES=LOG/" .env && docker compose up -d --no-deps ibs-api'
```

---

## Part D — What to send back

- [ ] Day 1: output of Part 0 and the first `verify_state` file.
- [ ] Daily (M6b watch): the one-liner result, or "clean".
- [ ] Weekly (SHADOW): the denial summary from C3.
- [ ] Anything unexpected: the exact command and its output.

## Part J — Setting up an investor

Needs backend with `V2026100601` and `V2026100602`, and the frontend with Finance > Investors. Deploy the backend alone first (it touches where ledger entries are written); with no investor set up it changes no figure.

After the backend deploy, check once:

```bash
docker logs --since 10m ibs-api 2>&1 | grep -E "Successfully applied|investor register|Migration .* failed"
```

Expected: `Successfully applied 2 migrations … now at version v2026100602` (three if `2026100504` was still pending). A line saying the investor tables are not empty means somebody added rows by hand: stop and send it.

Then, in the dashboard, for each investor:

1. **Register** (SYSADMIN): Finance > Investors > Register investor. Name, contact, phone. The code (`INV-000001`) is issued automatically.
2. **Choose the company** in the company switcher (top bar). Everything below belongs to one company.
3. **Agreement** (SYSADMIN): open the investor > New agreement. Name it after the router group ("Westlands routers"), set the start date, and the monthly maintenance charge: hotspot as % of revenue (e.g. 3), PPPoE as KSh per active subscriber (e.g. 25). Routers on different terms get their own agreement.
4. **Routers** (SYSADMIN, or that company's admin): open the investor > Assign router. Choose the agreement, the router and the date ownership starts. A router has one owner at a time; to hand it over, end the current ownership first, then assign it.
5. **Login** (SYSADMIN): System > Users. For a new account choose the Network Partner role and pick the investor. For the two accounts that already exist (`STEFANO`, `inv_bedak_004`), open the account and link it. The investor must sign out and in again.

What happens then:
- Every payment through an owned router is credited to its owner from the start date. Payments before that date are not changed.
- On the 1st of each month a statement is made per agreement for the month that ended. To make it earlier: Finance > Investors > Month-end statements (a month that has ended; an agreement that already has a statement is skipped).
- The investor's login shows their routers, revenue, agreements and statements, and nothing of anyone else's.

Check after the first assignment (pgAdmin, one statement):

```sql
SELECT i.code, i.legal_name, c.code AS company, a.agreement_code, nd.name AS router, o.start_date,
       (SELECT count(*) FROM account_postings p WHERE p.investor_agreement_id = a.id) AS entries_credited
  FROM router_ownership_history o
  JOIN investors i ON i.id = o.investor_id
  JOIN investor_agreements a ON a.id = o.agreement_id
  JOIN companies c ON c.id = o.tenant_id
  JOIN network_device nd ON nd.id = o.router_id
 WHERE o.end_date IS NULL
 ORDER BY i.code, nd.name;
```

One row per owned router. `entries_credited` starts at 0 and grows with each payment through that router.

---

## Part K — Releasing a row-security wave

A wave makes the database itself keep each company's rows apart for one module. Each wave is one migration file and is deployed **alone**. Wave 1 is finance: `V2026100802__row_security_wave1_finance.sql`.

**Before** (once per wave): the foundation `V2026100701` is live, and the list of work with no company has been checked against the wave's tables:

```bash
docker logs --since 72h ibs-api 2>&1 | grep -o 'TENANCY_UNBOUND origin="[^"]*" caller=[a-z]*' | sort | uniq -c | sort -rn
```

**Release:** commit the wave's migration file on its own and deploy. Then:

```bash
docker logs --since 10m ibs-api 2>&1 | grep -E "ROW_SECURITY|Successfully applied|Migration .* failed"
```

Expected for wave 1: `Successfully applied 1 migration … v2026100802` and `ROW_SECURITY tables_secured=8 tables_open=46` (the eighth is `tenant_role_permissions`, secured since 3 October).

**Before the deploy, write down** (or screenshot) the figures on each screen of the module, so there is something to compare with: for finance, the Executive Dashboard cards, the trial balance (debits, credits, number of accounts) and the Chart of Accounts totals.

**Check the same hour**, as a company admin and as SYSADMIN (all companies, then inside one company): Finance dashboard, Chart of Accounts, Expenses, Statements, Invoices, M-Pesa Reconciliation. Figures must be the same as before the deploy. An empty or zero panel where there was a figure before is a defect, even if the rest of the page looks right (2026-10-08: the trial balance was empty while revenue was correct). Then make one real payment (hotspot, any amount) and see it under Payments.

**Watch for two days:**

```bash
docker logs --since 24h ibs-api 2>&1 | grep -c "row-level security"
```

Must be 0. A hit is a piece of work writing a finance row with no company, or for another company: send the line (it names the table).

**If a finance screen is empty or a payment does not post**, switch the one table back; no deploy, takes effect at once, and the application's own company checks stay in force. In pgAdmin, one statement per table, for example:

```sql
CALL app.unsecure_tenant_table('account_postings');
```

The seven tables of wave 1 are `account_postings`, `expenses`, `invoices`, `statements`, `refunds`, `write_offs`, `service_credits`. Then send the log line and what you saw. To switch it on again after the fix: `CALL app.secure_tenant_table('account_postings');` (and for the ledger also `CALL app.allow_investor_read('account_postings', 'investor_id');`).

---

## Do not

- Do not set `RBAC_ENFORCEMENT=ENFORCE` or fill `RBAC_ENFORCE_MODULES` during the soak.
- Do not edit or re-run migration files by hand, and never run `flyway repair`.
- Do not run payment or router actions from a test session against production to "generate log lines".
