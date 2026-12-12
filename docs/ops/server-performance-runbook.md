# Server performance runbook: DO-18 to DO-22

**Server:** `ibsadmin@92.205.59.234`, compose folder `/home/ibsadmin/ibs-api`. **Written:** 18 Oct 2026.

Each operation stands on its own: do them in any order, on different days if you like. None of them
depends on the pull requests being merged; where a merged change helps, the operation says so.

| Op | What it fixes | Downtime | Best time |
| --- | --- | --- | --- |
| DO-18 | Browsers re-download the whole app on every page (30.9 GB sent by the frontend) | None (Nginx reload) | Any time |
| DO-19 | Postgres on factory defaults; no record of slow queries | 10–20 s: logins, payments and pages pause while Postgres restarts | Quiet hour, e.g. 05:00 |
| DO-20 | API memory has no limit; containers can take each other's memory | About 1 min for the API (part A); part B after a week of readings (decided 18 Oct) | Quiet hour; can share DO-19's window |
| DO-21 | `radpostauth` grows without end (420 158 rows, 75 MB); 89% of logins rejected. Kept 24 h / 30 days / 90 days (decided 18 Oct) | None | Automatic after merge; part B today if you want |
| DO-22 | Routers whose WireGuard tunnel is silent (no remote management, disconnects or checks) | None on the server; the router needs someone on site | When the site technician is available |

Rules used throughout:
- Every command is complete: copy it exactly. Shell commands run on the server as `ibsadmin`;
  SQL runs in pgAdmin on the production database, **one statement per run** (pgAdmin shows only the
  last result).
- Every change starts with a backup in your home folder, and every operation ends with a check and a
  way back.
- Never copy the repository's `docker-compose.yml` onto the server; the server's own files are edited
  in place (lesson of 6 Oct).

---

## DO-18 Nginx: let browsers keep the app's build files

**Why.** Nginx adds `Cache-Control: no-store` to everything it passes to the frontend, including
`/_next/static/`, whose file names change on every build. Every page view therefore downloads every
script and stylesheet again. A separate location for `/_next/static/` lets Next.js's own one-year
cache header through; pages stay `no-store`.

**Downtime:** none. A reload keeps open connections.

### 1. Find the site file

```bash
ls -l /etc/nginx/sites-enabled/
```

The site is the link named exactly `beesmartbedak.com` (the others, `acs.`, `api.` and `webfig.`,
are separate sites and are not touched). Store the real file it points to:

```bash
F=$(readlink -f /etc/nginx/sites-enabled/beesmartbedak.com); echo "$F"
```

Expected: `/etc/nginx/sites-available/beesmartbedak.com`. Confirm it is the site that serves the
dashboard:

```bash
sudo grep -n "server_name\|location / {\|127.0.0.1:3456" "$F"
```

Expected: a `server_name beesmartbedak.com ...` line, exactly one `location / {` and a
`proxy_pass http://127.0.0.1:3456`. Run every following step in the same terminal, because they use
`$F`.

**Found 19 Oct (optional tidy-up, not needed for DO-18).** `sites-enabled` also holds
`api.beesmartbedak.com.pre-api-fix.20260928T175555Z`, an old backup *link* to the same file as
`api.beesmartbedak.com`, so Nginx loads the API site twice. See whether Nginx warns about it:

```bash
sudo nginx -t 2>&1 | tail -5
```

If it shows `conflicting server name "api.beesmartbedak.com"`, remove the extra link (only the link
goes; the file it points to stays), test and reload:

```bash
sudo rm /etc/nginx/sites-enabled/api.beesmartbedak.com.pre-api-fix.20260928T175555Z && sudo nginx -t && sudo systemctl reload nginx
```

### 2. Back it up, outside the Nginx folders

Nginx loads every file in `sites-enabled`, so a copy there would break it.

```bash
sudo cp -a "$F" ~/nginx-site.bak-$(date +%Y%m%d-%H%M) && ls -l ~/nginx-site.bak-*
```

### 3. Check it has not been done already

```bash
grep -c "location / {" "$F"; grep -c "_next/static" "$F"
```

Expected: `1`, then `0`. Anything else: stop and send me the output.

### 4. Write the new block

