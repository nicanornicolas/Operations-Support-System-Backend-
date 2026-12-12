# RBAC under Multi-Tenancy — Comprehensive Implementation & Regression Report

Scope: `ibs_api` (Spring Boot, PostgreSQL) + `internet-billing-systemf` (Next.js)
Design source: blueprint Section 19 (`D-RB1..D-RB8`)
Repository state: backend `dev` HEAD `82c1c29`, working tree clean
Status: stages RB-0 → RB-5.1 implemented and committed; RB-3b deferred until the ENFORCE soak; RB-6 pending.

---

## 1. Executive summary

Before this work the system had **two disconnected authorization systems**: coarse Spring role gates (`@PreAuthorize`) that actually protected the API, and a fine-grained `role_menu_permissions` catalog (the Access Control screen) that only shaped the menu and, at best, Next.js server actions. Toggling "Delete = off" did **not** stop a direct API call. Role codes collided (`03` = FINANCE_MANAGER and STAFF; `04` = INVESTOR and FINANCE_OFFICER) and the investor role was effectively locked out by a `"04"` string mismatch.

RBAC was re-founded on five pillars:

1. **Canonical role identity** — an immutable `role_key` layer over the six production stored codes, plus one alias table.
2. **One permission authority** — `PermissionService` backs both the backend gate and the menu projection; default deny.
3. **Fail-closed everywhere** — unknown role, missing menu, unbound tenant, missing company/investor scope → no data / 404, never a default.
4. **Explicit delegation** — a `role_assignable` matrix replaces the rank hierarchy.
5. **Tenant-aware scoping** — company/station/investor scopes resolved server-side, with a narrow-only per-tenant override layer designed (RB-3b).

---

## 2. Target architecture (as built)

```
Request -> JWT -> JwtAuthenticationFilter -> authorities = ROLE_<storedCode> + ROLE_<role_key> + aliases
                    |
                    v
        PermissionRequestInterceptor (OFF | SHADOW | ENFORCE)
                    |  reads @RequiresPermission(menu, action) / @PublicEndpoint
                    v
             PermissionService  (single authority, cached, deny-by-default)
                    |  role label -> RoleKeys -> stored code -> role row
                    |  permission_key -> menu row -> role_menu_permissions flag
                    v
        @PreAuthorize coarse role gates (defence in depth)
```

Two layers intentionally coexist: the **catalog layer** answers "may role R do action A on menu M?"; the **coarse role gates** remain the outer wall. The catalog layer is the new source of truth; the coarse gates are the safety net.

---

## 3. Role model

### 3.1 Six immutable stored codes + `role_key`

Production (`V2026100301`) stores exactly six codes: `SYSADMIN, 01, 02, 03, 04, 05`. Decision **D-RB1**: these are the **compatibility vocabulary**; `role_key` is the **authoritative identity** (initially 1:1); `users.role` is derived from `role_key`.

| Stored code | `role_key` | Meaning | Aliases -> code |
|---|---|---|---|
| `SYSADMIN` | `SYSADMIN` | Platform operator (`apiuser`) | SYSADMIN |
| `01` | `COMPANY_ADMIN` | Company admin (UI label "ADMIN") | ADMIN, 01 |
| `02` | `MANAGEMENT` | Management | MANAGEMENT, 02 |
| `03` | `FINANCE_MANAGER` | Finance (Manager = Officer) | FINM, FIN, FINANCE_MANAGER, FINANCE_OFFICER |
| `04` | `INVESTOR` | Network Partner (external party) | INVESTOR, NETWORK_PARTNER, 04 |
| `05` | `CUSTOMER` | End customer | CUSTOMER, 05 |

`CUSTOMER_SERVICE` and a distinct `FINANCE_OFFICER` exist as `role_key` concepts but are **code-less** (not assignable) until a later migration adds codes and widens the CHECK.

### 3.2 Design decisions recorded

