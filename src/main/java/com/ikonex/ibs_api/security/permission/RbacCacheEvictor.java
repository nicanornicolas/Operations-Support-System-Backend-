package com.ikonex.ibs_api.security.permission;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Clears the {@link PermissionService} decision cache only after the surrounding
 * transaction commits. A plain {@code @CacheEvict} can run before commit, letting a
 * concurrent read re-cache a just-revoked permission from pre-commit rows.
 */
@Component
@RequiredArgsConstructor
public class RbacCacheEvictor {

    private final CacheManager cacheManager;

    /** Clear the permission cache after commit, or immediately when no transaction is active. */
    public void evictAfterCommit() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    clear();
                }
            });
        } else {
            clear();
        }
    }

    private void clear() {
        Cache cache = cacheManager.getCache(PermissionService.CACHE);
        if (cache != null) {
            cache.clear();
        }
    }
}
