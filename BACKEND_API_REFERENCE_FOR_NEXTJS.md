# Backend API Reference for Next.js Frontend Integration

> **Date:** 2026-09-04
> **Status:** refreshed against live `SecurityConfig.java` + repo `api-docs.json` (151 paths). See
> `NOC_USER_STORY_REGRESSION_ANALYSIS.md` for the consolidated role-routing & user-story regression audit.
> **Source:** All `*Controller.java` files under `src/main/java/com/ikonex/ibs_api/**/controller/`
> **Auth backbone:** `config/SecurityConfig.java` (`@EnableMethodSecurity`, custom `permitAll` / `authenticated` / `hasAnyRole(...)` matchers)
> **Conventions:**
> - All endpoints are mounted under `/api/v1/...` unless explicitly noted.
> - JWT is sent as `Authorization: Bearer <token>`.
> - Request/response envelopes are `ApiResponse<T>` (`status`, `success`, `message`, `data`, `timestamp`). `success` is the boxed `Boolean` (not primitive).
> - `timestamp` is a `LocalDateTime` (no timezone suffix).
> - Pagination uses Spring `Pageable` (?page=&size=&sort=).

---

## Role Codes & Security Authority Legend

> Source of truth for role constants: `security/SecurityUtils.java`. The `SecurityConfig.java` filter chain is the **authoritative** gating mechanism; any cell below that conflicts with `SecurityConfig` should be re-checked there.

> **Role remap (2026-09-04):** migration `V2026090401__align_roles_and_routes_daraja.sql` renamed role `03`
> to **`Staff / NOC`** (ops-only) and moved finance view/edit gating to role **`02` (Management)**. The former
> "role `03` = Finance Manager" mapping is **stale**. Finance/expense/statement/analytics matchers in
> `SecurityConfig.java` now read `hasAnyRole("SYSADMIN","ADMIN","01","02")`.

| Code | Constant in `SecurityUtils.java` | Meaning |
|---|---|---|
| `SYSADMIN` | `ROLE_SYSADMIN` | Root super-user |
| `ADMIN` / `01` | `ROLE_ADMIN` / `ROLE_LEGACY_ADMIN` | Platform administrator (legacy + modern) |
| `02` | `ROLE_STAFF_ADMIN` | **Management** — finance/analytics view + edit (no delete) |
| `03` | `ROLE_FINANCE_MANAGER` | **Staff / NOC** — ops-only menus (renamed by `V2026090401`; no finance gating) |
| `04` | `ROLE_INVESTOR` | Investor portal persona (read-only, investor-scoped) |
| `05` / `CUSTOMER` | `ROLE_CUSTOMER` | End customer (PPPoE / Hotspot subscriber) |

The shorthand used in per-section tables is the short code; the long names `ADMIN` and `CUSTOMER` are interchangeable with `01` and `05` respectively. Finance-gated cells below use **`02`**, not `03`.

---

## Quick Endpoint Index

> One row per endpoint, sorted by HTTP method then path. The `Section` column points to the detailed per-section table further down.