- **D-RB1 (revised for production)** role_key is the authoritative stored identity; the six codes and their CHECKs are immutable; `role` is derived.
- **D-RB2** Roles + catalog are global (class G); no per-tenant copies. Narrowing-only per-tenant overrides were later activated (D-RB8).
- **D-RB3** Two principal types: STAFF (`users`) and CUSTOMER (`customer_users`).
- **D-RB4** Binding invariant: `SYSADMIN` has no company; every tenant-bound staff role has exactly one; `INVESTOR` exempt (global party). `01` is named "ADMIN" but is the COMPANY_ADMIN identity.
- **D-RB5** Delegation by explicit `role_assignable` matrix, never rank. Non-SYSADMIN never supplies a company.
- **D-RB6** Backend enforces the four flags via one `PermissionService`; `OFF|SHADOW|ENFORCE`; unannotated endpoints fail the ArchUnit gate.
- **D-RB7** Fail-closed UI: unknown role / empty menus / fetch error -> empty nav, all flags false.
- **D-RB8** (OQ-M = yes) Company admin may **narrow, never widen** staff permissions per tenant via `tenant_role_permissions`; effective = catalog AND override.

---

## 4. Data model and migrations

| Migration | Purpose |
|---|---|
| `V2026100301` | Canonical six system-user role codes; CHECKs on `roles.role_code`/`users.role` (merged from Brian) |
| `V2026100302` (RB-0) | `roles.role_key`, `users.role_key`, `role_legacy_codes`, `role_assignable`, `tenant_role_permissions`, derived-`role` trigger, `chk_platform_role_no_company NOT VALID` |
| `V2026100303` (RB-1) | Catalog parity seed: missing `menu_items` + per-role rows (additive, preserves legacy flags), SYSADMIN all |
| `V2026100304` (RB-2) | `menu_items.permission_key` (deterministic seed + curated renames) |
| `V2026100305` (RB-3) | Drop code-less `CUSTOMER_SERVICE` from `role_assignable` |
| `V2026100306` (RB-3) | Corrective API permission keys (02/03 view-only, 05 self-service, 03 network) |
| `V2026100307` (RB-4) | Defensive `VALIDATE CONSTRAINT chk_platform_role_no_company` (only when clean) |
| `V2026100308` (RB-5) | Seed role 04 `can_view` for `MENU-FINANCE-INVESTOR` / `nav-finance_investor_routers` |
| `V2026100309` (RB-5.1) | Seed 01/02/03 `can_view` on `MENU-FINANCE-INVESTOR` (`DO UPDATE`) |

**Immutable-migration discipline** is enforced by `.github/workflows/migration-guard.yml` + `.github/scripts/check-immutable-migrations.sh`: a PR fails if a migration existing at the merge-base is edited. This exists because editing applied migrations crashed production on 2026-10-03 (Flyway checksum mismatch on `V2026092904/3004/3005`). Recovery restored the originals, **no `flyway repair`**.

---

## 5. Step-by-step delivery, decisions, and settled questions

### RB-0 — Role registry foundation
Built: `role_key` columns, alias/assignable/override tables, derived-`role` trigger, `Roles`/`RoleKeys` resolution, startup validator.
Settled: **OQ-M** yes (narrow overrides), **OQ-N** (3 SYSADMIN=`apiuser`; 5 role-`01` users=company admins; do not quarantine), **OQ-O** (FINM=FIN=`03`), and the **role_key-layer-on-six-codes** fork.

### RB-1 — Fail-closed UI + catalog parity
Built: de-fail-opened nav (no static all-true fallback), `role_key`-aware routing, Access-screen hardening, catalog parity seed; frontend RB-1.3/1.4 in the Next.js repo.
Settled: **OQ-P** (`/{roleCode}/users` returns 200+empty), **OQ-S** (tests must be committed).

### RB-2 — Permission gate (SHADOW-first)
Built: `PermissionService`, `PermissionRequestInterceptor` (`OFF|SHADOW|ENFORCE` + module allowlist, fail-closed on unannotated handlers inside an enforced module), `RbacProperties` (fails startup on a typo), `RbacCacheEvictor` (after-commit), `@RequiresPermission`/`@PublicEndpoint`/`Action`, ArchUnit ungated-controller gate.
Settled: enforcement default OFF, cache eviction on commit, single identifier `@RequiresPermission`.

