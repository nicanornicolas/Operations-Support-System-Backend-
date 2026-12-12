# MikroTik RouterOS PPPoE and Smart TV MAB Configuration Guide

> **Verified against live code (2026-09-04):** the backend `ServicePlaneOrchestrator` configures the PPPoE
> server (`/ppp/aaa/set`, `authentication=pap,chap,mschap1,mschap2`), RADIUS client, DNS, and firewall via
> `POST /api/v1/network/routers/{routerIdxno}/provision-service-plane`. ⚠️ **Exposure (High, flagged — not
> fixed):** the `/api/v1/hotspot/**` block is currently **public** (`SecurityConfig.java:280`), affecting
> hotspot RADIUS provisioning/fixup endpoints. RouterOS commands below are unchanged. RADIUS shared secret
> env: **`RADIUS_SHARED_SECRET`**. See `NOC_USER_STORY_REGRESSION_ANALYSIS.md`.

This document contains step-by-step RouterOS configurations to integrate MikroTik NAS routers with the Internet Billing System (IBS).

## 1. Network Connectivity & WireGuard Setup

The IBS backend operates inside a Docker stack containing the `ibs-wireguard` service. The MikroTik router must connect to this VPN to enable API access and RADIUS routing.

### Configure WireGuard Client
On the MikroTik router, execute the following commands to initialize the WireGuard interface and peer connection:

```interface wireguard
/interface wireguard
add listen-port=51820 name=wg-billing

/interface wireguard peers
add allowed-address=10.8.0.0/24 endpoint-address=<VPN_SERVER_PUBLIC_IP> endpoint-port=51820 interface=wg-billing public-key="<SERVER_PUBLIC_KEY>"

/ip address
add address=10.8.0.2/24 interface=wg-billing
```

