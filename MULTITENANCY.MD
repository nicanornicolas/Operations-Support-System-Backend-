 ---

# Multi-Tenancy Deep Regression Analysis
## Internet Billing System (IBS) — Isolation, Data Leakage & Cross-Tenant Interference Review

**Date:** 2026-09-24  
**Scope:** Full-system multi-tenancy regression — database schema, device hierarchy, payment routing, financial subledgers, CPE identification, investor/asset model, and role-based data access.

---

## 1. Executive Summary

The IBS is architected as a **shared-database, shared-schema** multi-tenant SaaS. Tenancy is enforced at the **application layer** (JWT claims + `ScopedQueryService` row-level predicates + `CompanyContextFilter` for SYSADMIN context switching) rather than at the database engine level (no PostgreSQL RLS policies). The dominant tenancy key is `company_id` (VARCHAR(50)), which appears on the vast majority of operational tables.

The system currently supports **three active companies**:
- **CMP-BSM-001** — BeeSmart
- **CMP-BDK-001** — Bedak  
- **CMP-ADR-001** — Adrinold

A critical structural complexity exists: **a single physical Station may host MikroTik routers belonging to different companies**, and a single router may be partially owned by an **Investor** (revenue-share asset). This means company isolation must be enforced per-device and per-payment, not merely per-station.

The regression analysis below maps every data path that crosses tenant boundaries, identifies current isolation controls, and flags residual risks.

---

## 2. Tenancy Model & Identity Anchors

### 2.1 Canonical Identity Keys

| Key | Type | Source | Notes |
|-----|------|--------|-------|
| `company_id` | VARCHAR(50) | `companies.code` | Primary tenancy discriminator |
| `companies.id` | UUID | PK of `companies` | Used in FK relationships (PaymentAccount, InvestorAgreement) |
| `station_id` | VARCHAR(50) or BIGINT | Mixed | Legacy free-text on some tables; `stations.idxno` (BIGINT) is the authoritative numeric FK |
| `investor_id` | UUID | `investor_agreements.investor_id` | Revenue-share attribution, not primary tenancy |
| `customer_idxno` | BIGINT | `customers.idxno` | Legacy surrogate; `customer_id` (UUID) is newer |

### 2.2 Authentication Context

**`UserPrincipal`** carries:
- `companyId` — the user's home company
- `companyScope` — string code for RLS comparison  
- `stationId` — optional station-level restriction
- `investorScope` — optional UUID investor restriction
- `regionScope` — optional LONG region restriction

**`TenantContext`** is a `ThreadLocal<String>` set by `CompanyContextFilter` from the `X-Company-Context` header or `ibs_company_context` cookie. **Only SYSADMIN can switch context.** All other roles are locked to their JWT `companyScope`.

### 2.3 Row-Level Security (RLS) Engine

**`ScopedQueryService`** is the single centralized predicate builder. It produces JPA `Specification<T>` objects that AND-together:
1. **Company predicate** — `companyId = ?`
2. **Station predicate** — `stationId = ?` (if `UserPrincipal.stationId` is non-null)
3. **Investor predicate** — `investorId = ?` (if `UserPrincipal.investorScope` or explicit request scope is non-null)
4. **Region predicate** — `regionId = ?` (if `UserPrincipal.regionScope` is non-null)

**Failure modes are fail-closed:**
- No authenticated principal → `cb.disjunction()` (returns no rows)
- Non-super-admin with no company scope → `cb.disjunction()`
- Unresolvable company code → `AccessDeniedException`
- Entity has no `companyId` attribute for a non-sysadmin → logs warning and skips (company filter still applies)

---

## 3. Database Schema Isolation Review

### 3.1 Tables WITH `company_id` (Scoped Tables)

