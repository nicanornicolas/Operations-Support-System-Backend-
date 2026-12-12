# Enterprise Master Architecture Specification
## IBS Multi-Company, Investor-Attributed Financial Core, Event-Driven Ledger & Network Orchestration Platform

**Document Version:** 4.0  
**Target Release:** IBS Platform v1.0.0-PROD  
**Author:** Network Software Architect & Lead Master Builder  
**Base Systems Audited:** `SYSTEM_AUDIT_REPORT.md` (Aug 11, 2026), `FINANCE_MODULE_OVERVIEW_AND_SPRINT2_PLAN.md` (Aug 11, 2026), IBS Master Business Requirements Document (BRD).

---

# 1. Executive Architectural Synthesis

### The Core Paradigm Shift
Finance is not an isolated portal page or an afterthought reporting tab. **Finance is the transactional state machine and structural spine of the entire ISP platform.**

The platform handles multi-company operations, multi-investor router ownership, and automated network delivery. Therefore, a single `status` column or flat payment table is completely insufficient. The architecture must explicitly separate, correlate, and reconcile **five distinct operational dimensions**:

$$\text{Operational State} = \text{Financial State} \times \text{Subscription State} \times \text{AAA State} \times \text{Network State} \times \text{Session State}$$

```text
               BUSINESS EVENT / CUSTOMER ACTION
                               │
                               ▼
                    SERVICE ORDER / INVOICE
                               │
                               ▼
               M-PESA / PAYMENT GATEWAY INTENT
                               │
                               ▼
            LEVEL 1: GATEWAY RECONCILIATION (Daraja)
                               │
                               ▼
           LEVEL 2: COMMERCIAL RECONCILIATION (Order/Invoice)
                               │
                               ▼
             DIMENSIONAL GENERAL LEDGER POSTING (CoA)
               (M-Pesa Clearing, AR, Revenue, Tax)
                               │
                 [Payment Settled Event Published]
                               │
                               ▼
                  SERVICE ENTITLEMENT ENGINE
            (Calculates Start/End, Quotas, Speed)
                               │
                               ▼
                 AAA & PROVISIONING ENGINE
          (FreeRADIUS NT/MD5 Hashes, MikroTik Queues)
                               │
                               ▼
              LEVEL 3: SERVICE RECONCILIATION (NOC)
             (radacct, Live Telemetry, Outage Engine)
                               │
                               ▼
           INVESTOR ATTRIBUTION & MAINTENANCE ENGINE
             (Effective-Dated Ownership, 3%/KSh25 Rules)
```

### Key Architectural Principles Locked
1. **Revenue Recognition $\neq$ Cash Collection:** Cash received via M-Pesa is initially posted to `M_PESA_CLEARING` / `DEFERRED_REVENUE`. Service revenue is recognized as entitlement is delivered or on invoice issuance based on configurable revenue recognition policies.
2. **Dimensional General Ledger over Account Explosion:** We will **never** create separate GL accounts for every router, station, or investor (e.g., `4101 Hotspot Revenue Router 001`). Instead, we maintain a clean Chart of Accounts (e.g., `4100 Hotspot Revenue`) and attach **10 immutable dimensions** to every single `account_postings` row.
3. **Decoupled Financial & NOC State Machine:** The NOC never edits the General Ledger directly; it publishes operational facts (`RouterOffline`, `SessionInterrupted`, `UsageRecorded`). Finance consumes these facts to determine financial impacts (e.g., `ServiceCredit`, `OutageCompensation`, `VolumeQuotaBreach`).
4. **Effective-Dated Ownership History:** Routers belong to Investors via `RouterOwnershipHistory` with strict `start_date` and `end_date` bounds. Transferring a router between investors **never rewrites financial history**. Historical payments remain permanently attributed to the investor who owned the device at the moment the service was delivered.
5. **Backend-Enforced Row-Level Security (RLS) & Scope:** An investor or company finance manager must never be able to manipulate query scope via frontend parameters (e.g., `GET /api/revenue?investorId=INV-BDK-009`). Scope (`companyId`, `investorId`, `stationId`) is extracted directly from the authenticated `UserPrincipal` JWT claims and enforced automatically in backend JPA queries.

---

