package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.persistence.EntityManagerFactory;
import lombok.RequiredArgsConstructor;
import org.hibernate.engine.spi.SessionImplementor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.sql.Connection;
import java.util.Objects;
import java.util.Optional;

/**
 * Makes a wrong company switch fail loudly.
 * <p>
 * Inside a web request the persistence session takes one database connection at its first
 * query and keeps it, with the company bound at that moment, until the request ends. A
 * later switch to another company ({@link TenantRunner}) would change nothing on that
 * connection: the work would run, silently, under the first company. This guard refuses
 * such a switch instead. Bind the company before the request's first query (a servlet
 * filter), look things up with plain JDBC, or do the work on another thread.
 * </p>
 * Background threads are not checked: each of their transactions takes its own connection.
 */
@Component
@RequiredArgsConstructor
public class TenantSwitchGuard {

    /** Static handle for {@link TenantRunner}, which is also built by hand in unit tests. */
    private static volatile TenantSwitchGuard instance;

    private final ObjectProvider<EntityManagerFactory> entityManagerFactory;

    @PostConstruct
    void publishInstance() {
        instance = this;
    }

    @PreDestroy
    void unpublishInstance() {
        if (instance == this) {
            instance = null;
        }
    }

    /** Called before a binding is replaced on the current thread. No guard published = no check. */
    static void beforeSwitch(Binding next) {
        TenantSwitchGuard guard = instance;
        if (guard != null) {
            guard.verify(next);
        }
    }

    void verify(Binding next) {
        if (!onWebRequestThread()) {
            return;
        }
        Optional<Binding> pinned = bindingOfRequestConnection();
        if (pinned == null || sameCompany(pinned.orElse(null), next)) {
            return;
        }
        throw new IllegalStateException("Company switch refused: this request's database connection is already "
                + "in use for " + describe(pinned.orElse(null)) + " and cannot change to " + describe(next)
                + ". Bind the company before the request's first query, or run the work on another thread.");
    }

    protected boolean onWebRequestThread() {
        return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes;
    }

    /**
     * The binding the request's persistence session took its connection with: null when the
     * session holds no connection yet (a switch is still safe) or bindings are not sent to
     * this database, an empty Optional when the connection was taken with no binding.
     */
    protected Optional<Binding> bindingOfRequestConnection() {
        EntityManagerFactory factory = entityManagerFactory.getIfAvailable();
        if (factory == null
                || !(TransactionSynchronizationManager.getResource(factory) instanceof EntityManagerHolder holder)) {
            return null;
        }
        try {
            SessionImplementor session = holder.getEntityManager().unwrap(SessionImplementor.class);
            if (!session.getJdbcCoordinator().getLogicalConnection().isPhysicallyConnected()) {
                return null;
            }
            Connection connection = session.getJdbcCoordinator().getLogicalConnection().getPhysicalConnection();
            return TenantAwareDataSource.bindingAtCheckout(connection);   // null when not tracked: no check
        } catch (RuntimeException ex) {
            return null;   // no usable session: nothing is pinned
        }
    }

    private static boolean sameCompany(Binding a, Binding b) {
        return Objects.equals(a == null ? null : a.tenantId(), b == null ? null : b.tenantId())
                && Objects.equals(a == null ? null : a.scope(), b == null ? null : b.scope());
    }

    private static String describe(Binding binding) {
        return binding == null ? "no company" : binding.scope() + (binding.tenantId() == null ? "" : " " + binding.tenantId());
    }
}
