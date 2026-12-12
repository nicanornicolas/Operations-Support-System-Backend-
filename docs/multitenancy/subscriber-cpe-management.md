# Subscriber & CPE Management — Design Note

Status: DRAFT 2026-09-29 · Stage: after R2 (needs the company key everywhere) · Related: `MULTITENANCY_ROADMAP.md`

## Goal

Every subscriber (hotspot and PPPoE) and every end device (hotspot client, PPPoE CPE router) is
visible on the Next.js dashboards, tied to its company, router and station, and managed through
real backend actions by the roles allowed to.

## What exists today (and the gaps)

| Piece | Today | Gap |
|---|---|---|
| Customer Directory (`GET /api/v1/customers`) | Lists `users`; fixed 2026-09-29 to customers only (role `05`), respecting SYSADMIN's selected company | Hotspot-only customers and PPPoE accounts live in other tables; one list does not show everyone |
| Customer delete | Fixed 2026-09-29: scope-checked, refuses staff/investor rows, clear message when linked records block it | Does not clean up RADIUS entries or PPPoE accounts; no archive state |
| PPPoE management (`customer/portal/pppoe`) | Real actions exist | Not available for hotspot subscribers; not on the Directory |
| PPPoE CPE | `CpeCorrelationNamingService` reads live RADIUS sessions and writes CPE rows into `network_routers` (`router_role='CPE'`) | Customer devices mixed into the infrastructure table; company taken from the NAS only |
| Hotspot client devices | Spread over `hotspot_session` (MAC/IP), `device_mac_history`, `customer_devices` (MAB) | No single view, no company key on `customer_devices` |
| Live sessions / IP mappings | `GET /api/v1/sessions/live`, `/api/v1/network/ip-mappings` | Read-only; not linked to subscriber or device pages |

## Design

1. **One device registry.** `customer_devices` becomes the single, company-owned list of end devices:
   add `tenant_id`, `service_type` (HOTSPOT / PPPOE / TV), `router_id` (serving router), `last_ip`,
   `last_seen_at`, `source` (MAB / RADIUS / HOTSPOT). Filled by the existing RADIUS accounting ingest
   and hotspot session creation. The CPE correlation job writes here instead of `network_routers`.
   Unique per company on MAC (blueprint D-09).
2. **One subscriber view.** `GET /api/v1/subscribers` returns hotspot and PPPoE subscribers together,
   company-scoped automatically, filterable by station, router, service type, status.
3. **Real actions**, each an existing or new backend endpoint and each audited:

   | Action | Hotspot | PPPoE |
   |---|---|---|
   | Activate / deactivate (RADIUS disabled, not deleted) | ✓ | ✓ |
   | Change package | ✓ | ✓ |
   | Reset password / voucher | ✓ | ✓ |
   | Disconnect live session (CoA to the serving router) | ✓ | ✓ |
   | Extend expiry / compensation voucher | ✓ | ✓ |
   | Block / unblock a device (MAC) | ✓ | ✓ |
   | Archive (default) · Delete (only when no payment or ticket history) | ✓ | ✓ |

4. **Dashboards.** Subscriber page → their devices and sessions; router page → connected devices;
   station page → routers → devices; live sessions link to the subscriber and device.
5. **Who may do what** (to confirm):

   | Role | Scope | Actions |
   |---|---|---|
   | SYSADMIN | all companies (select one to act) | all |
   | Company admin `01`, management `02` | own company | all |
   | Staff `03` | own company (station if assigned) | view, disconnect, reset password, compensate |
   | Investor | none | none (sees router revenue only) |

## Prerequisites

- R1/R2: company key on all tables; roles `01`/`02` limited to their own company. Today they bypass
  the company check in 15 places, so a company admin can see other companies' data. That cannot be
  switched off until the 5 company admins without a company are assigned one.
- Signed router identity in the portal (R2) so hotspot devices attach to the right router.

## Open questions

- Staff `03` action list above: confirm.
- Delete policy: archive by default, hard delete only without history — confirm with finance.
