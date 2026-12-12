To permanently eliminate the disparity between your Next.js frontend team and your Java Spring Boot backend team—and to prevent breaking bugs like `401 Unauthorized` or CORS rejections on public pages—we must establish a **Contract-Driven Engineering Protocol**.

When an unauthenticated captive portal user lands on the hotspot login page, they do not have a JWT. If the backend requires a Bearer token for `GET /api/v1/system/packages`, the entire hotspot onboarding funnel collapses.

Below are the complete, actionable directives for both teams, complete with production-ready code, contract tests, security configurations, and CI/CD automation.

---

When you build an end-to-end, trackable feature like **MikroTik Router Provisioning** across a decoupled architecture (Next.js 16 Frontend + Spring Boot 3.5 Backend + Network Hardware), you do not write frontend code and backend code in isolation and "hope it connects."

You follow a strict **6-Stage Contract-Driven Workflow**. This makes the entire lifecycle from UI click to router packet delivery deterministic, type-safe, and verifiable at every boundary.

```text
  1. CONTRACT DEFINITION         2. FRONTEND (Next.js 16)         3. BACKEND (Spring Boot)
  ┌────────────────────────┐     ┌───────────────────────┐        ┌───────────────────────┐
  │ DTO & Pact Contract    ├────►│ Multi-Step Wizard     ├───────►│ @PreAuthorize REST   │
  │ (Expected JSON Schema) │     │ Server Action Layer   │        │ DTO Bean Validation   │
  └────────────────────────┘     └───────────────────────┘        └───────────┬───────────┘
                                                                              │
  6. CI/CD VERIFICATION          5. REAL-TIME TRACKING            4. HARDWARE ORCHESTRATION
  ┌────────────────────────┐     ┌───────────────────────┐        ┌───────────▼───────────┐
  │ Pact Provider Verifier │◄────┤ SSE Live Telemetry    │◄───────┤ WireGuard ZTP / Socket│
  │ Karate Production Smoke│     │ Audit Log Traceability│        │ FreeRADIUS / RouterOS │
  └────────────────────────┘     └───────────────────────┘        └───────────────────────┘
```

Here is exactly how this workflow operates step-by-step for the **MikroTik Provisioning Feature**:

---

### Stage 1: Contract-First Definition (The API Agreement)

Before writing UI or Java logic, the frontend and backend leads define the payload contract for provisioning.

*   **Endpoint:** `POST /api/v1/network/routers/onboard-vpn`
*   **Request Schema (`OnboardRouterVpnRequest`):**
    ```json
    {
      "deviceName": "RTR-BDK-MSA-007",
      "stationId": "123e4567-e89b-12d3-a456-426614174000",
      "ipAddress": "192.168.88.1",
      "apiPort": 8728,
      "username": "admin",
      "password": "SecureRouterPassword123!",
      "enablePppoe": true,
      "enableHotspot": true,
      "wireguardPublicKey": "mIKROtikPubliCKeyBase64Encoded44CharsLength="
    }
    ```
*   **Response Schema (`ApiResponse<OnboardRouterVpnResponse>`):**
    ```json
    {
      "status": 200,
      "success": true,
      "message": "Router onboarded and AAA service plane provisioned successfully",
      "data": {
        "routerId": 50,
        "routerCode": "RTR-BDK-MSA-007",
        "tunnelIp": "10.8.0.45",
        "wireguardStatus": "CONFIGURED",
        "aaaStatus": "PROVISIONED",
        "ztpScript": "/interface wireguard peers add interface=wg-billing public-key=\"...\" allowed-address=10.8.0.1/32..."
      },
      "timestamp": "2026-08-26T09:15:00"
    }
    ```

---

### Stage 2: Frontend Implementation (Next.js 16 App Router)

The frontend builds the user journey using Server Components, Server Actions, and client-side form state.

#### 1. The Server Action (`actions/network.ts`)
All API calls pass through server actions so no raw credentials or tokens touch the browser.

