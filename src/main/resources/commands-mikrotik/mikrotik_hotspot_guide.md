# MikroTik Hotspot Setup Guide
## IKONEX ENTERPRISES — Step by Step

---

## Overview

This document covers all steps taken to enable the MikroTik hotspot so that
clients connecting to the Tenda WiFi are intercepted and shown a login page
before getting internet access.

---

## Step 1 — Check Hotspot Status

**Command:**
```
/ip hotspot print
```

**Output showed:**
```
# NAME      INTERFACE  ADDRESS-POOL  PROFILE  IDLE-TIMEOUT
0 I hotspot1  ether2   hs-pool-3     hsprof1  5m
```

**Explanation:**
The `I` flag means **INVALID** — the hotspot was configured but not working.
This happens when MikroTik cannot find the hotspot IP address on the interface.
In this case `10.5.50.1` was assigned to `ether2` but was disabled.

---

## Step 2 — Check IP Addresses

**Command:**
```
/ip address print
```

**Output showed:**
```
2 X  10.5.50.1/24   10.5.50.0   ether2
```

**Explanation:**
The `X` flag means **DISABLED**. The IP address `10.5.50.1` on `ether2`
(the hotspot interface) was turned off. Without this IP, MikroTik cannot
run the hotspot on that interface — which caused the INVALID flag.

---

## Step 3 — Enable the Hotspot IP Address

**Command:**
```
/ip address enable 2
```

**Explanation:**
This enabled IP address number `2` in the list (`10.5.50.1/24` on `ether2`).
After this the `X` flag disappeared from the IP address list.

---

## Step 4 — Re-enable the Hotspot

**Command:**
```
/ip hotspot enable 0
```

**Explanation:**
After enabling the IP, we re-enabled hotspot number `0` (hotspot1).
Running `/ip hotspot print` again confirmed the `I` (INVALID) flag was gone.

---

## Step 5 — Check DHCP Server and Pool

**Commands:**
```
/ip pool print
/ip dhcp-server print
/ip dhcp-server network print
```

**What we found:**
- Pool `hs-pool-3` existed with range `10.5.50.2-10.5.50.254` ✅
- DHCP server `dhcp1` on `ether2` using `hs-pool-3` ✅
- DHCP network `10.5.50.0/24` had **no DNS server** ❌

**Explanation:**
The DHCP pool and server were already configured correctly.
However the hotspot network had no DNS server set — this meant
clients could get an IP address but could not resolve domain names,
so the hotspot redirect page never fired.

---

## Step 6 — Add DNS Server to Hotspot Network

**Command:**
```
/ip dhcp-server network set 0 dns-server=10.5.50.1
```

**Explanation:**
This told MikroTik to give clients `10.5.50.1` (the MikroTik itself)
as their DNS server. MikroTik then intercepts DNS queries and uses
them to redirect clients to the hotspot login page.

---

## Step 7 — Fix the Broken HTTP Proxy

**Command:**
```
/ip hotspot profile set hsprof1 http-proxy=0.0.0.0:0
```

**Explanation:**
The hotspot profile `hsprof1` had an incorrect proxy set:
`http-proxy=184.168.21.114:24`. Port 24 is not a valid proxy port
and the IP was external — this was breaking the login page redirect.
Setting it to `0.0.0.0:0` clears the proxy and lets MikroTik handle
redirects natively.

---

## Step 8 — Enable DNS Remote Requests

**Command:**
```
/ip dns set allow-remote-requests=yes
```

**Explanation:**
This allows MikroTik to answer DNS queries from clients on the network.
Without this, even though clients were told to use `10.5.50.1` as DNS,
MikroTik would refuse to answer their queries.

---

## Step 9 — Add Proper DNS Servers

**Command:**
```
/ip dns set servers=8.8.8.8,8.8.4.4
```

**Explanation:**
MikroTik's DNS `servers` field was empty — it was only using a dynamic
server from the ISP (`192.168.0.1`). Adding Google's DNS servers
(`8.8.8.8` and `8.8.4.4`) ensures reliable DNS resolution for all clients.

---

## Step 10 — Physical Cable Fix (The Final Fix)

**Problem:**
Even after all MikroTik configuration was correct, phones connecting to
the Tenda WiFi were getting `192.168.0.x` IPs instead of `10.5.50.x`.
This meant the Tenda was acting as a **router** (doing its own NAT)
instead of a simple **access point**.

**Root cause:**
The cable from MikroTik `ether2` was plugged into the **Tenda's WAN port**.
This made Tenda think it was connected to the internet and act as a full router,
assigning its own `192.168.0.x` IPs to clients. MikroTik never saw the clients
so the hotspot could never intercept them.

**Fix:**
Moved the cable from the **Tenda WAN port** to **Tenda LAN port 1**.

```
Before:  MikroTik ether2 ──► Tenda WAN port  ❌
After:   MikroTik ether2 ──► Tenda LAN port 1 ✅
```

**Explanation:**
When the cable is in a LAN port, Tenda becomes a dumb wireless access point.
It only broadcasts the WiFi signal. All routing, DHCP, and hotspot logic
is handled entirely by MikroTik. Clients now get `10.5.50.x` IPs from
MikroTik's hotspot pool and are intercepted by the login page.

---

## Final Network Topology

```
Internet (ISP)
      │
   ether1 — WAN port (internet source)
      │
   MikroTik (IKONEX ENTERPRISES)
   - Hotspot on ether2 (10.5.50.1/24)
   - DHCP pool: 10.5.50.2 - 10.5.50.254
   - DNS: 8.8.8.8 / 8.8.4.4
      │
   ether2 — Hotspot port
      │
   Tenda LAN port (AP mode — just broadcasts WiFi)
      │
   Clients connect to Tenda WiFi
      │
   Get IP: 10.5.50.x from MikroTik
      │
   Open browser → MikroTik intercepts → Login page appears
      │
   Enter username/password → Internet access granted
```

---

## All Commands Summary

| Step | Command | Purpose |
|------|---------|---------|
| 1 | `/ip hotspot print` | Check hotspot status |
| 2 | `/ip address print` | Check IP addresses |
| 3 | `/ip address enable 2` | Enable hotspot IP on ether2 |
| 4 | `/ip hotspot enable 0` | Re-enable hotspot |
| 5 | `/ip pool print` | Verify IP pool exists |
| 5 | `/ip dhcp-server print` | Verify DHCP server |
| 5 | `/ip dhcp-server network print` | Check DHCP network config |
| 6 | `/ip dhcp-server network set 0 dns-server=10.5.50.1` | Add DNS to hotspot network |
| 7 | `/ip hotspot profile set hsprof1 http-proxy=0.0.0.0:0` | Fix broken proxy |
| 8 | `/ip dns set allow-remote-requests=yes` | Allow MikroTik to answer DNS |
| 9 | `/ip dns set servers=8.8.8.8,8.8.4.4` | Set reliable DNS servers |
| 10 | Physical | Move cable from Tenda WAN → Tenda LAN port |

---

*Configured on MikroTik RouterOS 7.20.6 (stable) — IKONEX ENTERPRISES*
*Date: March 2026*
