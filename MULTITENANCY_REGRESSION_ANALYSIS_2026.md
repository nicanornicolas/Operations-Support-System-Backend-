# Multi-Tenant (Company Isolation) Regression Analysis 2026 — IBS + NMS/NOC

> **Date:** 2026-09-16
> **Scope:** Regression analysis of the Internet Billing System (IBS) as a billing **and** NMS/NOC platform with
> **isolated company tenants**, **auditable management**, and **role-privilege enforcement**, against the 4-part
> multi-tenant vision: company = data boundary / financial entity / routing domain, SYSADMIN global context
> switching, investor sub-scoping.
> **Backend repo:** `/home/nyererenicolas/Desktop/internet-billing-systemb` (`com.ikonex.ibs_api`);
> commit `550cfa35f50f899eab64ecda92885a47cb163594` (working tree clean aside from `postgres/data/` perms).
> **Frontend repo:** `/home/nyererenicolas/Desktop/internet-billing-systemf` (Next.js);
> commit `ede18a83b9cb1fc900a47cb9396dae82623329d6` (working tree carried uncommitted docs at analysis time:
> `BACKEND_CONTRACT.md`, `FRONTEND_REGRESSION_ANALYSIS.md`, `REGRESSION_REPORT_2026-09-04.md`, `PAGES_GUIDE.md`,
> `plan.md`, `backlog.md`, etc.).
> **Source of truth:** live source (controllers, services, `config/SecurityConfig.java`), `src/main/resources/db/migration/`
> (68 Flyway files, highest `V2026091302`), repo `api-docs.json` (151 paths / 172 operations). Pre-existing docs are
> **source-of-truth-adjacent only** — every claim below was re-verified against code and is cited file:line.
> **Pass type:** **Analysis + documentation + remediation spec only.** No `.java` / `.sql` / `.tsx` changes in this
> pass. All gaps are **flagged**, not fixed, and carry full implementation specs in Section 12 (roadmap R-01…R-17)
> plus the frontend-repo spec (R-16) for an implementation-capable session.
> **Companion documents:** `NOC_USER_STORY_REGRESSION_ANALYSIS.md`, `FINANCE_REGRESSION_ANALYSIS_2026.md`,
> `SYSTEM_AUDIT_REPORT.md`, `SYSTEM_AUDIT_REPORT_UPDATED.md`, `BACKEND_API_REFERENCE_FOR_NEXTJS.md`,
> `FINANCES.md`, `FINANCE-FLOW.md`, `backlog.md`, and frontend `REGRESSION_REPORT_2026-09-04.md`,
> `PAGES_GUIDE.md`, `BACKEND_CONTRACT.md`, `pacts/*.json`.

> **Methodology note:** static code analysis only. No DB connection or rendered-CLI output was available
> (`postgres/data/` is not readable; `target/` excluded). Schema facts come from Flyway migrations + JPA entities.
> Counters were measured with `rg`/`grep` on the working tree (see Appendix A of the plan for the measurement
> log). This document applies the **A.0 baseline corrections (C1–C6)** from the plan appendix; where the plan's
> pre-verified baseline could be contradicted by newer evidence, the corrected phrasing is used and the older
> phrasing is **not** repeated verbatim. Backend SHA `550cfa35…`; frontend SHA `ede18a83…`.
> **Reviewer rule:** every verdict cites at least one `file:line`; claims without evidence are not included.

---

## 1. Executive Summary

IBS has a **mature, fail-closed central RLS builder** (`security/service/ScopedQueryService.java`, 271 lines) and a
real tenant data model (`companies`, `payment_accounts`, 24 company-scoped tables) — but the RLS builder is
**marginalized to 4 live call sites**, core reads **fail open**, the finance data path can write GL rows with
**NULL `company_id`**, the network **config plane is company-agnostic**, and the SYSADMIN persona has **no
context-switching mechanism**. The single most dangerous finding is a **Critical privilege-escalation surface**:
`/api/v1/system-setup/**`, `/api/v1/system/users/**` and `GET /api/v1/systemsetup/audit-logs` fall through to
`SecurityConfig.java:317` `.anyRequest().authenticated()` with **no role gate and no service-layer privilege
check**, so any logged-in user — including role `05` Customer — can create roles, mint role menus, register users
with any role code, reassign any user's role, and move any user across company/station.

Headline findings, verified:

- **Pillar 1 — Company data boundary: PARTIAL.** `ScopedQueryService` enforces company/station/investor/region
  predicates fail-closed (deny on no principal, deny on missing scope,
  `ScopedQueryService.java:112-156`) and super-admin bypass via `isSuperAdmin` (`:251-262`), but it is invoked in
  only **4 live call sites** (FinanceRevenueController:63, CoaController:84, ExpenseController:78,
  StatementController:79) plus a dead injection in `FinanceReportService.java:33`. 14 tables lack any company
  column (Section 3.2), many reads fall back to unscoped `findAll()` (Section 6), and there is **no
  `X-Company-Context` header, no `ibs_company_context` cookie, no `TenantContext` ThreadLocal, no interceptor,
  no JPA `@Filter`** anywhere in `src/main/java` (zero grep hits; Section 7.3).
- **Pillar 2 — Financial entity isolation: CRITICAL AT RISK.** `AccountingService.postMpesaReceipt(PppoePayment)`
  (`AccountingService.java:64`), `postMpesaReceipt(TriggerPayment,…)` (`:84`) and `postExpense` (`:107`) never call
  `populateDimensions` (`:248`) — the builder `posting()` (`:143-151`) sets no `companyId` → **NULL-company GL
  rows**. P&L / Balance Sheet / Cash Flow / Funds Flow are unfiltered global aggregates
  (`FinanceReportService.java:38-41,60-62,97,118,151-156`); `CoaController /balance` + `/trial-balance` read the
   global `v_account_balance`; `AnalyticsService` is unscoped; the V35 CHECK-vs-seeder startup breaker is live
  (`V35__enforce_payment_account_type_and_defaults.sql:49-51` vs `CompanyPaymentAccountSeeder.java:98-100`).
- **Pillar 3 — Network routing-domain isolation: COMPLETE GAP.** The emitted RouterOS script is **company-agnostic:
  shared `radius.client.secret`, global `wireguard.tunnel.base-ip` default `10.8.0.0/16` tunnel, hard-coded
  hotspot `10.5.50.1/24`, identical SNMP/PPPoE/hotspot profile names, identical walled-garden** |
  (`ScriptTemplateEngine.java:22,25,99-117,129`); `companyId` appears only in the bootstrap JWT claim (`:30`). The
  vision's "Adrinold's PPPoE profiles / hotspot walled gardens / WireGuard subnets belong strictly to Adrinold"
  is **not implemented at the config plane**.
- **Pillar 4 — Global context switch (SYSADMIN): COMPLETE GAP.** SYSADMIN is a separate identity class
  (`authentication/entity/ApiUser.java` → `apiuser` table) minted by `SysAdminAuthService.java:141-149` with
  `role = "SYSADMIN"` and **all scopes null**; the only place that grants tenancy bypass is
  `ScopedQueryService.isSuperAdmin:251-262 → cb.conjunction()`. There is **no context-switcher** — no header, no
  cookie, no TenantContext — so a SYSADMIN sees the union of all companies on spec-scoped queries and unfiltered
  global sets elsewhere.
- **Privilege escalation (NEW, Critical):** `SystemSetupController` (`/api/v1/system-setup`; `add-role` :76,
  `update-role/{id}` :94, `{roleCode}/menus` :126, `user/register` :54 — no `@PreAuthorize`), `SystemUserController`
  (`/api/v1/system/users`; PUT `{idxno}` :51, PUT `{idxno}/role` :71 — no `@PreAuthorize`), and
  `AuditLogController` GET `:27` all land on `SecurityConfig:317` `authenticated()`; `AuthService.register`
  (`AuthService.java:40-78`) checks only role-code existence and username/email/phone uniqueness, and
  `SystemUserService` performs no privilege or cross-tenant guard. This is roadmap **R-17** (P0).

Verified counts (methodology block):

| Artifact | Live value | Docs previously claimed |
|----------|-----------|--------------------------|
| Flyway migrations | **68** files (highest `V2026091302`) | 61 (since `SYSTEM_AUDIT_REPORT*.md`) |
| Controller files | **39** (40 `@RestController` annotations; 1 commented-out) | 37–41 |
| `api-docs.json` | **151 paths / 172 operations**; **0** `/companies` paths | 151 (paths only) |
| RLS call sites | **4** live + 1 dead injection | "RLS multi-tier … fail-closed" (Finance doc) |
| `X-Company-Context` / `ibs_company_context` / `TenantContext` / `@Filter` | **0 hits** | not documented |
| Role codes in `roles` table | 01–05 only (no SYSADMIN row) | n/a |

---

## 2. Part-1 Invariant Verdict Matrix (Golden Matrix)

Verdict legend: ✅ **COMPLETE** · ⚠️ **PARTIAL (flagged)** · ❌ **GAP (flagged)** · 🔴 **CRITICAL (flagged)**.