```bash
cat > /tmp/next-static.conf <<'EOF'
    # Hashed Next.js build files: let browsers keep them (Next.js sends a 1-year immutable header).
    location ^~ /_next/static/ {
        proxy_pass http://127.0.0.1:3456;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
    }

EOF
```

### 5. Put it just above `location / {` and look at the difference

```bash
awk -v blk=/tmp/next-static.conf 'BEGIN{while((getline l < blk)>0) b=b l "\n"} /^[[:space:]]*location \/ \{/ && !done {printf "%s", b; done=1} {print}' "$F" > /tmp/site.new && diff "$F" /tmp/site.new
```

The difference must show only the eight added lines.

### 6. Install, test, reload

```bash
sudo cp /tmp/site.new "$F" && sudo nginx -t && sudo systemctl reload nginx
```

If `nginx -t` reports an error, nothing was reloaded; put the backup back (step **Way back**).

### 7. Check

```bash
JS=$(curl -s https://beesmartbedak.com/login | grep -o '/_next/static/[^"]*\.js' | head -1); echo "$JS"
```
```bash
curl -sI "https://beesmartbedak.com$JS" | grep -i cache-control
```
```bash
curl -sI https://beesmartbedak.com/login | grep -i cache-control
```

Expected: the script shows `public, max-age=31536000, immutable`; the login page still shows
`no-store`. In a browser, the second visit to any page should load far less (DevTools → Network:
scripts "from disk cache").

### Way back

```bash
sudo cp -a "$(ls -t ~/nginx-site.bak-* | head -1)" "$F" && sudo nginx -t && sudo systemctl reload nginx
```

---

## DO-19 Postgres: memory, slow-query log, query statistics

**Why.** Postgres runs on its defaults: 128 MB of cache, no log of slow queries, no per-query
statistics. These four settings give it four times the cache (the server has 3.8 GiB) and record what
is slow, which every later fix is measured against.

| Setting | Now | New |
| --- | --- | --- |
| `shared_buffers` | 128 MB | 512 MB |
| `shared_preload_libraries` | (empty) | `pg_stat_statements` |
| `log_min_duration_statement` | off | 500 ms |
| `track_io_timing` | off | on |

**Downtime:** one Postgres restart, 10–20 seconds. During it the API, FreeRADIUS and payments cannot
reach the database; they reconnect by themselves. Do it at a quiet hour.

### 1. Check the server has room and the extension exists

```bash
free -h
```

`available` should be at least 1 GiB (it was 1.9 GiB on 17 Oct).

```bash
docker exec ibs-postgres sh -c 'ls "$(pg_config --pkglibdir)/pg_stat_statements.so"'
```

It must print the file's path. "No such file": stop and send me the output.

### 2. Back up the current settings file

```bash
cd /home/ibsadmin/ibs-api && sudo cp -a postgres/data/postgresql.auto.conf ~/postgresql.auto.conf.bak-$(date +%Y%m%d-%H%M) && ls -l ~/postgresql.auto.conf.bak-*
```

If the path does not exist, find where the data really is and use that folder instead:

```bash
docker inspect ibs-postgres --format '{{range .Mounts}}{{.Source}} -> {{.Destination}}{{"\n"}}{{end}}'
```

### 3. Write the settings (pgAdmin, as `postgres`, each statement on its own)

`ALTER SYSTEM` cannot run inside a transaction, so run these one at a time:

```sql
ALTER SYSTEM SET shared_buffers = '512MB';
```
```sql
ALTER SYSTEM SET shared_preload_libraries = 'pg_stat_statements';
```
```sql
ALTER SYSTEM SET log_min_duration_statement = '500ms';
```
```sql
ALTER SYSTEM SET track_io_timing = 'on';
```

Nothing changes yet; they take effect at the restart.

### 4. Restart Postgres (quiet hour)

```bash
docker restart ibs-postgres && sleep 10 && docker ps --filter name=ibs-postgres --format '{{.Names}} {{.Status}}'
```

Expected: `ibs-postgres Up 10 seconds (healthy)` (it may say `health: starting` for a few seconds).

### 5. Turn on the statistics (pgAdmin)

```sql
CREATE EXTENSION IF NOT EXISTS pg_stat_statements;
```

### 6. Check

```sql
SELECT name, setting, unit FROM pg_settings WHERE name IN ('shared_buffers','shared_preload_libraries','log_min_duration_statement','track_io_timing');
```

