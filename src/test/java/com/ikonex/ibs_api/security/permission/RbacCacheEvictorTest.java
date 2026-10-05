package com.ikonex.ibs_api.security.permission;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RbacCacheEvictorTest {

    private final CacheManager cacheManager = mock(CacheManager.class);
    private final Cache cache = mock(Cache.class);
    private final RbacCacheEvictor evictor = new RbacCacheEvictor(cacheManager);

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void clearsImmediatelyWhenNoTransactionIsActive() {
        when(cacheManager.getCache(PermissionService.CACHE)).thenReturn(cache);

        evictor.evictAfterCommit();

        verify(cache).clear();
    }

    @Test
    void defersClearUntilAfterCommit() {
        when(cacheManager.getCache(PermissionService.CACHE)).thenReturn(cache);
        TransactionSynchronizationManager.initSynchronization();

        evictor.evictAfterCommit();
        verify(cache, never()).clear();

        TransactionSynchronizationManager.getSynchronizations()
                .forEach(TransactionSynchronization::afterCommit);
        verify(cache).clear();
    }
}
