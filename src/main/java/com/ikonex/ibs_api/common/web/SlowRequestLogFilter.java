package com.ikonex.ibs_api.common.web;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.sql.DataSource;
import java.io.IOException;

/**
 * Logs every request slower than the threshold with its path, status, time and the
 * connection pool's state at the end, under the request's id (the "Ref" the screens show).
 * A slow request that still answered left no trace at all, so "Request timed out" on the
 * dashboards could not be traced to the request or to a pool that had run dry (19 Oct).
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1) // just after RequestIdFilter, so the id is in the log line
public class SlowRequestLogFilter extends OncePerRequestFilter {

    private final ObjectProvider<DataSource> dataSource;
    private final long thresholdMs;
    private volatile HikariPoolMXBean pool;

    public SlowRequestLogFilter(ObjectProvider<DataSource> dataSource,
                                @Value("${ibs.web.slow-request-ms:3000}") long thresholdMs) {
        this.dataSource = dataSource;
        this.thresholdMs = thresholdMs;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        long start = System.nanoTime();
        try {
            chain.doFilter(request, response);
        } finally {
            long ms = (System.nanoTime() - start) / 1_000_000;
            // a stream answers at once and then runs on; its start is not slow
            if (ms >= thresholdMs && !request.isAsyncStarted()) {
                log.warn("SLOW_REQUEST {} ms {} {} status={} {}", ms, request.getMethod(),
                        request.getRequestURI(), response.getStatus(), poolState());
            }
        }
    }

    String poolState() {
        HikariPoolMXBean bean = pool();
        if (bean == null) {
            return "pool=unknown";
        }
        return "pool active=" + bean.getActiveConnections() + " idle=" + bean.getIdleConnections()
                + " waiting=" + bean.getThreadsAwaitingConnection() + " total=" + bean.getTotalConnections();
    }

    private HikariPoolMXBean pool() {
        if (pool == null) {
            try {
                DataSource ds = dataSource.getIfAvailable();
                if (ds != null && ds.isWrapperFor(HikariDataSource.class)) {
                    pool = ds.unwrap(HikariDataSource.class).getHikariPoolMXBean();
                }
            } catch (Exception ignored) {
                // not a Hikari pool, or not started yet
            }
        }
        return pool;
    }
}
