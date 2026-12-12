Yes. This introduces a **fourth dimension that we need to make explicit in the architecture: ownership and financial attribution**.

The system can no longer simply answer:

> "How much money did Bedak receive?"

It must be able to answer, without ambiguity:

> **"How much money did Bedak receive through its M-Pesa Paybill, from which service, at which station, through which MikroTik, associated with which investor, during which period, what portion belongs to the company, what portion is attributable to the investor, and what maintenance fee is due?"**

That is the accounting backbone we should now design.

The BRD already requires RBAC, finance, payment reconciliation, revenue management, customer balances, financial audit trails, device management, multi-branch management and reporting.  It also requires roles such as Super Administrator, Finance Officer, Network Administrator, Support Staff, Sales Team and Subscriber/Customer. 

However, **the BRD does not currently define the three-company/investor ownership model or the 3%/KSh25 investor maintenance rules**. Those should therefore be treated as **new business rules that we are adding to the system design**, not as requirements already present in the BRD.

---

# 1. The Fundamental Model We Should Lock In

I recommend we establish this hierarchy:

```text
                    PLATFORM
                       │
        ┌──────────────┼──────────────┐
        │              │              │
     COMPANY        COMPANY        COMPANY
     BEESMART        BEDAK         ADRINOLD
        │              │              │
      REGION         REGION         REGION
        │              │              │
     LOCATION       LOCATION       LOCATION
        │              │              │
     STATION        STATION        STATION
        │              │              │
     INVESTOR       INVESTOR       INVESTOR
        │              │              │
     MIKROTIK       MIKROTIK       MIKROTIK
        │              │              │
     SERVICES       SERVICES       SERVICES
        │              │              │
    HOTSPOT         HOTSPOT        HOTSPOT
    PPPoE           PPPoE          PPPoE
        │              │              │
        └──────────────┼──────────────┘
                       │
                    PAYMENTS
                       │
                    LEDGER
```

But I would make one adjustment:

**Investor should not necessarily sit between Station and MikroTik as an ownership hierarchy.**

Instead, model ownership separately.

For example:

```text
COMPANY
   │
   └── REGION
        │
        └── LOCATION
             │
             └── STATION
                  │
                  └── MIKROTIK
                        │
                        └── OWNERSHIP
                              │
                              └── INVESTOR
```

This matters because one investor could potentially own multiple MikroTiks across different stations later.

---

# 2. The Naming Convention

We need a convention that is human-readable **and machine-safe**.

I recommend immutable IDs plus human-readable names.

## Companies

```text
CMP-BSM-001   = Beesmart
CMP-BDK-001   = Bedak
CMP-ADR-001   = Adrinold
```

Never use the company name itself as the database primary key.

---

## Regions

```text
REG-KE-COAST
REG-KE-NAIROBI
REG-KE-WESTERN
```

---

## Locations

```text
LOC-KE-COAST-MSA
LOC-KE-COAST-KILIFI
LOC-KE-NAI-WESTLANDS
```

---

## Stations

```text
STN-BDK-MSA-001
STN-BDK-MSA-002
STN-ADR-KLF-001
```

---

## Investors

This is where I recommend being deliberate.

Do **not** use:

```text
Investor 1
Investor 2
Investor A
```

Instead:

```text
INV-BDK-001
INV-BDK-002
INV-ADR-001
INV-BSM-001
```

And display:

```text
INV-BDK-001
Bedak Network Partner 001
```

The code never changes even if the investor's legal/display name changes.

---

## MikroTik

Use an asset/device identifier:

```text
RTR-BDK-MSA-001
RTR-BDK-MSA-002
RTR-ADR-KLF-001
```

Example:

```text
RTR-BDK-MSA-001
```

means:

```text
Company: Bedak
Location: Mombasa
Device sequence: 001
```

But **the company/location information in the code is for human readability only**.

The actual foreign keys must determine ownership/location.

That allows us to move a router without renaming the physical asset.

---

# 3. The Final Financial Attribution Chain

Every transaction should be capable of carrying these dimensions:

```text
Company
   ↓
Region
   ↓
Location
   ↓
Station
   ↓
Router
   ↓
Investor
   ↓
Service Type
   ↓
Package
   ↓
Customer
   ↓
Transaction
   ↓
Payment
   ↓
Ledger
```

For example:

```text
Company:
Bedak

Region:
Coast

Location:
Mombasa

Station:
Magunas

Investor:
INV-BDK-004

Router:
RTR-BDK-MSA-007

Service:
HOTSPOT

Package:
24-HOUR

Customer:
CUS-000123

Payment:
MPESA-ABC123

Amount:
KES 50
```

That is the level of traceability we want.

---

# 4. This Changes the Meaning of "Revenue"

Previously we said:

> Bedak received KSh 50.

Now the system needs to understand:

```text
BEDAK
    │
    └── Paybill: XXXXXX
          │
          └── Payment KSh 50
                 │
                 ├── Hotspot
                 ├── Station: Magunas
                 ├── Router: RTR-BDK-MSA-007
                 ├── Investor: INV-BDK-004
                 ├── Package: 24 Hours
                 └── Customer: CUS-000123
```

Therefore:

### Gross collection

```text
KES 50
```

### Company

```text
Bedak
```

### Investor attribution

```text
INV-BDK-004
```

### Service

```text
Hotspot
```

### Device

```text
RTR-BDK-MSA-007
```

Now the finance system can calculate the investor's financial position.

---

# 5. M-Pesa Paybill Must Belong to the Company

This should be enforced structurally.

```text
Company
   │
   └── PaymentAccount
          │
          ├── Provider: MPESA
          ├── Type: PAYBILL
          └── ShortCode: XXXXXX
```

Therefore:

```text
Beesmart
    └── MPESA Paybill A

Bedak
    └── MPESA Paybill B

Adrinold
    └── MPESA Paybill C
```

The payment engine determines the merchant account from the **service's owning company**.

It should never allow the frontend to arbitrarily say:

```json
{
  "paybill": "BEDAK_PAYBILL"
}
```

That would be a serious accounting/security flaw.

Instead:

```text
Customer
 ↓
Package
 ↓
Service/Station
 ↓
Company
 ↓
Payment Account
 ↓
M-Pesa
```

The backend determines the Paybill.

---

# 6. What Happens When Someone Pays?

Suppose:

```text
Customer pays KSh 100
```

M-Pesa callback:

```text
Receipt:
QWE123

Amount:
100

Phone:
07XXXXXXXX

Paybill:
BEDAK-PAYBILL
```

The system performs:

### Step 1 — Identify merchant

```text
Paybill
   ↓
CMP-BDK-001
```

### Step 2 — Identify order

```text
Payment reference
   ↓
Service Order
```

### Step 3 — Identify service

```text
Service Order
   ↓
HOTSPOT
```

### Step 4 — Identify network origin

```text
Hotspot session
   ↓
Router
   ↓
Station
   ↓
Location
   ↓
Region
```

### Step 5 — Identify investor

```text
Router
   ↓
Ownership Assignment
   ↓
INV-BDK-004
```

Now the transaction has a complete financial dimension.

---

# 7. This Is Where We Introduce Financial Dimensions

The General Ledger should not only contain:

```text
Account
Debit
Credit
```

We need:

```text
Account
Company
Region
Location
Station
Router
Investor
ServiceType
Package
Customer
Transaction
Debit
Credit
```

For example:

| Dimension | Value           |
| --------- | --------------- |
| Company   | Bedak           |
| Region    | Coast           |
| Location  | Mombasa         |
| Station   | Magunas         |
| Router    | RTR-BDK-MSA-007 |
| Investor  | INV-BDK-004     |
| Service   | Hotspot         |
| Package   | 24 Hour         |
| Customer  | CUS-000123      |
| Amount    | KSh 100         |

This gives us **dimensional accounting** without creating hundreds of separate GL accounts.

---

# 8. Do Not Create an Account for Every Router

This would be a mistake.

Don't do:

```text
4101 Hotspot Revenue Router 001
4102 Hotspot Revenue Router 002
4103 Hotspot Revenue Router 003
...
```

Instead:

```text
4100 Hotspot Revenue
```

with dimensions:

```text
Router = RTR-BDK-MSA-007
Investor = INV-BDK-004
Station = STN-BDK-MSA-001
```

Then reporting can dynamically produce:

> Revenue for RTR-BDK-MSA-007.

This keeps the Chart of Accounts clean while retaining very fine-grained attribution.

---

# 9. Recommended Chart of Accounts

At the top level:

```text
1000 ASSETS
2000 LIABILITIES
3000 EQUITY
4000 REVENUE
5000 COST OF SERVICE
6000 OPERATING EXPENSES
7000 INVESTOR/REVENUE SHARE
8000 OTHER INCOME
9000 OTHER EXPENSES
```