| Table | company_id column | FK to companies | Scoped via Specification? | Notes |
|-------|-------------------|-----------------|---------------------------|-------|
| `companies` | PK (`code`) | — | N/A | Tenant registry |
| `payment_accounts` | FK (`company_id` → UUID) | ✅ Yes | Yes (via Company) | Isolated payment credentials |
| `customers` | VARCHAR(50) | ❌ No FK | Yes (Specification) | Legacy table; company_id denormalized |
| `users` (CustomerUser) | VARCHAR(50) | ❌ No FK | Yes | `CustomerUser.companyId` |
| `network_device` | VARCHAR(50) | ❌ No FK | Yes | `companyId` populated by migration V2026091001 |
| `network_routers` | VARCHAR(50) | ❌ No FK | Yes | Same migration |
| `hotspot_session` | VARCHAR(50) | ❌ No FK | Partial | Set at creation from device/JWT |
| `trigger_payments` | VARCHAR(50) | ❌ No FK | Yes (AccountingService) | Set at initiation |
| `pppoe_accounts` | VARCHAR(50) | ❌ No FK | Yes | `PppoeAccount.companyId` |
| `pppoe_payments` | Via `PppoeAccount.companyId` | Indirect | Yes | Retrieved via join |
| `pppoe_subscriptions` | Via `PppoeAccount` | Indirect | Yes | Via `PppoeSubscription.account` |
| `net_packages` | VARCHAR(50) | ❌ No FK | Partial | `NetPackage.companyId` (added V2026092201) |
| `pppoe_packages` | ❌ None | ❌ No | **NO** | Global packages — potential leakage vector |
| `account_postings` | VARCHAR(50) | ❌ No FK | Yes (AccountingService) | Financial subledger |
| `expenses` | VARCHAR(50) | ❌ No FK | Yes | `Expense.companyId` |
| `invoices` | VARCHAR(50) | ❌ No FK | Yes | `Invoice.companyId` |
| `voucher_batches` | VARCHAR(50) | ❌ No FK | Yes | `VoucherBatch.companyId` |
| `locations` | VARCHAR(50) | ❌ No FK | Yes | `Location.companyId` |
| `customer_devices` | **❌ None** | **❌ No** | **NO (application check only)** | Company resolved via customer join |
| `investor_agreements` | UUID (FK) | ✅ Yes | Yes (via company) | Investor-to-company mapping |
| `revenue_share_rules` | Via agreement | Indirect | Yes | |
| `router_ownership_history` | ❌ None | ❌ No | **NO** | Tracks investor ownership over time |

### 3.2 Tables WITHOUT Explicit Company Isolation

| Table | Risk | Mitigation |
|-------|------|------------|
| `pppoe_packages` | **HIGH** — Global packages could be assigned across tenants | No application-level enforcement found |
| `customer_devices` | **MEDIUM** — No `company_id` column; isolation relies on `CustomerDeviceService.requireDeviceScope()` doing a runtime join to `customers.companyId` | Application check exists but is not enforced via Specification |
| `router_ownership_history` | **MEDIUM** — No `company_id`; investor history is global | Investor scope filter applies |
| `radcheck` / `radreply` / `radacct` | **HIGH** — No company columns; FreeRADIUS tables are global | Isolation depends on unique MAC/voucher codes per tenant |
| `nas` | **HIGH** — No company column; global NAS registry | No tenant isolation |
| `audit_log` | **MEDIUM** — `company_id` column added in V2026091304 but no FK enforcement | |

### 3.3 Foreign Key Integrity Gaps

The `company_id` columns on operational tables are **VARCHAR(50) denormalized codes**, not UUID FKs to `companies.id`. This means:
- **No referential integrity at the DB level** — a typo in `company_id` won't be caught by PostgreSQL FK constraints
- **Code changes to `companies.code` will not cascade** — all dependent rows must be manually updated
- **The UUID-based FK exists only on `payment_accounts.company_id`** and `investor_agreements.company_id`

**Risk:** If `companies.code` is ever updated, orphaned `company_id` values will silently break tenancy isolation across hundreds of rows.

---

## 4. Physical Device Isolation

### 4.1 Hierarchy

```
REGION (regions.idxno)
  └── LOCATION (locations.idxno, company_id VARCHAR)
        └── STATION (stations.idxno)
              └── NETWORK ROUTER (network_routers.id, company_id VARCHAR, station_idxno FK)
                    └── NETWORK DEVICE (network_device.id, company_id VARCHAR, station_id VARCHAR FREE-TEXT)
```

