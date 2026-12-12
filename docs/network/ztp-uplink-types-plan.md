# ZTP: any uplink (SFP, VLAN, static, PPPoE, LTE)

Plan for step 3 of the 22 Oct uplink review. Status: not started. Written 23 Oct 2026 against upstream/dev `d61de757`.

**Status 23 Oct 2026:** sections 3, 4, 5 and 6 are built, not deployed: backend branch
`feat/ztp-uplink-detect-downlinks` (worktree `../internet-billing-systemb-uplinkztp`, migration
`V2026102301`), frontend branch of the same name (worktree `../internet-billing-systemf-uplinkztp`).
Decisions 1, 2 and 4 in section 10 were taken as recommended. Added beyond this plan: **downstream
ports** (default ether7 and ether8) that stay out of the bridge and feed the next router over a routed
/30 with DHCP (section 5b of the script). Not built: section 7 ("Fix internet port list") and the
guide updates (section 9). Section 8 bench cases must pass first; add two downstream cases: a second
ZTP router on ether7 gets its address and links itself; a laptop on ether8 gets internet with no
captive portal (expected, see the warning in the wizard).

## 1. The problem

New sites (BEDAK-UJAMAA 1 and 2) get their internet from Icon Fiber as a **tagged VLAN on an SFP port with a static
address**. On Ujamaa 2:

```
INTERNET_VLAN_2755  vlan on sfp-sfpplus1, 102.215.79.141, gateway 102.215.79.140 (static route, check-gateway=ping)
ibs-wan             ether1 only (not running)
NAT                 "IBS NAT" out-interface-list=ibs-wan     <- matches nothing
                    "IBS NAT" out-interface=INTERNET_VLAN_2755 <- added by hand, the only reason customers browse
```

ZTP cannot describe this uplink. What `ScriptTemplateEngine` does with the single `{{wan}}` name:

| Section | What it does | Wizard says `ether1` (default) | Wizard says `sfp-sfpplus1` | Wizard says `INTERNET_VLAN_2755` |
|---|---|---|---|---|
| 2. WAN | Adds a DHCP client on `{{wan}}` when it has no address or client | Adds a useless DHCP client on ether1 | Adds a DHCP client on the tagged port | Skipped (it has an address) |
| 2. ibs-wan | `{{wan}}` + PPPoE clients on it | ether1: NAT and firewall miss the real uplink | The physical port: traffic leaves by the VLAN, so NAT and firewall still miss | Correct |
| 5. Bridge | Every ethernet/SFP port except `{{wan}}` into `bridge-subscribers` | **SFP bridged, the uplink dies** | Correct | **SFP bridged, the uplink dies** |
| 9. NAT | Deletes every non-dynamic NAT rule, adds one on ibs-wan | Hand-made rule deleted, no NAT | No NAT | Correct |

No value in the wizard works for an SFP+VLAN site. In two of the three cases the script cuts the site's internet
half-way through. The tunnel then never comes up and the router can only be reached on site (WinBox by MAC).
Ujamaa 2 was rescued by hand. The rescue left `ibs-wan` wrong, which gives:
- the false "Internet poor / WAN port down" on the uplink panel;
- **a public static address with no inbound filter**: port 80 and the DNS resolver are reachable from the
  internet, because "IBS drop WAN inbound" is keyed on `ibs-wan`.

The same gap affects PPPoE over a VLAN (common on fiber), LTE uplinks, and a second (failover) uplink. The guide
already lists those as unsupported (`router-provisioning-guide.md` part 14).

## 2. The principle: detect the uplink, don't configure it

The router fetches the ZTP script over the internet (`/tool fetch` in the bootstrap command). **By the time the
script runs, the uplink already works.** So the script doesn't need to be told which port is the internet: it can
ask the router which interface its active default route leaves by, then walk down to the physical port.

```
default route 0.0.0.0/0 (active, main)
  immediate-gw = 102.215.79.140%INTERNET_VLAN_2755
     INTERNET_VLAN_2755  type vlan       -> interface sfp-sfpplus1
     sfp-sfpplus1        type ether      -> stop: physical port
uplink chain = INTERNET_VLAN_2755, sfp-sfpplus1
```

