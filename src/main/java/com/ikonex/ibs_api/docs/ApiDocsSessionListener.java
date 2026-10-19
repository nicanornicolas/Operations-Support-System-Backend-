package com.ikonex.ibs_api.docs;

import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.stereotype.Component;

/** Records SESSION_EXPIRED when an API-docs session times out on the server (no sign-out click, page closed). */
@Component
public class ApiDocsSessionListener implements HttpSessionListener {

    /** Set on the session at sign-in: who is signed in to the docs. */
    public static final String ATTR_USER = "API_DOCS_USER";
    /** Set when the session ends through sign-out or the idle timer, so it isn't counted twice. */
    public static final String ATTR_ENDED = "API_DOCS_ENDED";

    private final ApiDocsAudit audit;

    public ApiDocsSessionListener(ApiDocsAudit audit) {
        this.audit = audit;
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        HttpSession s = event.getSession();
        try {
            Object user = s.getAttribute(ATTR_USER);
            if (user == null || s.getAttribute(ATTR_ENDED) != null) return;
            long idleMs = System.currentTimeMillis() - s.getLastAccessedTime();
            audit.record(user.toString(), ApiDocsAudit.Event.SESSION_EXPIRED, null,
                    "server timeout after " + (idleMs / 1000) + " s idle");
        } catch (IllegalStateException alreadyInvalid) {
            // nothing to read
        }
    }
}