### RB-3 — Annotate + correct
Built: 31 controllers in five modules (systemsetup, finance, customer, networkdevice, network) annotated; per-role corrective key seed; investor controller explicitly deferred.
Settled: **OQ-T** — `FINANCE_OFFICER`/`FINM`/`FIN` -> `03`, `CUSTOMER_SERVICE` -> `02`; removed the code-less `role_assignable` row (eliminated a live investor/finance mis-map).

### RB-4 — Delegation and binding
Built: `RoleAssignableRepository` (queries `role_assignable` by `role_key`; resolves aliases), replaced rank `canManageRole` in `AuthService.register` and `SystemUserService.assertCanManage`; retired the legacy repo; `V2026100307` + ops preflight script.
Settled: **OQ-U** app-layer tenant scoping now, RLS later; **OQ-Q** assignable = MANAGEMENT + FINANCE_MANAGER; investor linkage deferred to RB-5.
Intended behaviour changes: COMPANY_ADMIN cannot assign INVESTOR (SYSADMIN-only); MANAGEMENT cannot manage staff.

### RB-5 — Network Partner surface
Built: `/agreements` + `/billing-snapshots` restricted to SYSADMIN; read DTOs replace entity serialization; `resolveInvestorId` fails closed (404, was 400); investor linkage (`investorId` on create/register DTOs, `users.investor_id`, SYSADMIN `PUT /api/system-users/{id}/investor`); `InvestorController` annotated and removed from the backlog.
Settled: **OQ-V1** (04 keeps `/routers` + full `/revenue`; agreements/snapshots SYSADMIN-only), **OQ-V2** (fees/payout visible), **OQ-V3** (keep management IP, defaulted), **OQ-V4** (DTO field + link endpoint), **OQ-V5** (drop legacy `ADMIN` from the investor matcher), **OQ-V6** (real key = `MENU-FINANCE-INVESTOR`; earlier `INVESTOR_PORTAL`/`nav-finance_investor` guesses were wrong and corrected).

### RB-5.1 — `/revenue` scope reset
Built: three-mode revenue scope (platform / company / investor); nullable `companyId`+`investorId` in the response; scoped posting + router-attribution queries; `SecurityConfig` matcher widened; `V2026100309`; frontend types/guard/labels.
Settled: company/platform **aggregate**; investor = **owned routers only**; roles **SYSADMIN + 01/02/03 + 04**; **OQ-X** keep the aggregated fee semantics; **OQ-Y** 01/02/03 in scope.

---

## 6. Decisive questions register

| ID | Question | Decision |
|---|---|---|
| OQ-M | Company admin tailors staff perms? | Yes — narrow-only (D-RB8) |
| OQ-N | Who holds `admin`/`01`? | 3 SYSADMIN (`apiuser`); 5 `01` = company admins; no quarantine |
| OQ-O | Finance Manager vs Officer | Same position -> both `03` |
| OQ-P | `/{roleCode}/users` empty | 200 + empty |
| OQ-Q | Assignable tenant roles | MANAGEMENT, FINANCE_MANAGER (+ CUSTOMER_SERVICE when coded) |
| OQ-R | Orphan tenant override rows | Inert; prune later (defaulted) |
| OQ-S | Tests uncommitted | Force-add; CI gate |
| OQ-T | Code-less finance/CS | Alias to 03/02 |
| OQ-U | RLS vs app-layer | App-layer now; RLS later |
| OQ-V1/V2 | Investor surface/fees | Routers + full revenue; fees visible |
| OQ-V3 | Mgmt IP/telemetry | Keep (defaulted) |
| OQ-V4 | Investor linkage | DTO field + SYSADMIN link endpoint |
| OQ-V5 | `ADMIN`-alias widening | Dropped from investor gate |
| OQ-V6 | Investor key | `MENU-FINANCE-INVESTOR` |
| OQ-W | ENFORCE order/allowlist | Still open |
| OQ-X | Aggregated fee semantics | Keep implemented |
| OQ-Y | 02/03 visibility | In scope |