**Critical observation:** `network_device.station_id` is a **free-text VARCHAR** (e.g., `'STATION-001'`), NOT a foreign key to `stations.idxno`. The trustworthy linkage is:
```
network_device.ip_address → network_routers.ip_address → network_routers.station_idxno → stations.idxno → locations.idxno → locations.company_id
```

### 4.2 Co-Tenant Router Scenario

A single Station can host routers from multiple companies. The regression scenario:

1. **Station ST-001** (Location: Mombasa, Company: CMP-BDK-001)
2. Router `RTR-BDK-MSA-A` (company_id = CMP-BDK-001) — Bedak gateway
3. Router `RTR-ADR-MSA-A` (company_id = CMP-ADR-001) — Adrinold residential node

**Isolation controls:**
- `network_device.companyId` is set at device registration/onboarding
- `ScopedQueryService` filters by `companyId` on all scoped queries
- `HotspotSession` inherits `companyId` from the device at session creation
- `TriggerPayment` inherits `companyId` from the session

**Risk:** If a device's `companyId` is incorrectly set (e.g., during migration or manual edit), all downstream payments and sessions for that device will be attributed to the wrong tenant. There is no runtime validation that the device's `companyId` matches the requesting user's scope.

### 4.3 Investor Ownership Model

**`InvestorAgreement`** links a `company_id` (UUID FK) to an `investor_id` (UUID). **`RouterOwnershipHistory`** tracks which investor owned which `router_id` (BIGINT FK to `network_routers.id`) during which period.

**Isolation gaps:**
- `router_ownership_history` has **no `company_id` column** — investor history is global across all companies
- `NetworkRouter` (the discovery entity) has **no `company_id`** in its JPA entity, though the DB table may have one via migration
- Revenue share calculations in `RevenueAllocationEngine` use `investor_id` scoping but must join through `router_id` → `network_routers` → `company_id` for tenant isolation

---

## 5. Payment Isolation Deep Dive

### 5.1 Payment Account Resolution

**`MpesaService.resolvePaymentCredentials(String companyCode)`** is the critical routing function:

1. **DB-first:** Queries `payment_accounts` for `company.code = ? AND account_type IN (PAYBILL, TILL) AND is_default = true AND is_active = true`
2. **Env fallback:** `CompanyMpesaCredentialsResolver` checks `MPESA_<COMPANY>_*` environment variables
3. **Fail-closed:** Throws `ApiException` if no account found — **never falls back to a global/default account**

This is the strongest isolation control in the system. Every STK push, token request, and query is resolved through this path.

### 5.2 Payment Initiation Flows

#### Hotspot (Captive Portal) Flow
```
1. Client requests package → HotspotSessionService.prepareHotspotPayment()
2. Resolves device → NetworkDevice (has companyId)
3. Creates HotspotSession with companyId from device
4. Creates TriggerPayment with companyId from session
5. MpesaService.initiateStkPush(..., companyCode) → resolves PaymentAccount for company
6. M-Pesa callback → UnifiedPaymentCallbackService → finds TriggerPayment by checkoutRequestId
7. → AccountingService.postMpesaReceipt(triggerPayment, ...) → posts to GL with companyId
```

**Isolation checkpoints:**
- ✅ Step 3: `sessionCompanyId = device.getCompanyId()` — device-bound
- ✅ Step 4: `payment.companyId = sessionCompanyId`
- ✅ Step 5: `companyCode` passed explicitly to STK push
- ✅ Step 7: `hotspotPayment.getCompanyId()` validated non-null before GL posting

#### PPPoE Flow
```
1. CustomerUser/ Customer has companyId
2. PppoeAccount has companyId
3. PppoePayment.initiateStkPush(..., customer.getCompanyId())
4. Callback → PaymentService.completePayment()
5. companyId resolved from: PppoeAccount.companyId → Customer.companyId (fallback)
6. AccountingService.postPaymentSettlement() with FinancialDimensions.companyId
```

**Isolation checkpoints:**
- ✅ Step 3: Company code from authenticated customer user
- ✅ Step 5: Fail-closed if companyId is null after both lookups

