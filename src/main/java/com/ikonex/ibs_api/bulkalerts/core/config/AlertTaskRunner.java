package com.ikonex.ibs_api.bulkalerts.core.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

import java.util.concurrent.RejectedExecutionException;

/**
 * The module's private thread pool for background work (event handling,
 * queueing campaigns). Deliberately NOT exposed as a Spring Executor bean:
 * doing so would replace Spring Boot's default task executor used by the rest
 * of the application.
 */
@Slf4j
@Component
public class AlertTaskRunner implements DisposableBean {

    private final ThreadPoolTaskExecutor executor;

    public AlertTaskRunner() {
        executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(1000);
        executor.setThreadNamePrefix("bulk-alert-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.initialize();
    }

    /**
     * Runs the task in the background. Failures are logged, never propagated,
     * so alert problems can never break the caller (e.g. a payment callback).
     */
    public void run(String description, Runnable task) {
        try {
            executor.execute(() -> {
                try {
                    task.run();
                } catch (Exception e) {
                    log.error("[BulkAlerts] Background task failed: {}", description, e);
                }
            });
        } catch (RejectedExecutionException e) {
            log.error("[BulkAlerts] Background queue full, dropped task: {}", description);
        }
    }

    @Override
    public void destroy() {
        executor.shutdown();
    }
}