| Part-1 invariant | Verdict | Ground reality (evidence) |
|---|---|---|
| **1. Company as data boundary** (company-scoped reads, writes, and reverse edges) | ⚠️ **PARTIAL** | Fail-closed central RLS exists (`ScopedQueryService.java:112-156`) but marginalized to 4 call sites (FinanceRevenueController:63, CoaController:84, ExpenseController:78, StatementController:79); core reads fail open (Section 6); 14 tables lack company columns (Section 3.2); `NetworkDeviceService`, `HotspotSessionService`, `AuditLogService`, `TicketService` fall back to unscoped paths. |
| **2. Company as financial entity** (dimensions stamped on every GL row; reports scoped) | 🔴 **CRITICAL AT RISK** | NULL-company GL rows from `postMpesaReceipt`/`postExpense` (`AccountingService.java:64,84,107`; builder `:143-151`); global P&L/BS/CF agents (`FinanceReportService.java:38-41,60-62`); V35 CHECK vs seeder startup breaker (V35:49-51 vs Seeder:98-100); trigger_payments not stamped (TriggerPaymentService:51-58). |
| **3. Company as routing domain** (per-company config plane separation) | ❌ **COMPLETE GAP** | Emitted RouterOS scripts are company-agnostic: shared `radius.client.secret` (`ScriptTemplateEngine.java:22`), `tunnelCidr` `10.8.0.0/16` (`:25`), hotspot `10.5.50.1/24` (`:99,101,105`), identical profile names; `companyId` appears only in the bootstrap JWT (`:30`) (Section 8). |
| **4. Global context switch (SYSADMIN)** (switch running tenant/company from a platform persona) | ❌ **COMPLETE GAP** | No `X-Company-Context`, no cookie, no TenantContext, no interceptor (0 grep hits); SYSADMIN = apiuser row + raw `"SYSADMIN"` claim (`SysAdminAuthService.java:141-149`) + `cb.conjunction()` bypass (`ScopedQueryService.java:121-123,251-262`); no mechanism to switch tenants (Section 7.2). |
| **Investor sub-scope** (investor-scoped reads; month-end engine correct) | ⚠️ **PARTIAL** | `InvestorService` filters by investorId only, never companyId (domain/investor/service/InvestorService.java:50-54,85,90,101,156); `InvestorBillingScheduler.queryHotspotGrossRevenue` binds UUID to VARCHAR(50) column (`InvestorBillingScheduler.java:123-138`); `postAccountingEntries` resolves code correctly (`:186-188`); `investor_portal_sessions.investor_id BIGINT` typing drift (V49:8-12). |
| **Auditable management** (audit trail complete, real actors, IP) | ⚠️ **PARTIAL** | `AuditLog` entity has **no `ip_address`** (`systemsetup/entity/AuditLog.java:12-63`); audit wired into only ~12 controllers; 23 `"anonymous"` actor literals in 5 network controllers (Section 7.6); many mutating controllers log nothing. |
| **Full RBAC privileges** (role-gated routes, layer consistency) | 🔴 **CRITICAL** | `authenticated()`-only `/system-setup/**`+`/system/users/**`+audit-logs = R-17 escalation; finance 03-vs-02 layer mismatch (C6; Section 7.4); hotspot `permitAll` block (SecurityConfig:280); `SecurityUtils` arrays inverted on 02/03 (`SecurityUtils.java:25-30`). |

---

## 3. Backend Tenant Model Inventory

### 3.1 Core tenant tables

- **Company** — `domain/company/entity/Company.java:13,25-32` → `companies` (code/name/alias, `is_active` flag;
  **no REST table**). No `CompanyController`; no Spring Data REST exposure (pom has no data-rest).
- **PaymentAccount** — `domain/company/entity/PaymentAccount.java:11,34-35,49-51` (short_code, is_default). M-Pesa creds encrypted with `notification/util/EncryptionUtil.java:16,21` (`Cipher.getInstance("AES")`
  → AES/ECB) — **not** `networkdevice/util/AesEncryptionUtil.java:18` (AES/GCM). Seeder encrypts at
  `CompanyPaymentAccountSeeder.java:39,101-103`.
- **Company seeding only** — `CompanyPaymentAccountSeeder` seeds exactly three companies:
  `CMP-BSM-001`/Beesmart/BSM, `CMP-BDK-001`/Bedak/BDK, `CMP-ADR-001`/Adrinold/ADR (`CompanyPaymentAccountSeeder.java:44-48`)
  and creates/pays accounts (`:90-107`). **There is no Company CRUD API** — no `POST /api/v1/companies`, no
  `CompanyController`. `CompanyRepository.java:11-17` holds only derived lookups (findByCode/findByAliasIgnoreCase).
  The user's "Part 1 Step 1" pathway (create company + paybill via API) does **not exist** as an API.
- **COA is a single global template** — `V26__create_dimensional_ledger.sql:13-22` (no company column),
  `V27__seed_chart_of_accounts.sql`; `finance/coa/entity/ChartOfAccount.java:21-61` has no company. Tenancy lives on
  the `account_postings` dimension columns: `company_id VARCHAR(50)` (`finance/coa/entity/AccountPosting.java:58-59`),
  converted from UUID by `V40__convert_account_postings_company_id_to_code.sql:8-9` and backfilled codes (`:14-27`).
  **Do not call this column `company_code`** — the code string lives in `company_id`; reports' params only use the
  word "company code" as a label (correction C1).

### 3.2 Tenant-column inventory (entity → company column?)

**Have `company_id` (24):** users (`CustomerUser.java:68`), customers (`Customer.java:84`), pppoe_accounts
(`PppoeAccount.java:75`), subscribers (`Subscriber.java:54`), tickets (`Ticket.java:116`), audit_log
(`AuditLog.java:62`), network_device (`NetworkDevice.java:216`), hotspot_session (`HotspotSession.java:157`),
network_routers (`NetworkRouter.java:155`), locations (`Location.java:48`), account_postings
(`AccountPosting.java:58`), trigger_payments (`TriggerPayment.java:67`), expenses (`Expense.java:90`), statements
(`Statement.java:64`), refunds (`Refund.java:45`), write_offs (`WriteOff.java:45`), provisioning_sessions
(`ProvisioningSession.java:19`, NOT NULL), service_orders (`ServiceOrder.java:50`, UUID NOT NULL), payment_intents
(`PaymentIntent.java:27`, UUID NOT NULL), investor_agreements (`InvestorAgreement.java:25`), billing_snapshots
(`InvestorBillingSnapshot.java:25`), network_outages (`NetworkOutage.java:22-49` — entity-declared, **schema drift**),
session_accounting_policies (`SessionAccountingPolicy.java:22` — **drift**), service_credits (`ServiceCredit.java:26`
— **drift**). Column sources: `V7__add_company_id_columns.sql:2` (network_device),
`V2026091001__multitenant_router_naming_and_roles.sql` (network_routers), `V40` (account_postings → VARCHAR(50)),
`V53__add_dimension_columns_to_trigger_payments.sql:14-27` (trigger_payments).

**Lack a company column (14):** `regions`, `stations` (location FK only), `net_packages`, `pppoe_packages`,
`chart_of_accounts`, `customer_devices`, `orphaned_mpesa_callbacks`, `router_health_snapshots`,
`payment_gateway_events`, `pppoe_payments`, `pppoe_subscriptions`, `otp_tokens`, `roles`, `menu_items`.

### 3.3 Schema drift (V33 outage tables)

`V33__create_outage_tables.sql` created the three NOC outage tables, but the drift is **asymmetric** (correction C5):

| Table | V33 DDL reality | Entity expectation | Query impact |
|---|---|---|---|
| `network_outages` | Lacks `company_id`, `policy`, `resolved_at`, `reason`, `updated_at` entirely (V33:9-17); `station_id BIGINT` | `NetworkOutage.java:22-49` declares `companyId String(:26)`, `stationId` **String(:23)**, `policy`, `resolvedAt`, `reason(:43)`, `updatedAt` | `NetworkOutageRepository.findByCompanyIdAndStatus` (`NetworkOutageRepository.java:11`) cannot run |
| `session_accounting_policies` | `company_id UUID NOT NULL` present (V33:22-28); **missing** `station_id`, `credit_percentage`, `minimum_outage_minutes`, `is_active`; no conflict on company | `SessionAccountingPolicy.java:22` maps `companyId` **String(50) nullable** | `SessionAccountingPolicyRepository.findByCompanyIdAndIsActiveTrue` (`SessionAccountingPolicyRepository.java:11`) cannot run (no `is_active` column) |
| `service_credits` | `company_id UUID NOT NULL` present (V33:32-41); `customer_id BIGINT`, `station_id` missing; `amount` NUMERIC(19,2), credit_* columns missing | `ServiceCredit.java:24` customerId **UUID**, `:26` companyId String(50); `station_id`, `credit_amount`, `credit_reason`, `applied`, `updated_at` expected | `ServiceCreditRepository.findByCompanyIdAndAppliedFalse` (`ServiceCreditRepository.java:12`) cannot run (no `applied` column) |

---

## 4. Part-2 User-Story Trace (Steps 1–6)

Legend: ✅ COMPLETE · ⚠️ PARTIAL (flagged) · ❌ GAP (flagged).

