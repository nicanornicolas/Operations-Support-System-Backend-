# Seeing inside customer routers with TR-069

Status: proposal, nothing built. Written 2026-10-07.

This guide explains why the system cannot look inside a customer's Tenda router today, what
TR-069 would change, what it costs, and every step needed to add it: the new server, the
network changes, the Tenda settings and the code.

Terms used throughout:

- **Customer router**: the Tenda at the customer's premises. Industry documents call it the CPE.
- **TR-069** (also called CWMP): the protocol a customer router uses to report to, and take
  instructions from, its provider.
- **ACS** (Auto Configuration Server): the server the customer routers report to. This guide
  uses GenieACS, which is open source.
- **Inform**: the message a customer router sends to the ACS to open a session. It sends one
  when it boots and then on a timer.

## 1. Summary

- Today the system only knows what the MikroTik knows about a customer router: that a PPPoE
  session is up, its MAC and address, and how much data passed. It cannot see Wi-Fi clients,
  signal, settings or firmware, and it cannot reboot or reconfigure the device.
- This is not a missing screen. No channel exists between the system and the Tenda, and the
  network layout prevents the server from opening one.
- TR-069 fixes the direction problem: the Tenda calls the server, not the other way round.
- Adding it needs a new always-on service (the ACS), one new public hostname, a setting on
  every Tenda, and a new module in the backend and dashboard.
- The biggest cost is not the server. It is getting the ACS address into every Tenda already
  installed.

## 2. Why the system cannot see inside a Tenda today

These are findings from the codebase and the router script, not assumptions.

1. **The system speaks to MikroTik routers only.** Every device conversation in the backend is
   either the RouterOS API over the WireGuard tunnel or RADIUS. A search of the backend for
   TR-069, CWMP and GenieACS returns nothing.
2. **What we show for a customer router is the MikroTik's view of it.** The live session list,
   the usage history, the live speed gauge and the new "Test connection" check all read the
   MikroTik or RADIUS accounting. A background job (`CpeCorrelationNamingService`) catalogues
   each customer router as `CPE-<router>-<letter>` from the MAC seen on its PPPoE session. That
   is an inventory record, not a connection to the device.
3. **The server cannot reach a Tenda even if it wanted to.** The router script gives PPPoE
   customers private addresses (`10.10.10.10–254` by default) and hides them behind the
   MikroTik's NAT. The WireGuard tunnel only carries the management range (`10.8.x.x`).
4. **Every site uses the same customer range.** Because each MikroTik hands out the same
   `10.10.10.x` addresses, the server could not tell two sites' customers apart even with
   routing added. Reaching in would need a per-site address plan first.
5. **A consumer Tenda offers nothing to connect to from outside.** Its admin page is on the LAN
   side. It has no SNMP and no open API on its internet side.
6. **A Tenda used as a hotspot access point is invisible as a device.** In access-point mode
   the phones behind it appear directly on the MikroTik and the Tenda itself has no session.
   In router mode it appears as one hotspot client hiding everyone behind it.
7. **No ACS exists.** Even a Tenda with TR-069 switched on has nothing to report to.

Points 3 to 5 are why "just add a screen" cannot work: something on the Tenda must call out.
TR-069 is the standard way to make it do that.

## 3. What TR-069 adds

The Tenda is given one address (the ACS URL). It then opens a session to the ACS at boot and
every few minutes. During a session the ACS can read values, change values, reboot the device
or tell it to download firmware.

Typical values a router exposes (the exact list depends on the Tenda model and firmware):

| What | Examples |
|---|---|
| Identity | manufacturer, model, serial number, firmware version, uptime |
| Internet side | PPPoE username, connection status, public or session address, WAN MAC |
| Wi-Fi | network name, password, channel, enabled or not, number of connected clients |
| Connected devices | hostname, MAC and address of each device on the customer's LAN |
| Actions | reboot, factory reset, change Wi-Fi name or password, firmware upgrade |

## 4. Pros and cons

**For**

