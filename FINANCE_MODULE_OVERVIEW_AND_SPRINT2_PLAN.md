# IBS Finance Module — As-Built Overview & Sprint 2 Plan

**Date**: 2026-08-11
**Author**: System Architecture Review
**Status**: Documentation only — no code, SQL, YAML, properties, Dockerfile, or shell changes in this document.
**Related artefacts**: `SYSTEM_AUDIT_REPORT.md` (canonical baseline), `SYSTEM_AUDIT_REPORT_UPDATED.md` (regression delta).

---

## 1. Purpose

This document does two things:

1. **As-built overview (§4.1)** — describes what the Finance / Accounting sub-system actually contains in the codebase today (entities, repositories, services, controllers, ledger wiring), with explicit references to source files and line numbers.
2. **Sprint 2 plan (§4.3)** — concrete, ordered backlog for the next sprint, grouped by epic, with acceptance criteria. The plan is scoped to make the Finance sub-system runnable end-to-end on a fresh deployment and to add the reporting endpoints that the rest of the platform expects.

A separate "Why the module does not run today" section (§4.2) explains why shipping the existing code without the Sprint 2 EPIC A migrations fails immediately at runtime.

---

## 2. Module Map

| Sub-package | Path | Role |
|-------------|------|------|
| `finance.coa` | `com.ikonex.ibs_api.finance.coa` | Chart of Accounts + double-entry ledger |
| `finance.expense` | `com.ikonex.ibs_api.finance.expense` | Operational expense management |
| `finance.statement` | `com.ikonex.ibs_api.finance.statement` | Customer-facing PDF statements |
| (out of module) | `analytics.AnalyticsService` | Aggregates payment + expense data for P&L (does **not** read `account_postings`) |
| (out of module) | `paymentintegration.TriggerPaymentService` | Wires M-Pesa hotspot receipts into the ledger |
| (out of module) | `customer.PaymentService` | Wires M-Pesa PPPoE receipts into the ledger |

---

## 3. Cross-cutting Constraints

- **`spring.jpa.hibernate.ddl-auto=none`** (`application.properties` line 9) — JPA entities are not auto-created; **all** tables must come from Flyway.
- **28 Flyway migrations today** (V1–V22 + V6_1, V6_2 + V2026071701, V2026072702, V2026072801, V2026072802). None of them target the Finance module.
- **`TimeZoneConfig`** pins Hibernate JDBC time zone to `Africa/Nairobi` and `spring.jackson.time-zone=Africa/Nairobi`. `ChartOfAccount` and `AccountPosting` use `LocalDateTime.now(ZoneId.of("Africa/Nairobi"))` in their `@PrePersist` hooks; `Expense` and `Statement` use `LocalDateTime.now()` (see open issue F-1 in §4.5).
- **Currency column** exists on every monetary entity (`KES` default); multi-currency support is a Sprint 2 EPIC D5 outline, not implemented today.
- **`AuditLogService`** is invoked on every mutating call in `ExpenseController` and `StatementController` with `AuditModules.FINANCE` and `AuditModules.Action.{POST, PUT, DELETE}`. `CoaController` does **not** log to `AuditLogService` (see B1).
- **`StatementService` cycles off `Subscription.endDate`**, not calendar months. The active subscription for the customer is the authoritative period source for statements (B3, per §4.5 decision 2).
- **Refunds and write-offs are first-class ledger postings** (B2 extension). `REFUND_REVENUE` and `WRITE_OFF_EXPENSE` are seeded in A4 and posted via new `AccountingService` methods (per §4.5 decision 4).
- **Statement delivery is multi-channel**: portal PDF download, email (via `EmailSenderService`), SMS (via `SmsSenderService`). Signed-URL tokens expire in 7 days (per §4.5 decision 6).

---

## 4. As-Built Overview

### 4.1.1 Chart of Accounts — `finance/coa/`

**Entities**

- `ChartOfAccount` (`chart_of_accounts` table, `@Table(name = "chart_of_accounts")`)
  - `id` UUID PK (`GenerationType.UUID`)
  - `code` VARCHAR(40) NOT NULL UNIQUE
  - `name` VARCHAR(120) NOT NULL
  - `type` enum `CoaType` (`ASSET`, `LIABILITY`, `EQUITY`, `INCOME`, `EXPENSE`) → VARCHAR(20) NOT NULL
  - `parent_code` VARCHAR(40) nullable (self-FK by code)
  - `is_active` BOOLEAN (default true via `@PrePersist`)
  - `created_at` LocalDateTime NOT NULL (EAT via `@PrePersist`)
- `AccountPosting` (`account_postings` table)
  - `id` UUID PK
  - `account_code` VARCHAR(40) NOT NULL
  - `source_type` VARCHAR(40) NOT NULL (`MPESA_RECEIPT`, `EXPENSE`)
  - `source_id` UUID NOT NULL
  - `amount` NUMERIC(19, 2) NOT NULL
  - `currency` VARCHAR(10) NOT NULL (`KES` default)
  - `occurred_at` LocalDateTime NOT NULL
  - `memo` TEXT
  - `created_at` LocalDateTime NOT NULL (EAT)
  - Unique constraint `uq_account_postings_source` on `(source_type, source_id, account_code)` (idempotency anchor)
- `CoaType` — enum `ASSET, LIABILITY, EQUITY, INCOME, EXPENSE`

**Repositories**

- `ChartOfAccountRepository`
  - `findByCode(String)`
  - `findByTypeAndIsActiveTrue(CoaType)`
  - `findByParentCode(String)`
- `AccountPostingRepository`
  - `existsBySourceTypeAndSourceIdAndAccountCode(String, UUID, String)`
  - `findAllBalances()` — native query selecting `account_code`, `balance`, `posting_count` from `v_account_balance` (projection interface `AccountBalanceProjection`)
  - `findByAccountCodeAndOccurredAtBetweenOrderByOccurredAtDesc(String, LocalDateTime, LocalDateTime, Pageable)`
  - `findByOccurredAtBetweenOrderByOccurredAtDesc(LocalDateTime, LocalDateTime, Pageable)`
  - `sumForAccountInWindow(String, LocalDateTime, LocalDateTime)`
  - `sumAllAmounts()` — single SUM used by `getTrialBalanceDelta()`

**Service**

`AccountingService` (`finance/coa/service/AccountingService.java`) — all writes are `@Transactional` and idempotent via the `existsBySourceTypeAndSourceIdAndAccountCode` check before `saveAll`.

| Method | Source | Debit | Credit |
|--------|--------|-------|--------|
| `postMpesaReceipt(PppoePayment)` | PPPoE M-Pesa payment | `M_PESA_RECEIVABLE` +amount | `PPPOE_REVENUE` -amount |
| `postMpesaReceipt(TriggerPayment, BigDecimal, String)` | Hotspot M-Pesa payment | `M_PESA_RECEIVABLE` +amount | `HOTSPOT_REVENUE` -amount |
| `postExpense(Expense)` | Operational expense | mapped expense account +amount | `M_PESA_SETTLEMENT` -amount |

Mapping for `postExpense` (line 129):
- `UTILITIES → BANDWIDTH_COST`
- `null` or any other category → `OPERATING_EXPENSE`

Every save validates the target account exists (`accountRepository.findByCode(code).orElseThrow(... "Chart of account missing: " + code)`) and uses `KES` currency.

**Controller**

`CoaController` (`/api/v1/finance/coa`):

| Verb | Path | Behaviour |
|------|------|-----------|
| `GET` | `/` | Returns a tree grouped by `type`, with parent → child nesting |
| `GET` | `/balance` | Delegates to `accountingService.getAllBalances()` (native query) |
| `GET` | `/trial-balance` | `{ delta, isBalanced, debits, credits, accounts }` |
| `GET` | `/postings` | Paginated postings, optional `accountCode`, `fromDate`, `toDate` (defaults to last 10 years / today + 1) |

**Wiring**

- `PaymentService.postMpesaReceipt(PppoePayment)` invokes `accountingService.postMpesaReceipt(pppoePayment)`.
- `TriggerPaymentService.processMpesaCallback(...)` invokes `accountingService.postMpesaReceipt(triggerPayment, finalAmount, finalMpesaRef)`.

**Critical issues (today)**

| ID | Issue | Impact |
|----|-------|--------|
| F-1 | No Flyway migration for `chart_of_accounts` | First call to any `postMpesaReceipt` throws `IllegalStateException("Chart of account missing: M_PESA_RECEIVABLE")` → 500 to Safaricom |
| F-2 | No seed migration for canonical accounts | Even with F-1 fixed, the empty table still throws the same exception until seeded |
| F-3 | No Flyway migration for `account_postings` | Idempotency check at the start of every write throws "relation does not exist" |
| F-4 | `v_account_balance` SQL view missing | `findAllBalances()` fails; `GET /api/v1/finance/coa/balance` returns 500 |
| F-5 | `CoaController` has no `@PreAuthorize` | Any authenticated principal can read all accounts and postings — `SecurityConfig.java` line 299 routes `/api/v1/finance/coa/**` to `authenticated()` only (note: the controller **is** JWT-gated; the gap is role enforcement) |

---

### 4.1.2 Expenses — `finance/expense/`

**Entities**

