# Pausing hotspot time during a power outage

Status: analysis and plan, nothing built. Written 2026-10-07; owner decisions added the same
day (section 5).

The goal: when a site's MikroTik loses power, customers who paid for hotspot time should not
lose it. The system should stop their time running, tell them by SMS, and let them carry on
with the time they had left once power returns.

Scope, as decided: **power outages at the site only.** A customer switching off their own
router does not pause anything, and neither does a fault that leaves the MikroTik powered.

This document says what the current system can already do towards that, what is missing, and
the order to build it in. It covers both repositories.

## 1. Verdict

| Goal | Today | What it takes |
|---|---|---|
| Know a MikroTik went dark | Mostly there. Every router is probed every 30 seconds and a failed probe is recorded. | Turn those records into an "outage opened / outage closed" event. Nothing raises one today. |
| Pause the customers' time | Not possible. Time is a fixed clock time that keeps running. | Give the lost time back when the router returns, and stop the expiry job removing sessions while the router is dark. |
| SMS everyone affected | Not possible, although the pieces exist. The system sends no SMS at all today. | Connect the existing Africa's Talking sender to a real send-and-record queue. |
| Reconnect them when power is back | Already works for sessions that have not expired. | Nothing for the reconnect itself. It depends on the row above keeping the session alive. |
| Same for one customer's Tenda | Out of scope by decision. | Nothing. TR-069 stays a support tool. See section 7. |

Nothing in the current design blocks the goal. Three of the four parts are additions on top
of working pieces; only "pause" needs a change to how hotspot time is stored.

## 2. What the system does today

These are findings from the code and from the 26 September copy of the production database.

### 2.1 Detecting a router that is down

- `RouterHealthScheduler` runs every 30 seconds. For each router `RouterTelemetryWorker` pings
  it three times and opens the RouterOS API over the WireGuard tunnel.
- If the API fails **and** all three pings fail, it saves a `router_health_snapshots` row with
  `reachable = false`. A router that answers pings but refuses the API is not counted as down.
- A good row stores the router's **uptime**. After a power cut the uptime starts again from
  zero, so the first good row after an outage shows whether the router rebooted.
- Outages are only worked out when someone opens the router's history page
  (`RouterHealthHistoryService` groups the failed rows into incidents). **Nothing happens at
  the moment a router goes down or comes back.**
- Tables `network_outages`, `service_credits` and `session_accounting_policies` exist, with
  entities and repositories. No code writes to `network_outages`. They are unused scaffolding.

### 2.2 How hotspot time is enforced

A paid session's end is written in three places when it is activated:

1. `hotspot_session.expires_at` — the clock time the session ends.
2. RADIUS `Expiration` in `radcheck` — the same clock time. FreeRADIUS refuses a login after it.
3. RADIUS `Session-Timeout` in `radreply` — a number of seconds, fixed at activation.

All three count real time. A router with no power does not stop them.

`SessionExpiryScheduler` runs every 5 minutes. For every session past `expires_at` it marks it
EXPIRED, **deletes its RADIUS rows** and removes the user from the router. A session that
passes its end time during an outage is therefore gone for good by the time power returns.

### 2.3 Reconnecting after a reboot

This part already works, for two reasons:

- The router script sets the hotspot to `login-by=cookie,http-pap,http-chap,mac` with
  `mac-auth-mode=mac-as-username-and-password`. When a router boots and a known phone
  rejoins the Wi-Fi, the router asks RADIUS about the phone's MAC, and RADIUS accepts it from
  the rows written at activation. The customer does not see the portal.
- FreeRADIUS has its `expiration` module switched on, so on that login it replies with the
  seconds left until `Expiration`, not the original fixed number.

So a customer whose session has not expired is reconnected without doing anything. What they
lose today is the time the outage took.

### 2.4 SMS

- `notification_providers` holds an **active Africa's Talking account** with a sender name.
- `AfricaTalkingSmsSenderService` can send one SMS. **Nothing calls it.**
- `SmsService`, which the PPPoE expiry reminders and outage compensation use, only writes a
  log line. Its comment says so. The reminders are recorded in `sms_messages` as SENT although
  no message leaves the server. That table was empty in the September copy.
- The dashboard's bulk-email action calls `/communications/email/send`. No such endpoint
  exists in the backend.

### 2.5 What is already there for PPPoE

`CustomerCompensationService` extends PPPoE subscriptions on a router or station by whole
days, re-syncs RADIUS and writes an audit entry. The dashboard has a modal for it. It is
started by hand, it is PPPoE only, and its SMS goes through the stub above. PPPoE packages
run for days or weeks, so a power cut of an hour or two matters far less than for a 3-hour
hotspot package. This plan leaves PPPoE on the manual tool.