Rules that follow:

1. **Section 0 runs first and changes nothing.** If the uplink can't be worked out, the script logs why and stops
   before section 1. The router is left exactly as it was, and the same command can be run again once it's fixed
   (the session stays DELIVERED; `openSession` only refuses REVOKED and COMPLETED, and expiry).
2. **Every interface in the chain goes into `ibs-wan`.** NAT, MSS clamp and the WAN drop rules then cover the L3
   interface the traffic really leaves by.
3. **No port in the chain is ever bridged.**
4. **Other client uplinks are kept too**: any interface with a DHCP client or a PPPoE client (and their parents)
   also goes into `ibs-wan` and stays out of the bridge. This covers a failover uplink, and matches today's
   behaviour for PPPoE on the WAN port.
5. **The script never creates or changes the uplink.** The "add DHCP client on `{{wan}}`" line goes away; the
   uplink had to work for the fetch.
6. **The wizard's port becomes an optional check, not an instruction.** If the office enters a name, the script
   stops (rule 1) unless that name is in the detected chain. It catches "cable in the wrong port" before anything
   is touched.
7. **An uplink that rides on a bridge stops the script** (e.g. the provider's cable in a port that is part of the
   default-configuration `bridge`). Bridge members can't be told apart safely, and section 5 rebuilds the bridges.
   The technician takes the internet port out of the bridge first (new guide section 4.10).

## 3. The RouterOS part (section 0)

A draft. **Every line must be tried on a bench router before it ships** (section 8): the `find where active`
filter, the `immediate-gw` format and `type` values below come from RouterOS 7 documentation and observed output
(`immediate-gw=102.215.79.140%INTERNET_VLAN_2755` on Ujamaa 2), not from a run of this snippet. ZTP routers are all
RouterOS 7 (the tunnel is WireGuard). The script already relies on `:local` surviving across lines in an imported
file (`$hsDir` in sections 6 and 10), so the snippet uses `:local` too.

```
# 0. The uplink: whatever this router fetched the script over. Nothing is changed in this section;
#    if the uplink cannot be worked out the script stops here and the router is left as it was.
:local wanExpected "{{wan}}"
:local wanKeep [:toarray ""]
:local stop do={ :log error ("IBS ZTP: stopped, nothing was changed. " . $1); :error "IBS ZTP stopped" }

:local defaults [/ip route find where dst-address="0.0.0.0/0" && active && routing-table="main"]
:if ([:len $defaults] = 0) do={ $stop "No working internet route. Make the internet work first (guide 4.7), then run the same command again." }

:foreach r in=$defaults do={
    :local gw [:tostr [/ip route get $r immediate-gw]]
    :local cut [:find $gw "%"]
    :local cur $gw
    :if ([:typeof $cut] = "num") do={ :set cur [:pick $gw ($cut + 1) [:len $gw]] }
    :local more true
    :local depth 0
    :while ($more && $depth < 5) do={
        :set depth ($depth + 1)
        :if ([:len [/interface find where name=$cur]] = 0) do={ $stop ("The internet route leaves by " . $cur . ", which is not an interface.") }
        :if ([:typeof [:find $wanKeep $cur]] = "nil") do={ :set wanKeep ($wanKeep, $cur) }
        :local kind [/interface get [find where name=$cur] type]
        :set more false
        :if ($kind = "vlan") do={ :set cur [/interface vlan get [find where name=$cur] interface]; :set more true }
        :if ($kind = "pppoe-out") do={ :set cur [/interface pppoe-client get [find where name=$cur] interface]; :set more true }
        :if ($kind = "bridge") do={ $stop ("The internet arrives through the bridge " . $cur . ". Take the internet port out of the bridge (guide 4.10), then run the same command again.") }
    }
}

# Other uplinks the router dials or asks an address on (a failover line): kept as uplinks too.
:foreach c in=[/ip dhcp-client find where disabled=no] do={
    :local n [/ip dhcp-client get $c interface]
    :if ([:typeof [:find $wanKeep $n]] = "nil") do={ :set wanKeep ($wanKeep, $n) }
}
:foreach c in=[/interface pppoe-client find where disabled=no] do={
    :local n [/interface pppoe-client get $c name]
    :local p [/interface pppoe-client get $c interface]
    :if ([:typeof [:find $wanKeep $n]] = "nil") do={ :set wanKeep ($wanKeep, $n) }
    :if ([:typeof [:find $wanKeep $p]] = "nil") do={ :set wanKeep ($wanKeep, $p) }
}

:if ([:len $wanExpected] > 0 && [:typeof [:find $wanKeep $wanExpected]] = "nil") do={
    $stop ("The office registered the internet port as " . $wanExpected . ", but this router's internet uses " . [:tostr $wanKeep] . ". Move the cable, or ask the office to register the right port.")
}
:log info ("IBS ZTP: internet uplink " . [:tostr $wanKeep])
```