Revenue:

```text
4100 Hotspot Revenue
4110 Hotspot Time Packages
4120 Hotspot Data Packages
4130 Hotspot TV Packages

4200 PPPoE Revenue
4210 Residential PPPoE
4220 Business PPPoE
4230 Enterprise PPPoE

4300 Installation Revenue
4400 Other Service Revenue
```

Maintenance/partner charges:

```text
7100 Investor Maintenance Charges
7110 Hotspot Revenue-Based Maintenance
7120 PPPoE Subscriber Maintenance
```

But again:

**Investor-specific detail should be dimensions, not separate accounts.**

---

# 10. The Investor Model

Now we need to distinguish three things:

### Investor

A business/financial participant.

```text
INV-BDK-004
```

### Investor Ownership

What infrastructure is associated with them?

```text
INV-BDK-004
   ↓
RTR-BDK-MSA-007
```

### Investor Financial Agreement

What financial rules apply?

```text
INV-BDK-004
   ↓
Revenue Agreement
```

This allows the same investor to have:

```text
Router A → 3%
Router B → 4%
Router C → fixed maintenance
```

in the future.

---

# 11. Do Not Hard-Code the 3%

This is very important.

Do **not** write:

```java
maintenance = hotspotRevenue * 0.03;
```

throughout the application.

Instead create:

```text
RevenueShareAgreement
```

Example:

```text
Agreement:
AGR-BDK-INV-004-001

Investor:
INV-BDK-004

Company:
CMP-BDK-001

Rule:
HOTSPOT_REVENUE_PERCENT

Rate:
3%

Effective:
2026-01-01

Status:
ACTIVE
```

Then the system can change it later.

---

# 12. PPPoE Rule

Create another rule:

```text
AGR-BDK-INV-004-002

Basis:
ACTIVE_PPPOE_SUBSCRIBER

Rate:
KES 25

Frequency:
MONTHLY
```

This is **not a percentage**.

Therefore our rule engine needs multiple calculation types:

```text
PERCENTAGE_OF_REVENUE
FIXED_PER_ACTIVE_SUBSCRIBER
FIXED_PER_TRANSACTION
FIXED_PER_SESSION
FIXED_MONTHLY
```

That gives us the flexibility you want.

---

# 13. Your Current Investor Maintenance Model

You specified:

> Investor pays 3% of total revenue collected from Hotspot payments from their devices.

and:

> KSh 25 for every active PPPoE subscriber.

I would formalize that as:

### Hotspot

```text
Maintenance Fee
=
Attributed Hotspot Gross Revenue
×
3%
```

### PPPoE

```text
Maintenance Fee
=
Active PPPoE Subscribers
×
KSh 25
```

---

# 14. Example: Bedak Investor

Suppose:

```text
Company:
Bedak

Investor:
INV-BDK-004

Routers:
RTR-BDK-MSA-007
RTR-BDK-MSA-008
```

During August:

### Hotspot

```text
Router 007
KSh 50,000

Router 008
KSh 30,000

Total
KSh 80,000
```

Maintenance:

```text
80,000 × 3%
=
KSh 2,400
```

---

### PPPoE

Active subscribers:

```text
40
```

Maintenance:

```text
40 × 25
=
KSh 1,000
```

---

### Total investor maintenance

```text
Hotspot       2,400
PPPoE         1,000
--------------------
TOTAL         3,400
```

The system should generate an investor statement:

```text
INV-BDK-004
August 2026

Hotspot Gross Revenue       KSh 80,000
Hotspot Maintenance 3%      KSh  2,400

Active PPPoE Subscribers            40
PPPoE Maintenance @ KSh25     KSh 1,000

Total Maintenance Due         KSh 3,400
```

---

# 15. But We Need to Define "Revenue" Carefully

This is a critical business decision.

Does the 3% apply to:

### Option A

Gross M-Pesa collections?

```text
KES 80,000
```

### Option B

Net revenue after refunds?

```text
80,000
- 2,000 refunds
=
78,000
```

### Option C

Revenue after payment fees?

```text
80,000
- M-Pesa charges
=
Net
```

### Option D

Only successfully delivered service?

This needs to be explicitly agreed.

**My recommendation for the initial system is:**

```text
3% = gross successfully reconciled Hotspot service payments
       - approved refunds
       - reversed/chargeback transactions
```