Expected: `shared_buffers` 65536 (×8 kB = 512 MB), `pg_stat_statements`, 500, on.

```bash
docker logs ibs-api --since 5m 2>&1 | grep -ciE "connection.*(refused|closed)|HikariPool.*(failed|exception)"
```

A few lines right after the restart are normal; run it again after 2 minutes: it should not grow.

```sql
SELECT reply, max(authdate) AS last_seen FROM radpostauth WHERE authdate > now() - interval '15 minutes' GROUP BY reply;
```

Expected: an `Access-Accept` seen within the last few minutes (FreeRADIUS is working again).

After a day, the slowest queries:

```sql
SELECT calls, round(mean_exec_time::numeric, 1) AS mean_ms, round(total_exec_time::numeric / 1000, 1) AS total_s, left(query, 150) AS query FROM pg_stat_statements ORDER BY total_exec_time DESC LIMIT 20;
```

Send me that result; it shows what to fix next.

### Way back

If Postgres starts but you want the old settings (pgAdmin, one at a time, then step 4 again):

```sql
ALTER SYSTEM RESET shared_buffers;
```
```sql
ALTER SYSTEM RESET shared_preload_libraries;
```
```sql
ALTER SYSTEM RESET log_min_duration_statement;
```
```sql
ALTER SYSTEM RESET track_io_timing;
```

If Postgres does **not** start after step 4 (status keeps restarting), put the backed-up file back and
start it:

```bash
cd /home/ibsadmin/ibs-api && sudo cp -a "$(ls -t ~/postgresql.auto.conf.bak-* | head -1)" postgres/data/postgresql.auto.conf && docker restart ibs-postgres
```
```bash
docker logs ibs-postgres --tail 30
```

---

## DO-20 API memory limit (part A) and container limits (part B, optional)

**Why.** The API starts with no memory limit, so Java sizes itself from the whole server; on 17 Oct it
used 768 MiB and swap was in use. Part A caps the Java heap and makes the API restart cleanly if it ever
runs out, instead of slowing everything down. Part B caps each container so one cannot starve the
others; do it only after a week of readings (step B1), because a limit set too low makes Docker kill
that container.

**Downtime:** part A about 1 minute (the API container is recreated). Part B: each container you limit
is recreated (Postgres: same 10–20 s as DO-19; do them together).

### Part A: Java heap limit

**A1. Back up the server's `.env`**

```bash
cd /home/ibsadmin/ibs-api && cp -a .env ~/ibs-api.env.bak-$(date +%Y%m%d-%H%M) && ls -l ~/ibs-api.env.bak-*
```

**A2. Check it is not set already**

```bash
cd /home/ibsadmin/ibs-api && grep -n "JAVA_TOOL_OPTIONS" .env; grep -n "env_file" docker-compose.override.yml
```

Expected: nothing for the first; `env_file` found in the override (it passes `.env` to the API, set up
6 Oct). If `JAVA_TOOL_OPTIONS` already exists, stop and send me the line.

**A3. Add the setting**

```bash
cd /home/ibsadmin/ibs-api && printf '\n# DO-20: Java heap at most 768 MB; restart cleanly when it runs out\nJAVA_TOOL_OPTIONS=-Xmx768m -XX:+ExitOnOutOfMemoryError\n' >> .env && tail -3 .env
```

**A4. Check the compose files still read correctly**

```bash
cd /home/ibsadmin/ibs-api && docker compose config --quiet && echo "compose OK"
```

**A5. Recreate the API (quiet hour)**

```bash
cd /home/ibsadmin/ibs-api && docker compose up -d --force-recreate ibs-api
```

**A6. Check**

```bash
docker logs ibs-api 2>&1 | grep -m1 "Picked up JAVA_TOOL_OPTIONS"
```
```bash
sleep 60; docker logs ibs-api --since 2m 2>&1 | grep -m1 "Started IbsApiApplication"
```
```bash
curl -s -o /dev/null -w "%{http_code}\n" http://127.0.0.1:8381/api/v1/sessions/live
```

Expected: the `Picked up JAVA_TOOL_OPTIONS: -Xmx768m ...` line, a `Started` line, and `401` (the API
answers and asks for a sign-in; `000` means it is not up yet, wait and try again). Then use the
dashboard normally for a few minutes.

