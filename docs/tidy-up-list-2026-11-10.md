# Areas that need tidying (10 Nov 2026)

_Updated after the review "Review of tidy-up fixes A2–C5": the review's unverified points are checked against the code below. **Done** marks work already on a branch._

Found while reviewing hotspot logouts, router restarts and the customer-care work. Each item has
what we saw, why it matters, and a suggested fix. Priority: **High** costs customers or money now;
**Medium** causes wrong numbers or extra support work; **Low** is housekeeping.

---

## A. Routers and sites

### A1. Power cuts at the Kona Mbaya / Ujamaa / Consolata sites (High)
- **Seen:** 8–15 router restarts per router in the week to 9 Nov. The health checker confirmed
  them as real power loss (the router's uptime reset). Seven routers went off in the same minutes,
  and BEDAK-UJAMAA 2 went off 4 times between 23:50 and 00:18 on 8–9 Nov. About 5,500 sessions
  were dropped, and 68% of them did not come back within 30 minutes.
- **Why:** every restart signs out everyone on the router and loses sales while it is down.
- **Fix:** a small DC UPS for the router, the access points and the Tendas at each site, starting with
  BEDAK-UJAMAA 2, BEESMART B-KONAMBAYA, BEDAK-KONA MBAYA, the two Ujamaa 1 routers and the two
  Consolata routers. Check that the outage give-back is crediting customers on these routers.

### A2. Settings in the setup script only reach new routers (High) — **Done for keepalive and logs**
- **Seen:** the keepalive fix went only into the setup script, so the 16 running routers kept the
  2-minute default.
- **Done (branch `fix/hotspot-keepalive`):** the existing **Reprovision Router** action now also sets
  `idle-timeout=none keepalive-timeout=30m` on every hotspot user profile, plus the log rules from
  A4. Pressing Reprovision on each router brings them over, BEDAK-UJAMAA 1 included, with no
  password needed. Reprovision is non-destructive: no reset, no user wipe.
- **The review, checked against the code:**
  - **30 minutes and the 1-hour lease:** agreed, which is why it is 30 minutes and not 1 day.
  - **Time-based packages:** not a risk. RADIUS gets a fixed `Expiration` and a `Session-Timeout`
    counted to that moment (`HotspotRadiusService`), so staying logged in while asleep charges
    nobody.
  - **RADIUS Idle-Timeout overriding the profile:** sent only when a package sets
    `idle_timeout_seconds`, and the 10 Nov query found none that do.
  - **mac-cookie: not adopted.** Our hotspot already signs a returning device back in by MAC
    (`login-by=...,mac` with RADIUS checking the MAC), so a phone asleep overnight is signed in
    again without the portal. RADIUS can refuse it once the package ends or moves to another
    device. A mac-cookie would sign the old device back in with the voucher code after
    staff moved the purchase to another phone, which undoes "one device per purchase" and the
    device correction. The review's `login-by=http-chap,http-pap,cookie,mac-cookie` would also
    drop `mac`, and TVs and the sign-in after payment stop working without it.
- **Still to build:** a read-only settings check over every router (keepalive, `login-by`, log
  rules, NTP, RADIUS) that reports any router that differs, using the shared connection from A4.

### A3. Router clocks (Low) — **already in place; my first note was wrong**
- **Correction:** NTP is already handled. The setup script and the Reprovision and "Sync router
  time" actions set the time zone and point routers at Cloudflare by address (162.159.200.1,
  162.159.200.123), then `0.ke.pool.ntp.org` (`RouterTimeServers`). LAN watch also repairs a
  router whose clock has not synchronised. These servers are reached over the WAN, not the tunnel,
  so the review's WireGuard/NTP deadlock does not apply.
- **Why clocks matter here (the review asked):** router time does reach radacct. In the
  23 Oct Adrinold incident, start and update times followed the router's clock (`Event-Timestamp`),
  4h57m behind. So the review's guess that FreeRADIUS uses its own clock does not hold for our
  routers.
- **The 5–8 minute Westlands lag:** still unexplained. Check those routers' clocks against the
  server: `/system clock print` and `/system ntp client print`.
- RouterOS 6 syntax: not needed, because the setup script refuses RouterOS older than 7.14.