## 3. The hard part: what "the router is down" really means

The server sees one thing: the router stopped answering over the tunnel. Three different
situations look identical while they are happening.

| Situation | Can customers browse? | Time given back? | How to tell afterwards |
|---|---|---|---|
| Power cut at the site | No | **Yes** | The router's uptime restarted. |
| Internet link down, router still powered | No | No (out of scope) | Uptime did not restart. |
| Only the management tunnel dropped | Yes | No | Uptime did not restart. |

Routers send RADIUS accounting **through the same tunnel** (`/radius add ... src-address=<vpn ip>`),
so in the third case accounting goes quiet too, while customers carry on browsing. If the
system paused time whenever a router looked dark, every tunnel drop would hand out free time.

This is why the plan does not move any clock when the outage starts. It protects the sessions
during the outage and decides **when the router returns**, when the evidence is available.

With the scope limited to power outages the evidence is one fact: did the router's uptime
restart? If it did, the router lost power (or was rebooted) and the time is given back. If it
did not, nothing is given back.

One consequence to accept: a reboot ordered by staff also restarts the uptime. If it keeps the
router away for longer than the outage threshold, customers get that time back too. They did
lose the service, so this is treated as correct.

## 4. How pausing will work

"Pause" is implemented as "protect now, give back later".

**When an outage opens** (the router has failed several probes in a row):

1. Record the outage against the router, with its start time.
2. List the hotspot sessions on that router that are paid, redeemed and not yet expired. Those
   are the affected sessions.
3. From this moment the expiry job skips sessions on a router with an open outage. No RADIUS
   rows are deleted.
4. Ten minutes later, if the outage is still open, SMS each affected payer.

**When the router answers again:**

1. Close the outage and work out how long it lasted.
2. Read the router's uptime. If it did not restart, this was not a power outage: close the
   outage as "no power loss", give nothing back, and go to step 6.
3. If it restarted, every affected session is owed the outage time, limited to the smaller of
   the time the session had left when the outage began (the 24-hour cap was removed on 2026-10-08).
4. For each session: move `expires_at` and RADIUS `Expiration` later by the owed amount and
   rewrite `Session-Timeout`. Record the credit against the outage.
5. SMS each credited payer with the new end time.
6. The expiry job goes back to normal for that router. A session that passed its end time
   during an outage that turned out not to be a power loss expires on the next run.

Phones rejoin through MAC login as they do today (section 2.3). A phone that rejoins in the
few seconds before step 4 gets the old remaining time, is dropped by the router at the old end
time, and is let straight back in with the new one. The customer may notice a brief pause.

## 5. Decisions

### Decided (owner, 2026-10-07)

| Question | Decision |
|---|---|
| How long before it counts as an outage? | 2 minutes of failed probes opens one. 1 minute of good probes closes it. |
| How long before the SMS goes out? | 10 minutes after the outage opens. A router back within that time texts nobody; the time is still given back. |
| How much time is given back? | The outage time, but never more than the session had left when the outage began, and never more than 24 hours per outage. |
| A customer switches off their own router | **No pause.** Only site power outages are accommodated. |
| Internet link down, router still powered | No pause. This follows from "only power outages"; say so if link failures should count after all. |

### Decided (owner, 2026-10-07, second round)

| Question | Decision |
|---|---|
| One number, several devices | One SMS per phone number per outage, however many sessions it paid for. |
| Staff override | Admins can close an outage by hand and can refuse the credit for an outage. |
| Start with phase 0? | Yes. The Africa's Talking credentials the system uses come from the production `.env` file. |
| Outage SMS wording | Owner's draft, in Swahili, kept as the default template (below). |

Draft outage message:

> Mteja mpendwa,
> Tunaomba radhi kwa hitilafu ya mtandao inayoshuhudiwa kwa sasa. Mafundi wetu wanafanya kila
> juhudi kutatua changamoto hii haraka iwezekanavyo. Tafadhali fahamu kuwa muda wote wa
> intaneti uliopotea utafidiwa punde tu huduma itakaporejea. Asante kwa uvumilivu wako.

### Decided (owner, 2026-10-08)

