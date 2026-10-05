package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.datasource.DelegatingDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.function.Supplier;

/**
 * Tells the database which company the current work belongs to (tenancy R2, blueprint 13.8).
 * <p>
 * Every time a connection leaves the pool, the thread's {@link TenantContext} binding is
 * written to the settings {@code app.tenant_id}, {@code app.scope} and
 * {@code app.investor_id}. The database reads them through {@code app.tenant_id()} (company
 * of a new record that names none) and, from R3, row-level security.
 * </p>
 * <p>
 * Done at the connection, not in the transaction manager, because many read paths run
 * without a transaction and would otherwise reach the database with no company. The
 * settings are written on EVERY checkout, empty when nothing is bound, so a pooled
 * connection can never carry the previous caller's company.
 * </p>
 */
@Slf4j
public class TenantAwareDataSource extends DelegatingDataSource {

    private static final String BIND_SQL =
            "SELECT set_config('app.tenant_id', ?, false), set_config('app.scope', ?, false), "
                    + "set_config('app.investor_id', ?, false)";

    /**
     * Which binding each connection in use was handed out with. Weak keys: an entry lasts
     * only as long as the pool's handle for that checkout. Read by {@link TenantSwitchGuard}.
     */
    private static final java.util.Map<Connection, java.util.Optional<Binding>> CHECKOUTS =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * The binding {@code connection} was handed out with (empty: handed out unbound); null
     * when the connection is not tracked (binding switched OFF, or not PostgreSQL).
     */
    static java.util.Optional<Binding> bindingAtCheckout(Connection connection) {
        return connection == null ? null : CHECKOUTS.get(connection);
    }

    private final TenantBindingMode mode;
    private final Supplier<TenantBindingMonitor> monitor;
    /** null until the first connection; the settings exist on PostgreSQL only (tests run on H2). */
    private volatile Boolean postgres;

    public TenantAwareDataSource(DataSource target, TenantBindingMode mode, Supplier<TenantBindingMonitor> monitor) {
        super(target);
        this.mode = mode;
        this.monitor = monitor;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return bind(super.getConnection());
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        return bind(super.getConnection(username, password));
    }

    private boolean isPostgres(Connection connection) throws SQLException {
        Boolean known = postgres;
        if (known == null) {
            known = "PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName());
            postgres = known;
            if (!known) {
                log.info("[Tenancy] database is not PostgreSQL; the company binding is not sent to it");
            }
        }
        return known;
    }

    private Connection bind(Connection connection) throws SQLException {
        if (mode == TenantBindingMode.OFF) {
            return connection;
        }
        Binding binding = TenantContext.current().orElse(null);
        try {
            if (!isPostgres(connection)) {
                return connection;
            }
            if (binding == null) {
                TenantBindingMonitor m = monitor.get();
                if (m != null) {
                    m.recordUnbound();
                    if (mode == TenantBindingMode.ENFORCE && m.isEnforcing()) {
                        throw new SQLException("No company is bound to this work (tenancy.strict-binding=ENFORCE).");
                    }
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(BIND_SQL)) {
                statement.setString(1, binding == null || binding.tenantId() == null ? "" : binding.tenantId().toString());
                statement.setString(2, binding == null || binding.scope() == null ? "" : binding.scope().name());
                statement.setString(3, binding == null || binding.investorId() == null ? "" : binding.investorId().toString());
                statement.execute();
            }
            CHECKOUTS.put(connection, java.util.Optional.ofNullable(binding));
            if (binding != null && log.isDebugEnabled()) {
                log.debug("TENANCY_BIND scope={} tenant={} actor={}", binding.scope(), binding.tenantId(), binding.actor());
            }
            return connection;
        } catch (SQLException | RuntimeException ex) {
            // Never hand out a connection whose company is unknown: it could still carry
            // the previous caller's.
            try {
                connection.close();
            } catch (SQLException ignored) {
                // the original failure is the one worth reporting
            }
            throw ex;
        }
    }
}