### A4. The backend logs in to each router every few seconds (Medium) — **log workaround done**
- **Seen:** Adrinold's log is full of `user admin logged out from 10.8.0.1 via api`, about every
  5–30 seconds. Many services open their own connection: telemetry, live view, uplink, LAN watch,
  IP pool probe, inspection and sessions.
- **Log workaround (done, same branch, through Reprovision and the setup script):** 5000 log
  lines; the default rule becomes `info,!account,!hotspot`; and `topics=hotspot` gets its own rule
  in the same log. API sign-ins (`system,info,account`) stay out, and every hotspot line stays in,
  even if some carry `account` as the review says. Adrinold's actual logout line was
  `hotspot,info,debug` with no `account`. Everything stays visible in `/log print`, which a separate
  memory buffer would not be.
  On a router not yet reprovisioned, paste:
  ```
  /system logging action set [find name=memory] memory-lines=5000
  /system logging set [find where action=memory and topics="info"] topics=info,!account,!hotspot
  /system logging add topics=hotspot action=memory
  ```
- **Separate API user:** routers linked by the setup script already use their own API user
  (`ibs-api-policy` group, no reboot, no WinBox). Adrinold shows `admin` because it was linked by
  hand before the setup script existed. Re-link such routers, or give them the same user.
- **Shared connection (to build):** one reused connection per router through
  `MikrotikClientManager`, with commands queued (a RouterOS API connection is one socket) and a
  reconnect after a tunnel drop.
- **Later:** send hotspot logs to a syslog on the server so they are never lost.

### A5. Devices that drop and reconnect over and over (Low)
- **Seen:** one phone (`CA:3D:B2:77:B0:4D`, BEDAK-UJAMAA 1) made 1,065 sessions of about 18
  seconds between 3 and 7 Nov.
- **End reason (the review asked):** all of them ended `Lost-Carrier`. The 10 Nov query was filtered
  on that cause, so this points to radio or the address, not a billing loop. Session-Timeout or
  Admin-Reset would have pointed at billing. Likely causes are the edge of coverage, or the phone
  moving between two Tendas and changing address.
- **Fix:** a weekly list of the devices with the most drops, with the end reason, on the router
  monitoring page.

---

## B. IP management

### B1. The IP Pools page has never shown anything (Medium)
- **Seen:** `/network/ip-pools` says "0 address pools". Nothing in the backend ever inserts into
  `network_ip_pool`: no setup step, no API, no migration. The page and its usage probe work,
  but only on rows that are never created.
- **Design (adopting the review):**
  - **Source:** read `/ip pool` from each router on the telemetry schedule, plus a sync as soon
    as a router finishes setup. The backfill is then the same code.
  - **Key:** `(network_device_id, pool_name)`. The table already has `network_device_id`. Every
    router has `hs-pool` 10.50.50.10–254, so add the router id and name to `IpPoolResponse` and the
    frontend `IpPool` type (`lib/types/api.ts`, which has no router field), and a router column on
    the page.
  - **Usage:** count RADIUS sessions per router (NAS), because the ranges overlap. The DTO already
    has `NO_NAS_SCOPE` and `POOL_NOT_LINKED`.
  - **Tunnel range** 10.8.16.1–10.8.239.254: one row by migration, not from routers.
  - **Read-only page:** no hand-added pools, or the page and the router would disagree.
  - **Also affected:** `customers/bindings` calls `getIpPools()` too.

### B2. Hotspot pool size against private MACs (Low)
- 245 addresses with a 1-hour lease. Watch it once B1 shows usage. A bigger range means changing the
  hotspot address, the DHCP network and the hotspot profile, not only the pool. Keep the lease
  longer than the keepalive (A2).

---

## C. Code and repository

### C1. Tests and migrations are ignored by git (Medium)
- **Checked:** `.gitignore` ignores `src/test/`, `**/test/`, `/docs/`, `**/*.md`,
  `src/main/resources/db/migration/` and every `*.sql`, with `!` lines that try to bring back
  `src/main/resources/db/migration/`. Git cannot bring back a path whose parent is ignored, so
  every new migration still needs `git add -f`.
- **Fix:** keep ignoring dumps and backups (`*.sql` outside the migration folder, `*.dump`,
  `*.backup`). Replace the folder rules with `src/test/**` un-ignored, the migration folder
  un-ignored, and `docs/*` plus `!docs/<shared folders>/`. Then check `git status` shows nothing
  unexpected before committing.

