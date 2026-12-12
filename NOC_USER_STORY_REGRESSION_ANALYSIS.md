# NOC / IBS User-Story Regression Analysis

> **Date:** 2026-09-04
> **Scope:** Deep regression analysis of the Internet Billing System (IBS) as a NOC / autonomous
> network-management platform. Every role is checked for correct routing, and every customer-facing
> user story is traced end-to-end (provision → track → pay → connect) for **Router / Hotspot / PPPoE / TV**.
> **Source of truth:** the **repo** `api-docs.json` (151 path entries, 172 operations) + `config/SecurityConfig.java`
> (authoritative role routing), cross-checked against the live controllers under
> `src/main/java/com/ikonex/ibs_api/**/controller/`.
> **Pass type:** Analysis + documentation only. Code gaps are **flagged, not fixed**. No `.java`, `.sql`, or
> `docker-compose` changes; no edits under the frontend repo.
> **Companion docs:** `SYSTEM_AUDIT_REPORT.md`, `SYSTEM_AUDIT_REPORT_UPDATED.md`,
> `FINANCE_REGRESSION_ANALYSIS_2026.md`, `FINANCE-FLOW.md`, `backlog.md`,
> `BACKEND_API_REFERENCE_FOR_NEXTJS.md`, and the sibling frontend
> `internet-billing-systemf/REGRESSION_REPORT_2026-09-04.md`.

---

## 1. Executive Summary

All **six** target user stories were traced through the live code and are classified as
**COMPLETE**, **PARTIAL (flagged)**, or **GAP (flagged)** below. Role routing in `SecurityConfig.java`
is authoritative; a **role-rename migration** (`V2026090401__align_roles_and_routes_daraja.sql`)
reclassifies the finance role and NOC role in the live database — several audit docs cite the old codes
and are **stale**.

Verified counts (repo working tree):

| Artifact | Live value | Docs previously claimed |
|----------|-----------|--------------------------|
| Flyway migrations | **61** files | 58 |
| REST path entries (`api-docs.json`) | **151** paths / **172** operations | 205 endpoint mappings |
| Controller source files | **39** | 37 – 41 |
| Role `03` name | **`Staff / NOC`** (ops-only) | "Finance Manager" |
| Finance-gated role | **`02` (Management)** | `03` |

**Headline gaps (flagged, not fixed):**

- **C (High):** the entire `/api/v1/hotspot/**` block (plus `/hotspot/**` and `/api/hotspot/**`) is matched
  with `.permitAll()` at `SecurityConfig.java:280` **before** every later hotspot-specific role rule, and
  `HotspotController` carries **no** `@PreAuthorize`. By Spring Security's first-match-wins semantics this
  makes **all** hotspot admin/session/management routes public, including session-data reads, voucher
  creation, RADIUS provisioning, and session disconnect. The `fixup` role rule at line 303 is dead code.
  Only the intended public subset (`initiate`, `reconnect`, `devices/{phone}`, `packages`, the
  IP/token-gated `payment/callback`) should be open.
- **D (High):** the captive-portal polling endpoint `GET /api/v1/payment-intents/{id}/progress` is **not**
  in any permitAll list → it falls through to `.anyRequest().authenticated()`, so an unauthenticated
  hotspot client cannot poll it. It also reads the **reconciliation** `PaymentIntent`/`ServiceEntitlement`
  flow (populated by the commercial reconciliation engines), which the primary hotspot hotpath
  (`POST /api/v1/hotspot/initiate` → `TriggerPayment` + `HotspotSession`) does **not** create.
- **D2 (verified):** `GET /api/v1/payments/status/{checkoutRequestId}` referenced in `plan.md`/`README.md`
  **no longer exists** anywhere in the codebase or spec. Superseded by the payment-intents progress endpoint.

---

## 2. Role Routing Matrix (live `SecurityConfig.java`)

Source: `config/SecurityConfig.java` filter chain (lines 238–317). Matchers are evaluated in order and are
**first-match-wins**. Roles `01`/`02`/`03`/`04`/`05` correspond to the numeric `role_code` values seeded by
`V2026090401__align_roles_and_routes_daraja.sql`.