Notes on the draft:
- `$stop` is a local function (`do={}` with `$1`). If functions misbehave in an imported file on the bench, inline
  the two lines at each call.
- `:error` ends the import. The bootstrap command runs it with `:execute ... file=ibs-ztp-result`, so the
  technician sees the reason in `/log print where message~"IBS ZTP"`, which they already check.
- A VLAN on a bridge (`vlan` → `bridge`) stops via the bridge rule. That's intended.
- LTE (`lte`), Wi-Fi client, SFP and ethernet all end the walk as physical: nothing to strip, but they still go
  into `ibs-wan`. That removes the "LTE not covered" limitation.
- A dead default-configuration DHCP client on ether1 puts ether1 in `wanKeep` too: one fewer customer port,
  harmless. The preflight (section 5) shows it, and the technician can remove that client first if they want
  ether1 for customers.

### Changes to the existing sections

**Section 2**: delete the `:if ... /ip dhcp-client add interface="{{wan}}"` block. Replace the list build:

```
:if ([:len [/interface list find name="ibs-wan"]] = 0) do={ /interface list add name="ibs-wan" comment="IBS uplink" }
:do { /interface list member remove [find list="ibs-wan"] } on-error={}
:foreach n in=$wanKeep do={ :do { /interface list member add list="ibs-wan" interface=$n } on-error={} }
```

**Section 5** (bridge loop): replace the `$portName != "{{wan}}"` test:

```
    :if ([:typeof [:find $wanKeep $portName]] = "nil") do={
```

**Section 9**: no change. With `ibs-wan` right, the NAT rule on the list replaces any hand-made one it deletes.

`{{wan}}` now only fills `wanExpected`, and is an empty string when the office gave no port.

## 4. Backend changes

| File | Change |
|---|---|
| `ScriptTemplateEngine` | Add section 0 at the very top of `BASE`, before `/system identity`. Sections 2 and 5 as above. `ScriptParameters.wanInterface` is nullable and means "expected". `values.put("wan", q(wan))` with `""` for null. |
| `RouterProvisioningService` | Delete `DEFAULT_WAN_INTERFACE`. Do not set `interfaceUplink = "ether1"` on new routers. The script's expectation must come **from this registration only** (see below), never from the stored router field, because every ZTP router so far has `interface_uplink = 'ether1'` stored by default. Re-linking Ujamaa 2 would otherwise stop on a false mismatch. |
| `ProvisioningSession` + migration | New nullable column `expected_uplink varchar(32)`, set from `request.getWanInterface()` in `createBootstrapToken` and read in `deliverProvisioningScript`. Check the version against upstream/dev and every branch (`git ls-tree -r --name-only upstream/dev -- src/main/resources/db/migration`), and stage it with `git add -f`. |
| `BootstrapTokenRequest` | Keep the pattern. Javadoc: "optional; when given, the router stops without changes unless its internet uses this interface". |
| `NetworkRouter.interfaceUplink` | Leave it. Step 2 (uplink monitoring) records the detected uplink interface on every check. The router page can show that instead of the stored default. |

Alternative to the migration: keep using `router.interfaceUplink`, but clear it to null on every registration
that doesn't give a port. That's simpler, but it mixes "what discovery saw" (`RouterDiscoveryService` writes the
same field) with "what the office expects". The session column is cleaner.

### Tests (`ScriptTemplateEngineTest`, `RouterProvisioningServiceTest`)