```typescript
// actions/network.ts
"use server";

import { revalidatePath, revalidateTag } from "next/cache";
import { getAuthHeaders } from "@/lib/auth";

export async function onboardMikrotikAction(payload: OnboardRouterVpnRequest) {
  const headers = await getAuthHeaders(); // Injects Authorization: Bearer <JWT>
  
  const response = await fetch(`${process.env.BASE_API_URL}/network/routers/onboard-vpn`, {
    method: "POST",
    headers: {
      ...headers,
      "Content-Type": "application/json",
    },
    body: JSON.stringify(payload),
  });

  const data = await response.json();

  if (!response.ok || !data.success) {
    return { success: false, message: data.message || "Failed to provision MikroTik router" };
  }

  // Purge stale cache so the router inventory immediately shows the new router
  revalidatePath("/network/routers");
  revalidateTag("network:routers");

  return { success: true, data: data.data };
}
```

#### 2. The Multi-Step Wizard Component (`_components/RouterOnboardingWizard.tsx`)
*   **Step 1:** Connection parameters (IP, Port 8728, credentials).
*   **Step 2:** Test Connectivity (`POST /network/routers/validate-connectivity`).
*   **Step 3:** Network Assignment (Company $\rightarrow$ Region $\rightarrow$ Location $\rightarrow$ Station).
*   **Step 4:** Service Plane selection (Toggle PPPoE / Hotspot NAS).
*   **Step 5:** Submit $\rightarrow$ Displays the generated ZTP script and active status badge.

---

### Stage 3: Backend Controller & Security Gate (Spring Boot)

The Spring Boot backend receives the request, enforces permissions, validates inputs, and initializes an audit trace.

```java
// network/infrastructure/controller/RouterOnboardingController.java
@RestController
@RequestMapping("/api/v1/network/routers")
@RequiredArgsConstructor
@Tag(name = "Network Routers", description = "MikroTik Provisioning APIs")
public class RouterOnboardingController {

    private final ServicePlaneOrchestrator servicePlaneOrchestrator;
    private final AuditLogService auditLogService;

    @PostMapping("/onboard-vpn")
    @PreAuthorize("hasAnyRole('SYSADMIN', 'ADMIN', '01')")
    public ResponseEntity<ApiResponse<OnboardRouterVpnResponse>> onboardRouterVpn(
            @Valid @RequestBody OnboardRouterVpnRequest request,
            @AuthenticationPrincipal UserPrincipal principal) {

        // 1. Audit initiation
        auditLogService.log(
            principal.getUsername(), 
            "NETWORK", 
            "ROUTER_PROVISION", 
            "Starting provisioning for router: " + request.getDeviceName()
        );

        // 2. Execute orchestration
        OnboardRouterVpnResponse response = servicePlaneOrchestrator.onboardAndProvisionRouter(request, principal);

        return ResponseEntity.ok(ApiResponse.success(
            "Router onboarded and AAA service plane provisioned successfully", 
            response
        ));
    }
}
```

---

### Stage 4: Hardware Orchestration & ZTP Execution

`ServicePlaneOrchestrator` executes the atomic steps required to bring the hardware into the management fabric:

```text
                      SERVICE PLANE ORCHESTRATOR
                                   │
      ┌────────────────────────────┼────────────────────────────┐
      │ (Step 1)                   │ (Step 2)                   │ (Step 3)
      ▼                            ▼                            ▼
TunnelIpAllocator           WireGuardService            MikrotikClientManager
- Assigns 10.8.0.45/16      - Adds peer to wg-billing   - Connects TCP 8728 Socket
- Persists to DB            - Regex-validates PubKey    - Executes RouterOS API
```

#### The Execution Logic (`ServicePlaneOrchestrator.java`):