- Works through NAT with no change to the address plan, because the Tenda starts every session.
- Support can answer "is it the customer's Wi-Fi or our network?" without a site visit.
- Wi-Fi name and password changes, reboots and firmware upgrades become remote actions.
- New installations can be configured automatically once the Tenda knows the ACS address.
- GenieACS is free and has an HTTP API the backend can call, so staff never need its own
  interface.

**Against**

- A new service to run, back up, monitor and secure. It has its own database (MongoDB).
- A new port open to the internet on the server. ACS servers are a known attack target.
- Every Tenda already in the field needs the ACS address entered once. That is a visit or a
  guided phone call per customer unless the firmware can be pre-loaded.
- Actions are not instant. Behind NAT the ACS usually cannot wake a Tenda, so a change waits
  for the next inform (see section 6.3).
- What each model exposes differs. Some values in the table above may be missing or read-only
  on a given Tenda.
- The ACS has no idea which company a device belongs to. All tenant separation must be done in
  our backend.

## 5. What success looks like, and its limits

Once the work in this guide is finished, for every Tenda that has TR-069 enabled and can reach
the ACS:

- The customer page shows the router's model, firmware, uptime, Wi-Fi name, connected-device
  count and last time it reported.
- Staff can reboot it and change the Wi-Fi name and password from the dashboard, with the
  change recorded in the audit log.
- A list page shows all customer routers per company with last-seen time, so silent devices
  stand out.

Limits to expect:

- Data is as fresh as the inform interval. With a 5-minute interval a reading can be up to
  5 minutes old, and an action takes up to 5 minutes to apply.
- A Tenda that is powered off or has lost its internet link reports nothing. The existing
  MikroTik-side check remains the way to tell "offline" from "online but unhappy".
- Per-device Wi-Fi signal strength is available only if the model publishes it.
- Coverage grows one device at a time. It reaches 100% only when the last installed Tenda has
  been given the ACS address.

## 6. How it fits our network

### 6.1 Layout

```
Customer premises                Site                        Server (92.205.59.234)
┌───────────┐  PPPoE   ┌──────────────────┐  internet  ┌───────────────────────────────┐
│  Tenda    │─────────▶│  MikroTik (NAT)  │───────────▶│ nginx :443  acs.beesmartbedak │
│ (TR-069   │          └──────────────────┘            │   └▶ GenieACS CWMP 127.0.0.1:7547
│  client)  │                                          │ GenieACS NBI  127.0.0.1:7557 ◀─┐
└───────────┘                                          │ GenieACS UI   127.0.0.1:3000   │
                                                       │ MongoDB       127.0.0.1:27017  │
                                                       │ ibs-api (backend) ─────────────┘
                                                       └───────────────────────────────┘
```

Only one new thing faces the internet: the TR-069 endpoint, behind nginx with TLS. The API the
backend uses (NBI), the GenieACS interface and MongoDB stay on the loopback address.

### 6.2 Where to run the ACS

| Option | For | Against |
|---|---|---|
| Same server as the billing system (recommended to start) | No new machine. The backend reaches the ACS API on loopback. Hotspot walled gardens already allow this server's address. | Shares memory and disk with the billing system. A new public endpoint on the billing server. |
| Separate small server | Isolation. A problem in the ACS cannot touch billing. | Extra cost. The ACS API must then be reached over a private link, and hotspot walled gardens need the new address. |

Check free memory on the server before choosing (`free -h`). GenieACS and MongoDB together
need on the order of 1–2 GB for a few hundred devices; this is an estimate, not a measurement.

### 6.3 The wake-up limitation

TR-069 has a "connection request": the ACS knocks on the Tenda to make it open a session
immediately. That knock travels server-to-Tenda, which is exactly the direction our NAT and
shared address range block (section 2, points 3 and 4).

Phase 1 therefore relies on the timer alone. Set the inform interval to 300 seconds and accept
up to 5 minutes of delay. Removing the delay later means one of:

- a Tenda firmware that supports STUN or XMPP wake-up, if the models in use have it;
- a unique customer address range per site plus routing those ranges over WireGuard, which is
  an address-plan project of its own.