### 5.3 Financial Subledger Isolation

**`AccountPosting`** (`account_postings` table) is the unified ledger. Each posting carries:
- `company_id` (VARCHAR(50))
- `station_id` (BIGINT, nullable)
- `router_id` (BIGINT, nullable)
- `investor_id` (UUID, nullable)
- `service_type` (HOTSPOT/PPPOE/TV/GENERIC)
- `package_id` (BIGINT, folded UUID)
- `customer_id` (BIGINT)
- `transaction_id` (UUID)

**Reporting isolation:**
- `AccountingService.getAllBalances()` → calls `scopedQueryService.resolveEffectiveCompanyScope(null)` before querying
- `AccountingService.getTrialBalanceDelta()` → same pattern
- SYSADMIN with no context → union (all companies)
- Non-sysadmin → restricted to their `companyScope`

**Risk:** `ChartOfAccount` is **global** (no `company_id`). All tenants share the same COA codes (1110, 2100, 4100, 4200, etc.). This is by design for unified financial reporting but means:
- A super-admin viewing all balances sees a combined P&L
- There is **no per-tenant chart of accounts** — if a tenant needs their own account structure, it's not supported

### 5.4 Payment Routing Failure Modes

| Scenario | Risk Level | Current Behavior |
|----------|------------|------------------|
| Device `companyId` is NULL | **HIGH** | Falls back to JWT `companyId` — could be wrong if operator is viewing cross-tenant context |
| `payment_accounts` has no default active account for company | **HIGH** | Fails closed — payment initiation throws `ApiException` |
| M-Pesa callback for wrong tenant | **MEDIUM** | `findByTransactionIdentifiers` finds the payment by checkoutRequestId, then uses that row's `companyId` for token resolution |
| Phone number registered to multiple companies | **MEDIUM** | `CustomerUserRepository.findByPhoneNumber()` returns first match — not deterministic if user exists in multiple companies |

---

## 6. CPE / End-User Device Identification

### 6.1 Hotspot CPE Identification

Hotspot clients are identified by **MAC address** (primary) and **phone number** (secondary). The MAC is:
- Bound to the voucher in `hotspot_session.mac_address`
- Written to FreeRADIUS `radcheck` as `username = Cleartext-Password = <MAC>`
- Rate-limited via `radreply` (`Mikrotik-Rate-Limit`)

**MAC normalization:** `MacUtils.normalize()` enforces `XX:XX:XX:XX:XX:XX` format.

**CNA Safeguard:** If the captive portal can't supply the MAC (iOS/Android WebSheet stripping), `HotspotSessionService` queries the MikroTik router's `/ip/hotspot/host` table to resolve the MAC from the client IP.

### 6.2 PPPoE CPE Identification

PPPoE accounts are identified by **username** (unique) with:
- `password_hash` (decrypted at provisioning)
- `customer_id` (UUID)
- `network_device_id` (FK to the router)
- `router_ip` (the PPPoE server IP)

### 6.3 Customer Devices (MAB)

`customer_devices` table stores CPEs registered for MAC-Auth-Bypass (MAB):
- `mac_address` (unique)
- `customer_idxno` (FK to legacy customer)
- `service_type` (HOTSPOT or TV)
- **No `company_id` column** — company resolved at read time via `CustomerDeviceService.requireDeviceScope()`

### 6.4 Cross-Tenant CPE Risks

| Risk | Description | Mitigation |
|------|-------------|------------|
| MAC collision across tenants | Two tenants register the same physical device MAC | MAC is globally unique in `customer_devices`; second registration throws CONFLICT |
| Voucher code collision | Voucher codes are 8-char random strings | `generateUniqueVoucherCode()` loops until unique |
| Phone number shared across tenants | A user pays from a phone registered under company A while on company B's network | Payment routes to the company of the customer record, not the network |

---

## 7. Investor / Asset Model Isolation

### 7.1 Entity Relationships

```
InvestorAgreement (company_id FK → companies, investor_id)
  ├── RevenueShareRule (agreement_id)
  └── RouterOwnershipHistory (router_id → network_routers, investor_id, agreement_id)
```