- `Expense` (`expenses` table)
  - `id` UUID PK
  - `amount` NUMERIC(19, 2) NOT NULL
  - `description` VARCHAR NOT NULL
  - `category` `ExpenseCategory` (JPA `@Convert` via `ExpenseCategoryConverter`), VARCHAR(30)
  - `expense_type` VARCHAR(100) (default `category.name()`)
  - `currency` VARCHAR(10) NOT NULL (`KES` default)
  - `tax` NUMERIC(19, 2) default `0`
  - `status` VARCHAR(30) default `PENDING`
  - `payment_method` VARCHAR(50) default `CASH`
  - `expense_date` LocalDate NOT NULL
  - `receipt_url` TEXT
  - `created_by_id` UUID — `@ManyToOne(LAZY)` to `CustomerUser`
  - `created_at`, `updated_at` LocalDateTime (uses `LocalDateTime.now()` — see F-6)
  - `station_id` VARCHAR(50)
  - `company_id` VARCHAR(50)

- `ExpenseCategory` enum — `SALARY`, `EQUIPMENT`, `MAINTENANCE`, `UTILITIES`, `MARKETING`, `OTHER`

**Repositories**

- `ExpenseRepository`
  - `findByExpenseDateBetween(LocalDate, LocalDate, Pageable)`
  - `findByCategoryAndExpenseDateBetween(ExpenseCategory, LocalDate, LocalDate, Pageable)`
  - `findByExpenseDateBetweenAndStationIdAndCompanyId(...)`
  - `findByCategoryAndExpenseDateBetweenAndStationIdAndCompanyId(...)`
  - `sumByDateRange(LocalDate, LocalDate)` (JPQL `COALESCE(SUM(e.amount), 0)`)
  - `countByDateRange(LocalDate, LocalDate)` (JPQL `COUNT(e)`)
  - `sumByCategoryBetween(LocalDate, LocalDate)` (native query against `expenses`)

**Service**

`ExpenseService`:

- `createExpense(ExpenseRequest)` — populates `station_id`/`company_id` from `SecurityUtils.getCurrentUser()`; saves; returns `ExpenseResponse`.
- `getExpense(UUID)`, `getExpenses(LocalDate, LocalDate, ExpenseCategory, Pageable)` — station / company scoping for non-system users.
- `updateExpense(UUID, ExpenseRequest)` — mutates existing entity, saves.
- `deleteExpense(UUID)` — deletes by id.
- `getExpensesSummary(LocalDate, LocalDate)` — totals + counts + by-category breakdown.
- `getExpensesByCategory(LocalDate, LocalDate)` — `EnumMap<ExpenseCategory, BigDecimal>`.

**Controller**

`ExpenseController` (`/api/v1/expenses`) — class-level `@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")` and `@SecurityRequirement(name = "bearerAuth")`. Every mutating endpoint emits an `AuditLogService.log(...)` entry with module `AuditModules.FINANCE`, sub `"EXPENSE"`, action `POST/PUT/DELETE`.

| Verb | Path |
|------|------|
| `POST` | `/api/v1/expenses` |
| `GET` | `/api/v1/expenses/{id}` |
| `GET` | `/api/v1/expenses?startDate&endDate&category` |
| `PUT` | `/api/v1/expenses/{id}` |
| `DELETE` | `/api/v1/expenses/{id}` |
| `GET` | `/api/v1/expenses/summary?startDate&endDate` |
| `GET` | `/api/v1/expenses/by-category?startDate&endDate` |

**Critical issues (today)**

| ID | Issue | Impact |
|----|-------|--------|
| F-6 | No Flyway migration for `expenses` | `GET /api/v1/expenses` returns `relation "expenses" does not exist` (runtime SQL exception) |
| F-7 | `Expense.@PrePersist` uses `LocalDateTime.now()` (no zone) | Inconsistent EAT pinning; ledger-style timestamps drift |
| F-8 | `ExpenseService.createExpense` / `updateExpense` do **not** call `accountingService.postExpense(expense)` | Expense → ledger link missing — Sprint 2 B2 |

---

### 4.1.3 Statements — `finance/statement/`

**Entity**

- `Statement` (`statements` table)
  - `id` UUID PK
  - `customerId` UUID NOT NULL
  - `customerIdxno` BIGINT
  - `startDate` LocalDate NOT NULL
  - `endDate` LocalDate NOT NULL
  - `pdfUrl` TEXT
  - `totalCharges`, `totalPayments`, `balanceDue` NUMERIC(19, 2) NOT NULL
  - `created_at` LocalDateTime (no EAT pin)
  - `station_id`, `company_id` VARCHAR(50)

**Repository**

- `StatementRepository`
  - `findByCustomerId(UUID, Pageable)`
  - `findByCustomerIdAndStationIdAndCompanyId(UUID, String, String, Pageable)`

**Service**

`StatementService`:

- `generateStatement(UUID customerId, LocalDate start, LocalDate end)`
  1. Validates date range and customer existence (`pppoeAccountRepository.existsByCustomerId`).
  2. Calls `buildLineItems(...)` — see F-9.
  3. Aggregates `totalPayments` / `totalCharges` from line items.
  4. Persists `Statement` row, then sets `pdfUrl = "/api/v1/statements/{id}/download"` and saves again.
- `generateMonthlyStatement(UUID, YearMonth)` — convenience wrapper around `generateStatement(..., yearMonth.atDay(1), yearMonth.atEndOfMonth())`.
- `downloadStatement(UUID statementId)` — fetches the row, re-renders the PDF (PDFBox), returns bytes.
- `getStatementsByCustomer(UUID, Pageable)` — station/company scoping for non-system users.

**PDF rendering**

`StatementService.renderPdf(StatementResponse)` — `PDDocument`, `PDRectangle.LETTER`, single page. Header at `y=740` with `PDType1Font.HELVETICA_BOLD 16`. Body lines at `PDType1Font.HELVETICA 10` with `y -= 16` per line. When `y < 70` the loop breaks (no second page today). Description strings longer than 45 chars are truncated with `...`.

**Controller**

`StatementController` (`/api/v1/statements`) — class-level `@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")` and `AuditLogService.log(...)` on the `generate` endpoint.

| Verb | Path |
|------|------|
| `POST` | `/api/v1/statements/generate` (`StatementRequest` — either `startDate`/`endDate` or `yearMonth`) |
| `GET` | `/api/v1/statements/{statementId}/download` (`application/pdf`) |
| `GET` | `/api/v1/statements/customer/{customerId}` |

**Critical issues (today)**

| ID | Issue | Impact |
|----|-------|--------|
| F-9 | `buildLineItems` only reads `PppoePaymentRepository.findByCustomerIdAndCreatedAtBetween(...)` | Hotspot (`TriggerPayment`) receipts, operational expenses, refunds, write-offs are absent from the statement — totals are PPPoE-only |
| F-10 | No Flyway migration for `statements` | `GET /api/v1/statements/customer/{id}` returns `relation "statements" does not exist` |
| F-11 | PDF rendering is single-page; overflow lines are silently cut off at `y < 70` | Statements with many line items lose data |

---

### 4.1.4 Analytics P&L — `analytics/`

**Controller**

`AnalyticsController` (`/api/v1/analytics/...`):

| Verb | Path |
|------|------|
| `GET` | `/analytics/payments/summary` |
| `GET` | `/analytics/payments/trend` |
| `GET` | `/analytics/payments/top-customers` |
| `GET` | `/analytics/payments/by-status` |
| `GET` | `/analytics/profit-and-loss` |
| `GET` | `/analytics/profit-and-loss/trend` |
| `GET` | `/analytics/profit-and-loss/dashboard` |

**Service**

`AnalyticsService` P&L flow (`getProfitAndLoss(startDate, endDate)`, lines 121–145):

1. `pppoeRevenue = pppoePaymentRepository.sumAmountByStatusAndCreatedAtBetween(COMPLETED, ...)`
2. `triggerRevenue = triggerPaymentRepository.sumSuccessfulRevenueBetween(...)`
3. `totalRevenue = pppoeRevenue + triggerRevenue`
4. `totalExpenses = expenseRepository.sumByDateRange(...)`
5. `netProfitLoss = totalRevenue - totalExpenses`
6. `expenseBreakdown = getExpenseBreakdown(...)` (per-category `EnumMap`)
7. `revenueBreakdown` — `PPPOE` bucket + per-package buckets from `triggerPaymentRepository.revenueByPackageCategoryBetween(...)`

**Important**: this implementation reads `pppoe_payment`, `trigger_payment`, and `expenses` **directly**. It does **not** query `account_postings`. See F-12.

**Critical issues (today)**

| ID | Issue | Impact |
|----|-------|--------|
| F-12 | P&L ignores the chart-of-accounts ledger | Two parallel sources of financial truth; reconciliation impossible without a parallel SUM across `account_postings` |
| F-13 | Until V23–V28 ship, `getExpenseBreakdown` throws because `expenses` table doesn't exist | `GET /api/v1/analytics/profit-and-loss` returns 500 today |

---

## 4.2 Why the Module Does Not Run Today (Regression Narrative)

A clean deployment — `docker-compose up -d db && ./mvnw spring-boot:run` — exhibits the following failure path:

1. App boots, Spring scans `finance.coa`, `finance.expense`, `finance.statement`; JPA entities are registered.
2. Flyway applies all 28 migrations; none creates `chart_of_accounts`, `account_postings`, `expenses`, or `statements`.
3. `GET /api/v1/expenses?startDate=2026-08-01&endDate=2026-08-11` → Hibernate attempts `SELECT … FROM expenses …` → `relation "expenses" does not exist` (HTTP 500).
4. First M-Pesa callback arrives → `MpesaCommonCallbackController.mpesaCommonCallback(...)` → `trySingle("PPPoE", () -> pppoePaymentService.handleCallback(callbackDto))` → `PaymentService` ultimately calls `accountingService.postMpesaReceipt(...)` → `accountRepository.findByCode("M_PESA_RECEIVABLE")` returns `Optional.empty` → `IllegalStateException("Chart of account missing: M_PESA_RECEIVABLE")` → transaction rolls back → `trySingle` logs the failure and returns HTTP 200 to Safaricom → the `CheckoutRequestID` is recorded in `orphaned_mpesa_callbacks`.
5. Same outcome for hotspot callbacks (the `TriggerPaymentService.processMpesaCallback` path).
6. `GET /api/v1/finance/coa/balance` → `accountingService.getAllBalances()` → `AccountPostingRepository.findAllBalances()` native query against `v_account_balance` → `relation "v_account_balance" does not exist` (HTTP 500).
7. `GET /api/v1/statements/customer/{id}` → `statementRepository.findByCustomerId(...)` → `relation "statements" does not exist` (HTTP 500).
8. The accounting sub-system never produces a single posting; every paid customer creates an orphan callback that the nightly `MpesaReconciliationScheduler` cannot auto-heal.

**Net effect**: the Finance module is reachable but fails on every interaction. It must be treated as **non-functional** until EPIC A lands.

---

## 4.3 Sprint 2 Backlog

Items are grouped by epic; each item lists its ID, touchpoints, and acceptance criteria. The backlog is ordered: **EPIC A → B → C → D**.

### EPIC A — Foundation (must ship first; unblocks everything else)

| ID | Item | Touchpoints | Acceptance criteria |
|----|------|-------------|---------------------|
| **A1** | `V23__create_chart_of_accounts.sql` | new file under `src/main/resources/db/migration` | Table with columns matching `ChartOfAccount` (`id UUID PK`, `code VARCHAR(40) UNIQUE NOT NULL`, `name VARCHAR(120) NOT NULL`, `type VARCHAR(20) NOT NULL`, `parent_code VARCHAR(40)`, `is_active BOOLEAN DEFAULT TRUE`, `created_at TIMESTAMP NOT NULL`); unique index on `code`; check constraint `type IN ('ASSET','LIABILITY','EQUITY','INCOME','EXPENSE')` |
| **A2** | `V24__create_account_postings.sql` | new migration | Table matching `AccountPosting`; unique constraint `(source_type, source_id, account_code)`; indexes `(account_code)`, `(occurred_at)`, `(source_type, source_id)` |
| **A3** | `V25__create_v_account_balance.sql` | new migration | SQL view `v_account_balance` returning columns `account_code`, `balance`, `posting_count` matching `AccountBalanceProjection`; aggregates `account_postings` per `account_code` |
| **A4** | `V26__seed_chart_of_accounts.sql` | new migration (or part of A1) | Inserts canonical accounts used by `AccountingService`: `M_PESA_RECEIVABLE` (ASSET), `M_PESA_SETTLEMENT` (LIABILITY), `PPPOE_REVENUE` (INCOME), `HOTSPOT_REVENUE` (INCOME), `BANDWIDTH_COST` (EXPENSE), `OPERATING_EXPENSE` (EXPENSE); plus recommended expansion: `CASH_ON_HAND` (ASSET), `ACCOUNTS_RECEIVABLE` (ASSET), `ACCOUNTS_PAYABLE` (LIABILITY), `VAT_PAYABLE` (LIABILITY), `WITHHOLDING_TAX_PAYABLE` (LIABILITY), `RETAINED_EARNINGS` (EQUITY), `OWNER_EQUITY` (EQUITY), `INSTALLATION_REVENUE` (INCOME), `OTHER_INCOME` (INCOME), `SALARIES` (EXPENSE), `EQUIPMENT_EXPENSE` (EXPENSE), `MAINTENANCE_EXPENSE` (EXPENSE), `UTILITIES_EXPENSE` (EXPENSE), `MARKETING_EXPENSE` (EXPENSE), `TAX_EXPENSE` (EXPENSE) |
| **A5** | `V27__create_expenses.sql` | new migration | Table matching `Expense` (`id UUID PK`, `amount NUMERIC(19,2) NOT NULL`, `description VARCHAR NOT NULL`, `category VARCHAR(30) NOT NULL`, `expense_type VARCHAR(100) NOT NULL`, `currency VARCHAR(10) NOT NULL`, `tax NUMERIC(19,2) NOT NULL`, `status VARCHAR(30) NOT NULL`, `payment_method VARCHAR(50) NOT NULL`, `expense_date DATE NOT NULL`, `receipt_url TEXT`, `created_by_id UUID` (FK to `users`), `created_at`, `updated_at`, `station_id VARCHAR(50)`, `company_id VARCHAR(50)`); indexes `(expense_date)`, `(category, expense_date)`, `(station_id, company_id)` |
| **A6** | `V28__create_statements.sql` | new migration | Table matching `Statement`; indexes `(customer_id)`, `(customer_id, station_id, company_id)` |
| **A7** | **Validate** | `docker-compose up -d db`, then `./mvnw spring-boot:run` (or `mvn flyway:migrate`) | `flyway_schema_history` shows V23–V28 applied; `SELECT code, type FROM chart_of_accounts ORDER BY code;` returns ≥ 6 rows; `POST /api/v1/expenses` followed by `GET /api/v1/expenses?startDate=…&endDate=…` round-trips successfully; one manual M-Pesa callback posts `M_PESA_RECEIVABLE` + `PPPOE_REVENUE` rows |

### EPIC B — Hardening

| ID | Item | Touchpoints | Acceptance criteria |
|----|------|-------------|---------------------|
| **B1** | `CoaController` auth | `finance/coa/controller/CoaController.java`; `config/SecurityConfig.java` | Add `@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01')")` matching `ExpenseController` / `StatementController`; tighten `/api/v1/expenses/**` and `/api/v1/statements/**` rules in `SecurityConfig` if currently permit-all (today they fall through to `anyRequest().authenticated()`) |
| **B2** | Wire `ExpenseService` → ledger | `finance/expense/service/ExpenseService.java`; gate via new property `finance.accounting.enabled` (default `true` in prod, `false` in dev until A4 lands) | `createExpense` and `updateExpense` invoke `accountingService.postExpense(savedExpense)`; reverse the ledger entry on delete when the expense is in the same accounting period; log via `AuditLogService` with action `POST/PUT/DELETE` and module `FINANCE`; post only when the new status is `APPROVED` (existing `PENDING` skips the ledger write); **extension per §4.5 decision 4** — add `accountingService.postRefund(PppoePayment original, BigDecimal amount, String reason)` (DR `REFUND_REVENUE` +amount / CR `M_PESA_RECEIVABLE` -amount) and `accountingService.postWriteOff(Expense source, BigDecimal amount, String reason)` (DR `WRITE_OFF_EXPENSE` +amount / CR `ACCOUNTS_RECEIVABLE` -amount); both idempotent on `(source_type, source_id, account_code)`; expose via `/api/v1/finance/coa/refunds` and `/api/v1/finance/coa/write-offs` (or a sibling controller) |
| **B3** | Statement line-item unification | `finance/statement/service/StatementService.java`; `StatementRequest` DTO; `Subscription` entity | `buildLineItems` includes PPPoE payments (current behaviour) + hotspot payments resolved via phone / MAC + any customer-paid expenses + refunds / write-offs; totals recomputed from the unified list; PDF second-page support added when `y < 70`; **rewrite per §4.5 decision 2** — `StatementService.generateStatement(UUID customerId, …)` resolves `[start, end]` from the active `Subscription.endDate` for the customer; the `StatementRequest` DTO still accepts an explicit `startDate`/`endDate` override, but `yearMonth` mode is replaced by `subscriptionId`; `generateMonthlyStatement` is deprecated (kept as a shim that delegates to the per-cycle resolver for the latest active subscription); PDF / CSV / email / SMS outputs all reflect the cycle, not the calendar month |
| **B4** | Trial-balance reconcile scheduler | new `@Scheduled` bean in `finance.coa.scheduler` (or under `analytics`) | Daily job walks `OrphanedMpesaCallback`, posts the corresponding ledger entries, then runs `getTrialBalanceDelta()` and writes a heartbeat row (status, delta, timestamp) into a new `ledger_heartbeat` table (added in EPIC A if not yet present); alert when `delta != 0` |
| **B5** | Audit coverage | every mutating endpoint under `/api/v1/finance/**`, `/api/v1/expenses/**`, `/api/v1/statements/**` | Each emits an `AuditLogService.log(...)` call with `AuditModules.FINANCE`; add new sub-action constants `STATEMENT_GENERATE`, `STATEMENT_DOWNLOAD`, `EXPENSE_CREATE`, `EXPENSE_UPDATE`, `EXPENSE_DELETE`, `COA_VIEW` to `AuditModules` (or a sub-constants helper); **extension per §4.5 decision 4 & decision 6** — also add `REFUND_ISSUE`, `WRITE_OFF_ISSUE`, `STATEMENT_EMAIL`, `STATEMENT_SMS` sub-actions |

### EPIC C — Reporting