### 6.4 Tendas used as hotspot access points

A device behind the hotspot that has not logged in cannot reach the internet, so an
access-point Tenda could not reach the ACS. The router script already adds a walled-garden
entry for the platform server's address (`ScriptTemplateEngine`, the "IBS server" entry), so
with the ACS on the same server this should work without change. Confirm it on one site before
relying on it.

## 7. Decide before starting

1. **Confirm the Tenda models.** On one unit of each model in use, open the admin page and find
   the TR-069 / CWMP section. Note whether it accepts an `https://` URL, whether it has a
   periodic-inform setting, and whether it shows STUN options.
2. **Choose where the ACS runs** (section 6.2).
3. **Choose the hostname.** This guide uses `acs.beesmartbedak.com`.
4. **Choose how existing customers are enrolled:** technician visit, guided phone call, or only
   at the next support contact.
5. **Choose who may act.** Reboot and Wi-Fi changes affect the customer directly; decide which
   roles get them.

## 8. Part A — server setup (outside the codebase)

Run on the server as a user with `sudo`. Commands assume Ubuntu. Before starting, open the
GenieACS installation page (<https://docs.genieacs.com>) and confirm the Node.js and MongoDB
versions it currently supports; the version numbers below are the ones known when this was
written and may have moved on.

### A1. Check the Ubuntu release and the processor

Type the commands in this part one block at a time. Never paste this whole document into the
terminal: the shell runs every line of it as a command.

```bash
lsb_release -cs
grep -c -w avx /proc/cpuinfo
```

The production server answers `noble` (Ubuntu 24.04), which is what the steps below assume.
The second command must print a number above 0: MongoDB does not start on a processor without
AVX. If it prints 0, stop here.

### A2. Check Node.js

```bash
node --version
```

The production server already has Node.js 22 from the NodeSource `node_22.x` repository; use
it and install nothing. Do not run a NodeSource `setup_NN.x` script for another version: it
replaces the repository entry without changing the installed Node.js, which then stops
receiving updates. Only if `node` is missing:

```bash
curl -fsSL https://deb.nodesource.com/setup_22.x | sudo -E bash -
sudo apt-get install -y nodejs
```

### A3. Install MongoDB

MongoDB publishes no 7.0 packages for `noble` (the repository answers 404, checked
2026-10-08); 8.0 is the series built for Ubuntu 24.04.

```bash
curl -fsSL https://www.mongodb.org/static/pgp/server-8.0.asc | sudo gpg --yes -o /usr/share/keyrings/mongodb-server-8.0.gpg --dearmor
echo "deb [ arch=amd64,arm64 signed-by=/usr/share/keyrings/mongodb-server-8.0.gpg ] https://repo.mongodb.org/apt/ubuntu noble/mongodb-org/8.0 multiverse" | sudo tee /etc/apt/sources.list.d/mongodb-org-8.0.list
sudo apt-get update
sudo apt-get install -y mongodb-org
sudo systemctl enable --now mongod
sudo ss -ltnp | grep 27017
```

The last command must show MongoDB listening on `127.0.0.1` only. That is its default; do not
change it.

Then cap MongoDB's memory. By default it may take about half the server's memory for its cache;
the production server has 3.8 GB, no swap, and the billing system on it (measured 2026-10-08).

```bash
grep -q cacheSizeGB /etc/mongod.conf || sudo sed -i 's|^  dbPath: /var/lib/mongodb$|&\n  wiredTiger:\n    engineConfig:\n      cacheSizeGB: 0.25|' /etc/mongod.conf
grep -A4 '^storage:' /etc/mongod.conf
sudo systemctl restart mongod
systemctl is-active mongod
```

The `grep` must show `cacheSizeGB: 0.25` under `storage:`, and the last command must print
`active`.

### A3a. Add a swap file

The production server had no swap (2026-10-08), so a memory spike would kill a process
outright, possibly the database. Check that `/` has at least 5 GB available, then:

```bash
df -h /
sudo swapon --show
```

If `swapon --show` printed nothing:

```bash
sudo fallocate -l 2G /swapfile
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
echo 'vm.swappiness=10' | sudo tee /etc/sysctl.d/99-swappiness.conf
sudo sysctl --system >/dev/null
free -h
```

`free -h` must show `Swap: 2.0Gi`. The low swappiness keeps swap as a safety net rather than
something the server uses routinely.

### A4. Install GenieACS

```bash
sudo npm install -g genieacs@1.2.16
sudo useradd --system --no-create-home --user-group genieacs
sudo mkdir -p /opt/genieacs/ext /var/log/genieacs
sudo chown genieacs:genieacs /opt/genieacs/ext /var/log/genieacs
```

GenieACS 1.2.16 with Node.js 22 and MongoDB 8.0 has not been run by us yet. If a service fails
in A6, read `sudo journalctl -u genieacs-cwmp -n 50` before going further.

### A5. Write the environment file

```bash
sudo tee /opt/genieacs/genieacs.env >/dev/null <<'EOF'
GENIEACS_CWMP_ACCESS_LOG_FILE=/var/log/genieacs/genieacs-cwmp-access.log
GENIEACS_NBI_ACCESS_LOG_FILE=/var/log/genieacs/genieacs-nbi-access.log
GENIEACS_FS_ACCESS_LOG_FILE=/var/log/genieacs/genieacs-fs-access.log
GENIEACS_UI_ACCESS_LOG_FILE=/var/log/genieacs/genieacs-ui-access.log
GENIEACS_DEBUG_FILE=/var/log/genieacs/genieacs-debug.yaml
GENIEACS_EXT_DIR=/opt/genieacs/ext
GENIEACS_MONGODB_CONNECTION_URL=mongodb://127.0.0.1/genieacs
GENIEACS_CWMP_INTERFACE=127.0.0.1
GENIEACS_NBI_INTERFACE=127.0.0.1
GENIEACS_FS_INTERFACE=127.0.0.1
GENIEACS_UI_INTERFACE=127.0.0.1
GENIEACS_CWMP_WORKER_PROCESSES=1
GENIEACS_NBI_WORKER_PROCESSES=1
GENIEACS_FS_WORKER_PROCESSES=1
GENIEACS_UI_WORKER_PROCESSES=1
NODE_OPTIONS=--enable-source-maps
EOF
node -e "console.log('GENIEACS_UI_JWT_SECRET=' + require('crypto').randomBytes(128).toString('hex'))" | sudo tee -a /opt/genieacs/genieacs.env >/dev/null
sudo chown genieacs:genieacs /opt/genieacs/genieacs.env
sudo chmod 600 /opt/genieacs/genieacs.env
```

The four `_INTERFACE` lines keep every GenieACS service on loopback. nginx (Part B) is the
only way in from outside.

The four `_WORKER_PROCESSES` lines make each service run one worker instead of one per
processor, to save memory on the shared server. Raise the CWMP value if informs start queueing.

### A6. Create the four services

```bash
for svc in cwmp nbi fs ui; do
sudo tee /etc/systemd/system/genieacs-$svc.service >/dev/null <<EOF
[Unit]
Description=GenieACS $svc
After=network.target mongod.service

[Service]
User=genieacs
EnvironmentFile=/opt/genieacs/genieacs.env
ExecStart=/usr/bin/genieacs-$svc
Restart=on-failure

[Install]
WantedBy=default.target
EOF
done
sudo systemctl daemon-reload
sudo systemctl enable --now genieacs-cwmp genieacs-nbi genieacs-fs genieacs-ui
sudo ss -ltnp | grep -E ':7547|:7557|:7567|:3000'
```

All four ports must show `127.0.0.1`. If `/usr/bin/genieacs-cwmp` does not exist, run
`which genieacs-cwmp` and use that path in the unit files.

| Service | Port | Purpose | Who reaches it |
|---|---|---|---|
| genieacs-cwmp | 7547 | TR-069 sessions from customer routers | nginx only |
| genieacs-nbi | 7557 | HTTP API | the backend only |
| genieacs-fs | 7567 | firmware and config files | nginx only, when firmware upgrades are added |
| genieacs-ui | 3000 | GenieACS's own interface | administrators, over an SSH tunnel |

### A7. First login to the GenieACS interface

From your own computer (local port 3001, because 3000 is often taken by the dashboard in
development):

```bash
ssh -L 3001:127.0.0.1:3000 ibsadmin@92.205.59.234
```

Then open `http://localhost:3001`. The first visit shows a setup wizard; leave every box ticked
and confirm. It creates a user `admin` with password `admin`. Log in, go to Admin → Users and
change that password to a long one straight away, and store it with the production secrets.

### A8. Require a login from customer routers

Without this, anyone on the internet can register a fake device. In the GenieACS interface go
to Admin → Config and set:

| Key | Value |
|---|---|
| `cwmp.auth` | `AUTH("ibs-cpe", "CHOOSE-A-LONG-PASSWORD")` |

Every Tenda is then given the username `ibs-cpe` and that password (Part C). One shared login
is the simple starting point. GenieACS can also check a different password per device; move to
that once enrolment is routine. Confirm the exact expression syntax against the GenieACS
documentation for the installed version.

### A9. Back up and trim logs

Nightly backup, kept for 14 days:

```bash
sudo mkdir -p /var/backups/genieacs
sudo tee /usr/local/sbin/genieacs-backup >/dev/null <<'EOF'
#!/bin/sh
set -e
mongodump --quiet --db genieacs --gzip --archive=/var/backups/genieacs/genieacs-$(date +%F).gz
find /var/backups/genieacs -name 'genieacs-*.gz' -mtime +14 -delete
EOF
sudo chmod 750 /usr/local/sbin/genieacs-backup
echo '30 2 * * * root /usr/local/sbin/genieacs-backup' | sudo tee /etc/cron.d/genieacs-backup
sudo /usr/local/sbin/genieacs-backup && ls -lh /var/backups/genieacs
```

Log rotation; the access logs grow with every inform:

```bash
sudo tee /etc/logrotate.d/genieacs >/dev/null <<'EOF'
/var/log/genieacs/*.log /var/log/genieacs/*.yaml {
    su genieacs genieacs
    daily
    rotate 14
    compress
    delaycompress
    missingok
    notifempty
    copytruncate
}
EOF
sudo logrotate -d /etc/logrotate.d/genieacs 2>&1 | tail -5
```

The last command is a dry run and must not print `error`.

## 9. Part B — network (outside the codebase)

### B1. DNS

At the DNS provider add an `A` record: name `acs`, value `92.205.59.234`. If the wildcard
record from the web-console work already exists, `acs.beesmartbedak.com` resolves already, but
an explicit record is clearer.

### B2. nginx site with TLS

Create `/etc/nginx/sites-available/acs.beesmartbedak.com`:

```nginx
server {
    listen 80;
    server_name acs.beesmartbedak.com;

    client_max_body_size 5m;

    location / {
        proxy_pass http://127.0.0.1:7547;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $remote_addr;
        proxy_read_timeout 120s;
    }
}
```

Enable it and add the certificate (a normal certificate; no wildcard needed):

```bash
sudo ln -s /etc/nginx/sites-available/acs.beesmartbedak.com /etc/nginx/sites-enabled/
sudo nginx -t && sudo systemctl reload nginx
sudo certbot --nginx -d acs.beesmartbedak.com
```

When certbot asks about redirecting HTTP to HTTPS, the answer depends on step 1 of section 7:

- If every Tenda model accepts an `https://` ACS URL, choose **redirect**.
- If any model only works over plain HTTP, choose **no redirect** and treat that as a known
  weakness: the shared login then travels unencrypted. Prefer replacing or re-flashing such
  models over leaving this open permanently.

Home routers are a common source of TLS trouble: old firmware may reject newer certificate
chains, and a router whose clock is wrong rejects every certificate. Test one real Tenda
before enrolling many.

### B3. Firewall

Ports 80 and 443 are already open for the dashboard. Nothing else needs opening. Confirm that
7547, 7557, 7567, 3000 and 27017 are **not** reachable from outside:

```bash
nc -zv 92.205.59.234 7557
```

Run that from a computer outside the server. It must fail.

### B4. Hotspot sites

On one MikroTik with access-point Tendas, confirm the walled garden lets an unauthenticated
device reach the server (section 6.4):

```
/ip hotspot walled-garden ip print where comment="IBS server"
```

If the ACS runs on a separate server instead, its address must be added to the walled-garden
list in the router script (`ScriptTemplateEngine`) and the routers reprovisioned.

## 10. Part C — Tenda configuration

Menu names differ by model. In the Tenda admin page find the TR-069 (or CWMP / Remote
Management) section and set:

| Field | Value |
|---|---|
| Enable TR-069 | On |
| ACS URL | `https://acs.beesmartbedak.com/` |
| ACS username | `ibs-cpe` |
| ACS password | the password chosen in A8 |
| Periodic inform | Enabled |
| Periodic inform interval | `300` seconds |
| Connection request username / password | set any long values; unused in phase 1 |

Save, then reboot the Tenda. Within a minute it should appear under Devices in the GenieACS
interface. If it does not:

1. `sudo tail -f /var/log/genieacs/genieacs-cwmp-access.log` — is anything arriving?
2. Nothing arriving: the Tenda cannot reach the URL. Check the URL, DNS on the Tenda, and for
   hotspot sites the walled garden.
3. Arriving with status 401: the username or password is wrong.
4. Works with `http://` but not `https://`: a TLS problem on that model (see B2).

**For new installations**, add these fields to the installer's checklist so every new Tenda is
enrolled on day one.

## 11. Part D — code changes

Nothing below exists yet. It follows the patterns already in the codebase.

### D1. Backend (this repository)

New package `com.ikonex.ibs_api.cpe`:

| Piece | What it does |
|---|---|
| Settings | `acs.enabled` (default `false`), `acs.nbi.base-url` (default `http://127.0.0.1:7557`), `acs.sync.interval-ms`. With `acs.enabled=false` the module does nothing, so the code can ship before the server exists. |
| `GenieAcsClient` | Thin HTTP client for the GenieACS API: list devices, read one device, queue a task (read values, set values, reboot). |
| `cpe_devices` table | One row per customer router: ACS device id, serial, model, firmware, WAN MAC, PPPoE username, linked customer, company, last inform time, last known Wi-Fi name and client count. Needs the company column, tenant trigger and row-security policy used for other tenant tables. The migration number must be higher than the latest in `db/migration`. |
| Sync job | Every few minutes, reads devices from the ACS and upserts `cpe_devices`. Runs as a platform job, then stamps each row with its company. |
| Linking | Matches a device to a customer by the PPPoE username the Tenda reports, falling back to the WAN MAC that `CpeCorrelationNamingService` already records. A device that matches nobody is kept as "unassigned" and shown to SYSADMIN only. |
| Endpoints | `GET /api/v1/customers/{id}/cpe` (details), `POST .../cpe/refresh`, `POST .../cpe/reboot`, `PUT .../cpe/wifi` (name and password), `GET /api/v1/network/cpe` (list). Each checks the customer's company and writes to the audit log; reboot and Wi-Fi changes need their own permission. |

Two rules that matter more than the rest:

- **The ACS is not tenant-aware.** It holds every company's devices in one list. A company
  admin must never be given the GenieACS interface or its API. All access goes through our
  endpoints, which filter by company.
- **Never trust the device for identity.** The PPPoE username a Tenda reports decides which
  customer it is linked to. Accept a link only when that username has an account in our
  database, and let the company come from that account, not from anything the device says.

The parameter names differ between Tenda models: older devices use names starting
`InternetGatewayDevice.`, newer ones `Device.`. Read one real device of each model in the
GenieACS interface first and build the mapping from what it actually publishes.

### D2. Frontend (`internet-billing-systemf`)

| Piece | What it does |
|---|---|
| Customer page | Extend the "Customer's router" card (added with the connection test) with model, firmware, uptime, Wi-Fi name, connected devices, last report time, and the reboot and Wi-Fi actions with a confirmation step. |
| Network → Customer routers | New list page per company: device, customer, last report, firmware, with a filter for devices that have gone quiet. |
| Wording | Show how old each reading is ("reported 3 minutes ago") and say that actions apply at the device's next report, so staff do not expect instant results. |

### D3. Configuration on the server

Add to the production environment file when the ACS is ready, then restart the backend:

```
ACS_ENABLED=true
ACS_NBI_BASE_URL=http://127.0.0.1:7557
```

The backend runs with host networking in the repository's compose file, so loopback reaches
the ACS. The production server has its own compose file; confirm it also uses host networking
before relying on that.

## 12. Security checklist

- [ ] `cwmp.auth` is set (A8); a device without the login is refused.
- [ ] Only nginx faces the internet; ports 7547, 7557, 7567, 3000 and 27017 are loopback only.
- [ ] The ACS URL given to Tendas is `https://`.
- [ ] GenieACS admin password is long and stored with the other production secrets.
- [ ] No company admin has GenieACS access; they use the dashboard.
- [ ] Reboot and Wi-Fi changes are permission-gated and audit-logged.
- [ ] MongoDB is in the nightly backup.
- [ ] Wi-Fi passwords read from devices are never written to application logs.

## 13. Rollout order

1. **Bench test.** One spare Tenda per model on a desk. Complete Parts A to C. Record which
   values each model publishes and whether `https://` works.
2. **Pilot.** Enrol about five friendly customers on one site. Watch for a week: do devices
   keep reporting, does a reboot issued from GenieACS arrive within the interval?
3. **Build the code** (Part D) against the pilot devices, with `acs.enabled` off in production
   until tested.
4. **Switch on** for one company, then all.
5. **Enrol the installed base** by the method chosen in section 7, and make it part of every
   new installation.

The project is finished when a support agent can open a customer, see the router's Wi-Fi name
and connected-device count with a report time under ten minutes old, change the Wi-Fi password,
and see the new password take effect on the device.

## 14. Open questions and things not verified

- Which exact Tenda models and firmware are deployed, and what each publishes. The owner has
  confirmed TR-069 is supported; the value list has not been read from a real device.
- Whether those models accept an `https://` ACS URL and validate current certificates.
- Whether any model supports STUN or XMPP wake-up, which would remove the 5-minute delay.
- Free memory and disk on the production server.
- That the hotspot walled garden already lets an access-point Tenda reach the server.
- The GenieACS and MongoDB versions to install; check the GenieACS site on the day.

**Added 2026-10-08 (server built, first device checked).** Parts A and B are complete on the
production server: GenieACS 1.2.16, MongoDB 8.0, Node.js 22, a 2 GB swap file,
`https://acs.beesmartbedak.com/` live, `cwmp.auth` enforced (an inform without the login gets
401), internal ports closed from outside. HTTP is not yet redirected to HTTPS (B2).

The first bench unit, a Tenda F6 (Wireless N300) on firmware `V12.02.01.73_multi`, shows no
TR-069 / CWMP section in the parts of its System Settings and Advanced Settings pages that were
checked. Its "Remote Web-based Management" option is a different thing (the admin page opened
to the internet) and must stay off. Until a Tenda with a TR-069 page is found, or Tenda supplies
a provider firmware for the F6, Part C cannot be done on this model and Part D should not be
built.

**Added 2026-10-08 (from the outage plan).** The owner wants a reliable way to tell, from the
customer's side, that a site lost its connection while the routers stayed on. This guide does
not deliver that yet. What the data allows: a Tenda cannot report while it is cut off, but
when it reconnects its uptime shows it stayed on and the gap in its reports shows for how
long. Recording the last report time per device (already planned in `cpe_devices`) plus the
uptime at each report is enough to work this out afterwards for a whole site. To verify in the
pilot: that the Tenda's reported uptime is reliable, and that it resumes reporting promptly
after the link returns.