| Method | Path | Auth | Section | Notes |
|---|---|---|---|---|
| `DELETE` | `/api/v1/customer-devices/{deviceIdxno}` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER | Customers | |
| `DELETE` | `/api/v1/customers/{idxno}` | authenticated | Customers | |
| `DELETE` | `/api/v1/expenses/{id}` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `DELETE` | `/api/v1/hotspot/sessions/{sessionId}/disconnect` | authenticated | Hotspot | |
| `DELETE` | `/api/v1/network-devices/wireguard/{publicKey}` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `DELETE` | `/api/v1/network/locations/{id}` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `DELETE` | `/api/v1/network/regions/{id}` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `DELETE` | `/api/v1/network/stations/{id}` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `DELETE` | `/api/v1/notification-providers/{id}` | authenticated | Notification Providers | |
| `DELETE` | `/api/v1/system/packages/{idxno}` | authenticated | System Setup | |
| `GET` | `/api/v1/analytics/payments/by-status` | SYSADMIN / ADMIN / 01 | Finance | legacy |
| `GET` | `/api/v1/analytics/payments/summary` | SYSADMIN / ADMIN / 01 | Finance | legacy |
| `GET` | `/api/v1/analytics/payments/top-customers` | SYSADMIN / ADMIN / 01 | Finance | legacy |
| `GET` | `/api/v1/analytics/payments/trend` | SYSADMIN / ADMIN / 01 | Finance | legacy |
| `GET` | `/api/v1/analytics/profit-and-loss` | SYSADMIN / ADMIN / 01 | Finance | legacy |
| `GET` | `/api/v1/analytics/profit-and-loss/dashboard` | SYSADMIN / ADMIN / 01 | Finance | legacy |
| `GET` | `/api/v1/analytics/profit-and-loss/trend` | SYSADMIN / ADMIN / 01 | Finance | legacy |
| `GET` | `/api/v1/customer-devices/customer/{customerIdxno}` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER | Customers | |
| `GET` | `/api/v1/customers` | authenticated | Customers | |
| `GET` | `/api/v1/customers/{idxno}` | authenticated | Customers | |
| `GET` | `/api/v1/expenses` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/expenses/{id}` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/expenses/by-category` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/expenses/summary` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/finance/coa` | SYSADMIN / ADMIN / 01 | Finance | |
| `GET` | `/api/v1/finance/coa/balance` | SYSADMIN / ADMIN / 01 | Finance | |
| `GET` | `/api/v1/finance/coa/postings` | SYSADMIN / ADMIN / 01 | Finance | |
| `GET` | `/api/v1/finance/coa/trial-balance` | SYSADMIN / ADMIN / 01 | Finance | |
| `GET` | `/api/v1/finance/reconciliation/three-way` | SYSADMIN / ADMIN / 01 / 02 | Finance → Three-Way | |
| `GET` | `/api/v1/finance/reports/balance-sheet` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/finance/reports/cash-flow` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/finance/reports/company-funds-flow` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/finance/reports/funds-flow` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/finance/reports/profit-loss` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/finance/reports/station-funds-flow` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/finance/revenue` | SYSADMIN / ADMIN / 01 | Finance | |
| `GET` | `/api/v1/finance/transactions` | SYSADMIN / ADMIN / 01 | Finance | |
| `GET` | `/api/v1/hotspot/devices/{phoneNumber}` | public | Hotspot | |
| `GET` | `/api/v1/hotspot/packages` | public | Hotspot | captive portal landing |
| `GET` | `/api/v1/hotspot/sessions/active` | authenticated | Hotspot | |
| `GET` | `/api/v1/hotspot/sessions/active/{deviceId}` | authenticated | Hotspot | |
| `GET` | `/api/v1/hotspot/sessions/history` | authenticated | Hotspot | |
| `GET` | `/api/v1/hotspot/sessions/mac/{macAddress}` | authenticated | Hotspot | |
| `GET` | `/api/v1/hotspot/sessions/statistics` | authenticated | Hotspot | |
| `GET` | `/api/v1/investor/agreements` | SYSADMIN / ADMIN / 04 | Investor Portal | |
| `GET` | `/api/v1/investor/billing-snapshots` | SYSADMIN / ADMIN / 04 | Investor Portal | |
| `GET` | `/api/v1/investor/revenue` | SYSADMIN / ADMIN / 04 | Investor Portal | |
| `GET` | `/api/v1/investor/routers` | SYSADMIN / ADMIN / 04 | Investor Portal | investor-scoped router list |
| `GET` | `/api/v1/finance/coa/` | SYSADMIN / ADMIN / 01 / 02 | Finance | trailing-slash duplicate of `/finance/coa` |
| `GET` | `/api/v1/network-devices` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `GET` | `/api/v1/network-devices/{id}/activity` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `GET` | `/api/v1/network-devices/{id}/interfaces` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `GET` | `/api/v1/network-devices/{id}/status` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `GET` | `/api/v1/network-devices/health-summary` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `GET` | `/api/v1/network/ip-mappings` | SYSADMIN / ADMIN / 01 | Network → IPAM | |
| `GET` | `/api/v1/network/ip-pools` | SYSADMIN / ADMIN / 01 | Network → IPAM | |
| `GET` | `/api/v1/network/locations/region/{regionId}` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `GET` | `/api/v1/network/monitoring/router/{routerId}/history` | SYSADMIN / ADMIN / 01 | Network Monitoring | |
| `GET` | `/api/v1/network/monitoring/router/{routerId}/latest` | SYSADMIN / ADMIN / 01 | Network Monitoring | |
| `GET` | `/api/v1/network/monitoring/router/{routerId}/live` | SYSADMIN / ADMIN / 01 | Network Monitoring | SSE; see Network Monitoring live stream |
| `GET` | `/api/v1/network/provisioning/station/{stationId}/load` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `GET` | `/api/v1/network/regions` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `GET` | `/api/v1/network/regions/{id}` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `GET` | `/api/v1/network/routers` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `GET` | `/api/v1/network-routers/topology` | authenticated¹ | Network Discovery | ¹ see Network Discovery footnote |
| `GET` | `/api/v1/network-routers/{id}` | authenticated¹ | Network Discovery | ¹ |
| `GET` | `/api/v1/network-routers/pending` | authenticated¹ | Network Discovery | ¹ |
| `GET` | `/api/v1/network/stations/location/{locationId}` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `GET` | `/api/v1/notification-providers` | authenticated | Notification Providers | |
| `GET` | `/api/v1/notification-providers/{id}` | authenticated | Notification Providers | |
| `GET` | `/api/v1/notification-providers/channel/{channel}` | authenticated | Notification Providers | |
| `GET` | `/api/v1/payment-intents/{id}/progress` | authenticated | Hotspot → Captive Portal Polling | |
| `GET` | `/api/v1/payments` | authenticated | Payment Integration | |
| `GET` | `/api/v1/payments/mpesa/reconciliation` | SYSADMIN / ADMIN / 01 / 02 | Payment Integration | |
| `GET` | `/api/v1/payments/mpesa/status` | authenticated | Payment Integration | |
| `GET` | `/api/v1/pppoe/accounts/customer/{customerId}` | SYSADMIN / ADMIN / 01 / 02 | PPPoE | |
| `GET` | `/api/v1/pppoe/accounts/{id}` | SYSADMIN / ADMIN / 01 / 02 | PPPoE | |
| `GET` | `/api/v1/pppoe/packages` | SYSADMIN / ADMIN / 01 / 02 | PPPoE | |
| `GET` | `/api/v1/pppoe/packages/{id}` | SYSADMIN / ADMIN / 01 / 02 | PPPoE | |
| `GET` | `/api/v1/pppoe/subscriptions/customer/{customerId}` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER / 05 | PPPoE | |
| `GET` | `/api/v1/provision/bootstrap` | public | Network → Router Provisioning | `text/plain` MikroTik `.rsc` |
| `GET` | `/api/v1/statements/customer/{customerId}` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `GET` | `/api/v1/statements/{statementId}/download` | SYSADMIN / ADMIN / 01 / 02 | Finance | `application/pdf` |
| `GET` | `/api/v1/system-setup/all-menus` | authenticated | System Setup | |
| `GET` | `/api/v1/system-setup/all-roles` | authenticated | System Setup | |
| `GET` | `/api/v1/system-setup/get-role/{id}` | authenticated | System Setup | |
| `GET` | `/api/v1/system-setup/parameters` | authenticated | System Setup | |
| `GET` | `/api/v1/system-setup/{roleCode}/menus` | authenticated | System Setup | |
| `GET` | `/api/v1/system-setup/{roleCode}/users` | authenticated | System Setup | |
| `GET` | `/api/v1/system/packages` | authenticated | System Setup | |
| `GET` | `/api/v1/system/packages/active` | public | System Setup | used by captive portal |
| `GET` | `/api/v1/system/packages/category/{category}` | authenticated | System Setup | |
| `GET` | `/api/v1/system/packages/{idxno}` | authenticated | System Setup | |
| `GET` | `/api/v1/system/users/staff` | authenticated | System Setup | excludes role 05 |
| `GET` | `/api/v1/systemsetup/audit-logs` | authenticated | System Setup → Audit | |
| `GET` | `/api/v1/tickets` | authenticated | Tickets | |
| `GET` | `/api/v1/tickets/{id}` | authenticated | Tickets | |
| `GET` | `/api/v1/tickets/{id}/comments` | authenticated | Tickets | |
| `GET` | `/api/v1/tickets/metrics` | authenticated | Tickets | |
| `GET` | `/api/v1/tickets/search` | authenticated | Tickets | |
| `PATCH` | `/api/v1/customers/{idxno}/change-password` | authenticated | Customers | |
| `PATCH` | `/api/v1/customers/{idxno}/renew` | authenticated | Customers | |
| `PATCH` | `/api/v1/customers/{idxno}/toggle-active` | authenticated | Customers | |
| `PATCH` | `/api/v1/network-routers/{id}` | authenticated¹ | Network Discovery | ¹ |
| `PATCH` | `/api/v1/network-routers/{id}/action` | authenticated¹ | Network Discovery | ¹ |
| `PATCH` | `/api/v1/pppoe/accounts/{id}/activate` | SYSADMIN / ADMIN / 01 / 02 | PPPoE | |
| `PATCH` | `/api/v1/pppoe/accounts/{id}/suspend` | SYSADMIN / ADMIN / 01 / 02 | PPPoE | |
| `PATCH` | `/api/v1/system/packages/{idxno}` | authenticated | System Setup | |
| `PATCH` | `/api/v1/system/packages/{idxno}/deactivate` | authenticated | System Setup | |
| `PATCH` | `/api/v1/tickets/{id}/assign/{agentId}` | authenticated | Tickets | |
| `PATCH` | `/api/v1/tickets/{id}/status` | authenticated | Tickets | |
| `POST` | `/api/v1/auth/forgot-password` | public | Authentication | |
| `POST` | `/api/v1/auth/logout` | authenticated | Authentication | |
| `POST` | `/api/v1/auth/refresh-token` | authenticated | Authentication | |
| `POST` | `/api/v1/auth/reset-password` | public | Authentication | |
| `POST` | `/api/v1/auth/userlogin` | public | Authentication | reads `X-Forwarded-For`, `User-Agent` |
| `POST` | `/api/v1/clients/import` | SYSADMIN / ADMIN / 01 / 02 | Customers | `multipart/form-data` |
| `POST` | `/api/v1/customer-devices` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER | Customers | |
| `POST` | `/api/v1/customers` | authenticated | Customers | |
| `POST` | `/api/v1/expenses` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `POST` | `/api/v1/hotspot/initiate` | public | Hotspot | STK push |
| `POST` | `/api/v1/hotspot/payment/callback` | public | Hotspot | **Deprecated** — use `/api/v1/payments/mpesa/callback` |
| `POST` | `/api/v1/hotspot/provision/radius/{deviceId}` | authenticated | Hotspot | |
| `POST` | `/api/v1/hotspot/provision/radius/{deviceId}/fixup` | SYSADMIN / ADMIN / 01 / 02 | Hotspot | |
| `POST` | `/api/v1/hotspot/radius/accounting` | RADIUS | RADIUS | API key or Basic auth |
| `POST` | `/api/v1/hotspot/reconnect` | public | Hotspot | |
| `POST` | `/api/v1/hotspot/sessions/{sessionId}/disconnect` | authenticated | Hotspot | |
| `POST` | `/api/v1/hotspot/vouchers/create` | authenticated | Hotspot | |
| `POST` | `/api/v1/network-devices` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `POST` | `/api/v1/network-devices/bulk-import` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `POST` | `/api/v1/network-devices/bulk-import/csv` | SYSADMIN / ADMIN / 01 | Network Devices | `text/csv` raw body |
| `POST` | `/api/v1/network-devices/wireguard/register` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `POST` | `/api/v1/network/locations` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `POST` | `/api/v1/network/provisioning/pppoe` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `POST` | `/api/v1/network/regions` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `POST` | `/api/v1/network/routers/onboard` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `POST` | `/api/v1/network/routers/onboard-vpn` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `POST` | `/api/v1/network/routers/validate-connectivity` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `POST` | `/api/v1/network/routers/{routerIdxno}/provision-service-plane` | SYSADMIN / ADMIN / 01 | Network Infrastructure | body `ServicePlaneProvisioningRequest`, query param `targetLanInterface` |
| `POST` | `/api/v1/network-routers/{id}/finalize` | authenticated¹ | Network Discovery | ¹ |
| `POST` | `/api/v1/network/stations` | SYSADMIN / ADMIN / 01 | Network Infrastructure | |
| `POST` | `/api/v1/notification-providers` | authenticated | Notification Providers | |
| `POST` | `/api/v1/payments/callback` | public | Payment Integration | **Deprecated** legacy alias |
| `POST` | `/api/v1/payments/mpesa/callback` | public | Payment Integration | M-Pesa IP whitelist or token |
| `POST` | `/api/v1/payments/mpesa/reconciliation/trigger` | SYSADMIN / ADMIN / 01 / 02 | Payment Integration | |
| `POST` | `/api/v1/payments/mpesa/pull/trigger` | SYSADMIN / ADMIN / 01 / 02 | Payment Integration | Daraja Pull sweep trigger |
| `POST` | `/api/v1/payments/mpesa/status` | authenticated | Payment Integration | |
| `POST` | `/api/v1/payments/trigger` | public | Payment Integration | body `TriggerPaymentRequest` |
| `POST` | `/api/v1/pppoe/accounts` | SYSADMIN / ADMIN / 01 / 02 | PPPoE | |
| `POST` | `/api/v1/pppoe/packages` | SYSADMIN / ADMIN / 01 / 02 | PPPoE | |
| `POST` | `/api/v1/pppoe/payments/callback` | public | PPPoE | M-Pesa IP whitelist |
| `POST` | `/api/v1/pppoe/payments/stk-push` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER / 05 | PPPoE | |
| `POST` | `/api/v1/pppoe/radius/auth` | RADIUS | RADIUS | |
| `POST` | `/api/v1/pppoe/subscriptions/activate` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER / 05 | PPPoE | |
| `POST` | `/api/v1/pppoe/subscriptions/renew` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER / 05 | PPPoE | |
| `POST` | `/api/v1/provision/bootstrap-tokens` | SYSADMIN / ADMIN / 01 / 02 | Network → Router Provisioning | body `BootstrapTokenRequest` |
| `POST` | `/api/v1/radius/accounting` | RADIUS | RADIUS | |
| `POST` | `/api/v1/statements/generate` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `POST` | `/api/v1/system-setup/add-role` | authenticated | System Setup | |
| `POST` | `/api/v1/system-setup/user/register` | authenticated | System Setup | |
| `POST` | `/api/v1/system-setup/{roleCode}/menus` | authenticated | System Setup | |
| `POST` | `/api/v1/system/packages` | authenticated | System Setup | |
| `POST` | `/api/v1/tickets` | authenticated | Tickets | |
| `POST` | `/api/v1/tickets/{id}/comments` | authenticated | Tickets | |
| `POST` | `/api/payments/mpesa/callback` | public | Payment Integration | legacy pre-v1 alias |
| `PUT` | `/api/v1/customers/{idxno}` | authenticated | Customers | |
| `PUT` | `/api/v1/expenses/{id}` | SYSADMIN / ADMIN / 01 / 02 | Finance | |
| `PUT` | `/api/v1/network-devices/{id}` | SYSADMIN / ADMIN / 01 | Network Devices | |
| `PUT` | `/api/v1/network-devices/{id}/deactivate` | SYSADMIN / ADMIN / 01 | Network Devices | soft deactivate |
| `PUT` | `/api/v1/notification-providers/{id}` | authenticated | Notification Providers | |
| `PUT` | `/api/v1/system-setup/update-role/{id}` | authenticated | System Setup | |
| `PUT` | `/api/v1/system/users/{idxno}` | authenticated | System Setup | |
| `PUT` | `/api/v1/system/users/{idxno}/role` | authenticated | System Setup | |

