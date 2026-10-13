package com.ikonex.ibs_api.domain.platformfee;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

/**
 * The platform's own row in {@code companies} (type PLATFORM_ENTITY; the database allows at
 * most one). It is not an internet provider. Its ledger is the ordinary ledger filed under
 * this row, which is what keeps the platform's books apart from every company's.
 * <p>
 * Looked up, never assumed: an installation names its own platform entity, and one that has
 * none simply keeps no platform books.
 * </p>
 */
@Component
@RequiredArgsConstructor
public class PlatformEntity {

    public static final String TYPE = "PLATFORM_ENTITY";

    private final JdbcTemplate jdbc;

    public record Ref(UUID id, String code, String name) { }

    /** {@code companies} carries no row security, so this reads the same from any scope. */
    public Optional<Ref> find() {
        return jdbc.query("SELECT id, code, name FROM companies WHERE entity_type = ? AND is_active LIMIT 1",
                rs -> rs.next()
                        ? Optional.of(new Ref(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)))
                        : Optional.<Ref>empty(), TYPE);
    }

    public boolean isPlatform(String companyCode) {
        return companyCode != null && find().map(ref -> ref.code().equalsIgnoreCase(companyCode.trim())).orElse(false);
    }
}