### C2. Pull requests that look conflicted after an earlier one merges (Low)
- **Seen:** PR #404 showed conflicts it didn't really have. The branch already had both parents
  of the #403 merge commit, but not the merge commit itself, so GitHub chose an older base.
  Fixed by merging the latest `dev` into the branch.
- **Fix (process):** once a pull request merges, merge the latest `dev` into the branches built
  on top of it before opening their pull requests.

### C3. Uncommitted work in the main backend checkout (Low)
- **Checked:**
  - `check-immutable-migrations.sh` gains an exceptions list
    (`.github/migration-guard-exceptions.txt`), which currently lets
    `V2026101101__radius_row_security_preparation.sql` change. That *loosens* the migration guard,
    so commit it only through a reviewed pull request, after confirming that version is absent
    from `flyway_schema_history` on production.
  - `AuthServiceLoginTest.java`: 74 lines added, uncommitted.
  - `scripts/db/` (payment audit 01–19, stale payment repair, RLS rehearsal, wave 2/6 SQL): scanned,
    and no phone numbers, M-Pesa receipts or connection strings were found. `mint_token.py` and
    `compare_reads.sh` read a throw-away JWT secret from the environment, and hold none.
- **Fix:** commit them on their own branch, or delete them.

### C4. The same role check is copied into many screens (Low)
- `lib/types/roles.ts` already has `normalizeRole`, `isPlatformAdminRole`, `ROLE_NAME` and
  `canOpenRouters`. Build a `useStaffRole()` hook on these, and use permissions from the editable
  roles (`system/access`) where the backend exposes them, so custom roles work.
- **Backend checked:** PPPoE password reveal is refused for other roles in `SecurityConfig`
  (`SYSADMIN/ADMIN/01/02`, plus a step-up token), and the new device-correction endpoints use
  `@PreAuthorize` with the same roles. Hiding the buttons is only for convenience.

### C5. Old browser data in the frontend build (Low)
- **Checked:** the frontend has both `package-lock.json` (caniuse-lite 1.0.30001810) and
  `pnpm-lock.yaml` (1.0.30001775). `DockerFile` and the CI run `pnpm install --frozen-lockfile`.
- **Fix:** `pnpm dlx update-browserslist-db@latest`, check that `pnpm-lock.yaml` changed, and delete
  `package-lock.json` so the two stop drifting.

### C6. `gh` is not signed in on this computer (Low)
- **Fix:** run `gh auth login` once, so pull request status and checks can be read from the
  terminal.

---

## F. FreeRADIUS server (92.205.59.234, systemd service, not a container)

- **Done 10 Nov:**
  - Session times now come from the server's clock (`event_timestamp_epoch = "%l"`).
  - The duplicate `detail`/`unix` accounting files are no longer written; old files were gzipped
    (1.7 GB to 591 MB).
  - 11 duplicate or unused RADIUS indexes were dropped (branch `fix/radius-index-cleanup`,
    migration V2026111003, a no-op on production).
- **Bursts after power cuts:** requests wait in the `sql` steps while the queries themselves take
  under 2 ms, so they are waiting for a database connection. The pool kept only 3–10
  connections and closed idle ones after 60 seconds. Fix: keep 16 open and never close idle
  ones (pool settings in `mods-enabled/sql`). Postgres allows 100 connections and about 27 are
  in use.
- **To decide:** whether to delete detail files older than 90 days (our retention rule) instead of
  keeping them gzipped. They hold customer MACs and usernames.
- **Watch:** `<queue>` duplicates per day in `radius.log` after the next power cut.

## D. Waiting to be merged, in this order
1. Backend PR #404 `feat/hotspot-usage-validity-device` (conflict fixed 10 Nov). It adds two
   migrations, V2026111001 and V2026111002.
2. Backend `fix/hotspot-keepalive`: setup script and Reprovision (30-minute keepalive, log
   rules). After deploying, press **Reprovision Router** on each of the 16 routers.
3. Frontend `fix/portal-instant-sign-in`, then `feat/customer-care-and-portal`.

## E. Order to work through (from the review, adjusted)
1. A2 keepalive on all 16 routers (merge, then Reprovision each one).
2. A4 log rules (they come with the same Reprovision).
3. C3, then C1.
4. The A2 settings check and the A4 shared connection, together.
5. B1 pool sync.
6. A5 weekly list. Then C4, C5, C2, B2. A3 needs nothing.
