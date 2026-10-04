package com.ikonex.ibs_api.security.jwt;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.ikonex.ibs_api.security.jwt.service.JwtBlacklistService;
import com.ikonex.ibs_api.systemsetup.RoleKeys;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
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
    private final JwtBlacklistService jwtBlacklistService;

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
            JwtAuthResponseWriter.writeUnauthorized(response, "TOKEN_INVALID_OR_EXPIRED");
            return;
        }

        // Check if token is blacklisted
        // Same ApiResponse envelope as the missing-token entry point, and never the token itself.
        if (jwtBlacklistService.isBlacklisted(token)) {
            JwtAuthResponseWriter.writeUnauthorized(response, "TOKEN_REVOKED");
            return;
        }

        if (!jwtUtil.isTokenValid(token)) {
            JwtAuthResponseWriter.writeUnauthorized(response, "TOKEN_INVALID_OR_EXPIRED");
            return;
        }

        {
            String username = jwtUtil.extractUsername(token);
            String role = jwtUtil.extractRole(token);
            String stationId = jwtUtil.extractStationId(token);
            String companyId = jwtUtil.extractCompanyId(token);
            java.util.UUID investorScope = jwtUtil.extractInvestorScope(token);
            java.lang.Long regionScope = jwtUtil.extractRegionScope(token);

            UserPrincipal principal = UserPrincipal.builder()
                    .username(username)
                    .role(role)
                    .stationId(stationId)
                    .companyId(companyId)
                    .companyScope(companyId)
                    .investorScope(investorScope)
                    .regionScope(regionScope)
                    .build();

            List<GrantedAuthority> authorities = new ArrayList<>();
            if (role != null) {
                // Grant the canonical ROLE_<role_key> plus transition-only legacy authorities
                // (stored code and alpha aliases) so existing @PreAuthorize gates keep working.
                for (String authority : RoleKeys.authoritiesFor(role)) {
                    authorities.add(new SimpleGrantedAuthority(authority));
                }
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