**Way back (part A)**

```bash
cd /home/ibsadmin/ibs-api && cp -a "$(ls -t ~/ibs-api.env.bak-* | head -1)" .env && docker compose up -d --force-recreate ibs-api
```

### Part B: container memory limits (optional, after a week)

**Your decision (18 Oct):** the limits are set from a week of real readings.

**B1. Record the usage three times a day for a week, automatically.** This adds a timer to your own
user's crontab; it only reads.

```bash
(crontab -l 2>/dev/null; echo '0 8,13,20 * * * echo "== $(date "+\%Y-\%m-\%d \%H:\%M")" >> $HOME/memory-readings.txt; docker stats --no-stream --format "{{.Name}} {{.MemUsage}}" >> $HOME/memory-readings.txt') | crontab - && crontab -l | tail -1
```

It writes at 08:00, 13:00 and 20:00 into `~/memory-readings.txt`. Check after the first one:

```bash
tail -8 ~/memory-readings.txt
```

After seven days, send me the file:

```bash
cat ~/memory-readings.txt
```

and remove the timer:

```bash
crontab -l | grep -v "memory-readings.txt" | crontab - && crontab -l
```

I will then give you the limits for B4 from those readings. The figures below are only where they
are likely to land, from the 17 Oct readings (API 768 MiB, Postgres 283 MiB, frontend 202 MiB) plus
DO-19's larger cache.

| Container | Reading 17 Oct | Proposed limit |
| --- | --- | --- |
| `ibs-api` | 768 MiB | 1400m |
| `ibs-postgres` | 283 MiB (+384 MiB after DO-19) | 1200m |
| frontend | 202 MiB | 512m |

**B2. Find each container's compose folder and service name**

```bash
for c in ibs-api ibs-postgres internet-billing-systemf-beesnet-app-1; do docker inspect "$c" --format "$c: {{index .Config.Labels \"com.docker.compose.project.working_dir\"}} service={{index .Config.Labels \"com.docker.compose.service\"}}"; done
```

**B3. Back up the override file**

```bash
cd /home/ibsadmin/ibs-api && cp -a docker-compose.override.yml ~/docker-compose.override.yml.bak-$(date +%Y%m%d-%H%M)
```

**B4. Add the limits.** Open the override file:

```bash
cd /home/ibsadmin/ibs-api && nano docker-compose.override.yml
```

The server's file (seen 19 Oct) is:

```yaml
# Server only. Hands every setting in .env to the application, so a setting the main compose
# file does not list still reaches it. Values listed in docker-compose.yml win.
services:
  ibs-api:
    env_file:
      - .env
```

Add `mem_limit` under `ibs-api:` at the same indent as `env_file:` (4 spaces), and add the Postgres
service with the service name B2 printed for `ibs-postgres` (`db` in the repository; use what B2
shows) at the same indent as `ibs-api:` (2 spaces). Use the limits I send you from your week of
readings; with the starting figures the result is (spaces, never tabs):

```yaml
# Server only. Hands every setting in .env to the application, so a setting the main compose
# file does not list still reaches it. Values listed in docker-compose.yml win.
services:
  ibs-api:
    env_file:
      - .env
    mem_limit: 1400m
  db:
    mem_limit: 1200m
```

Save (Ctrl+O, Enter) and leave (Ctrl+X). Then check:

```bash
cd /home/ibsadmin/ibs-api && docker compose config --quiet && echo "compose OK" && docker compose config | grep -n "mem_limit"
```

**B5. Apply (quiet hour; Postgres restarts)**

```bash
cd /home/ibsadmin/ibs-api && docker compose up -d
```
```bash
docker inspect ibs-api ibs-postgres --format '{{.Name}} {{.HostConfig.Memory}}'
```

Expected: `1468006400` for the API and `1258291200` for Postgres (bytes).

For the frontend, repeat B3–B5 in the folder B2 printed for it, with the service name it printed and
`mem_limit: 512m`.

**Way back (part B)**

```bash
cd /home/ibsadmin/ibs-api && cp -a "$(ls -t ~/docker-compose.override.yml.bak-* | head -1)" docker-compose.override.yml && docker compose up -d
```

---

## DO-21 `radpostauth`: why 89% of logins are rejected, and keeping the table small