Do not subtract ordinary operating expenses unless the agreement specifically says so.

That gives us a clean, reproducible formula.

---

# 16. PPPoE "Active Subscriber" Also Needs a Definition

This must not mean:

> User happened to be online at midnight.

I recommend:

```text
Active PPPoE Subscriber
=
valid paid service entitlement
+
not suspended
+
subscription active
```

The subscriber does not need to be physically online at the exact moment the monthly fee is calculated.

Otherwise a customer who is traveling for three days would incorrectly disappear from the maintenance calculation.

---

# 17. The PPPoE Calculation Snapshot

At month-end:

```text
2026-08-31 23:59:59
```

The system creates:

```text
InvestorBillingSnapshot
```

Example:

```text
Investor:
INV-BDK-004

Period:
2026-08

Active PPPoE:
40

Rate:
KES 25

Charge:
KES 1,000
```

**Snapshotting is essential.**

If someone changes the package or router tomorrow, August's financial statement must not change.

---

# 18. Same Principle for Hotspot

At payment time, capture the attribution.

```text
Payment
 ↓
Router
 ↓
Investor
```

Don't calculate investor ownership later from the current router relationship.

Because imagine:

```text
August 1
Router → Investor A

August 15
Router → Investor B
```

A payment on August 10 belongs to Investor A.

A payment on August 20 belongs to Investor B.

Therefore:

```text
PaymentAttribution
```

must be immutable once reconciled.

---

# 19. Router Ownership History

We need:

```text
RouterOwnership
```

rather than:

```text
router.investorId
```

alone.

Example:

| Router          | Investor    | Start  | End    |
| --------------- | ----------- | ------ | ------ |
| RTR-BDK-MSA-007 | INV-BDK-004 | Aug 1  | Aug 15 |
| RTR-BDK-MSA-007 | INV-BDK-007 | Aug 16 | —      |

Then the payment attribution engine asks:

> Who owned/was financially responsible for this router at the moment the service was delivered?

This gives us historical correctness.

---

# 20. Investor Dashboard

When:

```text
INV-BDK-004
```

logs in, the backend scope should automatically resolve:

```text
Investor
   ↓
Owned/assigned routers
   ↓
Stations
   ↓
Locations
   ↓
Regions
   ↓
Services
   ↓
Financial transactions
```

They should see:

### Network

```text
My Routers
7

Online
6

Offline
1

Active Hotspot
132

Active PPPoE
48
```

### Finance

```text
Today's Hotspot Revenue
KSh 8,400

Monthly Hotspot Revenue
KSh 183,200

PPPoE Subscribers
48

Estimated PPPoE Maintenance
KSh 1,200

Hotspot Maintenance
KSh 5,496
```

### Performance

```text
Revenue by Router

RTR-BDK-MSA-007
KSh 72,300

RTR-BDK-MSA-008
KSh 61,400

RTR-BDK-MSA-009
KSh 49,500
```

They should **not see**:

```text
Bedak total revenue
Other investors
Other investors' routers
Bedak's M-Pesa account credentials
GL journal management
Other companies
```

---

# 21. This Is Row-Level Security, Not Just RBAC

This distinction is extremely important.

Traditional RBAC:

```text
Investor
→ Can view dashboard
```

is insufficient.

We need:

```text
RBAC
+
Data Scope
```

For example:

```text
Role:
INVESTOR

Scope:
INV-BDK-004
```

Then:

```text
Investor Dashboard
       ↓
WHERE investor_id = currentUser.scopeInvestorId
```

The frontend should **never be trusted to provide this filter**.

---

# 22. Recommended Access Model

I would create:

```text
User
Role
Permission
Scope
RoleAssignment
```

Example:

```text
User:
USR-00042

Role:
INVESTOR

Scope:
INV-BDK-004
```

Permissions:

```text
dashboard:view
router:view
session:view
payment:view
revenue:view
report:view
```

No:

```text
ledger:post
journal:create
payment:reverse
invoice:write
company:edit
router:delete
```

---

# 23. Finance Officer

Example:

```text
User:
USR-FIN-001

Role:
FINANCE_OFFICER

Scope:
CMP-BDK-001
```

Can:

```text
View Bedak finances
View all Bedak transactions
Reconcile M-Pesa
View investor statements
Generate reports
```

But cannot:

```text
Change system security
Create Super Admin
Change ownership
Change payment credentials
```

---

# 24. Company Finance Manager

