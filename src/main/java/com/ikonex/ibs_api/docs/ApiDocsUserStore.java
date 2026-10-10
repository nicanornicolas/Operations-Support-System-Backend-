package com.ikonex.ibs_api.docs;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Accounts allowed to open the API documentation (table api_docs_users). */
@Repository
public class ApiDocsUserStore {

    public record DocsUser(long id, String username, String passwordHash, boolean active,
                           int failedAttempts, Instant lockedUntil) {}

    private final JdbcTemplate jdbc;

    public ApiDocsUserStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<DocsUser> find(String username) {
        List<DocsUser> rows = jdbc.query("""
                SELECT id, username, password_hash, active, failed_attempts, locked_until
                  FROM api_docs_users WHERE lower(username) = lower(?)""",
                (rs, i) -> {
                    Timestamp locked = rs.getTimestamp("locked_until");
                    return new DocsUser(rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"),
                            rs.getBoolean("active"), rs.getInt("failed_attempts"),
                            locked == null ? null : locked.toInstant());
                }, username);
        return rows.stream().findFirst();
    }

    public void loginSucceeded(long id) {
        jdbc.update("""
                UPDATE api_docs_users
                   SET failed_attempts = 0, locked_until = NULL, last_login_at = now(), updated_at = now()
                 WHERE id = ?""", id);
    }

    /**
     * Counts a wrong password and locks the account for {@code lockMinutes} once {@code maxAttempts} is reached.
     * After a lock has run out, counting starts again from 1.
     * @return the number of consecutive failures now recorded
     */
    public int loginFailed(long id, int maxAttempts, int lockMinutes) {
        List<Integer> n = jdbc.query("""
                UPDATE api_docs_users u
                   SET failed_attempts = x.next,
                       locked_until = CASE WHEN x.next >= ? THEN now() + make_interval(mins => ?) ELSE NULL END,
                       updated_at = now()
                  FROM (SELECT id,
                               CASE WHEN locked_until IS NOT NULL AND locked_until < now() THEN 1
                                    ELSE failed_attempts + 1 END AS next
                          FROM api_docs_users WHERE id = ?) x
                 WHERE u.id = x.id
                RETURNING u.failed_attempts""",
                (rs, i) -> rs.getInt(1), maxAttempts, lockMinutes, id);
        return n.isEmpty() ? 0 : n.get(0);
    }

    public long count() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM api_docs_users", Long.class);
        return n == null ? 0 : n;
    }

    public void create(String username, String passwordHash, String fullName, String createdBy) {
        jdbc.update("""
                INSERT INTO api_docs_users (username, password_hash, full_name, created_by)
                VALUES (?, ?, ?, ?)""", username, passwordHash, fullName, createdBy);
    }
}
