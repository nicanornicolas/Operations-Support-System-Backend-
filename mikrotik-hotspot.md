# MikroTik Hotspot Configuration Guide
## Integration with IBS Billing Portal

> **Verified against live code (2026-09-04):** hotspot RADIUS provisioning (`POST
> /api/v1/hotspot/provision/radius/{deviceId}`) and fixup exist and push the RADIUS client, hotspot profile,
> and walled-garden to the router. ⚠️ **Exposure (High, flagged — not fixed):** the whole `/api/v1/hotspot/**`
> block is currently **public** (`SecurityConfig.java:280`), so the admin provisioning/fixup endpoints are
> unauthenticated today. The hotspot **server/bridge/IP-pool/DHCP must still be created manually or via the
> ZTP script** — the API does not create them. RouterOS commands below are unchanged. RADIUS secret env:
> **`RADIUS_SHARED_SECRET`**. See `NOC_USER_STORY_REGRESSION_ANALYSIS.md`.

This guide provides a configuration walkthrough for setting up your MikroTik router to serve as a Hotspot gateway integrated with the Internet Billing System (IBS). It explains the physical network topology, WireGuard VPN configuration, step-by-step Hotspot setup commands, RADIUS integration, and the client login redirect page.

---

## 1. Network Topology & Physical Connections

To ensure the hotspot behaves correctly across multiple routers, the physical wiring and device settings must follow a strict layout.

### Physical Wiring Diagram

```
                 Internet (ISP)
                       │
              [ether1 (WAN Port)]
                       │
             ┌──────────────────┐
             │  MikroTik Router │
             │ (Hotspot Gateway)│
             └─┬──────────────┬─┘
  [ether2]     │              │     [ether3-10]
               ▼              ▼
         ┌───────────┐  ┌───────────┐
         │ Router A  │  │ Router B  │  <─── Secondary Routers (APs)
         │ (AP Mode) │  │ (AP Mode) │
         └─────┬─────┘  └───────────┘
               │ (LAN-to-LAN)
               ▼
         ┌───────────┐
         │ Router C  │  <─── Cascaded Router (AP Mode)
         │ (AP Mode) │
         └───────────┘
```

### Critical Rules for Secondary & Cascaded Routers
Because the IBS Billing system authenticates users by their device's unique physical **MAC Address**, all downstream routers (Router A, B, C, etc.) must act as transparent Access Points (APs):

1. **Disable DHCP Server**: You must turn off DHCP on every secondary/cascaded router. If they assign IP addresses, clients will get conflicting subnets and bypass the MikroTik Hotspot.
2. **Use LAN Ports Only (LAN-to-LAN)**: Connect cables from the MikroTik's LAN ports (`ether2-10`) into the **LAN ports** (not the WAN ports) of the secondary routers. Similarly, connect cascaded routers LAN-to-LAN. 
   *(Exception: If the router has a dedicated "Access Point Mode" setting that converts its WAN port into a LAN bridge port, you may use it).*
3. **Avoid Double NAT**: If a secondary router acts as a DHCP/NAT gateway, the MikroTik will only see the MAC address of that secondary router instead of the individual phone or laptop. Consequently, once one client pays and logs in, **everyone connected to that router will get free internet access**.

---

## 2. WireGuard VPN Configuration (Secure Tunnel)

The IBS backend communicates with your MikroTik router securely over a WireGuard VPN tunnel. This tunnel allows the backend to perform API logins and routes RADIUS traffic safely.

Run these commands on the MikroTik router to establish the VPN connection to the server:

```routeros
# 1. Create the WireGuard interface
/interface wireguard
add listen-port=51820 name=wg-ibs comment="IBS Secure Tunnel"

# 2. Retrieve the MikroTik Router Public Key
/interface wireguard print
# Copy the generated "public-key" value. You will need to add it to the 
# production server configuration under the peers section.

# 3. Configure the WireGuard peer pointing to the production server IP
# Replace <SERVER_PUBLIC_KEY> with the production server's WireGuard public key.
/interface wireguard peers
add allowed-address=192.168.216.0/24,10.8.0.0/24 interface=wg-ibs \
    public-key="<SERVER_PUBLIC_KEY>" endpoint-address=92.205.59.234 \
    endpoint-port=51820 persistent-keepalive=25s

# 4. Assign the VPN IP address to the WireGuard interface
# Replace 192.168.216.2 with your designated router VPN IP address
/ip address
add address=192.168.216.2/24 interface=wg-ibs comment="IBS VPN Interface IP"
```

### Enable RouterOS API
To allow the billing system to perform automated client logins (if using Hybrid Mode), enable the API service and create a dedicated API user:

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

---

## 3. Hotspot Gateway Configuration