# 2. Organizational Hierarchy & Multi-Company Ownership Model

### 2.1 Multi-Tenant Hierarchy Structure
The platform supports multiple operating ISP companies, shared or dedicated physical infrastructure, and external network investors/partners.

```text
                                PLATFORM
                                   │
         ┌─────────────────────────┼─────────────────────────┐
         │                         │                         │
      COMPANY                   COMPANY                   COMPANY
   CMP-BSM-001               CMP-BDK-001               CMP-ADR-001
   (Beesmart)                 (Bedak)                   (Adrinold)
         │                         │                         │
      REGION                    REGION                    REGION
   REG-KE-COAST              REG-KE-COAST              REG-KE-NAIROBI
         │                         │                         │
     LOCATION                  LOCATION                  LOCATION
 LOC-KE-COAST-MSA          LOC-KE-COAST-MSA          LOC-KE-NAI-WESTLANDS
         │                         │                         │
      STATION                   STATION                   STATION
  STN-BDK-MSA-001           STN-BDK-MSA-002           STN-ADR-WEST-001
         │                         │                         │
      ROUTER                    ROUTER                    ROUTER
  RTR-BDK-MSA-001           RTR-BDK-MSA-002           RTR-ADR-WEST-001
         │                         │                         │
         └─── RouterOwnership ─────┴─── RouterOwnership ─────┘
                     │                         │
                  INVESTOR                  INVESTOR
                INV-BDK-001               INV-BDK-002
```

### 2.2 Strict Naming Conventions
All primary entities carry human-readable, machine-safe, immutable string identifiers alongside UUID primary keys:

* **Company Code:** `CMP-{ALIAS}-{SEQ}` $\rightarrow$ `CMP-BDK-001` (Bedak)
* **Region Code:** `REG-{COUNTRY}-{REGION}` $\rightarrow$ `REG-KE-COAST`
* **Location Code:** `LOC-{COUNTRY}-{REGION}-{CITY}` $\rightarrow$ `LOC-KE-COAST-MSA`
* **Station Code:** `STN-{CMP}-{CITY}-{SEQ}` $\rightarrow$ `STN-BDK-MSA-001`
* **Router Asset Code:** `RTR-{CMP}-{CITY}-{SEQ}` $\rightarrow$ `RTR-BDK-MSA-007`
* **Investor Code:** `INV-{CMP}-{SEQ}` $\rightarrow$ `INV-BDK-004`
* **Agreement Code:** `AGR-{CMP}-{INV}-{SEQ}` $\rightarrow$ `AGR-BDK-INV-004-001`

### 2.3 Company-Scoped Payment Accounts
To eliminate cross-company payment leakage, **M-Pesa Paybills and Till numbers belong to a specific Company**, not the global platform.

```text
Company: CMP-BDK-001 (Bedak)
 ├── PaymentAccount 1: M-Pesa Paybill 174379 (Hotspot / PPPoE)
 └── PaymentAccount 2: M-Pesa Till 987654 (Walk-in Cash/Till)

Company: CMP-BSM-001 (Beesmart)
 └── PaymentAccount 1: M-Pesa Paybill 522522
```

When a customer initiates an STK push or captive portal checkout, the backend resolves the `PaymentAccount` by traversing: `Package` $\rightarrow$ `Station` $\rightarrow$ `Company` $\rightarrow$ `PaymentAccount`. The frontend is **never allowed** to supply the Paybill or Shortcode in the request payload.

---

# 3. The Four-Ledger Architecture & Dimensional General Ledger

The system maintains four distinct, correlated ledgers to provide complete auditability across financial, customer, operational, and partner domains.

```text
┌─────────────────────────────────────────────────────────────────────────────────┐
│ 1. PAYMENT LEDGER (Gateway Truth)                                              │
│    Tracks raw inflows/outflows: M-Pesa Callbacks, Bank Slips, Cash Receipts.    │
├─────────────────────────────────────────────────────────────────────────────────┤
│ 2. CUSTOMER LEDGER (Sub-Ledger: AR & Balance)                                   │
│    Tracks per-customer Invoices, Payments, Credits, Adjustments, Balance.      │
├─────────────────────────────────────────────────────────────────────────────────┤
│ 3. GENERAL LEDGER (Double-Entry Financial Truth)                                │
│    Categorized GL Postings (Assets, Liabilities, Equity, Revenue, Expenses).    │
├─────────────────────────────────────────────────────────────────────────────────┤
│ 4. INVESTOR SUBLEDGER (Contractual Partner Truth)                               │
│    Tracks Attributed Gross Revenue, Maintenance Fees (3%/KSh25), Net Position.  │
└─────────────────────────────────────────────────────────────────────────────────┘
```