```text
Role:
COMPANY_FINANCE_MANAGER

Scope:
CMP-BDK-001
```

Can see:

```text
Bedak
 ├── All regions
 ├── All stations
 ├── All routers
 ├── All investors
 ├── All customers
 └── All financials
```

But not:

```text
Beesmart
Adrinold
```

---

# 25. Super Admin

Super Admin:

```text
PLATFORM
   ↓
ALL COMPANIES
   ↓
ALL REGIONS
   ↓
ALL LOCATIONS
   ↓
ALL STATIONS
   ↓
ALL INVESTORS
   ↓
ALL ROUTERS
   ↓
ALL FINANCE
```

But even Super Admin financial actions should be audited.

The BRD requires audit trails for transactions and user actions. 

---

# 26. A Finance Transaction Should Be Traceable Backwards

This is the test I would use to judge whether the architecture is correct.

Select:

```text
KSh 100 payment
```

Finance should be able to click:

```text
Payment
 ↓
M-Pesa Receipt
 ↓
Payment Intent
 ↓
Service Order
 ↓
Customer
 ↓
Package
 ↓
Hotspot Session
 ↓
Router
 ↓
Station
 ↓
Location
 ↓
Region
 ↓
Company
 ↓
Investor
```

And the reverse should also work.

Select:

```text
INV-BDK-004
```

and get:

```text
Investor
 ↓
Routers
 ↓
Sessions
 ↓
Payments
 ↓
Revenue
 ↓
Maintenance Charges
 ↓
Investor Statement
```

That is the **audit chain**.

---

# 27. Revenue Share Should Be a Separate Engine

I would introduce:

```text
RevenueAllocationEngine
```

and:

```text
InvestorChargeEngine
```

They have different responsibilities.

### Revenue Allocation

Answers:

> Who gets financial attribution for this revenue?

### Investor Charge

Answers:

> What does this investor owe under their agreement?

This distinction will save us later.

---

# 28. Revenue Allocation Example

Payment:

```text
KES 100
```

Attribution:

```text
Company: Bedak
Station: Magunas
Router: RTR-BDK-MSA-007
Investor: INV-BDK-004
Service: Hotspot
```

Revenue allocation:

```text
Bedak Gross Revenue
KSh 100

Investor Attributed Revenue
KSh 100
```

Then investor charge:

```text
3%
=
KSh 3
```

These are two different financial concepts.

---

# 29. Do Not Immediately Subtract the 3%

This is another important accounting decision.

Avoid:

```text
Revenue
= 100 - 3
= 97
```

without recording the underlying transactions.

Instead:

```text
Gross Hotspot Revenue
KSh 100

Investor Maintenance Charge
KSh 3

Net Investor Position
KSh 97
```

This gives Finance an audit trail.

---

# 30. Example Journal Logic

Depending on the final legal/accounting treatment, the conceptual entries could be:

### Customer payment

```text
Dr M-Pesa Clearing              100
    Cr Hotspot Revenue                 100
```

Then investor maintenance obligation:

```text
Dr Investor Maintenance Expense/Revenue Share   3
    Cr Investor Payable                           3
```

Or, if the 3% is treated as a contra-revenue/revenue-sharing arrangement rather than an expense, the account treatment would differ.

**We should not hard-code that accounting treatment until the finance owner confirms the contractual/legal structure.**

What should be fixed now is the **calculation and attribution engine**.

---

# 31. PPPoE Example

Investor has:

```text
50 active PPPoE subscribers
```

Rule:

```text
KSh 25/subscriber
```

System calculates:

```text
50 × 25
=
KSh 1,250
```

But the system should retain the underlying subscriber list:

```text
SUB-001
SUB-002
SUB-003
...
SUB-050
```

Therefore Finance can click:

> KSh 1,250

and see exactly why it is KSh 1,250.

---

# 32. Investor Statement

This should become a formal financial document.

```text
================================================
INVESTOR STATEMENT
================================================

Investor:
INV-BDK-004

Company:
Bedak

Period:
August 2026

------------------------------------------------
HOTSPOT REVENUE
------------------------------------------------

Router                  Revenue
RTR-BDK-MSA-007         72,300
RTR-BDK-MSA-008         61,400
RTR-BDK-MSA-009         49,500

Total                   183,200

Maintenance @ 3%         5,496

------------------------------------------------
PPPoE
------------------------------------------------

Active Subscribers           48
Rate                         25
Maintenance                 1,200

------------------------------------------------

TOTAL MAINTENANCE DUE       6,696

================================================
```