| Question | Decision |
|---|---|
| Outage SMS wording | Stays as written ("all lost time will be given back"). |
| The 24-hour cap | Removed for packages longer than 24 hours (weekly, monthly). The time given back is the whole outage, limited only by the time the session had left when the outage began. For packages of 24 hours or less that limit is already below 24 hours, so in practice the 24-hour cap no longer applies anywhere. *(This is how the decision was read; to be confirmed.)* |
| Daily SMS limit | 1,000 SMS per company per day (Nairobi time). Built: `SMS_DAILY_LIMIT_PER_COMPANY`. |
| PPPoE expiry reminders | Real SMS. |
| Staff actions on a PPPoE customer | Customer care must be able to open the customer's account and add time in minutes or hours, and pause the subscription. New work: phase 4. |
| Pause on request (hotspot weekly/monthly) | A customer who is away may call customer care and have a weekly or monthly hotspot session paused. New work: phase 4. |

### Decided (owner, 2026-10-08, second round)

| Question | Decision |
|---|---|
| Router stayed on, only the connection was lost | Nothing is given back (today's rule stays). Telling this case apart from the customer's side is left to the TR-069 work; see section 7. |
| Who may add time or pause | System administrator, company administrator (01), management (02) and staff (03). Investors and customers may not. |
| Which packages can be paused | Only packages longer than one day. |
| How a pause ends | By hand: a person resumes it. Whether a pause may also end on its own after a set time is a setting, off by default. |

### Still open

1. **The draft promises more than the rules give.** It says all lost internet time will be
   compensated once service returns. It is sent 10 minutes into an outage, before the system
   knows whether the router lost power. If it did not, nothing is given back; if it did, the
   most is 24 hours. Either soften the wording (for example, that time lost to a power
   outage will be restored) or accept the gap. To settle before phase 3.
2. **Message length.** The draft is 278 characters, which is two SMS parts and is
   charged as two messages per recipient. A version under 160 characters halves the cost.
3. **A daily spend limit per company.**
4. **Restored-service message wording.** Not drafted yet.
5. **Internet link down, router still powered** gives nothing back: recorded as decided by
   inference, awaiting the owner's confirmation.

## 6. Work plan

Each phase can be deployed alone. Nothing changes for customers until phase 2 is switched on.

### Phase 0 — make SMS real

> **Status, 7 Oct 2026: built, not yet committed or deployed.** Every SMS is now written
> to `sms_messages` as QUEUED and sent by a background job that records the provider's
> answer. Nothing is sent until `SMS_ENABLED=true` is set on the server. To go live: run
> `V2026100705__sms_delivery_queue.sql`, add the five SMS settings to the server's compose
> file and `.env`, deploy. PPPoE expiry reminders are real SMS (owner decision, 7 Oct 2026)
> and can be stopped on their own with `SMS_PPPOE_REMINDERS_ENABLED=false`.

*Backend.* Replace the `SmsService` stub with a queue: write an `sms_messages` row as QUEUED,
send it through `AfricaTalkingSmsSenderService`, then mark it SENT or FAILED with the
provider's answer. Send in batches, limit the rate, retry failures a set number of times, and
never send the same template to the same number twice for the same outage. Add a setting to
turn sending off, off by default on the production copy.

*Check before relying on it.* The September copy has one active Africa's Talking provider.
Confirm the account has credit and that the sender name is approved by Safaricom and Airtel.

*Frontend.* Show QUEUED / SENT / FAILED in the customer's message history.

This phase also makes the existing PPPoE reminders and compensation messages real, which they
are not today. Decide whether that should happen on the same day.

### Phase 1 — outage events

> **Status, 7 Oct 2026: built, not yet committed or deployed.** The health job opens a
> `network_outages` row after 4 failed checks in a row and closes it after 2 good ones.
> After recovery it reads the router's uptime and marks the cause: `POWER_LOSS` (uptime
> restarted) or `LINK_LOSS` (router stayed on). The link between the two router tables
> already existed (`network_device.router_id`, added in R1); the migration fills it where
> empty. Outages show on the router's monitoring page and as a banner on Live Sessions.
> To go live: run `V2026100706__router_outage_events.sql`, deploy. Recording only.
> A manual restart of a router that lasts over 2 minutes is also recorded as `POWER_LOSS`;
> phase 2 must let an administrator refuse the credit for those.

*Backend.* A small state machine fed by the 30-second probe. It opens a `network_outages`
row after 2 minutes of failed probes (4 in a row) and closes it after 1 minute of good ones
(2 in a row), storing the router, start, end, and whether the router's uptime restarted. Add the router to
`network_outages` (it has station and company only) and add the outage type. It must survive
a backend restart: on start-up it rebuilds each router's state from the last snapshots.

One gap to close here: probes are keyed on `network_routers`, hotspot sessions point at
`network_device`. Today the two are matched by name or address. The outage needs one reliable
link between them.

