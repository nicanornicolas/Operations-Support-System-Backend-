package com.ikonex.ibs_api.security.jwt;

import java.io.IOException;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class JwtAuthenticationFilter extends OncePerRequestFilter
{
    private final JwtUtil jwtUtil;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException
    {
        String authHeader =
                request.getHeader("Authorization");

        if (authHeader == null ||
                !authHeader.startsWith("Bearer "))
        {
            filterChain.doFilter(request, response);
            return;
        }

        String token = authHeader.substring(7).trim();
        if (token.isEmpty()) {
            JwtAuthResponseWriter.writeUnauthorized(response, "Invalid or expired JWT token.");
            return;
        }

        if (!jwtUtil.isTokenValid(token)) {
            JwtAuthResponseWriter.writeUnauthorized(response, "Invalid or expired JWT token.");
            return;
        }

        {
            String username = jwtUtil.extractUsername(token);
            String role = jwtUtil.extractRole(token);
            String stationId = jwtUtil.extractStationId(token);
            String companyId = jwtUtil.extractCompanyId(token);

            UserPrincipal principal = UserPrincipal.builder()
                    .username(username)
                    .role(role)
                    .stationId(stationId)
                    .companyId(companyId)
                    .companyScope(companyId)
                    .build();

            java.util.List<org.springframework.security.core.GrantedAuthority> authorities = new java.util.ArrayList<>();
            if (role != null) {
                String roleName = role.startsWith("ROLE_") ? role : "ROLE_" + role;
                authorities.add(new org.springframework.security.core.authority.SimpleGrantedAuthority(roleName));
            }

            UsernamePasswordAuthenticationToken auth =
                    new UsernamePasswordAuthenticationToken(
                            principal,
                            null,
                            authorities);

            auth.setDetails(
                    new WebAuthenticationDetailsSource()
                            .buildDetails(request));

            SecurityContextHolder
                    .getContext()
                    .setAuthentication(auth);
        }

        filterChain.doFilter(request, response);
    }
}