¹ `/api/v1/network-routers/**` is not explicitly matched in `SecurityConfig` and falls through to `.anyRequest().authenticated()` — **no role check**; consider restricting in a future hardening pass.

---

## Authentication

> Source: `authentication/controller/AuthController.java` (`/api/v1/auth`).
>
> `POST /api/v1/auth/userlogin` reads `X-Forwarded-For` (optional) and `User-Agent` (optional) headers from the request in addition to the JSON body.

| Method | Path | Roles | Body | Response |
|---|---|---|---|---|
| `POST` | `/api/v1/auth/userlogin` | public | `{ username, password }` (reads `X-Forwarded-For`, `User-Agent`) | `{ token, username, role, stationId, companyId, companyScope, ... }` |
| `POST` | `/api/v1/auth/forgot-password` | public | `{ email }` | `{ message }` |
| `POST` | `/api/v1/auth/reset-password` | public | `{ token, newPassword }` | `{ message }` |
| `POST` | `/api/v1/auth/refresh-token` | authenticated | `Authorization: Bearer <token>` | `{ token }` (new JWT token) |
| `POST` | `/api/v1/auth/logout` | authenticated | `Authorization: Bearer <token>` | `{ message }` (token revoked) |

### System Recovery / Break-Glass (planned, not yet wired)

