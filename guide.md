# Contract-Driven Backend Architecture Guide

## 1. Overview

### What is the Contract-Driven Backend Architecture?

The contract-driven backend architecture is a development approach that ensures backend changes never break frontend functionality. It uses automated contracts (Pact) and live smoke tests (Karate) to verify that the API behaves as expected from the consumer's perspective.

### Why Was It Implemented?

Backend changes frequently break frontend integrations when:
- Response structures change without notice
- Authentication requirements are added/removed
- Field names or types are modified
- New endpoints are added without proper security configuration

This architecture prevents these issues by:
1. **Enforcing security documentation** - All endpoints must be documented in `auth-matrix.csv`
2. **Verifying contracts** - Pact ensures backend satisfies frontend expectations
3. **Running live smoke tests** - Karate validates real HTTP behavior against a running server

### Key Components and Their Roles

| Component | Role |
|-----------|------|
| `auth-matrix.csv` | Authoritative source for endpoint authentication requirements |
| `SecurityConfigTest.java` | Enforces that all endpoints are documented in the auth matrix |
| `PactProviderVerificationTest.java` | Verifies backend satisfies frontend contracts from Pact Broker |
| `ContractTestRunner.java` | Runs Karate feature files as live smoke tests |
| `contract-gate.yml` | CI workflow that runs Pact verification on PR/push |
| `deploy-gate.yml` | CI workflow that checks `can-i-deploy` before deployment |
| `post-deploy-smoke.yml` | CI workflow that runs Karate smoke after staging deploy |

### Data Flow Diagram

```
Frontend (Consumer)                    Backend (Provider)
       |                                     |
       |-- Publishes Pact Contract --------->|--> Pact Broker
       |                                     |
       |                                     |-- CI: contract-gate.yml
       |                                     |   └--> Downloads contract
       |                                     |   └--> PactProviderVerificationTest
       |                                     |       └--> Seeds test data (@State)
       |                                     |       └--> Verifies response matches contract
       |                                     |
       |                                     |-- CI: post-deploy-smoke.yml
       |                                     |   └--> Starts backend
       |                                     |   └--> ContractTestRunner (Karate)
       |                                     |       └--> Calls live endpoints
       |                                     |       └--> Validates responses
       |                                     |
       |<-- Receives consistent responses ----|
```

---

## 2. Quick Start

### Prerequisites

- Java 17 or higher
- Maven 3.8+ (or use included `./mvnw`)
- Docker (for running databases locally)
- Git

### How to Build the Project

```bash
./mvnw clean install
```

### How to Run All Tests

```bash
./mvnw test
```

This runs:
- Unit tests
- `SecurityConfigTest` (validates auth-matrix.csv)
- `PactProviderVerificationTest` (if Pact Broker is configured)
- `ContractTestRunner` (Karate tests, requires running server)

### How to Verify the Setup is Working

1. Run `SecurityConfigTest`:
   ```bash
   ./mvnw test -Dtest=SecurityConfigTest
   ```

2. If you see `Undocumented /api/** endpoints detected`, update `src/test/resources/auth-matrix.csv`

3. Start the server and run Karate smoke tests:
   ```bash
   # Terminal 1: Start server
   ./mvnw spring-boot:run
   
   # Terminal 2: Run Karate tests
   ./mvnw test -Dtest=ContractTestRunner -DbaseUrl=http://localhost:8381
   ```

---

## 3. Key Components Explained

### 3.1 Public Hotspot Endpoint

**File:** `HotspotPublicController.java`

**Purpose:** Serves public hotspot package information without authentication.

**Endpoint:** `GET /api/v1/hotspot/packages`

**Response Format:**
```json
{
  "status": 200,
  "success": true,
  "message": "Packages retrieved successfully",
  "data": [
    {
      "id": 1,
      "name": "Basic Plan",
      "price": 500.00,
      "durationDays": 30
    }
  ],
  "timestamp": "2026-01-15T10:30:00Z"
}
```

**How to Test:**
```bash
curl -i http://localhost:8381/api/v1/hotspot/packages
```

### 3.2 Security Matrix (`auth-matrix.csv`)