*Replace `<VPN_SERVER_PUBLIC_IP>` and `<SERVER_PUBLIC_KEY>` with your actual deployment values from [docker-compose.yml](file:///home/codetitan/backend/internet-billing-systemb/docker-compose.yml).*

### Enable RouterOS API
To allow [MikrotikService.java](file:///home/codetitan/backend/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/MikrotikService.java) to provision local PPPoE secrets directly on the router, enable the API service:

```ip service
/ip service
set api port=8728 address=10.8.0.0/24 disabled=no
```

Add an API user account matching the credentials stored in the `network_devices` database table:

```user
/user group
add name=ibs-api policy=read,write,api,test

/user
add name=ibsuser group=ibs-api password=ibspassword
```

---

## 2. PPPoE Server Configuration

You can configure PPPoE authentication using two methods: **Local API Provisioning** (managed via API by [MikrotikService.java](file:///home/codetitan/backend/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/MikrotikService.java)) or **RADIUS Authentication** (using FreeRADIUS managed by [RadiusService.java](file:///home/codetitan/backend/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/RadiusService.java)).

### Core PPPoE Service Configuration
Regardless of the authentication method, set up the IP pools, profiles, and PPPoE server interface:

```pppoe-core
# Define customer IP pool
/ip pool
add name=pppoe-pool ranges=192.168.100.2-192.168.100.254

# Create PPPoE Profile
/ppp profile
add name=pppoe-profile local-address=192.168.100.1 remote-address=pppoe-pool dns-server=8.8.8.8,1.1.1.1

# Enable PPPoE Server on physical local interface (e.g. ether2)
/interface pppoe-server server
add service-name=pppoe-service interface=ether2 default-profile=pppoe-profile disabled=no one-session-per-host=yes
```

### Method A: Local API Provisioning (Default Configuration)
In this method, the backend connects directly to the MikroTik RouterOS API and creates secrets under `/ppp/secret`. 

Ensure the API credentials in the backend match the router configuration. The Java service [MikrotikService.java](file:///home/codetitan/backend/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/MikrotikService.java) will automatically handle actions:
- Creating and updating accounts using `/ppp/secret/add` and `/ppp/secret/set`.
- Setting rate limits directly on the secret (`rate-limit=10M/10M`).
- Disabling expired accounts using `/ppp/secret/set disabled=yes`.
- Dropping active sessions using `/ppp/active/remove`.

### Method B: RADIUS Authentication Configuration
To delegate authentication to the FreeRADIUS server running inside the Docker network:

1. **Configure RADIUS Client on MikroTik:**
   Use the database configuration defined in [clients.conf](file:///home/codetitan/backend/internet-billing-systemb/radius/clients.conf):

   ```radius
   /radius
   add service=ppp address=10.8.0.1 secret="testing123" authentication-port=1812 accounting-port=1813 src-address=10.8.0.2
   ```

2. **Configure RADIUS Incoming Messages (PoD / CoA):**
   This allows the backend to disconnect sessions immediately upon package expiry or change:

   ```radius-incoming
   /radius incoming
   set accept=yes port=3799
   ```

3. **Enable RADIUS on the PPPoE Profile:**

   ```ppp-radius
   /ppp profile
   set pppoe-profile use-radius=yes      (ikikataa use this: /ppp aaa set use-radius=yes accounting=yes interim-update=10m)
   ```

---

## 3. Smart TV MAC Authentication Bypass (MAB)

Smart TVs and other headless devices cannot enter PPPoE credentials. The system supports MAC Authentication Bypass (MAB) by registering the device's MAC address via [CustomerDeviceService.java](file:///home/codetitan/backend/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/CustomerDeviceService.java).

The system persists the registered MAC address in the FreeRADIUS `radcheck` database table and the package speed profile in the `radreply` table.

### Configure Hotspot MAB on MikroTik
Use the Hotspot module to intercept device traffic and authenticate their MAC addresses via RADIUS.

1. **Set up local Hotspot interface and IP address:**

   ```hotspot-ip
   /ip address
   add address=192.168.200.1/24 interface=ether3

   /ip pool
   add name=hotspot-pool ranges=192.168.200.2-192.168.200.254

   /ip dhcp-server
   add name=dhcp-hotspot interface=ether3 address-pool=hotspot-pool disabled=no
   /ip dhcp-server network
   add address=192.168.200.0/24 gateway=192.168.200.1 dns-server=1.1.1.1
   ```

2. **Configure Hotspot Profile and User Profile:**
   Configure the MAC address format to match the backend uppercase colon-separated format (`XX:XX:XX:XX:XX:XX`).

   ```hotspot-profile
   # Create Hotspot Profile
   /ip hotspot profile
   add name=hsprof-mab hotspot-address=192.168.200.1 login-by=mac,http-chap mac-auth-mode=password-as-mac use-radius=yes
    
    IKIKATAA USE THIS: add name=hsprof-mab hotspot-address=192.168.200.1 login-by=mac,http-chap mac-auth-mode=mac-as-username-and-password use-radius=yes 
   
   # Define the exact MAC format expected by the FreeRADIUS SQL queries
   /ip hotspot profile
   set hsprof-mab mac-auth-format=XX:XX:XX:XX:XX:XX
   
   IKIKATAA USE THIS: set hsprof-mab radius-mac-format=XX:XX:XX:XX:XX:XX

   # Create Hotspot Server
   /ip hotspot
   add name=hotspot-server interface=ether3 profile=hsprof-mab address-pool=hotspot-pool disabled=no
   ```

3. **Bind Hotspot to RADIUS Service:**

   ```radius-hotspot
   /radius
   add service=hotspot address=10.8.0.1 secret="testing" authentication-port=1812 accounting-port=1813 src-address=10.8.0.2
   ```

With this configuration, when a registered Smart TV (e.g. `AC:BB:CC:DD:EE:FF`) sends traffic, the MikroTik Hotspot service queries FreeRADIUS with the MAC address as the username and password. FreeRADIUS queries the SQL database populated by [CustomerDeviceService.java](file:///home/codetitan/backend/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/CustomerDeviceService.java) and authorizes access.