> The following endpoints are listed in `SecurityConfig.java` as `permitAll`, and a `SysAdminAuthService` is autowired into `AuthController`, but **no `@PostMapping` invokes them** in the current `AuthController`. They will become live once the controller is wired.

| Method | Path | Roles | Notes |
|---|---|---|---|
| `POST` | `/api/v1/auth/sysadminlogin` | public | `[System Recovery / Break-Glass — controller endpoint not yet wired]` |
| `POST` | `/api/v1/auth/sysadminlogin/verify` | public | `[System Recovery / Break-Glass — controller endpoint not yet wired]` |

JWT claims: `sub`, `role`, `stationId`, `companyId`, `companyScope`, `investorScope`, `regionScope`, `userId`, `iat`, `exp`.

---

## Finance (Charts of Accounts, Expenses, Statements)

> Source: `finance/**/controller/*Controller.java`, `analytics/controller/AnalyticsController.java`, `domain/session/controller/ThreeWayReconciliationController.java`.
>
> Effective roles per `SecurityConfig.java` lines 305–309: **`/api/v1/finance/**`, `/api/v1/expenses/**`, `/api/v1/statements/**`, `/api/v1/analytics/**` → `SYSADMIN / ADMIN / 01 / 02`** (role `02` / Management; `03` is now Staff/NOC ops-only per `V2026090401`).
>
> `/api/v1/finance/reports/**` is covered by the `/api/v1/finance/**` matcher (roles `01`/`02`), so it does not fall through to `.anyRequest().authenticated()`.

### Chart of Accounts
| Method | Path | Auth | Notes |
|---|---|---|---|
| `GET` | `/api/v1/finance/coa` | SYSADMIN / ADMIN / 01 | Returns the hierarchical CoA tree grouped by `type` |
| `GET` | `/api/v1/finance/coa/balance` | SYSADMIN / ADMIN / 01 | `List<AccountBalanceProjection>` (company-scoped via JWT) |
| `GET` | `/api/v1/finance/coa/trial-balance` | SYSADMIN / ADMIN / 01 | `{ delta, isBalanced, debits, credits, accounts[] }` |
| `GET` | `/api/v1/finance/coa/postings` | SYSADMIN / ADMIN / 01 | Query: `companyScope, accountCode, fromDate, toDate, page, size, sort`. RLS via `ScopedQueryService` |

### Finance Revenue
| Method | Path | Auth | Notes |
|---|---|---|---|
| `GET` | `/api/v1/finance/revenue` | SYSADMIN / ADMIN / 01 | Revenue summary for dashboard |
| `GET` | `/api/v1/finance/transactions` | SYSADMIN / ADMIN / 01 | Paginated ledger postings |

### Expenses
| Method | Path | Auth | Body / Query |
|---|---|---|---|
| `POST` | `/api/v1/expenses` | SYSADMIN / ADMIN / 01 / 02 | `ExpenseRequest { amount, description, category, expenseDate, receiptUrl, stationId, companyId }` |
| `GET` | `/api/v1/expenses/{id}` | SYSADMIN / ADMIN / 01 / 02 | path: `id` (UUID) |
| `GET` | `/api/v1/expenses` | SYSADMIN / ADMIN / 01 / 02 | query: `companyId, startDate, endDate, category, page, size` |
| `PUT` | `/api/v1/expenses/{id}` | SYSADMIN / ADMIN / 01 / 02 | `ExpenseRequest` |
| `DELETE` | `/api/v1/expenses/{id}` | SYSADMIN / ADMIN / 01 / 02 | — |
| `GET` | `/api/v1/expenses/summary` | SYSADMIN / ADMIN / 01 / 02 | query: `startDate, endDate` |
| `GET` | `/api/v1/expenses/by-category` | SYSADMIN / ADMIN / 01 / 02 | query: `startDate, endDate` |

### Statements
| Method | Path | Auth | Body / Query |
|---|---|---|---|
| `POST` | `/api/v1/statements/generate` | SYSADMIN / ADMIN / 01 / 02 | `StatementRequest { customerId, startDate?, endDate?, yearMonth? }` |
| `GET` | `/api/v1/statements/{id}` | SYSADMIN / ADMIN / 01 / 02 | path: `id` (UUID) |
| `GET` | `/api/v1/statements/{statementId}/download` | SYSADMIN / ADMIN / 01 / 02 | returns `application/pdf` |
| `GET` | `/api/v1/statements/customer/{customerId}` | SYSADMIN / ADMIN / 01 / 02 | query: `companyId, page, size` |

### Analytics (legacy — still queries payment tables, not ledger)
| Method | Path | Auth |
|---|---|---|
| `GET` | `/api/v1/analytics/payments/summary` | SYSADMIN / ADMIN / 01 |
| `GET` | `/api/v1/analytics/payments/trend` | SYSADMIN / ADMIN / 01 |
| `GET` | `/api/v1/analytics/payments/top-customers` | SYSADMIN / ADMIN / 01 |
| `GET` | `/api/v1/analytics/payments/by-status` | SYSADMIN / ADMIN / 01 |
| `GET` | `/api/v1/analytics/profit-and-loss` | SYSADMIN / ADMIN / 01 |
| `GET` | `/api/v1/analytics/profit-and-loss/trend` | SYSADMIN / ADMIN / 01 |
| `GET` | `/api/v1/analytics/profit-and-loss/dashboard` | SYSADMIN / ADMIN / 01 |

### Finance Reports
| Method | Path | Auth | Notes |
|---|---|---|---|
| `GET` | `/api/v1/finance/reports/profit-loss` | SYSADMIN / ADMIN / 01 / 02 | P&L statement |
| `GET` | `/api/v1/finance/reports/balance-sheet` | SYSADMIN / ADMIN / 01 / 02 | Balance sheet |
| `GET` | `/api/v1/finance/reports/cash-flow` | SYSADMIN / ADMIN / 01 / 02 | Cash flow statement |
| `GET` | `/api/v1/finance/reports/funds-flow` | SYSADMIN / ADMIN / 01 / 02 | System funds flow |
| `GET` | `/api/v1/finance/reports/company-funds-flow` | SYSADMIN / ADMIN / 01 / 02 | Company funds flow |
| `GET` | `/api/v1/finance/reports/station-funds-flow` | SYSADMIN / ADMIN / 01 / 02 | Station funds flow |

### Three-Way Reconciliation

> Source: `domain/session/controller/ThreeWayReconciliationController.java` (`/api/v1/finance/reconciliation`). Level-3 audit: Gateway Inflows vs Commercial Orders vs Delivered Service Bytes.