*Frontend.* Show open and past outages on the router page and a banner on Live Sessions when
a router is in an outage. No customer-facing change yet.

This phase is safe to run in production for a week to see how many outages it would have
opened, before anything acts on them.

### Phase 2 — protect and give back

> **Status, 8 Oct 2026: built, not yet committed or deployed.** While a router is in an outage
> its hotspot sessions are not expired. When the outage closes as a power cut, every session
> that was running when it began has its expiry moved later by the length of the outage, so
> the customer has, from the moment service returns, the time they had left when it stopped.
> An outage where the router stayed on gives nothing back. Administrators can close an outage
> by hand and refuse a credit (time already given back is taken back). Hotspot only; PPPoE is
> compensated in days from the existing compensation screen. Switch: `OUTAGE_CREDIT_ENABLED`.
> Migration: `V2026100804__outage_credits_and_session_pause.sql`.

*Backend.* Section 4 in full: the expiry job skips routers with an open outage; on closing,
the credit is worked out and applied; a new table records each credit (outage, session,
seconds, old and new end time, the router uptime before and after). The rewrite of `Expiration` and
`Session-Timeout` goes through `HotspotRadiusService`, which already owns those rows. Behind a
setting per company, off by default.

*Frontend.* On the outage: affected sessions, time given back, who was messaged. On Live
Sessions: a "paused" state for sessions on a dark router, in place of "lost contact". On the
customer's session: "extended by 47 min after an outage".

*Tests that must exist.* A session that would have expired mid-outage survives and gets its
time. An outage where the uptime did not restart gives nothing, and its overdue sessions then
expire normally. The credit never exceeds the time the session had left (no 24-hour cap since 2026-10-08). A
second outage during the first's recovery does not double the credit. A backend restart
mid-outage loses nothing.

### Phase 3 — tell the customers