**File:** `src/test/resources/auth-matrix.csv`

**What it is:** The authoritative source for endpoint authentication requirements.

**Format:**
```csv
PATH_PREFIX,HTTP_METHOD,AUTH_LEVEL
/api/v1/hotspot/packages,GET,PERMIT_ALL
/api/v1/admin/**,*,AUTHENTICATED
```

**AUTH_LEVEL values:**
- `PERMIT_ALL` - No authentication required
- `IP_FILTERED` - Requires IP-based filtering
- `RADIUS_AUTH` - Requires RADIUS authentication
- `AUTHENTICATED` - Requires JWT authentication

**How it's enforced:** `SecurityConfigTest.java` reflectively walks all `@RequestMapping` paths and cross-checks against this CSV.

**Developer workflow:** When adding a new endpoint, update `auth-matrix.csv` in the same PR.

### 3.3 Security Config Test (`SecurityConfigTest.java`)

**What it does:** Reflectively walks all `@RequestMapping` paths and cross-checks against `auth-matrix.csv`.

**When it fails:** If a new endpoint is added without updating the CSV.

**How to run:**
```bash
./mvnw test -Dtest=SecurityConfigTest
```

**Error message example:**
```
Undocumented /api/v1/... endpoints detected. Update src/test/resources/auth-matrix.csv
```

### 3.4 Pact Contract Verification (`PactProviderVerificationTest.java`)

**What it does:** Verifies the backend satisfies contracts published by the frontend.

**Requires:** Pact Broker URL and token (environment variables).

**How to run:**
```bash
export PACT_BROKER_BASE_URL=https://your-pact-broker.com
export PACT_BROKER_TOKEN=your-token
./mvnw test -Dtest=PactProviderVerificationTest
```

**State handlers:** `@State` methods seed test data for contract verification.

**Example state handler:**
```java
@State("packages exist")
public void packagesExist() {
    // Seed test data
    NetPackage pkg = new NetPackage();
    pkg.setName("Test Package");
    netPackageRepository.save(pkg);
}
```

**Note:** Requires `PACT_BROKER_BASE_URL` environment variable to be set.

### 3.5 Karate Smoke Tests (`ContractTestRunner.java`)

**What it does:** Live HTTP tests against a running server.

**Feature files:** `src/test/resources/features/**/*.feature`

**How to run:**
```bash
./mvnw test -Dtest=ContractTestRunner -DbaseUrl=http://localhost:8381
```

**Configuration:** `karate-config.js` reads `baseUrl` and `authToken` from system properties.

**Example feature file:**
```gherkin
Feature: Hotspot API

  Scenario: Get packages
    Given url baseUrl + '/api/v1/hotspot/packages'
    When method GET
    Then status 200
    And match response.success == true
    And match response.data != null
```

**Note:** Requires a running server (not just unit tests).

### 3.6 CI Workflows

#### `contract-gate.yml`
- Runs Pact verification on PR/push to main
- Fails if contracts are not satisfied
- Uses `PACT_BROKER_BASE_URL` and `PACT_BROKER_TOKEN` secrets

#### `deploy-gate.yml`
- Runs `can-i-deploy` before deployment
- Checks if all contracts are verified before allowing deploy

#### `post-deploy-smoke.yml`
- Runs Karate smoke after staging deploy
- Validates the deployed service is working correctly

---

## 4. Developer Workflows

### 4.1 Creating or Modifying an Endpoint

1. Create/modify the controller method
2. Update `src/test/resources/auth-matrix.csv` with the new path and auth level
3. Use `ResponseFactory` for consistent response envelope:
   ```java
   return ResponseEntity.ok(ResponseFactory.success("Message", data));
   ```
4. Run `./mvnw test` to verify `SecurityConfigTest` passes
5. Run `HotspotPublicControllerTest` (or equivalent) to verify response envelope

### 4.2 Verifying Against Frontend Contracts (Pact)

1. Ensure Pact Broker is accessible
2. Set environment variables:
   ```bash
   export PACT_BROKER_BASE_URL=https://your-proker.com
   export PACT_BROKER_TOKEN=your-token
   ```
