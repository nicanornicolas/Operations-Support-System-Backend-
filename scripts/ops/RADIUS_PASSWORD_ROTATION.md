# Rotating the RADIUS secret

Every router signs customers in by asking the RADIUS server, and every request is signed with one
shared secret. When the secret changes on the server, **every router that still holds the old one
refuses every sign-in**: customers pay, the payment is recorded, and they never get online. The
router still looks "Online" because it still answers the health check.

That is what happened after the rotation of 2026-10-11 04:10: only the two routers that were live
were reprovisioned. BEESMART C - WESTLANDS and Beesmart C Consolata, linked two days earlier, kept the
old secret and could not sign anyone in until 2026-10-14. The check that should have caught it read
the wrong log file.

## What protects us now

| Safeguard | Where |
|---|---|
| Each router's secret is recorded (fingerprint only) when ZTP, Reprovision Router or Direct Link gives it | `network_routers.radius_secret_fp` |
| Router Monitoring shows **RADIUS password: out of date** for any router that holds an old one | Customer network health |
| **Reprovision every out-of-date router**: one action brings every router up to date | Router Monitoring, system administrators, step-up |
| **Customer sign-in: Not working** when a router's requests go unanswered for 10 minutes, whatever the cause | Customer network health |
| A ZTP command fetched after a rotation installs the new secret: the script is built when the router fetches it | ZTP |
| A RADIUS entry stuck on "binding: Address not available" after a restart is re-armed a minute later | ZTP and Reprovision (scheduler `ibs-radius-rearm`) |

## When to rotate

Only when the secret may have leaked (a technician leaving, a config file shared, a router lost).
Each rotation is a risk to every site; there is no routine schedule.

## Before

1. Window: before 06:00 EAT, the quietest hour.
2. In the dashboard, Router Monitoring: every router shows RADIUS password **current**. A router that
   shows **not recorded** has never been reprovisioned since tracking began: reprovision it now, so the
   rotation starts from a known state.
3. Every router listed must be one the system can log in to. One that cannot ("the system cannot log
   in") will need someone on WinBox after the rotation: plan for it or fix its login first.
4. Be signed in as a system administrator and have step-up ready.

## Run

On the server:

```
cd /home/ibsadmin/ibs-api/scripts/ops   # or wherever the repository copy is
sudo bash radius_rotate_password.sh
```

It checks that FreeRADIUS and all four app keys agree, saves `.env` and `clients.conf` to
`/root/ibs-radius-rotation-<date>`, writes one new secret to the app and to FreeRADIUS, checks the
FreeRADIUS configuration before restarting it, and goes back by itself if any step fails.

**From the FreeRADIUS restart until each router is reprovisioned, that router refuses every sign-in.**
Move straight on.

## Immediately after

1. Dashboard, Router Monitoring, **Reprovision every out-of-date router**. Read the result: one line
   per router, done or why not.
2. Within 10 minutes, on the server:
   ```
   sudo MODE=verify bash radius_rotate_password.sh
   ```
   It lists (1) routers not yet holding the new secret, (2) sign-ins refused for a wrong secret per
   router address, read from `/var/log/freeradius/radius.log`, and (3) sign-ins accepted and refused.
   Done when (1) and (2) both say **none**. Repeat after fixing any router it lists.
3. Over the next hour, Router Monitoring: every router with customers shows **Customer sign-in:
   Working**.

## If something goes wrong

- A router cannot be reached: log in with WinBox (by MAC on site, or through the tunnel) and set the
  secret on its RADIUS entry, or fix its login and reprovision it from the dashboard.
- Everything is broken: `sudo MODE=back bash radius_rotate_password.sh` puts the previous secret back in
  the app and FreeRADIUS. Routers already reprovisioned then hold the new one: run **Reprovision every
  out-of-date router** again.

## Routers linked later

Nothing to do: ZTP builds its script when the router fetches it, with the secret in use at that
moment, and records it. A router set up by hand, or from a script saved before the rotation, shows as
out of date or not recorded: reprovision it.