| Step | Story step | Verdict | Evidence |
|---|---|---|---|
| 1. | Create company + paybill via API, then context-switch to it | ❌ **GAP** | No `CompanyController` exists — only `CompanyPaymentAccountSeeder` boots 3 known companies (Section 3.1). This is roadmap **R-01**. |
| 2. | COA scoped to the new company (company-specific chart) | ❌ **GAP** | COA is one global template (`V26:13-22`, `V27`); no company column. Roadmap **R-01/R-02** do not introduce per-company COA — flag for product decision. |
| 3. | Station / router / device onboarding bound to the company | ⚠️ **PARTIAL** | `onboard-vpn` enforces principal scope for non-platform callers (`CompanyAssignmentCascade.java:47-59` → 403 on mismatch; `RouterOnboardingController.java:76,90` stamps `.companyId(effectiveCompany)` and respects the scope). ZTP provisioning_session is company-bound (`ProvisioningSession.java:19-20` NOT NULL; `RouterProvisioningService.java:66,69,83` gates token device+company). But `RouterDiscoveryService.java:280-311` creates routers with **no companyId**; `RouterOnboardingController` DELETE `:151-156` + `provision-service-plane` `:136-141` (unscoped `ServicePlaneOrchestrator.java:31-33` `findById`) have no ownership check. Roadmap **R-08**. |
| 4. | Context switch: SYSADMIN flips tenant and every recompute (dashboard/GL/payments/expenses/sessions) follows | ❌ **GAP** | no switcher, no header/cookie/TenantContext, no `buildScopeSpecification` path from a request context except JWT claims (Section 7.2). Roadmap **R-02** (backend context) + **R-16** (frontend switcher). Frontend has no switcher either (Section 5). |
| 5. | Scoped financials (GL, reports, expenses, statements) under the switching company | ⚠️ **PARTIAL** | 4 RLS call sites exist but reports/analytics/balance/trial-balance/three-way are global (Section 9.3); NULL-company rows can appear under any company (Section 9.1). Roadmap **R-03, R-05**. |
| 6. | Investor bound to company; investor reports scoped | ⚠️ **PARTIAL** | Investor reads filter by investorId only, never companyId; month-end gross-revenue query has UUID/VARCHAR type hazard (`InvestorBillingScheduler.java:123-138` vs `:186-188`). Roadmap **R-12**. |

---

## 5. Frontend Deep-Dive Findings (sibling repo @ `ede18a83`)

### 5.1 No tenant context mechanism exists

- **Zero hits** for `CompanyContextSwitcher`, `useCompanyContext`, `ibs_company_context`, `"ALL COMPANIES"`,
  `X-Company-Context`, or any company cookie in the frontend repo (`rg` across `{ts,tsx,js,jsx,json,md}`).
- `companyScope` is a JWT claim surfaced in session (`lib/auth.ts:126,155,195`) but **never re-transmitted**.
- `lib/apiClient.ts:65-157` (`apiFetch`) sends **only** `Authorization` (`:80-92`) — no company header, no cookie.
  The middleware/proxy (`proxy.ts:10-45` via `:12-42`) is auth-only (no role logic). The only client-side scoping
  mechanism is the RLS query params for `regionId/stationId/locationId` (`getRlsScopeParams()` in `actions/customer.ts:16-23`,
  `actions/network.ts:35-42`, `actions/mikrotik.ts:16`).
- The only action that even *accepts* a `companyScope` param is `getLedgerPostings` (`actions/finance.ts:312`), and
  **no caller passes it** (`LedgerExplorer.tsx:124-130`, `ledger/page.tsx:26`).

### 5.2 Action → endpoint → company-scope table (representative)

| Action | Endpoint | Company scope passed? |
|---|---|---|
| `getCustomers` `actions/customer.ts:106,129` | `GET /customers` | RLS region/station/location only; no companyScope |
| `getChartOfAccountsTree` / `getAccountBalances` `:97,112` | `GET /finance/coa` / `/finance/coa/balance` | none |
| `getLiveExecutiveDashboardData` `:226,256-267` | `/finance/reports/profit-loss`, `/finance/transactions`, `/finance/coa/balance` | none |
| `getLedgerPostings` `:293,312` | `/finance/coa/postings?companyScope` | **opt-in param, never passed** |
| `getExpenses` / `getExpenseSummary` `:435,536` | `/expenses`, `/expenses/summary` | none |
| `getProfitAndLossDashboard` `:596` | `/analytics/profit-and-loss/dashboard` | none |
| `onboardRouter` `:693` | `POST /network/routers/onboard` | `companyCode` from wizard (hard-coded default) |
| `getRouters` / `getRegions` / `getLocationsByRegion` / `getStationsByLocation` `:880,316,443,559` | `/network/…` | RLS params only |
| `getTickets*` `actions/ticket.ts:32-247` | `/tickets*` | none |
| `getInvestorMoneyFlowData` `actions/investor.ts:128,136-141` | `/investor/revenue`, `/billing-snapshots`, `/agreements` | none (`investorScope` claim stored but never sent) |
| `getNetworkAnalyticsData` `actions/analytics.ts:132,141-150` | `/analytics/profit-and-loss/dashboard` | none |
| `generateVouchers` `actions/vouchers.ts:205,237-245` | `POST /hotspot/vouchers/create` | `stationId` only (comment: derive from JWT) |
| `getPaymentsLedgerData` `actions/payments.ts:166,199-209,228-238` | `/payments`, `/finance/transactions` | none |
| `getLiveSessionsData` `actions/sessions.ts:181,193-196` | composes ip-mappings/routers/customers | customers/routers RLS-scoped only |

### 5.3 Role gating, brands, and known bugs

- **Role gating:** `lib/types/roles.ts:89-91` **collapses SYSADMIN → ADMIN** client-side; unknown → STAFF
  (`:73,97`). Investor pages have strict guards (`finance/investor/page.tsx:27-43`, `routers/page.tsx:27-33`);
  **analytics (`analytics/page.tsx:19-20`) and portal/pppoe (`portal/pppoe/page.tsx:7`) are ungated**. The
  `proxy.ts` middleware does no role checks. `getCurrentUserPermissions`/`getPermissionForRoute`
  (`lib/data/nav.ts:255-286`) degrade to static-nav-all-flags-true → permission-widening risk (frontend R-05).