That is far more useful than simply showing:

> "Investor owes KSh 6,696."

---

# 33. The Reconciliation Report

We should also build a report like:

## Company → Investor → Router Revenue

| Company | Investor    | Station | Router  | Hotspot |  PPPoE |   Total |
| ------- | ----------- | ------- | ------- | ------: | -----: | ------: |
| Bedak   | INV-BDK-004 | Magunas | RTR-007 |  72,300 | 45,000 | 117,300 |
| Bedak   | INV-BDK-004 | Magunas | RTR-008 |  61,400 | 38,000 |  99,400 |
| Bedak   | INV-BDK-007 | Likoni  | RTR-011 |  54,200 | 31,000 |  85,200 |

Then drill down:

```text
Revenue
 ↓
Payment
 ↓
M-Pesa receipt
 ↓
Customer
```

---

# 34. And Company-Level Reconciliation

Bedak:

```text
M-Pesa Collections
=
KSh 2,450,000
```

System attributed:

```text
Investor A       800,000
Investor B       600,000
Investor C       450,000
Company-owned    600,000
-------------------------
Total          2,450,000
```

The totals must reconcile.

This is an accounting control.

```text
Company Paybill Total
=
Sum of Attributed Revenue
+
Unallocated/Exception Revenue
```

If not:

```text
RECONCILIATION FAILURE
```

---

# 35. The Three Companies Become Separate Financial Entities

I recommend we treat:

```text
CMP-BSM-001
CMP-BDK-001
CMP-ADR-001
```

as separate **legal/operating entities** in the system.

Each has:

```text
Company Profile
Payment Accounts
Chart-of-Account Context
Regions
Locations
Stations
Routers
Investors
Customers
Financial Reports
```

This allows:

```text
Bedak P&L
```

to be completely independent from:

```text
Beesmart P&L
```

and:

```text
Adrinold P&L
```

while the Super Admin can see:

```text
Group Consolidated View
```

in the future.

---

# 36. Company-Level Chart of Accounts

I would **not duplicate the entire Chart of Accounts for every company** unless required by accounting policy.

Instead:

```text
Global Account Template
        │
        ├── Bedak Ledger
        ├── Beesmart Ledger
        └── Adrinold Ledger
```

The company becomes an accounting dimension/entity.

This makes consolidated reporting possible.

---

# 37. Future Geolocation

Your OpenStreetMap idea fits naturally here.

Eventually:

```text
Region
 ↓
Location
 ↓
Coordinates
 ↓
Station
 ↓
Router
```

The investor dashboard could show:

```text
Map

[Router 001] ONLINE
[Router 002] ONLINE
[Router 003] OFFLINE
```

And finance could filter:

> Revenue generated within this geographical region.

This is a future sprint, not something I would couple to the initial accounting implementation.

---

# 38. The Audit Trail Must Capture Scope Changes

There is one more issue that is extremely important.

Suppose an administrator changes:

```text
Router
Investor A
```

to:

```text
Investor B
```

That is a **financially significant action**.

Audit:

```text
AUD-0009281

Actor:
USR-ADMIN-001

Action:
ROUTER_INVESTOR_ASSIGNMENT_CHANGED

Router:
RTR-BDK-MSA-007

Previous:
INV-BDK-004

New:
INV-BDK-009

Effective:
2026-09-01

Reason:
Ownership transfer

Approved By:
USR-SUPER-001
```

This is the kind of audit trail that protects the revenue model.

---

# 39. Ownership Changes Should Not Rewrite History

This is non-negotiable.

If:

```text
August
Investor A
```

and:

```text
September
Investor B
```

then August transactions remain attributed to A.

The September transactions belong to B.

Never run:

```sql
UPDATE payments
SET investor_id = newInvestor
WHERE router_id = ...
```

That would destroy financial history.

Instead use effective-dated assignments.

---

# 40. The RBAC Architecture I Recommend

The complete security model becomes:

```text
                     USER
                      │
                      ▼
                    ROLE
                      │
                      ▼
                PERMISSIONS
                      │
                      ▼
                    SCOPE
                      │
       ┌──────────────┼───────────────┐
       ▼              ▼               ▼
    COMPANY         REGION         INVESTOR
       │              │               │
       └──────────────┼───────────────┘
                      ▼
                   DEVICES
                      │
                      ▼
                   FINANCE
```

