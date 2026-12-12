# MikroTik RADIUS & WireGuard VPN Configuration Guide

> **Verified against live code (2026-09-04):** the hotspot RADIUS provisioning + fixup endpoints and the
> router service-plane provisioning endpoint exist in the backend. ⚠️ **Exposure (High, flagged — not
> fixed):** the `/api/v1/hotspot/**` block is currently **public** (`SecurityConfig.java:280`), so
> `provision/radius/{deviceId}` and `/fixup` are unauthenticated today. RouterOS CLI commands below are
> unchanged. RADIUS NAS/shared secret env: **`RADIUS_SHARED_SECRET`** (+ **`RADIUS_COA_DEFAULT_SECRET`** for
> CoA/Disconnect); the old `radius.nas.default-secret` property is obsolete. See
> `NOC_USER_STORY_REGRESSION_ANALYSIS.md`.

This document defines the complete RADIUS and WireGuard VPN configurations for PPPoE, Hotspot, and Smart TV MAC Authentication Bypass (MAB). It covers both the **MikroTik RouterOS** configuration and the manual entries needed on the **Production Server**.

---

## 1. Network Topology Overview

* **Production Server IP (Public):** `92.205.59.234`
* **WireGuard Server Port:** `51820`
* **WireGuard Tunnel Subnet:** `192.168.216.0/24` (Server IP: `192.168.216.1`)
* **WireGuard Client IP (Router):** `192.168.216.x/24` (e.g., `192.168.216.4`)
* **RADIUS Server Port:** `1812` (auth), `1813` (acct), `3799` (incoming CoA/PoD)
* **Subnets and Pools:**
  * **PPPoE Clients Pool:** `192.168.100.2 - 192.168.100.254` (Gateway: `192.168.100.1`)
  * **Hotspot & TV Clients Pool:** `10.5.50.2 - 10.5.50.254` (Gateway: `10.5.50.1`)

---

## 2. MikroTik RouterOS Configuration

Run the following commands in the MikroTik Terminal (CLI) to configure the router.

### Step A: WireGuard Client Setup
This creates a secure VPN tunnel connecting the MikroTik router to the production server.

```routeros
# Create the WireGuard interface
/interface wireguard
add listen-port=51820 name=wg-ibs comment="IBS Secure Tunnel"

# Assign VPN IP address to the WireGuard interface
# (Replace 192.168.216.x with your assigned VPN IP from the server)
/ip address
add address=192.168.216.x/24 interface=wg-ibs comment="IBS VPN Interface IP"

# Configure the WireGuard peer pointing to the production server
# (Replace <SERVER_PUBLIC_KEY> with the production server's WireGuard public key)
/interface wireguard peers
add allowed-address=192.168.216.0/24,10.8.0.0/24 interface=wg-ibs \
    public-key="<SERVER_PUBLIC_KEY>" endpoint-address=92.205.59.234 \
    endpoint-port=51820 persistent-keepalive=25s
```

