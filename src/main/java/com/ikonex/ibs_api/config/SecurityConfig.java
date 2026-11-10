package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.security.jwt.JwtAuthenticationFilter;
import com.ikonex.ibs_api.security.jwt.JwtAuthenticationEntryPoint;
import com.ikonex.ibs_api.security.jwt.JwtAccessDeniedHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    public static final List<String> HOTSPOT_ALLOWED_ORIGIN_PATTERNS = List.of(
            "https://*.beesmartbedak.com",
            "https://beesmartbedak.com",
            "http://wifi.ibs",
            "http://10.5.50.1",
            "http://10.8.*.*",
            "http://10.*.*.*",
            "http://192.168.*.*",
            "http://172.16.*.*",
            "http://172.17.*.*",
            "http://172.18.*.*",
            "http://172.19.*.*",
            "http://172.20.*.*",
            "http://172.21.*.*",
            "http://172.22.*.*",
            "http://172.23.*.*",
            "http://172.24.*.*",
            "http://172.25.*.*",
            "http://172.26.*.*",
            "http://172.27.*.*",
            "http://172.28.*.*",
            "http://172.29.*.*",
            "http://172.30.*.*",
            "http://172.31.*.*",
            "http://169.254.*.*",
            "http://localhost:*",
            "http://127.0.0.1:*"
    );
 
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint;
    private final JwtAccessDeniedHandler jwtAccessDeniedHandler;
    private final CompanyContextFilter companyContextFilter;
    private final com.ikonex.ibs_api.networkdevice.portal.PortalRouterFilter portalRouterFilter;
    private final Environment environment;

    @Value("${spring.profiles.active:default}")
    private String activeProfile;

    @Value("${mpesa.trusted-cidrs:}")
    private List<String> trustedCidrs;

    @Value("${mpesa.prod-cidrs:}")
    private List<String> prodCidrs;

    @Value("${server.trusted-proxy-count:1}")
    private int trustedProxyCount;

    @Value("${mpesa.callback-auth-token:}")
    private String callbackAuthToken;

    @Value("${radius.api-key:}")
    private String radiusApiKeys;

    @Value("${radius.basic-auth.username:}")
    private String radiusBasicUsername;

    @Value("${radius.basic-auth.password:}")
    private String radiusBasicPassword;

    private String getClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            String[] parts = xff.split(",");
            int n = parts.length;
            int proxyCount = trustedProxyCount > 0 ? trustedProxyCount : 1;
            if (n > proxyCount) {
                return parts[n - proxyCount - 1].trim();
            } else {
                return request.getRemoteAddr();
            }
        }
        return request.getRemoteAddr();
    }

    private boolean validateRadiusAuth(String apiKey, String authHeader, String clientIp) {
        if (apiKey != null && radiusApiKeys != null && !radiusApiKeys.isBlank()
                && java.util.Arrays.stream(radiusApiKeys.split(",")).map(String::trim).anyMatch(apiKey::equals)) {
            return true;
        }
        if (authHeader != null && authHeader.startsWith("Basic ")
                && radiusBasicUsername != null && !radiusBasicUsername.isBlank()
                && radiusBasicPassword != null && !radiusBasicPassword.isBlank()) {
            try {
                String creds = new String(java.util.Base64.getDecoder().decode(authHeader.substring(6)));
                if (creds.equals(radiusBasicUsername + ":" + radiusBasicPassword)) {
                    return true;
                }
            } catch (Exception e) {
                // Ignore decoding exception
            }
        }
        if (clientIp != null && (
                clientIp.equals("127.0.0.1") ||
                clientIp.equals("0:0:0:0:0:0:0:1") ||
                clientIp.startsWith("192.168.") ||
                clientIp.startsWith("10.") ||
                clientIp.startsWith("172.16.") ||
                clientIp.startsWith("172.17.") ||
                clientIp.startsWith("172.18.") ||
                clientIp.startsWith("172.19.") ||
                clientIp.startsWith("172.20.") ||
                clientIp.startsWith("172.21.") ||
                clientIp.startsWith("172.22.") ||
                clientIp.startsWith("172.23.") ||
                clientIp.startsWith("172.24.") ||
                clientIp.startsWith("172.25.") ||
                clientIp.startsWith("172.26.") ||
                clientIp.startsWith("172.27.") ||
                clientIp.startsWith("172.28.") ||
                clientIp.startsWith("172.29.") ||
                clientIp.startsWith("172.30.") ||
                clientIp.startsWith("172.31.")
        )) {
            return true;
        }
        return false;
    }

    private boolean isIpInCidr(String ip, String cidr) {
        if (cidr == null || !cidr.contains("/")) {
            return ip.equals(cidr);
        }
        String[] parts = cidr.split("/");
        String cidrIp = parts[0];
        int prefixLength;
        try {
            prefixLength = Integer.parseInt(parts[1]);
        } catch (NumberFormatException e) {
            return ip.equals(cidrIp);
        }

        if (prefixLength == 32) {
            return ip.equals(cidrIp);
        } else if (prefixLength == 24) {
            String prefix = cidrIp.substring(0, cidrIp.lastIndexOf('.') + 1);
            return ip.startsWith(prefix);
        } else if (prefixLength == 16) {
            String[] ipParts = cidrIp.split("\\.");
            if (ipParts.length >= 2) {
                String prefix = ipParts[0] + "." + ipParts[1] + ".";
                return ip.startsWith(prefix);
            }
        } else if (prefixLength == 8) {
            String[] ipParts = cidrIp.split("\\.");
            if (ipParts.length >= 1) {
                String prefix = ipParts[0] + ".";
                return ip.startsWith(prefix);
            }
        }
        return ip.equals(cidrIp);
    }

    private boolean isTrustedMpesaIp(String ipAddress) {
        if (ipAddress == null) return false;
        if (ipAddress.equals("127.0.0.1") || ipAddress.equals("0:0:0:0:0:0:0:1")) {
            return true;
        }

        String profile = activeProfile != null ? activeProfile.trim().toLowerCase() : "default";
        boolean isKnownProfile = List.of("prod", "production", "dev", "default", "staging", "sandbox", "test").contains(profile);

        if (!isKnownProfile) {
            log.warn("Unknown active profile '{}' detected. Failing closed to production CIDRs only.", activeProfile);
        }

        for (String cidr : configuredCidrs("mpesa.prod-cidrs", prodCidrs)) {
                if (isIpInCidr(ipAddress, cidr)) return true;
        }

        if (isKnownProfile && !"prod".equals(profile) && !"production".equals(profile)) {
            for (String cidr : configuredCidrs("mpesa.trusted-cidrs", trustedCidrs)) {
                if (isIpInCidr(ipAddress, cidr)) {
                    return true;
                }
            }
        }

        return false;
    }

    private List<String> configuredCidrs(String propertyName, List<String> fallback) {
        List<String> bound = Binder.get(environment)
                .bind(propertyName, Bindable.listOf(String.class))
                .orElse(fallback == null ? List.of() : fallback);
        return bound == null ? List.of() : bound.stream()
                .filter(cidr -> cidr != null && !cidr.isBlank())
                .map(String::trim)
                .toList();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(csrf -> csrf.disable())
            .exceptionHandling(exception -> exception
                    .authenticationEntryPoint(jwtAuthenticationEntryPoint)
                    .accessDeniedHandler(jwtAccessDeniedHandler)
            )
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
.authorizeHttpRequests(auth -> auth
                // Error dispatches (e.g. unknown path -> /error) must not be re-authenticated: the
                // JWT filter does not run on them, so a valid caller hitting a malformed URL such as
                // /api/v1system-setup/... got 401 instead of 404 and it looked like a token problem.
                .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/provision/bootstrap").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/provision/bootstrap/complete").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/provision/bootstrap-tokens").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/packages").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/nearby-devices").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/vouchers/statistics").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/vouchers/export/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/vouchers").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/vouchers/{code}").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/vouchers/activate").permitAll()
                // Minting and compensation are admin-only; these must precede the broad
                // vouchers/** rule below (first match wins), which also admits role 03.
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/vouchers/create").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/vouchers/compensate").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers("/api/v1/hotspot/vouchers/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/initiate").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/reconnect").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/reconnect-by-receipt").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/devices/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/branding/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/public/branding").permitAll()
                // "Renew my internet": by account number, no sign-in (rate limited in the controller)
                .requestMatchers("/api/v1/public/pppoe-renew/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/provision/radius/*").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/provision/radius/*/fixup").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.POST,
                    "/api/v1/pppoe/payments/callback",
                    "/api/v1/hotspot/payment/callback",
                    "/api/payments/mpesa/callback",
                    "/api/v1/payments/mpesa/callback",
                    "/api/v1/platform-fees/mpesa/callback",
                    "/api/v1/payments/paybill/validation",
                    "/api/v1/payments/paybill/confirmation"
                ).access((authentication, context) -> {
                    HttpServletRequest req = context.getRequest();
                    String tokenHeader = context.getRequest().getHeader("X-Callback-Auth-Token");
                    boolean isTokenValid = callbackAuthToken != null && !callbackAuthToken.isEmpty() && callbackAuthToken.equals(tokenHeader);
                    boolean isIpValid = isTrustedMpesaIp(getClientIp(req));
                    return new AuthorizationDecision(isIpValid || isTokenValid);
                })
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/sysadmins").hasRole("SYSADMIN")
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/sysadmins/*/unlock").hasRole("SYSADMIN")
                .requestMatchers(HttpMethod.GET, "/api/system-users", "/api/system-users/**")
                    .hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/system-users", "/api/system-users/**")
                    .hasAnyRole("SYSADMIN", "ADMIN", "01")
                .requestMatchers(HttpMethod.GET, "/api/v1/system/users/**")
                    .hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/system/users/**")
                    .hasAnyRole("SYSADMIN", "ADMIN", "01")
                .requestMatchers("/actuator/**",                         
                    // Authentication Endpoints (explicitly listed - no wildcards)
                    "/api/v1/auth/userlogin",
                    "/api/v1/auth/userlogin/verify",
                    "/api/v1/auth/sysadminlogin",
                    "/api/v1/auth/forgot-password",
                    "/api/v1/auth/reset-password",
                    "/api/v1/auth/sysadminlogin/verify",
                    "/api/v1/auth/step-up/verify",
                    "/api/v1/auth/account-type",
                    "/api/v1/auth/identify",
                    // ==========================================================
                    // PUBLIC ALLOW-LIST (captive portal + Safaricom only)
                    // Hotspot admin ops are role-gated below. /api/payments/**
                    // is no longer public — only the IP/token-gated callback
                    // /api/payments/mpesa/callback is reachable.
                    // ==========================================================
                    "/api/v1/payments/trigger",             // Hotspot STK Push trigger (public by design)
                    "/api/pppoe/**",                        // Legacy PPPoE captive-portal paths
                    "/api/v1/system/packages/active"        // Hotspot/portal package listing
                ).permitAll()

                // Hotspot public (captive portal — no bearer token)
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/initiate").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/reconnect").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/reconnect-by-receipt").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/vouchers/activate").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/devices/**").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/radius/accounting")
                    .access((authentication, context) -> new AuthorizationDecision(validateRadiusAuth(
                            context.getRequest().getHeader("X-Radius-Api-Key"),
                            context.getRequest().getHeader("Authorization"),
                            getClientIp(context.getRequest())
                    )))

                // Hotspot admin (role-gated)
                .requestMatchers(HttpMethod.GET, "/api/v1/hotspot/sessions/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.POST, "/api/v1/hotspot/sessions/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers("/api/v1/hotspot/provision/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")

                .requestMatchers(HttpMethod.POST, "/api/v1/pppoe/radius/auth")
                    .access((authentication, context) -> new AuthorizationDecision(validateRadiusAuth(
                            context.getRequest().getHeader("X-Radius-Api-Key"),
                            context.getRequest().getHeader("Authorization"),
                            getClientIp(context.getRequest())
                    )))
                .requestMatchers(HttpMethod.POST, "/api/v1/radius/accounting")
                    .access((authentication, context) -> new AuthorizationDecision(validateRadiusAuth(
                            context.getRequest().getHeader("X-Radius-Api-Key"),
                            context.getRequest().getHeader("Authorization"),
                            getClientIp(context.getRequest())
                    )))
                .requestMatchers("/api/v1/pppoe/packages", "/api/v1/pppoe/packages/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.GET, "/api/v1/pppoe/accounts/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.PATCH, "/api/v1/pppoe/accounts/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                // assigning a package and renewing give service without a payment: staff only
                .requestMatchers(HttpMethod.POST, "/api/v1/pppoe/subscriptions/activate", "/api/v1/pppoe/subscriptions/renew")
                    .hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                // a customer reads their own subscriptions (owner checked in SubscriptionService)
                .requestMatchers("/api/v1/pppoe/subscriptions/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "CUSTOMER", "05")
                // stk-push and payment status; the M-Pesa callback is permitted earlier, so it never reaches this line
                .requestMatchers("/api/v1/pppoe/payments/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "CUSTOMER", "05")
                .requestMatchers("/api/v1/customer-devices/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "CUSTOMER")
                // Customer care desk (staff, 03) reads payments to trace a customer's purchase.
                // Must precede the finance catch-all below (first match wins).
                .requestMatchers(HttpMethod.GET, "/api/v1/finance/payments/received").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/finance/coa/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/finance/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/expenses/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/statements/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.GET, "/api/v1/analytics/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/analytics/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.GET, "/api/v1/sessions/live").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.GET, "/api/v1/subscribers/hub").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.GET, "/api/v1/provisioning/nas-routers").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/equipment/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                // TV captive portal (BACKEND_API_CONCERNS #13): verify is public and issues a
                // signed portal token; eligible/initiate/status accept that token OR a JWT and
                // authenticate in TvCallerResolver, so they are permitted at URL level. Any
                // other /api/v1/tv path stays role-gated.
                .requestMatchers(HttpMethod.POST, "/api/v1/tv/devices/verify", "/api/v1/tv/payments/initiate",
                        "/api/v1/tv/vouchers/redeem").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/tv/packages/eligible", "/api/v1/tv/payments/*/status",
                        "/api/v1/tv/devices/nearby").permitAll()
                .requestMatchers("/api/v1/tv/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03", "CUSTOMER", "05")
                .requestMatchers("/api/v1/investor/**").hasAnyRole("SYSADMIN", "01", "02", "03", "04")
                // investor set-up: SYSADMIN, and company admin for router assignment (method rules narrow it)
                .requestMatchers("/api/v1/investors/**").hasAnyRole("SYSADMIN", "01")
                // Network monitor: role 03 can read (GET) but never write
                // router password and RADIUS secret: SYSADMIN only (owner decision 2026-10-10); refused
                // here so a company admin is not first asked to step up for a call they cannot make
                .requestMatchers(HttpMethod.POST, "/api/v1/network/routers/*/secrets/reveal").hasRole("SYSADMIN")
                // remote access to a router (temporary tunnel, WinBox on or off): company admin and
                // SYSADMIN only; management does not open routers (owner decision 2026-10-13)
                .requestMatchers(HttpMethod.POST, "/api/v1/network-devices/*/tunnel/allocate",
                        "/api/v1/network-devices/*/tunnel/deallocate").hasAnyRole("SYSADMIN", "ADMIN", "01")
                .requestMatchers(HttpMethod.PUT, "/api/v1/network/routers/*/services/winbox").hasAnyRole("SYSADMIN", "ADMIN", "01")
                .requestMatchers(HttpMethod.GET, "/api/v1/network/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.GET, "/api/v1/network-devices/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.GET, "/api/v1/network-routers/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/network/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers("/api/v1/network-devices/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers("/api/v1/network-routers/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.GET, "/api/v1/payments/mpesa/reconciliation").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.POST, "/api/v1/payments/mpesa/reconciliation/trigger").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.POST, "/api/v1/payments/mpesa/reconciliation/force-post").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.POST, "/api/v1/payments/mpesa/pull/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.POST, "/api/v1/payments/mpesa/status").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")

                // Track 6 — Omni-search (operator roles incl. NOC staff 03)
                .requestMatchers(HttpMethod.GET, "/api/v1/search").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                // Track 6 — Settings catalog + app_settings mutations (finance-law)
                .requestMatchers("/api/v1/settings/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                // Track 6 — Outage compensation (preview GET + step-up-gated POST)
                .requestMatchers(HttpMethod.GET, "/api/v1/customers/compensation/preview").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.POST, "/api/v1/customers/bulk/compensate").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")

                // Track 7 — Live Operations Cockpit (all operator roles incl. 03)
                .requestMatchers("/api/v1/dashboard/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")

                // Track 7 — Company management extensions
                .requestMatchers(HttpMethod.GET, "/api/v1/companies/*/payment-accounts").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.POST, "/api/v1/companies/*/payment-accounts/test").hasAnyRole("SYSADMIN", "ADMIN", "01")
                .requestMatchers(HttpMethod.PUT, "/api/v1/companies/*/branding").hasAnyRole("SYSADMIN", "ADMIN", "01")

                // R-17: System-setup / user-management privileged gates (mutations only;
                // nav + read (menus/all-roles/get-role/{roleCode}/users/staff/parameters) stay
                // authenticated() so the dashboard nav + tickets pages keep working.
                .requestMatchers(HttpMethod.POST, "/api/v1/system-setup/add-role").hasRole("SYSADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/v1/system-setup/update-role/**").hasRole("SYSADMIN")
                .requestMatchers(HttpMethod.POST, "/api/v1/system-setup/{roleCode}/menus").hasRole("SYSADMIN")
                .requestMatchers(HttpMethod.POST, "/api/v1/system-setup/user/register").hasAnyRole("SYSADMIN", "ADMIN", "01")
                .requestMatchers(HttpMethod.PUT, "/api/v1/system/users/**").hasAnyRole("SYSADMIN", "ADMIN", "01")
                .requestMatchers(HttpMethod.GET, "/api/v1/systemsetup/audit-logs").hasAnyRole("SYSADMIN", "ADMIN", "01")
                // Track 3 — Customer 360 cockpit. Per-endpoint role gating on top of the
                // per-call company scope guard (CustomerService.getById): investor (04) and
                // customer (05) tokens must never reach payments, SMS, notes, tickets or live
                // router telemetry of other same-company customers.
                .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/customers/*/live-speed",
                        "/api/v1/customers/*/analytics/**",
                        "/api/v1/customers/*/payments",
                        "/api/v1/customers/*/pppoe-accounts",
                        "/api/v1/customers/*/tickets",
                        "/api/v1/customers/*/sms",
                        "/api/v1/customers/*/notes")
                        .hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers(HttpMethod.POST, "/api/v1/customers/*/notes").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                // The customer register is a staff screen: no investor (04) or customer (05) login.
                // Finance (03) reads and edits but does not create or delete a customer.
                .requestMatchers(HttpMethod.POST, "/api/v1/customers").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.PATCH, "/api/v1/customers/*/pppoe-username").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                // A customer's PPPoE password: company admin and management only, never finance (03).
                .requestMatchers(HttpMethod.GET, "/api/v1/customers/*/pppoe-password").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.DELETE, "/api/v1/customers/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers("/api/v1/customers", "/api/v1/customers/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                // Package catalogue: staff read it, the company admin and management change it.
                // (/api/v1/system/packages/active is public, permitted above.)
                .requestMatchers(HttpMethod.GET, "/api/v1/system/packages", "/api/v1/system/packages/**")
                    .hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03")
                .requestMatchers("/api/v1/system/packages", "/api/v1/system/packages/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                // Tickets: staff, and a customer for their own (TicketService). No investor login.
                .requestMatchers("/api/v1/tickets", "/api/v1/tickets/**")
                    .hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "03", "CUSTOMER", "05")
                .anyRequest().authenticated()
            )
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(companyContextFilter, UsernamePasswordAuthenticationFilter.class)
            // after the company filter: anonymous hotspot-portal calls take the company of their signed router
            .addFilterBefore(portalRouterFilter, UsernamePasswordAuthenticationFilter.class)
            .formLogin(form -> form.disable());

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        // Allows pattern wildcards WITH allowCredentials(true)
        configuration.setAllowedOriginPatterns(allowedOriginPatterns());

        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setExposedHeaders(List.of("Authorization", "Content-Type", "X-Total-Count"));
        configuration.setAllowCredentials(true);
        
        // Cache CORS preflight OPTIONS responses for 1 hour to reduce mobile latency
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    /**
     * Sites whose browser pages may call this API: the hotspot/portal list above, the Ikonex
     * domains, and any extra ones in CORS_ALLOWED_ORIGINS (comma separated, e.g.
     * https://a.com,https://*.b.com). A bare "*" is ignored: with credentials allowed it
     * would let every website call the API as the signed-in user.
     */
    private List<String> allowedOriginPatterns() {
        List<String> origins = new java.util.ArrayList<>(HOTSPOT_ALLOWED_ORIGIN_PATTERNS);
        origins.add("https://ikonexsystem.com");
        origins.add("https://*.ikonexsystem.com");
        origins.add("https://ikonexsystems.com");
        origins.add("https://*.ikonexsystems.com");
        String extra = environment.getProperty("cors.allowed-origins",
                environment.getProperty("CORS_ALLOWED_ORIGINS", ""));
        for (String origin : extra.split(",")) {
            String o = origin.trim();
            if (!o.isEmpty() && !"*".equals(o) && !origins.contains(o)) {
                origins.add(o);
            }
        }
        log.info("CORS allowed origins: {}", origins);
        return origins;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}