### 3.1 Dimensional Posting Schema (`V25__create_dimensional_ledger.sql`)
Every financial posting is written to `account_postings`. It carries **10 mandatory financial dimensions** alongside signed monetary amounts.

```sql
-- Flyway Migration: V25__create_dimensional_ledger.sql

CREATE TABLE chart_of_accounts (
    id UUID PRIMARY KEY,
    code VARCHAR(40) UNIQUE NOT NULL,       -- e.g. 1110, 4100, 7110
    name VARCHAR(120) NOT NULL,
    type VARCHAR(20) NOT NULL,              -- ASSET | LIABILITY | EQUITY | INCOME | EXPENSE | CONTRA_REVENUE
    parent_code VARCHAR(40) REFERENCES chart_of_accounts(code),
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE account_postings (
    id UUID PRIMARY KEY,
    account_code VARCHAR(40) NOT NULL REFERENCES chart_of_accounts(code),
    source_type VARCHAR(40) NOT NULL,       -- MPESA_RECEIPT | INVOICE | EXPENSE | OUTAGE_CREDIT | REVENUE_SHARE
    source_id UUID NOT NULL,               -- FK to trigger_payment, pppoe_payment, invoice, expense, etc.
    amount NUMERIC(19,2) NOT NULL,          -- Signed: (+) Debit, (-) Credit
    currency VARCHAR(10) NOT NULL DEFAULT 'KES',
    occurred_at TIMESTAMP NOT NULL,
    memo TEXT,
    
    -- THE 10 FINANCIAL DIMENSIONS FOR DRILL-DOWN ANALYTICS --
    company_id UUID NOT NULL,
    region_id UUID,
    location_id UUID,
    station_id UUID,
    router_id UUID,
    investor_id UUID,
    service_type VARCHAR(20) NOT NULL,      -- HOTSPOT | PPPOE | ENTERPRISE | INSTALLATION
    package_id UUID,
    customer_id UUID,
    transaction_id UUID,
    
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- Idempotency Guard: Prevents double-posting for the same source transaction and account
CREATE UNIQUE INDEX uq_account_postings_source ON account_postings(source_type, source_id, account_code);

-- High-Performance Dimensional Indexes
CREATE INDEX idx_postings_analytics ON account_postings(company_id, station_id, router_id, investor_id, occurred_at);
CREATE INDEX idx_postings_account_time ON account_postings(account_code, occurred_at);
CREATE INDEX idx_postings_customer ON account_postings(customer_id, occurred_at);

-- Authoritative Account Balance View
CREATE VIEW v_account_balance AS
SELECT 
    company_id,
    account_code,
    SUM(amount) AS balance,
    COUNT(*) AS posting_count
FROM account_postings
GROUP BY company_id, account_code;
```

### 3.2 Master Chart of Accounts Tree (`V26__seed_chart_of_accounts.sql`)