### Step B: Enable RouterOS API
Enables the Java backend ([MikrotikService.java](file:///home/codetitan/backend/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/customer/service/MikrotikService.java)) to provision and disconnect local PPPoE secrets programmatically.

```routeros
# Enable API service restricted to the VPN subnets
/ip service
set api address=192.168.216.0/24,10.8.0.0/24 disabled=no

# Create an API user group and user account
/user group
add name=ibs-api policy=read,write,api,test

/user
add name=ibsuser group=ibs-api password=ibspassword
```

### Step C: PPPoE Server with RADIUS
Defines the local PPPoE server settings and delegates authentication to the production RADIUS server.

```routeros
# 1. Define customer IP pool
/ip pool
add name=pppoe-pool ranges=192.168.100.2-192.168.100.254

# 2. Create PPPoE Profile
/ppp profile
add name=pppoe-profile local-address=192.168.100.1 remote-address=pppoe-pool dns-server=8.8.8.8,1.1.1.1

# 3. Enable PPPoE Server on physical interface ether2
/interface pppoe-server server
add service-name=pppoe-service interface=ether2 default-profile=pppoe-profile disabled=no one-session-per-host=yes

# 4. Enable RADIUS for PPPoE AAA
/ppp aaa
set use-radius=yes accounting=yes interim-update=10m
```

### Step D: Hotspot and Smart TV (MAB) Setup
Configures a transparent bridge for Hotspot/TV users. MAC Authentication Bypass (MAB) is utilized to automatically authorize registered Smart TVs.

```routeros
# 1. Create LAN bridge for Hotspot & Smart TV
/interface bridge
add name=bridge-hotspot comment="Hotspot/TV LAN Bridge"

# 2. Add ports ether3 through ether10 to the bridge
/interface bridge port
add bridge=bridge-hotspot interface=ether3
add bridge=bridge-hotspot interface=ether4
add bridge=bridge-hotspot interface=ether5
add bridge=bridge-hotspot interface=ether6
add bridge=bridge-hotspot interface=ether7
add bridge=bridge-hotspot interface=ether8
add bridge=bridge-hotspot interface=ether9
add bridge=bridge-hotspot interface=ether10

# 3. Assign IP Address & DHCP Server for bridge-hotspot
/ip address
add address=10.5.50.1/24 interface=bridge-hotspot comment="Hotspot Gateway IP"

/ip pool
add name=hotspot-pool ranges=10.5.50.2-10.5.50.254

/ip dhcp-server
add name=dhcp-hotspot interface=bridge-hotspot address-pool=hotspot-pool disabled=no

/ip dhcp-server network
add address=10.5.50.0/24 gateway=10.5.50.1 dns-server=10.5.50.1

/ip dns
set allow-remote-requests=yes servers=8.8.8.8,8.8.4.4

# 4. Configure Hotspot Profile with RADIUS and MAB
/ip hotspot profile
add name=hsprof-mab hotspot-address=10.5.50.1 dns-name=hotspot.local \
    login-by=mac,http-chap mac-auth-mode=mac-as-username-and-password use-radius=yes \
    radius-mac-format=XX:XX:XX:XX:XX:XX html-directory=hotspot

# 5. Enable Hotspot Server on the bridge interface
/ip hotspot
add name=hotspot-server interface=bridge-hotspot address-pool=hotspot-pool profile=hsprof-mab disabled=no

# 6. Configure Walled Garden (Whitelisting billing portal)
/ip hotspot walled-garden ip
add action=accept dst-address=92.205.59.234 comment="Allow billing portal IP"
add action=accept dst-host=beesmartbedak.com comment="Allow billing portal domain"
```

### Step E: Link RADIUS Client and CoA (PoD)
Enables the router to send requests to the server and listen for incoming disconnect commands.

```routeros
# Configure RADIUS client pointing to the WireGuard server VPN IP
# (Replace 192.168.216.x with the router VPN client IP)
/radius
add service=ppp,hotspot address=192.168.216.1 secret="testing123" \
    authentication-port=1812 accounting-port=1813 src-address=192.168.216.x \
    timeout=3s comment="IBS RADIUS via VPN"

# Enable incoming RADIUS messages (CoA / Port of Disconnect)
/radius incoming
set accept=yes port=3799
```

---

## 3. Production Server Configuration

Since the production server is already configured with RADIUS and WireGuard, add the following parameters to register the new MikroTik router.

### Step A: Configure WireGuard Server Peer
To allow the new MikroTik router to establish a handshake, add it as a peer in `/etc/wireguard/wg-billing.conf` on the production server host.

1. Edit the server configuration file:
   ```bash
   sudo nano /etc/wireguard/wg-billing.conf
   ```
2. Append the new peer block:
   ```ini
   [Peer]
   PublicKey = <MIKROTIK_ROUTER_PUBLIC_KEY>
   AllowedIPs = 192.168.216.x/32
   PersistentKeepalive = 15
   ```
   *(Replace `<MIKROTIK_ROUTER_PUBLIC_KEY>` with the public key printed on the MikroTik using `/interface wireguard print` and `192.168.216.x` with the client's assigned tunnel IP).*
3. Apply changes without dropping active VPN sessions:
   ```bash
   sudo wg syncconf wg-billing <(wg-quick strip wg-billing)
   ```

*(Alternatively, if using the dynamic registration endpoint, the Spring Boot application handles this automatically. See [WireGuardService.java](file:///home/codetitan/backend/internet-billing-systemb/src/main/java/com/ikonex/ibs_api/networkdevice/service/WireGuardService.java)).*

### Step B: Add RADIUS Client (NAS)
The RADIUS server must recognize the router's VPN IP to accept authentication and accounting requests.

* **Method 1: PostgreSQL Insert (Recommended)**
  Since `read_clients = yes` is set in [sql](file:///home/codetitan/backend/internet-billing-systemb/radius/mods-enabled/sql), execute the following insert in the `ibsdb` database:
  ```sql
  INSERT INTO nas (nasname, shortname, type, ports, secret, description)
  VALUES ('192.168.216.x', 'mikrotik-router-new', 'other', 1812, 'testing123', 'MikroTik PPPoE & Hotspot Gateway');
  ```
  *(Replace `192.168.216.x` with the router's WireGuard IP).*

* **Method 2: Static clients.conf Update**
  If fallback to static files is preferred, append this to `/etc/freeradius/3.0/clients.conf` inside the `radius` Docker volume:
  ```conf
  client mikrotik-router-new {
      ipaddr = 192.168.216.x
      secret = testing123
      shortname = mikrotik-router-new
  }
  ```
  Then restart the RADIUS container:
  ```bash
  docker restart ibs-radius
  ```

### Step C: Register Router as a Network Device
Register the new router in the billing database so the API service can connect to its RouterOS API on port `8728`.

Execute the following SQL query in PostgreSQL:
```sql
INSERT INTO network_device (
    name, ip_address, vpn_ip, port, device_type, username, password, 
    active, online, max_sessions, current_sessions, wireguard_public_key, 
    wireguard_status, hotspot_subnet, created_at
) VALUES (
    'MikroTik Router New', 
    '192.168.216.x', 
    '192.168.216.x', 
    8728, 
    'MIKROTIK', 
    'ibsuser', 
    '<ENCRYPTED_PASSWORD>', -- AES encrypted password using the key from application.properties
    true, 
    false, 
    500, 
    0, 
    '<MIKROTIK_ROUTER_PUBLIC_KEY>', 
    'REGISTERED', 
    '10.5.50.0/24', 
    NOW()
);
```

---

## 4. Captive Portal Redirect Setup (`login.html`)

Create a custom `login.html` on the MikroTik router to redirect Hotspot users to the external billing portal. Save the code below as `login.html` and upload it to the `hotspot/` directory on the MikroTik file system:

```html
<!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.0 Transitional//EN"
   "http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd">
<html xmlns="http://www.w3.org/1999/xhtml">
<head>
    <meta http-equiv="Content-Type" content="text/html; charset=UTF-8" />
    <meta http-equiv="pragma" content="no-cache" />
    <meta http-equiv="expires" content="-1" />
    <!-- Refresh fallback redirect -->
    <meta http-equiv="refresh" content="0; url=https://beesmartbedak.com/hotspot?mac=$(mac)&ip=$(ip)&link-login=$(link-login-only)&link-orig=$(link-orig)&error=$(error)" />
    <title>Internet Billing System - Redirecting</title>
    <style type="text/css">
        body {
            font-family: 'Segoe UI', sans-serif;
            background-color: #121212;
            color: #ffffff;
            display: flex;
            justify-content: center;
            align-items: center;
            height: 100vh;
            margin: 0;
        }
        .redirect-box {
            text-align: center;
            background: #1e1e1e;
            padding: 30px;
            border-radius: 12px;
            box-shadow: 0 4px 20px rgba(0, 0, 0, 0.5);
        }
        h2 { margin: 0 0 10px 0; color: #4caf50; }
        p { color: #aaaaaa; font-size: 14px; }
        .loader {
            border: 4px solid #f3f3f3;
            border-top: 4px solid #4caf50;
            border-radius: 50%;
            width: 30px;
            height: 30px;
            animation: spin 1s linear infinite;
            margin: 20px auto 0 auto;
        }
        @keyframes spin {
            0% { transform: rotate(0deg); }
            100% { transform: rotate(360deg); }
        }
    </style>
    <script type="text/javascript">
        function doRedirect() {
            var redirectUrl = "https://beesmartbedak.com/hotspot" +
                "?mac=" + encodeURIComponent("$(mac)") +
                "&ip=" + encodeURIComponent("$(ip)") +
                "&link-login=" + encodeURIComponent("$(link-login-only)") +
                "&link-orig=" + encodeURIComponent("$(link-orig)") +
                "&error=" + encodeURIComponent("$(error)");
            window.location.replace(redirectUrl);
        }
    </script>
</head>
<body onload="doRedirect()">
    <div class="redirect-box">
        <h2>Connecting to Portal</h2>
        <p>Please wait while we redirect you to view packages...</p>
        <div class="loader"></div>
    </div>
</body>
</html>
```
