# Permissions: the actions that have none yet (C3 worklist)

Made 2026-10-12 from the code on `dev` (97 actions in 26 controllers) and the permission catalogue of the **rehearsal copy**. Production's catalogue may differ: refresh the last column from production before any of this is enforced.

How to read it. "Allowed today" is the hard-coded role rule (on the action, its controller, or the URL rules in `SecurityConfig`). "Needs" is what the proposed permission would ask for. "Roles that would lose it" are roles allowed today that the catalogue does not grant: each one is a decision (grant it in the catalogue, or accept that the role loses the action). Roles: SYSADMIN; 01 company admin; 02 management and customer care; 03 finance; 04 investor; 05 customer.

Of the 327 API actions: 209 already ask for a permission, 20 are marked public, 97 are below (19 of them to be marked public or left as they are).

A permission key used in code must exist in `menu_items` on production: a missing key is a warning in SHADOW and stops the application at start-up in ENFORCE. Keys beginning `nav-` are not created by any migration; confirm they exist on production (or add a seed migration) before using them.

## Decisions this list raises

| Permission | Action | Roles allowed today that the catalogue does not grant |
|---|---|---|
| `CUSTOMERS` | create | 03 |
| `CUSTOMERS` | view | 03 |
| `CUSTOMERS_TICKETS` | create | 02, 03, 04, 05 |
| `CUSTOMERS_TICKETS` | edit | 02, 03, 04, 05 |
| `CUSTOMERS_TICKETS` | view | 02, 03, 04, 05 |
| `DASHBOARD` | view | 02, 03 |
| `DASHBOARD_MANAGEMENT` | view | 02, 03 |
| `FINANCE_TRANSACTIONS` | view | 02 |
| `MENU-FINANCE-RECONCILIATION` | create | 01, 02 |
| `MENU-FINANCE-RECONCILIATION` | view | 01 |
| `MENU_10` | view | 02 |
| `NETWORK_EQUIPMENT` | create | 02 |
| `NETWORK_EQUIPMENT` | edit | 02 |
| `NETWORK_EQUIPMENT` | view | 02 |
| `NETWORK_ROUTERS` | view | 02 |
| `SYSTEM` | create | 02 |
| `SYSTEM` | edit | 02 |
| `SYSTEM` | view | 02 |
| `nav-network_live-sessions` | view | 02 |
| `nav-network_routers_onboard` | create | 02 |
| `nav-network_routers_onboard` | view | 02, 03 |
| `nav-system_companies` | view | 02 |

## The actions

### AdminDashboardController

Proposed permission: `MENU_10`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/dashboard/admin` | 01, 02, SYSADMIN | view | 02 |

### AnalyticsController

Proposed permission: `nav-analytics`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/analytics/payments/summary` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/payments/trend` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/payments/top-customers` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/payments/by-status` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/profit-and-loss` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/profit-and-loss/trend` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/profit-and-loss/dashboard` | 01, 02, SYSADMIN | view | — |

### OperationsCockpitController

Proposed permission: `DASHBOARD_MANAGEMENT`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/dashboard/operations-cockpit` | 01, 02, 03, SYSADMIN | view | 02, 03 |

### UnifiedAnalyticsController

Proposed permission: `nav-analytics`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/analytics/unified` | 01, 02, SYSADMIN | view | — |

### AnalyticsReportController

Proposed permission: `nav-analytics`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/analytics/revenue` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/subscribers` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/network` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/routers` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/router-options` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/top-packages` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/top-customers` | 01, 02, SYSADMIN | view | — |
| GET `/analytics/targets` | 01, 02, SYSADMIN | view | — |
| PUT `/analytics/targets` | 01, 02, SYSADMIN | edit | — |
| GET `/analytics/export.csv` | 01, 02, SYSADMIN | view | — |

### AuthController

Proposed permission: `SYSTEM_USERS`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| POST `/auth/userlogin` | public | — | mark `@PublicEndpoint` |
| POST `/auth/account-type` | public | — | mark `@PublicEndpoint` |
| POST `/auth/forgot-password` | public | — | mark `@PublicEndpoint` |
| POST `/auth/reset-password` | public | — | mark `@PublicEndpoint` |
| POST `/auth/refresh-token` | any signed-in account | — | mark `@PublicEndpoint` |
| POST `/auth/logout` | any signed-in account | — | mark `@PublicEndpoint` |
| POST `/auth/step-up/verify` | public | — | mark `@PublicEndpoint` |
| POST `/auth/sysadminlogin` | public | — | mark `@PublicEndpoint` |
| POST `/auth/sysadminlogin/verify` | public | — | mark `@PublicEndpoint` |
| POST `/auth/bootstrap-sysadmin` | see note | — | check: not in the public URL list, so it needs a signed-in account |
| POST `/auth/sysadmins` | SYSADMIN | create | — |

### OmniSearchController

Proposed permission: `DASHBOARD`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/search` | 01, 02, 03, SYSADMIN | view | 02, 03 |