```text
1000 ASSETS
 ├── 1100 Cash & Cash Equivalents
 │    ├── 1110 M-Pesa Clearing Account      (Asset: Unreconciled STK/Paybill Inflows)
 │    ├── 1120 Bank Settlement Account      (Asset: Settled Bank Balance)
 │    └── 1130 Petty Cash / Till            (Asset: Cash on Hand)
 └── 1200 Accounts Receivable               (Asset: Customer Unpaid Invoices)

2000 LIABILITIES
 ├── 2100 Accounts Payable                  (Liability: Upstream Bandwidth / Vendor Bills)
 ├── 2200 Deferred Revenue                  (Liability: Unearned Prepaid Hotspot/PPPoE)
 └── 2300 Investor Payable                  (Liability: Unsettled Partner Net Earnings)

3000 EQUITY
 └── 3100 Retained Earnings / Capital

4000 REVENUE
 ├── 4100 Hotspot Revenue
 │    ├── 4110 Hotspot Time Packages
 │    ├── 4120 Hotspot Data Packages
 │    └── 4130 Hotspot TV / Streaming Packages
 ├── 4200 PPPoE Revenue
 │    ├── 4210 Residential PPPoE
 │    ├── 4220 Business PPPoE
 │    └── 4230 Enterprise PPPoE
 ├── 4300 Installation & Setup Revenue
 └── 4900 Service Credits / Disruption Reversals (Contra-Revenue)

5000 COST OF SERVICE (Direct Network Costs)
 ├── 5100 Upstream Bandwidth Transit (Liquid / Safaricom / SEACOM)
 ├── 5200 Power & Generator Fuel
 └── 5300 Tower Site Rent

6000 OPERATING EXPENSES
 ├── 6100 Office Rent & Utilities
 ├── 6200 Staff Salaries & Commissions
 ├── 6300 SMS & Email Gateway Charges (Africa's Talking)
 └── 6400 Repair & Maintenance Expenses

7000 INVESTOR / PARTNER CHARGES
 ├── 7100 Investor Maintenance Obligations (Expense: Company Fee to Partner)
 ├── 7110 Hotspot 3% Device Maintenance Fee
 └── 7120 PPPoE KSh25 Subscriber Fee
```

### 3.3 M-Pesa Clearing Account (`1110`) Workflow
We **never** post an incoming M-Pesa STK callback directly to `1120 Bank` or `1100 Cash`. STK callbacks confirm that M-Pesa received the transaction, but cash has not yet settled into the bank account.

```text
1. Customer pays KSh 1,000 via M-Pesa STK Push:
   Dr  1110 M-Pesa Clearing              KSh 1,000
     Cr  1200 Accounts Receivable (or 4200 PPPoE Revenue)   KSh 1,000

2. Daily Safaricom Bank Settlement (KSh 100,000 transferred to Bank, KSh 1,500 M-Pesa Fee):
   Dr  1120 Bank Account                 KSh 98,500
   Dr  6300 Payment Gateway Fees          KSh  1,500
     Cr  1110 M-Pesa Clearing              KSh 100,000

ACCOUNTING CONTROL RULE: 
At any point in time, Balance(1110 M-Pesa Clearing) = Total Unsettled M-Pesa Funds in Transit.
Any non-zero variance beyond the 24-hour settlement window automatically flags a Financial Exception.
```

---

# 4. Investor Revenue Share, Rules Engine & Attribution Subledger

### 4.1 Configurable Revenue Share Engine (`RevenueShareAgreement` & `Rule`)
To avoid hardcoding rules (e.g., `maintenance = revenue * 0.03`), the platform implements a dynamic, effective-dated rule engine.

```sql
-- Flyway Migration: V29__create_investor_agreements.sql

CREATE TABLE investor_agreements (
    id UUID PRIMARY KEY,
    agreement_code VARCHAR(50) UNIQUE NOT NULL, -- e.g. AGR-BDK-INV-004-001
    company_id UUID NOT NULL,
    investor_id UUID NOT NULL,
    name VARCHAR(120) NOT NULL,
    effective_start_date DATE NOT NULL,
    effective_end_date DATE,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE', -- ACTIVE | TERMINATED | SUSPENDED
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE revenue_share_rules (
    id UUID PRIMARY KEY,
    agreement_id UUID NOT NULL REFERENCES investor_agreements(id),
    service_type VARCHAR(20) NOT NULL,          -- HOTSPOT | PPPOE | ALL
    calculation_basis VARCHAR(40) NOT NULL,      -- PERCENTAGE_OF_GROSS | FIXED_PER_ACTIVE_SUBSCRIBER | FIXED_PER_SESSION
    rate_value NUMERIC(19,4) NOT NULL,           -- e.g. 0.0300 (for 3%), 25.0000 (for KSh 25)
    currency VARCHAR(10) NOT NULL DEFAULT 'KES',
    is_active BOOLEAN DEFAULT TRUE,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE router_ownership_history (
    id UUID PRIMARY KEY,
    router_id UUID NOT NULL,
    investor_id UUID NOT NULL,
    agreement_id UUID REFERENCES investor_agreements(id),
    start_date TIMESTAMP NOT NULL,
    end_date TIMESTAMP,                         -- NULL indicates current owner
    notes TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_router_ownership_lookup ON router_ownership_history(router_id, start_date, end_date);
```

