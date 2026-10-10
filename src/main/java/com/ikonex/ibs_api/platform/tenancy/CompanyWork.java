package com.ikonex.ibs_api.platform.tenancy;

import lombok.RequiredArgsConstructor;
import org.springframework.security.concurrent.DelegatingSecurityContextCallable;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Runs a piece of work bound to one company (or to platform scope), from wherever it is
 * called.
 * <p>
 * Under row security a record can only be written by work bound to its own company, and
 * platform scope reads everything but writes nothing. A SYSADMIN acting on one company's
 * record from "all companies" (record a fee payment, change a company's fee terms, create a
 * staff account) therefore has to do the write under that company.
 * </p>
 * In a web request, or inside an open transaction, the database connection keeps the company
 * it was first used under, so the same thread cannot switch: the work then runs on a
 * short-lived thread of its own, carrying the signed-in user. Otherwise it switches in place.
 */
@Component
@RequiredArgsConstructor
public class CompanyWork {

    private final TenantRunner tenantRunner;

    /** {@code tenantId} null = platform scope. */
    public <T> T callUnder(UUID tenantId, String actor, Supplier<T> work) {
        TenantContext.Binding current = TenantContext.current().orElse(null);
        boolean alreadyThere = current != null && (tenantId == null
                ? current.scope() == TenantContext.Scope.PLATFORM
                : current.scope() == TenantContext.Scope.TENANT && tenantId.equals(current.tenantId()));
        if (alreadyThere) {
            return work.get();
        }
        Supplier<T> bound = () -> tenantId == null
                ? tenantRunner.callAsPlatform(actor, work)
                : tenantRunner.callForTenant(tenantId, actor, work);
        // A connection already in use (a web request's, or an open transaction's) keeps the
        // company it was taken under: then the work needs a thread, and a connection, of its own.
        boolean connectionPinned = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes
                || org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive();
        if (!connectionPinned) {
            return bound.get();
        }
        Callable<T> task = new DelegatingSecurityContextCallable<>(bound::get);
        ExecutorService thread = Executors.newSingleThreadExecutor();
        try {
            return thread.submit(task).get();
        } catch (ExecutionException e) {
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

    public void runUnder(UUID tenantId, String actor, Runnable work) {
        callUnder(tenantId, actor, () -> {
            work.run();
            return null;
        });
    }
}