Run the following commands in the MikroTik Terminal (CLI) or configure the equivalent settings in Winbox/Webfig.

### Step A: Reset and Create Bridge
We bridge ports `ether2` through `ether10` to create a single broadcast domain for the hotspot.

```routeros
# Create the bridge interface
/interface bridge
add name=bridge-hotspot comment="Hotspot LAN Bridge"

# Add ports ether2 to ether10 to the bridge
/interface bridge port
add bridge=bridge-hotspot interface=ether2
add bridge=bridge-hotspot interface=ether3
add bridge=bridge-hotspot interface=ether4
add bridge=bridge-hotspot interface=ether5
add bridge=bridge-hotspot interface=ether6
add bridge=bridge-hotspot interface=ether7
add bridge=bridge-hotspot interface=ether8
add bridge=bridge-hotspot interface=ether9
add bridge=bridge-hotspot interface=ether10
```

### Step B: Configure WAN (Internet Input) on ether1
Configure `ether1` to receive internet from your ISP and configure NAT masquerade.

```routeros
# Set up DHCP Client on ether1 to receive internet from ISP
/ip dhcp-client
add interface=ether1 disabled=no comment="ISP Internet Access"

# Create NAT Masquerade rule to share internet with local clients
/ip firewall nat
add chain=srcnat out-interface=ether1 action=masquerade comment="NAT for WAN"
```

### Step C: IP Addressing and DHCP Server
Assign a subnet for the hotspot clients and set up DHCP.

```routeros
# Assign IP address to the hotspot bridge
/ip address
add address=10.5.50.1/24 interface=bridge-hotspot comment="Hotspot Gateway IP"

# Create a pool of IP addresses for clients
/ip pool
add name=hs-pool-3 ranges=10.5.50.2-10.5.50.254

# Enable MikroTik to process and resolve client DNS requests
/ip dns
set allow-remote-requests=yes servers=8.8.8.8,8.8.4.4

# Create the DHCP Server
/ip dhcp-server
add address-pool=hs-pool-3 interface=bridge-hotspot name=dhcp1 disabled=no

# Define DHCP network parameters (MikroTik acts as gateway and DNS)
/ip dhcp-server network
add address=10.5.50.0/24 gateway=10.5.50.1 dns-server=10.5.50.1
```

### Step D: Hotspot Server Configuration
Create the Hotspot profile and server instance.

```routeros
# Create the Hotspot Profile
# Use a custom dns-name like "hotspot.local" to handle captive portal queries
/ip hotspot profile
add name=hsprof1 hotspot-address=10.5.50.1 dns-name=hotspot.local login-by=http-chap,http-pap,cookie,mac http-proxy=0.0.0.0:0 html-directory=hotspot

# Create the Hotspot Server on the bridge interface
/ip hotspot
add name=hotspot1 interface=bridge-hotspot address-pool=hs-pool-3 profile=hsprof1 disabled=no
```

### Step E: Configure Walled Garden (CRITICAL)
Before users authenticate, they cannot access the internet. You must whitelist your external portal's domain and IP so their devices can load the packages page.

```routeros
# Allow access to the production server IP address in the Walled Garden IP list
/ip hotspot walled-garden ip
add action=accept dst-address=92.205.59.234 comment="Allow access to external billing portal IP"

# Add the external billing domain to the Walled Garden IP list (handles HTTPS/443 and HTTP/80)
/ip hotspot walled-garden ip
add action=accept dst-host=beesmartbedak.com comment="Allow access to external billing portal domain"
```
> [!NOTE]
> If your billing website pulls styling assets, fonts, or payment gateway logos from external resources (e.g. CDNs or Google Fonts), you must also whitelist those hostnames using:
> `/ip hotspot walled-garden add dst-host=fonts.googleapis.com`

### Step F: Configure RADIUS Integration
To enable FreeRADIUS integration to validate client vouchers and session accounting:

```routeros
# Option 1: Point to RADIUS over the WireGuard VPN Interface (RECOMMENDED)
# VPN Server Gateway is usually 192.168.216.1 (or 10.8.0.1). Set src-address to your router's VPN IP.
/radius
add service=hotspot address=192.168.216.1 secret=testing123 authentication-port=1812 accounting-port=1813 src-address=192.168.216.2 timeout=3s comment="IBS RADIUS via VPN"

# Option 2: Point to RADIUS over the Server Public IP address (Alternative)
# /radius
# add service=hotspot address=92.205.59.234 secret=testing123 authentication-port=1812 accounting-port=1813 timeout=3s comment="IBS RADIUS via Public IP"

# Enable RADIUS incoming (CoA / PoD) to allow immediate session termination from the backend
/radius incoming
set accept=yes port=3799

# Configure the Hotspot Profile to use RADIUS authentication and accounting
/ip hotspot profile
set hsprof1 use-radius=yes radius-accounting=yes
```
*(Alternatively, you can call the backend API endpoint mapped to `HotspotSessionService.provisionHotspotRadius(...)` which executes these commands programmatically).*

