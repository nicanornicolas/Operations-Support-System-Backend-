# ADRINOLD-WESTLANDS: customer slump, 9–13 October 2026

What happened, what caused it, what was changed, and what to do so it does not come back.
Written 2026-10-15 from the router output, production queries and site reports.

## In short

Hotspot connections at ADRINOLD-WESTLANDS got shorter and fewer from 9 October and almost stopped
on 11–12 October. Two physical causes at the site, not in the billing system:

1. **A PPPoE customer's router on ether3** (`B4:0F:3B:E1:DE:77`, user `brianitta`), on the same
   subscriber bridge as every hotspot access point (ether2). The slump ran the four days it was
   connected and ended the evening after it was unplugged (13 Oct, about 12:00).
2. **A cut cable** at the site (reported by the owner on 2026-10-15), a physical disconnection.

Not the cause: the RADIUS password rotation of 11 October (Adrinold was reprovisioned during it and
signed customers in normally afterwards), the 23 Tenda access points handing out addresses (they were
there before, during and after, while customers connected normally once the PPPoE router was gone),
BEDAK-NEWYORK opening on 10 October (only 7 customers in common out of about 500 each).

## Timeline

| When | What |
|---|---|
| 6–8 Oct | about 220 hotspot devices a day, typical connection 41–60 minutes |
| 8 Oct morning | both MikroTiks at Westlands restart (power) |
| 9 Oct 12:38–13:20 | the PPPoE router reconnects 1,120 times in 42 minutes (every connection ends at once, "NAS-Error"). Seven deploys of the system ran between 12:03 and 13:24 (PPPoE payment sweep, PPPoE packages); whether one set it off is unknown: the application log of that hour was lost with the next deploy |
| 9 Oct | hotspot typical connection falls to 30 minutes |
| 10 Oct 19:00 | hotspot traffic collapses; ether2 cable dropped for 5 seconds at 17:42 |
| 11–12 Oct | 76, then 30 devices a day; typical connection 11, then 6 minutes |
| 13 Oct ~12:00 | PPPoE router unplugged from ether3 |
| 13 Oct from 16:00 | sales back: 15–34 an hour through the evening |
| 14 Oct | typical connection back to 50 minutes |

## What was changed

- **Split horizon on the subscriber bridge** (`horizon=1` on every customer port): a port reaches the
  router but not another port, so one customer's equipment cannot disturb customers on other ports.
  In ZTP for new routers and in Reprovision Router for existing ones (`24facb4`).
- **Customer network watch** (Router Monitoring and the router's "Customer network" tab): customer
  sign-in, customers on a wrong address, devices handing out addresses, access points.

## Before the PPPoE customer is reconnected

1. Run **Reprovision Router** on ADRINOLD-WESTLANDS. On the router, `/interface bridge port print`
   must show `HORIZON 1` on ether2 to ether10.
2. Ask the customer to check their router: it should dial PPPoE from its WAN port only, with nothing
   else at their place connected to the hotspot access points.
3. Reconnect at a quiet hour and watch Router Monitoring that evening: customer sign-in Working,
   typical connections normal.
4. If connections get short again: unplug it, and capture what it sends before plugging it back
   (`/tool sniffer quick interface=ether3` for a minute) so the mechanism can be identified.

## The cut cable

A physical disconnection shows on Router Monitoring as the router offline (if the uplink is cut) or as
customers dropping off a site whose router is otherwise healthy (if a cable to the access points is
cut). Check `/interface print detail where name=ether2` for `link-downs` and `last-link-down-time`, and
the access point list for access points not seen, before suspecting anything else.

## Still open

- The 23 Tenda access points at Adrinold (14 at Consolata, 12 at Bedak-Newyork) run their own DHCP
  servers. Not the cause this time, but a risk: if customers start taking their addresses they lose
  their connection. Fix each (DHCP off, or access point mode) when someone is on site.
- What made the PPPoE router reconnect 1,120 times on 9 October. Application logs are now kept in
  files across deploys (from the release after 2026-10-15), so the next time it can be read.