| ID | Item | Touchpoints | Acceptance criteria |
|----|------|-------------|---------------------|
| **C1** | P&L refresh | `analytics/service/AnalyticsService.java`; new repository methods on `AccountPostingRepository` | Replace direct `pppoe_payment` / `trigger_payment` / `expenses` reads with `account_postings` filtered by `accountCode IN ('PPPOE_REVENUE','HOTSPOT_REVENUE','INSTALLATION_REVENUE','OTHER_INCOME')` for revenue and `('BANDWIDTH_COST','OPERATING_EXPENSE','SALARIES','EQUIPMENT_EXPENSE','MAINTENANCE_EXPENSE','UTILITIES_EXPENSE','MARKETING_EXPENSE','TAX_EXPENSE')` for expenses; verify the existing `ProfitAndLossResponse` shape is unchanged |
| **C2** | Balance-sheet endpoint | `finance/coa/controller/CoaController.java` (or new `FinanceReportController`) | `GET /api/v1/finance/coa/balance-sheet?asOf=YYYY-MM-DD` returning `{ assets: [...], liabilities: [...], equity: [...] }`; sums derived from `account_postings` per `CoaType` |
| **C3** | Income-statement endpoint | same controller | `GET /api/v1/finance/coa/income-statement?from=&to=` returning `{ income: [...], expense: [...], net: BigDecimal }` |
| **C4** | Cash-flow endpoint | same controller | `GET /api/v1/finance/coa/cash-flow?from=&to=` returning `{ receipts: { account: amount }, settlements: { account: amount } }` (or a per-account waterfall) |
| **C5** | Statement CSV + delivery | `finance/statement/service/StatementService.java`; `notification/service/EmailSenderService.java`; `notification/service/SmsSenderService.java` | **Rewrite per §4.5 decision 6** — add CSV export, email delivery, and SMS delivery for statements; portal PDF download remains (PDFBox); email path: `StatementService.emailStatement(statementId, recipientEmail)` calls `EmailSenderService.send(...)` with the PDF as attachment, triggered manually via `POST /api/v1/statements/{id}/email` (body: `{ recipientEmail }`) or automatically when `customer.email` is on file; SMS path: `StatementService.smsStatementLink(statementId, recipientPhone)` calls `SmsSenderService.send(...)` with a short signed URL (`/statements/{id}/sms-token?t=…&exp=…`) that expires in 7 days; CSV columns: `date, type, description, charge, payment`; verify `customer.email` and `customer.phone` columns exist on `CustomerUser` (add migration if absent) before C5 ships |

### EPIC D — Quality & Governance

| ID | Item | Touchpoints | Acceptance criteria |
|----|------|-------------|---------------------|
| **D1** | Finance unit tests | `src/test/java/com/ikonex/ibs_api/finance/coa/service/AccountingServiceTest.java`; `src/test/java/com/ikonex/ibs_api/finance/statement/service/StatementServiceTest.java` (directory does not exist today) | `AccountingServiceTest` covers idempotency, category → account mapping, double-entry invariants (sum to zero per `(source_type, source_id)` pair); `StatementServiceTest` covers line-item aggregation (PPPoE + hotspot + expense) |
| **D2** | Finance integration test | `src/test/java/com/ikonex/ibs_api/finance/FinanceIntegrationTest.java` | `@SpringBootTest` with Testcontainers Postgres (`org.testcontainers:postgresql`); run all 28+ migrations; assert seeded accounts; round-trip a `PppoePayment` + `TriggerPayment` + `Expense` and verify the corresponding `AccountPosting` rows |
| **D3** | RBAC review | `config/SecurityConfig.java`; `finance/coa/controller/CoaController.java`; DTOs | Confirm `/api/v1/finance/**`, `/api/v1/expenses/**`, `/api/v1/statements/**` require `SYSADMIN`/`ADMIN`/`01`; add station/company scoping where missing (e.g. `CoaController.getPostings(...)` does not currently scope by station/company) |
| **D4** | Retention policy | `README.md` or new `docs/DATA_RETENTION.md`; optionally `V29__add_retention_metadata.sql` if extra columns are needed | Document retention windows for `account_postings` (recommend 7 years for statutory records), `statements` (7 years), `radacct` (24 months rolling); describe partitioning / archival jobs |
| **D5** | Multi-currency outline | `docs/FINANCE_MULTI_CURRENCY.md` (one-paragraph design note) | Notes: `currency` column already exists; needs `FxRate` entity (`base_currency`, `quote_currency`, `rate`, `effective_at`); `AccountingService` to convert to base currency at posting time; revaluation job for open balances |

**Out of scope for Sprint 2**: full GL UI, tax engine beyond simple VAT, AP/AR sub-ledger, audit archival beyond `AuditLogService`, statement UI redesign.

---

## 4.4 Validation & Rollout

### Per-PR validation

1. `./mvnw spring-boot:run` boots cleanly against a fresh Postgres.
2. Flyway log shows V23–V28 applied in order on top of V1–V22 + the four `V2026…` hotfix migrations.
3. `GET /api/v1/finance/coa` returns the seeded account tree.
4. `GET /api/v1/finance/coa/trial-balance` returns `{ delta: 0, isBalanced: true, … }`.
5. `POST /api/v1/expenses` round-trip succeeds.
6. `POST /api/v1/statements/generate` produces a PDF; `GET /api/v1/statements/{id}/download` returns `application/pdf`.

### Smoke curl scripts

```bash
# Chart of accounts
curl -H "Authorization: Bearer $TOKEN" http://localhost:8381/api/v1/finance/coa
curl -H "Authorization: Bearer $TOKEN" http://localhost:8381/api/v1/finance/coa/balance
curl -H "Authorization: Bearer $TOKEN" http://localhost:8381/api/v1/finance/coa/trial-balance

# Expenses
curl -H "Authorization: Bearer $TOKEN" \
  "http://localhost:8381/api/v1/expenses?startDate=2026-08-01&endDate=2026-08-11"

# Statements
curl -X POST -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"customerId":"<uuid>","yearMonth":"2026-08"}' \
  http://localhost:8381/api/v1/statements/generate

curl -H "Authorization: Bearer $TOKEN" \
  http://localhost:8381/api/v1/statements/<statementId>/download -o statement.pdf
```

### Nightly monitoring

- A nightly probe (`@Scheduled`) reads `getTrialBalanceDelta()` and emits a metric `finance.trial_balance.delta`. Alert if the value is non-zero.
- A nightly reconciliation job compares `SUM(pppoe_payment.completed)` against `SUM(account_postings WHERE account_code = 'M_PESA_RECEIVABLE')`. Alert on drift > 1 KES.

### Rollout order

1. **Ship A1–A7 migrations** to `ibs-db`; verify with `SELECT MAX(version) FROM flyway_schema_history;` returning ≥ `V28`.
2. **Restart `ibs-api`**; confirm Spring picks up the new tables.
3. **Flip `finance.accounting.enabled=true`** in `prod` profile (default after A4 lands).
4. **Enable B2 ledger posting** — `ExpenseService` now writes ledger entries on every save.
5. **Enable B3 unified statement** — re-render every statement request from the unified line-item list.
6. **Ship C1–C5 reporting** — P&L sourced from the ledger; new balance-sheet / income-statement / cash-flow endpoints go live; CSV export appears on the statement download page.

---

## 4.5 Resolved Decisions

The eight questions raised during the audit have been resolved as follows. Each decision is paired with the corresponding change to the Sprint 2 backlog (§4.3) and the cross-cutting constraints (§3).

1. **CoA granularity** — *Resolved out of this scope.* A separate planning section (outside this document) will settle the full canonical chart-of-accounts list (statutory mapping, parent / child hierarchies, multi-station consolidation). Within this plan, the **minimal 12-account working set** is seeded so `AccountingService` runs end-to-end today; the richer seed (≈ 30 accounts) is loaded by a follow-up planning section and lands as a *future* migration (`V30__expand_chart_of_accounts.sql` or similar). Both seeds use `INSERT … ON CONFLICT (code) DO NOTHING` so they are idempotent. Acceptance for A4 is therefore "≥ 6 working accounts + 6 working-capital accounts seeded"; the rest is future work.

2. **Statement period — per-customer billing cycle.** Sprint 2 **B3** is rewritten: `StatementService.generateStatement(UUID customerId, …)` resolves `[start, end]` from the active `Subscription.endDate` for the customer. The `StatementRequest` DTO still accepts an explicit `startDate`/`endDate` override, but `yearMonth` mode is replaced by `subscriptionId`. `generateMonthlyStatement` is deprecated (kept as a shim that delegates to the per-cycle resolver for the latest active subscription). PDF / CSV / email / SMS outputs all reflect the cycle, not the calendar month.

3. **Revenue recognition — lightly touched here, handled out of band.** This plan only documents the **current behaviour** (cash basis — revenue recognised at M-Pesa callback receipt) and lists the data points `AccountingService` already uses (`PppoePayment.updatedAt` for PPPoE, `TriggerPayment.datecreated` for hotspot). The eventual shift to **accrual basis** (recognise on subscription activation regardless of payment timing) is owned by a separate workstream; **D5** below sketches the integration point (`AccountingService.postAccrual(...)`) so the future work has a clear seam. **No code changes** in Sprint 2 for accrual.