---

## 4. Configuring the External Redirect (login.html)

When a phone connects to the network, MikroTik intercepts HTTP requests and displays the local file `login.html`. We must customize this file to redirect clients to the billing server portal at `https://beesmartbedak.com/hotspot`.

### The Custom `login.html` Code
Replace the contents of the `login.html` file on the MikroTik router with the following code. It passes the user's IP, MAC address, and other variables to your external portal:

```html
<!DOCTYPE html PUBLIC "-//W3C//DTD XHTML 1.0 Transitional//EN"
   "http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd">
<html xmlns="http://www.w3.org/1999/xhtml">
<head>
    <meta http-equiv="Content-Type" content="text/html; charset=UTF-8" />
    <meta http-equiv="pragma" content="no-cache" />
    <meta http-equiv="expires" content="-1" />
    <!-- Meta refresh fallback redirect -->
    <meta http-equiv="refresh" content="0; url=https://beesmartbedak.com/hotspot?mac=$(mac)&ip=$(ip)&link-login=$(link-login-only)&link-orig=$(link-orig)&error=$(error)" />
    <title>Internet Billing System - Redirecting</title>
    <style type="text/css">
        body {
            font-family: 'Segoe UI', Tahoma, Geneva, Verdana, sans-serif;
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
        // Immediate JavaScript redirect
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

### How to Upload the Redirect Page to MikroTik
1. Open **Winbox** and connect to your MikroTik router.
2. Click on **Files** in the left-hand menu.
3. Locate the `hotspot` directory (on some newer RouterOS platforms, it may be inside `flash/hotspot`).
4. Save the HTML code above into a file named `login.html` on your computer.
5. Drag and drop your new `login.html` directly into the `hotspot` (or `flash/hotspot`) folder on the MikroTik, overwriting the default page.

---

## 5. End-to-End Client Workflow & Session Expiry Lockout

Here is how the application matches up with this hardware configuration:

1. **Association**: A client connects to the WiFi network broadcast by one of your AP routers.
2. **DHCP Request**: The client's phone broadcasts a DHCP request. The AP routers pass it through to the MikroTik LAN bridge. MikroTik allocates an IP (e.g., `10.5.50.15`) from `hs-pool-3`.
3. **Intercept & Redirect**: The phone detects a captive portal and sends a background HTTP probe. MikroTik intercepts this probe and redirects the client to its local `login.html`.
4. **External Portal Load**: The local `login.html` instantly redirects the phone to `https://beesmartbedak.com/hotspot?mac=AA:BB:CC:DD:EE:FF&ip=10.5.50.15...`. Because `beesmartbedak.com` and `92.205.59.234` are in the **Walled Garden**, the phone successfully connects and displays your package selection screen.
5. **Purchase**: The client selects a package, enters their phone number, and submits. Your API triggers the M-Pesa STK push.
6. **Activation**:
   - Once the payment completes, the payment callback informs the application.
   - The application generates a voucher and adds it to the RADIUS database.
   - The application also inserts the `'Session-Timeout'` parameter into the `radreply` table, set to the duration of the purchased package (in seconds).
   - If **Hybrid Mode** is active (`radiusOnlyMode = false`), the `HotspotSessionService` logs into the MikroTik API programmatically using the client's MAC address, granting internet access immediately without requiring the client to input any voucher code.
   - If **RADIUS-Only Mode** is active, the external portal redirects the browser back to the MikroTik hotspot using the parameter `$(link-login)` and submits the voucher credentials to authenticate.
7. **Session Expiry & Immediate Lockout**:
   - **Automatic Local Timeout**: The MikroTik router receives the `Session-Timeout` attribute from RADIUS and automatically terminates the user's active connection when this duration is reached.
   - **Backend Expired Cleanup**: The Spring Boot application scheduler scans for expired sessions, updates their state to `EXPIRED`, and deletes their credentials from the RADIUS database (`radcheck`/`radreply`).
   - **Immediate Force Disconnect (CoA / PoD)**: If a session is manually disconnected or suspended, the FreeRADIUS server sends a Disconnect-Request packet to the MikroTik router on port `3799` (RADIUS Incoming), forcing the MikroTik router to immediately kick the active user off the network.
   - **Lockout Verification**: Once the credentials are deleted from the RADIUS database, any future attempt by the client device to authenticate using the same voucher code will be rejected by the RADIUS server, ensuring total lockout.
