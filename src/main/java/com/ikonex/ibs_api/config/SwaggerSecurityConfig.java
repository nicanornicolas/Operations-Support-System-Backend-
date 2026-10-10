package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.docs.ApiDocsAudit;
import com.ikonex.ibs_api.docs.ApiDocsAuthenticationProvider;
import com.ikonex.ibs_api.docs.ApiDocsSessionListener;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;

/**
 * Sign-in in front of Swagger UI and the OpenAPI spec, with accounts in api_docs_users,
 * a 5-minute idle timeout and an audit trail in api_docs_audit.
 * Runs before the main JWT chain (@Order(1)) and only for the docs paths; the API itself is unchanged.
 */
@Configuration
public class SwaggerSecurityConfig {

    public static final String LOGIN_PATH = "/swagger-login";
    public static final String LOGOUT_PATH = "/swagger-logout";

    private static final String[] DOCS_PATHS = {
            "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs", "/v3/api-docs/**",
            LOGIN_PATH, LOGOUT_PATH, "/swagger-session/**"
    };

    @Bean
    @Order(1)
    public SecurityFilterChain swaggerSecurityFilterChain(HttpSecurity http,
                                                          ApiDocsAuthenticationProvider provider,
                                                          ApiDocsAudit audit,
                                                          @Value("${swagger.idle-timeout-minutes:5}") int idleMinutes)
            throws Exception {
        http
            .securityMatcher(DOCS_PATHS)
            .authorizeHttpRequests(auth -> auth
                    .requestMatchers(LOGIN_PATH).permitAll()
                    .anyRequest().hasRole(ApiDocsAuthenticationProvider.ROLE))
            .formLogin(form -> form
                    .loginPage(LOGIN_PATH)
                    .loginProcessingUrl(LOGIN_PATH)
                    .successHandler(onSuccess(audit, idleMinutes))
                    .failureHandler(onFailure()))
            .logout(logout -> logout
                    // GET or POST: the idle timer in the page signs out with a plain redirect
                    .logoutRequestMatcher(req -> LOGOUT_PATH.equals(path(req)))
                    .addLogoutHandler((req, res, auth) -> {
                        boolean timeout = "timeout".equals(req.getParameter("reason"));
                        HttpSession s = req.getSession(false);
                        String user = auth != null ? auth.getName()
                                : s != null ? (String) s.getAttribute(ApiDocsSessionListener.ATTR_USER) : null;
                        if (s != null) s.setAttribute(ApiDocsSessionListener.ATTR_ENDED, Boolean.TRUE);
                        if (user != null) {
                            audit.record(user, timeout ? ApiDocsAudit.Event.SESSION_TIMEOUT : ApiDocsAudit.Event.LOGOUT, req,
                                    timeout ? "no activity for " + idleMinutes + " minutes" : null);
                        }
                    })
                    .logoutSuccessHandler((req, res, auth) -> res.sendRedirect(req.getContextPath() + LOGIN_PATH
                            + ("timeout".equals(req.getParameter("reason")) ? "?timeout" : "?logout")))
                    .invalidateHttpSession(true)
                    .deleteCookies("JSESSIONID"))
            .sessionManagement(s -> s
                    .sessionCreationPolicy(SessionCreationPolicy.IF_REQUIRED)
                    .invalidSessionUrl(LOGIN_PATH + "?expired"))
            // only api_docs_users can open the docs: no parent manager, so app logins / JWTs don't count here
            .authenticationManager(new ProviderManager(provider));
        return http.build();
    }

    private static AuthenticationSuccessHandler onSuccess(ApiDocsAudit audit, int idleMinutes) {
        SavedRequestAwareAuthenticationSuccessHandler redirect = new SavedRequestAwareAuthenticationSuccessHandler();
        redirect.setDefaultTargetUrl("/swagger-ui/index.html");
        return (req, res, auth) -> {
            HttpSession session = req.getSession();
            session.setMaxInactiveInterval(idleMinutes * 60);     // only this session; the API stays stateless
            session.setAttribute(ApiDocsSessionListener.ATTR_USER, auth.getName());
            audit.record(auth.getName(), ApiDocsAudit.Event.LOGIN_SUCCESS, req, null);
            redirect.onAuthenticationSuccess(req, res, auth);
        };
    }

    private static AuthenticationFailureHandler onFailure() {
        return (req, res, ex) -> res.sendRedirect(req.getContextPath() + LOGIN_PATH
                + (ex instanceof LockedException ? "?locked" : "?error"));
    }

    private static String path(HttpServletRequest req) {
        return req.getRequestURI().substring(req.getContextPath().length());
    }
}