| Method | Path | Auth | Response |
|---|---|---|---|
| `GET` | `/api/v1/finance/reconciliation/three-way` | SYSADMIN / ADMIN / 01 / 02 | `ThreeWayReportResponse { totalReceivedMpesa, matchedOrdersValue, serviceDeliveredValue, disruptionCreditsValue, unmatchedGatewayValue, isBalanced }` |

---

## Investor Portal

> Source: `domain/investor/controller/InvestorController.java` (`/api/v1/investor`). Distinct persona (role `04`).
>
> > **Security note (R-04-note, flagged, not fixed):** `SecurityConfig.java` gates `/api/v1/investor/**` → role `04`, but the OpenAPI spec (`api-docs.json`) declares `/investor/**` operations **without** a `security` block, so the spec is misleading. Backend routing is correct.

| Method | Path | Auth | Query | Response |
|---|---|---|---|---|
| `GET` | `/api/v1/investor/revenue` | SYSADMIN / ADMIN / 04 | `investorId?` (UUID, defaults to JWT `investorScope`), `period?` (`YYYY-MM`, defaults to current month) | `InvestorRevenueSummaryResponse` |
| `GET` | `/api/v1/investor/billing-snapshots` | SYSADMIN / ADMIN / 04 | `investorId?` (UUID) | `List<InvestorBillingSnapshot>` |
| `GET` | `/api/v1/investor/agreements` | SYSADMIN / ADMIN / 04 | `investorId?` (UUID) | `List<InvestorAgreement>` |
| `GET` | `/api/v1/investor/routers` | SYSADMIN / ADMIN / 04 | scoped to JWT `investorScope` | investor-scoped router list (added; role `04`) |

---

## Customers

| Method | Path | Auth |
|---|---|---|
| `POST` | `/api/v1/customers` | authenticated (any role) |
| `GET` | `/api/v1/customers` | authenticated |
| `GET` | `/api/v1/customers/{idxno}` | authenticated |
| `PUT` | `/api/v1/customers/{idxno}` | authenticated |
| `PATCH` | `/api/v1/customers/{idxno}/renew` | authenticated |
| `PATCH` | `/api/v1/customers/{idxno}/change-password` | authenticated |
| `PATCH` | `/api/v1/customers/{idxno}/toggle-active` | authenticated |
| `DELETE` | `/api/v1/customers/{idxno}` | authenticated |
| `POST` | `/api/v1/clients/import` (multipart) | SYSADMIN / ADMIN / 01 / 02 — consumes `multipart/form-data`; query: `file` (MultipartFile), `dryRun` (default `false`); returns `ImportClientResultDto` |
| `POST` | `/api/v1/customer-devices` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER |
| `GET` | `/api/v1/customer-devices/customer/{customerIdxno}` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER |
| `DELETE` | `/api/v1/customer-devices/{deviceIdxno}` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER |

---

## PPPoE / Hotspot / Payments

### PPPoE

| Method | Path | Auth |
|---|---|---|
| `POST` | `/api/v1/pppoe/packages` | SYSADMIN / ADMIN / 01 / 02 |
| `GET` | `/api/v1/pppoe/packages` | SYSADMIN / ADMIN / 01 / 02 |
| `GET` | `/api/v1/pppoe/packages/{id}` | SYSADMIN / ADMIN / 01 / 02 |
| `POST` | `/api/v1/pppoe/accounts` | SYSADMIN / ADMIN / 01 / 02 |
| `GET` | `/api/v1/pppoe/accounts/{id}` | SYSADMIN / ADMIN / 01 / 02 |
| `GET` | `/api/v1/pppoe/accounts/customer/{customerId}` | SYSADMIN / ADMIN / 01 / 02 |
| `PATCH` | `/api/v1/pppoe/accounts/{id}/suspend` | SYSADMIN / ADMIN / 01 / 02 |
| `PATCH` | `/api/v1/pppoe/accounts/{id}/activate` | SYSADMIN / ADMIN / 01 / 02 |
| `POST` | `/api/v1/pppoe/subscriptions/activate` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER / 05 |
| `POST` | `/api/v1/pppoe/subscriptions/renew` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER / 05 |
| `GET` | `/api/v1/pppoe/subscriptions/customer/{customerId}` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER / 05 |
| `POST` | `/api/v1/pppoe/payments/stk-push` | SYSADMIN / ADMIN / 01 / 02 / CUSTOMER / 05 |
| `POST` | `/api/v1/pppoe/payments/callback` | public (M-Pesa IP whitelist OR `X-Callback-Auth-Token`) |
| `POST` | `/api/v1/pppoe/radius/auth` | RADIUS API key OR Basic auth |

### Hotspot

> Public, captive-portal-facing endpoints live in `customer/controller/HotspotPublicController.java`. Internal / authenticated endpoints live in `networkdevice/controller/HotspotController.java`.
>
> `GET /api/v1/hotspot/packages` is served by `HotspotPublicController` and returns `List<NetPackageResponse>` (active packages) for the captive portal landing.
>
> ⚠️ **Exposure annotation (2026-09-04, High — flagged, not fixed):** `SecurityConfig.java:280` matches `/hotspot/**`, `/api/hotspot/**`, and `/api/v1/hotspot/**` with `.permitAll()` **before** the `/fixup` role rule (line 303), and `HotspotController` has **no** `@PreAuthorize`. Because Spring Security is first-match-wins, **every** `/api/v1/hotspot/**` route below is effectively **public** — including the rows previously listed as `authenticated` or `SYSADMIN / ADMIN / 01 / 02`. Only the intended public subset (`initiate`, `reconnect`, `devices/{phoneNumber}`, `packages`, `payment/callback`) should be open.

| Method | Path | Auth | Effective (live) |
|---|---|---|---|
| `POST` | `/api/v1/hotspot/initiate` | public (M-Pesa whitelist) | public |
| `POST` | `/api/v1/hotspot/provision/radius/{deviceId}` | authenticated | **public** (permitAll block) |
| `POST` | `/api/v1/hotspot/provision/radius/{deviceId}/fixup` | SYSADMIN / ADMIN / 01 / 02 | **public — dead rule** (permitAll matches first) |
| `POST` | `/api/v1/hotspot/vouchers/create` | authenticated | **public** (permitAll block) |
| `POST` | `/api/v1/hotspot/reconnect` | public | public |
| `GET` | `/api/v1/hotspot/devices/{phoneNumber}` | public | public |
| `GET` | `/api/v1/hotspot/packages` | public (served by `HotspotPublicController`) | public |
| `GET` | `/api/v1/hotspot/sessions/active/{deviceId}` | authenticated | **public** (permitAll block) |
| `GET` | `/api/v1/hotspot/sessions/active` | authenticated | **public** (permitAll block) |
| `GET` | `/api/v1/hotspot/sessions/history` | authenticated | **public** (permitAll block) |
| `GET` | `/api/v1/hotspot/sessions/statistics` | authenticated | **public** (permitAll block) |
| `GET` | `/api/v1/hotspot/sessions/mac/{macAddress}` | authenticated | **public** (permitAll block) |
| `POST` | `/api/v1/hotspot/sessions/{sessionId}/disconnect` | authenticated | **public** (permitAll block) |
| `POST` | `/api/v1/hotspot/radius/accounting` | RADIUS API key OR Basic auth | public (permitAll matches first; the RADIUS `.access()` rule for `/api/v1/radius/accounting` precedes this path) |
| `POST` | `/api/v1/hotspot/payment/callback` | **Deprecated** — use `/api/v1/payments/mpesa/callback` | public (IP/token `.access()` matches before the permitAll list) |