### 4.2 Investor Maintenance Calculation Logic
The calculation engine operates on two formal formulas:

1. **Hotspot Maintenance Fee Calculation:**
$$\text{Hotspot Fee} = \sum \left( \text{Reconciled Hotspot Gross Revenue for Router}_i \right) \times \text{Rule.rate\_value} \quad (e.g., 3\%)$$

2. **PPPoE Maintenance Fee Calculation:**
$$\text{PPPoE Fee} = \text{Count}\left( \text{Qualifying Active PPPoE Subscribers on Router}_i \right) \times \text{Rule.rate\_value} \quad (e.g., \text{KSh } 25)$$

#### Strict Definition of "Active PPPoE Subscriber" for Investor Billing
An active subscriber for investor maintenance calculations **does not** mean "online at 23:59:59 on month-end." It is defined as:
$$\text{Active PPPoE Subscriber} = \text{Valid Paid Service Entitlement} \land \text{Not Suspended} \land \text{Subscription Active within Billing Window}$$

### 4.3 Immutable Month-End Investor Snapshots (`V30__create_investor_snapshots.sql`)
At 23:59:59 on the last day of the month, `InvestorBillingScheduler` runs to generate immutable financial statements.

```sql
CREATE TABLE investor_billing_snapshots (
    id UUID PRIMARY KEY,
    snapshot_number VARCHAR(50) UNIQUE NOT NULL, -- e.g. SNP-INV-004-2026-08
    company_id UUID NOT NULL,
    investor_id UUID NOT NULL,
    period_year_month VARCHAR(7) NOT NULL,      -- e.g. '2026-08'
    
    -- AGGREGATED METRICS --
    hotspot_gross_revenue NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    hotspot_maintenance_fee NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    active_pppoe_subscribers INTEGER NOT NULL DEFAULT 0,
    pppoe_maintenance_fee NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    total_maintenance_due NUMERIC(19,2) NOT NULL DEFAULT 0.00,
    
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',-- DRAFT | FINALIZED | PAID | VOID
    finalized_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE UNIQUE INDEX uq_investor_period ON investor_billing_snapshots(investor_id, period_year_month);
```

#### Journal Entries for Investor Share:
When an investor statement is finalized, the accounting engine records the company's liability to the partner without altering the gross customer revenue:

```text
Dr  7110 Hotspot 3% Maintenance Expense        KSh 2,400
Dr  7120 PPPoE KSh25 Subscriber Expense        KSh 1,000
  Cr  2300 Investor Payable (INV-BDK-004)                 KSh 3,400
```

---

# 5. Session State Machine, Outage Accounting & Revenue Recognition

### 5.1 The Hotspot Session State Machine

```text
                     PAYMENT_PENDING
                            │
                            ▼ (M-Pesa Callback Success & Reconciled)
                          PAID
                            │
                            ▼ (Entitlement Created & RADIUS Provisioned)
                       PROVISIONING
                            │
                            ▼ (Acct-Start Received from Router)
                         ACTIVE
                            │
      ┌─────────────────────┼─────────────────────┬─────────────────────┐
      │ (User Disconnects)  │ (Router Offline)    │ (Admin Pause)       │ (Time/Data Limit)
      ▼                     ▼                     ▼                     ▼
DISCONNECTED           INTERRUPTED             PAUSED                EXPIRED
      │                     │                     │                     │
      └─────────────────────┴─────────────────────┴─────────────────────┘
                                    │
                                    ▼ (Session Closed & Reconciled)
                                COMPLETED
```

### 5.2 Outage Accounting & Timer Policy Engine
When the NOC detects `ROUTER_OFFLINE` (via `RouterHealthScheduler` / `SnmpTelemetryService`), active sessions are marked as `INTERRUPTED` rather than `EXPIRED`.

The system applies a configurable `SessionAccountingPolicy`:

```text
Scenario: 24-Hour Hotspot Package. Session starts at 10:00. Router dies at 14:00 (4h used).
Router returns at 17:00 (3h outage).

Policy 1: PAUSE (Default)
  - Timer freezes during outage window (3h).
  - Session resumes at 17:00 with 20 remaining hours intact.
  - New Expiry Date = Original Expiry + 3 Hours.

Policy 2: COMPENSATE (Service Credit)
  - Timer runs continuously.
  - Accounting Engine calculates: 3h Outage = KSh 6.25 Service Value.
  - Generates ServiceCredit object & issues a 3h bonus extension or wallet credit.
  - Journal:
    Dr  4900 Service Credits / Disruption Reversals (Contra-Revenue)   KSh 6.25
      Cr  2200 Deferred Revenue / Customer Credit                        KSh 6.25
```

### 5.3 Correlated Operational State Engine
A subscriber is only marked as **`FULLY_CONNECTED`** when all five underlying system states align:

```java
public enum ConnectionState {
    FULLY_CONNECTED,    // Paid + Active Sub + Authorized + Router Online + Session Active
    PAID_BUT_OFFLINE,   // Paid + Active Sub + Authorized + Router Offline (NOC Outage)
    UNAUTHORIZED_SERVICE, // UNPAID/Expired + Session Active (SECURITY ANOMALY!)
    SUSPENDED_UNPAID,   // Unpaid + Expired + Unauthorized + Session Terminated
    PROVISIONING_DELAY  // Paid + Active Sub + Radius Timeout
}
```

If the system detects `Financial == UNPAID` but `Session == ACTIVE`, the NOC automatically raises an `UNAUTHORIZED_SERVICE` alert, and `MaxOctetsWatcher` / RADIUS CoA issues a Packet of Disconnect (UDP 3799) to drop the rogue session.

---

# 6. Backend Security Architecture: Scope-Based Row-Level Security (RLS)

To prevent cross-tenant data leaks and unauthorized multi-investor data access, security is enforced at the JPA/AOP layer via **Scope Scoping**.

### 6.1 JWT Scope Claim Schema
Every JWT issued by `/api/v1/auth/userlogin` includes the user's role and multi-dimensional scope bindings:

```json
{
  "sub": "usr_00042",
  "username": "investor_bdk_004",
  "role": "ROLE_INVESTOR",
  "companyScope": "CMP-BDK-001",
  "investorScope": "INV-BDK-004",
  "regionScope": null,
  "stationScope": null
}
```

### 6.2 Automatic JPA Aspect / Specification Scoping
The frontend is **never trusted** to pass scope filters. The backend automatically injects RLS predicates via `UserPrincipal`:

```java
@Service
@RequiredArgsConstructor
public class ScopedQueryService {

    public Specification<AccountPosting> buildScopeSpecification(UserPrincipal currentUser) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            // 1. Super Admin sees everything across all companies
            if (currentUser.hasRole("ROLE_SUPER_ADMIN")) {
                return cb.conjunction();
            }

            // 2. Company Finance Manager: Restricted to Company ID
            if (currentUser.getCompanyScope() != null) {
                predicates.add(cb.equal(root.get("companyId"), currentUser.getCompanyScope()));
            }

            // 3. Investor: Strictly restricted to assigned Investor ID
            if (currentUser.hasRole("ROLE_INVESTOR")) {
                if (currentUser.getInvestorScope() == null) {
                    throw new AccessDeniedException("Investor user has no bound investor scope");
                }
                predicates.add(cb.equal(root.get("investorId"), currentUser.getInvestorScope()));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
```

If an Investor user attempts to execute `GET /api/v1/finance/postings?investorId=INV-OTHER-999`, the backend detects the mismatch between the parameter and `currentUser.getInvestorScope()` and immediately throws an `HTTP 403 FORBIDDEN`.

---

# 7. Complete Flyway Migration Master Map (V23 – V35)

To achieve this target state without breaking existing migrations, we deploy the following Flyway migrations sequentially:

| Migration File | Description & Purpose |
| :--- | :--- |
| `V23__create_radius_tables.sql` | Standard FreeRADIUS schema (`radcheck`, `radreply`, `radacct`, `radgroupcheck`, `radgroupreply`, `radusergroup`, `radpostauth`, `nas`) + compound performance indexes. |
| `V24__add_package_quota_columns.sql` | Extends `pppoe_packages` and `net_packages` with `idle_timeout_seconds`, `acct_interim_interval_seconds`, `data_cap_mb`, `login_time_window`. |
| `V25__create_dimensional_ledger.sql` | `chart_of_accounts`, `account_postings` with 10 financial dimension columns, `v_account_balance` view. |
| `V26__seed_chart_of_accounts.sql` | Pre-seeds canonical GL accounts (Assets 1000, Liabilities 2000, Equity 3000, Revenue 4000, Cost of Service 5000, Opex 6000, Investor Charges 7000). |
| `V27__create_company_and_payment_accounts.sql` | `companies` table, `payment_accounts` table (Paybills/Tills linked to companies), foreign key links on `stations`. |
| `V28__create_service_orders_and_intents.sql` | `service_orders`, `payment_intents`, `payment_gateway_events` for commercial order reconciliation. |
| `V29__create_investor_agreements.sql` | `investor_agreements`, `revenue_share_rules`, `router_ownership_history`. |
| `V30__create_investor_snapshots.sql` | `investor_billing_snapshots` table for month-end frozen financial statements. |
| `V31__create_outage_and_session_policy_tables.sql` | `network_outages`, `session_accounting_policies`, `service_credits`. |
| `V32__create_daraja_reconciliation_tables.sql` | `mpesa_transaction_status_audit`, `mpesa_reconciliation_entries`. |
| `V33__backfill_dimensional_postings.sql` | Idempotent backfill script creating historical `account_postings` from `trigger_payments` and `pppoe_payments`. |
| `V34__create_expenses_and_statements_tables.sql` | `expenses` and `statements` tables with station/company/investor dimension links. |
| `V35__add_rls_scope_indexes.sql` | Composite DB indexes supporting RLS queries on `(company_id, investor_id, station_id)`. |

---

# 8. Spring Boot Package & Class Architecture Blueprint

The target Java source tree under `com.ikonex.ibs_api` will be organized into clean domain-driven packages:

```text
com.ikonex.ibs_api
├── domain/
│   ├── company/
│   │   ├── entity/ Company.java, PaymentAccount.java
│   │   ├── repository/ CompanyRepository.java, PaymentAccountRepository.java
│   │   └── service/ CompanyService.java, PaymentAccountResolver.java
│   │
│   ├── finance/
│   │   ├── coa/
│   │   │   ├── entity/ ChartOfAccount.java, AccountPosting.java, CoaType.java
│   │   │   ├── repository/ ChartOfAccountRepository.java, AccountPostingRepository.java
│   │   │   ├── service/ AccountingService.java, DimensionalPostingService.java
│   │   │   └── controller/ CoaController.java, LedgerReportingController.java
│   │   │
│   │   ├── investor/
│   │   │   ├── entity/ InvestorAgreement.java, RevenueShareRule.java, RouterOwnershipHistory.java, InvestorBillingSnapshot.java
│   │   │   ├── repository/ InvestorAgreementRepository.java, RouterOwnershipRepository.java, InvestorSnapshotRepository.java
│   │   │   ├── service/ RevenueAllocationEngine.java, InvestorChargeEngine.java, InvestorStatementService.java
│   │   │   ├── scheduler/ InvestorBillingScheduler.java
│   │   │   └── controller/ InvestorStatementController.java
│   │   │
│   │   └── reconciliation/
│   │       ├── entity/ ServiceOrder.java, PaymentIntent.java, PaymentGatewayEvent.java, MpesaReconciliationEntry.java
│   │       ├── service/ CommercialReconciliationEngine.java, DarajaPullReconciliationService.java
│   │       ├── scheduler/ MpesaReconciliationScheduler.java
│   │       └── controller/ ReconciliationController.java
│   │
│   ├── session/
│   │   ├── entity/ HotspotSession.java, SessionAccountingPolicy.java, ServiceCredit.java, NetworkOutage.java
│   │   ├── state/ HotspotSessionStateMachine.java, ConnectionStateResolver.java
│   │   ├── service/ OutageAccountingService.java, SessionEntitlementEngine.java
│   │   └── scheduler/ MaxOctetsWatcher.java, OutageRecoveryScheduler.java
│   │
│   └── radius/
│       ├── coa/
│       │   ├── RadiusCoaClient.java (Pure Java UDP RFC 5176)
│       │   ├── RadiusCoaService.java
│       │   └── CoaResult.java
│       └── service/ RadiusUserService.java, HotspotRadiusService.java (Triple-Password Write)
```