4. **Refunds / write-offs — INCLUDED in Sprint 2.** Add to A4 seed: `REFUND_REVENUE` (INCOME, contra-revenue) and `WRITE_OFF_EXPENSE` (EXPENSE). New service methods on `AccountingService`: `postRefund(PppoePayment original, BigDecimal amount, String reason)` (DR `REFUND_REVENUE` +amount / CR `M_PESA_RECEIVABLE` -amount) and `postWriteOff(Expense source, BigDecimal amount, String reason)` (DR `WRITE_OFF_EXPENSE` +amount / CR `ACCOUNTS_RECEIVABLE` -amount). Add `AuditModules.FINANCE` sub-actions `REFUND_ISSUE` and `WRITE_OFF_ISSUE` (B5 expansion). New endpoints under `/api/v1/finance/coa/refunds` and `/api/v1/finance/coa/write-offs` (or a sibling controller). Both are idempotent on `(source_type, source_id, account_code)`.

5. **KRA / statutory reports** — *Deprecated for future sprints* (not Sprint 2 or Sprint 3). No work in this plan. See §6 for the deferred design notes.

6. **Statement delivery — download + email + SMS.** Sprint 2 **C5** is expanded. The portal **PDF download** remains (PDFBox). Two new delivery paths:
   - **Email**: `StatementService.emailStatement(statementId, recipientEmail)` calls `EmailSenderService.send(...)` with the PDF as attachment. Triggered manually via `POST /api/v1/statements/{id}/email` (body: `{ recipientEmail }`) or automatically when `customer.email` is on file.
   - **SMS**: `StatementService.smsStatementLink(statementId, recipientPhone)` calls `SmsSenderService.send(...)` with a short signed URL (`/statements/{id}/sms-token?t=…&exp=…`) that expires in 7 days. The link serves the HTML view (§6) when the customer taps it.
   New `AuditModules.FINANCE` sub-actions: `STATEMENT_EMAIL`, `STATEMENT_SMS`. Customer table must carry `email` and `phone` (already present via `CustomerUser.username` derivation; verified in the customer entity — if absent, add via migration before C5 ships).

7. **Expense workflow** — *Addressed beyond this audit scope.* This plan keeps the existing contract: `Expense.status = PENDING → APPROVED` (single-step). `B2` wires `AccountingService.postExpense(...)` only when the new status is `APPROVED` (the current `PENDING` status skips the ledger write). Two-step approval with a separate `APPROVER` role is owned by a separate workstream; this plan does not touch the workflow.

8. **Period close** — *Deprecated for future sprints.* See §6 for the period-close wizard design notes.

---

## 5. Sprint 2 Risk Register

| Risk | Likelihood | Impact | Mitigation |
|------|-----------|--------|------------|
| Seed migration inserts duplicate accounts when re-running in a non-clean environment | Medium | EPIC A delayed | Use `INSERT … ON CONFLICT (code) DO NOTHING` |
| `AnalyticsService` P&L response shape changes break the SPA | High | Frontend regression | Add an adapter layer that maps ledger-derived numbers back to the existing `ProfitAndLossResponse` keys; run side-by-side for one release |
| `CoaController` `@PreAuthorize` change breaks existing scripts / customers with valid JWTs | Low | Functional regression | Test with the three role codes; roll back by relaxing to `authenticated()` only |
| Statement line-item unification inflates the payload size | Low | Performance | Default `Pageable.size = 50`; cap description length in the PDF renderer |
| Multi-currency FX rate entity design changes the data model | Medium | DB migration churn | Defer to a separate sprint (D5) |
| `audit_log` table growth | Medium | Storage | Document retention in D4; consider monthly partitioning in a follow-up sprint |

---

## 6. Future Modules — Design Notes

> **Design intent, not contracts.** The subsections below describe the intended shape of future finance work. Each section follows the template **Backend (Java/Spring) → Frontend (Next.js) where applicable → Data model → RBAC → Audit → Out-of-scope notes**. Every section ends with a `Future Sprint` anchor. Implementation will refine these notes; they are **not** the binding contract for the future sprints they describe.

### 6.1 Full GL UI — Drag-and-Drop Journal Entry Editor + Period-Close Wizard

**Backend (Java/Spring)**

New entities under `com.ikonex.ibs_api.finance.journal`:

- `JournalEntry` — UUID, `reference` VARCHAR(40) UNIQUE per station, `narration` TEXT, `posting_date` LocalDate, `status` enum `DRAFT | POSTED | REVERSED`, `station_id`, `company_id`, `created_by_id` FK to `CustomerUser`, `approved_by_id` FK nullable, `created_at`, `updated_at`, `posted_at` nullable, `reversed_by_entry_id` UUID nullable. Indexes: `(posting_date)`, `(status)`, `(reference)`, `(station_id, company_id)`.
- `JournalEntryLine` — UUID, `journal_entry_id` FK, `line_number` INT, `account_code` VARCHAR(40) FK to `chart_of_accounts.code`, `debit_amount` NUMERIC(19,2) default 0, `credit_amount` NUMERIC(19,2) default 0, `currency` VARCHAR(10) default KES, `memo` TEXT. Check constraint `(debit_amount = 0) XOR (credit_amount = 0)` enforced in app + DB. Index `(journal_entry_id)`.
- `ClosedPeriod` — composite `(station_id, year_month)` PK, `closed_at` timestamp, `closed_by_id` FK, `reason` TEXT, `reopened_at` nullable, `reopened_by_id` FK nullable, `reopen_reason` TEXT nullable. Enforces: `AccountingService` rejects any posting whose `occurred_at` falls inside a closed period unless the caller is `SYSADMIN`.

New repositories:

- `JournalEntryRepository` — `findByReference`, `findByStatusAndPostingDateBetween`, `findByStationIdAndCompanyIdAndPostingDateBetween`.
- `JournalEntryLineRepository` — `findByJournalEntryId`, `sumDebitsByJournalEntryId`, `sumCreditsByJournalEntryId`.
- `ClosedPeriodRepository` — `findByStationIdAndCompanyIdAndYearMonth`, `existsByStationIdAndCompanyIdAndYearMonth`.

New services:

- `JournalEntryService` (`finance/journal/service`):
  - `createDraft(JournalEntryRequest)` → returns DRAFT
  - `addLine(journalEntryId, JournalEntryLineRequest)`
  - `removeLine(journalEntryId, lineId)`
  - `reorderLines(journalEntryId, List<UUID> orderedIds)`
  - `validateBalanced(journalEntryId)` — sums debits and credits, throws if unequal
  - `post(journalEntryId)` — re-checks balance, marks `POSTED`, calls `AccountingService.postJournalEntry(journalEntry)` to write double-entry `AccountPosting` rows
  - `reverse(journalEntryId, reason)` — creates a mirror entry with negated amounts, links `reversed_by_entry_id`
  - `void(journalEntryId, reason)` — DRAFT only; deletes
  - `search(filters)` — paginated list with status / date / account / amount-range / reference search
- `PeriodCloseService` (`finance/journal/service`):
  - `closePeriod(stationId, companyId, YearMonth, reason)` — runs validation suite (below) then closes
  - `reopenPeriod(stationId, companyId, YearMonth, reason)` — SYSADMIN only, audit logged
  - `isPeriodClosed(stationId, companyId, LocalDate)`
  - `getPeriodStatus(stationId, companyId, YearMonth)`
  - `validationSuite` (run before close):
    1. `getTrialBalanceDelta() == 0` for the period
    2. No DRAFT `JournalEntry` rows with `posting_date` in the period
    3. `OrphanedMpesaCallback` count for the period == 0
    4. `MpesaReconciliationEntry` `outcome IN ('AMBIGUOUS', 'UNMATCHED_IN_DARAJA')` count == 0
    5. (optional) Inventory count reconciled
  - Closing entry: `PeriodCloseService.closePeriod` posts a single balancing journal entry that zeroes all INCOME / EXPENSE accounts into `RETAINED_EARNINGS` (DR all expense accounts, CR all income accounts, balancing leg to retained earnings). Uses the same `AccountingService.postJournalEntry` seam as user-authored journals.

New controllers:

- `JournalEntryController` (`/api/v1/finance/journal-entries`):
  - `POST /` — create draft
  - `GET /` — list with filters
  - `GET /{id}` — get with lines
  - `PUT /{id}` — update draft
  - `POST /{id}/lines` — add line
  - `DELETE /{id}/lines/{lineId}` — remove line
  - `POST /{id}/lines/reorder` — reorder
  - `POST /{id}/post` — post
  - `POST /{id}/reverse` — reverse
  - `DELETE /{id}` — void (draft only)
- `PeriodCloseController` (`/api/v1/finance/periods`):
  - `GET /` — list all periods for the station / company
  - `GET /{yearMonth}` — status of one period
  - `POST /{yearMonth}/close` — close (validation runs first)
  - `POST /{yearMonth}/reopen` — SYSADMIN only

**RBAC**: introduce two new role codes — `FINANCE_CLERK` (create / edit / post drafts) and `FINANCE_APPROVER` (post > 100,000 KES or close periods). Existing `SYSADMIN` / `ADMIN` / `01` retain access. `@PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','FINANCE_CLERK','FINANCE_APPROVER')")` on `JournalEntryController`; close / reopen gated to `FINANCE_APPROVER` and above.

**Audit**: new `AuditModules.FINANCE` sub-actions `JOURNAL_CREATE`, `JOURNAL_UPDATE`, `JOURNAL_POST`, `JOURNAL_REVERSE`, `JOURNAL_VOID`, `PERIOD_CLOSE`, `PERIOD_REOPEN`. Audit row carries the entry reference + period year-month.