- Section 0 comes before `/system identity` (index comparison on the rendered script).
- No `dhcp-client add` anywhere in the script.
- The bridge loop tests `$wanKeep`, and `{{wan}}` appears only in `wanExpected`.
- `wanExpected ""` when no port was given; the quoted name when one was. A name with `"` or `$` is escaped by `q()`
  (the request pattern already blocks them, but test the escape).
- A registration without a port stores `expected_uplink = null` even when the router record says `ether1`.
- Existing assertions that look for `interface="ether1"` in section 2 or 5 change.

## 5. Preflight command (no token, changes nothing)

Give the technician a read-only check to paste **before** the provisioning command. It prints what the script will
treat as the uplink and which ports will become customer ports. Serve it as a fixed string. The simplest place is
`BootstrapTokenResponse.preflightCommand`, shown above the main command in the wizard's step 2. It can also be
printed in the guide.

```
:local keep [:toarray ""]; :foreach r in=[/ip route find where dst-address="0.0.0.0/0" && active && routing-table="main"] do={ :local gw [:tostr [/ip route get $r immediate-gw]]; :local c [:find $gw "%"]; :if ([:typeof $c]="num") do={ :set gw [:pick $gw ($c+1) [:len $gw]] }; :local more true; :local d 0; :while ($more && $d < 5) do={ :set d ($d+1); :set keep ($keep, $gw); :local k [/interface get [find where name=$gw] type]; :set more false; :if ($k="vlan") do={ :set gw [/interface vlan get [find where name=$gw] interface]; :set more true }; :if ($k="pppoe-out") do={ :set gw [/interface pppoe-client get [find where name=$gw] interface]; :set more true }; :if ($k="bridge") do={ :put ("STOP: internet arrives through bridge " . $gw) } } }; :put ("Internet: " . [:tostr $keep]); :foreach p in=[/interface ethernet find] do={ :local n [/interface ethernet get $p name]; :if ([:typeof [:find $keep $n]]="nil") do={ :put ("Customer port: " . $n) } }
```

The preflight leaves out the DHCP/PPPoE client rule (rule 4) for brevity. The real script keeps those ports out of
the bridge too. Either add it here or say so in the wizard text.

## 6. Frontend changes (`internet-billing-systemf`)

- `components/provisioning/Step1Identity.tsx`: the field becomes **optional**, starts empty, and the `required *`
  mark goes. Send `wanInterface` only when it's non-empty (drop the `port !== "ether1"` special case).
  - Label: "Internet port (optional check)".
  - Help: "Leave empty: the router keeps the connection it uses to fetch the command (Ethernet, SFP, VLAN, PPPoE
    or LTE) as its internet, and turns every other port into a customer port. Enter a name, for example
    `sfp-sfpplus1` or `INTERNET_VLAN_2755`, to have the router stop without changing anything if its internet
    is somewhere else."
- `lib/types/provisioning.ts`: comment "Omitted means ether1" becomes "Omitted means detected on the router".
- `lib/utils/ztp-validation.ts`: message "such as ether1" becomes "such as ether1 or sfp-sfpplus1".
- Command step: show the preflight command (section 5) with its own copy button, before the provisioning command.

## 7. Routers already linked: repair `ibs-wan` without re-linking