### ApiErrorController

| Action | Today | Proposal |
|---|---|---|
| REQUEST `/error` | public | mark `@PublicEndpoint` |

### CompanyController

Proposed permission: `nav-system_companies`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/companies` | 01, 02, SYSADMIN | view | 02 |
| GET `/companies/{code}` | 01, 02, SYSADMIN | view | 02 |
| POST `/companies` | SYSADMIN | create | — |
| POST `/companies/{code}/payment-accounts` | SYSADMIN | create | — |
| PUT `/companies/{code}/payment-accounts/{accountId}` | SYSADMIN | edit | — |
| GET `/companies/payment-readiness` | 01, 02, SYSADMIN | view | 02 |
| GET `/companies/{code}/payment-accounts` | 01, 02, SYSADMIN | view | 02 |
| PUT `/companies/{code}/branding` | 01, SYSADMIN | edit | — |
| POST `/companies/{code}/payment-accounts/test` | 01, SYSADMIN | create | — |

### PublicBrandingController

| Action | Today | Proposal |
|---|---|---|
| GET `/public/branding` | public | mark `@PublicEndpoint` |

### PaymentProgressController

| Action | Today | Proposal |
|---|---|---|
| GET `/payment-intents/{id}/progress` | any signed-in account | keep: the payer polls it; mark `@PublicEndpoint` |

### ThreeWayReconciliationController

Proposed permission: `MENU-FINANCE-RECONCILIATION`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/finance/reconciliation/three-way` | 01, 02, 03, SYSADMIN | view | 01 |

### EquipmentController

Proposed permission: `NETWORK_EQUIPMENT`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/equipment` | 01, 02, SYSADMIN | view | 02 |
| POST `/equipment` | 01, 02, SYSADMIN | create | 02 |
| PATCH `/equipment/{assetId}` | 01, 02, SYSADMIN | edit | 02 |
| GET `/equipment/{assetId}/history` | 01, 02, SYSADMIN | view | 02 |

### RouterOutageController

Proposed permission: `NETWORK_ROUTERS`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/network/outages` | 01, 02, 03, SYSADMIN | view | 02 |

### NetworkRouterController

Proposed permission: `nav-network_routers_onboard`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/network-routers/pending` | 01, 02, 03, SYSADMIN | view | 02, 03 |
| POST `/network-routers/{id}/finalize` | 01, 02, SYSADMIN | create | 02 |
| GET `/network-routers/{id}` | 01, 02, 03, SYSADMIN | view | 02, 03 |

### NotificationProviderController

Proposed permission: `nav-settings_alerts`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| POST `/notification-providers` | 01, SYSADMIN | create | — |
| GET `/notification-providers` | 01, SYSADMIN | view | — |
| GET `/notification-providers/{id}` | 01, SYSADMIN | view | — |
| GET `/notification-providers/channel/{channel}` | 01, SYSADMIN | view | — |
| PUT `/notification-providers/{id}` | 01, SYSADMIN | edit | — |
| DELETE `/notification-providers/{id}` | 01, SYSADMIN | delete | — |

### MpesaPullTriggerController

Proposed permission: `MENU-FINANCE-RECONCILIATION`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| POST `/payments/mpesa/pull/trigger` | 01, 02, SYSADMIN | create | 01, 02 |
| POST `/payments/mpesa/pull/register/{paymentAccountId}` | 01, 02, SYSADMIN | create | 01, 02 |

### PaymentController

Proposed permission: `MENU-FINANCE-RECONCILIATION`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| POST `/payments/mpesa/status` | 01, 02, 03, SYSADMIN | create | 01, 02 |
| GET `/payments/mpesa/reconciliation` | 01, 02, 03, SYSADMIN | view | 01 |
| POST `/payments/mpesa/reconciliation/force-post` | 01, 02, 03, SYSADMIN | create | 01, 02 |
| POST `/payments/mpesa/reconciliation/trigger` | 01, 02, SYSADMIN | create | 01, 02 |

### TriggerPaymentController

Proposed permission: `FINANCE_TRANSACTIONS`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| POST `/payments/trigger` | public | — | mark `@PublicEndpoint` |
| GET `/payments` | 01, 02, SYSADMIN | view | 02 |

### NasRouterController

Proposed permission: `NETWORK_ROUTERS`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/provisioning/nas-routers` | 01, 02, 03, SYSADMIN | view | 02 |