```java
@Service
@RequiredArgsConstructor
@Slf4j
public class ServicePlaneOrchestrator {

    private final TunnelIpAllocator tunnelIpAllocator;
    private final WireGuardService wireGuardService;
    private final MikrotikClientManager mikrotikManager;
    private final NetworkRouterRepository routerRepository;

    @Transactional
    public OnboardRouterVpnResponse onboardAndProvisionRouter(OnboardRouterVpnRequest req, UserPrincipal user) {
        // 1. Allocate WireGuard Management IP from sequence (10.8.0.0/16)
        String assignedVpnIp = tunnelIpAllocator.assignNextTunnelIp();

        // 2. Register WireGuard Peer on Server Host
        wireGuardService.addPeer(req.getWireguardPublicKey(), assignedVpnIp);

        // 3. Persist Router in Database
        NetworkRouter router = NetworkRouter.builder()
                .name(req.getDeviceName())
                .ipAddress(req.getIpAddress())
                .vpnIp(assignedVpnIp)
                .wireguardPublicKey(req.getWireguardPublicKey())
                .stationId(req.getStationId())
                .companyId(user.getCompanyScope())
                .status("PROVISIONING")
                .build();
        routerRepository.save(router);

        // 4. Open thread-safe AutoCloseable socket to MikroTik RouterOS API (Port 8728)
        try (MikrotikConnection conn = mikrotikManager.connect(req.getIpAddress(), req.getApiPort(), req.getUsername(), req.getPassword())) {
            
            // Configure RADIUS Client on MikroTik (Pointing to FreeRADIUS on VPN Gateway)
            conn.execute("/radius/add", 
                "=service=" + (req.isEnableHotspot() ? "hotspot," : "") + (req.isEnablePppoe() ? "ppp" : ""),
                "=address=10.8.0.1",
                "=secret=" + System.getenv("RADIUS_CLIENT_SECRET"),
                "=timeout=3000ms"
            );

            // Enable RADIUS on PPPoE Server
            if (req.isEnablePppoe()) {
                conn.execute("/ppp/aaa/set", "=use-radius=yes", "=accounting=yes", "=interim-update=5m");
            }

            // Enable RADIUS on Hotspot Server
            if (req.isEnableHotspot()) {
                conn.execute("/ip/hotspot/profile/set", "=.id=default", "=use-radius=yes");
            }
            
            router.setStatus("ACTIVE");
            routerRepository.save(router);
        } catch (Exception e) {
            log.error("Failed to provision AAA on MikroTik: {}", e.getMessage());
            router.setStatus("PROVISION_FAILED");
            routerRepository.save(router);
            throw new ApiException("Hardware AAA provisioning failed: " + e.getMessage());
        }

        // 5. Generate Zero-Touch Provisioning (ZTP) CLI Script for Admin fallback
        String ztpScript = wireGuardService.generateZtpScript(req.getDeviceName(), assignedVpnIp);

        return new OnboardRouterVpnResponse(router.getId(), router.getName(), assignedVpnIp, "CONFIGURED", "PROVISIONED", ztpScript);
    }
}
```

---

### Stage 5: Real-Time Tracking & Telemetry (The Feedback Loop)

Once provisioned, how does the frontend dashboard know the router is actually alive without polling the API repeatedly?

```text
MikroTik Router ──(SNMP / RouterOS API 30s)──► Spring Boot TelemetryWorker
                                                       │
                                                       ▼ (Broadcast)
Next.js UI ◄──(SSE: /api/v1/network/monitoring/live)──┘
```

1. **Backend Telemetry Worker (`RouterTelemetryWorker.java`):** Polls the router via VPN IP (`10.8.0.45`), reads CPU, memory, and active sessions, then publishes a `RouterTelemetryEvent`.
2. **Next.js SSE Route (`app/api/monitoring/router/[id]/live/route.ts`):** Proxies the Server-Sent Event (SSE) stream to the client.
3. **Frontend Dashboard Component (`RouterLiveMonitor.tsx`):** Listens via standard `EventSource`:
   ```typescript
   useEffect(() => {
     const sse = new EventSource(`/api/monitoring/router/${routerId}/live`);
     sse.onmessage = (event) => {
       const telemetry = JSON.parse(event.data);
       setCpuUsage(telemetry.cpuUsage);
       setActiveSessions(telemetry.activeSessions);
       setStatus(telemetry.isOnline ? "ONLINE" : "OFFLINE");
     };
     return () => sse.close();
   }, [routerId]);
   ```

---

### Stage 6: Automated Contract Verification (Pact + Karate in CI/CD)

To guarantee this provisioning feature never breaks during future development:

#### A. Frontend writes a Consumer Pact (`routerOnboard.spec.ts`)
```typescript
it("validates router provisioning contract", async () => {
  provider
    .uponReceiving("a valid router onboarding request")
    .withRequest({
      method: "POST",
      path: "/api/v1/network/routers/onboard-vpn",
      body: MatchersV3.like({
        deviceName: "RTR-BDK-MSA-007",
        ipAddress: "192.168.88.1",
        wireguardPublicKey: "mIKROtikPubliCKeyBase64Encoded44CharsLength=",
      }),
    })
    .willRespondWith({
      status: 200,
      body: {
        status: 200,
        success: true,
        data: {
          routerId: MatchersV3.integer(50),
          tunnelIp: MatchersV3.regex("^10\\.8\\.\\d+\\.\\d+$", "10.8.0.45"),
          aaaStatus: "PROVISIONED",
        },
      },
    });
});
```

#### B. Backend Verifies Contract Automatically in Maven (`mvn test`)
When the backend runs `mvn test`, the `ContractVerificationTest` downloads this contract from PactFlow and tests the live `RouterOnboardingController`. If a Java developer renames `tunnelIp` to `vpnIpAddress`, **the Maven build fails in CI before the PR can merge.**

#### C. Karate DSL Runs Staging Smoke Test
Post-deployment, GitHub Actions runs `provision-smoke.feature`:
```cucumber
Scenario: Test Router Validation Endpoint on Staging
  Given path '/api/v1/network/routers/validate-connectivity'
  And header Authorization = 'Bearer ' + token
  And request { ipAddress: '10.8.0.1', port: 8728, username: 'admin', password: 'testPassword' }
  When method post
  Then status 200
  And match response.success == true
```

---

### Summary Checklist for Any New Dashboard Feature

Whenever your team adds a new feature (e.g., *Customer Suspension*, *Voucher Generation*, *Invoice Settlement*), follow these 5 rules:

1. **Define Schema:** Agree on the Request/Response DTO shape and error envelope (`ApiResponse<T>`).
2. **Pact Test:** The Next.js team writes a `.spec.ts` defining the expected JSON and publishes it to the Pact Broker.
3. **Server Action:** The Next.js team wraps the API call inside `actions/*.ts` with automatic `revalidatePath()`.
4. **Service Isolation:** The Java team handles business logic in dedicated `@Service` classes, isolating hardware execution (sockets/VPN) in `@Async` or AutoCloseable handlers.
5. **CI Gate:** Both pipelines run `can-i-deploy` verification before merging code to `main`.


# SECTION 1: Architectural Invariants & Rules of Engagement

Both teams must strictly adhere to these three architectural rules:

### Rule 1: Strict URL Namespace Partitioning
The API surface is formally partitioned into three distinct security zones:

| Namespace | Access Policy | Target Consumers | Examples |
| :--- | :--- | :--- | :--- |
| `/api/v1/hotspot/**` | **Public (`permitAll`)** | Captive portal users, unauthenticated devices | `/api/v1/hotspot/packages`, `/api/v1/hotspot/initiate`, `/api/v1/hotspot/reconnect` |
| `/api/v1/payments/mpesa/**`| **Webhook (`permitAll` + IP Filter)** | Safaricom Daraja gateways | `/api/v1/payments/mpesa/callback` |
| `/api/v1/system/**` | **Protected (JWT Required)** | Authenticated Staff, Admins, NOC Engineers | `/api/v1/system/packages`, `/api/v1/network/routers` |

*Under this rule, `/api/v1/system/packages` remains an admin-only management endpoint, while `/api/v1/hotspot/packages` is the public-facing endpoint.*

### Rule 2: Universal Response Envelope (`ApiResponse<T>`)
Every JSON response from the Spring Boot API—whether public, protected, successful, or error—must use this exact top-level schema:

```json
{
  "status": 200,
  "success": true,
  "message": "Human-readable status message",
  "data": { ... },
  "timestamp": "2026-08-29T10:14:00Z"
}
```

### Rule 3: Dynamic Multi-Environment CORS
Allowed CORS origins must be configured dynamically via environment variables (`CORS_ALLOWED_ORIGINS`), never hardcoded.

