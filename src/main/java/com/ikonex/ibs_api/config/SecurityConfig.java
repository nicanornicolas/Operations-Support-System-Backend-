package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.security.jwt.JwtAuthenticationFilter;
import com.ikonex.ibs_api.security.jwt.JwtAuthenticationEntryPoint;
import com.ikonex.ibs_api.security.jwt.JwtAccessDeniedHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.authorization.AuthorizationDecision;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {
 
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint;
    private final JwtAccessDeniedHandler jwtAccessDeniedHandler;

    private String getClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private boolean validateRadiusAuth(String apiKey, String authHeader, String clientIp) {
        if (apiKey != null && apiKey.equals("radius-secret-key")) {
            return true;
        }
        if (authHeader != null && authHeader.startsWith("Basic ")) {
            try {
                String creds = new String(java.util.Base64.getDecoder().decode(authHeader.substring(6)));
                if (creds.equals("radius:radius-password")) {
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

    private boolean isTrustedMpesaIp(String ipAddress) {
        if (ipAddress == null) return false;
        if (ipAddress.equals("127.0.0.1") || ipAddress.equals("0:0:0:0:0:0:0:1")) {
            return true;
        }
        return ipAddress.startsWith("196.201.212.") || 
               ipAddress.startsWith("196.201.213.") || 
               ipAddress.startsWith("196.201.214.") || 
               ipAddress.startsWith("196.201.215.");
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(csrf -> csrf.disable())
            .exceptionHandling(exception -> exception
                    .authenticationEntryPoint(jwtAuthenticationEntryPoint)
                    .accessDeniedHandler(jwtAccessDeniedHandler)
            )
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(
                    // Documentation & Health Endpoints
                    "/swagger-ui/**", "/v3/api-docs/**", "/swagger-ui.html",
                    "/actuator/**",                             // Allow health checks

                    // Authentication Endpoints
                    "/api/v1/auth/userlogin",
                    "/api/v1/auth/forgot-password",
                    "/api/v1/auth/reset-password",
                    "/api/v1/auth/sysadminlogin",
                    "/api/v1/auth/sysadminlogin/verify",

                    // M-Pesa Callbacks & Payment Triggers
                    "/api/payments/mpesa/callback",
                    "/api/v1/payments/mpesa/callback",
                    "/api/v1/payments/trigger",                 // Allow Hotspot STK Push trigger
                    
                    // Public Hotspot & System Resources
                    "/hotspot/**", "/api/hotspot/**", "/api/v1/hotspot/**",
                    "/api/pppoe/**",
                    "/api/v1/system/packages/active"
                ).permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/pppoe/payments/callback")
                    .access((authentication, context) -> new AuthorizationDecision(isTrustedMpesaIp(getClientIp(context.getRequest()))))
                .requestMatchers(HttpMethod.POST, "/api/v1/pppoe/radius/auth")
                    .access((authentication, context) -> new AuthorizationDecision(validateRadiusAuth(
                            context.getRequest().getHeader("X-Radius-Api-Key"),
                            context.getRequest().getHeader("Authorization"),
                            getClientIp(context.getRequest())
                    )))
                .requestMatchers(HttpMethod.POST, "/api/v1/pppoe/packages").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.GET, "/api/v1/pppoe/packages/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.POST, "/api/v1/pppoe/accounts").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.GET, "/api/v1/pppoe/accounts/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers(HttpMethod.PATCH, "/api/v1/pppoe/accounts/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02")
                .requestMatchers("/api/v1/pppoe/subscriptions/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "CUSTOMER", "05")
                .requestMatchers(HttpMethod.POST, "/api/v1/pppoe/payments/stk-push").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "CUSTOMER", "05")
                .requestMatchers("/api/v1/customer-devices/**").hasAnyRole("SYSADMIN", "ADMIN", "01", "02", "CUSTOMER")
                .anyRequest().authenticated()
            )
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
            .formLogin(form -> form.disable());

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();

        // Allows pattern wildcards WITH allowCredentials(true)
        configuration.setAllowedOriginPatterns(List.of(
            "https://*.beesmartbedak.com",
            "https://beesmartbedak.com",
            "http://wifi.ibs",
            "http://10.5.50.1",
            "http://10.8.*.*",
            "http://localhost:*",
            "http://127.0.0.1:*"
        ));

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

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