### LiveSessionController

Proposed permission: `nav-network_live-sessions`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/sessions/live` | 01, 02, 03, SYSADMIN | view | 02 |

### SettingsController

Proposed permission: `SYSTEM`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/settings/catalog` | 01, 02, SYSADMIN | view | 02 |
| GET `/settings/items/{key}` | 01, 02, SYSADMIN | view | 02 |
| PUT `/settings/items/{key}` | 01, 02, SYSADMIN | edit | 02 |
| POST `/settings/gateways/{companyCode}/test` | 01, 02, SYSADMIN | create | 02 |

### SubscriberHubController

Proposed permission: `CUSTOMERS`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/subscribers/hub` | 01, 02, 03, SYSADMIN | view | 03 |

### SubscriberTimeController

Proposed permission: `CUSTOMERS`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| GET `/subscriber-time/hotspot-sessions/paused` | 01, 02, 03, SYSADMIN | view | 03 |
| GET `/subscriber-time/hotspot-sessions/{sessionId}` | 01, 02, 03, SYSADMIN | view | 03 |
| POST `/subscriber-time/hotspot-sessions/{sessionId}/add-time` | 01, 02, 03, SYSADMIN | create | 03 |
| POST `/subscriber-time/hotspot-sessions/{sessionId}/pause` | 01, 02, 03, SYSADMIN | create | 03 |
| POST `/subscriber-time/hotspot-sessions/{sessionId}/resume` | 01, 02, 03, SYSADMIN | create | 03 |
| GET `/subscriber-time/pppoe-subscriptions/{subscriptionId}` | 01, 02, 03, SYSADMIN | view | 03 |
| POST `/subscriber-time/pppoe-subscriptions/{subscriptionId}/add-time` | 01, 02, 03, SYSADMIN | create | 03 |
| POST `/subscriber-time/pppoe-subscriptions/{subscriptionId}/pause` | 01, 02, 03, SYSADMIN | create | 03 |
| POST `/subscriber-time/pppoe-subscriptions/{subscriptionId}/resume` | 01, 02, 03, SYSADMIN | create | 03 |

### TicketController

Proposed permission: `CUSTOMERS_TICKETS`

| Action | Allowed today | Needs | Roles that would lose it |
|---|---|---|---|
| POST `/tickets` | any signed-in account | create | 02, 03, 04, 05 |
| GET `/tickets` | any signed-in account | view | 02, 03, 04, 05 |
| GET `/tickets/search` | any signed-in account | view | 02, 03, 04, 05 |
| GET `/tickets/metrics` | any signed-in account | view | 02, 03, 04, 05 |
| GET `/tickets/{id}` | any signed-in account | view | 02, 03, 04, 05 |
| PATCH `/tickets/{id}/assign/{agentId}` | any signed-in account | edit | 02, 03, 04, 05 |
| PATCH `/tickets/{id}/status` | any signed-in account | edit | 02, 03, 04, 05 |
| POST `/tickets/{id}/comments` | any signed-in account | create | 02, 03, 04, 05 |
| GET `/tickets/{id}/comments` | any signed-in account | view | 02, 03, 04, 05 |

### TvPrepaymentController

| Action | Today | Proposal |
|---|---|---|
| POST `/tv/devices/verify` | public | mark `@PublicEndpoint` |
| GET `/tv/devices/nearby` | public | mark `@PublicEndpoint` |
| GET `/tv/packages/eligible` | public | mark `@PublicEndpoint` |
| POST `/tv/payments/initiate` | public | mark `@PublicEndpoint` |
| GET `/tv/payments/{transactionRef}/status` | public | mark `@PublicEndpoint` |