**Why.** FreeRADIUS writes one row per login attempt and nothing deletes them: 420 158 rows, 75 MB,
the largest table. On 17 Oct there were 28 599 rejects against 3 384 accepts in a day, about 20 a
minute, most likely devices retrying with expired or wrong credentials. Each attempt costs FreeRADIUS
and the database work.

**Downtime:** none. Deleting old rows does not block new ones.

### Part A: who is being rejected (pgAdmin, read-only)

**A1. The devices behind most rejects in the last day**

```sql
SELECT username, callingstationid AS device_mac, calledstationid AS router, count(*) AS rejects, min(authdate) AS first_seen, max(authdate) AS last_seen FROM radpostauth WHERE reply = 'Access-Reject' AND authdate > now() - interval '1 day' GROUP BY 1, 2, 3 ORDER BY rejects DESC LIMIT 30;
```

**A2. Whether those usernames still have a valid account**

```sql
SELECT r.username, count(*) AS rejects, max(r.authdate) AS last_seen, pa.status AS pppoe_status, max(hs.session_status) AS hotspot_status, max(hs.expires_at) AS hotspot_expires FROM radpostauth r LEFT JOIN pppoe_accounts pa ON pa.username = r.username LEFT JOIN hotspot_session hs ON hs.voucher_code = r.username OR upper(hs.mac_address) = upper(r.username) WHERE r.reply = 'Access-Reject' AND r.authdate > now() - interval '1 day' GROUP BY r.username, pa.status ORDER BY rejects DESC LIMIT 30;
```