| Route group | Live `SecurityConfig` roles | Legacy doc claim | Verdict |
|-------------|------------------------------|------------------|---------|
| `/api/v1/finance/**`, `/api/v1/finance/coa/**` | SYSADMIN, ADMIN, `01`, `02` | role `03` (Finance Manager) | **STALE doc** — finance gate is `02` |
| `/api/v1/expenses/**`, `/api/v1/statements/**`, `/api/v1/analytics/**` | SYSADMIN, ADMIN, `01`, `02` | role `03` | **STALE doc** |
| `/api/v1/investor/**` (+ `/investor/routers`) | SYSADMIN, ADMIN, `04` | SYSADMIN, ADMIN, `04` | matches (+ new endpoint) |
| `/api/v1/network/**` | SYSADMIN, ADMIN, `01` | SYSADMIN, ADMIN, `01` | matches |
| `/api/v1/customer-devices/**` | SYSADMIN, ADMIN, `01`, `02`, `CUSTOMER` | SYSADMIN, ADMIN, `01`, `02`, `CUSTOMER/05` | matches (code uses `CUSTOMER`, not `05`) |
| `/api/v1/pppoe/packages/**`, `/accounts/**` | SYSADMIN, ADMIN, `01`, `02` | SYSADMIN, ADMIN, `01`, `02` | matches |
| `/api/v1/pppoe/subscriptions/**`, `payments/stk-push` | + `CUSTOMER`, `05` | + `CUSTOMER`, `05` | matches |
| Role `03` name (DB) | **`Staff / NOC`** — ops-only menus | "Finance Manager" | **STALE** — renamed by `V2026090401` |