3. Run:
   ```bash
   ./mvnw test -Dtest=PactProviderVerificationTest
   ```
4. Interpret failures: `BodyMismatchException` means DTO field mismatch

### 4.3 Running Live Smoke Tests (Karate)

1. Start the server:
   ```bash
   ./mvnw spring-boot:run
   ```
2. Run:
   ```bash
   ./mvnw test -Dtest=ContractTestRunner -Dkarate.env=dev -DbaseUrl=http://localhost:8381
   ```
3. Check results: Karate will output pass/fail for each feature

---

## 5. Tester/Reviewer Guide

### 5.1 Verifying Security

- Run `SecurityConfigTest` to ensure all endpoints are documented
- Check `auth-matrix.csv` for correct auth levels
- Verify `SecurityConfig.java` has the expected rules

### 5.2 Verifying Contracts

- Run Pact verification:
  ```bash
  ./mvnw test -Dtest=PactProviderVerificationTest
  ```
- Run Karate smoke:
  ```bash
  ./mvnw test -Dtest=ContractTestRunner
  ```
- Check CI logs for contract gate results

### 5.3 Verifying Response Envelope

All endpoints should return `ApiResponse<T>` with fields: `status`, `success`, `message`, `data`, `timestamp`.

Check controller tests for assertions:
```java
jsonPath("$.status").value(200)
jsonPath("$.success").value(true)
jsonPath("$.data").exists()
```

---

## 6. Configuration Reference

### 6.1 Application Profiles

| Profile | Database | Flyway | ddl-auto | Purpose |
|---------|----------|--------|----------|---------|
| `test` | H2 in-memory | Disabled | `none` | Unit tests |
| `pact` | H2 in-memory | Disabled | `create` | Pact contract verification |
| `dev` | Configurable | Enabled | `update` | Local development |
| `uat` | PostgreSQL | Enabled | `update` | UAT environment |
| `prod` | PostgreSQL | Enabled | `update` | Production environment |

**Profile activation:**
```bash
./mvnw spring-boot:run -Dspring.profiles.active=dev
```

### 6.2 Environment Variables

#### Test Environment (application-test.yml)

These variables have defaults in `application-test.yml` and are used for local testing:

| Variable | Default Value |
|----------|---------------|
| `encryption.secret-key` | `test-encryption-secret-16-chars` |
| `jwt.secret` | `test-jwt-secret-must-be-at-least-32-characters-long-for-hs256` |
| `mpesa.consumer-key` | `test-consumer-key` |
| `mpesa.consumer-secret` | `test-consumer-secret` |
| `mpesa.shortcode` | `"174379"` |
| `mpesa.passkey` | `test-passkey` |
| `mpesa.callback-auth-token` | `test-callback-token` |
| `mikrotik.encryption.key` | `test-mikrotik-encryption-key` |
| `radius.coa.default-secret` | `test-radius-coa-secret` |
| `wireguard.server.public-key` | `test-wireguard-server-public-key` |

#### Dev Environment (application-dev.yml + application.yml)

| Variable | Required | Default | Notes |
|----------|----------|---------|-------|
| `SPRING_DATASOURCE_URL` | Optional | H2 in-memory | Override for external DB |
| `DB_USERNAME` | Optional | - | |
| `DB_PASSWORD` | Optional | - | |
| `MPESA_CALLBACK_AUTH_TOKEN` | Optional | - | |
| `RADIUS_COA_DEFAULT_SECRET` | Optional | `devTestingSecret123` | |
| `RADIUS_COA_ENABLED` | Optional | `true` | |
| `RADIUS_COA_PORT` | Optional | `3799` | |
| `jwt.secret` | Set | `DevOnlyMockKeyForLocalUnitTestsOnlyDoNotUseInProd123456789=` | Dev only! |
| `wireguard.mock` | Set | `true` | |

#### UAT Environment (application-uat.yml + application.yml)