---

# SECTION 2: Complete Directives for the Java Spring Boot Team

---

### Directive 2.1: Refactor `SecurityConfig.java` with Dynamic CORS & Zone Isolation
Update `src/main/java/com/ikonex/ibs_api/config/SecurityConfig.java` to open the public hotspot paths and inject allowed CORS origins from `.env`:

```java
package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.security.jwt.JwtAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;

    @Value("${cors.allowed-origins:http://localhost:3000,http://localhost:3456,https://api.beesmartbedak.com}")
    private String allowedOrigins;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                // 1. PUBLIC ZONE: Hotspot captive portal endpoints
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/initiate", "/api/v1/hotspot/reconnect").permitAll()

                // 2. PUBLIC ZONE: M-Pesa webhooks (Gated by MpesaCallbackIpFilter)
                .requestMatchers("/api/v1/payments/mpesa/callback", "/api/payments/mpesa/callback").permitAll()

                // 3. PUBLIC ZONE: User authentication & password recovery
                .requestMatchers("/api/v1/auth/**").permitAll()

                // 4. PUBLIC ZONE: Swagger / OpenAPI Documentation
                .requestMatchers("/swagger-ui/**", "/v3/api-docs/**", "/swagger-ui.html").permitAll()

                // 5. PROTECTED ZONE: Everything else requires valid JWT authentication
                .anyRequest().authenticated()
            )
            .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        
        // Parse CSV string of allowed origins from application properties / environment
        List<String> origins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toList();

        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Requested-With", "Accept", "Origin", "Access-Control-Request-Method", "Access-Control-Request-Headers"));
        config.setExposedHeaders(List.of("Authorization", "Content-Disposition"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L); // Cache preflight response for 1 hour

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
```

---

### Directive 2.2: Implement Dedicated Public Hotspot Controller
Create `src/main/java/com/ikonex/ibs_api/customer/controller/HotspotPublicController.java` to serve active packages without requiring admin scopes:

```java
package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse;
import com.ikonex.ibs_api.systemsetup.service.NetPackageService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/hotspot")
@RequiredArgsConstructor
@Tag(name = "Hotspot Public", description = "Public endpoints for unauthenticated Captive Portal subscribers")
public class HotspotPublicController {

    private final NetPackageService netPackageService;

    @GetMapping("/packages")
    @Operation(summary = "Get active packages for public hotspot portal (No Auth Required)")
    public ResponseEntity<ApiResponse<List<NetPackageResponse>>> getPublicHotspotPackages() {
        List<NetPackageResponse> activePackages = netPackageService.getAllActivePackages();
        return ResponseEntity.ok(ApiResponse.success("Active packages retrieved successfully", activePackages));
    }
}
```

---

### Directive 2.3: Implement Backend Pact Provider Verification Test
Create `src/test/java/com/ikonex/ibs_api/contract/PactProviderVerificationTest.java`. This test downloads the contracts published by Next.js from PactFlow and asserts that Spring Boot satisfies them:

```java
package com.ikonex.ibs_api.contract;

import au.com.dius.pact.provider.junit5.HttpTestTarget;
import au.com.dius.pact.provider.junit5.PactVerificationContext;
import au.com.dius.pact.provider.junit5.PactVerificationInvocationContextProvider;
import au.com.dius.pact.provider.junitsupport.Provider;
import au.com.dius.pact.provider.junitsupport.State;
import au.com.dius.pact.provider.junitsupport.loader.PactBroker;
import au.com.dius.pact.provider.junitsupport.loader.PactBrokerAuth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.TestTemplate;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Provider("IBS_Backend_SpringBoot")
@PactBroker(
    url = "${PACT_BROKER_BASE_URL:https://pactflow.io}", 
    authentication = @PactBrokerAuth(token = "${PACT_BROKER_TOKEN:dev_token}")
)
public class PactProviderVerificationTest {

    @LocalServerPort
    private int port;

    @BeforeEach
    void setup(PactVerificationContext context) {
        context.setTarget(new HttpTestTarget("localhost", port));
    }

    @TestTemplate
    @ExtendWith(PactVerificationInvocationContextProvider.class)
    void verifyPactInteractions(PactVerificationContext context) {
        context.verifyInteraction();
    }

    @State("active hotspot packages exist")
    public void setupActivePackagesState() {
        // Optional: Pre-seed test data in in-memory DB if necessary
    }
}
```