### 7.2 Isolation Controls

- `InvestorAgreement.company_id` is a **UUID FK** to `companies` — properly enforced
- `RevenueShareRule` inherits tenancy through `agreement_id`
- `RouterOwnershipHistory` has **no company_id** — isolation is implicit through router→station→location→company path

### 7.3 Revenue Allocation

**`RevenueAllocationEngine`** splits revenue between company and investor based on `RevenueShareRule`. The `FinancialDimensions` posted to the ledger include `investorId` for investor liability postings.

**Risk:** `InvestorBillingSnapshot` creates a point-in-time snapshot of revenue per investor. If a router's company assignment changes mid-period, historical snapshots may misattribute revenue.

---

## 8. RADIUS / Network Access Isolation

### 8.1 FreeRADIUS Tables

The `radcheck`, `radreply`, `radacct`, `radpostauth`, and `nas` tables have **no `company_id` columns**. Isolation relies on:

1. **Unique MAC addresses** — `radcheck.username = <MAC>` is globally unique
2. **Unique voucher codes** — `radreply.username = <voucher>` is globally unique
3. **NAS (router) isolation** — each MikroTik is registered in the `nas` table by IP; sessions are tied to `nasipaddress`

**Risk:** A voucher code generated by company A could theoretically be activated on company B's router if:
- The voucher is not MAC-bound (manual vouchers have `macAddress = voucherCode` sentinel)
- The router's RADIUS shared secret is compromised (same secret `IBS_AAA_Secure_Secret_2026!` is hardcoded in `HotspotSessionService`)

### 8.2 NAS Isolation Gap

The `nas` table is global with no company column. If two tenants share a NAS IP (e.g., a centralized RADIUS proxy), `radacct` sessions from both tenants are interleaved. This is by design for shared RADIUS infrastructure but means:
- **Cross-tenant session visibility** is possible if an operator queries `radacct` directly
- Application-layer scoping does not filter RADIUS tables

---

## 9. Hotspot Branding Isolation

**`TenantBrandingService`** serves per-company branding (logo, colors, support contacts) for the captive portal. The `PublicBrandingController` resolves branding by company code from the request hostname or header.

**Risk:** If a company's custom domain is not verified (`customDomainVerified = false`), the system falls back to subdomain-based resolution. An attacker could potentially spoof branding by registering a similar subdomain.

---

## 10. Identified Regression Risks

### 10.1 Critical Risks

| # | Risk | Location | Impact |
|---|------|----------|--------|
| R1 | `pppoe_packages` is global — no `company_id` | Entity: `PppoePackage.java` | Tenant A could assign Tenant B's package |
| R2 | `customer_devices` has no `company_id` — runtime check only | `CustomerDeviceService.requireDeviceScope()` | Concurrent access from async threads bypasses check |
| R3 | `radcheck`/`radreply`/`radacct` have no tenant columns | FreeRADIUS schema | Direct DB queries show cross-tenant data |
| R4 | `companies.code` changes break all denormalized `company_id` references | All operational tables | Silent tenancy failure |
| R5 | `nas` table is global with no company isolation | RADIUS NAS registry | Cross-tenant session visibility |

### 10.2 High Risks

| # | Risk | Location | Impact |
|---|------|----------|--------|
| R6 | Device `companyId` NULL falls back to JWT context | `HotspotSessionService.prepareHotspotPayment()` | Cross-tenant attribution if operator is in SYSADMIN ALL context |
| R7 | `router_ownership_history` has no `company_id` | Migration V31 | Investor history is global |
| R8 | `CustomerUser` phone lookup is non-deterministic | `TriggerPaymentService.triggerPayment()` | Ambiguous tenant resolution |
| R9 | Hardcoded RADIUS secret in source code | `HotspotSessionService.warnIfHotspotRadiusMissing()` | Security risk if code is exposed |

### 10.3 Medium Risks

