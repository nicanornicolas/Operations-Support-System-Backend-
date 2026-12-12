# IBS Multi-Tenancy Blueprint (single point of origin)

Status: DRAFT v1.5 (adds Section 17: SYSADMIN notification pattern, investor product surface narrowed to router revenue monitoring only), 2026-09-26
Scope: `ibs_api` (Java/Spring Boot, PostgreSQL, FreeRADIUS, MikroTik/WireGuard), all modules
Tenant = **Company** (each company is an ISP). Current tenants: CMP-BSM-001 BeeSmart, CMP-BDK-001 Bedak, CMP-ADR-001 Adrinold.

How to use this document: every requirement has an ID (`D-` decision, `P-` principle, `R-` risk from the regression analysis, `OQ-` open question, `PH-` phase, `T-` test). Section 12 maps every risk and open question to the section, phase and test that resolves it, so you can review against the source documents in one pass.

---

## 0. Source map

| Source document | Used for |
|---|---|
| Multi-Tenancy Deep Regression Analysis (2026-09-24) | Current state, risks R1-R13, open questions OQ-1..5 |
| Multitenant lookup review (handwritten/pdf) | Strategy matrix, VPN/mgmt tunnels, overlapping IPs, RADIUS domain scoping, RLS example |
| IBS ACCOUNTING 101 / 102 | Payment→reconciliation→entitlement chain, financial dimensions, investor model, RBAC+scope |
| FINANCES WORK | What is already built (V26-V33, reconciliation engine, investor engines, ScopedQueryService, outage service) |
| IBS FINANCIAL ENGINEERING | 4-ledger model, phases F1-F6 |
| config.rsc (MikroTik onboarding script) | Network enrolment reality: WireGuard, RADIUS, SNMP, API, hotspot files |
| Safaricom Postman collection | Daraja endpoints in play (STK, query, C2B register, pull, reversal, B2C) |

Assumptions to verify against the live schema (marked **VERIFY** below): Hibernate 6.4+ (Spring Boot 3.2+), PostgreSQL 15+, table/column names as listed in the regression analysis, Flyway version scheme (the documents mention both `V34/V35` and `V2026091001`-style versions; this blueprint uses placeholders `M1..Mn` so you can map them to your scheme; confirm `outOfOrder` behaviour before merging).

---

## 1. Goals, non-goals, principles

### 1.1 Goals
1. A company can never read, write, infer or affect another company's data, at the database, application and network layers, independently.
2. Adding a company is a **data operation** (one idempotent provisioning transaction), never a code change, never a schema change, never a redeploy.
3. Each company has its own ledger (subledger of accounts, periods, numbering, statements) plus a platform consolidation view.
4. Revenue is tracked at the lowest grain: **one immutable fact per payment per MikroTik router**, carrying the full dimension chain.
5. Failures are loud: a missing tenant context yields zero rows or an error, never data from a default tenant.

### 1.2 Non-goals (this blueprint)
- Schema-per-tenant or database-per-tenant (rejected; see D-02). Revisit only for a tenant with regulatory isolation demands.
- Cross-tenant sharing of customers (a person who is a customer of two ISPs is two customer rows).
- Group consolidation with intercompany elimination (a read-only platform view is included; elimination is future).
- Geolocation map features (already scheduled separately).

### 1.3 Principles
- **P-01 Fail closed.** No tenant binding = no rows / exception. No fallback to a "default" or JWT company when a device/order has none.
- **P-02 Tenant is inherited, never supplied.** Child rows take the tenant from their parent (router → station → location → company; payment → order/intent; session → router). Client input never sets a tenant.
- **P-03 Defense in depth, three independent layers.** Schema (composite FKs), database (RLS), application (tenant-bound ORM). Any one layer failing must not leak data.
- **P-04 Isolation is not authorization.** Tenant isolation is automatic and uniform. Station/investor/region restriction is authorization scope layered on top.
- **P-05 Immutable history.** Financial facts are append-only; corrections are reversing entries. Ownership changes are effective-dated.
- **P-06 Config in data, not code.** Rates, policies, accounts, branding, integrations are per-tenant rows.
- **P-07 One pattern.** Every tenant-owned table is built, secured and tested by the same template. Variants are technical debt and are removed (Section 11, PH-7).
- **P-08 Noisy-neighbour control.** One tenant's backlog, outage or Daraja failure must not delay another (Section 5.9).

---

## 2. Decisions register

### 2.1 Locked
| ID | Decision |
|---|---|
| D-01 | Tenant key is `tenant_id UUID` referencing `companies.id`. `companies.code` (e.g. CMP-BDK-001) is a human alias, unique and **immutable**. VARCHAR `company_id` columns are deprecated and finally dropped (PH-7). Resolves R4. |
| D-02 | Shared database, shared schema, RLS + composite FKs. No schema-per-tenant. |
| D-03 | A **station belongs to exactly one company** and hosts only that company's MikroTik devices. Hierarchy: `tenant → location → station → router → device/session/payment`, enforced by composite FKs. |
| D-04 | `regions` is a global geography reference (read-only, RLS off). Locations and everything below are tenant-owned. |
| D-05 | `chart_of_accounts` stays as the global **template**. Each tenant gets `ledger_accounts` seeded from it; postings reference the tenant's ledger account. |
| D-06 | Revenue grain = payment × router, stored in immutable `revenue_facts`. All revenue reports derive from it. |
| D-07 | Tenant for a payment is derived from the payment account / order / router chain and must agree at all three (invariant INV-1, Section 7). Disagreement = reconciliation exception, nothing posted. |
| D-08 | RLS uses a transaction-local setting (`app.tenant_id`, `app.scope`) bound by a tenant-aware transaction manager. Platform scope is read-only; platform writes must bind a tenant. |
| D-09 | Uniqueness is per tenant: `(tenant_id, username)`, `(tenant_id, mac)`, `(tenant_id, voucher_code)`, `(tenant_id, phone)` for customers. Exception: payment `short_code` is globally unique (one Paybill/Till belongs to one tenant). |
| D-10 | FreeRADIUS resolves the tenant from the **NAS source (WireGuard tunnel IP)**, not from the username or the client-supplied NAS-IP attribute. Resolves R3, R5. |
| D-11 | Cross-tenant ID lookups return 404 (RLS gives this naturally), not 403, to avoid confirming existence. Explicit tenant-parameter tampering on scoped endpoints still returns 403. |
| D-12 | Moving a router between companies is a controlled retire-and-re-register operation, never an UPDATE. Investor ownership changes within a tenant use `router_ownership_history`. Resolves R13. |
| D-13 | `pppoe_packages` are tenant-owned. Optional platform "starter packages" are templates copied at onboarding. Resolves R1 / OQ-1. |
| D-14 | Customer login/portal always carries tenant context (company subdomain or company code + router identity). Phone lookup is `(tenant_id, phone)`; never "first match". Resolves R8 / OQ-5. |

### 2.2 Open (need an owner decision before the named phase)
| ID | Question | Needed by | Recommendation |
|---|---|---|---|
| OQ-A | Legal retention period for financial records per tenant | PH-6 | Set per applicable Kenyan law with your accountant; blueprint stores it as `tenant_settings.retention_years` |
| OQ-B | Per-tenant tax/VAT treatment and invoice numbering format | PH-4 | Model in `tenant_settings`; confirm with finance owner |
| OQ-C | Accounting treatment of investor 3% / KSh 25 (expense vs contra-revenue) | PH-4 | Keep calculation engine fixed; treatment is a configurable posting rule |
| OQ-D | Is a Daraja C2B/pull integration needed for all tenants or STK only | PH-5 | Pull reconciliation per tenant regardless (already planned) |
| OQ-E | Do you need per-tenant custom domains at launch | PH-6 | Keep, but add domain-ownership verification (Section 9) |

---

## 3. Target architecture

```
                 ┌───────────────────────────── PLATFORM (SYSADMIN, read-only cross tenant) ┐
Request ─► JWT ─► TenantResolver ─► TenantContext(tenantId, scope, actor)
                                        │
        ┌───────────────────────────────┼───────────────────────────────┐
        ▼                               ▼                               ▼
  Hibernate @TenantId           TenantAware TxManager           Authorization scope
  (auto filter + stamp)      set_config('app.tenant_id',…,true)  (station/investor/region)
        │                               │
        └──────────────► PostgreSQL: RLS policies + composite FKs + triggers ◄──── FreeRADIUS
                                                                 (own role, NAS→tenant predicate)
```

### 3.1 Table classes
- **T (tenant-owned):** carries `tenant_id NOT NULL`, RLS enabled and forced, four policies, tenant-leading indexes. Default class.
- **G (global reference):** no tenant data. Read-only to the app role. Explicit allowlist file `global-tables.txt` (lint-enforced).
- **P (platform):** platform-only tables (e.g. tunnel address blocks, unrouted gateway events). RLS policy grants only when `app.is_platform()`.
- **S (special):** `companies` (a tenant sees only its own row; platform sees all).

### 3.2 Inventory and required action
Names are from the regression analysis. **VERIFY** each against the live schema with the audit query in Appendix E.

| Table (as named) | Class | Today | Action | Risk closed |
|---|---|---|---|---|
| companies | S | PK code | add unique immutable `code`; RLS "own row" | R4 |
| payment_accounts | T | UUID FK | add composite uniqueness; global unique short_code | |
| customers, users (CustomerUser) | T | VARCHAR | add `tenant_id`; unique (tenant, phone) | R8 |
| customer_devices | T | none | add `tenant_id`, backfill from customers; unique (tenant, mac) | R2 |
| locations, stations | T | VARCHAR / mixed | `tenant_id`; composite FKs; station FK by BIGINT | R11 |
| network_routers, network_device | T | VARCHAR | `tenant_id`; FK (tenant, station); device→router real FK | R6, R11 |
| hotspot_session, trigger_payments | T | VARCHAR | `tenant_id` inherited from router/order, NOT NULL | R6 |
| pppoe_accounts / _payments / _subscriptions | T | VARCHAR/indirect | direct `tenant_id` on all three | |
| pppoe_packages | T | none | add `tenant_id`; composite FK from subscriptions | R1 |
| net_packages | T | partial | NOT NULL `tenant_id` | |
| voucher_batches, vouchers | T | VARCHAR | `tenant_id`; unique (tenant, code) | |
| service_orders, payment_intents, payment_gateway_events | T | ? | `tenant_id`; unrouted events → platform table | |
| account_postings, expenses, invoices, statements | T | VARCHAR | `tenant_id`; posting FK → ledger_accounts | R10 |
| chart_of_accounts | G | global | template only | R10 |
| ledger_accounts, accounting_periods, tenant_sequences | T (new) | none | create | R10 |
| revenue_facts, revenue_router_daily | T (new) | none | create | |
| investor_agreements, revenue_share_rules, router_ownership_history, investor_billing_snapshots | T | mixed | `tenant_id`; composite FKs; non-overlap constraint | R7, R13 |
| network_outages, session_accounting_policies, service_credits | T | V33 | `tenant_id` | |
| audit_log | T | col, no FK | NOT NULL + FK; append-only | |
| radcheck, radreply, radusergroup, radgroup*, radacct, radpostauth | T | none | `tenant_id`; tenant-scoped unique | R3 |
| nas | T | none | `tenant_id`, `tunnel_ip`, per-router secret | R5, R9 |
| communication tables (SMS/email logs, templates, sender config) | T | ? | `tenant_id`; per-tenant credentials | |
| tenant_settings, tenant_integrations, tenant_network_blocks | T/P (new) | none | create (Section 4.8) | |
| regions, roles/permission catalogs, flyway history | G | global | allowlist | |

---

## 4. Database design

### 4.1 Roles and privileges
| Role | Used by | Attributes | Notes |
|---|---|---|---|
| `ibs_owner` | owns objects | NOLOGIN | Objects created by migrations belong to it |
| `ibs_migrator` | Flyway | LOGIN, **BYPASSRLS**, not superuser | Backfills must bypass RLS. Never used by the app |
| `ibs_app` | Spring Boot | LOGIN, NOSUPERUSER, **NOBYPASSRLS** | All policies target this role |
| `ibs_radius` | FreeRADIUS | LOGIN, limited grants | Own permissive policies (4.9); network-restricted |
| `ibs_readonly_platform` | BI/reporting | LOGIN | Reads through platform views only |

`FORCE ROW LEVEL SECURITY` is set on every T table so even the owner is subject to policies; only `ibs_migrator` (BYPASSRLS) and superusers bypass. Application code must never connect as superuser or owner.

### 4.2 Standard helpers (migration M1)
```sql
CREATE SCHEMA IF NOT EXISTS app;

CREATE OR REPLACE FUNCTION app.tenant_id() RETURNS uuid
LANGUAGE sql STABLE PARALLEL SAFE AS
$$ SELECT NULLIF(current_setting('app.tenant_id', true), '')::uuid $$;

CREATE OR REPLACE FUNCTION app.is_platform() RETURNS boolean
LANGUAGE sql STABLE PARALLEL SAFE AS
$$ SELECT COALESCE(current_setting('app.scope', true), '') = 'PLATFORM' $$;

-- stamps tenant_id on INSERT when the app did not (belt and braces; RLS WITH CHECK still applies)
CREATE OR REPLACE FUNCTION app.stamp_tenant() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.tenant_id IS NULL THEN NEW.tenant_id := app.tenant_id(); END IF;
  IF NEW.tenant_id IS NULL THEN
    RAISE EXCEPTION 'tenant_id required on %', TG_TABLE_NAME USING ERRCODE = 'not_null_violation';
  END IF;
  RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION app.forbid_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION '% is append-only (use a reversing entry)', TG_TABLE_NAME
    USING ERRCODE = 'integrity_constraint_violation';
END $$;

-- one call secures a table: the only way RLS is ever enabled
CREATE OR REPLACE PROCEDURE app.secure_tenant_table(p_table regclass)
LANGUAGE plpgsql AS $$
BEGIN
  EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', p_table);
  EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY',  p_table);
  EXECUTE format('DROP POLICY IF EXISTS tenant_select ON %s', p_table);
  EXECUTE format('DROP POLICY IF EXISTS tenant_insert ON %s', p_table);
  EXECUTE format('DROP POLICY IF EXISTS tenant_update ON %s', p_table);
  EXECUTE format('DROP POLICY IF EXISTS tenant_delete ON %s', p_table);
  EXECUTE format($p$CREATE POLICY tenant_select ON %s FOR SELECT TO ibs_app
     USING (tenant_id = (SELECT app.tenant_id()) OR (SELECT app.is_platform()))$p$, p_table);
  EXECUTE format($p$CREATE POLICY tenant_insert ON %s FOR INSERT TO ibs_app
     WITH CHECK (tenant_id = (SELECT app.tenant_id()))$p$, p_table);
  EXECUTE format($p$CREATE POLICY tenant_update ON %s FOR UPDATE TO ibs_app
     USING (tenant_id = (SELECT app.tenant_id()))
     WITH CHECK (tenant_id = (SELECT app.tenant_id()))$p$, p_table);
  EXECUTE format($p$CREATE POLICY tenant_delete ON %s FOR DELETE TO ibs_app
     USING (tenant_id = (SELECT app.tenant_id()))$p$, p_table);
END $$;
```
Design notes:
- `tenant_id = NULL` is never true, so an unbound connection sees nothing (P-01).
- SELECT allows platform scope; INSERT/UPDATE/DELETE never do. A platform actor must bind a tenant to write (D-08).
- `(SELECT app.tenant_id())` lets PostgreSQL evaluate the function once per statement instead of per row.
- Every table gets: `CALL app.secure_tenant_table('x');` plus `CREATE TRIGGER trg_stamp BEFORE INSERT ON x FOR EACH ROW EXECUTE FUNCTION app.stamp_tenant();`.
- Views over T tables must be `WITH (security_invoker = true)` (PostgreSQL 15+); otherwise they run as the owner and bypass RLS. Materialized views cannot carry RLS: use real rollup tables (4.7).
- Foreign-key checks are performed with owner privileges and can reveal existence across tenants. This is why every FK is composite with `tenant_id`.
- Residual risk: any SQL injection could call `set_config`. Mitigations: parameterised queries only, no dynamic SQL from input, WAF, and (high assurance option) role-per-tenant with `SET LOCAL ROLE`. Recorded in Section 9.

### 4.3 Tenant key and column standard
Every T table:
```
tenant_id uuid NOT NULL REFERENCES companies(id)   -- immutable: enforced by trigger
id        (existing PK kept)                       -- plus UNIQUE (tenant_id, id) to serve as FK target
created_at / updated_at timestamptz                -- store UTC; convert at edge (Africa/Nairobi)
```
- Add `UNIQUE (tenant_id, id)` to every parent table so child tables can reference `(tenant_id, parent_id)`.
- Immutability trigger for `tenant_id`: `BEFORE UPDATE ... IF NEW.tenant_id IS DISTINCT FROM OLD.tenant_id THEN RAISE`.
- Index rule: tenant_id is the **leading** column of every composite index used by tenant queries (`(tenant_id, created_at)`, `(tenant_id, status)`, `(tenant_id, customer_id)`). Standalone `tenant_id` indexes are unnecessary when a leading composite exists.
- `companies.code`: unique, `CHECK (code ~ '^CMP-[A-Z]{3}-[0-9]{3}$')`, immutable trigger.

### 4.4 Composite-FK hierarchy (D-03)
```sql
ALTER TABLE locations ADD UNIQUE (tenant_id, id);
ALTER TABLE stations  ADD UNIQUE (tenant_id, id),
  ADD FOREIGN KEY (tenant_id, location_id) REFERENCES locations (tenant_id, id);
ALTER TABLE network_routers ADD UNIQUE (tenant_id, id),
  ADD FOREIGN KEY (tenant_id, station_idxno) REFERENCES stations (tenant_id, id);
ALTER TABLE network_device
  ADD COLUMN router_id bigint,                       -- replaces free-text station_id and IP join
  ADD FOREIGN KEY (tenant_id, router_id) REFERENCES network_routers (tenant_id, id);
-- session/payment/fact tables reference routers the same way
```
Consequences: a router pointing at another company's station, a package assigned across companies (R1), a device registered to another company's customer (R2), an investor history row pointing at a foreign router (R7): all become impossible, not merely unlikely.

`stations` currently keyed by `idxno BIGINT` (authoritative per the analysis). Keep it; the composite target is `(tenant_id, idxno)`. **VERIFY** which column is the PK.