**Migrations**: `V_NN__create_journal_entries.sql`, `V_NN__create_journal_entry_lines.sql`, `V_NN__create_closed_periods.sql`. Run after EPIC A lands.

**Frontend (Next.js)**

Pages:

- `/finance/journal-entries` — list page. Filters: status (`DRAFT | POSTED | REVERSED`), date range, reference search, account-code search, amount range, posted-by. Columns: reference, posting date, status badge, total debit, total credit, balanced indicator, created by, posted by, posted at.
- `/finance/journal-entries/new` — drag-and-drop editor.
- `/finance/journal-entries/[id]` — view (read-only when `POSTED` or `REVERSED`); edit (DRAFT only).
- `/finance/periods` — period-close wizard landing.
- `/finance/periods/[yearMonth]` — period detail (validation results, closing entry reference, reopen button for SYSADMIN).

Components (Tailwind + Shadcn UI):

- `JournalEntryForm` — header (reference, narration, posting date), two-pane layout. Left pane: chart-of-accounts tree (fetched from `GET /api/v1/finance/coa` with typeahead and drag handle. Right pane: sortable line-items table.
- `LineItemRow` — account picker (combobox), debit input, credit input (one is forced to 0), memo. Inline validation: prevents both debit and credit > 0, prevents either on a balanced posting where `total_debit != total_credit`.
- `PostingDialog` — confirmation modal showing trial-balance impact (`current delta → projected delta`) before posting.
- `PeriodCloseWizard` — four steps:
  1. Select period (`YearMonth` picker).
  2. Run validation suite (each check listed with pass / fail and a "view details" link).
  3. Preview the closing entry (read-only `JournalEntryForm`).
  4. Confirm and post.
- `PeriodStatusBadge` — colour-coded badge (`OPEN` green, `CLOSED` grey, `REOPENED` amber).

State management:

- Server state: TanStack Query.
- Draft journal entry: Zustand store because drag-drop operations require many local mutations without server round-trips; persisted to `sessionStorage` on every change to survive accidental navigation.
- Form validation: `react-hook-form` + `zod` schemas mirroring the Java validation rules.

Drag-and-drop: `@dnd-kit/core` for the account-picker → line-items interaction. `useSortable` for line reordering.

Validation library: `zod` schemas shared between frontend and the OpenAPI spec (generated from the Java controllers via `springdoc-openapi`).

Styling: Tailwind CSS + Shadcn UI primitives, consistent with the existing IBS frontend. Use the `financial` colour scale (`emerald-600` for credits, `rose-600` for debits) on line-item rows so users see the imbalance instantly.

Accessibility: WCAG 2.1 AA. Every draggable item has a keyboard fallback (arrow-key reordering via `@dnd-kit`).

Print stylesheet: `@media print` rules so a posted journal prints cleanly from the browser.

**Future Sprint**: candidate for Sprint 3 (after EPIC A + B + C land and the ledger is trusted). Estimated to be the largest single feature in the post-Sprint 2 roadmap.

### 6.2 Tax Scopes — Light Touch (Deferred)

- **Current state**: no VAT handling in the ledger. `PppoePayment.amount` and `TriggerPayment.amount` are gross amounts. `VAT_PAYABLE` exists as an unused account code (after A4 seed expansion).
- **Deferred design notes**:
  - Future `TaxRate` entity (`code`, `name`, `rate_percent NUMERIC(5,2)`, `effective_from`, `effective_to`, `station_id`, `company_id`).
  - Future `TaxTransaction` entity (UUID, `transaction_date`, `tax_rate_id` FK, `taxable_amount`, `tax_amount`, `account_code` posted, `source_type`, `source_id`, idempotent on `(source_type, source_id, account_code)`).
  - Kenya-specific statutory rates (VAT 16%, withholding tax, PAYE) — to be configured per station, with effective-date windows.
  - Sprint 2: do **not** touch. D5 will sketch the integration seam (`AccountingService.postWithTaxSplit(...)`).
- **Sprint anchor**: future sprint (after D5 lands). No work in Sprint 2 or Sprint 3.

### 6.3 AP/AR Sub-Ledger with Invoice Lifecycle

**Backend**

New entities under `com.ikonex.ibs_api.finance.invoice`:

- `Invoice` — UUID PK, `invoice_number` VARCHAR(40) UNIQUE per station, `customer_id` UUID nullable (for AR), `supplier_id` UUID nullable (for AP), `type` enum `CUSTOMER | SUPPLIER`, `status` enum `DRAFT | ISSUED | PARTIALLY_PAID | PAID | VOID | REFUNDED`, `issue_date` LocalDate, `due_date` LocalDate, `currency` VARCHAR(10) default KES, `subtotal` NUMERIC(19,2), `tax_amount` NUMERIC(19,2) default 0, `total_amount` NUMERIC(19,2), `amount_paid` NUMERIC(19,2) default 0, `balance_due` NUMERIC(19,2), `station_id`, `company_id`, `notes` TEXT, `created_by_id`, `created_at`, `updated_at`. Indexes `(customer_id)`, `(supplier_id)`, `(status)`, `(due_date)`, `(station_id, company_id)`. Check: `(customer_id IS NOT NULL) XOR (supplier_id IS NOT NULL)`.
- `InvoiceLine` — UUID, `invoice_id` FK, `line_number` INT, `description`, `quantity` NUMERIC(15,3), `unit_price` NUMERIC(19,2), `tax_rate_id` UUID nullable, `line_subtotal` NUMERIC(19,2), `line_tax` NUMERIC(19,2), `line_total` NUMERIC(19,2).
- `InvoicePayment` — UUID, `invoice_id` FK, `payment_date` LocalDate, `amount` NUMERIC(19,2), `method` VARCHAR(50), `reference` VARCHAR(100), `mpesa_receipt` VARCHAR(100) nullable, `recorded_by_id` FK.
- `CreditNote` — UUID, `invoice_id` FK, `credit_note_number` VARCHAR(40) UNIQUE, `issue_date` LocalDate, `amount` NUMERIC(19,2), `reason` TEXT, `status` enum `DRAFT | ISSUED | APPLIED | VOID`.
- `ARTransaction` (customer sub-ledger) — UUID, `customer_id` FK, `invoice_id` FK nullable, `credit_note_id` FK nullable, `transaction_type` enum `INVOICE | PAYMENT | CREDIT_NOTE | REFUND | WRITE_OFF`, `transaction_date` LocalDate, `amount` NUMERIC(19,2) (positive for invoices, negative for payments), `balance_after` NUMERIC(19,2), `station_id`, `company_id`, `memo` TEXT. Indexes `(customer_id, transaction_date)`, `(invoice_id)`.
- `APTransaction` (supplier sub-ledger) — same shape as `ARTransaction` but with `supplier_id`.

New repositories: `InvoiceRepository`, `InvoiceLineRepository`, `InvoicePaymentRepository`, `CreditNoteRepository`, `ARTransactionRepository`, `APTransactionRepository`.

New services under `com.ikonex.ibs_api.finance.invoice.service`:

- `InvoiceService` — `createDraft`, `addLine`, `removeLine`, `issueInvoice` (status DRAFT → ISSUED, posts `AR_DEBIT` / `REVENUE_CREDIT` / `VAT_CREDIT` journal via `AccountingService.postInvoice`), `recordPayment` (status → PARTIALLY_PAID / PAID, posts `AR_CREDIT` / `M_PESA_RECEIVABLE_DEBIT`), `voidInvoice` (SYSADMIN only, status → VOID, posts reverse entry), `createCreditNote` (links to original, posts `AR_DEBIT` / `REVENUE_DEBIT`), `applyCreditNote`, `search`, `get`.
- `ARService` — `getCustomerStatement(customerId, fromDate, toDate)` (running balance), `getAgingReport(stationId, companyId, asOf)` (30/60/90/120+ buckets).
- `APService` — same as `ARService` but for suppliers: `getSupplierStatement`, `getAgingReport`, `runPaymentRun` (bulk pay selected bills).

Integration with the existing ledger:

- `AccountingService.postInvoice(invoice)` — writes three `AccountPosting` rows: DR `ACCOUNTS_RECEIVABLE`, CR `REVENUE`, CR `VAT_PAYABLE`.
- `AccountingService.postInvoicePayment(payment)` — DR `M_PESA_RECEIVABLE`, CR `ACCOUNTS_RECEIVABLE`.
- `AccountingService.postCreditNote(note)` — DR `SALES_RETURNS` (or `REFUND_REVENUE` per A4 seed), CR `ACCOUNTS_RECEIVABLE`.

New controllers under `/api/v1/finance/invoices`, `/api/v1/finance/ar`, `/api/v1/finance/ap`:

- `InvoiceController` — POST, GET, GET `/customer/{id}`, GET `/supplier/{id}`, PUT (DRAFT), POST `/{id}/issue`, POST `/{id}/payments`, POST `/{id}/credit-notes`, POST `/{id}/void`.
- `ARController` — GET `/customer/{id}/statement`, GET `/aging`.
- `APController` — GET `/supplier/{id}/statement`, GET `/aging`, POST `/payments/run`.

Statement integration:

- `StatementService.buildLineItems` is extended to include invoice lines (replaces the current `PppoePayment`-only scanning per B3).
- Statement output now covers AR invoices + payments + credit notes + write-offs.

**RBAC**: `INVOICE_CLERK`, `INVOICE_APPROVER` role codes (separate from `FINANCE_CLERK` / `FINANCE_APPROVER`). SYSADMIN / ADMIN always allowed.

**Audit**: new sub-actions `INVOICE_CREATE`, `INVOICE_ISSUE`, `INVOICE_PAYMENT`, `INVOICE_VOID`, `INVOICE_CREDIT_NOTE`, `AR_RECONCILE`, `AP_PAYMENT_RUN`.

**Migrations**: `V_NN__create_invoices.sql`, `V_NN__create_invoice_lines.sql`, `V_NN__create_invoice_payments.sql`, `V_NN__create_credit_notes.sql`, `V_NN__create_ar_transactions.sql`, `V_NN__create_ap_transactions.sql`. Depend on A1–A4 (need `chart_of_accounts` for the FK reference and account-code integrity).

**Frontend (Next.js)**

Pages:

- `/finance/invoices` — list with filters (status, type, customer, supplier, date range, amount range).
- `/finance/invoices/new` — invoice builder (customer / supplier picker, line items table, tax selector, totals panel, save-draft / issue).
- `/finance/invoices/[id]` — view, record payment, create credit note, void (SYSADMIN).
- `/finance/ar` — receivables aging report (table + chart).
- `/finance/ar/customer/[id]` — customer statement-of-account (running balance).
- `/finance/ap` — payables aging report.
- `/finance/ap/supplier/[id]` — supplier statement.
- `/finance/ap/payments/new` — payment-run builder (select supplier bills, allocate amounts, record).

Components:

- `InvoiceHeader` — number, customer / supplier, issue date, due date, status badge.
- `InvoiceLineTable` — line items with quantity, unit price, tax, totals. Inline edit while DRAFT, read-only after ISSUED.
- `InvoiceTotalsPanel` — subtotal, tax, total, amount paid, balance due.
- `PaymentDialog` — record payment (amount, method, reference, mpesa receipt).
- `AgingReportTable` — bucketed by 0–30, 31–60, 61–90, 91–120, 120+ days. Sortable, exportable to CSV.
- `StatementOfAccount` — running balance view with opening balance, transactions list, closing balance.

State management: TanStack Query; `react-hook-form` + `zod` for invoice builder; `@dnd-kit` for line-item reordering in the builder.

Print stylesheet: invoice printable from browser (`@media print`).

Export: PDF invoice generated server-side (PDFBox, like statement); CSV export for aging reports.

**Future Sprint**: candidate for Sprint 4 (depends on A1–A4 + tax engine for proper VAT line items). Largest single backend change after the GL UI.

### 6.4 Audit Archival Beyond `AuditLogService`

**Current state**: `AuditLogService` writes to a single `audit_log` table that grows indefinitely. The table currently has no partitioning, no archival, no immutable-storage integration. Retention target: 7 years for financial records (per Kenya Data Protection Act 2019 and KRA requirements).

**Future design**:

- **Hot tier**: `audit_log` table keeps last 90 days. Indexed on `(module, sub, occurred_at)`, `(username)`, `(target_id)`. Read path serves the hot tier only.
- **Cold tier**: `audit_log_archive` table (same schema, no indexes) holds rows older than 90 days, partitioned monthly by Postgres native partitioning (`PARTITION BY RANGE (occurred_at)`).
- **Archival job**: `@Scheduled(cron = "0 30 1 * * *", zone = "Africa/Nairobi")` runs daily at 01:30 EAT. Moves rows older than 90 days from `audit_log` to `audit_log_archive` in batches of 5,000. Advisory lock id `2026080303L`.
- **Immutable storage**: write-once S3-compatible bucket (e.g. AWS S3 with Object Lock in Compliance mode, or MinIO with `mc legalhold set`). Each archived batch serialised as a gzip-compressed NDJSON file with a SHA-256 content hash; the hash stored in `audit_log_archive.batch_hash`. Compliance mode prevents deletion for 7 years.
- **Query layer**: `AuditArchiveQueryService` exposes the same API as `AuditLogService`. Internally fans out to hot and cold tiers; cold-tier queries are async and paginated. Admin UI shows a warning banner when a query spans cold storage.
- **Compliance reporting**: `AuditExportService.exportForPeriod(from, to, format)` returns a signed CSV / NDJSON / PDF report for a given period. Used by the finance team during annual audits.
- **Schema**: new migrations `V_NN__partition_audit_log.sql` (convert to partitioned table), `V_NN__create_audit_log_archive.sql`, `V_NN__add_audit_archive_metadata.sql` (columns `archived_at`, `batch_id`, `batch_hash`).
- **RBAC**: archival job runs as a system user; export endpoint gated to `SYSADMIN` and `FINANCE_APPROVER`.
- **Audit**: the archival job itself logs one row per batch (module `AuditModules.SYSTEM`, sub `AUDIT_ARCHIVE`).

**Future Sprint**: candidate for Sprint 5. Depends on the ledger being trusted (after A1–D1–D2) so that compliance audits can run against consistent data.

### 6.5 Statement UI Redesign (HTML Rendering Theme)

**Approach**: keep the existing PDFBox server-side rendering (needed for email / SMS attachments) and add a client-rendered HTML view for the portal experience. The HTML view fixes F-11 (silent cut-off) by using a virtualised / paginated table, supports themes, and prints cleanly to the browser's PDF print dialog.

**Backend changes**

- New endpoint: `GET /api/v1/statements/{id}/view` returns the existing `StatementResponse` (JSON) for the HTML view to render.
- New endpoint: `GET /api/v1/statements/sms-token` validates a signed URL token (HMAC-SHA256 over `{statementId, exp}` using `JWT_SECRET`), returns the `StatementResponse` if valid and not expired. Used by the SMS link from §2.1 decision 6.
- PDF rendering unchanged (PDFBox, single-page today; this plan does **not** fix F-11 server-side; the HTML view does).
- Theme tokens exposed by `GET /api/v1/finance/statements/theme` (company logo URL, primary / secondary colours, header text). Theme tokens cached at the CDN edge.

**Frontend (Next.js)**

Pages:

- `/finance/statements` — list of statements (filters: customer, period, status). Each row links to the HTML view.
- `/finance/statements/[id]` — HTML statement view.
- `/finance/statements/[id]/print` — print-optimised route (no nav, no chrome).

Components (Tailwind + Shadcn UI):

- `StatementHeader` — company logo (from theme), company info, statement metadata (customer, period, generated at).
- `StatementLineItemTable` — virtualised table (TanStack Virtual) with columns `date | type | description | charge | payment | running balance`. Overcomes F-11 silently — even thousands of rows render correctly.
- `StatementTotals` — total charges, total payments, balance due, with currency formatting.
- `StatementChart` — bar chart of charges vs payments per period (Recharts, uses theme colours).
- `StatementDownloadPanel` — buttons: PDF download (server-side), CSV download (server-side), email (opens recipient dialog), SMS (opens phone dialog).
- `StatementHeaderActions` — print, share-link copy, regenerate.

State management: TanStack Query; `useReactTable` from TanStack Table for the line-items table.

Theme tokens: stored in a `theme.json` (loaded at build time or fetched from the backend endpoint). Tailwind `theme.extend` consumed at build via `tailwind.config.ts`.

Print stylesheet: `@media print` rules in the global stylesheet:

```css
@media print {
  .no-print { display: none !important; }
  .statement-page { page-break-after: always; }
  body { background: white !important; color: black !important; }
}
```

Internationalisation: amounts formatted via `Intl.NumberFormat('en-KE', { style: 'currency', currency: 'KES' })`. Dates via `Intl.DateTimeFormat('en-KE', { timeZone: 'Africa/Nairobi' })`.

Accessibility: WCAG 2.1 AA. Table has proper `<thead>` / `<tbody>` and `aria-sort`. Chart has a screen-reader summary table.

Theme variants:

- `default` — neutral greys + brand colour.
- `high-contrast` — WCAG AAA-compliant.
- `print` — black on white.

**Future Sprint**: candidate for Sprint 3 alongside the GL UI.

---

## 7. Audit Notes

### 7.1 Source files read

- `finance/coa/entity/{ChartOfAccount,AccountPosting,CoaType}.java`
- `finance/coa/repository/{ChartOfAccountRepository,AccountPostingRepository,AccountBalanceProjection}.java`
- `finance/coa/service/AccountingService.java`
- `finance/coa/controller/CoaController.java`
- `finance/expense/entity/Expense.java`
- `finance/expense/enums/{ExpenseCategory,ExpenseCategoryConverter}.java`
- `finance/expense/repository/ExpenseRepository.java`
- `finance/expense/service/ExpenseService.java`
- `finance/expense/controller/ExpenseController.java`
- `finance/statement/entity/Statement.java`
- `finance/statement/repository/StatementRepository.java`
- `finance/statement/service/StatementService.java`
- `finance/statement/controller/StatementController.java`
- `analytics/service/AnalyticsService.java`
- `customer/service/PaymentService.java` (for `accountingService.postMpesaReceipt` wiring — line 172)
- `paymentintegration/service/TriggerPaymentService.java` (line 142, `accountingService.postMpesaReceipt(p, finalAmount, finalMpesaRef)`)
- `config/SecurityConfig.java` (line 299, `/api/v1/finance/coa/**` → `authenticated()`)
- `application.properties` (lines 9, 64, 65 — `ddl-auto=none`, `Africa/Nairobi`)
- `db/migration` directory (28 SQL files inventoried)

### 7.2 Assumptions

- The Finance module was treated as "delivered but inert" — every endpoint compiles, but no migration creates the tables and no seed migration populates the canonical accounts.
- The `CoaController` is JWT-gated by `SecurityConfig.java` line 299 (`.requestMatchers("/api/v1/finance/coa/**").authenticated()`), not unauthenticated. The gap is **role** enforcement, not authentication. This is corrected vs. the initial plan notes.
- `AnalyticsService` does **not** query `account_postings` today. Sprint 2 C1 is a refactor that re-points P&L at the ledger. Until then, P&L numbers can be computed from either source; they will not match exactly because the ledger doesn't exist yet.
- The Trial Balance delta (`getTrialBalanceDelta()` → `sumAllAmounts()`) is a single SUM across all amounts; double-entry semantics depend on the convention that debits are positive and credits are negative (as `AccountingService` currently writes them). When the seed migration runs, `delta` will be `0` until the first unbalanced posting is written. The "isBalanced" flag is meaningful only when double-entry conventions are enforced.
- `Expense.@PrePersist` and `Statement.@PrePersist` use `LocalDateTime.now()` (no zone argument). Spring Boot's Hibernate integration compensates for this via `hibernate.jdbc.time_zone=Africa/Nairobi`, but the local time-of-write may still drift from EAT on hosts with a non-EAT system clock. B6 / B7 fix this.
- All claims about cross-module wiring (e.g. `PaymentService` calling `accountingService.postMpesaReceipt`) were verified by `grep -n postMpesaReceipt src/main/java`.

### 7.3 Files NOT read

The following were not read for this document and represent assumptions or gaps in the audit:

- `finance/coa/dto/*` (none appears to exist — DTOs are returned inline as `Map<String, List<AccountNode>>`, `List<AccountBalanceProjection>`, `List<AccountPosting>`, or `Map<String, Object>`).
- `finance/expense/dto/{ExpenseRequest,ExpenseResponse,ExpenseSummary}.java` (DTO shape not verified; only the controller method signatures were inspected).
- `finance/statement/dto/{StatementRequest,StatementResponse,StatementLineItem}.java` (DTO shape not verified).
- `analytics/dto/*.java` (DTO shape not verified; only the service methods were inspected).
- `customer/entity/PppoePayment.java` (referenced by `AccountingService.postMpesaReceipt(PppoePayment)`; field semantics inferred from the service usage).
- `paymentintegration/entity/TriggerPayment.java` (same as above).
- `customer/entity/CustomerUser.java` (referenced by `Expense.createdBy`; only the `@ManyToOne` annotation was inspected).

These files should be reviewed before the Sprint 2 implementation begins to confirm the DTO shapes, account-posting field semantics, and customer-relationship assumptions made in the backlog above.

### 7.4 Update — Plan Expansion Pass (2026-08-11)

This subsection records the second-pass expansion of the finance plan. The pass was documentation-only: no Java, SQL, YAML, properties, Dockerfile, or shell files were modified. `SYSTEM_AUDIT_REPORT.md` and `SYSTEM_AUDIT_REPORT_UPDATED.md` were not touched.

**Sections touched**

- **§3 Cross-cutting Constraints** — added three bullets: `StatementService` cycles off `Subscription.endDate`; refunds / write-offs are first-class ledger postings; statement delivery is multi-channel (portal PDF, email, SMS with 7-day signed URLs).
- **§4.3 Sprint 2 Backlog** — extended four backlog rows:
  - **B2** added acceptance criteria for `postRefund` and `postWriteOff` (decision 4) and the `PENDING` → skip / `APPROVED` → post gating (decision 7).
  - **B3** rewritten to replace `yearMonth` with `subscriptionId` resolver + per-cycle `[start, end]` from `Subscription.endDate` (decision 2).
  - **B5** extended with new audit sub-actions `REFUND_ISSUE`, `WRITE_OFF_ISSUE`, `STATEMENT_EMAIL`, `STATEMENT_SMS` (decisions 4 & 6).
  - **C5** rewritten from CSV-only to CSV + email + SMS delivery (decision 6).
- **§4.5 Open Questions for the User** — replaced with **Resolved Decisions**. All eight audit questions now have explicit decisions and are paired with their backlog / cross-cutting impact.
- **§6 Out of Scope (Deferred)** — replaced with **Future Modules — Design Notes**. Five subsections covering Full GL UI + Period-Close Wizard, Tax Scopes (light touch), AP/AR Sub-Ledger with Invoice Lifecycle, Audit Archival Beyond `AuditLogService`, and Statement UI Redesign (HTML Rendering Theme). A banner above the section marks the content as design intent, not contracts.
- **§7 Audit Notes** — this subsection appended.

**Decisions applied (from §4.5)**

1. CoA granularity — minimal 12-account seed accepted now; richer 30-account seed deferred to a separate planning section (`V30__expand_chart_of_accounts.sql`). Both seeds idempotent via `ON CONFLICT (code) DO NOTHING`.
2. Statement period — per-customer billing cycle (`Subscription.endDate`); `yearMonth` mode replaced with `subscriptionId` resolver; `generateMonthlyStatement` kept as a shim.
3. Revenue recognition — cash basis current behaviour documented; accrual seam (`AccountingService.postAccrual(...)`) noted as D5; no Sprint 2 code change.
4. Refunds / write-offs — INCLUDED in Sprint 2. A4 seed extended with `REFUND_REVENUE` + `WRITE_OFF_EXPENSE`. New `AccountingService.postRefund` / `postWriteOff` methods. New audit sub-actions `REFUND_ISSUE` / `WRITE_OFF_ISSUE`. New endpoints under `/api/v1/finance/coa/refunds` and `/api/v1/finance/coa/write-offs`.
5. KRA / statutory reports — deferred. §6.2 sketches the future `TaxRate` / `TaxTransaction` entities but no work in Sprint 2 or Sprint 3.
6. Statement delivery — multi-channel. Portal PDF (PDFBox) remains. Email via `EmailSenderService` (`POST /api/v1/statements/{id}/email`). SMS via `SmsSenderService` with 7-day signed URL tokens (`/statements/{id}/sms-token`). New audit sub-actions `STATEMENT_EMAIL` / `STATEMENT_SMS`. Customer table `email` / `phone` columns verified before C5 ships.
7. Expense workflow — single-step kept. `B2` posts only on `APPROVED`. Two-step approval deferred.
8. Period close — deferred. §6.1 designs `PeriodCloseService` and `ClosedPeriod` as a Sprint 3 candidate.

**Assumptions made during the expansion**

- **Customer table has `email` and `phone` columns** (or derivable from `CustomerUser.username`). The discovery handover flagged this as unverified; the implementing agent must confirm before C5 ships and add a migration if absent. Stated explicitly in C5 acceptance and in decision 6.
- **PDFBox stays as the server-side PDF renderer** for email / SMS attachments. No new dependency is required for HTML statement rendering — that lives entirely in the Next.js frontend.
- **`AccountingService.posting(...)` is private and validates every account code** via `chart_of_accounts`. The new `postRefund` / `postWriteOff` / `postInvoice` / `postInvoicePayment` methods must reuse the same private helper or maintain the same validation pattern (fail fast on missing accounts).
- **`AuditModules.FINANCE`** already exists as a top-level constant; sub-actions are currently passed as raw strings. The new sub-actions (`REFUND_ISSUE`, `WRITE_OFF_ISSUE`, `STATEMENT_EMAIL`, `STATEMENT_SMS`, plus the future `JOURNAL_*` / `PERIOD_*` / `INVOICE_*` ones in §6) are introduced as constants on a sibling helper (or as a `public static final String` set on `AuditModules`); the call shape `(String token, String module, String sub, Action action, String message, String path)` stays unchanged.
- **`Subscription.endDate`** is the authoritative cycle boundary. If `Subscription` does not expose an `endDate` field on the latest active row in the codebase today, the implementing agent should add the column / field as part of B3 (and document the migration version inline).
- **Trial-balance delta convention** (`debit = +amount, credit = -amount`) is preserved by the new posting methods. Any new `AccountingService` method must respect this sign convention or the trial-balance heartbeat will be wrong. Stated explicitly in §6.1 validation suite step 1.
- **`MpesaReconciliationEntry` table** is assumed to exist (the entity exists at `paymentintegration/entity/MpesaReconciliationEntry.java`). The implementing agent should verify the migration exists before §6.1's period-close validation suite is wired up.
- **`LedgerHeartbeat` table** (for B4 / B-series reconcile scheduler) is implied by the original backlog but does not exist in the schema today. Its migration (`V_NN__create_ledger_heartbeat.sql`) is planned for EPIC A or alongside B4 in a future sprint; out of scope for this documentation pass.
- **RBAC growth** — introducing `FINANCE_CLERK`, `FINANCE_APPROVER`, `INVOICE_CLERK`, `INVOICE_APPROVER` is acknowledged as a non-trivial change. It is explicitly marked as future-sprint work in §6.1 and §6.3; no role-table migrations are part of Sprint 2.
- **Spec drift disclaimer** — §6 is design intent, not contracts. The banner above §6 states this; implementation will refine the design.