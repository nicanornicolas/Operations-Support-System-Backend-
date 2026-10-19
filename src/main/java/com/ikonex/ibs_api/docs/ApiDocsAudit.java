package com.ikonex.ibs_api.docs;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Writes the api_docs_audit trail. Never throws: a failed audit write must not block a sign-in. */
@Component
public class ApiDocsAudit {

    public enum Event { LOGIN_SUCCESS, LOGIN_FAILED, LOGIN_LOCKED, LOGOUT, SESSION_TIMEOUT, SESSION_EXPIRED, USER_CREATED }

    private static final Logger log = LoggerFactory.getLogger(ApiDocsAudit.class);

    private final JdbcTemplate jdbc;

    public ApiDocsAudit(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @param request may be null (e.g. a session that expired on its own) */
    public void record(String username, Event event, HttpServletRequest request, String details) {
        String ip = request == null ? null : clientIp(request);
        String agent = request == null ? null : request.getHeader("User-Agent");
        try {
            jdbc.update("""
                    INSERT INTO api_docs_audit (username, event, ip_address, user_agent, details)
                    VALUES (?, ?, ?, ?, ?)""",
                    cut(username, 100), event.name(), cut(ip, 64), cut(agent, 500), cut(details, 500));
        } catch (DataAccessException e) {
            log.warn("API docs audit not written ({} {}): {}", event, username, e.getMessage());
        }
        log.info("API docs {} user={} ip={}{}", event, username, ip, details == null ? "" : " (" + details + ")");
    }

    /** Behind nginx the real client is the first X-Forwarded-For address. */
    public static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        String real = request.getHeader("X-Real-IP");
        if (real != null && !real.isBlank()) return real.trim();
        return request.getRemoteAddr();
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
