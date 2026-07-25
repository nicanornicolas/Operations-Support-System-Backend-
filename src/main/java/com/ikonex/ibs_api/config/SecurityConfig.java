package com.ikonex.ibs_api.config;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.JwtAccessDeniedHandler;
import com.ikonex.ibs_api.security.jwt.JwtAuthenticationEntryPoint;
import com.ikonex.ibs_api.security.jwt.JwtAuthenticationFilter;

import lombok.RequiredArgsConstructor;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.authorization.AuthorizationDecision;

@Configuration
@RequiredArgsConstructor
@EnableMethodSecurity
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
            .sessionManagement(session ->
                    session.sessionCreationPolicy(
                            SessionCreationPolicy.STATELESS))
            .exceptionHandling(exceptionHandling -> exceptionHandling
                    .authenticationEntryPoint(jwtAuthenticationEntryPoint)
                    .accessDeniedHandler(jwtAccessDeniedHandler))
            .anonymous(anonymous -> anonymous.disable())

            .authorizeHttpRequests(auth -> auth

                     .requestMatchers(
                             "/swagger-ui/**",
                             "/v3/api-docs/**",
                             "/swagger-ui.html",
                             "/api/auth/**",
                             "/api/v1/auth/**",
                             "/api/payments/mpesa/callback",
                             "/hotspot/**",
                             "/api/hotspot/**",
                             "/api/v1/hotspot/**",
                             "/api/v1/system/packages/active",
                             "/api/v1/system/packages/**"
                     )
                     .permitAll()
                     .requestMatchers("/api/v1/pppoe/radius/auth")
                     .access((authentication, context) -> {
                         HttpServletRequest request = context.getRequest();
                         String clientIp = getClientIp(request);
                         String apiKey = request.getHeader("X-API-Key");
                         String authHeader = request.getHeader("Authorization");
                         boolean valid = validateRadiusAuth(apiKey, authHeader, clientIp);
                         return new AuthorizationDecision(valid);
                     })
                     .requestMatchers("/api/v1/pppoe/payments/callback")
                     .access((authentication, context) -> {
                         HttpServletRequest request = context.getRequest();
                         String clientIp = getClientIp(request);
                         boolean valid = isTrustedMpesaIp(clientIp);
                         return new AuthorizationDecision(valid);
                     })
                      .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/tickets")
                     .hasAnyRole("SYSADMIN", "ADMIN", "CUSTOMER", "01", "02")
                     .requestMatchers("/api/v1/customer-devices/**")
                     .hasAnyRole("SYSADMIN", "ADMIN", "CUSTOMER", "01", "02")
                     .requestMatchers(
                             "/api/v1/pppoe/subscriptions/**",
                             "/api/v1/pppoe/payments/stk-push"
                     )
                     .hasAnyRole("SYSADMIN", "ADMIN", "CUSTOMER", "01", "02")
                     .requestMatchers(
                             "/api/v1/system/users/**",
                             "/api/v1/finance/**",
                             "/api/v1/pppoe/packages/**",
                             "/api/v1/pppoe/accounts/**",
                             "/api/v1/network-devices/**",
                             "/api/v1/network-routers/**",
                             "/api/v1/statements/**",
                             "/api/v1/expenses/**",
                             "/api/v1/analytics/**",
                             "/api/v1/tickets/**",
                             "/api/v1/clients/**"
                     )
                     // System-user logins store staff/admin roles as numeric codes like "01" and "02".
                     .hasAnyRole(SecurityUtils.SYSTEM_OR_ADMIN_ROLES)
                      .anyRequest()
                      .authenticated()
             )

            .addFilterBefore(jwtAuthenticationFilter,UsernamePasswordAuthenticationFilter.class)
            .formLogin(form -> form.disable());
        return http.build();
    }

    @Value("${cors.allowed-origins:*}")
    private String allowedOrigins;

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(List.of(allowedOrigins.split(",")));

        config.setAllowedMethods(
                List.of(
                        "GET",
                        "POST",
                        "PUT",
                        "DELETE",
                        "PATCH",
                        "OPTIONS"));

        config.setAllowedHeaders(List.of("*"));

        config.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration("/**", config);

        return source;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