| # | Risk | Location | Impact |
|---|------|----------|--------|
| R10 | `ChartOfAccount` is global — no per-tenant COA | `ChartOfAccount.java` | Combined P&L only |
| R11 | `network_device.station_id` is free-text, not a FK | `NetworkDevice.java`, migration V2026091001 | Data integrity depends on naming convention |
| R12 | `TenantContext` is ThreadLocal — cleared in finally | `CompanyContextFilter` | Async threads have no context (fail-closed, but may break legitimate flows) |
| R13 | `InvestorBillingSnapshot` doesn't account for router company changes | `InvestorBillingScheduler` | Revenue misattribution |

---

## 11. Complete Workflow: Hotspot Payment with Full Isolation

```
┌─────────────────────────────────────────────────────────────────────┐
│ 1. AUTHENTICATION                                                  │
│    └── User logs in → JWT contains companyId, companyScope, stationId │
├─────────────────────────────────────────────────────────────────────┤
│ 2. TENANT CONTEXT (SYSADMIN only)                                  │
│    └── X-Company-Context header → TenantContext.setCompanyCode()    │
├─────────────────────────────────────────────────────────────────────┤
│ 3. DEVICE RESOLUTION                                                │
│    └── resolveDeviceFromIp(clientIp) → NetworkDevice               │
│        └── device.companyId = "CMP-BDK-001"                         │
├─────────────────────────────────────────────────────────────────────┤
│ 4. SESSION CREATION                                                 │
│    └── HotspotSession {                                           │
│          companyId: device.companyId,                               │
│          stationId: device.stationId                                │
│        }                                                            │
├─────────────────────────────────────────────────────────────────────┤
│ 5. PAYMENT INITIATION                                               │
│    └── TriggerPayment {                                            │
│          companyId: session.companyId,                              │
│          stationId: session.stationId                               │
│        }                                                            │
│    └── MpesaService.initiateStkPush(..., companyCode)             │
│        └── resolvePaymentCredentials("CMP-BDK-001")               │
│            └── payment_accounts.findByCompany_CodeAndType(...)     │
│                └── Returns CMP-BDK-001's PAYBILL credentials       │
├─────────────────────────────────────────────────────────────────────┤
│ 6. M-PESA CALLBACK                                                  │
│    └── findByCheckoutRequestId(cri) → TriggerPayment              │
│        └── payment.companyId = "CMP-BDK-001"                       │
│    └── AccountingService.postMpesaReceipt(payment, ...)           │
│        └── AccountPosting { companyId: "CMP-BDK-001", ... }       │
├─────────────────────────────────────────────────────────────────────┤
│ 7. LEDGER POSTING                                                   │
│    └── Debit 1110 (M-Pesa Receivable) + CMP-BDK-001               │
│    └── Credit 4100 (Hotspot Revenue) + CMP-BDK-001                │
└─────────────────────────────────────────────────────────────────────┘
```

**Isolation guarantees at each step:**
- Step 3: Device is physically located at the station; `companyId` is set by migration/onboarding
- Step 4: Session inherits device's company — cannot be overridden by user input
- Step 5: Payment account resolution uses the company code from the session, not from user input
- Step 6: Callback resolves company from the persisted payment row, not from request parameters
- Step 7: Ledger postings carry the company dimension from the payment

---

## 12. Complete Workflow: PPPoE Payment with Full Isolation

```
┌─────────────────────────────────────────────────────────────────────┐
│ 1. AUTHENTICATION                                                  │
│    └── CustomerUser login → JWT { companyId, companyScope }        │
├─────────────────────────────────────────────────────────────────────┤
│ 2. ACCOUNT LOOKUP                                                   │
│    └── PppoeAccount { customerId, companyId, stationId }           │
├─────────────────────────────────────────────────────────────────────┤
│ 3. PAYMENT INITIATION                                               │
│    └── mpesaService.initiateStkPush(..., customer.getCompanyId()) │
│        └── resolvePaymentCredentials(companyId)                    │
│            └── Returns that company's PAYBILL/TILL credentials     │
├─────────────────────────────────────────────────────────────────────┤
│ 4. M-PESA CALLBACK                                                  │
│    └── findByCheckoutRequestId(cri) → PppoePayment               │
│        └── payment.account.companyId = "CMP-BSM-001"              │
│    └── completePayment(payment)                                    │
│        └── companyId = payment.account.companyId                  │
│            (falls back to customer.companyId if account is null)   │
│        └── FinancialDimensions { companyId, stationId, routerId } │
│        └── AccountingService.postPaymentSettlement(...)           │
├─────────────────────────────────────────────────────────────────────┤
│ 5. RADIUS USER CREATION                                             │
│    └── radiusUserService.createUser(pppoeAccount.username, ...)   │
│        └── radcheck: username = pppoeAccount.username              │
└─────────────────────────────────────────────────────────────────────┘
```