Ujamaa 1 and 2 (and any other router step 2's drift line flags) need `ibs-wan` fixed **without** running ZTP
again. Re-running ZTP also rebuilds the bridge, NAT, hotspot and tunnel, which is far more than the problem needs.

Add a maintenance action, **"Fix internet port list"**, next to Reprovision in `MikrotikMaintenanceActionService`.
It works over the API, in Java (testable, no script parsing):
1. Read `/ip/route/print ?dst-address=0.0.0.0/0`, keep active routes in table `main`, and take each route's
   interface. Step 2 adds `UplinkProbes.routeInterface(Map)` in `network/uplink` for this; reuse it.
2. Walk the chain with `/interface/print` (type), `/interface/vlan/print` and `/interface/pppoe-client/print`
   (parent), as in section 3. On a bridge, stop and report.
3. `/interface/list/member/add list=ibs-wan interface=X` for every chain interface not already in the list.
   **Never remove a member** (the technician may know something we don't).
4. Return what was added. Audit log entry. SYSADMIN and 01 only, like Reprovision.

Effect on the router: the ZTP drop rules begin to apply to the real uplink. Inbound connections from the internet
that aren't replies (port 80, DNS, anything port-forwarded is still allowed through `connection-nat-state=dstnat`)
are dropped. The WireGuard tunnel and RADIUS aren't affected: the router starts both, so their traffic counts as
established. The hand-made VLAN masquerade rule becomes redundant; leave it.

Don't fold this into "Reprovision every out-of-date router" until it has run safely on Ujamaa 1 and 2 by hand.

## 8. Bench test before shipping

On a spare RouterOS 7 router, for each case: `/export file=before`, run the preflight, run the command, wait
2 minutes, `/log print where message~"IBS ZTP"`, `/export file=after`, compare.

| # | Uplink | Expected |
|---|---|---|
| 1 | ether1, DHCP (Starlink-like) | Same result as today: ibs-wan = ether1, ether2.. bridged |
| 2 | VLAN 2755 on sfp-sfpplus1, static address + route | ibs-wan = VLAN + SFP; SFP not bridged; ether1 bridged; customers browse; tunnel up |
| 3 | PPPoE client on ether1 | ibs-wan = pppoe-out + ether1 |
| 4 | PPPoE on a VLAN on the SFP | ibs-wan = pppoe-out + VLAN + SFP |
| 5 | LTE (if a test modem exists) | ibs-wan = lte1; all ethernet bridged |
| 6 | Internet port inside the default `bridge` | Stops; before/after exports identical; same command works after the port is taken out |
| 7 | Wizard port `ether1`, internet on SFP | Stops; exports identical |
| 8 | Run the same command twice (re-link) on case 2 | Same result, no duplicate list members or rules |
| 9 | Default config with a DHCP client on ether1, internet on SFP | ether1 also kept out of the bridge (rule 4); preflight showed it |
| 10 | Two default routes (failover, second DHCP uplink on ether2) | Both in ibs-wan, neither bridged |

Also from the outside, on case 2: from a host on the internet, port 80 and UDP 53 on the router's public address
don't answer.

## 9. Guide updates (`router-provisioning-guide.md`)

- Part 2 table (lines ~49–50): "Internet (WAN) port: whatever the router uses for its internet when the command
  runs (Ethernet, SFP, VLAN, PPPoE or LTE)".
- Part 3 steps 6–7 (~120–121): agree the uplink type; the internet port is optional in the wizard.
- ~135 and ~156: "internet cable into ether1" becomes "internet working on the router, any port"; keep the default
  config advice for the common case.
- New **4.10 Internet on an SFP port or a VLAN**: create the VLAN and address before the command (sample commands
  for the Icon Fiber case); take the port out of any bridge; run the preflight.
- ~209 wizard: the field is optional; what entering it does.
- Troubleshooting (~364, ~437, ~439): new rows for "stopped, nothing was changed" messages, one per `$stop`
  reason. The PPPoE-added-after-provisioning row points to "Fix internet port list" instead of re-provisioning.
- Part 14 limits (~594–595): remove the LTE and PPPoE-must-exist limits; add "an uplink inside a bridge is not
  supported".
- Job card (~522): record the internet uplink the log reported (`IBS ZTP: internet uplink ...`).

## 10. Decisions for the owner

1. Auto-detect with an optional check (recommended), or keep a required port field?
2. Keep every DHCP/PPPoE client interface as an uplink (rule 4, recommended)? The cost is that a forgotten
   default-configuration DHCP client on ether1 holds that port back from customers.
3. "Fix internet port list" as its own button (recommended), or part of Reprovision?
4. Uplink inside a bridge: stop (recommended), or try to handle?

## 11. Order of work

1. Section 0 + section 2/5 changes + tests (backend), behind no flag: today's case 1 behaves the same.
2. Bench cases 1–10.
3. Migration for `expected_uplink`, service change.
4. Frontend field and preflight.
5. Guide.
6. "Fix internet port list" action; run it on Ujamaa 2, then Ujamaa 1.

Related: the uplink monitoring (step 2, branch `feat/uplink-quality-window`) shows the drift that tells you which
routers need item 6.