---

### Directive 2.4: Add Live Karate Contract Verification Feature
Create `src/test/java/features/hotspot/public-packages.feature` for plain-English, live API validation:

```cucumber
Feature: Hotspot Captive Portal Public Contract Verification

  Background:
    * url baseUrl

  Scenario: Unauthenticated device successfully fetches hotspot packages (Must NOT 401)
    Given path '/api/v1/hotspot/packages'
    # Intentionally omitted Authorization header
    When method get
    Then status 200
    And match response.success == true
    And match response.status == 200
    And match response.data == '#[]'
    And match each response.data contains { idxno: '#number', packageName: '#string', price: '#number', activeStatus: true }
```

---

# SECTION 3: Complete Directives for the Next.js 16 Frontend Team

---

### Directive 3.1: Separate Public Server Actions from Authenticated Actions
In `actions/hotspot.ts`, never attach JWT Authorization headers for captive portal routes.

```typescript
// actions/hotspot.ts
"use server";

import { ApiResponse, NetPackageResponse } from "@/types/api";

const BASE_API_URL = process.env.BASE_API_URL || "http://localhost:8381/api/v1";

/**
 * Public action: Fetches packages for captive portal users without credentials.
 */
export async function getPublicHotspotPackagesAction(): Promise<ApiResponse<NetPackageResponse[]>> {
  try {
    const response = await fetch(`${BASE_API_URL}/hotspot/packages`, {
      method: "GET",
      headers: {
        "Accept": "application/json",
        "Content-Type": "application/json",
        // CRITICAL: Do NOT send Authorization header here!
      },
      next: { revalidate: 60 }, // Revalidate every 60 seconds
    });

    const data = await response.json();

    if (!response.ok) {
      return {
        status: response.status,
        success: false,
        message: data.message || "Failed to load hotspot packages.",
        data: [],
        timestamp: new Date().toISOString(),
      };
    }

    return data;
  } catch (error) {
    return {
      status: 500,
      success: false,
      message: "Network unreachable. Check connection to gateway.",
      data: [],
      timestamp: new Date().toISOString(),
    };
  }
}
```

---

### Directive 3.2: Write the Consumer Pact Test
Create `__tests__/pact/hotspotPackages.spec.ts` in the Next.js repository to lock in the public expectation:

```typescript
import { PactV3, MatchersV3 } from "@pact-foundation/pact";
import path from "path";

const provider = new PactV3({
  consumer: "IBS_Frontend_NextJS",
  provider: "IBS_Backend_SpringBoot",
  dir: path.resolve(process.cwd(), "pacts"),
});

describe("Captive Portal Hotspot Packages Contract", () => {
  it("demands public 200 OK without authorization headers", async () => {
    provider
      .uponReceiving("a request from captive portal for public packages")
      .withRequest({
        method: "GET",
        path: "/api/v1/hotspot/packages",
        headers: {
          "Accept": "application/json",
        },
      })
      .willRespondWith({
        status: 200,
        headers: { "Content-Type": "application/json" },
        body: {
          status: 200,
          success: true,
          message: MatchersV3.string("Active packages retrieved successfully"),
          data: MatchersV3.eachLike({
            idxno: MatchersV3.integer(1),
            packageName: MatchersV3.string("24 Hours 5Mbps"),
            price: MatchersV3.decimal(50.0),
            activeStatus: MatchersV3.boolean(true),
          }),
          timestamp: MatchersV3.string("2026-08-29T10:14:00Z"),
        },
      });

    await provider.executeTest(async (mockServer) => {
      const response = await fetch(`${mockServer.url}/api/v1/hotspot/packages`, {
        headers: { Accept: "application/json" },
      });
      const body = await response.json();
      expect(response.status).toBe(200);
      expect(body.success).toBe(true);
      expect(body.data.length).toBeGreaterThan(0);
    });
  });
});
```

