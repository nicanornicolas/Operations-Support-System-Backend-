package com.ikonex.ibs_api.docs;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Checks API-docs sign-ins against api_docs_users: BCrypt password, active flag, and a lock after
 * repeated wrong passwords. Every outcome is written to api_docs_audit.
 */
@Component
public class ApiDocsAuthenticationProvider implements AuthenticationProvider {

    public static final String ROLE = "API_DOCS";

    private final ApiDocsUserStore users;
    private final ApiDocsAudit audit;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final String dummyHash = encoder.encode("timing-equaliser");
    private final int maxAttempts;
    private final int lockMinutes;

    public ApiDocsAuthenticationProvider(ApiDocsUserStore users, ApiDocsAudit audit,
                                         @Value("${swagger.max-failed-attempts:5}") int maxAttempts,
                                         @Value("${swagger.lock-minutes:15}") int lockMinutes) {
        this.users = users;
        this.audit = audit;
        this.maxAttempts = maxAttempts;
        this.lockMinutes = lockMinutes;
    }

    @Override
    public Authentication authenticate(Authentication auth) {
        String username = auth.getName() == null ? "" : auth.getName().trim();
        String password = auth.getCredentials() == null ? "" : auth.getCredentials().toString();
        HttpServletRequest request = currentRequest();

        Optional<ApiDocsUserStore.DocsUser> found = users.find(username);
        if (found.isEmpty()) {
            encoder.matches(password, dummyHash);          // same time as a real check: no username probing
            audit.record(username, ApiDocsAudit.Event.LOGIN_FAILED, request, "unknown username");
            throw new BadCredentialsException("Wrong username or password");
        }
        ApiDocsUserStore.DocsUser user = found.get();
        if (!user.active()) {
            audit.record(user.username(), ApiDocsAudit.Event.LOGIN_FAILED, request, "account disabled");
            throw new DisabledException("Wrong username or password");
        }
        if (user.lockedUntil() != null && user.lockedUntil().isAfter(Instant.now())) {
            audit.record(user.username(), ApiDocsAudit.Event.LOGIN_LOCKED, request, "locked until " + user.lockedUntil());
            throw new LockedException("Too many wrong passwords. Try again later.");
        }
        if (!encoder.matches(password, user.passwordHash())) {
            int n = users.loginFailed(user.id(), maxAttempts, lockMinutes);
            if (n >= maxAttempts) {
                audit.record(user.username(), ApiDocsAudit.Event.LOGIN_LOCKED, request,
                        "wrong password " + n + " times, locked for " + lockMinutes + " minutes");
                throw new LockedException("Too many wrong passwords. Try again later.");
            }
            audit.record(user.username(), ApiDocsAudit.Event.LOGIN_FAILED, request,
                    "wrong password (" + n + " of " + maxAttempts + ")");
            throw new BadCredentialsException("Wrong username or password");
        }
        users.loginSucceeded(user.id());
        // LOGIN_SUCCESS is audited by the success handler, once the session exists.
        return UsernamePasswordAuthenticationToken.authenticated(user.username(), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + ROLE)));
    }

    @Override
    public boolean supports(Class<?> type) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(type);
    }

    private static HttpServletRequest currentRequest() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a ? a.getRequest() : null;
    }
}