| Variable | Required | Default | Notes |
|----------|----------|---------|-------|
| `DB_USERNAME` | **Yes** | Error if missing | |
| `DB_PASSWORD` | **Yes** | Error if missing | |
| `SPRING_DATASOURCE_URL` | Optional | `jdbc:postgresql://uat-db:5432/ibs_uat` | |
| `RADIUS_COA_DEFAULT_SECRET` | Optional | `testing123` | Weak default - should be changed |
| `CORS_ALLOWED_ORIGINS` | Optional | `*` | |

#### Prod Environment (application-prod.yml + application.yml)

| Variable | Required | Default | Notes |
|----------|----------|---------|-------|
| `DB_USERNAME` | **Yes** | Error if missing | |
| `DB_PASSWORD` | **Yes** | Error if missing | |
| `SPRING_DATASOURCE_URL` | Optional | `jdbc:postgresql://ibs-postgres:5432/ibsdb` | |
| `RADIUS_COA_DEFAULT_SECRET` | **Yes** | Error if missing | No default! |
| `CORS_ALLOWED_ORIGINS` | Optional | `*` | Configure for your domain |
| `WIREGUARD_MOCK` | Optional | `false` | |
| `WIREGUARD_CONFIG_PATH` | Optional | `/etc/wireguard/wg0.conf` | **Bug**: billing uses same path |
| `WIREGUARD_TUNNEL_BASE_IP` | Optional | `10.8.0.0/16` | |
| `WIREGUARD_TUNNEL_START_INDEX` | Optional | `4` | |

**Known Issue:** `application-prod.yml` has `wireguard.config.path` and `wireguard.billing.config.path` both defaulting to `/etc/wireguard/wg0.conf`. Billing should use `wg-billing.conf`.

#### Contract Testing (Pact)

| Variable | Required | Notes |
|----------|----------|-------|
| `PACT_BROKER_BASE_URL` | **Yes** | Set in CI secrets |
| `PACT_BROKER_TOKEN` | **Yes** | Set in CI secrets |

#### Karate Testing

| Variable | Required | Default | Notes |
|----------|----------|---------|-------|
| `karate.env` | Optional | `dev` | Values: `dev`, `staging`, `production` |
| `baseUrl` | Optional | `http://localhost:8381` | Base URL for Karate tests |

#### Quick Reference Table

| Variable | Test | Dev | UAT | Prod | Required In |
|----------|------|-----|-----|------|-------------|
| `DB_USERNAME` | - | Opt | **Req** | **Req** | UAT, Prod |
| `DB_PASSWORD` | - | Opt | **Req** | **Req** | UAT, Prod |
| `SPRING_DATASOURCE_URL` | - | Opt | Opt | Opt | - |
| `MPESA_CALLBACK_AUTH_TOKEN` | - | Opt | Opt | Opt | - |
| `RADIUS_COA_DEFAULT_SECRET` | Test default | Opt | Opt | **Req** | Prod |
| `RADIUS_COA_ENABLED` | - | Opt | Opt | Opt | - |
| `RADIUS_COA_PORT` | - | Opt | Opt | Opt | - |
| `WIREGUARD_MOCK` | - | `true` | - | Opt | - |
| `PACT_BROKER_BASE_URL` | - | - | - | - | Pact tests |
| `PACT_BROKER_TOKEN` | - | - | - | - | Pact tests |

### How to Set Environment Variables

#### Local Development (IntelliJ IDEA)

1. Open Run Configuration
2. Go to "Environment variables"
3. Add: `DB_USERNAME=myuser;DB_PASSWORD=mypass`

#### Local Development (Terminal)

```bash
export DB_USERNAME=myuser
export DB_PASSWORD=mypass
./mvnw spring-boot:run
```

#### GitHub Actions (CI/CD)

Set in repository secrets:
1. Go to Settings → Secrets and variables → Actions
2. Add secret: `DB_PASSWORD`
3. Reference in workflow: `${{ secrets.DB_PASSWORD }}`

#### Docker Compose

```yaml
environment:
  - DB_USERNAME=${DB_USERNAME}
  - DB_PASSWORD=${DB_PASSWORD}
```

### 6.3 Key Files