- **Hard-coded companies:** `OnboardingWizard.tsx:23-27,50` (CMP-BSM-001/BDK-001 lists, fallback `"CMP-BDK-001"`);
  `lib/brand.ts:8-27,41,47` (Beesmart/Bedak/Adrinold brands + BDK default); `app/(dashboard)/layout.tsx:65,84`
  ("Beesmart"); `actions/dashboard.ts:8` (`tenantName: "ADRINOLD NETWORK"`); `contracts/catalog.ts:162-163`
  (`companyId:"CMP-BSM-001"`, `stationId:"STN-001"`); `pacts/IBS_Frontend_NextJS-IBS_Backend_SpringBoot.json:758,773`;
  VoucherPrintSheet fallbacks (actions/vouchers.ts:24,38,52,66,82 — "ADR…).
- **Known multitenancy bugs (verified):** R-03 — `app/(dashboard)/portal/pppoe/page.tsx:7` loads the **entire PPPoE
  customer directory for a CUSTOMER-landing page (backend R-03 already exists, frontend page has no role gate);
  investor endpoints in api-docs declared **without a security block** (`BACKEND_CONTRACT.md:114`;
  `actions/investor.ts:15-16`) though runtime enforces bearer + `SecurityConfig:310`; the pacts JSON hard-codes
  `companyId:"CMP-BSM-001"` into hotspot initiate (`pacts/*.json:758`).

---

## 6. RLS Enforcement Matrix

### 6.1 Route → controller → scoping mechanism → verdict

Full inventory (all 39 live `@RestController`s; `@PreAuthorize` = class-level annotation where present; "RLS" =
uses `ScopedQueryService.buildScopeSpecification`; "manual" = per-method company param/predicate; "none" = unscoped):

| Route base | Controller | `@PreAuthorize`/gate | Scoping mechanism | Verdict |
|---|---|---|---|---|
| `/api/v1/pppoe` | PppoeController | — (URL-gated roles 01,02 / CUSTOMER for subscriptions+stk-push) | none (manual `findAll` fallbacks) | ⚠️ |
| `/api/v1/hotspot` | HotspotController | — (**permitAll** via SecurityConfig:280) | none (public admin ops) | 🔴 |
| `/api/v1/hotspot` | HotspotPublicController | — (public subset) | none (packages, initiate/reconnect) | ✅ (by design) |
| `/api/v1/radius/accounting` + `/api/v1/pppoe/radius/auth` | RadiusAccountingController | radius-gated | none (NAS key/IP) | ✅ (by design) |
| `/api/v1/customers` | CustomerController | — | **fail-open** unscoped `findAll` for non-scoped principals; `CustomerService.getAll` unscoped | ⚠️ |
| `/api/v1/customer-devices` | CustomerDeviceController | — (roles 01,02,CUSTOMER) | manual per-method (findByCustomerId) | ⚠️ |
| `/api/v1/finance/coa` | CoaController | `@PreAuthorize('SYSADMIN','ADMIN','01','02')` :32 | **RLS** `buildScopeSpecification(companyScope,…)` :84 (**/postings**); `/balance` `/trial-balance` global (`getAllBalances`:127 / sumAllAmounts) | ⚠️ |
| `/api/v1/finance` (revenue) | FinanceRevenueController | `@PreAuthorize`('…'01','02') :31 | **RLS** :63 | ✅ (transactions) |
| `/api/v1/expenses` | ExpenseController | `@PreAuthorize`('…'01','02') :46 | **RLS** :78 (list); `findExpense` :136-139 unqualified (get/update/delete) IDOR; summary/by-category global | ⚠️ |
| `/api/v1/statements` | StatementController | `@PreAuthorize`('…'01','02') :42 | **RLS** :79 (list) ; `downloadStatement` unscoped findById :106-110 | ⚠️ |
| `/api/v1/finance/reports` | FinanceReportController | `@PreAuthorize`('…'01','02') :26 | global aggregates (dead injected scopedQueryService FinanceReportService:33) | 🔴 |
| `/api/v1/analytics` | AnalyticsController | `@PreAuthorize`('…'01','02') :32 | global (`AnalyticsService.java:44-161`) | 🔴 |
| `/api/v1/finance/reconciliation` | ThreeWayReconciliationController | `@PreAuthorize`('…'01','02') :26 | raw JdbcTemplate global (`ThreeWayReconciliationController.java:48-70`) | 🔴 |
| `/api/v1/network/routers` | RouterOnboardingController | — (`/api/v1/network/**` → hasAnyRole SYSADMIN, ADMIN,01,02) | **manual ownership check only on `onboard-vpn`** (`CompanyAssignmentCascade.java:47-59`); DELETE/provision-service-plane unscoped | ⚠️ (`onboard-vpn` ✅) |
| `/api/v1/network/locations`, `/api/v1/network/stations`, `/api/v1/network/regions`, `/api/v1/network/provisioning`, `/api/v1/network/monitoring`, `/api/v1/network` (IpMapping: ip-pools/ip-mappings/ip-addresses) | Location/Station/Region/Provisioning/RouterMonitoring/IpMapping | same URL gate (hasAnyRole …01,02) | none (global reads/lists) | ⚠️ |
| `/api/v1/network-devices`,`/api/v1/network-routers` | NetworkDevice/NetworkRouter/WireGuard | URL gate (hasAnyRole …01,02 via SecurityConfig:311) | **fail-open** per-id reads (NetworkDeviceService.getById/:320,/:385 unscoped); only getAll/active lists scoped for non-admins | ⚠️ |
| `/api/v1/network-routers` | NetworkRouterController | same URL gate | zero company refs; writes unscoped | ⚠️ |
| `/api/v1/provision` | RouterProvisioningController | permitAll GET bootstrap / role for tokens | manual companyScope from principal (RouterProvisioningController:26) | ✅ (ZTP flow) |
| `/api/v1/payments/*`, `/api/payments/*`, `/api/v1/payments/mpesa/callback` | Payment, Legacy, MpesaCommon, TriggerPayment | permitAll trigger + callbacks (IP/token); roles for reconciliation | manual company via `MpesaCommon`/`Unified` fallbacks → NULL / hard-coded `CMP-BSM-001` | ⚠️→🔴 |
| `/api/v1/payments/mpesa/pull`, `/api/v1/payments/mpesa/status` | MpesaPullTriggerController | `@PreAuthorize('01','02')` / authenticated() | none | ⚠️ |
| `/api/v1/investor` | InvestorController | `@PreAuthorize` on methods ('…'04') :44,64,81,98 | manual investorId only (no companyId filter) | ⚠️ |
| `/api/v1/tickets` | TicketController | — (authenticated()) | `<findBy*> fallback unscoped` | ⚠️ |
| `/api/v1/system-setup` | SystemSetupController | — (**authenticated() only**) | none; bodies call RoleService/RoleMenuPermissionService directly | 🔴 (**R-17**) |
| `/api/v1/system/users` | SystemUserController | — (**authenticated() only**) | none | 🔴 (**R-17**) |
| `/api/v1/systemsetup/audit-logs` | AuditLogController | — (**authenticated() only**) GET :27 | none (`AuditLogService.getAllAuditLogs` → findAll fallback :32 reads all audit rows) | 🔴 (**R-17**) |
| `/api/v1/system/packages`, `/api/v1/notification-providers`, `/api/v1/clients`, `/api/v1/payment-intents` | NetPackage/Package/Notification/ClientImport/Payment/Progress | gates per matcher | none | ⚠️ |

### 6.2 The four live RLS call sites + dead injection

- `FinanceRevenueController.java:63` `scopedQueryService.buildScopeSpecification(companyId, investorId)` — transactions feed;
- `CoaController.java:84` `buildScopeSpecification(companyScope, null)` — **/postings**;
- `ExpenseController.java:78` `buildScopeSpecification(companyId, null)` — **list**;
- `StatementController.java:79` `buildScopeSpecification(companyId, null)` — **statements list by customer**;
- `FinanceReportService.java:33` — **injected-but-never-used** `ScopedQueryService` (only occurrence besides the import at :12).

### 6.3 Fail-open reads (explicit)

`CustomerService.getAll`, `NetworkDeviceService.getAllDevices`/`getActiveDevices` (per-id reads unscoped at :320/:385),
`HotspotSessionService.getActiveSessions`/`search`, `AuditLogService.getAllAuditLogs` (`auditLogRepository.findAll()`),
`TicketService` fall back to unscoped `findAll()` when the principal lacks station+company. `PppoeAccountService`
`createAccount` (`:52-53`) and `resolveRouterMapping` (`:161-182`) resolve device by `findById` with **no company
check** → cross-tenant device-binding IDOR.

---

## 7. RBAC & Audit Status

### 7.1 Role table

| Role code | Name (live) | Source |
|---|---|---|
| `SYSADMIN` | Platform persona (apiuser rows) | `SysAdminAuthService` (see 7.2); **no `roles` table row** (0 grep hits) |
| `ADMIN` | alias used in matchers/annotations only (no DB row) | `hasAnyRole(SYSADMIN, ADMIN, …)` across `SecurityConfig` and `@PreAuthorize` |
| `01` | Admin | Java-seeded (`AuthService.java:83-89`) via the mogada login bootstrap; **not** SQL |
| `02` | Management (finance view/edit, no deletions) | `V2026090401__align_roles_and_routes_daraja.sql:45-49,78-82` |
| `03` | Staff / NOC (ops-only) | seeded `Finance Manager` by `V48:7-9`, renamed by `V2026090401:57-60` |
| `04` | Investor (read-only) | `V48:8-12` |
| `05` | Customer | `V2026090401` |

### 7.2 SYSADMIN persona trace (end-to-end)

1. **Identity:** `authentication/entity/ApiUser.java:10` → `apiuser` table (separate from `users`/`CustomerUser`).
2. **Minting:** `SysAdminAuthService.java:141-151` builds `UserPrincipal.role("SYSADMIN")` with **all scopes null**
   (stationId/companyId/companyScope/investorScope/regionScope) and calls `jwtUtil.generateToken(...)` (`:151`).
3. **Claims:** `JwtUtil.generateToken` puts `role` raw (`JwtUtil.java:47-52`) — no scope claims for SYSADMIN.
4. **Login routes:** `POST /api/v1/auth/sysadminlogin` + `/sysadminlogin/verify` are `permitAll` (`SecurityConfig:262-263`).
5. **RLS effect:** `ScopedQueryService.isSuperAdmin` (`scopedQueryService:251-262`) → `cb.conjunction()` (`:121-123`)
   — full-table bypass. **Only role-gated RLS bypass in the system.**
6. **No context switch:** zero hits for `X-Company-Context` / `ibs_company_context` / `TenantContext` / filter /
   interceptor anywhere. SYSADMIN sees union-of-all-companies on the 4 spec-scoped queries and unfiltered global
   sets on every fail-open read. **R-17** privilege-escalation surface is available to SYSADMIN trivially.
7. **Refresh vulnerability:** `AuthController.java:130-166` re-mints the principal purely from JWT claims
   (`:147-155`, only blacklist + signature check `:139-145`) — no DB re-verify of user active/role/scope (**R-13**).
8. **Bootstrap backdoor:** `AuthService.java:81-117` auto-creates admin `mogada`/`pass@word1` as `01` if missing
   and **re-applies on every login** (password reset `:105`, active re-enable `:109`) — Critical, **R-13**.

### 7.3 Route-gate table (SecurityConfig, L238-317; first-match-wins)

| Lines | Matcher | Access class |
|---|---|---|
| 239 | `GET /api/v1/provision/bootstrap` | permitAll |
| 240 | `POST /api/v1/provision/bootstrap-tokens` | hasAnyRole(SYSADMIN,ADMIN,01,02) |
| 241 | `GET /api/v1/hotspot/packages` | permitAll |
| 242-248 | POST callbacks (`/api/v1/pppoe/payments/callback`, `/api/v1/hotspot/payment/callback`, `/api/payments/mpesa/callback`, `/api/v1/payments/mpesa/callback`, `/api/v1/payments/callback`) | isIpValid ∥ isTokenValid |
| 255-283 | swagger/actuator/auth/public (`/api/v1/hotspot/**`, `/api/pppoe/**`, `/api/v1/system/packages/active`, `/api/v1/payments/trigger`, `/api/payments/**`) | permitAll |
| 284-295 | `/api/v1/pppoe/radius/auth` + `/api/v1/radius/accounting` | radius-gated |
| 296-303 | `/api/v1/pppoe/packages`, `/api/v1/pppoe/accounts`, `/api/v1/pppoe/payments/stk-push`, fixup | hasAnyRole(…,01,02) |
| 304 | `/api/v1/customer-devices/**` | hasAnyRole(SYSADMIN,ADMIN,01,02,CUSTOMER) |
| **305-309** | `/api/v1/finance/coa`, `/api/v1/finance`, `/api/v1/expenses`, `/api/v1/statements`, `/api/v1/analytics` | hasAnyRole(…,01,02,03) — **03 counted, blocked at @PreAuthorize** |
| 310 | `/api/v1/investor/**` | hasAnyRole(SYSADMIN,ADMIN,04) |
| 311 | `/api/v1/network/**` (devices, routers, wireguard, stations, regions, locations, monitoring, provisioning) | hasAnyRole(SYSADMIN,ADMIN,01,02) |
| 312-315 | payments/mpesa/reconciliation/trigger/force-post/pull | roles as listed |
| 316-317 | `/api/v1/payments/mpesa/status` + **anyRequest()** | authenticated() **← system-setup + system/users + audit-logs land here** |

### 7.4 Layer mismatch (`@PreAuthorize` vs filter) — three-way inconsistency

- Filter `SecurityConfig:305-309` allows **02 and 03** onto finance; every finance controller `@PreAuthorize`
  excludes 03: CoaController:32, ExpenseController:46, StatementController:42, FinanceRevenueController:31,
  FinanceReportController:26, AnalyticsController:32, ThreeWayReconciliationController:26 (all `'01','02'`).
- `SecurityUtils.FINANCE_AUTHORIZED_ROLES` (`SecurityUtils.java:25-30`) **includes 03** and **omits 02**
  (inverted), while `SYSTEM_OR_ADMIN_ROLES` (`:19-24`) correctly includes 02. **R-10/`SecurityUtils` alignment.**
- `SecurityUtils` constants also label `02` as `ROLE_STAFF_ADMIN` (`:15`) and `03` as `ROLE_FINANCE_MANAGER` (`:16`)
  — stale naming vs `V2026090401` (`02`=Management, `03`=Staff/NOC).

### 7.5 R-17 exploit (Critical — verified)

> Any authenticated user — including role `05` Customer and role `03` Staff/NOC — can
> `PUT /api/v1/system/users/{idxno}/role` with `roleCode:"01"` to self-promote to ADMIN, or
> `POST /api/v1/system-setup/add-role` + `POST /api/v1/system-setup/{roleCode}/menus` to mint
> unrestricted roles, or `PUT /api/v1/system/users/{idxno}` to move any user across
> companyId/stationId — because these routes terminate at `SecurityConfig:317` `authenticated()`
> and the services (`SystemUserService`, `AuthService.register`) perform no privilege check.

Evidence: `SystemUserController.java:51,71` (`PUT {idxno}/role` / PUT `{idxno}`); `SystemSetupController.java:54,76,94,126`
(add-role/update-role/{roleCode}/menus/user/register); `AuditLogController.java:27`; `AuthService.java:42-43`
(only role-code existence guards registration). `getAllAuditLogs` (`AuditLogService` → `audit_log findAll`)
exposes the whole audit trail to any authenticated user.

### 7.6 Audit coverage

- **Model:** `AuditLog` (`systemsetup/entity/AuditLog.java:12-63`) — username/module/sub_module/action_description/
  action/access_time/access_to/station_id(:59)/company_id(:62). **No `ip_address` column.**
- **Wired into ~12 controllers:** RouterOnboarding, Ticket, NetworkRouter, Auth, TriggerPayment, AuditLog,
  NetworkDevice, Hotspot, WireGuard, Expense, Statement (+ login).
- **Not wired:** customers, packages, system users, roles, pppoe, reconciliation, investor, region/location/station,
  provisioning, CustomerDevice, Analytics, notification-providers, IP mapping.
- **`"anonymous"` actor (23 literals, 5 files):** RouterOnboardingController, TriggerPaymentController (:84),
  NetworkRouterController, WireGuardController, NetworkDeviceController — every network-family audit entry loses
  the real actor.

---

## 8. NMS/NOC Isolation Status

### 8.1 Config-plane (routing-domain invariant = **GAP**)

`ScriptTemplateEngine.java` emits one company-agnostic RouterOS script:
- `radiusSecret` ← single `radius.client.secret` property (`:22`) — same RADIUS secret pushed to every router.
- `tunnelCidr` ← `wireguard.tunnel.base-*` default `10.8.0.0/16` (`:25`), WireGuard endpoint/peer from global
  properties (`:23-26`), each router's interpolated tunnel `/16` (`:50`).
- Hotspot: pool `10.5.50.100-10.5.50.254` (`:99`), hotspot address `10.5.50.1/24` hard-coded (`:101,:105`),
  dhcp/pool/profile names (`:102-107`), PPPoE pool 10.10.0.0/16 (`:113`), profile `ibs-pppoe-profile`/`IBS-Broadband`
  (`:114-117`), SNMP community default/hard-coded names (`:86-87`), walled-garden (portal-only, `:109`).
- `companyId` appears only as a bootstrap JWT claim (`:28-30`); never inside the `.rsc`.
- **Verdict:** per-company tunnel subnet, RADIUS secret, hotspot/PPPoE profile names, SNMP community, and
  walled-garden CIDRs are **identical for all tenants** → the vision's "Adrinold's PPPoE profiles / hotspot walled
  gardens / WireGuard subnets belong strictly to Adrinold" is **not implemented** at the config plane. **R-09** is
  the remediation.

### 8.2 Inventory / write-scoping

- `RouterDiscoveryService.java:280-295,311` — routers built with **no `.companyId(...)` (nullable :155-156).
- `WireGuardService.saveDevice:225-257` — no companyId. `TunnelIpAllocator.assignNextTunnelIp` `:26-38` +
  `assignNextZtpTunnelIp` `:41-57` use global `findTopByVpnIpNotNullOrderByVpnIpDesc` (NetworkDeviceRepository:36,
  findAll :51) — cross-tenant tunnel IP overlap vector and single `wg-ibs` interface (`WireGuardService:111,200`).
- Write ops without ownership checks: `RouterOnboardingController` DELETE `:151-156`, `provision-service-plane`
  `:136-141` (ServicePlaneOrchestrator:31-33 unscoped `findById`); NetworkDeviceService update/delete/`deactivate`
  `:183-184,236-237,270-271` + per-id reads `:320,385`; RouterMonitoringController `:31,37,46` by routerId.
- Correctly scoped NMS flow: ZTP bootstrap token gates device+company (`ProvisioningSession.java:19-20` NOT NULL;
  `RouterProvisioningService.java:66,69,83`); `RouterOnboardingController` onboard-vpn enforces station/company
  for non-admins (`CompanyAssignmentCascade.java:47-59`; controller :76,:90) — correction C4 nuance.
- Health/telemetry: `RouterTelemetryWorker.java:99-102` iterates all routers; `RouterHealthSnapshot.java:9-53`
  no company col (V15 DDL `:4-17`); DeviceHealthService refresh is global.
- RADIUS: `V23__create_radius_tables.sql` all tables company-less; `idx_radcheck_username_attribute` unique
  (`V23:16-17`); `RadiusService.java:115-116` global concurrent-session count; `PppoeRadiusLog.java:13-44` unscoped.
- `PppoeAccountService.createAccount` (`:52-53`) / `resolveRouterMapping` (`:161-182`) — `findById` on device with no
  company check.

---

## 9. Finance Data-Path Isolation Status

### 9.1 NULL-company GL postings (Critical)

`AccountingService`:
- `postMpesaReceipt(PppoePayment)` `:64` → `posting(...)` legs with no `populateDimensions`; `company_id` NULL.
- `postMpesaReceipt(TriggerPayment,…)` `:84` → same; `postExpense(Expense)` `:107` → same.
- Only `postPaymentSettlement` `:198-199` and `postInvestorLiability` `:239-240` call `populateDimensions` (`:248`).
- `posting()` builder `:143-151` explicitly does not set `companyId` → NULL rows enter the ledger.

### 9.2 Hard-coded company fallbacks & ambiguous callbacks

- `UnifiedPaymentCallbackService.java:176-178` — `.companyId(payment.getCompanyId() != null ? … : "CMP-BSM-001")`.
- `DarajaReconciliationService.java:65` `DEFAULT_COMPANY_CODE = "CMP-BSM-001"` used at `:455,:467`.
- `CompanyAssignmentCascade.java:31` `mpesa.default-company-code` default `CMP-BDK-001` (router-onboarding fallback).
- **Callback ambiguity (R-14):** `/api/v1/payments/mpesa/callback` mapped by BOTH `MpesaCommonCallbackController.java:26`
  AND `TriggerPaymentController.java:108`; `/api/payments/mpesa/callback` by BOTH `MpesaCommonCallbackController.java:26`
  AND `LegacyPaymentController.java:21`. Allow-lists duplicated in `JwtAuthenticationEntryPoint:19-23` and
  `MpesaCallbackIpFilter:22-25`.
- **V35 seam breaker (verified):** `V35__enforce_payment_account_type_and_defaults.sql:49-51`
  `chk_paybill_no_till_reference CHECK (account_type <> 'PAYBILL' OR account_reference IS NULL)`; comment `:60` says
  `account_reference` is TILL-specific. `CompanyPaymentAccountSeeder.upsertPaybillAccount` sets
  `account.setAccountReference(c.shortCode())` (`Seeder.java:100`) for PAYBILL → **fresh PAYBILL seed violates CHECK at
  startup on V35+ DBs**. Automatic DO-block V35:17-27 additionally raises the same. Roadmap **R-15**.
- `TriggerPaymentService.triggerPayment` builds `TriggerPayment` with **no companyId** at `:51-57` and resolves
  companyCode only for STK push at `:70-74` → `trigger_payments.company_id` NULL; V53 backfill
  (`V53__add_dimension_columns_to_trigger_payments.sql:14-27`, fallback `'CMP-BSM-001'`) was a one-time sweep.

### 9.3 Finance read leaks (verified)

- `FinanceReportService.java:38-41,60-62,97,118,151-156` — all P&L/BS/CF/Funds-Flow agents call unscoped
  `AccountPostingRepository.sumByAccountPrefix*` / `sumForAccountInWindow` / `sumAllAmounts`; companyId/stationId
  params cosmetic.
- `CoaController /balance` (`:52-55`) + `/trial-balance` (`:57-76`) → `AccountingService.getAllBalances()` (`:127-129`)
  reading global `findAllBalances()` from `v_account_balance` (view rebuilt by V40:20-27 grouping by company but
  with **no company predicate**).
- `AnalyticsService.java:44-161` — getPaymentsSummary `:49-55`, getTopCustomers `:97`, getPaymentsByStatus `:114-118`,
  getProfitAndLoss `:129-144` global.
- `ThreeWayReconciliationController.java:48-70` — raw JdbcTemplate SQL, no company/station WHERE.
- Expense IDORs via unscoped `findExpense` (`:136-139`), summary (`:100-109`) and by-category (`:112-123`) global.
- Statement line items by customer only (`StatementService.buildLineItems:120-190`); `downloadStatement` `:106-110`
  unscoped `findById`.
- Investor: `InvestorController.resolveInvestorId` (`:34-41` role-04 pin; ADMIN can pass any UUID);
  `InvestorService` methods `:50-54,85,90,101,156` filter investorId only, never companyId; month-end investor
  engine bug (`InvestorBillingScheduler.java:123-138` binds **UUID** companyId JDBC `?` against VARCHAR(50)
  column) while `postAccountingEntries` `:186-188` correctly resolves `companyRepository…getCode()` — **R-12,
  do not regress**; `investor_portal_sessions.investor_id BIGINT` (V49:8-12) vs UUID elsewhere.

### 9.4 STK push → callback → GL chain (summary)

PPPoE: `/api/v1/pppoe/payments/stk-push` (role-gated) → `PppoePayment` → callback `MpesaCommon`/Unified → postMpesaReceipt(PppoePayment) **no company** → GL ⚠️.
Hotspot: `/api/v1/payments/trigger` (public) → `TriggerPayment` **no company** + STK push → callback → postMpesaReceipt(TriggerPayment) **no company** → GL ⚠️.
Commercial: `ServiceOrder`/`PaymentIntent` (UUID company — good) → `postPaymentSettlement` with dimensions ✅.
Force-post: `POST /api/v1/payments/mpesa/status`/force-post → `DarajaReconciliationService` postPaymentSettlement
(dimensions, fallback `CMP-BSM-001` default) ⚠️.
Expenses: `createExpense` stamps principal company/station (`ExpenseController:38-51`, stationId `:49`, companyId `:50`) — ✅ create; but IDOR/global reads (§9.3) ⚠️.

---

## 10. Critical Gaps Register (verified; severity, domain, evidence, exploit impact)

| ID | Severity | Domain | Evidence (file:line) | Exploit impact |
|---|---|---|---|---|
| **R-17** | **Critical** | RBAC/IA | SecurityConfig:317; SystemSetupController:54,76,94,126; SystemUserController:51,71; AuditLogController:27; AuthService:42-43 | Any authenticated user (incl. 05/03) self-promotes to role 01, mints roles/menus, moves any user across company/station → full tenant + finance exposure. |
| **R-10** | Critical | RBAC/routes | SecurityConfig:280-283 permitAll (`/hotspot/**`, `/api/hotspot/**`, `/api/v1/hotspot/**`) | Public admin ops (vouchers create, sessions list/disconnect, radius provisioning) reachable by unauthenticated users; also kills route-gating for role 03/04/05. |
| **R-13** | Critical | Auth | AuthService:81-117 (`mogada` backdoor, re-applied per login); AuthController:130-166 refresh from claims only | Attacker who intercepts a refresh JWT gets a minted principal without status/active/role re-check; backdoor admin door (`mogada/pass@word1`) persists. |
| **R-14** | Critical | Payments | MpesaCommonCallbackController:26 (both URLs), TriggerPaymentController:108, LegacyPaymentController:21 | Three handlers on the same two callback URLs → double-post / ambiguity; inconsistent company resolution. |
| **R-15** | High | Finance/onboarding | V35:49-51 + Seeder:98-100 | New company onboarding raises CHECK violation at startup after V35; company/paybill creation cannot complete on migrated DB. |
| **R-03** | Critical | Finance | AccountingService:64,84,107,143-151 | STK/callback/force-post rows post to NULL-company GL; a company's revenue can be mis-credited; report leaks. |
| **R-04** | High | Finance | TriggerPaymentService:51-58 vs :70-74 | trigger_payments company_id NULL at initiation; V53 backfill covers only past rows. |
| **R-05** | Critical | Finance reads | FinanceReportService:33,38-41,60-62,97,118,151-156; CoaController:52-76; AnalyticsService:44-161; ThreeWay:48-70 | An Adrinold payment callback with NULL row is visible to every company's consolidated report; any scoped user can see global aggregates; IDOR 403→data leak. |
| **R-07** | High | NMS schema | V33 vs NetworkOutageRepository:11, SessionAccountingPolicyRepository:11, ServiceCreditRepository:12 | findByCompanyIdAndStatus/…IsActiveTrue/…AppliedFalse cannot run — company-scoped NMS writes/reads broken. |
| **R-12** | High | Finance/Investor | InvestorBillingScheduler:123-138 vs :186-188; InvestorService:50-54,85,90,101,156; V49:8-12 | Month-end investor revenue query throws SQL type error on code-valued rows; ADMIN can read any company's investor data by UUID. |

---

## 11. Doc-Drift Ledger (stale doc claim → verified live value)

| Doc / claim | Stale value | Corrected live value | Where verified |
|---|---|---|---|
| `SYSTEM_AUDIT_REPORT.md:3,32,76,303,599` / `SYSTEM_AUDIT_REPORT_UPDATED.md:3,14,32` — migration count | **61** | **68** | `db/migration/` (highest `V2026091302`); ≥`V2026091001`, `V2026091301`, `V2026091302` post-date audit |
| `SYSTEM_AUDIT_REPORT_UPDATED.md:22` — "Finance Module 100% functional … full multi-dimensional RLS" | — | only 4 RLS call sites; NULL-company postings; fail-open reads; report aggregates global | Sections 3/6/9 |
| `SYSTEM_AUDIT_REPORT_UPDATED.md:86` H-15 "Role enforcement active on all finance endpoints" | — | filter-`@PreAuthorize` layer mismatch on roles 02/03 (C6); IDORs; global reports | §7.4, §9.3 |
| `FINANCE_REGRESSION_ANALYSIS_2026.md:20-21,40` — "10 financial dimensions recorded per posting" and "RLS fail-closed" | — | `postMpesaReceipt`/`postExpense` record no dimensions; dead injection FinanceReportService:33 | §9.1, §9.3 |
| `FINANCE_REGRESSION_ANALYSIS_2026.md` role cells (e.g. `ExpenseController @PreAuthorize('…'01','03')` at :97,:98) | role `03` = Finance Manager | `@PreAuthorize` = `'01','02'` live (ExpenseController:46 etc.); role `03` = Staff/NOC | §7.4 |
| `NOC_USER_STORY_REGRESSION_ANALYSIS.md:39-42,216` — hotspot permitAll confirmed | — | **CONFIRMED** still live at SecurityConfig:280 | §7.3 |
| `NOC_USER_STORY_REGRESSION_ANALYSIS.md:277` — hotspot session/voucher marked `authenticated` | — | effectively public | §7.3 |
| `BACKEND_API_REFERENCE_FOR_NEXTJS.md:84-88` — hotspot ops as `authenticated` | — | effectively public | §7.3 |
| `BACKEND_API_REFERENCE_FOR_NEXTJS.md:4,24` — finance matchers `('…'01','02')` | — | filter also includes `03` (blocked only at `@PreAuthorize`); `SecurityUtils` array inverted | §7.4 |
| `BACKEND_API_REFERENCE_FOR_NEXTJS.md:128-130` — system-setup `authenticated` | — | **documented-but-unflagged** R-17 exposure | §7.5 |
| `FINANCE_REGRESSION_ANALYSIS_2026.md` `SecurityUtils` helper claim | — | `FINANCE_AUTHORIZED_ROLES` includes `03` and omits `02` (`SecurityUtils.java:25-30`) | §7.4 |
| Frontend `BACKEND_CONTRACT.md:80` — "RLS scope params injected via getRlsScopeParams()" | — | only region/station/location re-sent; company never forwarded | §5.1 |
| Frontend `FRONTEND_REGRESSION_ANALYSIS.md` — 0 company/tenant/multitenant mentions in 42 KB | — | multitenancy hole in the frontend report | §5 |
| api-docs.json — `0` `/companies` path keys; 151 paths / 172 ops | — | confirms Part 1 Step 1 gap | §3.1, §1 |

---

## 12. Remediation Roadmap (full implementation specs — **not executed in this pass**)

Migration placeholder rule: use the next free version (current highest `V2026091302`). Roles use live code set
`{SYSADMIN, 01, 02, 03, 04, 05}` (01=Admin, 02=Management, 03=Staff/NOC, 04=Investor, 05=Customer). The P0 block is
ordered by execution priority (R-17 first — emergency privilege-escalation blocker).

### P0 (order: R-17 → R-10, R-13, R-14, R-15, R-03, R-04, R-05, R-07, R-12 bind-investor)

#### R-17 — System-setup / user-management privilege checks

> Accept: route gates before anyRequest; service guards; endpoint contract.

- **DDL:** none required.
- **Route gates (SecurityConfig — insert before `.anyRequest()` at the top of the `authenticated()`-only region):**
  ```java
  .requestMatchers("/api/v1/system-setup/**", "/api/v1/system/users/**")
      .hasAnyRole("SYSADMIN", "ADMIN", "01")
  .requestMatchers(HttpMethod.GET, "/api/v1/systemsetup/audit-logs")
      .hasAnyRole("SYSADMIN", "ADMIN", "01")
  ```
- **Service guards:** `SystemUserService.assignRole(:94-104)` and `updateSystemUser(:55-91)` reject when caller
  role is not strictly above target role in hierarchy `SYSADMIN > 01 > 02 > 03 > 04 > 05`, OR when
  `target.companyId != principal.companyId` (unless SYSADMIN). `AuthService.register(:40+)` requires
  `SecurityUtils.isSystemOrAdmin()` and caller's role above request role; `SystemSetupController` role/menu
  endpoints (add-role/update-role/{roleCode}/menus/user/register/audit-logs) require SYSADMIN.
- **Endpoint contract (unchanged paths, new roles):** `POST /api/v1/system-setup/add-role` SYSADMIN;
  `PUT /api/v1/system-setup/update-role/{id}` SYSADMIN; `POST /api/v1/system-setup/{roleCode}/menus` SYSADMIN;
  `POST /api/v1/system-setup/user/register` SYSADMIN/ADMIN; `PUT /api/v1/system/users/{idxno}` SYSADMIN/ADMIN;
  `PUT /api/v1/system/users/{idxno}/role` SYSADMIN/ADMIN; `GET /api/v1/systemsetup/audit-logs` SYSADMIN/ADMIN.
- **Acceptance:** role-05 (and any non-admin) gets 403 on every endpoint; self-promotion and cross-tenant edits
  impossible; existing ADMIN flows still pass. Regression test: CUSTOMER 05 token → 403 on POST add-role.

#### R-10 — SecurityConfig hardening (hotspot + network gates, SecurityUtils alignment)

- Narrow the hotspot `permitAll` block (`SecurityConfig:280-283`) to explicit public paths: `GET /api/v1/hotspot/packages`,
  `POST /api/v1/hotspot/initiate`, `POST /api/v1/hotspot/reconnect`, `GET /api/v1/hotspot/devices/{phone}`,
  the IP/token-gated callbacks (`/api/v1/hotspot/payment/callback`), and role-gate the rest
  (`POST /api/v1/hotspot/vouchers/create`, `GET /api/v1/hotspot/sessions/**`, `POST /api/v1/hotspot/sessions/{id}/disconnect`,
  `POST /api/v1/hotspot/provision/radius/**`) to `{SYSADMIN, ADMIN, 01, 02}` (+ `"03"` decision documented, not
  silently changed).
- Add explicit gates (from R-17) for `/api/v1/system-setup/**`, `/api/v1/system/users/**`, `GET /api/v1/systemsetup/audit-logs`.
- `/api/v1/network/**` stays {SYSADMIN, ADMIN, 01, 02} (SecurityConfig:311) — keep gate, but record the open decision
  whether NOC role 03 should be admitted.
- **SecurityUtils alignment:** `FINANCE_AUTHORIZED_ROLES` (`SecurityUtils.java:25-30`) must include `02` and drop
  `03` (fold into R-10). Also rename stale constants (`ROLE_STAFF_ADMIN`→02 naming, `ROLE_FINANCE_MANAGER`→03 —
  cosmetic).
- **Acceptance:** unauth reaches only explicit public paths; unauth hotspot admin ops 401; `SecurityUtils` arrays
  agree with role table.

The full R-01…R-17 register follows below.

### R-01 — Company & payment-account CRUD API (Part-1 Step 1 pathway)

- **DDL:** none required (tables from V25); optionally `ALTER TABLE companies ADD CONSTRAINT uq_companies_code UNIQUE (code);`
  if absent.
- **Classes/signatures:**
  - `CompanyController` `@RestController @RequestMapping("/api/v1/companies")`
  - `CompanyService.createCompany(String code, String name, String alias): CompanyResponse`
  - `CompanyService.addPaymentAccount(String code, PaymentAccountRequest req): PaymentAccountResponse` (encrypt via
    `EncryptionUtil`, PAYBILL→`short_code` only / TILL→`till_number`, set `is_default`)
  - `CompanyRepository.findByCode` (exists; CompanyRepository.java:11-17)
  - `PaymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue` (exists;
    findByCompany_CodeAnd… true variant at `PaymentAccountRepository.java:21-22`)
- **Endpoints:**
  - `POST /api/v1/companies` (SYSADMIN; req `{code,name,alias}`; 201 `ApiResponse<CompanyResponse>`)
  - `POST /api/v1/companies/{code}/payment-accounts` (SYSADMIN; req `{accountType, shortCode, tillNumber?, accountName?, clientKey, clientSecret, isDefault}`; must respect V35 CHECK — **PAYBILL leaves `account_reference` NULL**)
  - `GET /api/v1/companies` + `GET /api/v1/companies/{code}` (SYSADMIN/ADMIN; feeds the R-16 switcher)
- **Seeder:** make `CompanyPaymentAccountSeeder` idempotent + optional (skip unless `seed-companies` flag or empty
  table) — no longer the only onboarding path.
- **Acceptance:** fresh company + paybill created via API on a V35-migrated DB (no CHECK violation); creds encrypted
  at rest and masked in responses; audit event written.

### R-02 — TenantContext + context switch

- **DDL:** none.
- **Classes/signatures:**
  - `security/context/TenantContext` — `ThreadLocal<String> code` + `get()/set()/clear()`.
  - `config/CompanyContextFilter extends OncePerRequestFilter` — reads `X-Company-Context` header then
    `ibs_company_context` cookie; registered `.addFilterBefore(..., UsernamePasswordAuthenticationFilter.class)`;
    honours **SYSADMIN only**; `ALL`/absent clears.
  - `ScopedQueryService.buildScopeSpecification`: super-admin branch (`:121-123`) consults `TenantContext` before
    returning `cb.conjunction()`; when set, builds the company predicate for that code.
- **Precedence contract:** request-context header > JWT `companyScope` **for SYSADMIN**; JWT scope always wins for roles 01–05.
  **Decision point (recommended: fail-closed):** when a non-SYSADMIN sends `X-Company-Context`, the filter should
  reject with **403 Forbidden** (never silently widen); record the choice in the audit. Pick one and state it in
  R-02 acceptance — do not leave implicit.
- **Acceptance:** `GET /api/v1/finance/transactions` with `X-Company-Context: CMP-ADR-001` as SYSADMIN → Adrinold
  rows only; no header → union (today's behaviour); role-01 with forged header → ignored/403 per decided contract.

### R-03 — Eliminate NULL-company GL postings

- **DDL:** optional data-fix migration backfilling legacy NULL `account_postings.company_id` from callback/paybill
  matches (row-count guarded).
- **Signatures:** `AccountingService.postMpesaReceipt(TriggerPayment,…)` + `(PppoePayment,…)` + `postExpense(Expense)`
  gain a `resolveCompanyCode(...)` step before `posting()`; chain = stored `TriggerPayment.companyId` → `PaymentAccount`
  match on short_code/phone → else `ApiException("No company context")` (**never default-fallback**).
- **Remove** `"CMP-BSM-001"` literals: `UnifiedPaymentCallbackService.java:176-178`; `DarajaReconciliationService.java:65`;
  `CompanyAssignmentCascade` resolves from request/station/scoped config, not blanket `CMP-BDK-001` default (`:31`).
- **Acceptance:** STK→callback→GL for PPPoE, hotspot, commercial-engine and force-post all yield non-NULL
  `company_id`; unit tests assert zero NULL-company rows.

### R-04 — Stamp `trigger_payments.company_id` at initiation

- **Signatures:** `TriggerPaymentService.triggerPayment` reuses the already-resolved company code (`:70-74`) and sets
  `.companyId(...)` on the builder before save (`:51-58`).
- **Acceptance:** `trigger_payments` rows always carry `company_id` post-deploy; V53 backfill becomes legacy-only.

### R-05 — Close finance read leaks

- **Signatures (add `companyId`/`companyScope` param):** `AccountPostingRepository.sumByAccountPrefixAndDateRange`,
  `sumByAccountPrefixAsOfDate`, `sumForAccountInWindow`, `sumAllAmounts`, `findAllBalances` (add `WHERE company_id = :companyId` to the `v_account_balance` query); `ExpenseRepository.sumByDateRange/countByDateRange/sumByCategoryBetween`;
  `AnalyticsService.getPaymentsSummary/getTopCustomersByPayment/getPaymentsByStatus/getProfitAndLoss`.
- `FinanceReportService`: **replace the dead `scopedQueryService` field (`:33`)** — compose
  `buildScopeSpecification(companyId, null)` (or push params into aggregates). `CoaController /balance` + `/trial-balance`
  and `AccountingService.getAllBalances()/sumAllAmounts` take a scope arg from the principal.
  `ThreeWayReconciliationController` raw SQL (JdbcTemplate :48-70) gains company/station `WHERE`.
- **IDORs:** expense `get/update/delete` (`findExpense` :136-139) and `StatementService.downloadStatement` (:106-110)
  verify `row.companyId/stationId` against principal.
- **Acceptance:** non-admin (incl. 03/04) reads of reports/balances/analytics/reconciliation return only in-scope
  rows; IDOR → 403/404, not data.

### R-07 — Fix V33 schema drift

- **DDL (V33 drift fix):**
  ```sql
  ALTER TABLE network_outages ADD COLUMN IF NOT EXISTS company_id VARCHAR(50),
      ADD COLUMN IF NOT EXISTS policy VARCHAR(50),
      ADD COLUMN IF NOT EXISTS resolved_at TIMESTAMP,
      ADD COLUMN IF NOT EXISTS reason TEXT,
      ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;
  ALTER TABLE network_outages ALTER COLUMN station_id TYPE VARCHAR(50) USING station_id::VARCHAR(50);
  ALTER TABLE session_accounting_policies ADD COLUMN IF NOT EXISTS station_id VARCHAR(50,
      ADD COLUMN IF NOT EXISTS credit_percentage NUMERIC(5,2),
      ADD COLUMN IF NOT EXISTS minimum_outage_minutes INT,
      ADD COLUMN IF NOT EXISTS is_active BOOLEAN DEFAULT TRUE;
  ALTER TABLE service_credits ADD COLUMN IF NOT EXISTS station_id VARCHAR(50,
      ADD COLUMN IF NOT EXISTS credit_amount NUMERIC(12,2),
      ADD COLUMN IF NOT EXISTS credit_reason TEXT,
      ADD COLUMN IF NOT EXISTS applied BOOLEAN DEFAULT FALSE,
      ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP;
  -- reconcile customer_id (BIGINT from V33) vs entity UUID — type-align in one ALTER with NULL guard.
  ```
- **Acceptance:** `NetworkOutageRepository.findByCompanyIdAndStatus`,
  `SessionAccountingPolicyRepository.findByCompanyIdAndIsActiveTrue`,
  `ServiceCreditRepository.findByCompanyIdAndAppliedFalse` execute cleanly.

### R-12 — Investor scoping + typing (bind part)

- **Signatures:** `InvestorService` read methods gain `companyId` (validate against principal unless SYSADMIN);
  `InvestorController` binds scope from principal/param; fix `InvestorBillingScheduler.queryHotspotGrossRevenue`
  (`:123-138`) to bind company **code** string — mirror `postAccountingEntries` (`:186-188`), do not regress.
- **DDL/typing:** reconcile `investor_portal_sessions.investor_id BIGINT` (V49:8-12) with UUID scoping — recommend
  aligning `account_postings.investor_id` semantics/typing rather than rewriting the portal FK; state the decision.
- **Acceptance:** tenant-scoped ADMIN cannot read another company's investor data by UUID; month-end query executes
  on `CMP-BSM-001`-style rows without type error.

### P1

#### R-06 — Tenant columns + backfill migration

- **DDL:** add company columns + backfill (adapt FK names to live entities — do not assume):
  ```sql
  ALTER TABLE regions                    ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
  ALTER TABLE stations                   ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
  ALTER TABLE customer_devices           ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
  ALTER TABLE router_health_snapshots    ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
  ALTER TABLE pppoe_payments             ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
  ALTER TABLE pppoe_subscriptions        ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
  ALTER TABLE payment_gateway_events     ADD COLUMN IF NOT EXISTS company_id VARCHAR(50);
  UPDATE stations s             SET company_id = l.company_id FROM locations l WHERE l.idxno = s.location_idxno AND s.company_id IS NULL;
  UPDATE router_health_snapshots r SET company_id = n.company_id FROM network_routers n WHERE n.idxno = r.router_id AND r.company_id IS NULL;
  UPDATE pppoe_payments p        SET company_id = a.company_id FROM pppoe_accounts a WHERE a.id = p.account_id AND p.company_id IS NULL;
  UPDATE pppoe_subscriptions p   SET company_id = a.company_id FROM pppoe_accounts a WHERE a.id = p.account_id AND p.company_id IS NULL;
  UPDATE customer_devices c      SET company_id = cu.company_id FROM customers cu WHERE cu.idxno = c.customer_idxno AND c.company_id IS NULL;
  CREATE INDEX idx_<t>_company ON <t>(company_id);  -- per table
  ```
- **Acceptance:** each touched table 100% populated on legacy data (or NOT NULL); indexed; matches new entity mappings.

#### R-08 — NOC write-scoping

- **Signatures:** `security/service/` or NMS `RouterOwnershipGuard.assertCompanyCanManage(router/device, UserPrincipal)`;
  call sites: `RouterOnboardingController` DELETE :151-156, provision-service-plane :136-141 (ServicePlaneOrchestrator:31-33
  unscoped findById), onboard :60-61; `NetworkRouterService` finalize/update/executeAction; `NetworkDeviceService`
  updateDevice :183-184, deleteDevice :236-237, deactivateDevice :270-271 + per-id reads :320/:385; `WireGuardController`;
  `RouterMonitoringController` :31/:37/:46.
- `PppoeAccountService.createAccount (:52-53)` + `resolveRouterMapping (:161-182)`: require
  `device.companyId == principal.companyId` unless SYSADMIN.
- `RouterDiscoveryService.save (:311)` and `WireGuardService.saveDevice (:225-257)` stamp companyId from discovery
  config/principal.
- **Acceptance:** tenant A cannot onboard/update/delete/provision/router-bind any tenant B resource by id (403);
  new devices/routers always carry a company.

#### R-09 — Config-plane isolation

- **DDL:** `ALTER TABLE companies ADD COLUMN tunnel_subnet VARCHAR(43), ADD COLUMN radius_client_secret_encrypted TEXT,
  ADD COLUMN hotspot_pool VARCHAR(32), ADD COLUMN walled_garden_cidrs VARCHAR(255);` (or child table `company_network_config`).
- **Signatures:** `TunnelIpAllocator.assignNextTunnelIp(String companyCode)` / `assignNextZtpTunnelIp(String companyCode)`
  (scoped lookups replace `findTopByVpnIpNotNullOrderByVpnIpDesc`); `ScriptTemplateEngine.compile(device, session, ...,
  companyCode)` resolves `radiusClientSecret(companyCode)`, `tunnelCidr(companyCode)`, `hotspotServerAddress(companyCode)`,
  `snmpCommunity(companyCode)`; naming `{alias}-{profile}` for PPPoE/hotspot walled-garden/profile names; fall back to
  global properties when company row absent.
- **Example partitioning:** `companies.tunnel_subnet` = `10.8.10.0/24` (Bedak), `10.8.20.0/24` (Adrinold),
  `10.8.30.0/24` (Beesmart); per-company RADIUS secret; profiles `hsprof-adr` / `pppoe-adr-default`.
- **Acceptance:** two tenants' emitted `.rsc` differ in RADIUS secret/tunnel CIDR/hotspot/SNMP/community/profile names;
  no cross-tenant tunnel IP overlap. Doc verdict: vision's "routing domain" = GAP closed when landed.

#### R-11 — Audit overhaul

- **DDL:** `ALTER TABLE audit_log ADD COLUMN IF NOT EXISTS ip_address VARCHAR(45);`
- **Signatures:** `AuditLogService.log(UserPrincipal p, String module, String action, String description, String accessTo,
  boolean success)` (copies username/station/company; IP from filter-captured holder); replace every `"anonymous"`
  literal (23 in 5 files, §7.6) with `SecurityUtils.getCurrentUser().getUsername()`.
- **Wire into** customers, packages, system users/roles, pppoe, reconciliation, investor, region/location/station,
  provisioning, CustomerDevice, Analytics, notification-providers, IP mapping. Add `LOGOUT` audit in `AuthController`.
- **Optional aspect:** `@Audited(module=…, action=…)` + `AuditAspect` around `@RequestMapping` beans
  (`AuditableOperation` marker interface).
- **Acceptance:** every mutating endpoint writes an audit row with real actor + IP; no `"anonymous"` actors remain.

#### R-16 — Frontend context switcher (frontend repo)

Spec summary: `CompanyContextSwitcher.tsx` (SYSADMIN-only) writes `ibs_company_context` cookie + Redux slice;
`proxy.ts`/`lib/apiClient.ts` attach `X-Company-Context` header per request; server actions for dashboard,
GL, payments, expenses, live sessions accept `companyScope` and forward; roles 01–05 locked to JWT scope.
Pages contract: `getLiveExecutiveDashboardData(companyScope?)`, `getLedgerPostings({companyScope})`,
`getPaymentsLedgerData(companyScope?)`, `getExpenses(companyScope?)`, `getNetworkAnalyticsData(companyScope?)`.
Acceptance: switching recomputes dashboard/GL/payments/expenses/live sessions; non-sysadmin cannot switch.
Also fold R-03 (frontend) — `portal/pppoe/page.tsx:7` must stop loading the whole PPPoE customer directory — into this
item's acceptance (page-level scoping instead of full-directory browse).

### P2

- **R-12 typing residue:** `investor_portal_sessions.investor_id BIGINT` (documented in R-12 above).
- **SecurityUtils arrays alignment:** fold into R-10 (above).
- **PPPoE package browse for role 05:** frontend `portal/pppoe` role gate + backend check as accepted in R-16/R-10.

---

## 13. Validation & Reviewer Notes

- This pass modified **no source or migration files**. Backend `git status` is clean (only `postgres/data/`
  permission-denied warning); frontend working tree carries uncommitted docs (recorded in header).
- Commit SHAs recorded: backend `550cfa35f50f899eab64ecda92885a47cb163594`, frontend
  `ede18a83b9cb1fc900a47cb9396dae82623329d6`.
- Optional build proof: `./mvnw -q -DskipTests compile` may be run by the follow-up session; not run here (static analysis only).
- Reviewer checklist: every verdict cites ≥1 file:line; **no claim without evidence.** The doc does not restate
  baseline claims contradicted by A.0 corrections (the stale "company_code" labelling, `anyRequest().authenticated()`
  applied to network-device routes, or the old role caption are absent above).
- Sanity counts used in this pass: controllers = 39; ScopedQueryService call sites = 4 live + 1 dead; hotspot
  permitAll at SecurityConfig:280; `CMP-BSM-001` literals = backend 3 files (`UnifiedPaymentCallbackService.java:178`,
  `DarajaReconciliationService.java:65`, `CompanyPaymentAccountSeeder.java:45`/ default `CompanyAssignmentCascade.java:31`) +
  frontend pacts/catalog fixtures.

## 14. Post-Exit Handoff

Execute roadmap items R-01…R-17 (backend repo) and the R-16 frontend context-switcher spec (frontend
repo) in an implementation-capable session. The single highest-priority emergency item is **R-17** (privilege
escalation), then the finance exposure items R-03/R-04/R-05, then R-09 for the network routing-domain gap.

---

*Analysis + documentation + remediation spec only. Flagged, not fixed.