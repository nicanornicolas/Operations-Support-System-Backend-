package com.ikonex.ibs_api.platform.tenancy;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Finds the company of a user account before any work is done for it, and runs that work
 * under the company.
 * <p>
 * Sign-in, password reset and "which kind of account is this?" arrive with nobody signed
 * in, so with no company. Under row security such work sees no account at all. The account
 * named in the request is therefore looked up first (a short read in platform scope) and
 * the rest runs bound to that account's company. An account with no company (an investor's
 * login, a retired account) or an unknown name runs in platform scope, where only
 * company-less accounts can be written.
 * </p>
 * Plain JDBC on purpose: in a web request the persistence session keeps the first
 * connection it takes, together with the company bound when it was taken. This lookup uses
 * its own connection and gives it straight back (see {@code PaymentCallbackGateway}).
 */
@Component
@RequiredArgsConstructor
public class AccountCompanyLookup {

    private final JdbcTemplate jdbcTemplate;
    private final TenantRunner tenantRunner;

    public UUID byUsername(String username) {
        return blank(username) ? null : lookup("SELECT tenant_id FROM users WHERE username = ? LIMIT 1", username.trim());
    }

    public UUID byEmail(String email) {
        return blank(email) ? null : lookup("SELECT tenant_id FROM users WHERE email = ? ORDER BY idxno LIMIT 1", email.trim());
    }

    public UUID byUserId(Long idxno) {
        return idxno == null ? null : lookup("SELECT tenant_id FROM users WHERE idxno = ? LIMIT 1", idxno);
    }

    /** Company code of the account with this id, or null (no such account, or an account with no company). */
    public String companyCodeByUserId(Long idxno) {
        if (idxno == null) {
            return null;
        }
        return tenantRunner.callAsPlatform("account-company-lookup", () -> {
            List<String> found = jdbcTemplate.query(
                    "SELECT c.code FROM users u JOIN companies c ON c.id = u.tenant_id WHERE u.idxno = ? LIMIT 1",
                    (rs, row) -> rs.getString(1), idxno);
            return found.isEmpty() ? null : found.get(0);
        });
    }

    /**
     * Runs {@code work} for an account that is not signed in: under its company when it has
     * one, otherwise in platform scope. A caller who is already signed in keeps their own
     * binding.
     */
    public <T> T runForAccount(UUID accountCompany, String actor, Supplier<T> work) {
        if (TenantContext.current().isPresent()) {
            return work.get();
        }
        return accountCompany != null
                ? tenantRunner.callForTenant(accountCompany, actor, work)
                : tenantRunner.callAsPlatform(actor, work);
    }

    /**
     * Runs {@code work} bound to one company ({@code companyCode}), or in platform scope
     * when the record belongs to no company ({@code null}).
     * <p>
     * Used where a SYSADMIN names the company in the request body (creating a staff
     * account): the record must be written under ITS company, whatever is selected in the
     * switcher. When the request is already bound that way the work runs in place.
     * Otherwise it runs on another thread: a request's database connection keeps the
     * company it was first used under, so the same thread cannot switch.
     * </p>
     */
    public <T> T callUnder(String companyCode, String actor, Supplier<T> work) {
        UUID wanted = companyCode == null ? null : TenantRegistry.lookupId(companyCode);
        if (companyCode != null && wanted == null) {
            return work.get();                      // unknown company: let the work answer it
        }
        TenantContext.Binding current = TenantContext.current().orElse(null);
        boolean alreadyThere = current != null && (wanted == null
                ? current.scope() == TenantContext.Scope.PLATFORM
                : current.scope() == TenantContext.Scope.TENANT && wanted.equals(current.tenantId()));
        if (alreadyThere) {
            return work.get();
        }
        Supplier<T> bound = () -> wanted == null
                ? tenantRunner.callAsPlatform(actor, work)
                : tenantRunner.callForTenant(wanted, actor, work);
        // carries the signed-in user to the other thread; the company binding does NOT follow
        java.util.concurrent.Callable<T> task =
                new org.springframework.security.concurrent.DelegatingSecurityContextCallable<>(bound::get);
        java.util.concurrent.ExecutorService thread = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            return thread.submit(task).get();
        } catch (java.util.concurrent.ExecutionException e) {
            if (e.getCause() instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while " + actor, e);
        } finally {
            thread.shutdown();
        }
    }

    private UUID lookup(String sql, Object key) {
        return tenantRunner.callAsPlatform("account-company-lookup", () -> {
            List<UUID> found = jdbcTemplate.query(sql, (rs, row) -> rs.getObject(1, UUID.class), key);
            return found.isEmpty() ? null : found.get(0);
        });
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