### Captive Portal Polling

> Source: `domain/reconciliation/controller/PaymentProgressController.java` (`/api/v1/payment-intents`). Used by the captive portal to drive the post-payment UX (loader → success) in a single atomic call. No explicit matcher in `SecurityConfig` → `.anyRequest().authenticated()`.
>
> ⚠️ **Flagged (2026-09-04, High — not fixed):** the unauthenticated hotspot client **cannot** poll this endpoint
> because it is `authenticated` and **not** in the permitAll allow-list. It also reads the **reconciliation**
> `PaymentIntent`/`ServiceEntitlement`/`radacct` flow (username `pppoe_`/`hs_` + customerId), which the primary
> hotspot hotpath (`POST /api/v1/hotspot/initiate` → `TriggerPayment` + `HotspotSession`) does **not** create.
>
> `GET /api/v1/payments/status/{checkoutRequestId}` (referenced in `plan.md`/`README.md`) **no longer exists**;
> it has been superseded by this progress endpoint.

| Method | Path | Auth | Response |
|---|---|---|---|
| `GET` | `/api/v1/payment-intents/{id}/progress` | authenticated | `PaymentProgressResponse { paymentStatus, entitlementStatus, sessionStatus, connectionState, mpesaReceipt, secondsRemaining }` |

`paymentStatus` is one of `RECONCILED | PENDING | FAILED | EXPIRED`. `connectionState` is one of `PENDING | AUTHORIZED | FULLY_CONNECTED | FAILED`.

### Payment Integration

| Method | Path | Auth | Notes |
|---|---|---|---|
| `POST` | `/api/v1/payments/trigger` | public | Body `TriggerPaymentRequest`; returns `TriggerPaymentResponse` (STK push) |
| `GET` | `/api/v1/payments` | authenticated | query: `paymentmode?`, `issuccessfull?` (Boolean); returns `List<TriggerPaymentResponse>` |
| `POST` | `/api/v1/payments/mpesa/callback` | public | M-Pesa IP whitelist OR `X-Callback-Auth-Token` |
| `POST` | `/api/v1/payments/callback` | public | **Deprecated** legacy alias (no `/v1` prefix at the inner level); use `/api/v1/payments/mpesa/callback` |
| `POST` | `/api/v1/payments/mpesa/status` | authenticated | body `MpesaStatusRequest` |
| `GET` | `/api/v1/payments/mpesa/reconciliation` | SYSADMIN / ADMIN / 01 / 02 | query: `date` (ISO DATE) |
| `POST` | `/api/v1/payments/mpesa/reconciliation/trigger` | SYSADMIN / ADMIN / 01 / 02 | query: `date` (ISO DATE) |
| `POST` | `/api/payments/mpesa/callback` | public (legacy pre-v1 path) |

---

## Network Devices, MikroTik, WireGuard

> Source: `networkdevice/controller/*Controller.java`, `network/infrastructure/controller/*Controller.java`, `network/monitoring/controller/*Controller.java`, `network/ipam/controller/*Controller.java`, `networkdiscovery/controller/NetworkRouterController.java`.
>
> Effective roles per `SecurityConfig.java` line 306: **`/api/v1/network/**` → `SYSADMIN / ADMIN / 01`**.
> `/api/v1/network-devices/**` and `/api/v1/network-routers/**` are not explicitly matched; `/api/v1/network-devices/**` falls under the `/api/v1/network/**` matcher (so `SYSADMIN / ADMIN / 01`), while `/api/v1/network-routers/**` falls through to `.anyRequest().authenticated()` — **no role check**; consider restricting in a future hardening pass.

### Network Devices
| Method | Path | Auth | Notes |
|---|---|---|---|
| `POST` | `/api/v1/network-devices` | SYSADMIN / ADMIN / 01 | body `AddDeviceRequest` |
| `POST` | `/api/v1/network-devices/bulk-import` | SYSADMIN / ADMIN / 01 | body `List<AddDeviceRequest>` |
| `POST` | `/api/v1/network-devices/bulk-import/csv` | SYSADMIN / ADMIN / 01 | consumes `text/csv`, `text/plain`; raw CSV body |
| `GET` | `/api/v1/network-devices` | SYSADMIN / ADMIN / 01 | |
| `GET` | `/api/v1/network-devices/health-summary` | SYSADMIN / ADMIN / 01 | |
| `GET` | `/api/v1/network-devices/{id}/activity` | SYSADMIN / ADMIN / 01 | |
| `GET` | `/api/v1/network-devices/{id}/status` | SYSADMIN / ADMIN / 01 | |
| `GET` | `/api/v1/network-devices/{id}/interfaces` | SYSADMIN / ADMIN / 01 | |
| `PUT` | `/api/v1/network-devices/{id}` | SYSADMIN / ADMIN / 01 | body `UpdateDeviceRequest` |
| `POST` | `/api/v1/network-devices/wireguard/register` | SYSADMIN / ADMIN / 01 | body `WireGuardRegisterRequest` |
| `DELETE` | `/api/v1/network-devices/wireguard/{publicKey}` | SYSADMIN / ADMIN / 01 | |

### Router Provisioning (Bootstrap)

> Source: `networkdevice/controller/RouterProvisioningController.java` (`/api/v1/provision`). One-time bootstrap flow: admin mints a token, MikroTik pulls the `.rsc` script.

| Method | Path | Auth | Notes |
|---|---|---|---|
| `POST` | `/api/v1/provision/bootstrap-tokens` | SYSADMIN / ADMIN / 01 / 02 | body `BootstrapTokenRequest`; returns `BootstrapTokenResponse` |
| `GET` | `/api/v1/provision/bootstrap` | public | `text/plain` MikroTik `.rsc` script; query `token` |

### IP Address Management
| Method | Path | Auth | Notes |
|---|---|---|---|
| `GET` | `/api/v1/network/ip-mappings` | SYSADMIN / ADMIN / 01 | query: `serviceType?`, `searchIp?`; `Pageable` |
| `GET` | `/api/v1/network/ip-pools` | SYSADMIN / ADMIN / 01 | |

### Network Discovery (Routers)
| Method | Path | Auth | Notes |
|---|---|---|---|
| `GET` | `/api/v1/network-routers/pending` | authenticated¹ | |
| `POST` | `/api/v1/network-routers/{id}/finalize` | authenticated¹ | body `FinalizeRouterRequest` |
| `GET` | `/api/v1/network-routers/topology` | authenticated¹ | |
| `GET` | `/api/v1/network-routers/{id}` | authenticated¹ | |
| `PATCH` | `/api/v1/network-routers/{id}` | authenticated¹ | body `FinalizeRouterRequest` |
| `PATCH` | `/api/v1/network-routers/{id}/action` | authenticated¹ | body `RouterActionRequest` |