### 4.5 Migration sequence (expand / contract, each step independently deployable)
| Step | Migration | Content | Safety |
|---|---|---|---|
| M1 | helpers | roles, `app.*` functions, procedure, lint views | no data change |
| M2 | tenant blocks | `tenant_settings`, `tenant_network_blocks` (Section 6), `companies` constraints | additive |
| M3 | add columns | `tenant_id uuid` nullable on all T tables (metadata-only in PG 11+) | additive |
| M4 | backfill | batch `UPDATE ... SET tenant_id = c.id FROM companies c WHERE t.company_id = c.code` in chunks of 10k, via `ibs_migrator`; children inherit from parents (router→session→payment); unresolvable rows go to `_tenant_quarantine` with reason, never guessed | rehearse on prod snapshot |
| M5 | verify | audit query: zero NULLs, zero parent/child tenant mismatches, row counts equal | gate: must be clean |
| M6 | constrain | `SET NOT NULL`, `UNIQUE (tenant_id,id)`, composite FKs `NOT VALID` then `VALIDATE CONSTRAINT`; per-tenant uniques replace global ones | validate off-peak |
| M7 | triggers | `stamp_tenant`, `tenant_id` immutability | |
| M8-M13 | RLS waves | `CALL app.secure_tenant_table(...)` per module wave (Section 11 PH-3) | one wave per deploy |
| M14 | contract | drop VARCHAR `company_id` after two releases of no reads | PH-7 |

Backfill rules that matter:
- **Router/device with NULL company (R6):** the audit query (`SELECT id, name FROM network_device WHERE company_id IS NULL`) must return zero before M6. Resolve by station, then by tunnel IP block, then by a human decision. Never default to a tenant.
- **Postings:** `account_postings.company_id` is authoritative; verify the dimensional `router_id` belongs to the same tenant, otherwise quarantine.
- **radcheck/radreply/radacct:** tenant resolved from the owning entity (voucher/session/PPPoE account) or, for `radacct`, from `nas`. Orphan rows are quarantined, not deleted.
- **Big tables** (`account_postings`, `radacct`): add the column and backfill in batches; consider monthly range partitioning when adding the composite index (RLS on the parent applies to partitions).

### 4.6 Per-tenant ledger (D-05)
```sql
-- template stays: chart_of_accounts(code, name, type, normal_side, parent_code, default_enabled)
CREATE TABLE ledger_accounts (
  tenant_id   uuid NOT NULL REFERENCES companies(id),
  code        varchar(10) NOT NULL,
  name        text NOT NULL,
  type        text NOT NULL,            -- ASSET/LIABILITY/EQUITY/REVENUE/COS/OPEX/...
  normal_side char(1) NOT NULL,         -- 'D' or 'C'
  parent_code varchar(10),
  origin      text NOT NULL DEFAULT 'TEMPLATE' CHECK (origin IN ('TEMPLATE','CUSTOM')),
  is_active   boolean NOT NULL DEFAULT true,
  PRIMARY KEY (tenant_id, code),
  FOREIGN KEY (tenant_id, parent_code) REFERENCES ledger_accounts (tenant_id, code)
);

ALTER TABLE account_postings
  ADD FOREIGN KEY (tenant_id, account_code) REFERENCES ledger_accounts (tenant_id, code);
```
Rules:
- Seeded by `TenantProvisioningService` (Section 8) from the template; legacy string aliases from V27 are mapped to canonical codes during M4.
- Custom accounts (`origin = CUSTOM`) live in a reserved code range agreed with finance so they never collide with future template additions.
- **Entry integrity:** every posting belongs to an entry (`entry_id`; if today only `transaction_id` exists **VERIFY** whether it is reused across entries before relying on it). Deferred constraint trigger requires balanced entries per tenant:
```sql
CREATE OR REPLACE FUNCTION app.assert_entry_balanced() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE diff numeric; k uuid := COALESCE(NEW.entry_id, OLD.entry_id);
BEGIN
  SELECT COALESCE(SUM(amount),0) INTO diff FROM account_postings WHERE entry_id = k;  -- signed amounts
  IF diff <> 0 THEN RAISE EXCEPTION 'entry % unbalanced by %', k, diff; END IF;
  RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER trg_entry_balanced
  AFTER INSERT OR UPDATE OR DELETE ON account_postings
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION app.assert_entry_balanced();
```
(Adapt if the table uses separate debit/credit columns.) Composite FK `(tenant_id, entry_id)` guarantees all lines of an entry share the tenant.
- **Numbering:** `tenant_sequences(tenant_id, name, next_value)`; allocate with `UPDATE ... SET next_value = next_value + 1 RETURNING`. Journal, invoice and investor-statement numbers are gapless per tenant.
- **Periods:** `accounting_periods(tenant_id, period_ym, status OPEN|CLOSED, closed_by, closed_at)`. A trigger on `account_postings` rejects postings dated into a CLOSED period; corrections go into the current open period as adjustments.
- **Reporting:** trial balance, P&L, balance sheet always take a bound tenant. Group consolidation is a platform-only view (`WHERE app.is_platform()`), summing by template code across tenants.
- M-Pesa Clearing (1110) is reconciled per tenant and per payment account; non-zero balance raises a per-tenant exception.

### 4.7 Revenue at the lowest grain (D-06)
```sql
CREATE TABLE revenue_facts (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id     uuid NOT NULL REFERENCES companies(id),
  payment_id    uuid NOT NULL,              -- trigger_payments / pppoe_payments / intent: see payment_ref_type
  payment_ref_type text NOT NULL CHECK (payment_ref_type IN ('HOTSPOT','PPPOE','TV','MANUAL')),
  mpesa_receipt text,
  router_id     bigint NOT NULL,
  station_id    bigint NOT NULL,
  location_id   bigint NOT NULL,
  region_id     bigint,
  investor_id   uuid,                       -- resolved from router_ownership_history at occurred_at
  ownership_id  uuid,
  service_type  text NOT NULL,
  package_id    text,
  customer_id   uuid,
  gross_amount  numeric(14,2) NOT NULL,     -- negative for reversals
  currency      char(3) NOT NULL DEFAULT 'KES',
  occurred_at   timestamptz NOT NULL,
  reverses_id   uuid REFERENCES revenue_facts(id),
  entry_id      uuid,                       -- link to the ledger entry
  created_at    timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, payment_ref_type, payment_id, reverses_id),
  FOREIGN KEY (tenant_id, router_id)   REFERENCES network_routers (tenant_id, id),
  FOREIGN KEY (tenant_id, station_id)  REFERENCES stations (tenant_id, id),
  FOREIGN KEY (tenant_id, location_id) REFERENCES locations (tenant_id, id)
);
CREATE INDEX ON revenue_facts (tenant_id, router_id, occurred_at);
CREATE INDEX ON revenue_facts (tenant_id, investor_id, occurred_at);
CREATE TRIGGER trg_rf_immutable BEFORE UPDATE OR DELETE ON revenue_facts
  FOR EACH ROW EXECUTE FUNCTION app.forbid_mutation();
CREATE TRIGGER trg_rf_truncate BEFORE TRUNCATE ON revenue_facts
  FOR EACH STATEMENT EXECUTE FUNCTION app.forbid_mutation();
```
- Written by the reconciliation engine in the **same transaction** as the ledger posting (Level 3). One fact per payment; hotspot payments have exactly one router; PPPoE payments use the subscriber's serving router at payment time.
- Rollup `revenue_router_daily(tenant_id, router_id, day, service_type, gross, tx_count)` is a real table maintained by an AFTER INSERT trigger on `revenue_facts` (upsert; reversals subtract). It is RLS-secured like any T table.
- Reversals and refunds insert a negative fact with `reverses_id`; the original is never touched.
- Unattributable payments (unknown router) do **not** get a fake router. They post to a tenant suspense account (e.g. 2190 Unattributed Receipts), create a reconciliation exception, and are re-attributed by a reversing fact plus a new fact.
- Control (per tenant, per period): `Σ payment gateway receipts = Σ revenue_facts + Σ suspense + Σ pending`. A break raises a `RECONCILIATION_FAILURE` exception; it never posts silently.
- Investor charges consume `revenue_facts` (hotspot 3% of gross net of approved refunds and reversals) and the PPPoE month-end snapshot (KSh 25 per active subscriber) exactly as designed in the ACCOUNTING 102 document.

### 4.8 New platform/tenant configuration tables
```sql
tenant_settings(tenant_id PK, currency, timezone, tax_config jsonb, invoice_prefix,
                retention_years, status ACTIVE|SUSPENDED|OFFBOARDING|ARCHIVED, branding jsonb)
tenant_integrations(tenant_id, type PAYMENT|SMS|EMAIL|WEBHOOK, provider, config_encrypted,
                    is_default, is_active)     -- generalises payment_accounts for communication
tenant_network_blocks(tenant_id, cidr cidr UNIQUE, purpose)   -- P class, Section 6
tenant_quota(tenant_id, api_rps, sms_per_day, provisioning_concurrency)
```
Communication module (SMS/email): sender IDs, gateway credentials, templates and message logs are per tenant; a platform default template is used only when the tenant has none. Quotas prevent one tenant exhausting a shared gateway.

### 4.9 RADIUS schema and queries (D-10)
Schema:
- Add `tenant_id` to `radcheck, radreply, radusergroup, radgroupcheck, radgroupreply, radacct, radpostauth`; add to `nas` plus `tunnel_ip inet UNIQUE`, `secret` (per router), `status`.
- Uniques: `radcheck (tenant_id, username, attribute)`, same for `radreply`; `radacct (tenant_id, acctuniqueid)`.
- `nas.nasname` must equal the tunnel IP and is globally unique (platform allocates it, Section 6).