This is much stronger than simply:

```text
user.role = "INVESTOR"
```

---

# 41. Permission Levels

We should define permissions at action level.

For example:

```text
finance.dashboard.view
finance.transaction.view
finance.payment.view
finance.payment.reconcile
finance.invoice.create
finance.invoice.edit
finance.journal.view
finance.journal.post
finance.journal.reverse
finance.expense.create
finance.expense.approve
finance.report.view
finance.investor.statement.view
finance.revenue_share.view
finance.revenue_share.configure
```

Then:

### Investor

```text
view only
```

### Finance Officer

```text
view
reconcile
invoice
reports
```

### Finance Manager

```text
all finance operations
```

### Super Admin

```text
platform-wide
```

with strong audit controls.

---

# 42. The Golden Rule for Investor Access

An investor must never be able to manipulate the scope.

For example, the frontend should not send:

```http
GET /api/revenue?investorId=INV-BDK-009
```

and trust that the backend will honor it.

Instead:

```text
JWT
 ↓
User
 ↓
Investor Scope
 ↓
Backend Query
```

The backend automatically applies:

```text
investor_id = authenticatedUser.investorScope
```

If the investor attempts to request another investor's ID:

```text
403 FORBIDDEN
```

even if the API is called directly.

---

# 43. This Also Applies to Company Access

A Bedak Finance Officer must not be able to do:

```http
GET /api/transactions?companyId=CMP-ADR-001
```

and receive Adrinold transactions.

The backend must enforce:

```text
authenticated user's company scope
```

independently of frontend filters.

---

# 44. The Final Revenue Pipeline

I would now formally define the IBS revenue pipeline as:

```text
                         CUSTOMER
                            │
                            ▼
                         PACKAGE
                            │
                            ▼
                       SERVICE ORDER
                            │
                            ▼
                       PAYMENT INTENT
                            │
                            ▼
                       COMPANY PAYBILL
                            │
                            ▼
                         M-PESA
                            │
                            ▼
                    PAYMENT CALLBACK
                            │
                            ▼
                       RECONCILIATION
                            │
                            ▼
                      PAYMENT SETTLED
                            │
             ┌──────────────┴───────────────┐
             │                              │
             ▼                              ▼
       FINANCIAL POSTING              SERVICE ENTITLEMENT
             │                              │
             ▼                              ▼
        GENERAL LEDGER                   RADIUS
                                            │
                                            ▼
                                         MIKROTIK
                                            │
                                            ▼
                                          SESSION
                                            │
                                            ▼
                                    SERVICE ATTRIBUTION
                                            │
                    ┌───────────────────────┴──────────────┐
                    │                                      │
                    ▼                                      ▼
               COMPANY REVENUE                      INVESTOR ATTRIBUTION
                                                           │
                                                           ▼
                                                REVENUE SHARE ENGINE
                                                           │
                                      ┌────────────────────┴─────────────┐
                                      ▼                                  ▼
                               HOTSPOT 3%                         PPPoE KSh25
                                      │                                  │
                                      └──────────────┬───────────────────┘
                                                     ▼
                                            INVESTOR STATEMENT
                                                     │
                                                     ▼
                                           FINANCE RECONCILIATION
```

---

# 45. The Four Ledgers We Actually Need to Think About

This is perhaps the most important conceptual outcome.

The system has four different financial/operational truths:

### 1. Payment Ledger

> What money actually came in?

```text
M-Pesa
Bank
Cash
```

### 2. Customer Ledger

> What did the customer pay/owe?

```text
Invoice
Payment
Balance
Credit
```

### 3. General Ledger

> How does the company account for the transaction?

```text
Revenue
Cash
AR
Expenses
Liabilities
```

### 4. Investor Subledger

> How much revenue is attributable to each investor and what charges are due?

```text
Gross attributed revenue
Hotspot maintenance
PPPoE maintenance
Net investor position
```

The **Investor Subledger should not replace the General Ledger**.

It is a detailed analytical/contractual subledger that reconciles back to the company's financial records.

---

# 46. What We Should Build First

I would now make this a dedicated architecture workstream:

## Phase F1 — Organization & Ownership

Build:

```text
Company
Region
Location
Station
Investor
Router
RouterOwnershipHistory
```

---

## Phase F2 — Financial Dimensions

Build:

```text
CompanyDimension
RegionDimension
LocationDimension
StationDimension
RouterDimension
InvestorDimension
ServiceDimension
PackageDimension
```