---

## 7. Open questions for later review (design / performance / maintainability)

1. **OQ-W (blocking ENFORCE):** module order + allowlist; require `@PublicEndpoint` on every `permitAll` handler before a module enters `RBAC_ENFORCE_MODULES`.
2. **RB-3b deferred:** tenant narrowing layer — cache key must become tenant-aware; app-layer scoping until `app.tenant_id` binding (blueprint 5.4) exists. RLS on `tenant_role_permissions` is inert today.
3. **Two delegation vocabularies:** legacy `system_user_role_assignable` table still exists (unused by code); confirm drop in RB-6.
4. **Legacy `ROLE_ADMIN` alias widening:** `RoleKeys.authoritiesFor` grants `ROLE_ADMIN` to `01`, so any `hasRole('ADMIN')` gate that omits `01` newly admits COMPANY_ADMIN. Audit all such gates.
5. **RLS not enforced generally:** no `set_config('app.tenant_id'/'app.investor_id')`; `RlsEffectivenessVerifier` warns only. Tenancy isolation is application-layer today.
6. **`revenue_facts`/`revenue_router_daily` absent:** revenue is computed from `account_postings`; blueprint D-06 lowest-grain facts not built.
7. **`company_investors` absent:** investor<->company via `investor_agreements`.
8. **Test profile environmental failures:** ~10 `@SpringBootTest` context loads fail (no schema/secrets); no test boots the real context, which is how the `@Autowired` DI bug reached prod.
9. **RB-2.5 backlog:** ~24 out-of-scope controllers still unannotated (InvestorController now removed).
10. **Duplicate `/system/packages` menu route** and route-canonicalisation edge cases.
11. **Watch N+1** on router-attribution joins (revenue summary is now a single scoped query).
12. **Frontend `billingDetailsVisible` is SYSADMIN-only**, but 01/02/03 now see revenue — confirm nav/labels for those roles.
13. **Investor linkage validation** accepts any investor in `investor_agreements` OR `router_ownership_history`; confirm the canonical source.

---

## 8. Regression analysis

### 8.1 Blast radius by area
- Authentication/delegation: `AuthService.register` matrix-gated; constructor gained repositories; tests updated.
- User management: `SystemUserService` delegation/patch/assign/delete via matrix; investor linkage added; `SecurityUtils.canManageRole` removed.
- Menu/catalog: `RoleMenuService` replace-set semantics + raw/alias resolution; `RoleService` scoped; `MenuItem.permissionKey`.
- Enforcement: new interceptor runs on every request but is OFF by default — zero runtime effect until flipped.
- Security config: investor matcher changed twice — `SYSADMIN,ADMIN,04` -> `SYSADMIN,04` (OQ-V5) -> `SYSADMIN,01,02,03,04` (RB-5.1).
- Investor: revenue scope, DTOs, linkage, keys.
- Frontend: fail-closed nav, role mapping, investor page guard/types.

### 8.2 Behaviour changes to be aware of
- COMPANY_ADMIN cannot assign/link INVESTOR (SYSADMIN-only).
- MANAGEMENT cannot manage staff (endpoint writes already excluded it).
- Investor endpoints reachable by 01/02/03 for `/revenue` only; `/agreements`+`/billing-snapshots` SYSADMIN-only.
- SYSADMIN still cannot manage another SYSADMIN.
- `/revenue` for company/platform reports aggregated investor fees (per OQ-X).

### 8.3 Verification actually run
- Backend focused RBAC suite: 71/71 (incl. `InvestorControllerScopeTest` 8/8, `RoleAssignableRepositoryTest`, `SystemUserServiceTest` 15, ArchUnit gate).
- Clean `test-compile`.
- Frontend: `pnpm typecheck` clean, `pnpm lint` 0 errors (3 pre-existing warnings), `pnpm test` 258/258.
- Migrations not applied (test profile disables Flyway); no live-Postgres verification beyond a scratch replay of the seed pattern.

