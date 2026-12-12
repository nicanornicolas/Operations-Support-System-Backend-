---
description: How to put a Tenda router in the cascaded PPPoE chain as a DHCP server feeding a MikroTik (IBS site router).
---

# Tenda as a DHCP server in the cascaded chain

The Tenda menu names below follow the common web UI on AC-series models (AC6, AC10, AC1200 and similar), reached at `http://192.168.0.1` or `tendawifi.com`. Older N-series and newer Wi-Fi 6 models use slightly different labels, but the same settings exist on all of them.

Checked on 2026-10-21 against the IBS setup script and the Tukutane incident (router-provisioning-guide.md, top of the guide). Nothing in the IBS system changes for a Tenda uplink.

## 1. Where the Tenda goes

```
ISP line ─► Primary router (PPPoE passthrough)
              │ LAN port
              │ Cat6
              ▼
           Tenda  WAN port  ── dials PPPoE (or takes DHCP from the primary)
              │ LAN port(s)  ── DHCP server 192.168.20.0/24
              │ Cat6, one per MikroTik
              ▼
           MikroTik  ether1 ── DHCP client, gets 192.168.20.x
              │ every other port
              ▼
           Customers (hotspot 10.50.50.x, PPPoE 10.10.10.x)
```

The Tenda becomes the routing layer between the primary router and the MikroTik. It hands the MikroTik an address by DHCP, which is the usual uplink the IBS setup script expects (router-provisioning-guide.md, part 3 step 6), so no change to the script is needed.

What the IBS script does with this uplink, so you know what to expect:

- It keeps the DHCP client already on `ether1` (from the MikroTik's default configuration), or adds one if there is none. It does not touch the Tenda.
- It sets the MikroTik's own DNS to `1.1.1.1` and `8.8.8.8`, whatever the Tenda hands out.
- The management tunnel to `10.8.0.1` is outbound, with a keepalive every 25 seconds, so it passes through the Tenda's NAT and the primary router's NAT without port forwarding. RADIUS and disconnects travel inside that tunnel.
- Every port except the internet port becomes a customer port. The Tenda cable must be in the port the office registers, `ether1` unless agreed otherwise.

One rule decides everything else: **only one device on each cable segment may run a DHCP server.** The primary router serves its own LAN, the Tenda serves the Tenda-to-MikroTik link, and the MikroTik serves its customer bridge. Each must use a different subnet.

**Second rule: customers connect only to MikroTik ports.** Anything plugged into the Tenda, by cable or by its Wi-Fi, gets internet without paying and without appearing in the system.

## 2. Pick the subnets first

| Segment | Owner of DHCP | Subnet to use |
|---|---|---|
| Primary router LAN | Primary router | Whatever it already uses (often `192.168.1.0/24`) |
| Tenda LAN → MikroTik | Tenda | `192.168.20.0/24` (Tenda at `192.168.20.1`) |
| MikroTik customer side | MikroTik (set by IBS script) | `10.50.50.0/24` hotspot, `10.10.10.0/24` PPPoE, `10.8.x.x` tunnel |

Never give the Tenda LAN `10.50.50.x`, `10.10.10.x` or `10.8.x.x`; an overlapping uplink breaks routing (router-provisioning-guide.md, 10.8 and part 13). Also avoid the Tenda default `192.168.0.0/24` if the primary router already uses it, and check the primary router is not on `192.168.20.0/24`: the Tenda's WAN and LAN would then sit in the same subnet and it will refuse or misroute.

## 3. Set up the Tenda

Do this with a laptop plugged into a Tenda LAN port and nothing in its WAN port yet. Do the Tenda first, before the MikroTik is reset.

1. **Log in** at `http://192.168.0.1`. **Set an admin password** and write it on the job card.
2. **Internet Settings → Connection type.** Choose one:
   - **PPPoE**, with the ISP username and password, if the primary router is passing PPPoE through and you want the Tenda to hold the public IP. Bring the provider's username and password: if the MikroTik used to dial PPPoE itself, its reset removes that dial-up, and the Tenda now holds it. Only one device may dial with the account.
   - **Dynamic IP (DHCP)**, if you would rather the Tenda take a private address from the primary router. Simpler, but adds one extra layer of NAT. The IBS tunnel works either way.
3. **System Settings → LAN Settings** (on some models *Advanced → LAN IP*):
   - LAN IP: `192.168.20.1`, mask `255.255.255.0`.
   - Save. The Tenda reboots; reconnect the laptop and log in at `http://192.168.20.1`.
4. **DHCP server** (same page, or *System Settings → DHCP Server*):
   - Enable: on.
   - Start `192.168.20.100`, end `192.168.20.200`, lease 1 day.
   - DNS: leave automatic, or set `1.1.1.1` and `8.8.8.8`.
5. **Close every way in for customers and strangers. All of these are required, not optional:**
   - **Wi-Fi off**, on both 2.4 GHz and 5 GHz, and **guest network off**. A Tenda Wi-Fi network is free internet that bypasses billing.
   - **Remote (web) management off**, and **UPnP off**. Leave the firewall on.
   - **Cover or label the spare LAN ports** "IBS uplink only, no customers".
6. **Keep the Tenda in Router mode.** If its menu has "Wireless Repeating", "WISP" or "AP mode", leave them off: AP mode turns off the DHCP server and NAT, which is the opposite of what you want here.
7. Now plug the Cat6 from the **primary router's LAN port into the Tenda's WAN port.** On the Tenda status page, the WAN should show "Connected" with an address (public if PPPoE, private if DHCP).
8. **Prove the Tenda alone works:** the laptop on a Tenda LAN port gets `192.168.20.x` and opens a web page. Do not continue until it does.
9. **Power the Tenda from the same source as the MikroTik** (same UPS or socket strip). A Tenda that stays off after a power cut cuts the site off as surely as a dead MikroTik.

## 4. Set up the MikroTik

1. Plug the Cat6 from a **Tenda LAN port into MikroTik `ether1`.** Your laptop goes into another MikroTik port (`ether2`), not the Tenda: WinBox by MAC address works on customer ports only once the IBS script has run.
2. A reset MikroTik (Card B) keeps its default configuration, which runs a DHCP client on `ether1`. Check:
   ```
   /ip dhcp-client print
   ```
   It should show `ether1` bound with `192.168.20.x`.
3. If the list is empty, or `ether1` carries a static `192.168.88.1`, fix it (same commands as router-provisioning-guide.md, 4.8):
   ```
   /ip address remove [find interface=ether1]
   /ip dhcp-client add interface=ether1 disabled=no
   ```
4. **Reserve an address for each MikroTik on the Tenda** (*Advanced → DHCP Reservation* or *Static IP Assignment*, wording varies). The MikroTik appears in the Tenda's client list; bind its MAC to `192.168.20.2`. A second MikroTik behind the same Tenda gets `192.168.20.3`. Write which is which on the job card. Then renew on the MikroTik:
   ```
   /ip dhcp-client renew [find interface=ether1]
   ```
5. Test internet and DNS (Card A, step 4):
   ```
   /ping 192.168.20.1 count=3
   /ping 8.8.8.8 count=3
   /ping api.beesmartbedak.com count=3
   ```
   If the first two answer and the last fails, set DNS: `/ip dns set servers=1.1.1.1,8.8.8.8`.
6. Carry on with IBS provisioning as normal (router-provisioning-guide.md, parts 5 to 9). The office registers the internet port as `ether1`. A router that was linked before is linked again under its **exact existing name** (11.1).

Two MikroTiks behind one Tenda (as at Tukutane, Beesmart C and Beesmart K) each have their own tunnel and their own record; they share the Tenda's public address, which is normal. Do them one at a time.

## 5. If the MikroTik must dial PPPoE itself

A Tenda in Router mode does not pass PPPoE through to its LAN, so you cannot have both "Tenda is the DHCP server" and "MikroTik dials the ISP" on the same link. You have two choices:

- **Keep the plan above** and let the Tenda dial (recommended). The MikroTik just uses DHCP.
- **Put the MikroTik on the primary router directly**, or on a Tenda set to AP mode (which then acts as a plain switch), and use the PPPoE client from router-provisioning-guide.md, 4.9, **before** the IBS command is run:
  ```
  /interface pppoe-client add name=pppoe-wan interface=ether1 user="<provider username>" password="<provider password>" add-default-route=yes use-peer-dns=yes disabled=no
  ```
  In this case the Tenda is not a DHCP server at all, and the Wi-Fi and spare-port rules in 3.5 still apply.

## 6. Power-cut check with a Tenda

Card C's power-cut check covers the whole chain, not the MikroTik alone:

1. Pull the power of the **Tenda and the MikroTik together** for 30 seconds, then restore it.
2. Pull the power of the **Tenda alone** for 30 seconds, then restore it.

Each time, within five minutes: the Tenda's WAN shows "Connected", `/ping 10.8.0.1 count=3` on the MikroTik answers, and a phone can sign in. If the Tenda dials PPPoE, its public address may change after the cut; the router reconnects by itself, and the router page's **Contact** card notes the new address. That is expected.

## 7. Checks when it does not work

| Symptom | Likely cause | Fix |
|---|---|---|
| Tenda WAN never connects (PPPoE) | Primary router not passing PPPoE, or a second session not allowed by the ISP | Enable PPPoE passthrough on the primary, or switch the Tenda WAN to Dynamic IP |
| Tenda WAN gets an address but no internet | Tenda LAN subnet equals the primary's LAN subnet | Change the Tenda LAN to `192.168.20.1` |
| MikroTik `ether1` gets nothing | Cable in a Tenda WAN port, or Tenda DHCP disabled, or Tenda in AP mode | Use a Tenda LAN port; re-check steps 3.4 and 3.6 |
| MikroTik gets `169.254.x.x` or `192.168.88.x` on ether1 | Static default address still on ether1 | Run the commands in 4.3 |
| Customers get `192.168.20.x` addresses | A customer is plugged into the Tenda, or the Tenda's Wi-Fi is on | Customers connect only to MikroTik ports other than `ether1`; Wi-Fi off (3.5) |
| Router lost internet after the IBS command | The Tenda cable is not in the port registered as the internet port | Move it to that port, or register again with the right port (router-provisioning-guide.md, 10.8) |
| Pings work but dashboard shows router offline | Not a Tenda issue | The router page's **Contact** card says which channel is silent; then router-provisioning-guide.md, section 10 and Card F |
