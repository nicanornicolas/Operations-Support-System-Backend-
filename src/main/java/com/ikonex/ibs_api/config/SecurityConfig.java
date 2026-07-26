package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.security.jwt.JwtAccessDeniedHandler;
import com.ikonex.ibs_api.security.jwt.JwtAuthenticationEntryPoint;
import com.ikonex.ibs_api.security.jwt.JwtAuthenticationFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint;
    private final JwtAccessDeniedHandler jwtAccessDeniedHandler;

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
                    "/api/v1/pppoe/payments/stk-push",           // Allow PPPoE STK Push trigger
                    
                    // Public Hotspot & System Resources
                    "/hotspot/**", "/api/hotspot/**", "/api/v1/hotspot/**",
                    "/api/pppoe/**", "/api/v1/pppoe/**",
                    "/api/v1/system/packages/active"
                ).permitAll()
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