¹ `/api/v1/network-routers/**` is **not** matched by any explicit `requestMatchers` line in `SecurityConfig.java`; falls through to `.anyRequest().authenticated()`. **No role check — any authenticated user; consider restricting in a future hardening pass.**

### Network Infrastructure
| Method | Path | Auth | Notes |
|---|---|---|---|
| `POST` | `/api/v1/network/locations` | SYSADMIN / ADMIN / 01 | body `LocationRequest` |
| `GET` | `/api/v1/network/locations/region/{regionId}` | SYSADMIN / ADMIN / 01 | |
| `DELETE` | `/api/v1/network/locations/{id}` | SYSADMIN / ADMIN / 01 | |
| `POST` | `/api/v1/network/regions` | SYSADMIN / ADMIN / 01 | body `RegionRequest` |
| `GET` | `/api/v1/network/regions` | SYSADMIN / ADMIN / 01 | query: `tree?` (default `false`) |
| `GET` | `/api/v1/network/regions/{id}` | SYSADMIN / ADMIN / 01 | |
| `DELETE` | `/api/v1/network/regions/{id}` | SYSADMIN / ADMIN / 01 | |
| `POST` | `/api/v1/network/stations` | SYSADMIN / ADMIN / 01 | body `StationRequest` |
| `GET` | `/api/v1/network/stations/location/{locationId}` | SYSADMIN / ADMIN / 01 | |
| `DELETE` | `/api/v1/network/stations/{id}` | SYSADMIN / ADMIN / 01 | |
| `POST` | `/api/v1/network/routers/validate-connectivity` | SYSADMIN / ADMIN / 01 | body `RouterConnectionRequest` |
| `POST` | `/api/v1/network/routers/onboard` | SYSADMIN / ADMIN / 01 | body `RouterOnboardRequest` |
| `POST` | `/api/v1/network/routers/onboard-vpn` | SYSADMIN / ADMIN / 01 | body `OnboardRouterVpnRequest` |
| `GET` | `/api/v1/network/routers` | SYSADMIN / ADMIN / 01 | |
| `POST` | `/api/v1/network/routers/{routerIdxno}/provision-service-plane` | SYSADMIN / ADMIN / 01 | body `ServicePlaneProvisioningRequest`; query param `targetLanInterface` |
| `GET` | `/api/v1/network/provisioning/station/{stationId}/load` | SYSADMIN / ADMIN / 01 | |
| `POST` | `/api/v1/network/provisioning/pppoe` | SYSADMIN / ADMIN / 01 | body `SubscriberProvisioningRequest` |

### Network Monitoring
| Method | Path | Auth | Notes |
|---|---|---|---|
| `GET` | `/api/v1/network/monitoring/router/{routerId}/history` | SYSADMIN / ADMIN / 01 | query: `page` (default 0), `size` (default 50); `Page<RouterHealthSnapshot>` |
| `GET` | `/api/v1/network/monitoring/router/{routerId}/latest` | SYSADMIN / ADMIN / 01 | `RouterHealthSnapshot` |
| `GET` | `/api/v1/network/monitoring/router/{routerId}/live` | SYSADMIN / ADMIN / 01 | `text/event-stream`: named `telemetry` event, data = `RouterHealthSnapshot` JSON, id = snapshot `idxno`; `: ping` comment every `monitoring.sse.heartbeat-ms` (default 15000). Latest snapshot is sent immediately on connect. |

---

## System Setup, RBAC, Packages, Users, Audit

### Audit
| Method | Path | Auth |
|---|---|---|
| `GET` | `/api/v1/systemsetup/audit-logs` | authenticated |

### Net Packages
| Method | Path | Auth |
|---|---|---|
| `POST` | `/api/v1/system/packages` | authenticated |
| `GET` | `/api/v1/system/packages` | authenticated |
| `GET` | `/api/v1/system/packages/active` | public |
| `GET` | `/api/v1/system/packages/category/{category}` | authenticated |
| `GET` | `/api/v1/system/packages/{idxno}` | authenticated |
| `PATCH` | `/api/v1/system/packages/{idxno}` | authenticated |
| `PATCH` | `/api/v1/system/packages/{idxno}/deactivate` | authenticated |
| `DELETE` | `/api/v1/system/packages/{idxno}` | authenticated |

### System Users

> Source: `systemsetup/controller/SystemUserController.java`. There is a second class block (`@RequestMapping("/api/system/users")`) in the same file that is **commented out**; legacy `GET /api/system/users/staff` is therefore not active.

| Method | Path | Auth | Notes |
|---|---|---|---|
| `GET` | `/api/v1/system/users/staff` | authenticated | returns `List<SystemUserResponse>` (excludes role `05`) |
| `PUT` | `/api/v1/system/users/{idxno}` | authenticated | body `UpdateSystemUserRequest` |
| `PUT` | `/api/v1/system/users/{idxno}/role` | authenticated | body `AssignRoleRequest` |

### System Setup (RBAC)
| Method | Path | Auth | Notes |
|---|---|---|---|
| `POST` | `/api/v1/system-setup/user/register` | authenticated | body `RegisterRequest`; returns `AuthResponse` |
| `GET` | `/api/v1/system-setup/all-menus` | authenticated | |
| `POST` | `/api/v1/system-setup/add-role` | authenticated | body `CreateRoleRequest` |
| `GET` | `/api/v1/system-setup/all-roles` | authenticated | |
| `GET` | `/api/v1/system-setup/get-role/{id}` | authenticated | |
| `PUT` | `/api/v1/system-setup/update-role/{id}` | authenticated | body `UpdateRoleRequest` |
| `DELETE` | `/api/v1/system-setup/{id}` | authenticated | role deletion (no `@PreAuthorize` → falls to `.anyRequest().authenticated()`) |
| `GET` | `/api/v1/system-setup/{roleCode}/menus` | authenticated | |
| `POST` | `/api/v1/system-setup/{roleCode}/menus` | authenticated | body `RoleMenuPermissionRequest` |
| `GET` | `/api/v1/system-setup/{roleCode}/users` | authenticated | |
| `GET` | `/api/v1/system-setup/parameters` | authenticated | |

---

## Tickets

| Method | Path | Auth |
|---|---|---|
| `POST` | `/api/v1/tickets` | authenticated |
| `GET` | `/api/v1/tickets` | authenticated |
| `GET` | `/api/v1/tickets/search` | authenticated |
| `GET` | `/api/v1/tickets/metrics` | authenticated |
| `GET` | `/api/v1/tickets/{id}` | authenticated |
| `PATCH` | `/api/v1/tickets/{id}/assign/{agentId}` | authenticated |
| `PATCH` | `/api/v1/tickets/{id}/status` | authenticated |
| `POST` | `/api/v1/tickets/{id}/comments` | authenticated |
| `GET` | `/api/v1/tickets/{id}/comments` | authenticated |

