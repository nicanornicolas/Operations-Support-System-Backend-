package com.ikonex.ibs_api.radius.service;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.PreparedStatement;
import java.util.Collection;
import java.util.Objects;

/**
 * Login entries (radcheck, radreply, radusergroup) of a username belong to one company:
 * the one that wrote them last. A username can move, when a device or phone buys from a
 * second company.
 * <p>
 * Call {@link #claim} before rewriting a username's entries ("delete, then insert"). It
 * moves the username's existing entries to the company the work is bound to. Under row
 * security (wave 7, stage 7.3) the delete would otherwise not see the other company's
 * entries, and the insert would collide with them: radcheck allows one row per username
 * and setting.
 * </p>
 * Do not claim before a delete alone: a company clearing an expired entry must not remove
 * the entry the customer now has with another company.
 */
public final class RadiusLoginEntries {

    private RadiusLoginEntries() {
    }

    /** Does nothing when no company is bound (platform work keeps entries where they are). */
    public static void claim(JdbcTemplate jdbcTemplate, Collection<String> usernames) {
        String[] names = usernames == null ? new String[0]
                : usernames.stream().filter(Objects::nonNull).distinct().toArray(String[]::new);
        if (names.length == 0) {
            return;
        }
        jdbcTemplate.query(connection -> {
            PreparedStatement statement = connection.prepareStatement("SELECT app.radius_claim_usernames(?)");
            statement.setArray(1, connection.createArrayOf("text", names));
            return statement;
        }, resultSet -> null);
    }
}
