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

@Configuration
@RequiredArgsConstructor
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final JwtAuthenticationEntryPoint jwtAuthenticationEntryPoint;
    private final JwtAccessDeniedHandler jwtAccessDeniedHandler;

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
                             "/api/v1/pppoe/radius/auth",
                             "/api/v1/pppoe/payments/callback",
                             "/api/v1/system/packages/active",
                             "/api/v1/system/packages/**"
                     )
                     .permitAll()
                      .requestMatchers(org.springframework.http.HttpMethod.POST, "/api/v1/tickets")
                     .hasAnyRole("SYSADMIN", "ADMIN", "CUSTOMER", "01", "02")
                     .requestMatchers("/api/v1/customer-devices/**")
                     .hasAnyRole("SYSADMIN", "ADMIN", "CUSTOMER", "01", "02")
                     .requestMatchers(
                             "/api/v1/system/users/**",
                             "/api/v1/finance/**",
                             "/api/v1/pppoe/sessions/**",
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