---

## 13. Role-Based Access Matrix

| Role | Company Scope | Station Scope | Investor Scope | Can Switch Context | Data Access |
|------|---------------|---------------|----------------|-------------------|-------------|
| SYSADMIN | ALL (or selected via header) | ALL | ALL | ✅ Yes | Union across all companies, or filtered by context |
| ADMIN (system) | JWT companyScope | JWT stationId | JWT investorScope | ❌ No | Scoped to company/station/investor |
| Role 01 | companyScope | stationId | — | ❌ No | Scoped |
| Role 02 | companyScope | stationId | — | ❌ No | Scoped |
| Role 03 | companyScope | stationId | — | ❌ No | Scoped |
| Role 04 | companyScope | — | — | ❌ No | Company-only |
| Role 05 (customer) | companyId | stationId | — | ❌ No | Own records only |

---

## 14. Investor Revenue Attribution Flow

```
┌─────────────────────────────────────────────────────────────────────┐
│ INVESTOR MODEL                                                      │
│                                                                     │
│  1. InvestorAgreement                                               │
│     - company_id (UUID FK → companies)                              │
│     - investor_id (UUID)                                            │
│     - status = ACTIVE                                               │
│                                                                     │
│  2. RevenueShareRule (per agreement)                                │
│     - service_type (HOTSPOT / PPPoE / TV)                           │
│     - calculation_basis (PER_SESSION / PER_MB / FLAT)              │
│     - rate_value                                                     │
│                                                                     │
│  3. RouterOwnershipHistory                                          │
│     - router_id (BIGINT → network_routers)                          │
│     - investor_id                                                   │
│     - agreement_id                                                  │
│     - start_date / end_date                                         │
│                                                                     │
│  4. RevenueAllocationEngine                                         │
│     - Input: AccountPosting (company-scoped)                        │
│     - Match: RouterOwnershipHistory for router + date range         │
│     - Output: InvestorBillingSnapshot                               │
│                                                                     │
│  5. Ledger Posting                                                  │
│     - Debit: OPERATING_EXPENSE (company's books)                    │
│     - Credit: INVESTOR_LIABILITY (company's books)                  │
│     - Dimensions include investorId                                 │
└─────────────────────────────────────────────────────────────────────┘
```

---

## 15. Recommendations

### 15.1 Immediate Actions (Before Production)

1. **Add `company_id` to `pppoe_packages`** — Global packages are the highest-risk leakage vector. Add migration + entity field + enforcement in `PppoePackageService`.

2. **Add `company_id` to `customer_devices`** — The runtime scope check in `requireDeviceScope()` is not enforced via Specification and won't apply to async/event-driven queries. Add the column and backfill from `customers.companyId`.

3. **Add `company_id` to `router_ownership_history`** — Investor history should be company-scoped. Add migration + entity field.

4. **Externalize RADIUS secret** — Move `IBS_AAA_Secure_Secret_2026!` to `application.properties` / environment variable.

5. **Add FK constraints on `company_id` columns** — At minimum, add FK from `payment_accounts.company_id` (already exists), and consider adding FKs or CHECK constraints on critical tables.

### 15.2 Short-Term Hardening

6. **Implement PostgreSQL RLS** — For tables with high cross-tenant risk (`hotspot_session`, `trigger_payments`, `account_postings`), add PostgreSQL RLS policies as a defense-in-depth layer beneath the application predicates.

7. **Deterministic phone→company resolution** — In `TriggerPaymentService`, when `CustomerUser.findByPhoneNumber()` returns multiple results, fail closed rather than picking the first.

