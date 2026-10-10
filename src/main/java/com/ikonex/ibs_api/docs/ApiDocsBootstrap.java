package com.ikonex.ibs_api.docs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * First API-docs account: when api_docs_users is empty and SWAGGER_USERNAME / SWAGGER_PASSWORD are set,
 * that account is created once. After that the table is the only source; the env values are ignored.
 */
@Component
public class ApiDocsBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ApiDocsBootstrap.class);

    private final ApiDocsUserStore users;
    private final ApiDocsAudit audit;
    private final String username;
    private final String password;

    public ApiDocsBootstrap(ApiDocsUserStore users, ApiDocsAudit audit,
                            @Value("${swagger.username:}") String username,
                            @Value("${swagger.password:}") String password) {
        this.users = users;
        this.audit = audit;
        this.username = username == null ? "" : username.trim();
        this.password = password == null ? "" : password;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            if (users.count() > 0) return;
            if (username.isEmpty() || password.isEmpty()) {
                log.warn("API docs are locked: api_docs_users is empty. Set SWAGGER_USERNAME and SWAGGER_PASSWORD "
                        + "to create the first account, or insert one (see the api_docs_users notes).");
                return;
            }
            users.create(username, new BCryptPasswordEncoder().encode(password), "First API docs account", "bootstrap");
            audit.record(username, ApiDocsAudit.Event.USER_CREATED, null, "first account, from SWAGGER_USERNAME");
            log.info("API docs: created the first account '{}'", username);
        } catch (RuntimeException e) {
            log.warn("API docs bootstrap skipped: {}", e.getMessage());
        }
    }
}
