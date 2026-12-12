# RADIUS Integration, VPN Architecture, and Setup Guide
## Repository Analysis and Implementation Roadmap

> **Verified against live code (2026-09-04):**
> - Hotspot RADIUS provisioning (`POST /api/v1/hotspot/provision/radius/{deviceId}` and `/fixup`) and the
>   service-plane provisioning endpoint (`POST /api/v1/network/routers/{routerIdxno}/provision-service-plane`)
>   **exist** in `HotspotController` / `ServicePlaneOrchestrator` / `HotspotRadiusService` as described below.
> - ⚠️ **Exposure (High, flagged — not fixed):** the entire `/api/v1/hotspot/**` block (incl. the
>   `provision/radius/{deviceId}` endpoints and `/fixup`) is currently **public** via the broad
>   `.permitAll()` at `SecurityConfig.java:280`; the RouterOS CLI commands in this doc are unchanged.
> - RADIUS NAS/shared secret env: use **`RADIUS_SHARED_SECRET`** (and **`RADIUS_COA_DEFAULT_SECRET`** for the
>   CoA/Disconnect secret). Previous references to a single `radius.nas.default-secret` property are obsolete.
>
> Full role-routing & user-story analysis: `NOC_USER_STORY_REGRESSION_ANALYSIS.md`.

This document presents a comprehensive regression analysis of the **Internet Billing System** setup and architecture, focusing on RADIUS authentication and the WireGuard VPN tunnel. Based on these findings, it provides systematic, step-by-step procedures to configure RADIUS within a MikroTik device and the production server environment.

---

## 1. System Architecture Overview

The system operates as a centralized billing, AAA (Authentication, Authorization, Accounting), and network device management controller. It controls client network access on remote MikroTik routers (acting as Network Access Servers or NAS) through an encrypted WireGuard VPN tunnel.

```mermaid
graph TD
    subgraph "Remote Client Site"
        C[Client Device] -->|WiFi/Cable| AP[Tenda Access Point]
        AP -->|Dumb AP Bridge| MT[MikroTik Router NAS]
    end

    subgraph "Production Server"
        WG[WireGuard VPN Server:51820]
        NG[Nginx Reverse Proxy:30/80]
        API[Spring Boot API:8381]
        FR[FreeRADIUS Server:1812/1813]
        DB[(PostgreSQL Database:5432)]
    end

    MT -->|Secure VPN Tunnel| WG
    WG -->|Static VPN IP: 192.168.216.0/24| FR
    FR -->|SQL Auth/Acct| DB
    FR -->|REST Auth/Check| API
    API -->|Direct DB Queries| DB
    NG -->|Reverse Proxy| API
    API -->|RouterOS API:8728| MT
```

### Components and Ports
1. **MikroTik Router (NAS)**: Runs a Hotspot gateway and PPPoE server. Connects securely to the production server over a WireGuard VPN tunnel.
2. **WireGuard VPN (`ibs-wireguard`)**: Standard VPN tunnel running on port `51820/udp`. Allocates a static IP address to each connected MikroTik device (subnet `192.168.216.0/24`). This prevents exposure of cleartext RADIUS packets over the public internet and enables simple IP mapping.
3. **Nginx Reverse Proxy (`ibs-nginx`)**: Listens on port `30` (externally) and forwards API requests to the Spring Boot application on port `8381`.
4. **Spring Boot API (`ibs-api`)**: Runs in `host` network mode. Handles system logic, billing, voucher lifecycle, device provisioning, and exposes a specialized authentication endpoint for PPPoE.
5. **FreeRADIUS Server (`ibs-radius`)**: Listens on port `1812/udp` (authentication) and `1813/udp` (accounting). Mounts `./radius` to access custom configurations and talks directly to the PostgreSQL database.
6. **PostgreSQL Database (`ibs-postgres`)**: Stores all system data, including standard FreeRADIUS tables (`radcheck`, `radreply`, `radacct`) and application tables.

---

## 2. Authentication Flows & Code Analysis

The repository uses two distinct authentication methodologies depending on the client access type:

### Flow A: Hotspot Vouchers (SQL-Driven)
For hotspot vouchers, the system utilizes standard FreeRADIUS SQL database tables. 
1. **Creation**: When a voucher is generated, [HotspotRadiusService](file:///home/nyererenicolas/Desktop/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/HotspotRadiusService.java#L23-L62) inserts credentials and rules directly into the database:
   - **`radcheck`**: Stores the voucher username, a `Cleartext-Password` (same as the voucher code), a `ConcurrentUserLimit` (default 1), a `Simultaneous-Use` limit, and an `Expiration` date (formatted as `dd MMM yyyy HH:mm:ss`).
   - **`radreply`**: Stores attributes like `Session-Timeout` (calculated remaining time in seconds) and `Mikrotik-Rate-Limit` (e.g., speed capping like `5M/5M`).
2. **Authentication**: When a client enters a voucher on the hotspot portal, the MikroTik router sends an access request to FreeRADIUS. FreeRADIUS reads the tables using its SQL module (`rlm_sql_postgresql`) and permits/denies access natively.

```mermaid
sequenceDiagram
    autonumber
    Client->>MikroTik: Connect to Hotspot & enter voucher
    MikroTik->>FreeRADIUS: RADIUS Access-Request (UDP 1812)
    FreeRADIUS->>PostgreSQL: Query radcheck & radreply tables
    PostgreSQL-->>FreeRADIUS: Return credentials & rate limits
    FreeRADIUS-->>MikroTik: RADIUS Access-Accept (with Session-Timeout & Rate-Limit)
    MikroTik-->>Client: Internet access granted
```

### Flow B: PPPoE Accounts (HTTP/REST-Driven)
PPPoE users cannot be verified using standard SQL queries.
* **Why?**: PPPoE passwords are encrypted in the application database using **BCrypt** ([PppoeAccountService.java:61](file:///home/nyererenicolas/Desktop/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/PppoeAccountService.java#L61)). Since BCrypt is a secure, salted one-way hash, FreeRADIUS cannot compare it natively using plain SQL lookups.
* **How it works**:
  1. The client establishes a PPPoE connection. The MikroTik router sends a RADIUS Access-Request to FreeRADIUS.
  2. FreeRADIUS uses the `rlm_rest` module (or a shell execution script) to call the Spring Boot app's REST endpoint: `/api/v1/pppoe/radius/auth` ([PppoeController.java:149](file:///home/nyererenicolas/Desktop/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/controller/PppoeController.java#L149)).
  3. [RadiusService.java](file:///home/nyererenicolas/Desktop/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/RadiusService.java#L50-L161) executes the validation logic:
     - Checks if the PPPoE account exists and is `ACTIVE`.
     - Validates the password using BCrypt `passwordEncoder.matches()`.
     - Checks if the customer has an active, non-expired subscription.
     - Validates concurrent device limits (querying the `radacct` table directly using SQL).
     - Returns `ACCEPT` along with `mikrotikRateLimit` if successful.
  4. FreeRADIUS returns the Access-Accept response to the MikroTik router.

```mermaid
sequenceDiagram
    autonumber
    Client->>MikroTik: Dial PPPoE Connection
    MikroTik->>FreeRADIUS: RADIUS Access-Request (UDP 1812)
    FreeRADIUS->>Spring Boot API: POST /api/v1/pppoe/radius/auth (JSON)
    Spring Boot API->>PostgreSQL: Verify account status, subscription, and active sessions
    PostgreSQL-->>Spring Boot API: Account details & active sessions count
    Note over Spring Boot API: Compares password via BCrypt encoder
    Spring Boot API-->>FreeRADIUS: HTTP 200 OK (data: ACCEPT, mikrotikRateLimit)
    FreeRADIUS-->>MikroTik: RADIUS Access-Accept (with Mikrotik-Rate-Limit)
    MikroTik-->>Client: PPPoE session established
```

---

## 3. Regression Findings & Architectural Flaws

During the code and setup audit, several critical issues were identified in the configuration files that will cause deployment failures in a production environment:

1. **NGINX Port Mapping Mismatch**:
   - **In [docker-compose.yml](file:///home/nyererenicolas/Desktop/internet-billing-systemb/docker-compose.yml#L83)**: The port is exposed as `"30:30"`.
   - **In [nginx.conf](file:///home/nyererenicolas/Desktop/internet-billing-systemb/nginx/nginx.conf#L2)**: The configuration file specifies `listen 80 default_server;`.
   - **Result**: Nginx listens on port 80 inside the container, but Docker maps external port 30 to internal port 30. Nginx will never receive traffic.
   - **Fix**: Update the docker-compose mapping to `"30:80"`.

2. **Database Access Failure for Host-Mode API**:
   - **In `docker-compose.yml`**: The service `ibs-api` runs in `network_mode: "host"` and connects to `jdbc:postgresql://localhost:5432/ibsdb`.
   - **Problem**: The PostgreSQL service `db` is launched in a default bridge network without any port mappings. Because it doesn't expose port 5432 on the host system, the Spring Boot application (running in host mode) will be unable to connect to the database via `localhost`.
   - **Fix**: Add `ports: - "5432:5432"` to the `db` service in `docker-compose.yml` or change `ibs-api` to run in the default bridge network.

3. **Active Profiles Mismatch**:
   - The API is started in `docker-compose.yml` with `SPRING_PROFILES_ACTIVE=dev`, but it is configured to use production endpoints in the cloud. For a production server, it should use `SPRING_PROFILES_ACTIVE=prod`.

4. **Missing FreeRADIUS SQL Migrations**:
   - The database migration files in `src/main/resources/db/migration` do not contain definitions for the standard FreeRADIUS PostgreSQL tables (`radcheck`, `radreply`, `radacct`, `radpostauth`).
   - **Result**: Running the project on a fresh database will crash FreeRADIUS and cause API database query errors in `RadiusUserService` and `HotspotRadiusService`.
   - **Fix**: Inject the standard FreeRADIUS SQL schema prior to service launch.

---

## 4. Detailed MikroTik Configuration Guide (PPPoE & Hotspot)

This section provides a detailed RouterOS CLI configuration guide based on the repository's architecture and capabilities.

### 4.1. Core RADIUS Integration Details
For both services, MikroTik must communicate with the FreeRADIUS server running inside the WireGuard tunnel at `192.168.216.1`.

```routeros
# 1. Add FreeRADIUS server
/radius
add service=hotspot,ppp address=192.168.216.1 secret=ibsradius2024secret \
    timeout=3s src-address=<ASSIGNED_TUNNEL_IP> comment="IBS AAA Server"

# 2. Enable RADIUS Incoming (CoA / Disconnect Requests)
# This enables the Spring Boot app to disconnect sessions or apply packages dynamically (port 3799)
/radius incoming
set accept=yes port=3799
```

### 4.2. Hotspot Configuration (SQL-Driven)
The Hotspot gateway intercepts HTTP traffic and authenticates users via RADIUS.

#### A. Define Hotspot IP & Pools
```routeros
# Create IP Pool for Hotspot DHCP clients
/ip pool
add name=hs-pool-3 ranges=10.5.50.2-10.5.50.254

# Assign gateway IP to the physical interface (e.g. ether2)
/ip address
add address=10.5.50.1/24 interface=ether2 network=10.5.50.0
```

#### B. Setup DHCP Server
```routeros
# Add DHCP Server for clients
/ip dhcp-server
add address-pool=hs-pool-3 interface=ether2 name=dhcp1 disabled=no

# Set DNS to the router gateway itself (crucial for Hotspot redirect page to trigger)
/ip dhcp-server network
add address=10.5.50.0/24 dns-server=10.5.50.1 gateway=10.5.50.1
```

#### C. Create Hotspot Server & User Profile
```routeros
# 1. Create the Hotspot Profile. Note: HTTP PAP/CHAP must be enabled.
/ip hotspot profile
add name=hsprof1 hotspot-address=10.5.50.1 login-by=http-chap,http-pap use-radius=yes \
    radius-interim-update=5m html-directory=flash/hotspot

# 2. Create the Hotspot Server instance
/ip hotspot
add address-pool=hs-pool-3 disabled=no interface=ether2 name=hotspot1 profile=hsprof1
```

#### D. Whitelist (Walled Garden) Configurations
Because clients must pay and register before they are authenticated, you must permit access to the local Nginx portal (port 30), Spring Boot REST API (port 8381), and payment gateways (like M-Pesa API) through the Hotspot Walled Garden:
```routeros
# Whitelist local self-care and API server
/ip hotspot walled-garden
add action=allow dst-host=192.168.216.1 dst-port=30
add action=allow dst-host=192.168.216.1 dst-port=8381

# Whitelist Safaricom/M-Pesa API Gateways for STK Push callback handling
/ip hotspot walled-garden
add action=allow dst-host=*.safaricom.co.ke
add action=allow dst-host=*.safaricom.com
```

---

### 4.3. Full PPPoE Configuration Guide on MikroTik (Enterprise Setup)
This section guides you through setting up a complete PPPoE service from scratch, including pools, profiles, firewall rules, NAT, queue limits, and local backup credentials.

#### A. Configure Client IP Pool and Profiles
Define the IP pool that will be allocated to PPPoE subscribers:
```routeros
# 1. Define the pool for PPPoE clients
/ip pool
add name=pppoe-pool ranges=172.16.10.2-172.16.10.254

# 2. Configure the PPP User Profile
# local-address: The router's virtual IP on the tunnel (gateway for clients)
# remote-address: References the pool created above
# change-tcp-mss: yes (Automatically adjust TCP MSS to prevent fragmentation/packet loss)
# use-radius: yes (Queries FreeRADIUS first, falls back to local database if offline)
/ppp profile
add name=pppoe-profile \
    local-address=172.16.10.1 \
    remote-address=pppoe-pool \
    use-radius=yes \
    change-tcp-mss=yes \
    dns-server=8.8.8.8,8.8.4.4 \
    only-one=yes \
    idle-timeout=0s \
    keepalive-timeout=30
```

#### B. Enable PPPoE Server Service
Bind the PPPoE server to the client-facing interface (e.g. `ether2` or a VLAN interface):
```routeros
# Create the server service on ether2
/interface pppoe-server server
add service-name=pppoe-service \
    interface=ether2 \
    default-profile=pppoe-profile \
    one-session-per-host=yes \
    authentication=pap,chap \
    disabled=no \
    keepalive-timeout=10 \
    max-mru=1480 \
    max-mtu=1480
```
> [!IMPORTANT]
> **Authentication Protocols Requirement**:
> You must enable `pap` or `chap` authentication. Avoid selecting ONLY `mschap2` because the Spring Boot API verifies passwords against BCrypt hashes using plaintext values (`passwordEncoder.matches`). `mschap2` encrypts credentials on the router in a challenge-response format that cannot be validated against BCrypt one-way hashes over the HTTP REST endpoint.
> Setting MTU/MRU to `1480` is highly recommended for PPPoE because it accommodates the 8-byte PPPoE header inside a standard 1500-byte Ethernet frame, preventing overhead fragmentation.

#### C. Routing and NAT Firewall Configurations
To allow PPPoE users to access the internet, their traffic must be NAT-masqueraded on the WAN interface (e.g. `ether1`):
```routeros
# Masquerade traffic from the PPPoE client IP range
/ip firewall nat
add chain=srcnat action=masquerade src-address=172.16.10.0/24 \
    out-interface=ether1 comment="NAT for PPPoE Clients"
```

#### D. Queue and Rate-Limit Integration
When FreeRADIUS returns the `Mikrotik-Rate-Limit` attribute (e.g., `10M/10M`), MikroTik automatically provisions a **Dynamic Simple Queue** for that active session.
* **Verification**: You can view active queues using:
  ```routeros
  /queue simple print
  ```
* **Traffic Control**: The dynamic queue uses the PPPoE interface as its target and caps upload/download rates based on the subscription tier. If no limit is sent, it defaults to the profile's default queues.

#### E. Local Backup / Offline Survival (Fail-safe)
In the event that the server or the WireGuard connection is down, you should configure a local backup account with limited permissions to allow technicians or critical services to log in:
```routeros
# Add backup local PPP secret (only used if use-radius=yes fails to find RADIUS or times out)
/ppp secret
add name=admin-fallback password=SecureLocalFallback123! service=pppoe profile=pppoe-profile \
    comment="Emergency fallback technician user"
```

#### F. PPPoE Session Debugging Commands
Use these commands on the MikroTik terminal to monitor and troubleshoot connections:
```routeros
# 1. View active PPPoE sessions (shows username, IP, MAC address, uptime)
/ppp active print

# 2. Force terminate a PPPoE session (triggers RADIUS Accounting-Stop and dynamic cleanup)
/ppp active remove [find name=pppoe-user-1]

# 3. Monitor active logs for PPP sessions
/log print where topics~"ppp"
```

---

### 4.4. RADIUS-to-RADIUS Communication & Integration Guide

This section explains the low-level communication architecture, port behaviors, and security protocols between the production server (FreeRADIUS) and client devices (MikroTik).

#### 4.4.1. Network Path and WireGuard Isolation
By default, RADIUS traffic is unencrypted UDP, which is vulnerable to packet sniffing and MITM attacks over the public internet. Furthermore, MikroTik devices are often placed behind CGNAT or dynamic IP environments.
* **The Solution**: RADIUS packets are routed exclusively through the WireGuard VPN tunnel (`wg-ibs`).
* **IP Topology**:
  * **RADIUS Server Bind Address**: `192.168.216.1`
  * **RADIUS Client Bind Address**: `<ASSIGNED_TUNNEL_IP>` (e.g. `192.168.216.4`)
* **Routing Path**:
  When MikroTik generates a RADIUS request, it sends it via the `wg-ibs` interface. The server receives it from the peer matching the client's public key.

```
+------------------------+                     +---------------------------+
|    MikroTik Router     |                     |     Production Server     |
|                        |   wg-ibs tunnel     |                           |
|  [RADIUS Client Module]|====================>|  [FreeRADIUS Daemon]      |
|  IP: 192.168.216.X     |   (UDP 1812/1813)   |  IP: 192.168.216.1        |
+------------------------+                     +---------------------------+
```

#### 4.4.2. UDP Ports and Protocol Flow
The communication involves two unidirectional flows:

##### 1. Outgoing Client Requests (MikroTik ----> FreeRADIUS)
The MikroTik router acts as a Network Access Server (NAS) and opens UDP client sockets to communicate with the FreeRADIUS daemon.
* **UDP Port 1812 (Authentication)**: For `Access-Request` packets containing user credentials (or voucher codes).
* **UDP Port 1813 (Accounting)**: For `Accounting-Request` (Start, Interim-Update, Stop) packets containing session length, transferred octets, IP allocation, etc.
* **Secret Key Verification**: Every RADIUS packet includes an authenticator field hashed with the shared secret (`secret = ibsradius2024secret`). If there is a secret mismatch, the server quietly discards the packet.

```
Router (192.168.216.X)                                 Server (192.168.216.1)
  |                                                              |
  |------ Access-Request (UDP 1812) ----------------------------->|  (Queries REST/SQL)
  |<----- Access-Accept / Access-Reject (UDP 1812) --------------|
  |                                                              |
  |------ Accounting-Request [Start] (UDP 1813) ----------------->|  (Logs start time)
  |<----- Accounting-Response [Start] (UDP 1813) ----------------|
  |                                                              |
  |------ Accounting-Request [Interim-Update] (UDP 1813) -------->|  (Updates bytes counter)
  |<----- Accounting-Response [Interim] (UDP 1813) --------------|
  |                                                              |
  |------ Accounting-Request [Stop] (UDP 1813) ------------------>|  (Closes session)
  |<----- Accounting-Response [Stop] (UDP 1813) -----------------|
```

##### 2. Incoming CoA / Disconnect Requests (FreeRADIUS/API ----> MikroTik)
When a user is suspended, runs out of bandwidth, or changes packages, the Spring Boot server must force the MikroTik to kick the user or apply new limits without waiting for the next lease renewal.
* **UDP Port 3799 (CoA / Disconnect)**: The API triggers FreeRADIUS to send a `Disconnect-Request` (or `CoA` Change-of-Authorization) to the MikroTik client IP (`192.168.216.X`).
* **MikroTik config**: To accept these requests, `/radius incoming set accept=yes port=3799` must be enabled.

```
Server (192.168.216.1)                                 Router (192.168.216.X)
  |                                                              |
  |------ Disconnect-Request (UDP 3799) ------------------------>|  (Terminates active session)
  |<----- Disconnect-ACK (UDP 3799) -----------------------------|
```

> [!CAUTION]
> **CoA Source IP Constraints**:
> MikroTik will reject CoA/Disconnect packets with a `Disconnect-NAK` if the sender's source IP address does not match the RADIUS server IP address registered in `/radius`. Ensuring the packets travel via the WireGuard gateway IP `192.168.216.1` is mandatory.

#### 4.4.3. Server Client Registration (`clients.conf`)
The server associates the router with its shared secret in [radius/clients.conf](file:///home/nyererenicolas/Desktop/internet-billing-systemb/radius/clients.conf).

```
client mikrotik_client_1 {
    ipaddr = 192.168.216.4     # The static VPN IP assigned to this specific MikroTik
    secret = ibsradius2024secret
    nas_type = other
}
```

#### 4.4.4. Firewall and Routing Troubleshooting
If communication fails, check the following firewall rules:

##### Linux Host Firewall (UFW/IPTables)
Ensure the host allows RADIUS ports to pass through the WireGuard interface (`wg-billing`):
```bash
# Allow RADIUS Authentication & Accounting
sudo ufw allow in on wg-billing to any port 1812 proto udp
sudo ufw allow in on wg-billing to any port 1813 proto udp

# Allow CoA outbound traffic
sudo ufw allow out on wg-billing to any port 3799 proto udp
```

##### MikroTik Input Chain Rules
Ensure the MikroTik does not block incoming UDP port 3799 packets coming from the server:
```routeros
# Accept incoming CoA packets on interface wg-ibs
/ip firewall filter
add chain=input action=accept protocol=udp dst-port=3799 \
    src-address=192.168.216.1 in-interface=wg-ibs \
    comment="Accept incoming RADIUS CoA/Disconnect"
```

#### 4.4.5. Diagnostic and Debugging Procedures

##### A. Debugging on the FreeRADIUS Server
Run the FreeRADIUS server in foreground debug mode to see raw packet decodes and attribute matching in real time:
```bash
# Stop running container
docker-compose stop radius

# Run freeradius in debug mode (shows all auth attempts, SQL queries, and REST payloads)
docker run --rm -it --network host \
  -v $(pwd)/radius:/etc/freeradius/3.0 \
  freeradius/freeradius-server:latest freeradius -X
```

##### B. Simulating Authentication requests (radtest)
You can simulate a PAP client authentication request directly from the server command line using the `radtest` utility:
```bash
# Syntax: radtest <username> <password> <radius-server-host> <nas-port-number> <shared-secret>
# e.g. for a hotspot voucher:
radtest voucher123 voucher123 127.0.0.1:1812 0 ibsradius2024secret
```

##### C. Debugging on the MikroTik Router
Enable detailed logging of RADIUS interactions to the RouterOS memory buffer:
```routeros
# Enable logs for radius topic
/system logging
add topics=radius,debug action=memory

# View radius logs in real time
/log print follow-only where topics~"radius"
```
*Expected logs show Access-Request parameters, received attributes, and Disconnect-ACK execution details.*

---

## 5. Production Server Setup (Systematic Steps)

### Step 1: Fix Configuration Mismatches
Apply the following updates to [docker-compose.yml](file:///home/nyererenicolas/Desktop/internet-billing-systemb/docker-compose.yml):

```yaml
  db:
    image: postgres:16-alpine
    container_name: ibs-postgres
    environment:
      - POSTGRES_DB=ibsdb
      - POSTGRES_USER=ibsuser
      - POSTGRES_PASSWORD=ibspass
    ports:
      - "5432:5432"  # <-- Expose PostgreSQL to the host network
    volumes:
      - postgres_data:/var/lib/postgresql/data
    ...

  ibs-api:
    build: .
    container_name: ibs-api
    network_mode: "host"   
    environment:
      - SPRING_PROFILES_ACTIVE=prod # <-- Switch profile to production
      - SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/ibsdb  
    ...

  nginx:
    image: nginx:alpine
    container_name: ibs-nginx
    ports:
      - "30:80"  # <-- Map external port 30 to internal port 80
    ...
```

### Step 2: Initialize Database Schema
Connect to the PostgreSQL database and execute the following SQL script to create the required tables for FreeRADIUS and Spring Boot logging:

```sql
-- 1. Create check table
CREATE TABLE IF NOT EXISTS radcheck (
    id serial PRIMARY KEY,
    username varchar(64) NOT NULL DEFAULT '',
    attribute varchar(64) NOT NULL DEFAULT '',
    op varchar(2) NOT NULL DEFAULT '==',
    value varchar(255) NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS radcheck_username ON radcheck (username);

-- 2. Create reply table
CREATE TABLE IF NOT EXISTS radreply (
    id serial PRIMARY KEY,
    username varchar(64) NOT NULL DEFAULT '',
    attribute varchar(64) NOT NULL DEFAULT '',
    op varchar(2) NOT NULL DEFAULT '=',
    value varchar(255) NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS radreply_username ON radreply (username);

-- 3. Create accounting table
CREATE TABLE IF NOT EXISTS radacct (
    radacctid bigserial PRIMARY KEY,
    acctsessionid varchar(64) NOT NULL DEFAULT '',
    acctuniqueid varchar(32) NOT NULL DEFAULT '',
    username varchar(64) NOT NULL DEFAULT '',
    groupname varchar(64) NOT NULL DEFAULT '',
    realm varchar(64) DEFAULT '',
    nasipaddress inet NOT NULL,
    nasportid varchar(15) DEFAULT NULL,
    nasporttype varchar(32) DEFAULT NULL,
    acctstarttime timestamp with time zone,
    acctupdatetime timestamp with time zone,
    acctstoptime timestamp with time zone,
    acctinterval interval,
    acctsessiontime bigint,
    acctauthentic varchar(32) DEFAULT '',
    connectinfo_start varchar(50) DEFAULT '',
    connectinfo_stop varchar(50) DEFAULT '',
    acctinputoctets bigint,
    acctoutputoctets bigint,
    calledstationid varchar(50) DEFAULT '',
    callingstationid varchar(50) DEFAULT '',
    acctterminatecause varchar(32) DEFAULT '',
    servicetype varchar(32) DEFAULT '',
    framedprotocol varchar(32) DEFAULT '',
    framedipaddress inet
);
CREATE INDEX IF NOT EXISTS radacct_username ON radacct (username);
CREATE INDEX IF NOT EXISTS radacct_acctsessionid ON radacct (acctsessionid);
CREATE INDEX IF NOT EXISTS radacct_acctuniqueid ON radacct (acctuniqueid);
CREATE INDEX IF NOT EXISTS radacct_acctstoptime ON radacct (acctstoptime);

-- 4. Create post-auth logger table
CREATE TABLE IF NOT EXISTS radpostauth (
    id bigserial PRIMARY KEY,
    username varchar(64) NOT NULL DEFAULT '',
    pass varchar(64) NOT NULL DEFAULT '',
    reply varchar(32) NOT NULL DEFAULT '',
    authdate timestamp with time zone NOT NULL DEFAULT now()
);

-- 5. Create application log table
CREATE TABLE IF NOT EXISTS pppoe_radius_logs (
    id UUID PRIMARY KEY,
    username VARCHAR(100) NOT NULL,
    action VARCHAR(20) NOT NULL,
    reason VARCHAR(255),
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    is_active BOOLEAN DEFAULT TRUE
);
```

### Step 3: Configure FreeRADIUS REST Authentication (PPPoE Integration)
To enable FreeRADIUS to authenticate PPPoE users via the Spring Boot app, configure the REST module or setup a lightweight shell execution hook.

#### Option A: FreeRADIUS REST module (`rlm_rest`)
Create `/etc/freeradius/3.0/mods-available/rest` on the production server (mapped in `./radius`):
```
rest {
    connect_uri = "http://localhost:8381"
    
    authorize {
        uri = "${..connect_uri}/api/v1/pppoe/radius/auth"
        method = "post"
        body = '{"username":"%{User-Name}","password":"%{User-Password}","nasIpAddress":"%{NAS-IP-Address}"}'
        headers {
            Content-Type = "application/json"
        }
    }
}
```
Enable the rest module and configure FreeRADIUS sites-enabled:
```bash
ln -s /etc/freeradius/3.0/mods-available/rest /etc/freeradius/3.0/mods-enabled/rest
```
Modify `/etc/freeradius/3.0/sites-enabled/default` to include `rest` inside the `authorize` block instead of (or alongside) `sql`.

#### Option B: Exec-based Shell Helper (Highly Robust)
Alternatively, create a script `/etc/freeradius/3.0/scripts/pppoe_auth.sh`:
```bash
#!/bin/bash
USERNAME="$1"
PASSWORD="$2"
NAS_IP="$3"

RESPONSE=$(curl -s -X POST \
  -H "Content-Type: application/json" \
  -d "{\"username\":\"$USERNAME\",\"password\":\"$PASSWORD\",\"nasIpAddress\":\"$NAS_IP\"}" \
  http://localhost:8381/api/v1/pppoe/radius/auth)

RESULT=$(echo "$RESPONSE" | jq -r '.data.result')
RATE_LIMIT=$(echo "$RESPONSE" | jq -r '.data.mikrotikRateLimit')

if [ "$RESULT" = "ACCEPT" ]; then
    echo "Mikrotik-Rate-Limit = \"$RATE_LIMIT\""
    exit 0
else
    exit 1
fi
```
Add an executive helper in `/etc/freeradius/3.0/mods-config/attr_filter/access_reject` or via `radiusd.conf` executing the helper on demand.

### Step 4: Restrict RADIUS Access
Update [radius/clients.conf](file:///home/nyererenicolas/Desktop/internet-billing-systemb/radius/clients.conf) to permit connections only from the secure WireGuard network range:

```
client mikrotik_vpn {
    ipaddr = 192.168.216.0/24  # <-- Secure VPN IP Range
    secret = ibsradius2024secret
}
```

### Step 5: Start Server Environment
Build the API package and run docker-compose:
```bash
docker-compose down
docker-compose up -d --build
```

---

## 6. MikroTik Router Setup (Systematic Steps)

Perform the following steps via WinBox terminal or SSH console on each MikroTik device:

### Step 1: Establish WireGuard VPN Connection
The MikroTik needs to be registered with the server to get a static VPN IP address. Replace values inside brackets `<>` with specific parameters returned during peer registration:

```routeros
# 1. Add WireGuard interface on MikroTik
/interface wireguard
add listen-port=51820 name=wg-ibs comment="IBS Production VPN"

# 2. Add Server as Peer
/interface wireguard peers
add allowed-address=192.168.216.0/24 interface=wg-ibs \
    endpoint-address="<SERVER_PUBLIC_IP>" endpoint-port=51820 \
    public-key="<SERVER_PUBLIC_KEY>" persistent-keepalive=15s

# 3. Assign the assigned Tunnel IP to the interface
/ip address
add address=<ASSIGNED_TUNNEL_IP>/24 interface=wg-ibs
```
*Note: Verify connectivity by pinging the VPN gateway:*
```routeros
/ping 192.168.216.1 count=3
```

### Step 2: Configure the RADIUS Client
Point the router's RADIUS client to the FreeRADIUS server running inside the VPN tunnel:

```routeros
/radius
add service=hotspot,ppp address=192.168.216.1 secret=ibsradius2024secret \
    timeout=3s src-address=<ASSIGNED_TUNNEL_IP>
```

### Step 3: Enable RADIUS for Hotspot
Ensure the hotspot server profile queries RADIUS:

```routeros
# 1. Enable RADIUS on the Hotspot profile
/ip hotspot profile
set [find name=hsprof1] use-radius=yes radius-interim-update=5m

# 2. Configure incoming packets (for disconnects/speed modifications)
/radius incoming
set accept=yes port=3799
```

### Step 4: Enable RADIUS for PPPoE
Configure the PPPoE profile and enable the service on the interface connected to clients:

```routeros
# 1. Update PPP Profile to use RADIUS
/ppp profile
set [find name=default] use-radius=yes

# 2. Enable PPPoE Server on client-facing port (e.g. ether2)
/interface pppoe-server server
add service-name=pppoe-service interface=ether2 one-session-per-host=yes \
    default-profile=default disabled=no
```

---

## 7. Physical Connection (Dumb AP Mode)
As described in [mikrotik_hotspot_guide.md](file:///home/nyererenicolas/Desktop/internet-billing-systemb/src/main/resources/commands-mikrotik/mikrotik_hotspot_guide.md), if using secondary wireless routers (e.g., Tenda, TP-Link) to broadcast WiFi:
1. Connect the ethernet cable from the MikroTik's client-facing port (e.g., `ether2`) to a **LAN port** on the Tenda router (DO NOT plug it into the WAN port).
2. Disable the DHCP server on the Tenda router configuration page.
3. This sets the Tenda router to **Dumb Access Point (AP) mode**, allowing all DHCP allocations, packet routing, DNS redirection, and RADIUS accounting checks to be handled natively by the MikroTik router.