### 8.4 Known gaps / residual risk
- ENFORCE not flipped; no SHADOW soak yet; the true gate is unexercised in production.
- Migrations `V2026100302-0309` unapplied until deploy.
- `rbac-gate` runs focused tests only; the full suite is red on environmental context-load tests.
- Permission keys are string-typed; a typo is caught only at startup by `PermissionKeyStartupValidator`.

---

## 9. RB-6 (pending) and the `.gitignore` constraint

Per instruction, RB-6 must **not modify `.gitignore`**; only relevant **test files and migrations are force-added** (`git add -f`). Migrations `V2026100305-0309` and RBAC tests are already tracked; `SecurityUtilsRoleHierarchyTest.java` is force-added in RB-6.

RB-6 remaining:
1. **ENFORCE rollout** (OQ-W): annotate public endpoints, flip modules one at a time, soak SHADOW.
2. **Immutability guard shipped**; keep it blocking.
3. **Cleanup:** remove unused `security/PermissionKey` annotation (done in RB-6), retire `RoleCodes` alpha-alias gating toward `Roles`/`role_key`, decide on the legacy `system_user_role_assignable` table, make the ArchUnit gate fully blocking (blocked by backlog).
4. **Context-load test repair** (environmental).
5. **RB-3b** after the soak.

---

## 10. Appendix — commit and file inventory

Backend commits (newest first): `82c1c29` (RB-5+5.1), `3f66bb8` (RB-4), `efdb6f9`/`79b7099`/`e3dbd21`/`78cfc55`/`03e909d`/`ef2aab6`/`e306c02`/`8c36c1d` (RB-3), `2eadd49` (CI gates), `623b0c1` (RB-1/2), `dca0c71` (framework), `0ea069a` (interceptor wiring), `2ac2c26` (cache), `c090aa4` (ArchUnit), `f64b2a3` (catalog seed), `e0e5b88` (RoleKeys), `86a2560` (filter), `e49eea7` (RB-0 registry). Merge/recovery: `7073a52`, `af1fb55` (restore `V2026092904/3004/3005`), `9f2608c`/`db408aa` (Brian).

Key backend files: `security/Roles`, `security/RoleKeysStartupValidator`, `security/permission/*` (8 classes), `systemsetup/RoleCodes`, `systemsetup/RoleKeys`, `systemsetup/repository/RoleAssignableRepository`, `systemsetup/service/{RoleService,RoleMenuService,SystemUserService}`, `platform/tenancy/*`, `domain/investor/{controller,service,dto}`, `config/SecurityConfig`, `config/RbacWebMvcConfigurer`.

Tracked RBAC tests (13): `RoleKeysRegistryTest`, `RoleKeysStartupValidatorTest`, `PermissionServiceTest`, `PermissionRequestInterceptorTest`, `RbacCacheEvictorTest`, `RbacPropertiesTest`, `UngatedControllerArchTest`, `RoleMenuServiceReplaceSetTest`, `RoleMenuServiceRoleResolutionTest`, `RoleServiceScopeTest`, `SystemUserServiceTest`, `RoleAssignableRepositoryTest`, `InvestorControllerScopeTest`.

Frontend: `actions/investor.ts`, `actions/roles.ts`, `lib/types/{roles,investor}.ts`, `lib/data/nav.ts`, `app/(dashboard)/finance/investor/page.tsx`, `app/(dashboard)/system/access/*`, `config/nav-*.ts`, `__tests__/actions/investor.test.ts`.

---

## 11. One-line verdict

RBAC is now **founded, enforcement-ready, and fail-closed by default**, with the coarse gates retained as a safety net; the remaining risk is concentrated in the **not-yet-flipped ENFORCE soak, the unapplied migrations, and the unbound RLS/tenant binding** — all explicitly tracked above.
