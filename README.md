# Internet Billing System: Backend API (IBS API)

[![Java](https://img.shields.io/badge/Java-17-blue.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.11-6db33f.svg)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-336791.svg)](https://www.postgresql.org/)
[![FreeRADIUS](https://img.shields.io/badge/FreeRADIUS-3-orange.svg)](https://freeradius.org/)
[![Docker](https://img.shields.io/badge/Docker-ready-2496ed.svg)](https://www.docker.com/)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

The Spring Boot back end of **IBS (Internet Billing System)**, a multi-tenant billing, network
operations and customer-care platform for internet service providers. It runs in production at
**beesmartbedak.com** and serves several ISP companies from one deployment.

In one service, IBS:

- **bills subscribers** on PPPoE (home/fibre), hotspot (Wi-Fi vouchers and pay-as-you-go) and TV
  packages, with M-Pesa (Safaricom Daraja) payments, invoices, a double-entry ledger and
  reconciliation;
- **controls network access** through FreeRADIUS (authentication, authorisation, accounting and
  Change-of-Authorisation) and drives **MikroTik RouterOS** routers over their API, reached via a
  **WireGuard** VPN;
- **operates the network**: router onboarding and zero-touch provisioning, health and outage
  monitoring, SNMP/RouterOS telemetry streamed to the NOC, IP address management, customer-LAN
  watch and remote WinBox/WebFig access;
- **runs the business around it**: tickets with SLAs, SMS/email campaigns and alerts, investor
  revenue sharing, platform fees charged to tenant companies, analytics and audit.

The companion **Next.js frontend** lives in
[`internet-billing-systemf`](../internet-billing-systemf). It is the back office, investor
portal, captive portal and PPPoE self-renewal UI, and it consumes this API.

> This repository is a snapshot of the production back end and may trail the live deployment.

---

## Table of contents

- [Technology stack](#technology-stack)
- [System architecture](#system-architecture)
- [Domain modules](#domain-modules)
- [Key flows](#key-flows)
- [Multi-tenancy and data isolation](#multi-tenancy-and-data-isolation)
- [Security model](#security-model)
- [Database and migrations](#database-and-migrations)
- [Scheduled jobs](#scheduled-jobs)
- [Project structure](#project-structure)
- [Getting started (local development)](#getting-started-local-development)
- [Configuration](#configuration)
- [API documentation](#api-documentation)
- [Testing](#testing)
- [CI/CD and deployment](#cicd-and-deployment)
- [Operations scripts](#operations-scripts)
- [Further documentation](#further-documentation)
- [License](#license)

---

## Technology stack

| Area | Technology |
|---|---|
| Language / runtime | **Java 17** (Eclipse Temurin) |
| Framework | **Spring Boot 3.5.11**: Web MVC, WebFlux `WebClient` (outbound HTTP), Data JPA (Hibernate), Validation, Cache, Mail, Scheduling, Async |
| Security | **Spring Security 6**, **JJWT 0.11.5** (HS256 access tokens + blacklist), BCrypt, step-up tokens, permission interceptors |
| Database | **PostgreSQL 16**, row-level security (RLS), separate app/migrator roles |
| Migrations | **Flyway 10.21** (timestamp-versioned, immutable, CI-guarded) |
| AAA | **FreeRADIUS 3** (`rlm_sql_postgresql` on the IBS database) plus a REST auth endpoint for PPPoE; RADIUS **CoA/Disconnect** client |
| Network devices | **MikroTik RouterOS API** (custom client and connection manager), **SNMP4J 3.8** telemetry, **WireGuard** (`wireguard-tools` in the image) |
| Resilience | **Resilience4j 2.2** (circuit breakers, retries around Daraja and routers) |
| Payments | **Safaricom M-Pesa Daraja**: STK Push, STK Query, C2B/Paybill callbacks, Pull Transactions API, Transaction Status, Reversal |
| Messaging | **Africa's Talking** SMS, SMTP email |
| Documents | **Apache PDFBox 2** (statements/invoices), **Commons CSV** (imports/exports) |
| Crypto | **Bouncy Castle** (AES encryption of router credentials and secrets) |
| API docs | **springdoc-openapi 2.8** (Swagger UI behind its own login) |
| Boilerplate | **Lombok** |
| Testing | JUnit 5, Mockito, Spring Boot Test, Spring Security Test, H2, **ArchUnit**, **Pact JVM** (provider), **Karate** (smoke) |
| Build | Maven (wrapper included) |
| Delivery | Docker multi-stage image, GitHub Container Registry, Docker Compose on an Ubuntu VPS, nginx |

Codebase size: about 950 Java source files (about 100k lines) in 27 top-level modules, about
465 REST endpoints across about 90 controllers, and 45+ scheduled jobs.

---

## System architecture

```
                 Staff / investors           Subscribers (phones, laptops, TV boxes)
                        │                                   │
                        ▼                                   ▼
             ┌─────────────────────┐            ┌────────────────────────┐
             │ Next.js frontend    │            │ MikroTik router (NAS)  │
             │ (systemf, :3456)    │            │ PPPoE server, hotspot, │
             └──────────┬──────────┘            │ captive-portal redirect│
                        │ HTTPS /api/v1         └───┬─────────────┬──────┘
                        ▼                           │ RADIUS      │ RouterOS API / SNMP
┌──────────────────────────────────────────────┐    │ 1812/1813   │ over WireGuard (10.8.0.0/16)
│ Ubuntu VPS                                   │    │ CoA 3799    │
│                                              │    │             │
│  nginx (TLS, beesmartbedak.com)  ─────────┐  │    │             │
│                                           ▼  │    │             │
│  ibs-api  (Spring Boot, host network :8381) ◄┼────┼─────────────┘
│    · REST API + SSE      · schedulers        │    │
│    · RADIUS CoA client   · RouterOS client   │    │
│    · WireGuard peer mgmt · WinBox/WebFig relay   │
│              │                               │    │
│              ▼                               │    │
│  PostgreSQL 16 (ibs-postgres, :5433) ◄───────┼── FreeRADIUS (reads/writes radcheck,
│    ibsdb: business schema + RADIUS tables    │    radreply, radacct in the same DB)
│    RLS per company                           │
│                                              │
│  wg0 (WireGuard, host)                       │
└──────────────────────────────────────────────┘
         │ HTTPS
         ▼
   Safaricom Daraja (M-Pesa) · Africa's Talking (SMS) · SMTP
```

- The API runs with `network_mode: host` and `NET_ADMIN` so it can manage the host's `wg0`
  interface and reach routers on their tunnel addresses.
- PostgreSQL is shared by the API and FreeRADIUS. The API provisions `radcheck`/`radreply` rows,
  and FreeRADIUS writes `radacct`, which the API ingests for sessions and usage.
- nginx terminates TLS and serves both the frontend and the API under one domain
  (`deploy/nginx/beesmartbedak.com.conf`). It also multiplexes WebFig sessions by host name.

---

## Domain modules

All code lives under `src/main/java/com/ikonex/ibs_api/`.

| Module | Responsibility |
|---|---|
| `authentication` | Login, OTP/sign-in codes, password reset, account recovery, sysadmin recovery |
| `security` | JWT filter and blacklist, `@RequiresPermission` RBAC (OFF / SHADOW / ENFORCE), `@RequireStepUp`, tenant security context |
| `platform` | **Tenancy** (tenant context, binding resolver, tenant-aware DataSource, RLS startup report, company assignment), **identity/branding**, **end-of-day** job |
| `domain/company` | Tenant companies, login domains, branding, M-Pesa payment accounts and short-code directory, company removal |
| `customer` | Customers, PPPoE accounts and packages, subscriptions, hotspot RADIUS users, customer devices (MAC auth), SMS queue, accounting ingest, compensation, analytics, CSV client import |
| `subscriber`, `subscribertime` | Subscriber hub (search, 360 view) and time adjustments: add minutes, pause/resume, scheduled resume for PPPoE, hotspot and TV |
| `domain/entitlement` | Service entitlements and expiry calculation |
| `domain/reconciliation` | Payment intents, service orders, gateway events, `PaymentSettledEvent`, and the commercial reconciliation engine that turns money into service |
| `domain/session` | Session accounting policy, network outages, service credits, three-way reconciliation (payments ↔ sessions ↔ RADIUS) |
| `paymentintegration` | M-Pesa: STK push, unified callback gateway, Paybill/C2B register and prompt matcher, Daraja Pull registration and reconciliation, auto-heal, readiness checks, confirmation SMS |
| `finance` | Chart of accounts and postings, invoices (scheduled generation), payments received and manual payments, refunds, write-offs, expenses, voucher batches, statements, P&L / balance sheet / cash flow reports, revenue, reconciliation |
| `domain/investor` | Investors, agreements, revenue-share rules, router ownership history, billing snapshots, portfolios |
| `domain/platformfee` | Fees the platform charges tenant companies: ledger, reminders, collection, suspension guard |
| `networkdevice` | MikroTik devices: RouterOS client, provisioning scripts (template engine), hotspot sessions and vouchers, hotspot payment orchestration, captive-portal router signing, WireGuard peers, remote-access tunnels, SNMP telemetry, maintenance actions |
| `network` | Infrastructure hierarchy (regions → locations → stations → routers), onboarding and **ZTP**, monitoring (health snapshots, outages, live SSE telemetry), IPAM, **LAN watch** (rogue DHCP, wrong addressing, access points), uplink/ISP probes, RADIUS password rotation |
| `networkdiscovery` | Router discovery and CPE correlation/naming |
| `radius` | RADIUS configuration, CoA/Disconnect client, max-octets watcher, company shadow checks |
| `provisioning` | NAS (router) registration for RADIUS |
| `session` | Live session views, KPIs and retention |
| `hotspotaccount` | Prepaid hotspot accounts topped up by payment |
| `tv` | TV captive-portal purchases: device verification, eligible packages, payment initiation and status, signed portal tokens, voucher provisioning |
| `equipment` | Equipment register (CPEs/ONTs/APs) with audit and data-quality checks |
| `tickets` | Support tickets with SLA escalation |
| `notification` | SMS/email providers, campaigns and promotions, audiences, staff alerts (router, ticket) |
| `bulkalerts` | Generic alert engine: event/watcher/scan triggers, per-tenant templates, recipient resolution, idempotent multi-channel delivery (Africa's Talking SMS, SMTP, realtime) |
| `analytics` | Dashboards, operations cockpit, configurable reports with CSV export |
| `systemsetup`, `settings` | System users, roles, role → menu permissions, packages and package ↔ router links, system parameters, audit log, settings catalogue |
| `common` | Error envelope, idempotency cache, omni-search, phone normalisation, audit helpers |
| `config`, `docs` | Security, CORS, async/scheduling, time zone (Africa/Nairobi), startup validators, Swagger login |

---

## Key flows

### Hotspot purchase (captive portal)
1. A device joins the hotspot. MikroTik redirects it to the portal with a **signed router
   identifier** (`networkdevice/portal`: `RouterIdSigner`, `PortalRouterFilter`).
2. The portal fetches the tenant's branding and the router's sellable packages, then calls
   `/api/v1/hotspot` to start an **STK push** to the customer's phone.
3. Daraja calls back to the **unified callback gateway** (with IP allow-list and token check).
   STK Query and Pull reconciliation cover callbacks that never arrive.
4. A `PaymentSettledEvent` triggers provisioning: a RADIUS user bound to the device MAC with the
   package's rate limit and time/data quota. The device is signed in on the router immediately,
   and an SMS confirmation is queued.
5. FreeRADIUS accounting (`radacct`) is ingested to track usage, first sign-in and expiry. A
   purchase made while another package is running queues behind it.

### PPPoE subscription
Staff create a customer and PPPoE account. Account numbers double as M-Pesa Paybill account
references. Payments by STK push, Paybill or the public `/api/v1/public/pppoe-renew` endpoint
extend the subscription. Expiry, disconnect and reminder schedulers manage the lifecycle, and RADIUS
CoA/Disconnect applies changes to live sessions.

### Router onboarding and ZTP
A router is registered against a station. IBS allocates a WireGuard tunnel IP and peer and
generates a RouterOS bootstrap script (`ScriptTemplateEngine`). The router fetches it with a
short-lived token, configuring the tunnel, RADIUS client, hotspot/PPPoE, walled garden and NTP.
Health, uplink and LAN-watch schedulers then monitor it, and outages are recorded and can
credit affected customers.

### Money to ledger
Every settled payment posts to the chart of accounts through `AccountingService`, so finance
reports, statements, investor revenue-share snapshots and platform-fee balances come from the
same ledger. Reconciliation jobs compare M-Pesa records, internal payments and ledger postings.

---

## Multi-tenancy and data isolation

IBS hosts several ISP companies in one database. Isolation has several layers:

1. **Tenant context**: `CompanyContextFilter` binds each request to a company from the JWT. A
   platform admin may switch companies with an `X-Company-Context` header, which is validated
   and logged. Background jobs bind tenants explicitly (`TenantRunner`, `TenantTaskDecorator`).
2. **Binding modes**: `TENANCY_STRICT_BINDING` (`OFF | LOG | ENFORCE`) and
   `TENANCY_COMPANY_REQUIRED_WRITES` control how strictly unbound work is treated. This allows a
   staged rollout.
3. **PostgreSQL row-level security**: the application connects as a restricted `ibs_app` role.
   A `TenantAwareDataSource` sets the company on each connection, and RLS policies (rolled out in
   waves, see `scripts/db/rls/`) filter rows. Migrations run as a separate `ibs_migrator` role.
4. **Scope guards**: router, station and package guards stop cross-tenant references.

---

## Security model

- **JWT (HS256)** access tokens with configurable expiry (`JWT_EXPIRATION_MS`, default 8 h) and a
  persistent blacklist for logout. The frontend verifies the same tokens with a shared secret.
- **Roles** (role-key registry): `SYSADMIN` (platform), and company roles `COMPANY_ADMIN`,
  `MANAGEMENT`, `FINANCE_MANAGER`, `CUSTOMER_SERVICE`, `INVESTOR` and `CUSTOMER`. Who may assign
  which role is itself stored in the database. Each role maps to menu routes with
  view/create/edit/delete flags and to API permission keys.
- **RBAC enforcement**: `@RequiresPermission` on controllers is checked by an interceptor.
  `RBAC_ENFORCEMENT=OFF | SHADOW | ENFORCE` (SHADOW logs would-be denials without blocking), and
  it can be enforced per module (`RBAC_ENFORCE_MODULES`). An ArchUnit test fails the build if a
  controller is neither gated nor marked `@PublicEndpoint`.
- **Step-up authentication**: `@RequireStepUp` endpoints (revealing secrets, changing payment
  accounts, …) need a short-lived token obtained by re-entering the password.
- **Public surfaces** (captive portal, TV portal, PPPoE renewal, M-Pesa callbacks, RADIUS auth)
  are protected by signed router IDs, portal tokens, rate limiters, idempotency keys, callback IP
  allow-lists and tokens, and RADIUS API keys/basic auth.
- **Secrets at rest**: router API credentials and other secrets are AES-encrypted
  (`ENCRYPTION_SECRET_KEY`, `MIKROTIK_ENCRYPTION_KEY`). `SecuritySecretStartupValidator` refuses
  to start in production with weak or default secrets.
- **Audit log** of administrative actions. Swagger UI sits behind a separate login with lockout.

---

## Database and migrations

- Schema is managed by **Flyway** in `src/main/resources/db/migration`. Versions are timestamps
  (`VyyyyMMddNN__description.sql`), starting from a production baseline
  `V2026092900__baseline_production_schema.sql`. Older migrations are kept in
  `db/migration-archive` for reference.
- `spring.flyway.out-of-order=true` and `validate-on-migrate=true`. **Applied migrations are
  immutable**: CI rejects edits, duplicate versions and badly ordered new files
  (`.github/scripts/check-*.sh`, exceptions listed in `.github/migration-guard-exceptions.txt`).
- `db/audit/pre_deploy_audit.sql` is a pre-deploy sanity audit.
- Ad hoc and one-off SQL (backfills, RLS waves, payment audits, role creation) lives under
  `scripts/`. None of it runs automatically.

---

## Scheduled jobs

Spring `@Scheduled` jobs (all tenant-aware) include:

| Area | Jobs |
|---|---|
| Subscriptions | `ExpiryScheduler`, `DisconnectScheduler`, `EntitlementExpiryScheduler`, `SessionExpiryScheduler`, `ScheduledResumeJob` |
| Payments | `PppoePaymentSweepScheduler`, `MpesaReconciliationScheduler`, `PaymentReconciliationScheduler`, `PaybillPromptMatcher`, `HotspotReconciliationService`, `TvOrphanCallbackMatcher` |
| RADIUS / sessions | `RadAcctIngestService`, `MaxOctetsWatcher`, `RadiusCompanyShadowCheck`, `SessionRecordRetention` |
| Network | `RouterHealthScheduler`, `DeviceHealthScheduler`, `RouterDiscoveryScheduler`, `CustomerDeviceSyncScheduler`, `LanWatchScanner`, `OutageResponseService`, `RouterTelemetryBroker`, `RemoteAccessTunnelService`, `RouterHealthSnapshotRetention` |
| Finance | `InvoiceGenerationScheduler`, `InvestorBillingScheduler`, `PlatformFeeService` / reminders / collection, `EndOfDayJob` |
| Messaging | `SmsScheduler`, `SmsDispatcher`, `CampaignScheduler`, `EmailCampaignDispatcher`, `DeliveryWorker`, `StaffAlertDispatcher`, `IbsExpiryScanner`, `IbsAlertWatchers` |
| Support | `SlaEscalationScheduler` |

---

## Project structure

```
.
├── src/main/java/com/ikonex/ibs_api/   # application code (modules above)
├── src/main/resources/
│   ├── application.properties / .yml   # base config, everything overridable by env vars
│   ├── application-{prod,uat,prodcopy}.*  # profile overrides (application-dev.yml is local-only)
│   ├── db/migration/                   # Flyway migrations (immutable once applied)
│   ├── db/migration-archive/           # pre-baseline history
│   ├── db/audit/                       # pre-deploy audit SQL
│   ├── hotspot/branding/, brand/       # default portal branding assets
│   └── logback-spring.xml              # file logging in prod (./logs volume)
├── src/test/                           # unit, slice, architecture, contract and smoke tests
├── radius/                             # FreeRADIUS config (clients.conf, mods-enabled/sql, mschap)
├── nginx/nginx.conf                    # container reverse proxy (port 30 → API)
├── deploy/nginx/                       # host nginx site for the production domain
├── scripts/
│   ├── db/                             # RLS waves, tenancy, payment audits, role setup, verification
│   ├── ops/                            # deploy, recovery, RADIUS password rotation
│   └── dev/run-prodcopy.sh             # run against a copy of production data
├── docs/                               # design docs, runbooks, network guides
├── hotspot_proposed_fixes/             # hotspot forensic audits
├── .github/workflows/                  # CI gates and production deploy
├── docker-compose.yml                  # production stack (db, ibs-api, nginx; radius/wireguard under the "local" profile)
├── docker-compose.override.yml, docker-compose.prodcopy.yml
├── Dockerfile                          # Maven build → Temurin 17 JRE (alpine) + wireguard-tools
└── .env.example                        # every supported environment variable
```

---

## Getting started (local development)

### Prerequisites

- JDK **17**, Maven 3.9+ (or use `./mvnw`)
- Docker and Docker Compose v2
- Optional: WireGuard tools, plus a MikroTik router or CHR for end-to-end network testing

### 1. Configure the environment

```bash
cp .env.example .env
# Set at least: DB_USERNAME, DB_PASSWORD, JWT_SECRET (≥ 32 chars, shared with the frontend's
# AUTH_JWT_SECRET), ENCRYPTION_SECRET_KEY (16 chars), MIKROTIK_ENCRYPTION_KEY (32 chars),
# RADIUS_SHARED_SECRET. Use WIREGUARD_MOCK=true when you don't have a tunnel.
```

`DotEnvEnvironmentPostProcessor` loads `.env` automatically when you run the app from Maven or an
IDE.

### 2. Start PostgreSQL (and optionally FreeRADIUS/WireGuard)

```bash
docker compose up -d db                       # PostgreSQL on localhost:5433
docker compose --profile local up -d radius   # optional FreeRADIUS on 1812/1813 udp
```

Create the application and migrator roles once with `scripts/db/r0_create_roles.sql` if you want
to mirror production. Otherwise both fall back to `DB_USERNAME`.

### 3. Run the API

```bash
./mvnw spring-boot:run                         # http://localhost:8381
# or
./mvnw clean package -DskipTests && java -jar target/ibs-api-0.0.1-SNAPSHOT.jar
```

Flyway applies migrations on startup. The first platform admin can be bootstrapped with
`APP_BOOTSTRAP_USERNAME`, `APP_BOOTSTRAP_EMAIL` and `APP_BOOTSTRAP_TOKEN`.

### 4. Run the frontend

See the frontend README. It expects the API at `http://localhost:8381/api/v1/`.

---

## Configuration

Everything is configured through environment variables (see `.env.example` for the full,
commented list). The main groups:

| Group | Variables |
|---|---|
| Database | `SPRING_DATASOURCE_URL`, `DB_USERNAME`/`DB_PASSWORD`, `DB_APP_USERNAME`/`DB_APP_PASSWORD`, `DB_MIGRATOR_USERNAME`/`DB_MIGRATOR_PASSWORD`, `SPRING_DATASOURCE_POOL_SIZE` |
| Auth | `JWT_SECRET`, `JWT_EXPIRATION_MS`, `APP_BOOTSTRAP_*`, `SWAGGER_USERNAME`/`SWAGGER_PASSWORD` |
| Encryption | `ENCRYPTION_SECRET_KEY`, `MIKROTIK_ENCRYPTION_KEY` |
| M-Pesa | `MPESA_CONSUMER_KEY`/`SECRET`, `MPESA_PASSKEY`, `MPESA_SHORTCODE`, `MPESA_*_URL`, `MPESA_CALLBACK_URL`, `MPESA_CALLBACK_AUTH_TOKEN`, `MPESA_CALLBACK_ALLOWED_IPS`, `MPESA_PULL_*`, plus per-company `MPESA_<COMPANY>_*` (company accounts can also be stored in the database) |
| RADIUS | `RADIUS_SHARED_SECRET` (→ `RADIUS_NAS_SECRET`), `RADIUS_API_KEY`, `RADIUS_BASIC_AUTH_*`, `RADIUS_COA_*`, `RADIUS_ACCT_INTERIM_INTERVAL_SECONDS`, `HOTSPOT_RADIUS_ONLY` |
| WireGuard / routers | `WIREGUARD_*`, `MIKROTIK_CONNECTION_TIMEOUT`, `MIKROTIK_WALLED_GARDEN_*`, `SNMP_TIMEOUT_MS`, `ZTP_*` |
| Hotspot portal | `HOTSPOT_PORTAL_BASE_URL`, `HOTSPOT_BRANDING_BASE_URL`, `HOTSPOT_ROUTER_SIGNING_KEY` (+ previous, for rotation), `HOTSPOT_ROUTER_ID_MODE`, `HOTSPOT_ROUTER_HOST_CHECK` |
| Remote access | `APP_PUBLIC_IP`, `TUNNEL_*` (WinBox port range, WebFig host suffix, lease and idle limits) |
| TV | `TV_PORTAL_TOKEN_SECRET`, `TV_PORTAL_TOKEN_TTL_MINUTES`, `TV_RADIUS_*` |
| SMS / alerts | `SMS_ENABLED`, `AFRICASTALKING_*`, `SMS_DAILY_LIMIT_PER_COMPANY`, `SMS_PPPOE_REMINDERS_ENABLED` |
| Operations features | `OUTAGE_DETECTION_ENABLED`, `OUTAGE_CREDIT_ENABLED`, `OUTAGE_SMS_*`, `LAN_WATCH_*`, `SUBSCRIBER_TIME_STAFF_MAX_MINUTES` |
| Access control rollout | `RBAC_ENFORCEMENT`, `RBAC_ENFORCE_MODULES`, `TENANCY_STRICT_BINDING`, `TENANCY_COMPANY_REQUIRED_WRITES`, `TENANCY_RLS_FAIL_ON_GAPS`, `PLATFORM_FEES_SUSPENSION_ENFORCED` |
| Web | `SERVER_PORT` (8381), `CORS_ALLOWED_ORIGINS`, `SPRING_PROFILES_ACTIVE` |

Profiles: `prod` (production defaults, strict secret validation, file logging), `uat`,
`prodcopy` (run against a restored production copy), and `dev` (local file, not committed).
The JVM time zone is fixed to **Africa/Nairobi**.

---

## API documentation

- Base path: `/api/v1/**`. Main groups include `auth`, `customers`, `subscribers`, `pppoe`,
  `hotspot`, `tv`, `payments` (`mpesa`, `paybill`, `pull`), `payment-intents`, `finance/*`,
  `investors`, `platform-fees`, `network/*`, `network-devices`, `sessions`, `radius/accounting`,
  `analytics`, `dashboard`, `tickets`, `communications`, `bulk-alerts`, `companies`,
  `system-setup`, `settings`, `search`, `eod`, and the unauthenticated `public/*`.
- Errors use a uniform JSON envelope (`common/response`, `common/exception`).
- **Swagger UI** is at `/swagger-ui.html` and the OpenAPI spec at `/v3/api-docs`, both behind
  the Swagger login (`SWAGGER_USERNAME` / `SWAGGER_PASSWORD`). An exported snapshot is in
  `api-docs.json`, with a narrative reference in `BACKEND_API_REFERENCE_FOR_NEXTJS.md`.

---

## Testing

```bash
./mvnw test                                   # full suite (uses src/test/resources/application-test.yml + H2)
./mvnw -Dtest=SecurityConfigTest test         # a single class
```

The suite includes:

- **Unit and service tests**: payments, Daraja reconciliation, RADIUS, hotspot lifecycle,
  entitlements, accounting, SMS, step-up and more.
- **Architecture tests** (ArchUnit): every controller must be RBAC-gated or explicitly public.
- **Security and auth matrix**: `auth-matrix.csv` freezes which paths need which authentication.
- **Contract tests**: `PactProviderVerificationTest` verifies the frontend's committed pact
  (`@PactFolder`).
- **Karate smoke tests** run against a deployed environment after deploys.
- **RLS rehearsal tooling** (`scripts/db/rls/rehearsal/`) compares API reads before and after
  each RLS wave using minted test tokens.

---

## CI/CD and deployment

| Workflow | Trigger | Purpose |
|---|---|---|
| `migration-guard.yml` | PRs and pushes | Applied migrations unchanged, versions unique, new files ordered |
| `rbac-gate.yml` | PRs and pushes to `dev`, `main` | Compiles tests and runs the RBAC/architecture tests |
| `contract-gate.yml` | PRs and pushes to `main` | Pact provider verification and contract tests |
| `deploy-prod.yml` | Push to `prod` / `dev` | Checks migration versions, builds the JAR, builds and pushes `ghcr.io/<owner>/internet-billing-systemb:prod`, then SSHes to the VPS for `docker compose pull && up -d` (no `down`) and image prune |
| `deploy-gate.yml` | Deployment status | Pact `can-i-deploy` check |
| `post-deploy-smoke.yml` | Deployment status | Karate smoke tests against the deployed API |

**Production layout** (`docker-compose.yml`):

- `db`: `postgres:16-alpine` on `5433`, data in `./postgres/data`, health-checked
- `ibs-api`: GHCR image, host network, `NET_ADMIN`, logs in `./logs`, `/etc/wireguard` mounted
- `nginx`: `nginx:alpine` on port `30` in front of the API
- `radius` and `wireguard`: only under the `local` profile, because production runs them on the host

Required GitHub secrets for deploys: `PROD_SSH_HOST`, `PROD_SSH_USER`, `PROD_SSH_PRIVATE_KEY`
(the image push uses the built-in `GITHUB_TOKEN`).

---

## Operations scripts

| Path | Purpose |
|---|---|
| `scripts/ops/deploy.sh`, `compose_recover.sh`, `d3_recover.sh` | Manual deploy and recovery |
| `scripts/ops/radius_*` + `RADIUS_PASSWORD_ROTATION.md` | Staged rotation of the RADIUS database password |
| `scripts/db/r0_*`, `verify_r0.sql`, `verify_r1.sql`, `d3_transfer_ownership.sql` | Database role separation (app vs migrator) and verification |
| `scripts/db/rls/wave*.sql`, `check_wave.sql`, `rehearsal/` | Row-level security rollout by table group, with rehearsal tooling |
| `scripts/db/tenancy/` | Enable and verify RLS |
| `scripts/db/payment_audit/` | Numbered read-only audit queries for payments, ledger, callbacks and fees |
| `scripts/*.sql` | One-off backfills and repairs (company IDs, RADIUS duplicates, payment accounts) |
| `scripts/edge-routing-smoke.sh`, `verify-pppoe.sh` | Network smoke checks |
| `scripts/dev/run-prodcopy.sh` | Run the API against a production copy |

---

## Further documentation

| Document | Topic |
|---|---|
| `docs/multitenancy/*` | Multi-tenancy roadmap, RBAC report, production database plan, tier-2 ops guide, CPE management |
| `docs/network/*` | Router provisioning, ZTP uplink types, TR-069, Tenda DHCP cascade, power-outage session pause, incident reports |
| `docs/hotspot/*`, `docs/hotspot-nextjs-integration.md`, `NEXTJS_HOTSPOT_INTEGRATION.md` | Captive portal and instant connection after payment |
| `docs/ops/server-performance-runbook.md` | Server performance runbook |
| `docs/FINANCE_SUBSYSTEM_GUIDE.md`, `FINANCES.md`, `FINANCE-FLOW.md`, `FINANCE_MODULE_OVERVIEW_AND_SPRINT2_PLAN.md` | Finance design |
| `docs/investors/guide.md` | Investor revenue sharing |
| `docs/pppoe/customer-account-numbers.md` | PPPoE account-number scheme |
| `RADIUS_SETUP_AND_ARCHITECTURE.md`, `radius-vpn-config.md`, `RADIUS_FIXES_REPORT.md` | RADIUS and VPN |
| `mikrotik-full-configuration.md`, `mikrotik-hotspot.md` | MikroTik configuration |
| `IBS_MULTITENANCY_BLUEPRINT.md`, `MULTITENANCY*.MD`, `multitenancy1.5review.md` | Multi-tenancy design history |
| `SYSTEM_AUDIT_REPORT*.md`, `*_REGRESSION_ANALYSIS*.md`, `hotspot_proposed_fixes/` | Audits and regression analyses |
| `guide.md`, `plan.md`, `plan2.md`, `backlog.md` | Development guide, plans and backlog |

---

## License

Released under the [MIT License](LICENSE). Copyright (c) 2026 Nicanor Nicolas.
