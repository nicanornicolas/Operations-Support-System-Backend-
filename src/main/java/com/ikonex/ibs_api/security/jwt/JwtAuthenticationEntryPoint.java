package com.ikonex.ibs_api.security.jwt;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;

import java.io.IOException;

@Component
public class JwtAuthenticationEntryPoint implements AuthenticationEntryPoint {

    @Override
    public void commence(HttpServletRequest request,
                         HttpServletResponse response,
                         AuthenticationException authException) throws IOException {
        String path = request.getRequestURI();
        if ("/api/v1/pppoe/payments/callback".equals(path)
                || "/api/v1/hotspot/payment/callback".equals(path)
                || "/api/payments/mpesa/callback".equals(path)
                || "/api/v1/payments/mpesa/callback".equals(path)
                || "/api/v1/platform-fees/mpesa/callback".equals(path)
                || "/api/v1/pppoe/radius/auth".equals(path)) {
            JwtAuthResponseWriter.writeForbidden(response, "Access denied from untrusted source.");
            return;
        }
        JwtAuthResponseWriter.writeUnauthorized(response, "Authentication required. Provide a valid Bearer JWT token.");
    }
}
