package com.ikonex.ibs_api.security.permission;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Keeps the SHADOW decisions of the permission gate. They used to live only in the
 * application log, which every deploy empties; the observation period is a full billing
 * cycle. Decisions are added up in memory (a request never waits for the database) and
 * written to {@code app.permission_shadow} once a minute, and once more on shutdown.
 * Losing the last minute on a crash is acceptable; refusing a request because of this
 * record is not, so nothing here throws.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PermissionShadowRecorder {

    /** Endpoint patterns x roles x decisions is a few thousand at most; this is a safety limit. */
    private static final int MAX_KINDS = 20_000;

    private final JdbcTemplate jdbcTemplate;
    private final Map<Kind, LongAdder> pending = new ConcurrentHashMap<>();

    record Kind(String role, String menu, String action, String decision, String method, String path) {
    }

    public void record(String role, String menu, Action action, boolean allowed, String method, String pathPattern) {
        try {
            Kind kind = new Kind(text(role), text(menu), action == null ? "-" : action.name(),
                    allowed ? "ALLOW" : "DENY", text(method), text(pathPattern));
            LongAdder counter = pending.get(kind);
            if (counter == null) {
                if (pending.size() >= MAX_KINDS) {
                    return;
                }
                counter = pending.computeIfAbsent(kind, key -> new LongAdder());
            }
            counter.increment();
        } catch (RuntimeException ex) {
            log.debug("RBAC_SHADOW decision not recorded: {}", ex.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${rbac.shadow-record.flush-ms:60000}")
    public void flush() {
        List<Object[]> rows = new ArrayList<>();
        List<Map.Entry<Kind, Long>> taken = new ArrayList<>();
        for (Map.Entry<Kind, LongAdder> entry : pending.entrySet()) {
            long times = entry.getValue().sumThenReset();
            if (times > 0) {
                Kind kind = entry.getKey();
                rows.add(new Object[] {kind.role(), kind.menu(), kind.action(), kind.decision(), kind.method(),
                        kind.path(), times});
                taken.add(Map.entry(kind, times));
            }
        }
        if (rows.isEmpty()) {
            return;
        }
        try {
            jdbcTemplate.batchUpdate("""
                    INSERT INTO app.permission_shadow AS s
                           (role_code, menu, action, decision, http_method, path, times)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (role_code, menu, action, decision, http_method, path)
                    DO UPDATE SET times = s.times + EXCLUDED.times, last_seen = now()
                    """, rows);
        } catch (RuntimeException ex) {
            // put the counts back: the next flush tries again
            taken.forEach(entry -> pending.computeIfAbsent(entry.getKey(), key -> new LongAdder()).add(entry.getValue()));
            log.warn("RBAC_SHADOW record not written, will retry: {}", ex.getMessage());
        }
    }

    @PreDestroy
    void flushOnShutdown() {
        try {
            flush();
        } catch (RuntimeException ignored) {
            // the database may already be gone
        }
    }

    private static String text(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