> **Status, 8 Oct 2026: built, not yet committed or deployed.** Ten minutes into an outage that
> is still open, one SMS (the owner's wording) is queued to each phone number with a running
> hotspot session on that router. Once time has been given back, the owner's "service is back"
> wording (8 Oct 2026) goes to the customers who received it; no SMS follows an outage that
> gave nothing back. Switch: `OUTAGE_SMS_ENABLED`.

*Backend.* The two SMS (outage, restored) using phase 0. The outage SMS goes 10 minutes after
the outage opens and only if it is still open; the restored SMS goes only to payers whose
time was given back. Templates per company.

*Frontend.* Template text in settings; per-outage delivery counts.

### Phase 4 — staff actions: add time, pause on request

> **Status, 8 Oct 2026: built, not yet committed or deployed.** Hotspot customers are managed
> from Customers → Hotspot customers (Manage on each row): add time in minutes, hours or days,
> pause, resume, disconnect. PPPoE customers from the customer's page → Packages → Manage:
> add days, pause, resume. Rules: a weekly package can be paused 3 times and a monthly 5;
> adding more than one day at once needs a company or system administrator
> (`SUBSCRIBER_TIME_STAFF_MAX_MINUTES`). **PPPoE time is added in whole days**, because PPPoE
> expiry is stored as a date; hours and minutes would need that changed across billing.

Separate from outages: these are done by a person at the customer care desk, for one customer.

What exists today: a PPPoE account can be suspended and re-activated
(`PATCH /pppoe/accounts/{id}/suspend`, `/activate`), but suspending does not stop the clock,
so the customer loses the days. Time can be added only in whole days, in bulk, per router
(the outage compensation screen). A hotspot session can be disconnected but not paused or extended.

To build:

1. **Add time** to one PPPoE subscription or one hotspot session, in minutes, hours or days,
   with a required reason. Moves the expiry in the billing record and in RADIUS together.
2. **Pause / resume** a PPPoE subscription or a weekly/monthly hotspot session. Pausing
   disconnects the customer and records the time left; resuming gives exactly that time back
   from the moment of resuming.
3. Every action is written to the audit log with who did it and why, and shows on the
   customer's page.

Rules (owner, 2026-10-08): system administrator, company administrator (01), management (02)
and staff (03) may add time and pause; investors and customers may not. Only packages longer
than one day can be paused. A pause is ended by hand; ending on its own after a set time is a
setting, off by default.

Not yet decided: how many times one package may be paused, and whether adding a large amount
of time needs an administrator. Until decided: no limit on either, every action logged.

Phases 2 and 4 share one piece: "move this session's expiry by N minutes, in the database and
in RADIUS". It is built once, in phase 2.

### Not planned — pausing for a single customer's Tenda

Dropped by decision (section 5). The reasons are in section 7.

## 7. Where TR-069 fits

The TR-069 guide (`tr069-customer-router-management-guide.md`) gives each Tenda a way to
report to the server every 5 minutes. An earlier draft of this plan used it to pause sessions
when one customer's Tenda lost power. That is now out of scope, for two reasons.

- **The decision.** A customer switching off their own router must not pause their time.
- **The device cannot tell the two cases apart.** When a Tenda comes back it sends a report
  marked as a boot. That report is the same whether the house lost power or the customer
  pulled the plug. Pausing on it would let a customer stretch a 3-hour package across a day
  by switching the router off between uses.

So pausing stays at site level, where the MikroTik's own power is the evidence and no customer
can cause it.

**What TR-069 is still useful for here**

- *Support.* "Your router was switched off from 14:02 to 15:40" answers a customer who asks
  why they lost time, without a visit.
- *Confirming a site outage.* If the MikroTik and most of the Tendas behind it restart
  together, the whole area lost power. This is supporting information on the outage record,
  not a trigger.

**An option, not decided.** A power cut that hits a neighbourhood but not the MikroTik's site
would show as many Tendas on one router going silent and booting together. That pattern is
hard for one customer to fake and could be treated as a power outage for those customers. It
needs the TR-069 pilot running and most of a site's Tendas enrolled before it means anything.
Raise it again then.

**Connection lost while the router stays on (owner, 2026-10-08).** These outages give nothing
back today, and that stays. To treat them fairly later, the system needs proof from the
customer's side that service was really lost. TR-069 can supply it, but only after the fact:
a Tenda that has lost its link cannot report while it is cut off. When it reconnects, its
uptime shows it stayed switched on, and the gap in its 5-minute reports shows how long it was
cut off. Many Tendas behind one MikroTik showing the same gap is evidence of a real connection
outage. The TR-069 guide does not list this as a deliverable yet; it has been added to its
open questions. It depends on the TR-069 pilot and on most of a site's Tendas being enrolled.

## 8. Risks

- **Free time from false outages.** Handled by deciding at recovery: no uptime restart, no
  time given back (section 3).
- **Customers on a site whose internet link fails get nothing back automatically.** That is
  the agreed scope. Staff can still use the manual compensation tool for those cases.
- **SMS cost and nuisance from a flapping router.** Handled by the send delay and one message
  per number per outage. Add a daily cap per company.
- **The server itself goes down.** No probes run, so no outage is recorded and no time is
  given back. On restart the system cannot tell a server outage from a quiet period. Staff
  would use the manual compensation tool. Worth stating to customers' support staff.
- **Sessions moved in time need the three clocks kept in step.** If `expires_at` moves and
  the RADIUS rows do not, the customer is refused at the old time. One code path must write
  all three.
- **Live Sessions shows "lost contact" for everyone on a dark router.** Correct, but alarming.
  Phase 2 replaces it with "paused" while an outage is open.

## 9. Not verified

- That the Africa's Talking account is funded and its sender name is approved.
- How long a MikroTik takes to boot and re-establish the tunnel at each site. This sets the
  blip threshold in section 5.
- That phones rejoin by MAC login on every site. It is in the current router script; routers
  provisioned before that script may differ.
- Behaviour when a phone changes its MAC after the outage. A phone using a new random MAC
  would not be recognised and the customer would need the voucher code.

## 8. Fix of 2026-11-03: the credit missed most sessions

Found from production on 3 Nov 2026: a RADIUS Stop marked a paid session DISCONNECTED. After a
power cut the router's Accounting-On closes every login on it (radacct cause `NAS-Reboot`)
seconds after boot, before the outage closes and the credit runs; the credit took ACTIVE
sessions only, so most of the site got nothing back, voucher re-entry called the session
revoked, and some customers paid again. Sessions cut on 3 Nov ended at the outage recovery
times (10:44–10:50, 11:57–11:58).

Built on branches `fix/hotspot-paid-session-survives-drop` (backend, migration
`V2026110301__hotspot_outage_credit_ledger.sql`) and `fix/hotspot-portal-reconnect` (frontend):
a Stop no longer ends paid time; Start/Interim revive only Stop-cut sessions; per-session
credit ledger `hotspot_outage_credits`; each power-loss outage credited before the release is
checked once and missed sessions get the outage time (`outage.credit.missed-backfill-days`,
default 30); the portal calls `/hotspot/reconnect` on load; data-limit cut-offs remove the
RADIUS login. Owner decisions 2026-11-03: build all of it, give back the missed time, portal
reconnect accepted.