Send me both results. Typical findings: hotspot devices whose package expired and that keep retrying
(normal, the router's settings can slow them down), or PPPoE routers at customers' premises with an old
password (the customer needs a visit or a password reset).

### Part B: keep login records 24 hours / 30 days / 90 days

**Your decision (18 Oct):** rejected attempts are deleted after **24 hours**, accepted logins after
**30 days**, anything else after **90 days**.

**This becomes automatic** once the backend pull request `feat/signin-retention` is merged: the
nightly clean-up at 03:30 applies the three rules every night, company by company. The admin
dashboard's "PPPoE failures" then counts the last 24 hours (frontend `fix/pppoe-failures-24h`).
The first night deletes at most about 600 000 rows; anything left goes the next night.

You do not need to do anything else. If you want the table small **today**, before the merge, do
B1 to B5 once.

**B1. How many rows would go**

```sql
SELECT reply, count(*) AS to_delete FROM radpostauth WHERE (reply = 'Access-Reject' AND authdate < now() - interval '24 hours') OR (reply = 'Access-Accept' AND authdate < now() - interval '30 days') OR (reply IS DISTINCT FROM 'Access-Reject' AND reply IS DISTINCT FROM 'Access-Accept' AND authdate < now() - interval '90 days') GROUP BY reply;
```

**B2. Back up those rows first** (on the server; writes a compressed file to your home folder)

```bash
docker exec ibs-postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "\copy (SELECT * FROM radpostauth WHERE authdate < now() - interval '"'"'24 hours'"'"') TO STDOUT WITH CSV HEADER"' | gzip > ~/radpostauth-before-$(date +%Y%m%d).csv.gz && ls -lh ~/radpostauth-before-*.csv.gz
```

(It saves everything older than 24 hours, a little more than will be deleted.)

**B3. Delete them (pgAdmin, one statement at a time)**

```sql
DELETE FROM radpostauth WHERE reply = 'Access-Reject' AND authdate < now() - interval '24 hours';
```
```sql
DELETE FROM radpostauth WHERE reply = 'Access-Accept' AND authdate < now() - interval '30 days';
```
```sql
DELETE FROM radpostauth WHERE reply IS DISTINCT FROM 'Access-Reject' AND reply IS DISTINCT FROM 'Access-Accept' AND authdate < now() - interval '90 days';
```

**B4. Let Postgres reuse the space and refresh its statistics (pgAdmin)**

```sql
VACUUM (ANALYZE) radpostauth;
```

**B5. Check**

```sql
SELECT reply, count(*) AS rows_left, min(authdate) AS oldest FROM radpostauth GROUP BY reply;
```

Expected: the oldest reject is under 24 hours old, the oldest accept under 30 days.
(The file on disk shrinks only after a `VACUUM FULL`, which locks the table; not needed, the freed
space is reused.)

**Way back:** the deleted rows are in `~/radpostauth-before-YYYYMMDD.csv.gz`. To load them back, ask
me; it is one `\copy ... FROM` command.

---

## DO-22 WireGuard: routers whose management tunnel is silent

**Why.** Every router reaches the server through WireGuard (`wg0`). While a router's tunnel is silent,
nothing on the server can reach it: no live drawers, no LAN checks, no WinBox, and disconnects of
expired customers do not reach it. On 18 Oct at 09:00 these were silent:

| Tunnel address | Router | Silent for | Note |
| --- | --- | --- | --- |
| 10.8.16.7 | Beesmart K - Tukutane | 12 h | outage open since 17 Oct 21:10; RADIUS silent too |
| 10.8.16.6 | Beesmart C - Tukutane | handshake 08:05, no RADIUS since 21:09 | same site |
| 10.8.16.1 | BEDAK - KONA MBAYA | 47 h | outage open since 16 Oct 10:09 |
| 10.8.16.3 | BEESMART C - WESTLANDS | 27 h | outage open since 17 Oct 05:57 |
| 10.8.4.1 | (no name) | 9 days | |
| 10.8.2.1 | (no name) | 9 h | |
| 10.8.16.2 | Beesmart-Westlands | never connected | |

**Downtime:** none on the server.

### 1. Today's list of silent tunnels (server)

```bash
sudo wg show wg0 dump | awk 'NR>1 {split($4,a,"/"); age=($5==0)?"never":int((systime()-$5)/60); st=(age!="never" && age<=3)?"UP  ":"DOWN"; print st, a[1], $3, "last contact", age, "min ago"}' | sort -V
```

A healthy router shows `UP` and 0–2 minutes.

### 2. Which router each tunnel address belongs to (pgAdmin)

```sql
SELECT r.vpn_ip, r.name AS router, r.company_id, r.node_status, d.name AS device_name, d.active AS device_active FROM network_routers r LEFT JOIN network_device d ON d.vpn_ip = r.vpn_ip WHERE r.vpn_ip IN ('10.8.16.7','10.8.16.6','10.8.16.1','10.8.16.3','10.8.4.1','10.8.2.1','10.8.16.2') ORDER BY r.vpn_ip;
```

An address with no row belongs to no router in the system: it is an old peer (see step 5).

### 3. The key the server expects from each silent router (server)

```bash
sudo wg show wg0 dump | awk 'NR>1 {split($4,a,"/"); print a[1], $1}' | sort -V
```

Give the technician the key for their router's address.

### 4. On the router (site technician, WinBox on the local network, then New Terminal)

Show the WireGuard interface and its peer:

```
/interface wireguard print
```
```
/interface wireguard peers print detail
```

Check four things:
1. The interface is **not** disabled (no `X` flag).
2. The peer's `public-key` is the key from step 3.
3. `endpoint-address` is `92.205.59.234` (and the port matches the server's WireGuard port).
4. `persistent-keepalive` is `25s`.

Check the router has internet at all (the tunnel rides on it):

```
/ping 1.1.1.1 count=5
```

If the pings fail, the problem is the site's internet (Starlink or the ISP), not WireGuard.

If the pings work, set the keepalive and restart the tunnel:

```
/interface wireguard peers set [find] persistent-keepalive=25s
```
```
/interface wireguard disable [find]
```
```
/interface wireguard enable [find]
```

### 5. Check from the server

Run step 1 again: that router must show `UP` within 2 minutes. Then:

```bash
ping -c 3 10.8.16.7
```
```bash
nc -zv -w 3 10.8.16.7 8728
```

Both must answer (use the router's own address). Its open outage closes by itself after a minute of
good probes.

**Old peers** (step 2 found no router for the address, e.g. `10.8.4.1`): tell me which ones; removing
a peer is a one-line command, but do it only once you are sure no router uses that address.

**After the uplink pull request is deployed**, the Routers page shows all of this per router every
minute ("Internet uplink" panel: tunnel last heard, provider, and whether the site's internet works),
so this check no longer needs the terminal.

---

## After each operation

Tick its line in `docs/sprint-todo.md` once the **Check** step showed what it should, and paste me the
check output if anything looked different.