---

### Directive 3.3: TypeScript Contract Interfaces (`types/api.ts`)
Standardize the response interfaces in `types/api.ts` to match backend DTOs identically:

```typescript
// types/api.ts

export interface ApiResponse<T> {
  status: number;
  success: boolean;
  message: string;
  data: T;
  timestamp: string;
}

export interface NetPackageResponse {
  idxno: number;
  packageName: string;
  price: number;
  packageCategory?: string;
  validityType?: string;
  validityValue?: number;
  bandwidthType?: string;
  activeStatus: boolean;
  speedDownload?: number;
  speedUpload?: number;
  rateLimit?: string;
}
```

---

# SECTION 4: The Automated "Zero-Drift" CI/CD Gate

To enforce alignment between the teams, add this workflow to both repositories.

```text
                                GITHUB ACTIONS WORKFLOW
                                           │
         ┌─────────────────────────────────┴─────────────────────────────────┐
         ▼                                                                   ▼
[Frontend PR: Next.js]                                              [Backend PR: Spring Boot]
 1. Run Pact Specs (pnpm test:pact)                                  1. Run Unit Tests (mvn test)
 2. Generate JSON Contract                                           2. Pact Verification (Download Pacts)
 3. Publish to PactFlow Broker                                       3. can-i-deploy verification gate
 4. can-i-deploy Check                                               4. Post-deploy Karate Smoke Tests
```

### GitHub Actions Workflow: `.github/workflows/contract-gate.yml`

```yaml
name: Contract-Driven Quality Gate

on:
  push:
    branches: [ main, develop ]
  pull_request:
    branches: [ main, develop ]

jobs:
  verify-contracts:
    runs-on: ubuntu-latest
    steps:
      - name: Checkout Code
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          java-version: '17'
          distribution: 'temurin'
          cache: 'maven'

      - name: Run Maven Tests & Pact Provider Verification
        env:
          PACT_BROKER_BASE_URL: ${{ secrets.PACT_BROKER_BASE_URL }}
          PACT_BROKER_TOKEN: ${{ secrets.PACT_BROKER_TOKEN }}
        run: |
          mvn clean test -Dtest=PactProviderVerificationTest

      - name: Evaluate PactFlow Can-I-Deploy Gate
        run: |
          npx @pact-foundation/pact-cli pact-broker can-i-deploy \
            --pacticipant IBS_Backend_SpringBoot \
            --version ${{ github.sha }} \
            --to-environment production \
            --broker-base-url ${{ secrets.PACT_BROKER_BASE_URL }} \
            --broker-token ${{ secrets.PACT_BROKER_TOKEN }}
```

---

# SECTION 5: Verification Runbook

### Step 1: Backend Verification (Local/Staging)
1. Start the Spring Boot API:
   ```bash
   mvn spring-boot:run
   ```
2. Test unauthenticated access (Must return `200 OK`, not `401`):
   ```bash
   curl -i -X GET http://localhost:8381/api/v1/hotspot/packages
   ```
3. Test CORS preflight:
   ```bash
   curl -i -X OPTIONS http://localhost:8381/api/v1/hotspot/packages \
     -H "Origin: http://localhost:3000" \
     -H "Access-Control-Request-Method: GET"
   ```
   *Expected: `HTTP/1.1 200 OK` with `Access-Control-Allow-Origin: http://localhost:3000`.*

### Step 2: Frontend Verification
Run the Pact contract test to generate the schema:
```bash
pnpm test:pact
```

### Step 3: Run Full Karate Suite
```bash
mvn test -Dtest=ContractTestRunner -Dkarate.env=staging
```

---

### Implementation Assignment Summary
* **Java Backend Team:** Apply **Directive 2.1**a (`SecurityConfig.java`), **Directive 2.2** (`HotspotPublicController.java`), and ensure `V23-V36` Flyway migrations are up-to-date.
* **Next.js Frontend Team:** Apply **Directive 3.1** (`actions/hotspot.ts`) pointing to `/api/v1/hotspot/packages` and run **Directive 3.2** (`pnpm test:pact`).