| File | Purpose |
|------|---------|
| `src/test/resources/auth-matrix.csv` | Authoritative auth configuration |
| `src/test/resources/application-test.yml` | Test profile configuration |
| `src/test/resources/application-pact.yml` | Pact profile configuration (ddl-auto: create) |
| `src/test/resources/karate-config.js` | Karate configuration |
| `src/test/resources/features/**/*.feature` | Karate feature files |
| `.github/workflows/contract-gate.yml` | CI contract verification |
| `.github/workflows/deploy-gate.yml` | CI deployment gate |
| `.github/workflows/post-deploy-smoke.yml` | CI post-deploy smoke tests |

---

## 7. Troubleshooting

### 7.1 SecurityConfigTest Fails

**Error:** `Undocumented /api/** endpoints detected`

**Fix:** Add the new endpoint to `auth-matrix.csv`:
```csv
/api/v1/your-new-endpoint,GET,PERMIT_ALL
```

### 7.2 Pact Verification Fails

**Error:** `BodyMismatchException`

**Cause:** DTO field mismatch between backend response and frontend contract

**Fix:** Update DTO or service layer to match contract

**Debug steps:**
1. Check the Pact Broker for the expected contract
2. Compare with actual response from your endpoint
3. Update your DTO/response to match

### 7.3 Karate Tests Fail

**Error:** Connection refused

**Cause:** Server is not running

**Fix:** Ensure server is running and `baseUrl` is correct:
```bash
./mvnw spring-boot:run
./mvnw test -Dtest=ContractTestRunner -DbaseUrl=http://localhost:8381
```

### 7.4 H2 Database Errors in Pact Tests

**Error:** Table not found

**Cause:** Schema not created properly

**Fix:** Check `application-pact.yml` has `ddl-auto: create`:
```yaml
spring:
  jpa:
    hibernate:
      ddl-auto: create
```

### 7.5 WireGuard Config Path Inconsistency

**Issue:** `application-prod.yml` has `wireguard.config.path` and `wireguard.billing.config.path` both defaulting to `/etc/wireguard/wg0.conf`

**Impact:** Billing WireGuard operations may use the wrong config file

**Workaround:** Explicitly set `wireguard.billing.config.path` in `application-prod.yml`:
```yaml
wireguard:
  billing:
    config:
      path: /etc/wireguard/wg-billing.conf
```

---

## 8. Advanced Topics

### 8.1 Adding New Karate Features

1. Create feature file in `src/test/resources/features/`:
   ```gherkin
   Feature: Your Feature Name
   
     Background:
       * url baseUrl
   
     Scenario: Your test scenario
       Given path '/api/v1/your-endpoint'
       When method GET
       Then status 200
   ```

2. Use `karate-config.js` variables: `baseUrl`, `authToken`

3. Run with:
   ```bash
   ./mvnw test -Dtest=ContractTestRunner
   ```

### 8.2 Extending Pact State Handlers

1. Add `@State` method to `PactProviderVerificationTest`:
   ```java
   @State("your state description")
   public void yourStateHandler() {
       // Seed test data
   }
   ```

2. Seed test data in the state handler

3. Ensure H2 schema is created (via `application-pact.yml`)

### 8.3 Customizing CI Workflows

Edit the workflow files:
- `.github/workflows/contract-gate.yml` - Pact verification on PR/push
- `.github/workflows/deploy-gate.yml` - Deployment gate with `can-i-deploy`
- `.github/workflows/post-deploy-smoke.yml` - Post-deploy Karate smoke tests

**Example: Adding a new environment to contract-gate.yml**
```yaml
strategy:
  matrix:
    environment: [staging, production]
```

---

## Validation Checklist

- [ ] Guide is readable by a new developer joining the project
- [ ] All code examples are correct and tested
- [ ] All file paths are correct
- [ ] All command examples work as expected
- [ ] No sensitive information (tokens, passwords) in the guide

---

## Summary

This contract-driven backend architecture ensures:
1. **Security compliance** - All endpoints are documented and verified
2. **Contract satisfaction** - Frontend contracts are automatically verified
3. **Live validation** - Smoke tests validate real HTTP behavior
4. **CI integration** - Automated gates prevent broken deployments

By following the workflows in this guide, you can confidently make changes to the backend knowing that contract violations will be caught before they reach production.