Not necessarily as separate physical tables—some may simply be foreign-key dimensions—but they must be represented in the ledger.

---

## Phase F3 — Payment Ownership

Build:

```text
Company
   ↓
PaymentAccount
   ↓
M-Pesa Paybill
```

Then:

```text
Payment
   ↓
Company
   ↓
Service
   ↓
Router
   ↓
Investor
```

---

## Phase F4 — Investor Agreements

Build:

```text
RevenueShareAgreement
RevenueShareRule
EffectiveDate
CalculationBasis
Rate
Currency
Minimum
Maximum
Status
```

This is where the 3% and KSh25 rules live.

---

## Phase F5 — Attribution Engine

Every successful payment gets:

```text
companyId
regionId
locationId
stationId
routerId
investorId
serviceType
packageId
customerId
```

**at the time of reconciliation.**

---

## Phase F6 — Investor Billing

Scheduled job:

```text
End of billing period
       ↓
Collect attributed revenue
       ↓
Calculate Hotspot 3%
       ↓
Count qualifying PPPoE subscribers
       ↓
Calculate KSh25
       ↓
Generate investor statement
       ↓
Create investor charge
       ↓
Audit
```

---

# 47. The Most Important Control

At any time we should be able to run:

```text
M-Pesa Paybill Total
        =
Company Revenue
        =
Sum of Router Revenue
        =
Sum of Investor Attributed Revenue
        +
Unallocated/Exception Revenue
```

Then:

```text
Investor Attributed Revenue
        ↓
Investor Agreement
        ↓
Investor Charges
```

If these numbers don't reconcile, the system should **not silently accept it**.

It should produce a reconciliation exception.

---

# 48. The Final Example

Let's make the entire chain concrete.

Customer pays:

```text
KES 500
```

M-Pesa:

```text
Paybill: BEDAK
Receipt: MPESA12345
```

System resolves:

```text
Company:
CMP-BDK-001

Region:
REG-KE-COAST

Location:
LOC-KE-COAST-MSA

Station:
STN-BDK-MSA-001

Router:
RTR-BDK-MSA-007

Investor:
INV-BDK-004

Service:
HOTSPOT

Package:
WEEKLY-500

Customer:
CUS-00982
```

Accounting:

```text
Gross revenue = KSh 500
```

Investor maintenance:

```text
500 × 3%
=
15
```

Investor subledger:

```text
Gross attributed revenue     500
Maintenance charge            15
Net investor position        485
```

Then another 40 PPPoE subscribers:

```text
40 × 25
=
1,000
```

Investor monthly statement:

```text
Hotspot revenue             500
Hotspot maintenance           15

PPPoE subscribers             40
PPPoE maintenance          1,000

Total maintenance due     1,015
```

And every one of those numbers can be drilled down to:

```text
Company
 → Region
 → Location
 → Station
 → Investor
 → Router
 → Service
 → Package
 → Customer
 → M-Pesa receipt
 → Ledger entry
```

**That is the accounting architecture I believe we should lock in.**

The next thing I would do is **not jump into UI implementation yet**. We should first produce the formal **IBS Organization + Ownership + Financial Dimensions + Investor Revenue Share data model**, followed by the **RBAC/Scope matrix** and then the **exact accounting journal entries for Hotspot, PPPoE, refunds, reversals, outages, investor 3% charges, KSh25 subscriber charges, router transfers, and payment reconciliation**. Once those three artifacts are fixed, the Java/Spring Boot backend and Next.js frontend can be implemented against a stable financial contract rather than evolving the accounting rules inside application code.

---

## Delta Note — Role-Code Alignment (2026-09-04)

Verified against live `SecurityConfig.java` + `V2026090401__align_roles_and_routes_daraja.sql` (this matches
the RBAC design this document describes):

- **`02` = Management** — analytics & finance **view/edit** (no create/delete). Finance-gated role.
- **`03` = Staff / NOC** — ops-only menus (customers, bindings, routers, equipment, live-sessions, tickets,
  PPPoE portal, MikroTik). **Not** finance-gated.
- **`04` = Investor** — read-only, investor-scoped view (`/api/v1/investor/**`).

The historical "Finance Manager" label for role `03` is superseded; the finance role is `02`. No structural
rewrite of this document was performed. See `NOC_USER_STORY_REGRESSION_ANALYSIS.md` §2.