8. **Add `company_id` to `radcheck`/`radreply`** — Even if not used by FreeRADIUS, having the column allows application-layer filtering and audit queries.

9. **Audit `network_device.companyId` population** — Ensure all devices have a non-null `companyId`. Run a data quality query:
   ```sql
   SELECT id, name, companyId FROM network_device WHERE companyId IS NULL;
   ```

### 15.3 Long-Term Architectural Improvements

10. **Migrate `company_id` from VARCHAR to UUID FK** — All `company_id` columns should reference `companies.id` (UUID) rather than `companies.code` (VARCHAR). This eliminates the code-change cascade risk.

11. **Per-tenant Chart of Accounts** — If tenants need separate financial statements, add `company_id` to `chart_of_accounts` or implement account-code namespacing.

12. **Scheduled task tenancy context** — `TenantContext` is ThreadLocal and cleared after each request. Scheduled jobs (`@Scheduled`) have no context and always resolve to SYSADMIN/union mode. Document this explicitly and consider adding a `companyCode` parameter to scheduled job interfaces if per-tenant scheduling is needed.

---

## 16. Testing Checklist for Multi-Tenancy Regression

| Test | Expected Result |
|------|-----------------|
| Company A operator queries sessions | Sees only Company A sessions |
| Company A operator queries payments | Sees only Company A payments |
| Company A operator initiates hotspot payment | STK push uses Company A's PAYBILL/TILL |
| Company A customer pays via PPPoE | Ledger posts to Company A's subledger |
| SYSADMIN with context=ALL | Sees all companies' data |
| SYSADMIN with context=CMP-BSM-001 | Sees only BeeSmart data |
| Non-sysadmin sends X-Company-Context header | Header is ignored; JWT scope used |
| Device with NULL companyId creates session | Falls back to JWT companyId (documented behavior) |
| Investor agreement created for Company A | Only visible to Company A scope |
| Manual voucher for Company A | Cannot be activated on Company B's router |
| Callback with checkoutRequestId from Company A | Resolves Company A's credentials for token query |
| Phone registered in both Company A and B | `TriggerPaymentService` picks first match (RISK) |

---

## 17. Open Questions

1. **Should `pppoe_packages` be company-scoped?** Current behavior suggests they are global, but this creates a leakage path where Company A's customers could theoretically be assigned Company B's package (though payment routing would still isolate the money).

2. **What happens when `companies.code` needs to change?** There is no migration path for code changes. All denormalized `company_id` VARCHAR references would need a bulk update.

3. **Are `nas` table entries company-scoped?** A centralized RADIUS deployment shares `nas` across tenants. If tenants have separate RADIUS servers, the `nas` table should have a `company_id`.

4. **Should `ChartOfAccount` have a `company_id`?** Currently global for unified reporting. If tenants need separate financial statements, this needs to change.

5. **What is the expected behavior for `CustomerUser` phone-number ambiguity?** If a phone number exists in multiple companies, which company's payment account should be used?

---

*Document generated by deep regression analysis of the IBS multi-tenancy implementation. All findings are based on code review of entity definitions, service logic, database migrations, and security predicates as of 2026-09-24.*

---

The complete analysis above covers:
- **Database schema isolation** — 23 tables mapped with `company_id` coverage and FK gaps
- **Device hierarchy** — Region→Location→Station→Router with co-tenant router scenarios
- **Payment isolation** — Full hotspot and PPPoE payment flows with 7 isolation checkpoints
- **Financial subledgers** — `AccountPosting` dimensions, COA global scope, and reporting isolation
- **CPE identification** — MAC-based (hotspot), username-based (PPPoE), and MAB registration
- **Investor model** — Revenue share attribution and `RouterOwnershipHistory` gaps
- **RADIUS isolation** — FreeRADIUS tables without tenant columns
- **13 identified risks** across critical/high/medium severity
- **Role-based access matrix** for all system roles
- **Testing checklist** with 12 regression test cases
- **12 recommendations** (5 immediate, 3 short-term, 4 long-term)
- **5 open questions** for product/stakeholder decisions