FreeRADIUS (`mods-config/sql/main/postgresql/queries.conf`): resolve the tenant from the packet source, not from attributes the router can set.
```
authorize_check_query = "SELECT id, username, attribute, value, op FROM radcheck \
  WHERE tenant_id = (SELECT tenant_id FROM nas WHERE nasname = '%{Packet-Src-IP-Address}' AND status='ACTIVE') \
  AND username = '%{SQL-User-Name}' ORDER BY id"
authorize_reply_query = (same predicate on radreply)
group membership / group check / group reply queries: same predicate
accounting_start_query/update/stop: INSERT ... tenant_id = (SELECT tenant_id FROM nas WHERE nasname='%{Packet-Src-IP-Address}')
```
- Use `read_clients = yes` so FreeRADIUS loads clients (and per-router secrets) from `nas`; unknown sources are dropped (also fixes the shared/hardcoded secret, R9).
- `ibs_radius` cannot use the `app.*` setting, so it has its own permissive policy and least-privilege grants:
```sql
GRANT SELECT ON radcheck, radreply, radusergroup, radgroupcheck, radgroupreply, nas TO ibs_radius;
GRANT INSERT, UPDATE ON radacct, radpostauth TO ibs_radius;
CREATE POLICY radius_all ON radcheck TO ibs_radius USING (true);   -- repeat per RADIUS table
```
This is a documented exception; compensating controls are the query predicate, read-only grants, and firewall restriction of the DB port to the RADIUS host.
- App writes to RADIUS tables under the normal tenant binding (`RadiusUserService` runs in the tenant's transaction).
- Hotspot MAC-auth works unchanged: the same MAC may exist in two tenants because the tenant is decided by the NAS the request came from.

### 4.10 Uniqueness and lookup changes (D-09, D-14)
| Old | New |
|---|---|
| global unique MAC (`customer_devices`) | unique (tenant_id, mac); conflicts are per tenant |
| voucher code loops until globally unique | unique (tenant_id, code); RADIUS scoping blocks cross-tenant activation |
| `findByPhoneNumber` first match | `findByTenantIdAndPhone`; ambiguous = impossible by constraint |
| `resolveDeviceFromIp(clientIp)` | resolve router from signed router identity + tunnel/NAS (Section 6.4); client IPs overlap across tenants |
| payment_accounts default lookup | unchanged (already fail-closed) plus `UNIQUE (provider, short_code)` |

---

## 5. Application design (Java / Spring Boot)

### 5.1 Package layout
```
com.ikonex.ibs_api.platform.tenancy
  TenantContext            ThreadLocal binding (tenantId, scope, actor)
  TenantScope              runAs(tenantId, fn), runAsPlatformReadOnly(fn), forEachTenant(fn)
  TenantResolver           JWT -> binding; SYSADMIN header/cookie handling
  TenantAwareJpaTransactionManager
  TenantIdentifierResolver Hibernate CurrentTenantIdentifierResolver<UUID>
  TenantOwnedEntity        @MappedSuperclass with @TenantId
  TenantTaskDecorator      propagates binding to @Async executors
  TenantEventBinder        rebinds from event.tenantId() in listeners
  TenantGuard              assertions (requireTenant, assertSameTenant)
  TenantProvisioningService (Section 8)
  annotations: @PlatformOnly, @TenantRequired, @GlobalTable
```
Every domain module (`finance`, `billing`, `hotspot`, `pppoe`, `network`, `radius`, `communication`, `investor`) depends on `platform.tenancy`, never the reverse.

### 5.2 Resolving the tenant (who may set it)
- Non-SYSADMIN: tenant comes **only** from the JWT claim `tenantId` (UUID). `X-Company-Context` header and `ibs_company_context` cookie are ignored.
- SYSADMIN: default scope is PLATFORM (read-only across tenants). Selecting a company via header/cookie binds TENANT scope for that company, is validated against `companies`, and writes an audit record (actor, from, to, reason).
- Public/captive-portal endpoints: tenant from the **router identity** (Section 6.4) or the company subdomain; unresolvable = 404, no default.
- Gateway callbacks (M-Pesa): a small ingestion path runs in a `PLATFORM_INGEST` scope only long enough to resolve the tenant from `checkout_request_id` → intent, or `short_code` → payment account; then it rebinds to that tenant and continues. Unroutable events are stored in the platform-only `unrouted_gateway_events` table and alert.
- `UserPrincipal` carries `tenantId UUID`, `role`, and authorization scopes (`stationScope`, `investorScope`, `regionScope`). The old string `companyScope` is removed after PH-7.

### 5.3 Tenant-bound ORM (Hibernate 6.4+, **VERIFY**)
```java
@MappedSuperclass
public abstract class TenantOwnedEntity {
  @TenantId
  @Column(name = "tenant_id", nullable = false, updatable = false)
  private UUID tenantId;
}

@Component
class TenantIdentifierResolver implements CurrentTenantIdentifierResolver<UUID> {
  static final UUID NONE = new UUID(0, 0);            // matches no rows: fail closed
  public UUID resolveCurrentTenantIdentifier() {
    return TenantContext.current().filter(b -> b.scope() == TENANT)
                        .map(TenantContext.Binding::tenantId).orElse(NONE);
  }
  public boolean validateExistingCurrentSessions() { return true; }
}
```
- All tenant entities extend `TenantOwnedEntity`; services stop setting `companyId` by hand. This removes the whole class of "companyId not set / set wrongly" bugs.
- PLATFORM-scope cross-tenant reads do **not** go through the ORM; they use read-model views/SQL (`PlatformQueryRepository`, JdbcTemplate) where RLS grants `is_platform()`.
- ArchUnit rule: any `@Entity` mapped to a table not on the global allowlist must extend `TenantOwnedEntity`.

### 5.4 Binding the database session
```java
public class TenantAwareJpaTransactionManager extends JpaTransactionManager {
  @Override protected void doBegin(Object tx, TransactionDefinition def) {
    super.doBegin(tx, def);
    var b = TenantContext.current().orElse(null);
    var holder = (EntityManagerHolder) TransactionSynchronizationManager
                   .getResource(obtainEntityManagerFactory());
    holder.getEntityManager().unwrap(Session.class).doWork(conn -> {
      try (var ps = conn.prepareStatement(
        "SELECT set_config('app.tenant_id', ?, true), set_config('app.scope', ?, true)")) {
        ps.setString(1, b == null || b.tenantId() == null ? "" : b.tenantId().toString());
        ps.setString(2, b == null ? "" : b.scope().name());
        ps.execute();
      }
    });
  }
}
```
- The `true` argument makes the setting **transaction-local**: safe under Hikari and PgBouncer transaction pooling; nothing leaks to the next borrower.
- Every repository call must be inside a transaction: `spring.jpa.open-in-view=false`, service methods `@Transactional(readOnly = true)` at minimum. A call outside a transaction sees zero rows by design; a startup/CI check (`TenantBindingVerifier`) scans controllers/services for repository use without a transactional boundary.
- Native queries, `@Modifying` updates, JdbcTemplate and jOOQ inherit the same connection setting, so they are covered by RLS too.
- `REQUIRES_NEW` starts a new connection and re-runs `doBegin`, so it is bound correctly.

### 5.5 Async, events, schedulers (fixes R12)
- `@Async` executors use `TenantTaskDecorator` (captures binding at submit, restores in the worker, always clears in `finally`).
- Domain events implement `TenantEvent { UUID tenantId(); }`. Listeners (`PaymentSettledEventListener`, outage/recovery listeners) rebind from the event via `TenantEventBinder`, so they work on any thread and after `AFTER_COMMIT`.
- Scheduled jobs never run "as nobody". Use `TenantScope.forEachTenant(job)`: iterates active tenants, binds each, isolates failures per tenant (one tenant failing does not stop others), emits per-tenant metrics. Jobs affected: `InvestorBillingScheduler`, `MpesaReconciliationScheduler`, `RouterHealthScheduler`, expiry/renewal jobs, snapshot jobs.
- Advisory locks become per tenant: `pg_try_advisory_xact_lock(hashtext('mpesa-recon'), hashtext(tenantId))` (two-int form) so one tenant's slow reconciliation never blocks another. Keep transaction-scoped locks (existing principle).

### 5.6 ScopedQueryService refactor
- Remove the company predicate (now automatic: ORM filter + RLS). Keep and simplify the **authorization scopes**: station, investor, region. These stay as `Specification` builders because they are role rules, not isolation.
- Tenant-parameter tampering (`?companyId=`/`?investorId=`) on any endpoint: if present and different from the binding → 403 (existing behaviour, retained); the parameter is otherwise ignored.
- Split into two components: `TenantGuard` (isolation assertions) and `AuthorizationScopeSpecs` (station/investor/region). This deletes the duplicated specification-builder variants noted as debt.

### 5.7 Per-module change list
| Module | Changes |
|---|---|
| Finance / accounting | `AccountingService` posts to the tenant's `ledger_accounts`; entry numbering via `tenant_sequences`; period-close checks; `revenue_facts` written with posting in one transaction; per-tenant trial balance/P&L; platform consolidation read-model |
| Payments / M-Pesa | Keep DB-first, fail-closed credential resolution. Add: `UNIQUE (provider, short_code)`; callback ingestion scope (5.2); unrouted-event table; per-tenant Daraja circuit breaker and rate limiter (5.9); invariant INV-1 check before posting |
| Reconciliation | Daily Daraja pull per tenant/short code under per-tenant advisory lock; per-tenant clearing-account exceptions |
| Hotspot | Router resolved from signed identity (6.4); session tenant inherited from router; MAC/voucher unique per tenant; signed-router validation replaces client-IP device lookup; RADIUS writes bound to tenant |
| PPPoE | Tenant-owned packages and subscriptions; direct `tenant_id` on account/payment/subscription; serving router recorded on each payment for revenue facts |
| Network / NOC | Router/device FK chain; outage records tenant-bound; health scheduler per tenant; telemetry tagged with tenant at ingestion (SNMP/syslog resolve by tunnel IP) |
| RADIUS integration | `RadiusUserService` tenant-bound; Redis auth profile key `radius:{tenantId}:subscriber:{username}` (prevents cross-tenant cache hits and keeps the outage "thundering herd" mitigation) |
| Investor | Agreements, rules, ownership history, snapshots tenant-bound with composite FKs; non-overlap constraint (below); statements per tenant |
| Communication | Per-tenant credentials, sender IDs, templates, quotas, logs |
| Branding / portal | Resolve by verified domain or reserved-subdomain rules; per-tenant currency/tax/invoice layout from `tenant_settings` |
| Audit | `audit_log.tenant_id` NOT NULL + FK; append-only; records SYSADMIN context switches |
| Reporting / BI | Only through tenant-bound queries or platform views |

Ownership non-overlap (R7/R13):
```sql
CREATE EXTENSION IF NOT EXISTS btree_gist;
ALTER TABLE router_ownership_history ADD CONSTRAINT no_overlap
  EXCLUDE USING gist (tenant_id WITH =, router_id WITH =,
                      tstzrange(start_date, COALESCE(end_date,'infinity')) WITH &&);
-- plus FKs: (tenant_id, router_id) -> network_routers, (tenant_id, investor_id) -> investors,
--           (tenant_id, agreement_id) -> investor_agreements
```

### 5.8 Code to remove or change (explicit list)
1. JWT-company fallback when a device/order has no company (R6). Replace with an exception.
2. `CustomerUserRepository.findByPhoneNumber()` "first match" (R8).
3. `resolveDeviceFromIp(clientIp)` as the tenant anchor.
4. Hard-coded RADIUS shared secret in `HotspotSessionService` (R9); replace with per-router secret from `nas`.
5. Manual `setCompanyId(...)` calls across services (superseded by `@TenantId`).
6. `ScopedQueryService` company predicate and the legacy dual String/UUID handling (after PH-7).
7. Global reconciliation advisory key `2026080302L`; global `darajaPull` breaker instance.
8. Any endpoint or repository method taking a raw `companyId` to choose the data set.
9. Static `MPESA_<COMPANY>_*` environment fallback: keep only as a startup-validated migration aid, remove after all tenants have DB payment accounts.

### 5.9 Noisy-neighbour controls (P-08)
- Per-tenant bulkhead/queue for provisioning and CoA work (Resilience4j bulkhead or dedicated executor per tenant with a shared cap) so a bulk activation for one tenant cannot starve another's real-time activations.
- Per-tenant API rate limits (`tenant_quota.api_rps`) at the gateway/filter.
- Per-tenant Daraja circuit breakers: `circuitBreakerRegistry.circuitBreaker("daraja-" + tenantId)`; retry budgets per tenant. Daraja throttles by short code, so a failing tenant must not trip a global breaker.
- Per-tenant SMS/email quotas.
- After a router recovery, reconnect storms are handled with the Redis auth profile (tenant-prefixed) so RADIUS does not hit PostgreSQL per authentication.
- Observability: MDC `tenantId` on every log line; metrics tagged `tenant`; alert on unbound-connection events.

---

## 6. Network layer separation

### 6.1 What is and is not shared
- Each company runs its own MikroTik routers (behind Starlink or other uplinks). Customer LAN subnets **will overlap** across companies (e.g. 192.168.88.0/24, 10.10.10.0/24). This is safe because customer subnets never leave their router; only the **management plane** is shared.
- Management plane = outbound WireGuard tunnels from each router to the platform hub (works through Starlink CGNAT and dynamic IPs). Every router has a unique, platform-allocated tunnel address. The tunnel address is the router's network identity.

### 6.2 Address plan
- Choose one management supernet that overlaps no customer LAN or upstream range (**decision needed**: pick and record it; the current script uses 10.9.0.1 as hub and references 10.8.0.1 as a legacy RADIUS address).
- Allocate each tenant a block from it (e.g. a /20 = 4,094 routers), recorded in `tenant_network_blocks`. Router tunnel IPs are assigned inside the tenant block; a trigger rejects any `nas.tunnel_ip` outside the owning tenant's block.
- Existing routers keep their current tunnel IPs; record them in `nas`, map to a block, and re-address at the next maintenance window if they fall outside the plan.
- Benefit: firewall rules, audits and RADIUS decisions can be expressed by prefix, and the tenant of a packet is provable from its source address.

### 6.3 Hub firewall (WireGuard host)
- Peer-to-peer forwarding between tunnels: **drop**. No router can reach another router (this alone separates competitors' networks).
- Allowed hub→router: RouterOS API (8728 or API-SSL), SNMP, RADIUS CoA/Disconnect (UDP 3799). Allowed router→hub: RADIUS auth/acct (1812/1813), enrolment/portal HTTPS.
- Per-tenant nftables sets (by block) so rules and counters are per tenant; optional per-tenant WireGuard interface if you later want kernel-level separation.
- RADIUS `incoming` on routers (port 1700) must accept only the hub tunnel IP (firewall input rule), not `accept=yes` from anywhere.
- Rate-limit new tunnel handshakes and enrolment requests.

### 6.4 Router identity and the hotspot portal (fixes R6 root cause)
Problem: the portal used the **client** IP to find the device. Client IPs overlap across tenants, so it is ambiguous by construction.

Design:
- The platform generates each router's `login.html`/`rlogin.html` at enrolment and embeds a static **router public id** and signature: `rid=<uuid>&sig=HMAC(server_key, rid)`. Only the platform can produce a valid pair.
- The portal backend resolves `rid` → router → tenant. Unknown/invalid = 404.
- Defence in depth: validate that `(clientIp, clientMac)` really is a host on that router via the RouterOS API (`/ip/hotspot/host`, the existing CNA safeguard); mismatch = reject.
- The real enforcement is RADIUS: activation only works if the Access-Request arrives from that tenant's NAS (D-10). A user replaying another router's `rid` cannot obtain service on a router that is not theirs.
- Never trust a tenant/company value in the query string.

### 6.5 Per-router credentials (hardening of `config.rsc`, values intentionally not reproduced)
Findings in the current onboarding script:
1. One secret is reused for the API user password, the RADIUS shared secret, and the enrolment URL token. Compromise of one compromises all. **Rotate it now**, because it appears in a shared file.
2. SNMP community has `write-access=yes`; use read-only (or SNMPv3) unless a write use case is proven.
3. The API user is in group `full`; create a dedicated group limited to the policies the platform needs.
4. `/radius incoming accept=yes` is unrestricted (see 6.3).
5. `/ip firewall nat remove [find action=masquerade]` deletes existing NAT rules on any router that runs the script; make the script additive/idempotent.
6. Enrolment URL carries a bearer token in the path; make it single-use with expiry, and rotate after first successful fetch.

Target: per-router API credential, per-router RADIUS secret (`nas.secret`), per-router enrolment token, all generated by the platform, encrypted at rest, and rotatable from the platform (IaC principle: the onboarding script is a template rendered per router, not a hand-edited file).

### 6.6 Network-side tenancy of data flows
| Flow | Tenant anchor |
|---|---|
| RADIUS auth/acct | Packet source (tunnel IP) → `nas.tenant_id` |
| CoA/Disconnect | Sent to the router's tunnel IP for that session's router; never by username broadcast |
| SNMP traps / syslog / IPFIX | Source tunnel IP → tenant tag at ingestion; stored tenant-bound |
| RouterOS API provisioning | Credentials fetched by (tenant, router); a tenant context can only load its own routers |
| Hotspot portal | Signed router id (6.4) |
| PPPoE | RADIUS as above; username uniqueness per tenant |

### 6.7 Overlapping IPs in the database
Session/host rows are keyed `(tenant_id, router_id, ip_address)`, never `ip_address` alone. `radacct` uses `(tenant_id, acctuniqueid)`. Any query joining on client IP without router and tenant is a defect.

---

## 7. Payment, ledger and revenue flow (tenant-aware)

### 7.1 Flow
```
Portal/Customer ─► resolve tenant (router id | company context)
   ─► ServiceOrder + PaymentIntent (tenant, payment_account chosen by BACKEND from tenant)
   ─► STK push using that tenant's credentials
   ─► Callback ─► ingestion scope: checkout_request_id → intent → tenant ─► bind tenant
   ─► Level 1: raw event stored (idempotent on receipt)
   ─► Level 2: match intent → order → customer; INV-1 check
   ─► Level 3: ledger entry (tenant ledger_accounts) + revenue_fact (router grain) in ONE transaction
   ─► PaymentSettledEvent(tenantId, …) ─► provisioning/RADIUS (tenant-bound)
```

### 7.2 Invariants (each has a test)
- **INV-1** `payment_account.tenant_id = order.tenant_id = router.tenant_id`. Violation: no posting, exception `TENANT_MISMATCH`, alert.
- **INV-2** Every ledger entry is balanced and single-tenant.
- **INV-3** Every settled payment has exactly one revenue fact (plus reversals), or a suspense posting with an open exception.
- **INV-4** Per tenant and period: `gateway receipts = revenue_facts + suspense + pending`.
- **INV-5** Investor attribution on a fact equals the ownership row active at `occurred_at`.
- **INV-6** Platform total = Σ tenant totals for every report (checked nightly by a platform job).

### 7.3 Ledger posting rules per tenant
Same canonical codes for every company (template), different rows per company:
- Payment settled (hotspot): `Dr 1110 M-Pesa Clearing / Cr 4100 Hotspot Revenue` (or deferred per tenant revenue policy).
- PPPoE payment: settle invoice `Dr 1110 / Cr 1200 AR`; recognition per the tenant's configured policy.
- Outage COMPENSATE: `Dr 4900 Service Credits (contra-revenue) / Cr 2200 Deferred Revenue`, tenant-bound, linked to the outage and affected sessions.
- Investor charge: `Dr 7110/7120 / Cr 2300 Investor Payable` with investor dimension (accounting treatment per OQ-C is a posting-rule config).
- Every posting carries the 10 dimensions already implemented (company, region, location, station, router, investor, service, package, customer, transaction) with `company` replaced by `tenant_id`.

### 7.4 Reports (all bound to one tenant unless platform view)
Per tenant: trial balance, P&L, balance sheet, AR ageing, M-Pesa clearing, revenue by router / station / location / package / service, investor statements, payment↔service reconciliation and its inverse.
Platform (read-only): consolidated trial balance, tenant comparison, exception counts, INV-6 check.

---

## 8. Tenant lifecycle

### 8.1 Provisioning (idempotent, one transaction, one call)
`TenantProvisioningService.provision(ProvisionRequest)`; safe to re-run; each step is `INSERT ... ON CONFLICT DO NOTHING` or checks first.

1. `companies` row (code, legal name), `tenant_settings` (currency, timezone, tax, invoice prefix, retention, status = ONBOARDING).
2. Seed `ledger_accounts` from `chart_of_accounts` (only `default_enabled`), seed `tenant_sequences`, open the first `accounting_periods` row.
3. Default `session_accounting_policies` (PAUSE), default roles/permissions (Finance Officer, Company Finance Manager, Network Admin, Support, Sales, Investor, Customer).
4. Allocate a `tenant_network_blocks` CIDR.
5. Create the initial admin user bound to the tenant.
6. Copy platform starter packages (optional) into tenant-owned packages.
7. Branding defaults; reserve subdomain.
8. Payment account **placeholder**: tenant stays `ONBOARDING` until an active default PAYBILL/TILL exists (existing `PaymentAccountStartupValidator` rule, now also enforced at activation time, not only at startup).
9. Emit `TenantProvisioned` event; audit entry.
10. Activation gate: status moves to ACTIVE only when payment account, admin user, at least one location/station/router, and RADIUS/NAS registration checks pass.

No Java or SQL change is required for the new company. The CI **canary tenant** (Section 10) runs this exact code path.

### 8.2 Router enrolment (per tenant)
Platform creates the router row (tenant, station), allocates the tunnel IP from the tenant block, generates keys/secrets, registers `nas`, renders the onboarding script from a template, and issues a single-use enrolment token. Completion = first successful WireGuard handshake + RADIUS test.

### 8.3 Suspension and offboarding
- `SUSPENDED`: logins rejected, STK initiation blocked, `nas.status = DISABLED` (RADIUS rejects), data intact.
- `OFFBOARDING`: read-only, export job produces the tenant's data package (ledger, customers, statements).
- `ARCHIVED`: retained per `retention_years`; financial data is never hard-deleted while within retention (OQ-A). PII deletion follows the tenant's data-protection obligations.

---

## 9. Security model and threats

| Threat | Control |
|---|---|
| Parameter tampering (`?companyId`, `?investorId`) | Ignored/403; tenant only from JWT (5.2) |
| Missing tenant context | Zero rows, exception (P-01) |
| App bug omits a filter | RLS still filters (layer 2); composite FKs stop wrong links (layer 1) |
| RLS bypass via privileged role | App uses `ibs_app` (NOBYPASSRLS); lint fails if the app role is superuser/owner |
| SQL injection sets `app.tenant_id` | Parameterised SQL only; ban dynamic SQL from input; consider role-per-tenant for high-assurance tenants |
| GUC leakage across pooled connections | Transaction-local `set_config(..., true)`; concurrency test T-09 |
| Cross-tenant cache hit | Tenant-prefixed Redis keys; tenant in every cache key builder |
| Router impersonation / portal replay | Signed router id + host validation + RADIUS NAS enforcement (6.4) |
| Compromised router reaching other routers | Hub drops peer-to-peer traffic (6.3) |
| Credential reuse | Per-router secrets, per-tenant payment credentials, AES-encrypted at rest, rotation runbook |
| Secrets in files/logs | Never commit credentials; `config.rsc` template renders secrets at issue time; rotate the currently shared secret and any Daraja production credentials that were pasted into sessions or files |
| Branding/domain spoofing | Verify domain ownership (DNS TXT) before serving a custom domain; reserved subdomain list; no fallback to an unverified domain |
| SYSADMIN abuse | Platform scope read-only; writes require bound tenant + audit + optional second approver for financial actions |
| Analytics leak (telemetry) | Tag by tunnel IP at ingestion; store tenant-bound |
| Backups | Encrypted; restore procedures tenant-aware (restoring one tenant must not overwrite others) |

---

## 10. Test strategy

Run integration tests on Testcontainers PostgreSQL **connecting as `ibs_app`** (never as owner/superuser).

| ID | Test | Expectation |
|---|---|---|
| T-01 | Schema lint (`RlsCoverageTest`) | Every table with `tenant_id` has RLS enabled+forced, four policies, stamp trigger, tenant-leading index; every other table is on the global allowlist |
| T-02 | Unbound connection | Every T table returns 0 rows, inserts fail |
| T-03 | Forged tenant | Bound A: select/update/delete/insert targeting B rows → 0 rows / RLS violation |
| T-04 | Hierarchy FKs | Router with foreign station, package across tenants, device to foreign customer, investor history to foreign router → FK violation |
| T-05 | Immutability | Update/delete/truncate on `revenue_facts`, `tenant_id` change on any table → error |
| T-06 | Ledger integrity | Unbalanced entry fails at commit; posting into closed period rejected; per-tenant numbering gapless under concurrency |
| T-07 | Payment routing | Callback for tenant A never resolves tenant B credentials; INV-1 mismatch raises exception and posts nothing |
| T-08 | RADIUS | Same MAC/voucher in two tenants → each NAS gets its own profile; unknown source dropped; cross-tenant voucher cannot activate |
| T-09 | Pool leakage | 2-connection pool, parallel threads for different tenants, no cross-binding across 10k transactions |
| T-10 | Async/events | `@Async`, `AFTER_COMMIT` listener, scheduler: bound correctly; unbound = fail |
| T-11 | Platform scope | SYSADMIN ALL = read-only union; write without bound tenant fails; context switch audited |
| T-12 | Canary tenant | Provision tenant Z in CI; run golden flows (hotspot pay, PPPoE pay, outage PAUSE/COMPENSATE, investor 3% and KSh 25, refund); assert Z's ledger and facts balance and no other tenant's totals move; INV-6 holds |
| T-13 | Revenue grain | Per-router totals = ledger revenue per tenant; reversal produces negative fact; unattributed goes to suspense |
| T-14 | Ownership | Non-overlap enforced; payment before/after transfer attributed to correct investor |
| T-15 | Performance | `EXPLAIN` uses tenant-leading indexes; p95 latency before/after RLS within agreed budget; RADIUS auth latency unchanged (Redis) |
| T-16 | Migration rehearsal | On a production snapshot: zero NULLs, zero parent/child mismatches, quarantine reviewed, row counts equal before/after |
| T-17 | Portal | Invalid/foreign `rid` → 404; valid `rid` with mismatched host → reject |
| T-18 | Noisy neighbour | Flood tenant A provisioning; tenant B activation latency stays within SLO |

Definition of done for any **new table or module** (enforced by T-01 and code review):
1. `tenant_id NOT NULL` + `UNIQUE (tenant_id,id)` if it will be referenced.
2. Composite FKs to every tenant-owned parent.
3. `CALL app.secure_tenant_table(...)` + stamp and immutability triggers.
4. Tenant-leading indexes and per-tenant uniqueness.
5. Entity extends `TenantOwnedEntity`.
6. Cache keys, events, and jobs carry the tenant.
7. Tests T-02/T-03 cover it (auto-generated from the lint list).
8. Documented in the table inventory (Section 3.2).

---

## 11. Rollout plan (phases, gates, rollback)

Order matters: application tenant plumbing (PH-2) ships **before** RLS is enabled (PH-3), otherwise unbound connections would return empty data in production.

### PH-0 Baseline and guardrails (no behaviour change)
- Create roles (4.1); confirm the app can run as `ibs_app` in staging.
- Run inventory + NULL audits (Appendix C, E); classify every table (Section 3.2) and produce `global-tables.txt`.
- Externalise the hard-coded RADIUS secret (R9); rotate the shared secret found in `config.rsc` and any exposed Daraja credentials.
- Add T-01 lint in **report-only** mode; establish Testcontainers harness.
- Exit: inventory signed off, zero unknown tables, secrets rotated, harness green.

### PH-1 Tenant key expand (M2-M7)
- Add/backfill `tenant_id`, quarantine unresolvable rows, composite FKs, per-tenant uniques, triggers.
- Exit: T-16 clean on snapshot; production NULL/mismatch audits zero; app unchanged and healthy. Rollback: columns are additive; drop constraints if needed.

### PH-2 Application plumbing
- `platform.tenancy` package, `@TenantId` base entity, tenant-aware transaction manager, task decorator, event binder, `TenantScope`, JWT `tenantId` claim, SYSADMIN context rules, removal of fallbacks (5.8 items 1-3, 5).
- `open-in-view=false`; verify transactional boundaries (`TenantBindingVerifier`).
- Exit: T-09, T-10, T-11 green; production runs with the binding set on every transaction (log-only metric for unbound transactions = 0 for one full billing cycle).

### PH-3 RLS in waves (M8-M13)
Each wave: policies via `app.secure_tenant_table`, index check, tests, staging soak as `ibs_app`, production deploy, watch unbound/denied metrics.
1. Finance (`account_postings`, `expenses`, `invoices`, `statements`, ledger tables)
2. Payments/billing (`payment_accounts`, `service_orders`, `payment_intents`, gateway events, `trigger_payments`, `pppoe_payments`)
3. Customer/service (`customers`, users, `customer_devices`, hotspot sessions, PPPoE accounts/subscriptions/packages, vouchers)
4. Network (`locations`, `stations`, `network_routers`, `network_device`, outages, service credits, policies)
5. Investor (agreements, rules, ownership, snapshots)
6. Communication, branding, audit
7. RADIUS app-side tables (app role) with FreeRADIUS role exceptions (4.9)
- Exit per wave: T-02/T-03/T-04 for those tables, no unexplained empty results, p95 within budget. Rollback per wave: Appendix D script (`DISABLE ROW LEVEL SECURITY`) because the ORM filter and FKs remain as the other two layers.

### PH-4 Ledger and revenue grain
- `ledger_accounts` seeding for the three tenants (map V27 aliases), posting FKs, entry balance trigger, numbering, periods.
- `revenue_facts`, rollup trigger, Level-3 engine writes fact + posting atomically, suspense handling, INV-1..INV-4 checks.
- Historical backfill: create facts from historical postings where the router dimension exists; the rest are flagged `attribution = UNRESOLVED` in a review queue (never guessed).
- Per-tenant reports and platform consolidation read-model.
- Exit: T-06, T-12, T-13, T-14 green; finance owner reconciles each tenant's trial balance to pre-migration totals; INV-6 holds.

### PH-5 Network and RADIUS
- `nas.tenant_id`, tunnel blocks, per-router secrets; FreeRADIUS queries in **shadow mode first** (log when the tenant-scoped result differs from the legacy result), then switch.
- Portal signed router id; host validation; retire `resolveDeviceFromIp` as tenant anchor.
- Hub firewall (peer isolation, allowed flows); SNMP read-only; API group least-privilege; RADIUS incoming restricted.
- Re-render onboarding scripts from the template and roll out per router with maintenance windows.
- Exit: T-08, T-17 green; shadow diff = 0 for 7 days; zero unknown-source RADIUS packets except expected noise.

### PH-6 Onboarding automation and noisy-neighbour controls
- `TenantProvisioningService`, activation gate, suspension/offboarding, per-tenant breakers/bulkheads/quotas.
- CI canary tenant (T-12) on every merge to main.
- Exit: a fourth company (test) is provisioned end to end with no code or migration changes; T-18 green.

### PH-7 Contract and cleanup
- Drop VARCHAR `company_id` after two releases with zero reads (verified by instrumentation); remove `ScopedQueryService` company predicate and legacy dual String/UUID paths; remove `MPESA_<COMPANY>_*` env fallback; delete dead variants (P-07).
- Enable T-01 lint as a **blocking** CI gate.
- Exit: single tenancy pattern remains; documentation updated; this blueprint becomes the maintained reference.

Feature flags: `tenancy.strictBinding` (throw on unbound transaction vs log), `tenancy.radius.shadowMode`, `tenancy.revenueFacts.enabled`. All default to the safe (strict) setting in new environments.

---

## 12. Traceability matrix

### 12.1 Risks from the regression analysis
| Risk | Resolution | Section | Phase | Test |
|---|---|---|---|---|
| R1 pppoe_packages global | tenant-owned + composite FK | 3.2, 4.4, D-13 | PH-1 | T-04 |
| R2 customer_devices no company | tenant_id + FK + per-tenant mac | 3.2, 4.10 | PH-1/3 | T-03, T-04 |
| R3 radcheck/radreply/radacct global | tenant_id + NAS-resolved queries | 4.9 | PH-5 | T-08 |
| R4 company code change breaks refs | UUID key, immutable code | D-01, 4.3 | PH-1/7 | T-05 |
| R5 nas global | tenant_id, tunnel block, per-router secret | 4.9, 6.2 | PH-5 | T-08 |
| R6 NULL device company falls back to JWT | inherited tenant, no fallback, signed router id | P-02, 5.8, 6.4 | PH-2/5 | T-02, T-17 |
| R7 router_ownership_history global | tenant_id + composite FKs + non-overlap | 5.7 | PH-1/3 | T-04, T-14 |
| R8 phone lookup ambiguous | (tenant, phone) unique, tenant in login | D-14, 4.10 | PH-1/2 | T-03 |
| R9 hard-coded RADIUS secret | per-router secret from nas | 4.9, 6.5 | PH-0/5 | T-08 |
| R10 global COA only | template + ledger_accounts | D-05, 4.6 | PH-4 | T-06, T-12 |
| R11 station_id free text | BIGINT FK chain | 4.4 | PH-1 | T-04 |
| R12 ThreadLocal in async | decorator, event binder, forEachTenant | 5.5 | PH-2 | T-10 |
| R13 snapshot vs router company change | D-12 retire/re-register; effective-dated ownership | D-12, 5.7 | PH-4 | T-14 |

### 12.2 Open questions from the analysis
| OQ | Answer |
|---|---|
| OQ-1 pppoe_packages company-scoped? | Yes (D-13) |
| OQ-2 companies.code change? | Not allowed; immutable alias; UUID is the key (D-01) |
| OQ-3 nas company-scoped? | Yes; tenant resolved from tunnel IP (D-10, 4.9) |
| OQ-4 ChartOfAccount per company? | Template + per-tenant `ledger_accounts` (D-05) |
| OQ-5 phone in multiple companies? | Allowed; tenant always resolved first; unique per tenant (D-09, D-14) |

### 12.3 Your three additional requirements
| Requirement | Resolution |
|---|---|
| RLS across finance, networking, billing, communication per company | PH-3 waves, standard procedure, lint gate (4.2, 11) |
| Per-company subledger, revenue per company beyond the universal chart | Template + `ledger_accounts`, per-tenant numbering/periods/reports, platform consolidation (4.6, 7) |
| Revenue tracked per MikroTik per payment | `revenue_facts` grain + router rollup, INV-1..INV-6 (4.7, 7.2) |
| New company causes no breaks | Provisioning service + canary tenant + lint + definition of done (8.1, 10) |

---

## Appendix A: Glossary
Tenant: a company/ISP. Tenant binding: the tenant + scope set for the current transaction. Platform scope: read-only cross-tenant view for SYSADMIN. Fact: immutable revenue row. NAS: the router as a RADIUS client. Tunnel IP: router's WireGuard management address. Quarantine: rows that could not be assigned a tenant during backfill, held for human review.

## Appendix B: Lint query (T-01 core)
```sql
-- tables with tenant_id but missing/insufficient RLS
SELECT c.relname
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
JOIN pg_attribute a ON a.attrelid=c.oid AND a.attname='tenant_id' AND NOT a.attisdropped
WHERE n.nspname='public' AND c.relkind IN ('r','p')
  AND (NOT c.relrowsecurity OR NOT c.relforcerowsecurity
       OR (SELECT count(*) FROM pg_policy p WHERE p.polrelid=c.oid) < 4);

-- tables WITHOUT tenant_id that are not on the allowlist (pass allowlist as a parameter)
SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind IN ('r','p')
  AND NOT EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attname='tenant_id' AND NOT a.attisdropped)
  AND c.relname <> ALL (:global_allowlist);

-- app role must not be privileged
SELECT rolname FROM pg_roles WHERE rolname='ibs_app' AND (rolsuper OR rolbypassrls);
```

## Appendix C: Pre-deploy audit checks (read-only; run before M6 and each RLS wave)
1. Rows with NULL `tenant_id` per table (must be 0 before NOT NULL).
2. Parent/child tenant mismatches: e.g. `network_routers r JOIN stations s ON s.idxno = r.station_idxno WHERE r.tenant_id <> s.tenant_id`; same for devices→routers, sessions→routers, payments→sessions/accounts, postings→routers, subscriptions→packages, ownership→routers.
3. Devices/routers with NULL company: `SELECT id, name FROM network_device WHERE company_id IS NULL;`
4. Orphaned `company_id` codes not present in `companies.code`.
5. Duplicate keys that would violate new per-tenant uniques (username, mac, voucher, phone) within a tenant.
6. Payment accounts: exactly one active default per tenant; no shared `short_code`.
7. Tunnel IPs outside the tenant block; duplicate `nas.nasname`.
8. Postings referencing accounts missing from the tenant ledger; unbalanced entries.
9. Ownership history overlaps per router.
10. Row counts per table equal before/after backfill.

## Appendix D: Per-wave rollback
```sql
ALTER TABLE <t> DISABLE ROW LEVEL SECURITY;   -- keeps FKs and ORM filter as remaining layers
-- policies remain defined; re-enable by ENABLE ROW LEVEL SECURITY after the fix
```
Record the rollback in the incident log; a rollback is a signal to add a test, not just to retry.

## Appendix E: Inventory audit query (VERIFY table names)
```sql
SELECT c.relname,
       EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attname='tenant_id') AS has_tenant_id,
       EXISTS (SELECT 1 FROM pg_attribute a WHERE a.attrelid=c.oid AND a.attname IN ('company_id','company_code')) AS has_company_col,
       c.relrowsecurity AS rls_on
FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
WHERE n.nspname='public' AND c.relkind IN ('r','p')
ORDER BY has_tenant_id, has_company_col, c.relname;
```
Use the output to correct Section 3.2 before PH-1; every table must end in exactly one class (T, G, P, S).

---
End of document. Change control: edits to Sections 2 (decisions), 4.2 (RLS pattern) and 7.2 (invariants) require review; everything else may evolve with the codebase.

---

## 13. Transition and cutover mechanics (v1.1 amendment)

Origin: review of the Sprint-1 implementation plan (branch `feat/multi-tenancy`, migrations M1-M14) against this blueprint. Where this section conflicts with Sections 4.5 or 11, this section wins.

### 13.1 Decision D-15: how the application moves from `companyId` String to `tenantId` UUID
**Chosen: database-enforced sync during expand, ONE application cutover release, RLS only afterwards, bounded contract.** Not a single atomic deploy, and not a long application-level dual-write window.

Why not a single atomic deploy at M3:
1. Application and database cannot change atomically. Rolling deploys run old and new instances together, and JWTs issued before the release do not carry `tenantId`. "Atomic" is not achievable, only "simultaneous enough to hope".
2. The plan already deploys M3-M13 as separate steps; the real question is only whether ~85 Java files change in the same release as the first schema change. Doing so puts the blast radius on the payment path.
3. The risk you want to avoid (belt-and-braces drift) is best removed **in the database**, not by a big bang: a sync trigger makes drift impossible whichever app version writes.

What we keep from your instinct: the **application never dual-writes**. No `@PrePersist` copying between fields, no service code touching both columns. The database owns the transitional sync (13.3), and it is deleted in M14 with a hard gate.

### 13.2 Release train (each release independently deployable and reversible by a forward fix)
| Release | Contents | Gate to proceed |
|---|---|---|
| R0 Prep (no tenant schema change) | Roles **and grants** (13.11), dev Flyway + `ibs_app` in dev, `TenantRegistry`, single-ThreadLocal `TenantContext` with legacy facade (13.8), `RlsEffectivenessVerifier` (log-only), ArchUnit rules, env-fallback usage counter (13.12), `_tenant_quarantine` (13.5) | Staging runs as `ibs_app`; verifier reports non-privileged role |
| R1 Expand | M1, M2, M3a-d (nullable `tenant_id`, `router_id` on `network_device`), sync triggers (13.3), backfill as ops procedure (13.7), M5 verify, M6 constrain | Quarantine empty; M5 zero; NOT NULL + composite FKs validated. **Application unchanged** |
| R2 App cutover | Entities to `@TenantId`, JWT dual claim, `TenantAwareJpaTransactionManager` binding, `AuthorizationScopeSpecs`, router-identity portal, MpesaService UUID overloads. RLS still OFF; `tenancy.strictBinding=log` | Unbound-transaction metric = 0 for one full billing cycle; per-company payment flows green |
| R3 RLS waves | M8-M13, one wave per release; FreeRADIUS shadow mode | Per wave: T-02/T-03/T-04, no empty-result anomalies, RLS-effective verifier green |
| R4 Contract | Drop sync triggers, drop VARCHAR `company_id` (M14), remove legacy facade and `CompanyContextFilter` | Two clean releases; instrumentation shows zero reads of `company_id`. **Sunset gate:** CI fails if sync triggers still exist after the agreed date |

Ordering rule (corrects the plan's rollout list): **application tenant binding (R2) must ship before any RLS wave (R3)**. RLS with FORCE and no GUC binding returns zero rows in production.

### 13.3 Transitional sync trigger (tables that have a legacy `company_id`)
```sql
CREATE OR REPLACE FUNCTION app.sync_tenant_company() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE v_id uuid; v_code text;
BEGIN
  IF NEW.tenant_id IS NULL AND NEW.company_id IS NOT NULL THEN
    SELECT id INTO v_id FROM companies WHERE lower(btrim(code)) = lower(btrim(NEW.company_id));
    IF v_id IS NULL THEN RAISE EXCEPTION 'unknown company_id % on %', NEW.company_id, TG_TABLE_NAME; END IF;
    NEW.tenant_id := v_id;
  ELSIF NEW.tenant_id IS NOT NULL AND NEW.company_id IS NULL THEN
    SELECT code INTO v_code FROM companies WHERE id = NEW.tenant_id;
    NEW.company_id := v_code;                       -- new app writes tenant_id only; legacy readers still work
  ELSIF NEW.tenant_id IS NOT NULL AND NEW.company_id IS NOT NULL THEN
    IF NOT EXISTS (SELECT 1 FROM companies
                   WHERE id = NEW.tenant_id AND lower(btrim(code)) = lower(btrim(NEW.company_id))) THEN
      RAISE EXCEPTION 'tenant_id/company_id disagree on %', TG_TABLE_NAME;
    END IF;
  ELSIF NEW.tenant_id IS NULL AND NEW.company_id IS NULL THEN
    NEW.tenant_id := app.tenant_id();               -- last resort: session binding; still NULL => NOT NULL/exception
  END IF;
  IF TG_OP = 'UPDATE' AND OLD.tenant_id IS NOT NULL AND NEW.tenant_id IS DISTINCT FROM OLD.tenant_id THEN
    RAISE EXCEPTION 'tenant_id is immutable on %', TG_TABLE_NAME;   -- allows NULL -> value (backfill) only
  END IF;
  RETURN NEW;
END $$;
-- per table: CREATE TRIGGER trg_sync_tenant BEFORE INSERT OR UPDATE ON <t>
--            FOR EACH ROW EXECUTE FUNCTION app.sync_tenant_company();
```
- This closes your `UPDATE ... SET tenant_id = NULL` concern in the pre-RLS window: the trigger re-derives it from `company_id`, and an attempt to change a non-null value raises.
- Tables **without** `company_id` (`pppoe_packages`, `customer_devices`, some child tables) use a per-table `app.inherit_tenant_from_parent` trigger generated from the FK chain (device from customer, session from router), never from the GUC alone.
- After M6 (`NOT NULL`), M7 (immutability), M8+ (RLS `WITH CHECK`), an update to NULL or to another tenant is rejected by three independent mechanisms.
- **Bug in the plan's M7:** `trg_tenant_immutable_del BEFORE DELETE` calling a function that references `NEW` fails on every DELETE (`NEW` is unassigned in delete triggers). Do not create a delete trigger; deletion is governed by RLS (`tenant_delete`) and privileges. Also, the plan's immutability function raises on NULL→value, so it would break backfill if installed early; use the `OLD.tenant_id IS NOT NULL` form above.

### 13.4 Guarding against wrong or NULL `tenant_id` in code
1. Entities: `tenant_id` mapped **once** via `@TenantId` (`updatable=false`). The plan's suggestion to add a second read-only mapping of the same column fails with a repeated-column mapping error; legacy `company_id` is mapped read-only as a String until R4.
2. ArchUnit/CI rule: fail the build if Java or SQL outside migrations assigns `tenant_id` explicitly (`SET tenant_id`, `setTenantId(`, column lists containing `tenant_id` in INSERT), except the platform ingestion path and provisioning service.
3. Remove `@PrePersist/@PreUpdate` copies of tenant (the ORM already stamps); keep only an assertion that fails if a bound tenant differs from the entity's.
4. The sync trigger (13.3) plus composite FKs backstop everything else.

### 13.5 `_tenant_quarantine` (created in R0, before M4)
```sql
CREATE TABLE _tenant_quarantine (            -- class P: platform only, no tenant RLS, owner ibs_owner
  id bigserial PRIMARY KEY,
  source_table text NOT NULL, source_pk text NOT NULL,
  reason text NOT NULL,                       -- NO_COMPANY | UNKNOWN_COMPANY | PARENT_MISMATCH | AMBIGUOUS_PARENT | ...
  legacy_company_id text, candidate_tenant_ids uuid[],
  detected_at timestamptz NOT NULL DEFAULT now(),
  status text NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN','RESOLVED','WONT_FIX')),
  resolved_tenant_id uuid REFERENCES companies(id), resolved_by text, resolved_at timestamptz, note text,
  UNIQUE (source_table, source_pk)
);
```
- **Reference, do not move.** Financial and payment rows are never deleted or relocated; the quarantine row points at them while their `tenant_id` stays NULL. M6 is blocked while any OPEN row exists.
- **Resolution is a human decision** (finance/network owner) recorded through a platform-only script or SYSADMIN endpoint that sets `resolved_tenant_id` and applies it. Automation is allowed only for deterministic re-inheritance after a parent is resolved (children re-run Rule B), never for guessing.
- Ownership: platform team; reviewed in the M5 sign-off.

### 13.6 Router/device tenant invariant (catch mismatches before M6)
Facts from the analysis: `network_device` links to `network_routers` today by IP, and `network_device.station_id` is free text. The plan's M5b joins `d.router_id`, which does not exist yet. Therefore in M3 add `network_device.router_id` and backfill it by IP, with these rules:
- **Authoritative chain is physical:** `station → location → company` (D-03). Device and router company must equal their station's company.
- Detect first (read-only, before backfill):
```sql
-- same logical router, different company
SELECT d.id, d.company_id, r.id, r.company_id
FROM network_device d JOIN network_routers r ON r.ip_address = d.ip_address
WHERE lower(btrim(d.company_id)) IS DISTINCT FROM lower(btrim(r.company_id));
-- ambiguous IP matches
SELECT ip_address, count(*) FROM network_routers GROUP BY 1 HAVING count(*) > 1;
-- device/router disagreeing with their station's company
```
- Any hit goes to quarantine (`PARENT_MISMATCH` / `AMBIGUOUS_PARENT`); none are auto-resolved. This is exactly the cross-company payment failure path (R6).
- Code-level assertion: `assertDeviceTenant` (with an explicit null check instead of `equals` on a possibly-null value) plus a nightly `TenantConsistencyChecker` running the same queries until M6 retires the need.
- Correct M5b: compare pairs with `a IS DISTINCT FROM b OR b IS DISTINCT FROM c OR ...`; a row-value `IS DISTINCT` needs a right-hand row.

### 13.7 Backfill and constraint mechanics
- **`pppoe_packages` has no company column**, so it cannot be backfilled by copying. Rule: derive owner tenants from subscriptions (`pppoe_subscriptions → pppoe_accounts.company_id`). One owner tenant: assign. Zero: quarantine (`NO_COMPANY`), human decision. More than one: **clone the package per tenant and repoint subscriptions** (new ids), keep the original inactive. Same approach for any other shared global reference.
- `customer_devices`: inherit from `customers` via `customer_idxno`.
- `UNIQUE (tenant_id, id)`: if `id` is already the primary key it can never be violated; it exists only as the composite-FK target. If any table's `id` is not actually unique, fix that first.
- **Locks:** create unique indexes with `CREATE UNIQUE INDEX CONCURRENTLY` then `ADD CONSTRAINT ... USING INDEX`; this needs Flyway `executeInTransaction=false` for those scripts. Build tenant-leading indexes on `account_postings`/`radacct` concurrently too.
- **NOT NULL without a long lock:** `ADD CONSTRAINT c CHECK (tenant_id IS NOT NULL) NOT VALID; VALIDATE CONSTRAINT c; ALTER COLUMN tenant_id SET NOT NULL; DROP CONSTRAINT c;`
- **Batching:** a Flyway migration is one transaction, so "10,000 rows per statement" inside it is still one huge transaction (long locks, WAL bloat). Run backfill as a resumable procedure with `COMMIT` per batch (`CALL app.backfill_tenant('table', batch_size)`, executed by ops as `ibs_migrator`), logged with row counts. Flyway then contains only the M5 assertion migration that raises if any NULL or quarantine row remains.
- Normalise before matching: list `SELECT DISTINCT company_id` (case, whitespace, aliases) and fix or map variants; the sync trigger uses `lower(btrim())`.
- Fix plan typo: `routing_ownership_history` should be `router_ownership_history`.

### 13.8 One ThreadLocal, two APIs
- Exactly one ThreadLocal: `platform.tenancy.TenantContext` (UUID). The old `security.context.TenantContext` becomes a thin **facade** with no state: `getCompanyCode()` maps the bound UUID to a code through `TenantRegistry` (in-memory `id ↔ code`, refreshed on provisioning events); `setCompanyCode(code)` maps code to UUID and delegates. Deprecated, deleted in R4.
- JWT: issue **both** `companyId` and `tenantId` claims; resolver prefers `tenantId`, else maps the legacy claim via the registry, else rejects (fail-closed). Remove the legacy claim after token TTL post-R4.
- `CompanyContextFilter` (SYSADMIN header/cookie) delegates to `TenantResolver` in R2 so the two never disagree.

### 13.9 SQL casting strategy (`JdbcNasRouterRepository` and any raw SQL)
- **S-1** Never compare through `uuid::text`; it is not index-friendly. Resolve to a UUID in Java (`TenantRegistry`) and pass a bound UUID parameter.
- **S-2** Transition-only expression, valid until M6: `COALESCE(d.tenant_id, (SELECT c.id FROM companies c WHERE lower(btrim(c.code)) = lower(btrim(d.company_id))))`. No cast, sargable. Delete after M6.
- **S-3** The `COALESCE(device_company_id, router_company_id)` fallback is the R6 bug: replace it with `d.tenant_id` and the join predicate `AND d.tenant_id = r.tenant_id`; mismatches are excluded and logged, never coalesced.
- Add a CI grep rule for `::text`/`::varchar` on `tenant_id` or `companies.id`.

### 13.10 Corrected transaction-manager binding
The plan's `entityManagerFactory.unwrap(SessionFactory.class).getCurrentSession().doWork(...)` has two problems: `doWork` returns `void` (it cannot be assigned), and `getCurrentSession()` depends on a current-session context that may not be configured in this Spring Boot 3.5 / Hibernate 6 setup. Use the transaction-bound EntityManager (as in 5.4):
```java
var holder = (EntityManagerHolder) TransactionSynchronizationManager
                 .getResource(obtainEntityManagerFactory());
holder.getEntityManager().unwrap(Session.class).doWork(conn -> { /* set_config(..., true) */ });
```
**VERIFY by test, not by reading:** T-09 must assert that `current_setting('app.tenant_id')` is visible in a *later statement of the same transaction*, that it is empty in the next transaction on the same pooled connection, and that it works with `REQUIRES_NEW`. Because `set_config(..., true)` outside a transaction is discarded at statement end, the test also proves the connection is already inside the transaction when the call runs. Also use `CurrentTenantIdentifierResolver<UUID>` (generic form).

### 13.11 Dev, roles and grants
- Enable Flyway in dev (`application-dev.properties`): `spring.flyway.enabled=true`, with two datasources: Flyway as `ibs_migrator`, application as `ibs_app`. Set `spring.jpa.hibernate.ddl-auto=none|validate`. Developers must run **as `ibs_app` with RLS on** so isolation defects surface in dev, not staging.
- Roles are cluster-level: create them in a DB init script (docker entrypoint / ops script), and make M1 idempotent (`IF NOT EXISTS`) and self-guarding.
- The plan lacks grants. M1 must include `GRANT USAGE ON SCHEMA public, app`, `GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES`, `GRANT USAGE, SELECT ON ALL SEQUENCES` to `ibs_app`, and `ALTER DEFAULT PRIVILEGES FOR ROLE ibs_owner ...` so future tables are covered. Point `ibs_radius` grants at the RADIUS tables only.
- `RlsEffectivenessVerifier` at startup: fail (prod) / warn (dev) if `current_user` is superuser or has BYPASSRLS, or if a T table lacks forced RLS. If production currently connects as a privileged user, RLS would silently do nothing; switching the datasource to `ibs_app` is itself a tracked release step.

### 13.12 Env-var M-Pesa fallback (decoupled from M3)
Removing the fallback is independent of the schema work. Evidence-based approach:
1. Add a counter and WARN log each time `CompanyMpesaCredentialsResolver` serves from env vars.
2. Put it behind `mpesa.legacy-env-fallback.enabled` (default false in new environments).
3. Remove the code after the counter is zero for an agreed period in production.
The `PaymentAccountStartupValidator` already refuses to start when an active company lacks an eligible default account, and your gate states all three companies have one today, so the fallback should already be dead for active companies; the counter proves it. Keep `getAccessTokenForCompany(String)` as a deprecated overload delegating to the UUID version via `TenantRegistry` until R4.

### 13.13 Other corrections to the Sprint-1 plan
1. **Rollback:** Flyway Community has no undo migrations; "Flyway down-migration" is not available. Prepare reviewed forward-fix scripts per step (Appendix D pattern) and treat `DISABLE ROW LEVEL SECURITY` as the RLS rollback.
2. **`outOfOrder=true` is a hazard here:** the M-steps have strict dependencies. Turn it off for the tenancy window or make every migration self-guarding (raise if the predecessor state is not met, e.g. M6 asserts zero NULLs and empty quarantine).
3. **Router HMAC key (plan OQ-5) must not live in `companies.branding` jsonb:** branding is served by the public branding controller and readable in tenant scope, so a leak lets anyone forge `rid` signatures. Use a platform secret (secret manager/env) with a key id (`kid`) for rotation, or a per-router key stored encrypted with the router credentials.
4. **Management supernet (plan OQ-2):** the onboarding script uses 10.9.0.1 as the hub/RADIUS address and mentions 10.8.0.1; a `10.9.0.0/16` block must exclude those and every existing router tunnel address. Inventory current tunnel IPs before carving `/20` blocks.
5. Backfill Rule A/B/C assume columns that may not exist yet (`stations.location_idxno`, `network_device.router_id`); confirm against the schema (Appendix E) before writing the scripts.
6. Add the parent-side composite targets (`UNIQUE (tenant_id, id)`) for every table used as an FK parent, not only the ones listed (also `customers`, `stations` on `idxno`, `network_device`, `hotspot_session`, `payment_intents`).
7. Rollout list: move "application tenant binding" before the RLS waves (13.2).
8. `@PrePersist` belt-and-braces and the second `tenant_id` mapping in plan 8.1 are removed (13.4).

### 13.14 Developer contract: how new code is written after this change
The company/ISP remains the tenant, and the physical layout (region → location → station → router → device) is unchanged; only keys and enforcement change.
1. Never set or pass a tenant. Entities extend `TenantOwnedEntity`; the ORM stamps and filters.
2. Every data access is inside a transaction (`open-in-view=false`).
3. New tables follow the Definition of Done in Section 10 (composite FKs, `app.secure_tenant_table`, tenant-leading indexes, per-tenant uniques).
4. Raw SQL: bound UUID parameters only, no casts, always include the tenant in joins across tables; cross-tenant reads only through `PlatformQueryRepository`.
5. Background work: `TenantScope.runAs/forEachTenant`; events carry `tenantId`; cache keys are tenant-prefixed.
6. Code that needs a company code for display goes through `TenantRegistry`, never by string-comparing codes for authorization.

---

## 14. Company, station, MikroTik and investor structure (v1.2 amendment)

Origin: structure confirmed by the product owner. Where this section conflicts with Sections 2-7 or ACCOUNTING 102 naming, this section wins.

### 14.1 Confirmed structure
- One company (ISP, the tenant) has many stations. **One station = one MikroTik**, so a company has many MikroTiks.
- A company has one or more investors. An investor can fund one or more MikroTiks **within the same company**, and can also invest in **more than one company**.

### 14.2 Decisions
| ID | Decision |
|---|---|
| D-16 | Station ↔ MikroTik is 1:1 **for the active device**. Enforce with `UNIQUE (tenant_id, station_idxno) WHERE status = 'ACTIVE'` on `network_routers` and `UNIQUE (tenant_id, router_id)` on `network_device`. Hardware replacement = retire the old router row, register a new one on the same station. The station keeps its identity, so revenue history per station survives a device swap; revenue per router stays the asset-level view. |
| D-17 | **Investor is a global party, not a tenant.** Tenancy stays company-only. An investor is linked to each company through a tenant-owned link row (`company_investors`) and per-company agreements. |
| D-18 | Ownership is per router, effective-dated, **one investor at a time per router** (assumption; a router with no active row is company-owned). If co-investment is ever needed, add `share_pct` and replace the non-overlap constraint with a "shares sum to 100" rule. |
| D-19 | Statements, charges, payables and ledger entries are **per (company, investor, period)**. An investor in two companies receives two separate statements. No cross-company netting. A cross-company "portfolio" view exists but is read-only and informational. |
| D-20 | Investor codes are company-neutral (`INV-000123`), superseding the `INV-BDK-004` style in ACCOUNTING 102, which cannot represent an investor in two companies. Company-specific identity lives on the link row and the agreement code (e.g. `AGR-BDK-...`). |

### 14.3 Tables (VERIFY against current `investor_agreements`, `router_ownership_history`, `investor_billing_snapshots`; the analysis shows `investor_id` as a bare UUID with no registry)
```sql
CREATE TABLE investors (                       -- global party registry (class P)
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  code varchar(20) NOT NULL UNIQUE CHECK (code ~ '^INV-[0-9]{6}$'),
  legal_name text NOT NULL, status text NOT NULL DEFAULT 'ACTIVE',
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE company_investors (               -- tenant-owned link (class T)
  tenant_id uuid NOT NULL REFERENCES companies(id),
  investor_id uuid NOT NULL REFERENCES investors(id),
  display_name text, contact jsonb, status text NOT NULL DEFAULT 'ACTIVE', since date,
  PRIMARY KEY (tenant_id, investor_id)
);
ALTER TABLE investor_agreements
  ADD UNIQUE (tenant_id, id, investor_id),
  ADD FOREIGN KEY (tenant_id, investor_id) REFERENCES company_investors (tenant_id, investor_id);
ALTER TABLE router_ownership_history
  ADD FOREIGN KEY (tenant_id, router_id)   REFERENCES network_routers (tenant_id, id),
  ADD FOREIGN KEY (tenant_id, agreement_id, investor_id)
      REFERENCES investor_agreements (tenant_id, id, investor_id);   -- agreement must belong to that investor
-- non-overlap constraint from Section 5.7 stays
ALTER TABLE investor_billing_snapshots   -- replaces uq_investor_period (investor, period) which collides across companies
  ADD CONSTRAINT uq_snapshot UNIQUE (tenant_id, investor_id, period_year_month);
CREATE TABLE investor_billing_snapshot_lines (
  tenant_id uuid NOT NULL, snapshot_id uuid NOT NULL, agreement_id uuid NOT NULL, router_id bigint,
  service_type text NOT NULL, basis text NOT NULL, base_amount numeric(14,2) NOT NULL,
  rate numeric(12,4) NOT NULL, charge numeric(14,2) NOT NULL,
  FOREIGN KEY (tenant_id, snapshot_id) REFERENCES investor_billing_snapshots (tenant_id, id)
);
```
- `investors` is class P: no direct tenant column. A company can read only investors linked to it: policy `EXISTS (SELECT 1 FROM company_investors ci WHERE ci.investor_id = investors.id)` (the inner table is already tenant-filtered). Company A can never see that the same investor is also in company B.
- **Different rates per router** without changing the rule engine: give each router group its own agreement; `router_ownership_history.agreement_id` selects the agreement and therefore the rules.
- Naming: `RTR-…`/`STN-…` codes stay independent; the 1:1 rule is enforced by constraint, not by matching numbers.

### 14.4 The flow line (with existing components)
```
Customer pays  ──►  router (signed rid | PPPoE serving router)
   router ► station ► location ► COMPANY (tenant)          [composite FKs, D-03/D-16]
   COMPANY ► default PAYBILL/TILL ► STK ► callback          [existing, fail-closed]
   Level 1-2 reconcile ► Level 3 in ONE tx:
        ledger entry (company books, 10 dims)              [AccountingService]
        revenue_fact (router grain, station, investor)     [new, D-06]
   owner at payment time = RevenueAllocationEngine         [findActiveOwnerAtDate(router, ts)]
        ► investorId + agreementId (stored on the fact)
   month-end, per company, per investor  (InvestorBillingScheduler.forEachTenant)
        hotspot base = Σ facts of that investor's routers
        PPPoE base   = active subscribers on those routers at snapshot
        rules from the agreement (3% / KSh 25)             [InvestorChargeEngine]
        ► snapshot + lines ► posting (dims: company, investor) ► statement
```
What already exists and how it maps:
| Existing | Change |
|---|---|
| `RevenueAllocationEngine.findActiveOwnerAtDate` | Same API, now tenant-bound; result persisted on `revenue_facts` (`investor_id`, `ownership_id`) so history never recomputes |
| `InvestorChargeEngine` (rules per agreement) | Unchanged logic; base amounts come from `revenue_facts` and the subscriber snapshot instead of scanning postings |
| `InvestorBillingScheduler` | Runs under `TenantScope.forEachTenant`; loops `company_investors`; writes snapshot + lines; one snapshot per (tenant, investor, period) |
| `AccountingService.postInvestorLiability` | Dimensions use `tenantId` + `investorId`; per-tenant ledger accounts |
| `router_ownership_history` (no company, R7) | Add `tenant_id`, composite FKs, non-overlap |
| `investor_agreements` (company-scoped UUID) | Add link FK to `company_investors`; several agreements per investor per company allowed |
| `uq_investor_period` | Must include the company (14.3), otherwise the same investor in two companies collides |
| `UserPrincipal.investorScope` + Specifications | Keep for the ORM layer; add database enforcement (14.5) |
| PPPoE active-subscriber count | Subscriber → serving router (= station's router under D-16) → owner at the snapshot instant |

### 14.5 Investor access model (tenancy is single-company; investors can span companies)
**Narrowed by Section 17 (17.2, D-35/D-36):** for the current build, an investor's own login is monitoring-only — revenue flowing through their own routers, nothing else. The design below is written to reflect that narrowed scope directly (rather than the wider "own statements/agreements" version originally drafted here); the wider version is preserved as the future to-do in 17.2 for whenever that scope is greenlit. Company Admin and SYSADMIN visibility into `investor_agreements`/`investor_billing_snapshots` (16.3) is unaffected — only the investor's own access is narrowed.

An investor login is **not** a tenant login. Use two mechanisms:
1. **Company context (normal case).** The investor user has an `investorId` and a list of memberships (`company_investors`). They pick a company; the tenant is bound to that company (validated against membership, audited like a SYSADMIN switch), and `app.investor_id` is also set. RLS then adds a *restrictive* policy on investor-facing tables, in addition to the tenant policy:
```sql
CREATE OR REPLACE FUNCTION app.investor_id() RETURNS uuid LANGUAGE sql STABLE AS
$$ SELECT NULLIF(current_setting('app.investor_id', true), '')::uuid $$;
-- the ONLY allow-rows for an investor session: revenue attributed to routers they own
CREATE POLICY investor_scope ON revenue_facts AS RESTRICTIVE FOR SELECT TO ibs_app
  USING ((SELECT app.investor_id()) IS NULL OR investor_id = (SELECT app.investor_id()));
-- same allow on revenue_router_daily
-- router_ownership_history: allow own rows (needed only to resolve which routers are theirs), but the API
-- exposes only a narrow projection (router/station identity + since date), never agreement_id (17.2)
CREATE POLICY investor_scope ON router_ownership_history AS RESTRICTIVE FOR SELECT TO ibs_app
  USING ((SELECT app.investor_id()) IS NULL OR investor_id = (SELECT app.investor_id()));
-- everything else an investor session might touch is denied by default (fail-closed, P-01):
-- investor_agreements, revenue_share_rules, investor_billing_snapshots(+lines), customer/payment/ledger tables
CREATE POLICY investor_scope_deny ON investor_agreements        AS RESTRICTIVE FOR SELECT TO ibs_app
  USING ((SELECT app.investor_id()) IS NULL);   -- deferred, 17.2 — investor sessions see none of these
-- same deny on revenue_share_rules, investor_billing_snapshots, investor_billing_snapshot_lines,
-- and on customer/payment/ledger tables generally
```
   Investors read money only through `revenue_facts`/`revenue_router_daily`, scoped to routers they own via `router_ownership_history`; never through payment, customer, ledger, agreement, or statement tables.
2. **Portfolio view (cross-company, read-only).** Scope `INVESTOR` (no tenant bound, `app.investor_id` set) with an extra permissive SELECT policy only on `revenue_router_daily`: `app.scope = 'INVESTOR' AND investor_id = app.investor_id()`. Writes never allowed. Shows revenue totals per company and per router, never a statement/charge figure (those stay deferred per 17.2) and never another party's data.
- JWT: `investorId` claim plus memberships resolved server-side, not trusted from the client.

### 14.6 Additional tests
| ID | Test | Expectation |
|---|---|---|
| T-19 | Investor in companies A and B | Two statements, no unique-key collision, ledgers and payables stay in each company |
| T-20 | Company A staff reads investors | Sees only investors linked to A, and no trace of the investor's participation in B |
| T-21 | Investor session in company A | Sees only own routers' revenue facts; agreement, statement, payment, customer and ledger tables return zero rows (17.2) |
| T-22 | 1:1 rule | Second ACTIVE router on a station rejected; device swap keeps station history; ownership carries to the new router only if a new ownership row is created |
| T-23 | Portfolio scope | Read-only; revenue totals only, no statement/charge figures; only the investor's own rows; no write path |
| T-24 | Ownership | Agreement of investor X cannot be attached to an ownership row for investor Y (composite FK) |

### 14.7 Open items
- ~~OQ-F Cash direction and accounting treatment~~ — **RESOLVED**, see Section 15 (the 3%/25 numbers are the platform's fee, not an investor charge) and Section 16.5 (the existing Sprint 3 investor-payable direction is understood to be correct for the genuine, separate investor relationship, which is approved to continue running server-side even though the investor's own login does not yet surface it — 17.2).
- **OQ-G Co-investment.** Confirm one investor per router at a time (D-18). If two investors can share one router, the ownership model needs `share_pct`.

---

## 15. Platform subscription fee vs investor revenue share (v1.3 amendment — corrects Section 14)

Origin: product owner clarification. **This corrects a misreading carried over from ACCOUNTING 102 / FINANCES WORK Sprint 3.** Those documents describe "3% of Hotspot revenue + KSh 25 per active PPPoE subscriber" as an **investor maintenance charge**, and Sprint 3 built `investor_agreements` / `revenue_share_rules` / `InvestorChargeEngine` / `router_ownership_history` around that reading, posting `Dr 7110/7120 Investor Maintenance Expense / Cr 2300 Investor Payable`.

**That reading is wrong.** The 3% + KSh 25 is IBS's own **subscription fee, charged to every tenant company** for using the platform. It is a platform ↔ tenant relationship, not a tenant ↔ investor relationship. Investor economics are a separate, company-internal matter (14.1-14.5) that can be *informed by* this fee but is not computed by the same rows. Where this section conflicts with Section 14's framing of the 3%/KSh 25 numbers, this section is authoritative; Section 14's structural model (station↔router 1:1, investor as global party, per-company statements, RLS scoping) still stands unchanged.

### 15.1 Decisions
| ID | Decision |
|---|---|
| D-21 | The 3% hotspot / KSh 25 per active PPPoE subscriber fee is billed **platform → tenant company**, computed on the **whole company's** hotspot gross revenue and **whole company's** active PPPoE subscriber count (all stations, all routers, regardless of investor ownership). It is not scoped to a router or an investor. |
| D-22 | The rate is **not a constant**. It is a versioned, effective-dated schedule with a global default and an optional per-tenant override, resolved as-of the billing date, so it can be adjusted (e.g. for inflation) without a code change and without altering already-finalized periods. |
| D-23 | Investor revenue-share terms (Section 14) are a **separate concern**, owned by the tenant company, and are not derived from or bound to the platform fee's 3%/25 numbers. A company may define its own investor split however it contracts with its investors — including "no formal split, informational attribution only," which is the current default in Section 14. |
| D-24 | To let a company factor the platform fee into what it gives an investor (the behaviour the product owner described as "can be modified from this knowledge"), each `investor_agreements` row gets a `revenue_basis` flag: `GROSS` (unaffected by the platform fee; default, matches current Section 14 behaviour) or `NET_OF_PLATFORM_FEE` (the investor's attributed revenue is reduced pro-rata by the tenant's platform fee for that period before the investor's own rate is applied). This is a per-agreement choice the company makes, not a system-wide rule. |
| D-25 | Reuse, don't duplicate: the already-built Sprint 3 calculation engine (percentage-of-gross, fixed-per-active-subscriber) is correct **math**, wrongly **scoped**. Extract it into a shared `FeeCalculator` used by two callers: `PlatformBillingEngine` (platform ↔ tenant, new) and `InvestorChargeEngine` (tenant ↔ investor, existing, kept for companies that do define a real investor split beyond attribution). Do not build a second, parallel percentage/fixed-fee calculator. |
| D-26 | Payment of the platform fee from tenant to platform is out of scope for this sprint (Section 15.6, OQ-H). Sprint deliverable is billing (compute, schedule, invoice, post the tenant's payable); settlement mechanics are a follow-on. |

This **resolves OQ-F** from Section 14: the earlier question ("does the company owe the investor, or does the investor pay the company?") was based on the wrong counterparty. The correct posting is **tenant company owes the platform**, and any investor-side posting is a separate, optional, company-defined entry governed by D-24, not by the 3%/25 numbers directly.

### 15.2 Schema
```sql
-- GLOBAL default schedule + per-tenant overrides, versioned and effective-dated (D-22)
CREATE TABLE platform_fee_schedules (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  scope             text NOT NULL CHECK (scope IN ('GLOBAL_DEFAULT','TENANT_OVERRIDE')),
  tenant_id         uuid REFERENCES companies(id),         -- NULL iff GLOBAL_DEFAULT
  service_type      text NOT NULL CHECK (service_type IN ('HOTSPOT','PPPOE')),
  calculation_type  text NOT NULL CHECK (calculation_type IN
                       ('PERCENTAGE_OF_GROSS','FIXED_PER_ACTIVE_SUBSCRIBER')),  -- same enum as revenue_share_rules
  rate_value        numeric(12,6) NOT NULL,                 -- 0.030000 = 3%, or 25.000000 for KSh 25
  currency          char(3) NOT NULL DEFAULT 'KES',
  effective_start   date NOT NULL,
  effective_end     date,                                   -- NULL = open-ended (the current rate)
  reason            text,                                   -- e.g. "2027 inflation adjustment"
  created_by        uuid NOT NULL, approved_by uuid,
  created_at        timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT scope_tenant_pairing CHECK (
    (scope = 'GLOBAL_DEFAULT' AND tenant_id IS NULL) OR
    (scope = 'TENANT_OVERRIDE' AND tenant_id IS NOT NULL))
);
CREATE EXTENSION IF NOT EXISTS btree_gist;
ALTER TABLE platform_fee_schedules ADD CONSTRAINT no_overlap_global
  EXCLUDE USING gist (service_type WITH =, daterange(effective_start, COALESCE(effective_end,'infinity')) WITH &&)
  WHERE (scope = 'GLOBAL_DEFAULT');
ALTER TABLE platform_fee_schedules ADD CONSTRAINT no_overlap_tenant_override
  EXCLUDE USING gist (tenant_id WITH =, service_type WITH =,
                      daterange(effective_start, COALESCE(effective_end,'infinity')) WITH &&)
  WHERE (scope = 'TENANT_OVERRIDE');

-- immutable month-end record of what a tenant owes the platform (mirrors investor_billing_snapshots shape)
CREATE TABLE platform_billing_snapshots (
  id                       uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id                uuid NOT NULL REFERENCES companies(id),
  period_year_month        varchar(7) NOT NULL,
  hotspot_gross_revenue    numeric(14,2) NOT NULL,
  hotspot_fee_rate         numeric(12,6) NOT NULL,           -- captured, not recomputed later
  hotspot_fee_amount       numeric(14,2) NOT NULL,
  active_pppoe_subscribers int NOT NULL,
  pppoe_fee_rate           numeric(12,6) NOT NULL,
  pppoe_fee_amount         numeric(14,2) NOT NULL,
  total_fee_due            numeric(14,2) NOT NULL,
  status                   text NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','FINALIZED','INVOICED','PAID')),
  finalized_at             timestamptz,
  entry_id                 uuid,                             -- link to the tenant's own ledger entry
  UNIQUE (tenant_id, period_year_month)
);
CREATE TRIGGER trg_pbs_immutable BEFORE UPDATE OF hotspot_gross_revenue, hotspot_fee_rate,
  hotspot_fee_amount, active_pppoe_subscribers, pppoe_fee_rate, pppoe_fee_amount, total_fee_due
  ON platform_billing_snapshots FOR EACH ROW
  WHEN (OLD.status = 'FINALIZED') EXECUTE FUNCTION app.forbid_mutation();

-- investor-side opt-in (D-24), one flag per agreement
ALTER TABLE investor_agreements
  ADD COLUMN revenue_basis text NOT NULL DEFAULT 'GROSS' CHECK (revenue_basis IN ('GROSS','NET_OF_PLATFORM_FEE'));
```
RLS on the two new tables uses the same "own row + platform" pattern as `companies` (Section 4, D-01 style), not a bare platform-only table, because a tenant should be able to see its own current rate and its own snapshots/invoices in its dashboard:
```sql
ALTER TABLE platform_fee_schedules ENABLE ROW LEVEL SECURITY;
CREATE POLICY read_fee_schedule ON platform_fee_schedules FOR SELECT TO ibs_app
  USING (scope = 'GLOBAL_DEFAULT' OR tenant_id = (SELECT app.tenant_id()) OR (SELECT app.is_platform()));
CREATE POLICY write_fee_schedule ON platform_fee_schedules FOR ALL TO ibs_app
  USING ((SELECT app.is_platform())) WITH CHECK ((SELECT app.is_platform()));  -- only platform actors set rates

ALTER TABLE platform_billing_snapshots ENABLE ROW LEVEL SECURITY;
CALL app.secure_tenant_table('platform_billing_snapshots');   -- tenant sees only its own rows, platform sees all
```
A tenant can read its own rate and its own bill; it can never read another tenant's override, and it can never write a rate (only a platform-scoped actor, e.g. a dedicated `PLATFORM_BILLING_ADMIN` role, can insert/close a schedule row).

Chart-of-accounts template additions (tenant's own books, D-21):
```
6600 Platform Subscription Fees      (OPEX, normal_side D)
2400 Platform Fee Payable            (LIABILITY, normal_side C)
```

### 15.3 Rate resolution (D-22, the "leeway" mechanism)
```sql
CREATE OR REPLACE FUNCTION app.resolve_platform_fee_rate(p_tenant uuid, p_service text, p_as_of date)
RETURNS numeric LANGUAGE sql STABLE AS $$
  SELECT rate_value FROM platform_fee_schedules
  WHERE service_type = p_service AND scope = 'TENANT_OVERRIDE' AND tenant_id = p_tenant
    AND p_as_of >= effective_start AND p_as_of < COALESCE(effective_end, 'infinity'::date)
  UNION ALL
  SELECT rate_value FROM platform_fee_schedules
  WHERE service_type = p_service AND scope = 'GLOBAL_DEFAULT'
    AND p_as_of >= effective_start AND p_as_of < COALESCE(effective_end, 'infinity'::date)
    AND NOT EXISTS (SELECT 1 FROM platform_fee_schedules o
                     WHERE o.service_type = p_service AND o.scope = 'TENANT_OVERRIDE' AND o.tenant_id = p_tenant
                       AND p_as_of >= o.effective_start AND p_as_of < COALESCE(o.effective_end, 'infinity'::date))
  LIMIT 1;
$$;
```
- Rate changes are made by inserting a new `GLOBAL_DEFAULT` (or `TENANT_OVERRIDE`) row with `effective_start` = the change date and closing the previous row's `effective_end` the day before — never by `UPDATE ... SET rate_value`. This is the same effective-dating discipline already used for `router_ownership_history` (D-12/D-18), applied to pricing.
- **Invariant:** a `GLOBAL_DEFAULT` row with `effective_end IS NULL` must exist for each service type at all times going forward; a nightly integrity check (extends the existing reconciliation-style checks) alerts if a gap would open (e.g. someone closed the current default without adding its successor).
- Already-`FINALIZED` snapshots are never recomputed when the rate later changes (the snapshot stores the rate it used, per D-22/immutability trigger above); a rate change only affects periods billed after it takes effect. Correcting a past period uses a reversing snapshot, the same pattern as `revenue_facts` reversals (Section 4.7).
- Approval trail: `created_by`/`approved_by` on the schedule row, audited like the router-ownership-transfer trail in ACCOUNTING 102 §38.

### 15.4 Engine design (D-25 — repurpose Sprint 3, don't duplicate it)
```
FeeCalculator (shared, pure function — new)
  charge(basisAmount: BigDecimal, calculationType, rateValue) -> BigDecimal
  // identical math already proven in InvestorChargeEngine; extract, don't reimplement

PlatformBillingEngine (new)                        InvestorChargeEngine (existing, narrowed scope)
  basis:  Σ revenue_facts for the WHOLE tenant       basis:  Σ revenue_facts for THIS investor's routers
          for the period (hotspot); count of                (via router_ownership_history), optionally
          active PPPoE subscribers company-wide             reduced by the tenant's platform fee pro rata
                                                              when agreement.revenue_basis = NET_OF_PLATFORM_FEE
  rate:   app.resolve_platform_fee_rate(tenant,...)  rate:   the agreement's own revenue_share_rules row
                                                              (unchanged from Sprint 3 — this is the company's
                                                              own deal with its investor, independent of D-22)
  output: platform_billing_snapshots row             output: investor_billing_snapshots row (Section 14.3)
  posting: Dr 6600 / Cr 2400 (tenant's own ledger)   posting: Dr 7110/7120 / Cr 2300 (tenant's own ledger,
                                                              unchanged from Sprint 3, only if the company
                                                              actually has such an agreement)
```
`PlatformBillingScheduler` runs under `TenantScope.forEachTenant` (Section 5.5) at month-end, same cadence as `InvestorBillingScheduler`, and is a sibling job, not a modification of it. Both are driven by `revenue_facts` (Section 4.7) as the single source of truth for gross revenue and by the PPPoE active-subscriber definition already fixed in ACCOUNTING 102 §16 (valid paid entitlement + not suspended + subscription active) — that definition is shared unchanged between the two engines.

`NET_OF_PLATFORM_FEE` proration (only when an agreement opts in via D-24): the tenant's `platform_billing_snapshots.total_fee_due` for the period is allocated across that tenant's investors in proportion to each investor's share of the tenant's total attributed hotspot gross revenue, before the investor's own rate is applied. This runs after `PlatformBillingEngine` finalizes the tenant's snapshot for the period, so `InvestorBillingScheduler` must be sequenced **after** `PlatformBillingScheduler` for tenants with any `NET_OF_PLATFORM_FEE` agreement.

### 15.5 Corrected flow line
```
Customer pays  ──►  router → station → location → COMPANY (tenant)     [unchanged, D-03]
   Level 1-2-3 reconcile ► ledger entry + revenue_fact (router grain)   [unchanged, Section 4.7]
                                                        │
              ┌─────────────────────────────────────────┴───────────────────────────────┐
              ▼                                                                          ▼
  PLATFORM BILLING (new, this section)                                 INVESTOR ATTRIBUTION (Section 14,
  month-end, per TENANT (whole company):                               unchanged mechanism)
    hotspot base = Σ facts, all routers, this tenant                     owner at payment time via
    pppoe base   = active subscribers, all routers, this tenant          RevenueAllocationEngine
    rate = resolve_platform_fee_rate(tenant, service, period)            → stored on the fact
    ► platform_billing_snapshots ► Dr 6600 / Cr 2400 (tenant's books)     ► IF the tenant has a real
    ► (follow-on, OQ-H) tenant pays platform                               investor agreement (optional):
                                                                             InvestorChargeEngine, using
                                                                             this tenant's finalized platform
                                                                             snapshot only if revenue_basis =
                                                                             NET_OF_PLATFORM_FEE (D-24)
                                                                           ► investor_billing_snapshots
                                                                             ► Dr 7110/7120 / Cr 2300
```

### 15.6 Open items — RESOLVED, see Section 16
OQ-H, OQ-I, OQ-J and OQ-K below were open as of v1.3. All four are resolved in **Section 16** (v1.4), which also answers two follow-on questions the product owner raised while resolving them (SYSADMIN-only tenant creation; the finance visibility matrix). The original questions are kept here for the record; do not re-litigate them without reading Section 16 first.
- ~~OQ-H Settlement~~ → 16.1 (dedicated platform payment gateway, own module, own credentials).
- ~~OQ-I Platform's own books~~ → 16.2 (platform modeled as a reserved tenant/"platform entity" row; reuses the existing ledger engine rather than a parallel one).
- ~~OQ-J Existing Sprint 3 data~~ → 16.4 (keep the existing `investor_agreements` rows unchanged; they are a genuine, separate, currently-official agreement).
- ~~OQ-K Historical data~~ → 16.5 (applies from the next open accounting period forward; no restatement).

### 15.7 Additional tests
| ID | Test | Expectation |
|---|---|---|
| T-25 | Rate resolution | Tenant override active at date wins over global default; no override falls back to global; a date outside both returns no rate (fails loud, blocks billing rather than defaulting to 0 or a stale rate) |
| T-26 | Rate change mid-period | Changing the global default on day 15 does not alter a snapshot already `FINALIZED` for that month; only future periods use the new rate |
| T-27 | Tenant isolation on fee schedule | Tenant A cannot read Tenant B's `TENANT_OVERRIDE` row; both can read the shared `GLOBAL_DEFAULT` |
| T-28 | Write protection | A tenant-scoped (non-platform) session cannot insert/update `platform_fee_schedules` |
| T-29 | GROSS vs NET_OF_PLATFORM_FEE | Two agreements in the same tenant, one each basis, produce different investor charges for an identical revenue period; GROSS is unaffected by a change in the platform rate, NET_OF_PLATFORM_FEE is |
| T-30 | Sequencing | For a tenant with a `NET_OF_PLATFORM_FEE` agreement, investor billing for a period fails/waits if the platform snapshot for that period is not yet `FINALIZED` |
| T-31 | Shared calculator | `FeeCalculator.charge(...)` produces identical results whether called from `PlatformBillingEngine` or `InvestorChargeEngine` for the same basis/rate/type inputs (regression test pinning the extracted logic against Sprint 3's existing tested behaviour) |

---

## 16. Platform collection gateway, platform-as-tenant ledger, access lockdown, tenant creation (v1.4)

Origin: product owner resolution of Section 15's OQ-H/I/J/K, plus two follow-on decisions raised in the same discussion (who may create a tenant; the finance visibility matrix). Domain label for the platform-to-tenant charge is now **"Platform Maintenance Fee"** everywhere it is shown to a user (D-33); internal identifiers (`platform_fee_schedules`, `platform_billing_snapshots`) are unchanged, for stability.

### 16.1 OQ-H — the platform's own collection gateway (D-27, D-32)
**Decision: a fully separate collection module, sharing only the low-level Daraja adapter, never the tenant reconciliation pipeline or its tables.**

```
platform.billing.collection                    (new package, mirrors payment/reconciliation shape
                                                 but is a SIBLING of it, not a branch of it)
  PlatformPaymentAccount(s)   — platform's own PAYBILL/TILL/BANK, same PaymentAccountType enum (D-32)
  PlatformPaymentIntent       — one per attempted settlement of a platform_billing_snapshot
  PlatformPaymentGatewayEvent — raw callback, own webhook path (/platform/mpesa/callback), own idempotency
  PlatformCollectionService   — STK push using PLATFORM credentials; account reference =
                                 tenant code + period, so a human can reconcile from the M-Pesa statement
  PlatformCollectionCallbackController — separate controller, separate URL, separate audit trail
```
```sql
CREATE TABLE platform_payment_accounts (        -- class P: platform-only, never tenant-visible
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  provider text NOT NULL DEFAULT 'MPESA',
  account_type text NOT NULL CHECK (account_type IN ('PAYBILL','TILL','BANK')),  -- same enum as tenant payment_accounts
  short_code text UNIQUE, bank_account_ref text,
  consumer_key_encrypted bytea, consumer_secret_encrypted bytea, passkey_encrypted bytea,
  environment text NOT NULL DEFAULT 'PRODUCTION', callback_url text, status text NOT NULL DEFAULT 'ACTIVE',
  is_default boolean NOT NULL DEFAULT false
);
CREATE UNIQUE INDEX one_default_platform_account ON platform_payment_accounts (provider) WHERE is_default;

CREATE TABLE platform_payment_intents (
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id uuid NOT NULL REFERENCES companies(id),          -- who this collection is FOR
  snapshot_id uuid NOT NULL REFERENCES platform_billing_snapshots(id),
  platform_payment_account_id uuid NOT NULL REFERENCES platform_payment_accounts(id),
  checkout_request_id text, amount numeric(14,2) NOT NULL, phone_number text,
  status text NOT NULL DEFAULT 'INITIATED' CHECK (status IN ('INITIATED','SUCCESS','FAILED','EXPIRED')),
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE platform_payment_gateway_events (  -- Level 1 raw retention, own idempotency, mirrors payment_gateway_events
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(), provider text NOT NULL DEFAULT 'MPESA',
  merchant_request_id text, checkout_request_id text, result_code int, result_description text,
  receipt_number text UNIQUE, amount numeric(14,2), phone_number text, raw_payload jsonb NOT NULL,
  received_at timestamptz NOT NULL DEFAULT now()
);
-- RLS: platform-only on all three (defense in depth; the app layer should never expose these to a tenant context)
CREATE POLICY platform_only ON platform_payment_accounts        FOR ALL TO ibs_app USING ((SELECT app.is_platform()));
CREATE POLICY platform_only ON platform_payment_intents         FOR ALL TO ibs_app USING ((SELECT app.is_platform()));
CREATE POLICY platform_only ON platform_payment_gateway_events  FOR ALL TO ibs_app USING ((SELECT app.is_platform()));
```
Isolation guarantee (test T-32): the platform collection callback can only ever write `platform_payment_*` rows and, on success, transition a `platform_billing_snapshots` row and post to the **platform entity's own** ledger (16.2) — it has no code path into any tenant's `account_postings`, `service_orders` or `trigger_payments`. Symmetrically, the tenant-facing M-Pesa callback has no code path into any `platform_*` table. Different webhook URLs, different services, different credentials, different tables — this is what "configured cleanly and separately" means structurally, not just a naming convention.

**Plug-and-play tenant payment accounts (D-32):** onboarding a tenant's own PAYBILL/TILL/BANK is a schema-driven form keyed off the existing `PaymentAccountType` enum — each type has its own minimal required-field set (PAYBILL/TILL: short code + Daraja consumer key/secret/passkey; BANK: account number + bank code/branch for the settlement-report reconciliation path). Adding a new account for an existing tenant, or a new tenant's first account, is `POST /tenants/{tenantId}/payment-accounts` — a data operation, no code change, consistent with the platform's core "no breaks on new company" goal (Section 1.1 Goal 2). Secrets are AES-256 at rest (existing pattern) and are **never rendered in plaintext to any role**, including SYSADMIN — the UI shows only a masked reference (e.g. last 4 of short code); this closes a gap the plan didn't address and is now part of 16.3's visibility matrix.

**End-to-end settlement, closing the loop opened by D-26:**
```
platform_billing_snapshots (FINALIZED)                 [tenant's obligation accrued, Section 15.4]
  ► tenant's own ledger: Dr 6600 Platform Maintenance Fee (OPEX) / Cr 2400 Platform Maintenance Fee Payable
  ► platform entity's own ledger (16.2): Dr 1250 Maintenance Fee Receivable / Cr 4700 Platform Maintenance Fee Revenue
        (both postings happen at FINALIZE time — this is accrual, not cash)
Tenant triggers payment (self-service "pay platform bill" action, or auto-STK on invoice date)
  ► PlatformCollectionService.initiateStkPush(tenant, snapshot, platformPaymentAccount)
  ► platform callback ► platform_payment_gateway_events ► platform_payment_intents.status = SUCCESS
  ► platform_billing_snapshots.status = PAID
  ► platform entity's own ledger: Dr Cash/Clearing / Cr 1250 Maintenance Fee Receivable   (cash received)
  ► tenant's own ledger: Dr 2400 Platform Maintenance Fee Payable / Cr 1110 M-Pesa Clearing (obligation cleared)
```
New template `chart_of_accounts` codes (default-disabled for ordinary ISP tenants; enabled only on the platform entity, 16.2): `1250 Maintenance Fee Receivable` (ASSET), `4700 Platform Maintenance Fee Revenue` (REVENUE).

### 16.2 OQ-I — does a separate system ledger earn its complexity? (D-28, D-29)
**Answer: yes, but as a *reuse*, not a parallel system.** Give the platform its own books by modeling the platform as a **reserved tenant row** — not a new ledger engine, not a new chart of accounts, not a new reconciliation stack. Value: clean separation, full auditability, the platform's own revenue is a first-class citizen of the exact same reporting tooling every tenant already gets. Complexity added: one column and one singleton constraint.
```sql
ALTER TABLE companies ADD COLUMN entity_type text NOT NULL DEFAULT 'ISP_TENANT'
  CHECK (entity_type IN ('ISP_TENANT','PLATFORM_ENTITY'));
CREATE UNIQUE INDEX one_platform_entity ON companies (entity_type) WHERE entity_type = 'PLATFORM_ENTITY';
```
- The platform entity gets exactly one `companies` row (e.g. code `CMP-PLATFORM-001`), created once via a **bootstrap script/migration**, never via `TenantProvisioningService.provision()` (16.3) — it is not an ISP, has no stations/routers/customers/investors, and provisioning logic should reject creating any of those under a `PLATFORM_ENTITY` tenant (T-34).
- Its `ledger_accounts` are seeded from the same global `chart_of_accounts` template, plus the two platform-only codes from 16.1, at bootstrap time.
- Because it is just another `tenant_id`, it is automatically isolated by the same RLS as every other tenant (D-01/D-03 machinery, zero new code), and automatically included in the platform consolidation view (Section 4.6) — SYSADMIN's existing "chart of accounts overview" now shows the platform's own maintenance-fee revenue line alongside every tenant's operational revenue, without a second reporting stack.
- **Separation of concerns you asked to lock down:** the global `chart_of_accounts` **template** (the taxonomy — which account codes exist platform-wide, their names, types, default-enabled flags) is governed by SYSADMIN only, deliberately and rarely (D-29). It is architecturally distinct from `account_postings`/`ledger_accounts`, which every tenant's `AccountingService` writes to continuously and automatically as ordinary business events occur (a payment, an outage credit, a monthly investor snapshot). One is taxonomy governance; the other is operational bookkeeping. They should never share a screen, a permission, or a write path — a SYSADMIN adding a new canonical account code to the template is a different action, with different risk, from the reconciliation engine posting today's hotspot receipts.

### 16.3 Finance visibility matrix (locked)
| Data domain | Company Admin (own tenant) | Investor (own scope) | SYSADMIN |
|---|---|---|---|
| Own tenant `ledger_accounts` / `account_postings` (GL) | Read; write via normal financial workflows (invoices, expenses, adjustments) per existing permission catalog | No access | Full, all tenants incl. platform entity |
| `revenue_facts` / `revenue_router_daily` | Read, own tenant, all routers | Read, only rows where `investor_id = self` (14.5) | Read, all |
| `platform_billing_snapshots` (own maintenance-fee bill) | Read only, own tenant | No access | Read/write, all — finalize, adjust, mark paid |
| `platform_fee_schedules` (the rate) | Read `GLOBAL_DEFAULT` + own `TENANT_OVERRIDE` only (15.2 RLS) | No access | Full read/write — **only** role that may write a rate (D-22) |
| `investor_agreements` / `revenue_share_rules` (own investors) | Full read/write — this is the company's own negotiated deal | **No access** (narrowed by 17.2/D-35 — deferred to a future product surface) | Full, all tenants |
| `investor_billing_snapshots` (+ lines) | Read, own tenant's investors | **No access** (same deferral, 17.2/D-35) | Read, all |
| Own `payment_accounts` (paybill/till/bank) | Add/rotate; secrets always masked, never rendered in plaintext | No access | Full, all tenants; secrets still masked in UI (16.1) |
| `platform_payment_accounts` (platform's own settlement credentials) | No access | No access | Full; secrets masked in UI even for SYSADMIN |
| Customer PII / hotspot / PPPoE operational data | Full, own tenant | No access | Full, all tenants |
| `chart_of_accounts` (global taxonomy) | Read only, reference | No access | Full read/write (governance, D-29) |
| Tenant creation | No access | No access | Exclusive (16.4) |
| Cross-tenant consolidated reports | No access (own tenant only) | Own cross-company portfolio totals only (14.5.2) | Full |

This is the authoritative answer to "what does a company admin see, what does an investor see, what does SYSADMIN see" — implement as RLS policies plus the permission catalog (ACCOUNTING 102 §41), not as UI-only hiding: every row above that says "No access" must be enforced by RLS or table-level grants, not merely omitted from a screen.

### 16.4 New requirement — only SYSADMIN may create a company (D-31)
```java
@PreAuthorize("hasRole('SYSADMIN') and hasAuthority('platform.tenant.create')")
@PostMapping("/platform/v1/tenants")
public TenantResponse createTenant(@Valid @RequestBody ProvisionRequest req, @AuthenticationPrincipal UserPrincipal actor) {
  audit.record(actor, "TENANT_CREATE_REQUESTED", req.code(), req.justification());
  return tenantProvisioningService.provision(req);   // Section 8.1, unchanged mechanics
}
```
- New permission `platform.tenant.create`, added to the existing permission catalog alongside `finance.journal.post` etc. (ACCOUNTING 102 §41) — a role check alone ("is SYSADMIN") is not enough; this keeps tenant creation revocable independently of the SYSADMIN role itself.
- `ProvisionRequest` requires a `justification` (free text), recorded in `audit_log` against the **new** tenant's id, with the acting SYSADMIN as actor — the same audit discipline already used for router-investor reassignment (ACCOUNTING 102 §38).
- This does not change the mechanics of Section 8.1 (`TenantProvisioningService.provision`, still one idempotent transaction, still zero code change for a new company) — it only restricts **who may call it**.
- The platform entity (16.2) is bootstrapped separately and is never created through this endpoint (guard: `provision()` rejects `entity_type = 'PLATFORM_ENTITY'` in the request).
- **OQ-L (new, open):** given the financial blast radius of a new tenant (new payment credentials, a new ledger partition, a new RADIUS/network block), do you want a maker-checker step — a second SYSADMIN approving before `provision()` actually runs — or is single-SYSADMIN sufficient for your team size today? **RESOLVED in 17.1** — single-SYSADMIN authority, no gate; awareness handled by an async notification instead.

### 16.5 OQ-J and OQ-K — APPROVED, no data change required
- **OQ-J:** the existing `investor_agreements` rows (3% hotspot / KSh 25 per PPPoE subscriber) are **kept as-is**. They represent a genuine, currently-official investor arrangement, numerically coincidental with the platform's own rate but structurally independent of it since Section 15 (D-25) already separates the two into distinct tables and engines. No backfill, no deactivation.
  - **Worth stating explicitly, for the record:** the direction already implemented in Sprint 3 (`Dr 7110/7120 Expense / Cr 2300 Investor Payable` — the company owes the investor) fits a coherent, ordinary reading of "an investor who put capital into a router earns a revenue share, paid by the company" — i.e. the original Sprint 3 posting direction is very likely correct for the genuine investor relationship, independent of the earlier confusion about who the 3%/25 numbers were really describing (Section 15). Two distinct, currently-identical-by-number obligations exist on the same tenant: (a) tenant → platform (maintenance fee, Section 15/16.1-16.2) and (b) tenant → investor (revenue share, unchanged Sprint 3 mechanics). Flagging this so it is never mistaken for a double-count or a system defect.
- **OQ-K:** the platform maintenance-fee model (Section 15) takes effect from the **next open `accounting_periods` row forward**, per tenant. Periods already closed under the old (Sprint 3, investor-framed) reading stand as historical record and are not restated. `PlatformBillingScheduler` should therefore only run for periods on or after each tenant's designated cutover period, recorded once as `tenant_settings.platform_fee_effective_from date` (set at rollout, per tenant, defaulting to the next period the tenant has open at deployment time).

### 16.6 Additional tests
| ID | Test | Expectation |
|---|---|---|
| T-32 | Collection isolation | Platform collection callback cannot write to any tenant `payment_*`/`account_postings` row; tenant M-Pesa callback cannot write to any `platform_*` row |
| T-33 | Secret masking | No API response, for any role including SYSADMIN, ever contains a decrypted `payment_accounts` or `platform_payment_accounts` secret |
| T-34 | Platform entity singleton | Second `entity_type = 'PLATFORM_ENTITY'` insert fails; creating a station/router/customer under the platform entity's tenant_id fails |
| T-35 | Settlement round-trip | Finalizing a snapshot posts both books (tenant payable, platform receivable); a successful collection posts both clearing entries; total tenant payable across all periods reconciles to total platform receivable cleared plus outstanding |
| T-36 | Visibility matrix | For each row of 16.3, an automated test asserts the "No access" cells return zero rows / 403 for that role, and the "Read"/"Full" cells return the expected rows |
| T-37 | Tenant creation permission | A SYSADMIN without `platform.tenant.create` is denied; a non-SYSADMIN with the permission alone (if ever misconfigured) is still denied by the role check; a valid request writes the audit row against the new tenant |
| T-38 | Cutover period | `PlatformBillingScheduler` produces no snapshot for a tenant's periods before `platform_fee_effective_from`; produces one from that period onward |

---

## 17. SYSADMIN awareness notifications, and narrowing the investor product surface (v1.5)

Origin: product owner resolution of OQ-L, and a scope decision on what an investor's own login is permitted to see, given the current team size (3 SYSADMINs: 2 ISP-business, 1 technical).

### 17.1 OQ-L — single-SYSADMIN authority, with an awareness notification (D-34)
**Decision: no maker-checker gate.** A single SYSADMIN retains full, unilateral authority to create a company (16.4 stands unchanged: `platform.tenant.create` permission, mandatory justification, audit row). Governance is achieved by **telling the other SYSADMINs**, not by blocking the actor — appropriate for a 3-person admin team where a hard gate would mostly just be friction between colleagues who already coordinate directly.

```
TenantProvisioningService.provision()  ──(AFTER_COMMIT)──►  TenantCreatedEvent(tenantId, code, actorId, justification)
                                                                         │
                                                                         ▼
                                                          SysAdminNotificationListener
                                                                         │
                                                                         ▼
                                                     PlatformNotificationService.notify(
                                                       eventType='TENANT_CREATED',
                                                       excludeUserId=actorId,
                                                       recipients = all ACTIVE users with role SYSADMIN)
                                                                         │
                                                                         ▼
                                                        one platform_notifications row per recipient
                                                        (PENDING → SENT | FAILED), email dispatched
```
```sql
CREATE TABLE platform_notifications (           -- class P: platform-internal, no tenant_id, no tenant RLS
  id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  event_type text NOT NULL,                     -- 'TENANT_CREATED' now; extensible later (17.1 note)
  subject_ref text NOT NULL,                    -- e.g. the new tenant's code
  triggered_by uuid NOT NULL,
  recipient_user_id uuid NOT NULL,
  channel text NOT NULL DEFAULT 'EMAIL',
  status text NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','SENT','FAILED')),
  detail jsonb,                                  -- justification, timestamp, a deep link to the tenant record
  sent_at timestamptz, error text,
  created_at timestamptz NOT NULL DEFAULT now()
);
CREATE POLICY platform_only ON platform_notifications FOR ALL TO ibs_app USING ((SELECT app.is_platform()));
```
Design points:
- **Non-blocking.** The listener runs `@TransactionalEventListener(phase = AFTER_COMMIT)` (the same pattern already used for `PaymentSettledEventListener`) — a slow or failed email can never roll back, delay, or fail the tenant-creation transaction itself. `provision()` succeeds or fails purely on its own merits; notification is a side effect, not a precondition.
- **Delivery is tracked, because it's the only control.** Since there is no approval gate, the notification itself is the entire mechanism by which the other two SYSADMINs learn a company was added. `platform_notifications` gives you a queryable record of who was told and whether delivery actually succeeded, plus a retry job (`PlatformNotificationRetryScheduler`, global, runs periodically over `status='FAILED'` rows) rather than a silent drop if the mail provider hiccups.
- **Own mail sender, not the tenant Communication module.** The per-tenant Communication module (Section 5.7) sends branded messages to a tenant's *customers*, with per-tenant credentials and quotas — the wrong tool here. This is internal, platform-to-staff email, so it uses its own platform-level mail configuration (a single SMTP/transactional-email account for the whole platform), entirely separate from any tenant's SMS/email setup — consistent with the "own credentials, own path" principle already applied to the collection gateway (16.1).
- **Extensible, not hardcoded.** `PlatformNotificationService.notify(eventType, excludeUserId, recipients, detail)` is generic; `TENANT_CREATED` is the only wired trigger today. The natural next candidate, if you want it later, is a `platform_fee_schedules` rate change (D-22) — similarly a single-SYSADMIN action with real financial reach — but that is not requested now and is not being built; noted only so the plumbing isn't reworked if you ask for it later.
- Content of the email: new tenant code and name, who created it, the justification text, the timestamp, and a link into the platform admin UI to view the tenant — enough for a colleague to notice something look wrong without having to go digging.

### 17.2 Investor product surface — narrowed to router-level revenue monitoring (D-35, D-36)
**This is a product-access decision, not a data-model or engine change.** The underlying investor economics mechanism kept per OQ-J's approval (existing `investor_agreements`, `revenue_share_rules`, `InvestorChargeEngine`, `InvestorBillingScheduler`, and the `Dr 7110/7120 / Cr 2300` postings, Sections 14/16.5) **continues to run and to be visible to Company Admin and SYSADMIN exactly as specified in the 16.3 matrix** — nothing there changes. What changes is narrower: **what an investor sees when they log in themselves.**

| ID | Decision |
|---|---|
| D-35 | An investor's own login is limited, for the current build, to read-only revenue monitoring of the specific MikroTik routers attributed to them (via `router_ownership_history` → `revenue_facts`/`revenue_router_daily`) — i.e. "how much revenue is flowing through my devices," and which devices those are. It does **not** include `investor_agreements` terms, `investor_billing_snapshots` (charges/statements), or any payable/receivable figure. This restricts the **Investor role only**; Company Admin and SYSADMIN visibility into the same underlying data (16.3) is unchanged. |
| D-36 | Exposing "how much the company owes the investor" and "how the investor earns from the company's overall finances" **directly to the investor's own login** is an explicit **future to-do**, deliberately left open rather than built now. When it is greenlit, it is implemented by widening the Investor column of the 16.3 matrix back to include `investor_billing_snapshots` (+lines) and, if desired, `investor_agreements` terms — the tables and engine already exist (kept per OQ-J), so this is an access-scope change at that point, not new plumbing. |

Practical effect on 14.5's RLS design (already updated above): the investor role gets an ALLOW-own-rows policy only on `revenue_facts`, `revenue_router_daily`, and `router_ownership_history` (the last one solely so the investor's session can resolve *which* routers are theirs; the API layer projects only router/station identity and the ownership date range from it, never `agreement_id` or any rate). Every other financial table — `investor_agreements`, `revenue_share_rules`, `investor_billing_snapshots` and its lines, and of course customer/payment/ledger tables — is denied to the investor role by default (fail-closed, P-01), not merely hidden in the UI.

Practical effect on the portfolio view (14.5, mechanism 2): it shows revenue totals per company and per router across an investor's memberships, and nothing that looks like a statement, a charge, or a payable balance — that stays inside D-36's future scope.

Practical effect on Section 15's `NET_OF_PLATFORM_FEE` flag (D-24): that decision still stands as written and is unaffected in *definition* — it is a property of an `investor_agreements` row for whenever the charge/statement layer is exposed. Its *exposure to the investor* naturally follows D-36's timeline, since an investor cannot see a `NET_OF_PLATFORM_FEE`-adjusted figure before they can see any statement figure at all. No contradiction, just sequencing: define now, expose later.

### 17.3 Additional tests
| ID | Test | Expectation |
|---|---|---|
| T-39 | SYSADMIN notification fan-out | Creating a tenant produces one `platform_notifications` row per **other** active SYSADMIN (never the actor); a mail-provider failure marks the row `FAILED` and does not roll back or delay the tenant-creation transaction |
| T-40 | Notification retry | A `FAILED` row is retried by the scheduler and reaches `SENT` on a subsequent success, without duplicating the tenant-creation audit entry |
| T-41 | Investor login surface | An investor session can read `revenue_facts`/`revenue_router_daily`/(narrow) `router_ownership_history` for their own routers only, and gets zero rows on `investor_agreements`, `revenue_share_rules`, `investor_billing_snapshots`, `investor_billing_snapshot_lines`, regardless of company context |
| T-42 | Company Admin / SYSADMIN unaffected | The same queries that return zero rows for an investor session return the expected data for Company Admin (own tenant) and SYSADMIN (all tenants) sessions — proves 17.2 narrowed only the Investor role |
| T-43 | Router identity projection | The investor-facing router list endpoint never serializes `agreement_id` or any rate/amount field, even if a future code change adds a column to the underlying view |



## 19. RBAC architecture (authoritative) (v1.6)

Origin: read-only audit of backend and frontend, plus Access Control and System Users screens on a SYSADMIN session in company context CMP-ADR-001. If your repo copy already uses Section 19, renumber; decision IDs here use the `D-RB` prefix so they cannot collide with D-nn.

Where this section conflicts with 3.2, 8.1 step 3 or 16.3, this section wins (19.8 lists the exact amendments).

### 19.1 What the audit found (verified against code, to be re-verified on the live DB)
| Defect | Severity | Fixed by |
|---|---|---|
| Frontend falls back to a static nav with **all flags true** when a role does not resolve (`lib/data/nav.ts:254-261`): fail-open | P0 | D-RB7 |
| Backend never reads `role_menu_permissions`; a direct API call ignores the Delete/Create toggles | P0 | D-RB6 |
| Role codes collide: `SecurityUtils` has 03 = FINANCE_MANAGER and 03 = STAFF; DB has 03 = CUSTOMER SERVICE, FIN, FINM, INVESTOR; `ROLE_ORDER`/`canManageRole` do not know FIN/FINM | P0 | D-RB1 |
| Network Partner: DB code is `INVESTOR` (authority `ROLE_INVESTOR`), endpoints require `04` | P1 (functional) | D-RB1 + caution in 19.5 |
| Frontend `roleNameToCode` maps INVESTOR to 04 and FINM to 03, so `/{code}/menus` returns the wrong menu or 404 | P1 | D-RB1 |
| Assign/remove user and `PUT update-role/{roleCode}` called by the frontend but not implemented | P1 | RB-3 |
| `RoleMenuService.savePermission` is a bare `saveAll` with no delete of removed rows | P2 | RB-3 |
| Access screen counts members platform-wide (screens: admin 5, Network Partner 2, Customer 6) while System Users, scoped to CMP-ADR-001, shows 0: a company-level viewer would see other tenants' headcounts | P1 | D-RB5, RB-4 |
| System Users role chips offer the platform role `admin` inside a company context | P1 | D-RB4 |
| Two platform-level codes (`SYSADMIN` and `ADMIN`), both treated as "everything" in `currentDataScope()`; the `admin` role has 5 users while 3 SYSADMINs are planned | P1 | D-RB4, OQ-N |

### 19.2 Decisions
| ID | Decision |
|---|---|
| D-RB1 | **One canonical identity per role: `role_key`** (immutable). Spring authorities, JWT claim, menus URL and permission lookups are all derived from `role_key`. Numeric/alpha codes (`01`, `FINM`, `INVESTOR`, `04`...) become **legacy aliases** in `role_legacy_codes`; each alias maps to exactly one key. No magic strings in `@PreAuthorize`: a `Roles` constants class only. |
| D-RB2 | **Roles and the permission catalog stay global (class G).** No per-tenant copies. The catalog is the ceiling for every tenant. Two extension points are defined but **not built** (19.7): narrowing-only per-tenant overrides, and tenant-custom roles via a nullable `roles.tenant_id`. Reason: nothing in the product stories needs tenant-defined roles; copies add fan-out and drift (the same bug class as `company_id`); isolation and enforcement do not depend on who owns the role rows. |
| D-RB3 | **Two principal types.** STAFF (`users`) and CUSTOMER (`customer_users`). The CUSTOMER role has no admin-console permissions, only own-records access, and is not editable on the Access screen. |
| D-RB4 | **Binding invariant:** a platform role (SYSADMIN) has no company; every other staff role has exactly one. Enforced by a database CHECK and by service validation, so a platform role can never be created inside a company context. There is **one** platform role. `ADMIN` is retired as an alias after the audit in OQ-N. |
| D-RB5 | **Delegation by explicit matrix, not rank.** A user may assign only roles listed for their own role (19.3). Non-SYSADMIN callers never supply a company: it is their own bound tenant. SYSADMIN chooses the company explicitly (dropdown, validated, audited to `platform_audit_log`). INVESTOR accounts are global parties (D-17): created by SYSADMIN; a company links them (`company_investors`). Role member counts are computed inside the caller's tenant scope. |
| D-RB6 | **Backend enforces the 4 flags.** A server-side `PermissionService` is the single source of effective permissions; the API gate and the `/{roleKey}/menus` projection both call it, so UI and API cannot disagree. **Default deny**: an endpoint without a role gate, `@RequiresPermission` or `@PublicEndpoint` fails the build. Rollout is shadow-first (19.5). |
| D-RB7 | **Fail-closed UI.** Unknown role, missing menus or a fetch error renders an empty navigation with all flags false, never the static fallback. |

### 19.3 Canonical role registry
| `role_key` | Display name | Legacy codes | Principal | Scope level | Company | May assign |
|---|---|---|---|---|---|---|
| SYSADMIN | System Admin | SYSADMIN, ADMIN (alias, to retire) | STAFF | PLATFORM | none | all roles, any company |
| COMPANY_ADMIN | Company Admin | 01 | STAFF | TENANT | exactly 1 | MANAGEMENT, FINANCE_MANAGER, FINANCE_OFFICER, CUSTOMER_SERVICE |
| MANAGEMENT | Management | 02 | STAFF | TENANT | exactly 1 | none |
| FINANCE_MANAGER | Finance Manager | FINM (never 03) | STAFF | TENANT | exactly 1 | none |
| FINANCE_OFFICER | Finance Officer | FIN | STAFF | TENANT | exactly 1 | none |
| CUSTOMER_SERVICE | Customer Service | 03 | STAFF | TENANT (+station if assigned) | exactly 1 | none |
| INVESTOR | Network Partner | INVESTOR, 04 | STAFF (external) | INVESTOR (company context + investor scope, 14.5/17.2) | memberships | none |
| CUSTOMER | Customer | 05 | CUSTOMER | SELF | exactly 1 | none |

`03` means Customer Service everywhere (this matches the roadmap decision). `FINANCE_MANAGER` and `FINANCE_OFFICER` keep alphabetic legacy codes; do not renumber them.

Data scope per role stays as in 16.3 and 17.2; this section changes who may act, not what data exists.

### 19.4 Schema (additive, expand/contract)
```sql
ALTER TABLE roles
  ADD COLUMN role_key text UNIQUE,
  ADD COLUMN principal_type text NOT NULL DEFAULT 'STAFF' CHECK (principal_type IN ('STAFF','CUSTOMER')),
  ADD COLUMN scope_level text CHECK (scope_level IN ('PLATFORM','TENANT','INVESTOR','SELF'));
CREATE TABLE role_legacy_codes (legacy_code text PRIMARY KEY, role_key text NOT NULL REFERENCES roles(role_key));
CREATE TABLE role_assignable (assigner_role_key text NOT NULL REFERENCES roles(role_key),
                              assignable_role_key text NOT NULL REFERENCES roles(role_key),
                              PRIMARY KEY (assigner_role_key, assignable_role_key));
ALTER TABLE users ADD COLUMN role_key text REFERENCES roles(role_key);   -- backfilled via role_legacy_codes
ALTER TABLE users ADD CONSTRAINT chk_platform_role_no_company
  CHECK ((role_key = 'SYSADMIN') = (tenant_id IS NULL)) NOT VALID;       -- use company_id until M6b; VALIDATE after cleanup
```
Backfill never guesses: a user whose code maps to zero or several keys is listed for a human decision (same rule as `_tenant_quarantine`). Check the alias map for collisions with a unique constraint plus a startup assertion.

### 19.5 Enforcement and rollout
```java
public final class Roles { public static final String SYSADMIN = "SYSADMIN"; /* ... */ }
@RequiresPermission(menu = "vouchers", action = Action.DELETE)   // read by an interceptor -> PermissionService.check(principal, menu, action)
// rbac.enforcement = OFF | SHADOW | ENFORCE (per module)
```
`JwtAuthenticationFilter` grants `ROLE_<role_key>` **and**, during the transition only, the legacy authority names, so existing `@PreAuthorize("04")` keeps working while annotations move to constants.

| Stage | Content | Exit gate |
|---|---|---|
| RB-0 (no behaviour change) | Add `role_key`, alias table, `Roles` constants, collision test; resolve OQ-N | Every role and user maps to exactly one key |
| RB-1 (fail-closed) | D-RB7 frontend fix; correct `roleNameToCode`; hide `admin` role from company-context pickers | Unknown role renders empty nav; no screen shows another tenant's role counts |
| RB-2 (shadow) | `PermissionService` + `@RequiresPermission` in SHADOW: log would-be denials, change nothing | A week of logs reviewed per module; every would-be denial is either a real violation or a catalog fix |
| RB-3 (enforce + gaps) | ENFORCE module by module (finance, then vouchers, customers, network); implement the missing assign/remove-user and update-role endpoints; fix `savePermission` to replace the set | Endpoint matrix test green (T-45) |
| RB-4 (delegation) | `role_assignable`, company admin user management, scoped counts, CHECK validated | T-46, T-47 green |
| RB-5 (contract) | Drop `ADMIN`, legacy authorities and legacy codes | Two clean releases |

**Cautions that prevent breakage:**
1. Fixing the Network Partner lockout **grants** access to endpoints that were unreachable. Before enabling `INVESTOR` on `/api/v1/investor/**`, review every controller there: they must expose only router revenue, scoped by investor (D-35, 17.2). Two Network Partner users already exist.
2. Enforcing flags exposes mismatches between what the UI shows and what the catalog says. Hence shadow first.
3. Do not rename DB role codes in place. Alias, then contract.
4. Cache effective permissions per `role_key`, invalidate on save; tenant-narrowing (19.7) later adds the tenant to the key.

### 19.6 Company Admin, Finance, Network Partner (what each can and cannot do)
- **Company Admin (01):** whole company, all operational modules; manages users and assigns only the four tenant roles; does **not** edit role definitions or the permission catalog (SYSADMIN-only), and never sees another tenant's headcounts.
- **Finance Manager / Finance Officer:** finance modules of their company per the catalog; the split between the two is catalog data (OQ-O), not code.
- **Network Partner (INVESTOR):** revenue flowing through their own routers only (17.2); no agreements, statements, payments, customers or ledger; no menu beyond that.

### 19.7 Extension points (defined, not built)
1. **Narrowing-only tenant overrides:** `tenant_role_permissions(tenant_id, role_key, menu_id, can_view, can_create, can_edit, can_delete)` with RLS; effective = catalog AND override, so a company can remove capability but never add it. Needed only if a company must tailor staff permissions.
2. **Tenant-custom roles:** `roles.tenant_id` nullable (NULL = system role), same pattern as `ledger_accounts.origin`. Custom roles must be built from catalog permissions and ranked below COMPANY_ADMIN.

### 19.8 Amendments to earlier sections
- **3.2:** `roles`, `menu_items`, `role_menu_permissions` stay class G; add `role_key`, `role_legacy_codes`, `role_assignable` (class G).
- **8.1 step 3:** replace "seed default roles/permissions" with "verify the global role registry is present; create the first COMPANY_ADMIN user bound to the new tenant". No role copies are made per tenant.
- **16.3:** every "No access" cell is enforced server-side by D-RB6 and by RLS, never by menu hiding alone.
- **16.4:** unchanged (company creation stays SYSADMIN-only); D-RB5 adds the same company-explicit rule for user creation.

### 19.9 Tests
| ID | Test | Expectation |
|---|---|---|
| T-44 | Registry integrity | Every legacy code maps to exactly one `role_key`; every `role_key` has a `Roles` constant; no duplicate aliases |
| T-45 | Endpoint matrix | For each role and endpoint family, allow/deny matches the matrix; every controller method carries a gate (ArchUnit) |
| T-46 | UI/API parity | For every (role, menu, action): UI shows it iff the API allows it |
| T-47 | Delegation and binding | A company admin cannot assign COMPANY_ADMIN or SYSADMIN, cannot supply a company, and cannot create a user in another company; SYSADMIN with a company cannot exist; platform role inside a company context is rejected |
| T-48 | Fail-closed nav | Unknown role or menu fetch failure renders no navigation and all flags false |
| T-49 | Counts scoping | A company admin's role counts equal that tenant's own users only |
| T-50 | Investor surface | INVESTOR reaches only the router-revenue endpoints; zero rows elsewhere |
| T-51 | Shadow log | In SHADOW mode a denied check logs and does not block; in ENFORCE it returns 403 |

### 19.10 Open items
- **OQ-M:** must company admins tailor permissions for their staff? Default assumption: no (19.6). If yes, build extension 19.7(1) before RB-4.
- **OQ-N:** identify the 5 users in the `admin` role before RB-0. There are 3 planned SYSADMINs and no active 01 accounts; some may be retired company admins or duplicates under `ADMIN`.
- **OQ-O:** confirm the permission difference between Finance Officer and Finance Manager (both currently 0 users); seed it as catalog data.