**Key consequence:** role `02` (**Management**) is the finance read/edit-gated role in live code, **not** `03`.
Migration `V2026090401` codifies the canonical role map: `01`=Admin, `02`=Management (finance view/edit,
no create/delete), `03`=Staff/NOC (ops-only), `04`=Investor (read-only, investor-scoped), `05`=Customer
(self-service). The frontend's canonical role table (`ADMIN/01, MANAGEMENT/02, STAFF/03, INVESTOR/04,
CUSTOMER/05`) **aligns** with this backend migration.

> **Delta annotation for audit docs:** the class-level `@PreAuthorize(...)` findings in
> `SYSTEM_AUDIT_REPORT*.md` (finance/expense/statement/report/revenue/three-way/investor) remain accurate;
> only the `SecurityConfig` matcher cells and the `03`/`02` role labels above need correcting, because the
> method-level annotation strings in those controllers were not changed by `V2026090401` — the role *codes*
> were re-labelled at the DB/menu layer.

---

## 3. Migration Inventory Delta

Live repo has **61** Flyway files in `src/main/resources/db/migration/`. Numbered migrations run `V1`–`V55`
(`V46` is **not** present as a file in the working tree, though older docs reference
`V46__create_jwt_blacklist_table.sql`); `V6` also ships as `V6_1`/`V6_2`; there are **5** dated files.
Relative to the docs claiming "58", the following are new / renamed:

| Migration | Purpose |
|-----------|---------|
| `V53__add_dimension_columns_to_trigger_payments.sql` | Dimension columns on trigger payments |
| `V54__fix_pppoe_accounts_dimension_column_types.sql` | PPPoE accounts dimension column types |
| `V55__final_finance_module_fixes.sql` | Finance module fixes |
| `V2026090401__align_roles_and_routes_daraja.sql` | Role/menu/route alignment (03=NOC ops, 02=finance, 04=investor read-only) |

All migration inventories in `SYSTEM_AUDIT_REPORT*.md` and `FINANCE_REGRESSION_ANALYSIS_2026.md` are stale
on counting and on the `V2026090401` role rename.

---

## 4. End-to-End User Stories

Each user story is traced step-by-step from API to service to RADIUS / MikroTik effect.

### 4.1 Router provisioning & tracking — ✅ COMPLETE

Provisioning steps (roles SYSADMIN / ADMIN / `01`, plus `02` for bootstrap-token minting):

1. `POST /api/v1/network/routers/validate-connectivity` → reachability before onboarding.
2. `POST /api/v1/network/routers/onboard` → records the router.
3. `POST /api/v1/network/routers/onboard-vpn` → allocates a tunnel IP (`TunnelIpAllocator`, `10.8.0.0/16`),
   injects the WireGuard peer, and returns the MikroTik `.rsc` bootstrap script via `ScriptTemplateEngine`.
4. `POST /api/v1/network/routers/{routerIdxno}/provision-service-plane` → via
   `ServicePlaneOrchestrator`: configures the PPPoE server (`/ppp/aaa/set`,
   `authentication=pap,chap,mschap1,mschap2`), RADIUS client (`/radius/print`/`add`/`remove`),
   PPPoE profile, DNS, and firewall/filter entries through the RouterOS binary API.
5. Zero-touch: `POST /api/v1/provision/bootstrap-tokens` (admin) + public `GET /api/v1/provision/bootstrap`
   → MikroTik pulls its `.rsc` without credentials.

Router tracking (online/offline):

- `GET /api/v1/network-devices/{id}/status`, `/health-summary`, `/{id}/interfaces`, `/{id}/activity`.
- Live telemetry via SSE: `GET /api/v1/network/monitoring/router/{routerId}/live|latest|history`
  (named `telemetry` event, data = `RouterHealthSnapshot`; latest snapshot pushed on connect).

### 4.2 Hotspot configuration per router — ⚠️ PARTIAL (flagged)

- `POST /api/v1/hotspot/provision/radius/{deviceId}` (+ `/fixup`) configures the RADIUS client, hotspot
  profile (`use-radius`, `radius-accounting`, `mac-auth-mode=mac-as-username`), and walled-garden
  (IBS API + M-Pesa CIDRs) via `HotspotRadiusService`/`applyHotspotRadiusFixupCommands`, and
  `ensureWalledGardenEntries`.
- **Gap:** the API **assumes** the hotspot server, bridge, and IP pool + DHCP already exist on the router
  (created by the ZTP script or manually). The API does **not** create the hotspot server itself.
- **Exposure (C):** both `POST /api/v1/hotspot/provision/radius/{deviceId}` and `/fixup` are currently
  **public** because the whole `/api/v1/hotspot/**` block is `permitAll` (`SecurityConfig.java:280`); the
  `/fixup` role rule (line 303) is dead code.

### 4.3 Hotspot pay→connect (+ TV MAB) — ✅ COMPLETE & automatic (with D polling gap)

1. `POST /api/v1/hotspot/packages` (public) → browse packages; `GET /api/v1/hotspot/devices/{phoneNumber}`
   (public) → saved device lookup.
2. `POST /api/v1/hotspot/initiate` (public, in the `/hotspot/**` allow-list; the frontend uses
   `auth: 'public'` to avoid sending an admin JWT to the captive portal) →
   `HotspotSessionService.initiateSession` creates `HotspotSession(PENDING)` + `TriggerPayment` and pushes STK.
3. Unified callback `POST /api/v1/payments/mpesa/callback` (+ `POST /api/v1/hotspot/payment/callback`,
   deprecated) → `TriggerPaymentService.handleCallback` marks success, posts the ledger, and calls
   `hotspotSessionService.activateSession(...)`.
4. `activateSession` syncs the voucher to `radcheck`/`radreply` and **auto-logins** via the MikroTik
   RouterOS API.
5. `POST /api/v1/hotspot/reconnect` (public) re-auto-logins returning sessions.
6. **TV (via Hotspot MAB):** package category `TV`, `ServiceType.TV`, VLAN 30 + IGMP attributes; initiate
   requires a MAC for TV; `CustomerDeviceController` registers devices → `radcheck`/`radreply`.

**Gap (D):** the atomic-checkout polling UX (`GET /api/v1/payment-intents/{id}/progress`) is gated behind
`.anyRequest().authenticated()` and reads the **reconciliation** `PaymentIntent`/`ServiceEntitlement` flow
(`PaymentProgressController`) that the primary hotspot hotpath does **not** populate. The captive portal
therefore cannot poll this endpoint unauthenticated, and the endpoint is decoupled from the real
initiate→connect data model.

### 4.4 PPPoE pay→connect — ✅ COMPLETE

1. `POST /api/v1/pppoe/payments/stk-push` (customer/`05` or admin) → `PppoePayment(PENDING)` + STK push.
2. Callback (`POST /api/v1/pppoe/payments/callback`, M-Pesa IP/token gated) → `PaymentService`
   ledger settlement (account 4200) → `renewOrReactivateSubscription*`.
3. `createPppoeRadiusUser` writes `radcheck` (BCrypt + rate limit + expiry) so FreeRADIUS authenticates.
4. `POST /api/v1/pppoe/radius/auth` → `RadiusService.authenticate` (RADIUS API-key/Basic/IP gated):
   account-exists → active → router-IP match → BCrypt → subscription-active → concurrent-session count →
   ACCEPT + `mikrotikRateLimit`.
5. Self-service activate/renew/list for CUSTOMER/05 via `/api/v1/pppoe/subscriptions/**`.

**UX gap:** `GET /api/v1/pppoe/packages` is **admin-only** (`SYSADMIN / ADMIN / 01 / 02`), so a customer
(`05`) cannot browse PPPoE packages from self-service. Flagged, not fixed.

### 4.5 Role-scoped views — ✅ CONFIGURED

| Persona | Role | Scope |
|---------|------|-------|
| Investor (`04`) | `GET /api/v1/investor/revenue`, `/billing-snapshots`, `/agreements`, `/routers` | Read-only, scoped via `InvestorController.resolveInvestorId` |
| Staff / NOC (`03`) | Ops-only menus (customers, bindings, routers, equipment, live-sessions, tickets, pppoe portal, mikrotik) | No finance create/delete |
| Management (`02`) | Finance/analytics view + edit (no delete) | Finance read/edit |
| Customer (`05`) | PPPoE/hotspot self-service | Own account only (see R-03 caveat) |

---

## 5. Public vs Authenticated Surface

The actual `permitAll` set from `SecurityConfig.java`:

- `GET /api/v1/provision/bootstrap` (public ZTP `.rsc`)
- `GET /api/v1/hotspot/packages` (public landing)
- **`/hotspot/**`, `/api/hotspot/**`, `/api/v1/hotspot/**`** (broad — see C)
- `/api/pppoe/**`
- M-Pesa callback set (`/api/v1/pppoe/payments/callback`, `/api/v1/hotspot/payment/callback`,
  `/api/payments/mpesa/callback`, `/api/v1/payments/mpesa/callback`, `/api/v1/payments/callback`),
  gated by the IP/token `.access()` rule that matches **before** the hotspot permitAll
- `POST /api/v1/payments/trigger` (public STK trigger)
- `/api/v1/system/packages/active`
- Auth endpoints (`userlogin`, `forgot-password`, `reset-password`, `sysadminlogin*`)
- Swagger/actuator

RADIUS-backend endpoints (`POST /api/v1/pppoe/radius/auth`, `POST /api/v1/radius/accounting`) are gated by
their own `.access()` (API key / Basic / trusted IP), evaluated before `.anyRequest().authenticated()`.

**Exceptions highlighted by this analysis:** **C** (hotspot block over-exposure) and
**D** (`/api/v1/payment-intents/{id}/progress` gated although the hotspot client is unauthenticated).

---

## 6. Open Gaps / Flagged Items (no fix)

- **C (High):** entire `/api/v1/hotspot/**` block is `permitAll` (`SecurityConfig.java:280`), exposing admin
  session-data reads (`/sessions/active`, `/history`, `/statistics`, `/mac/{mac}`), voucher creation
  (`/vouchers/create`), RADIUS provisioning (`/provision/radius/{deviceId}`, `/fixup`), and session
  disconnect (`/sessions/{sessionId}/disconnect`) without auth; the `fixup` role rule (line 303) is dead
  code. Docs that mark these `authenticated` are stale.
- **D (High):** `/api/v1/payment-intents/{id}/progress` is `authenticated`, so the unauthenticated captive
  portal cannot poll it; and it reads the reconciliation `PaymentIntent` flow that the primary hotspot
  hotpath (`initiate` → `TriggerPayment` + `HotspotSession`) does **not** create.
- **D2 (verified):** `plan.md`/`README.md` reference `GET /api/v1/payments/status/{checkoutRequestId}` —
  **does not exist** in the codebase; superseded by the payment-intents progress endpoint. Mark superseded.
- Hotspot server/bridge/IP-pool/DHCP creation is **not** automated by the API (relies on ZTP script or manual
  config); only the RADIUS client + profile + walled-garden are pushed.
- PPPoE `GET /pppoe/packages` is admin-only — customer (`05`) self-service cannot browse PPPoE packages.
- PPPoE auth dual-path: voucher/MAB uses SQL `radcheck`; PPPoE uses REST BCrypt (`RadiusService`) — keep both.
- **Contract-level gaps (from section 7):** `POST /hotspot/activate` (R-06), HTTP CoA adapter (R-07),
  comms email endpoints (R-08), bare statement GET / statement email (R-16 / R-17), outage-compensate
  (R-18), voucher list (R-19), role-user mutations (R-14), investor spec `security` blocks (R-04-note).

---

## 7. Frontend ↔ Backend Contract Cross-Reference

The sibling frontend repo (`internet-billing-systemf`) produced a frontend-side regression report
(`REGRESSION_REPORT_2026-09-04.md`) and a Pact contract
(`pacts/IBS_Frontend_NextJS-IBS_Backend_SpringBoot.json`, 20+ verified interactions). Findings that map to
**backend/contract** gaps, re-verified against the **repo** `api-docs.json` (151 paths) and controllers:

| Frontend finding | Backend/contract evidence (verified in this repo) |
|------------------|----------------------------------------------------|
| **R-06** — `POST /api/v1/hotspot/activate` absent; `activateVoucherAction` returns 503 | Confirmed: no `@PostMapping("/activate")` under `/api/v1/hotspot/**`. Manual-voucher activation UX blocked. |
| **R-07** — `POST /radius/coa/disconnect` absent (UDP-only CoA) | Confirmed: CoA is UDP 3799 only; no HTTP CoA adapter. Frontend disconnect gated to `POST /hotspot/sessions/{sessionId}/disconnect`. |
| **R-08** — `GET/POST /api/v1/communications/email/*` absent | Confirmed: no `CommunicationsController`; matches backlog gap. |
| **R-16** — bare `GET /statements/{statementId}` absent | Confirmed: only `/statements/{statementId}/download` exists. |
| **R-17** — `POST /statements/{statementId}/email` absent | Confirmed: no `/email` mapping in `StatementController`. |
| **R-18** — `POST /network/outages/compensate` absent | Confirmed: no outage-compensation endpoint; use `PATCH /pppoe/accounts/{id}/suspend\|activate` etc. |
| **R-19** — `GET /hotspot/vouchers` absent | Confirmed: only `POST /hotspot/vouchers/create` exists. |
| **R-14** — `POST/DELETE /system-setup/{roleCode}/users*` absent | Confirmed: only `GET /system-setup/{roleCode}/users` exists. |
| **R-04-note** — investor endpoints declared **without** `security` block in OpenAPI | Confirmed in repo `api-docs.json`: `/investor/routers`, `/revenue`, `/billing-snapshots`, `/agreements` have **no `security`**. Backend `SecurityConfig` **does** gate `/api/v1/investor/**` → role `04`; spec is stale/misleading. Flag. |
| **R-03** — CUSTOMER landing `/portal/pppoe` loads whole PPPoE directory | Frontend privacy bug; customer-scoped backend alternatives exist (`GET /customers/{idxno}`, `GET /pppoe/accounts/customer/{customerId}`, `GET /pppoe/subscriptions/customer/{customerId}`, `GET /hotspot/devices/{phoneNumber}`). Cross-repo authorization gap. |

**Role-model consistency:** the frontend canonical roles (`ADMIN/01`, `MANAGEMENT/02`, `STAFF/03`,
`INVESTOR/04`, `CUSTOMER/05`) **align** with backend `V2026090401` (`03`=Staff/NOC ops-only, `02`=Management
finance, `04`=investor, `05`=customer), confirming the live backend role map and refuting the stale
"role `03` = Finance Manager" claim in the backend audit docs.

**API-docs provenance:** the frontend report used `/home/nyererenicolas/Downloads/api-docs.json`; this repo
carries its own copy in `api-docs.json`. Both are the same 151-path / 172-operation surface at the time of
writing, but the two **should be diffed for drift** before finalizing any dependent work.

---

## 8. Doc Delta Ledger (stale claim → corrected live value)

| Doc / claim | Stale value | Corrected live value | Where fixed |
|-------------|-------------|----------------------|-------------|
| Migration count | 58 | **61** (V1–V55 minus V46, + V6_1/V6_2, + 5 dated) | `SYSTEM_AUDIT_REPORT*.md`, `FINANCE_REGRESSION_ANALYSIS_2026.md`, `backlog.md` |
| REST endpoint count | 205 mappings | **151 paths / 172 operations** in `api-docs.json` | `SYSTEM_AUDIT_REPORT*.md` |
| Controller count | 37 – 41 | **39** controller source files in `src` | `SYSTEM_AUDIT_REPORT.md` |
| Finance role | `03` (Finance Manager) | **`02` (Management)** | `BACKEND_API_REFERENCE_FOR_NEXTJS.md`, `SYSTEM_AUDIT_REPORT*.md`, `FINANCE_REGRESSION_ANALYSIS_2026.md`, `FINANCE-FLOW.md` |
| Role `03` | Finance Manager | **Staff / NOC** (ops-only) | role legend docs, `FINANCE-FLOW.md` |
| New endpoints | not listed | `/api/v1/investor/routers`, `PUT /api/v1/network-devices/{id}/deactivate`, `POST /api/v1/payments/mpesa/pull/trigger`, `GET /api/v1/finance/coa/` (trailing-slash duplicate) | `BACKEND_API_REFERENCE_FOR_NEXTJS.md`, audit docs |
| Hotspot section | sessions/vouchers/provision marked `authenticated` | **effectively public** under the `/api/v1/hotspot/**` permitAll | `BACKEND_API_REFERENCE_FOR_NEXTJS.md`, RADIUS/hotspot docs |
| `GET /api/v1/payments/status/{checkoutRequestId}` | referenced | **no longer exists**; superseded by `/api/v1/payment-intents/{id}/progress` | `plan.md`, `README.md` |

---

*Flagged items in section 6 are intentionally **not** implemented in this pass (analysis + docs only).*