---

# 9. Concrete Implementation Roadmap

```text
===================================================================================
                               PHASED IMPLEMENTATION TIMELINE
===================================================================================
[SPRINT 1: AUG 12 - AUG 18] ──> DB Migrations V23-V27, Company & PaymentAccount,
                                 Triple Password Write (NT/MD5), RadiusCoaClient.

[SPRINT 2: AUG 19 - AUG 25] ──> Dimensional Ledger (V25/V26), AccountingService,
                                 Commercial Reconciliation Engine, M-Pesa Clearing.

[SPRINT 3: AUG 26 - SEP 01] ──> Investor Agreements (V29/V30), RevenueAllocationEngine,
                                 InvestorChargeEngine, Month-End Billing Snapshots.

[SPRINT 4: SEP 02 - SEP 08] ──> Session State Machine, Outage Accounting Policy,
                                 Daraja Pull Reconciliation, RLS Aspect Scoping,
                                 Investor Dashboard & Financial Drill-Down Reports.
===================================================================================
```

### Sprint 1: Foundation, Multi-Auth Passwords & RADIUS CoA (Aug 12 – Aug 18, 2026)
1. Deploy Flyway Migrations `V23` (RADIUS Tables) and `V24` (Package Quota Columns).
2. Implement `Company` and `PaymentAccount` entities (`V27`). Refactor `MpesaService` to resolve Paybills dynamically based on owning company.
3. Register BouncyCastle MD4 provider; update `RadiusUserService` and `HotspotRadiusService` to execute triple-writes (`Cleartext-Password`, `NT-Password`, `MD5-Password`).
4. Implement pure Java UDP `RadiusCoaClient` (RFC 5176) and `RadiusCoaService` on port 3799.

### Sprint 2: Dimensional Ledger & Commercial Reconciliation (Aug 19 – Aug 25, 2026)
1. Deploy Flyway Migrations `V25` (Dimensional Ledger) and `V26` (CoA Seed).
2. Build `ServiceOrder`, `PaymentIntent`, and `PaymentGatewayEvent` entities (`V28`).
3. Refactor `UnifiedPaymentCallbackService` to execute **3-Level Reconciliation**:
   * Level 1: Verify M-Pesa Signature/Callback.
   * Level 2: Match Payment to `ServiceOrder` / `Invoice`.
   * Level 3: Post double-entry postings to `account_postings` via `AccountingService` (Debit `1110 M_PESA_CLEARING`, Credit `4100/4200 REVENUE` with all 10 dimensions populated).
4. Publish `PaymentSettledEvent` to trigger downstream `ProvisioningEngine` & RADIUS activation.

### Sprint 3: Investor Revenue Share & Attribution Engine (Aug 26 – Sep 01, 2026)
1. Deploy Flyway Migrations `V29` (Investor Agreements & Router Ownership) and `V30` (Billing Snapshots).
2. Implement `RevenueAllocationEngine` to attribute revenue per transaction using `RouterOwnershipHistory`.
3. Implement `InvestorChargeEngine` to evaluate 3% Hotspot and KSh 25 PPPoE rules dynamically from `revenue_share_rules`.
4. Build `InvestorBillingScheduler` to run at month-end, compute statements, and freeze historical records in `investor_billing_snapshots`.

### Sprint 4: Session State Machine, Outage Accounting & RLS Scoping (Sep 02 – Sep 08, 2026)
1. Deploy Flyway Migrations `V31` (Outage & Credits) and `V32` (Daraja Reconciliation).
2. Implement `HotspotSessionStateMachine` and `OutageAccountingService` (`PAUSE` / `COMPENSATE` policies).
3. Build `MaxOctetsWatcher` scheduler to trigger RFC 5176 RADIUS CoA disconnects when quota is reached.
4. Implement backend `ScopedQueryService` and JWT Aspect to enforce strict Row-Level Security for Investor and Company roles.
5. Deploy `DarajaReconciliationService` with Resilience4j `@CircuitBreaker` and daily pull scheduler.

---