---

## Notification Providers

| Method | Path | Auth |
|---|---|---|
| `POST` | `/api/v1/notification-providers` | authenticated |
| `GET` | `/api/v1/notification-providers` | authenticated |
| `GET` | `/api/v1/notification-providers/{id}` | authenticated |
| `GET` | `/api/v1/notification-providers/channel/{channel}` | authenticated |
| `PUT` | `/api/v1/notification-providers/{id}` | authenticated |
| `DELETE` | `/api/v1/notification-providers/{id}` | authenticated |

---

## RADIUS

| Method | Path | Auth |
|---|---|---|
| `POST` | `/api/v1/radius/accounting` | RADIUS API key OR Basic auth |
| `POST` | `/api/v1/pppoe/radius/auth` | RADIUS API key OR Basic auth |

---

## Public Endpoints (no auth)

| Method | Path | Notes |
|---|---|---|
| `GET` | `/actuator/**` | Spring Boot Actuator (health, info, metrics) |
| `GET` | `/swagger-ui/**`, `/v3/api-docs/**`, `/swagger-ui.html` | OpenAPI docs |
| `GET` | `/api/v1/system/packages/active` | Active packages list (used by hotspot landing) |
| `GET` | `/api/v1/hotspot/packages` | Active packages for captive portal (see `HotspotPublicController.java`) |
| `GET` | `/api/v1/provision/bootstrap` | Returns `text/plain` MikroTik `.rsc` script (token query param) |
| `POST` | `/api/v1/hotspot/initiate` | Initiate STK push |
| `POST` | `/api/v1/hotspot/reconnect` | Captive-portal reconnect |
| `GET` | `/api/v1/hotspot/devices/{phoneNumber}` | Lookup saved devices by phone |
| `POST` | `/hotspot/**`, `/api/hotspot/**`, `/api/v1/hotspot/**` | Hotspot voucher pages (catch-all) |
| `POST` | `/api/v1/payments/trigger` | M-Pesa trigger (body `TriggerPaymentRequest`) |
| `POST` | `/api/v1/auth/userlogin` | Reads `X-Forwarded-For`, `User-Agent` |
| `POST` | `/api/v1/auth/forgot-password` | |
| `POST` | `/api/v1/auth/reset-password` | |
| `POST` | `/api/v1/payments/mpesa/callback` | M-Pesa IP whitelist OR `X-Callback-Auth-Token` |
| `POST` | `/api/payments/mpesa/callback` | Legacy pre-v1 alias |
| `POST` | `/api/v1/pppoe/payments/callback` | M-Pesa IP whitelist OR `X-Callback-Auth-Token` |
| `POST` | `/api/v1/auth/sysadminlogin` | `[System Recovery / Break-Glass]` — permitAll in `SecurityConfig`, **not yet wired** in `AuthController` |
| `POST` | `/api/v1/auth/sysadminlogin/verify` | `[System Recovery / Break-Glass]` — permitAll in `SecurityConfig`, **not yet wired** in `AuthController` |

---

## Response Envelope

```json
{
  "status": 200,
  "success": true,
  "message": "Statement generated successfully",
  "data": { ... },
  "timestamp": "2026-08-14T12:00:00"
}
```

Notes:
- `success` is the boxed `Boolean` (`@Builder.Default` style fields in `ApiResponse`).
- `timestamp` is a `LocalDateTime` — no timezone suffix. Treat the value as wall-clock time on the backend host.
- Errors return the same envelope with `success: false` and the appropriate HTTP status. The backend has a global `JwtAccessDeniedHandler` (403) and `JwtAuthenticationEntryPoint` (401).

---

## Error Codes

| HTTP | Cause |
|---|---|
| 400 | Validation failure, bad date range, missing required param |
| 401 | Missing or invalid JWT |
| 403 | Authenticated but role mismatch (`@PreAuthorize` deny) |
| 404 | Resource not found (e.g., expense UUID not present) |
| 500 | Ledger failure, PDF rendering failure, generic |

---

## Cross-cutting Headers

- `Authorization: Bearer <jwt>` — required for all non-public endpoints.
- `X-Callback-Auth-Token: <mpesa_token>` — alternative to IP whitelist for `/payments/mpesa/callback`.
- `X-Radius-Api-Key: <key>` OR `Authorization: Basic <base64>` — for RADIUS endpoints.
- `Content-Type: application/json` for POST/PUT/PATCH.
- **Response headers (`setExposedHeaders`):** `Authorization`, `Content-Type`, `X-Total-Count` — must be exposed to JS via CORS so the SPA can read them.
- **CORS preflight cache:** `Access-Control-Max-Age: 3600` (1 hour) — set by `SecurityConfig.corsConfigurationSource()` to reduce mobile preflight latency.

---

## CORS

Configured in `SecurityConfig.corsConfigurationSource()` via `setAllowedOriginPatterns(...)` with `allowCredentials: true`, allowing `https://*.beesmartbedak.com`, private RFC1918 subnets, and local dev origins. The verbatim pattern list (25 entries, from `SecurityConfig.HOTSPOT_ALLOWED_ORIGIN_PATTERNS`, lines 39–66) is:

```java
public static final List<String> HOTSPOT_ALLOWED_ORIGIN_PATTERNS = List.of(
        "https://*.beesmartbedak.com",
        "https://beesmartbedak.com",
        "http://wifi.ibs",
        "http://10.5.50.1",
        "http://10.8.*.*",
        "http://10.*.*.*",
        "http://192.168.*.*",
        "http://172.16.*.*",
        "http://172.17.*.*",
        "http://172.18.*.*",
        "http://172.19.*.*",
        "http://172.20.*.*",
        "http://172.21.*.*",
        "http://172.22.*.*",
        "http://172.23.*.*",
        "http://172.24.*.*",
        "http://172.25.*.*",
        "http://172.26.*.*",
        "http://172.27.*.*",
        "http://172.28.*.*",
        "http://172.29.*.*",
        "http://172.30.*.*",
        "http://172.31.*.*",
        "http://169.254.*.*",
        "http://localhost:*",
        "http://127.0.0.1:*"
);
```

`setAllowedMethods(...)` is `GET, POST, PUT, DELETE, PATCH, OPTIONS`. `setAllowedHeaders(...)` is `*`. `setExposedHeaders(...)` is `Authorization, Content-Type, X-Total-Count`. `setMaxAge(3600L)`.

**Frontend action required:** add the production Next.js origin (e.g. `https://app.beesmartbedak.com`) to this list, or proxy the API behind the same domain. `Access-Control-Allow-Credentials: true` is enabled so cookies/sessions work.

---

## Suggested Frontend Environment

```env
# .env.local in internet-billing-systemf
BASE_API_URL=https://api.ibs.example.com/api/v1/
NEXTAUTH_URL=https://app.ibs.example.com
```

Match exactly to the backend `/api/v1/` prefix used in every controller.
