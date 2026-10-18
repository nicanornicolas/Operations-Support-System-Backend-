package com.ikonex.ibs_api.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Turns every {@code @Scheduled} job on or off in one place.
 * <p>
 * Off ({@code ibs.scheduling.enabled=false}) when the app runs against a copy of
 * production data: those jobs disconnect PPPoE users, push CoA to routers, send SMS,
 * query Daraja and post investor billing, and a stale copy would do that to real
 * customers. Defaults to on, so deployed environments are unchanged.
 * </p>
 * <p>
 * Two schedulers. Jobs that log in to routers run on {@value #ROUTER_IO_SCHEDULER}, so a router
 * that is slow to answer (up to the 10 s connection timeout each) cannot hold up the business
 * jobs: on one shared thread, production saw telemetry start late by up to 4 minutes, and RADIUS
 * ingest, payment sweeps and SMS waited behind it. Every other job stays on the single-thread
 * {@code taskScheduler}, so business jobs still never run at the same time as each other.
 * Both are built from Boot's builder, so the tenancy customizer (platform scope) applies to each.
 * </p>
 */
@Slf4j
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ibs.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {

    public static final String ROUTER_IO_SCHEDULER = "routerIoScheduler";

    public SchedulingConfig() {
        log.info("[Scheduling] @Scheduled jobs enabled (ibs.scheduling.enabled=true)");
    }

    /** The default scheduler, by name: every {@code @Scheduled} job without a {@code scheduler} runs here. */
    @Bean(name = "taskScheduler")
    public ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.poolSize(1).threadNamePrefix("scheduling-").build();
    }

    @Bean(name = ROUTER_IO_SCHEDULER)
    public ThreadPoolTaskScheduler routerIoScheduler(ThreadPoolTaskSchedulerBuilder builder,
                                                     @Value("${ibs.scheduling.router-io.pool-size:4}") int poolSize) {
        log.info("[Scheduling] router jobs on their own scheduler, {} threads", poolSize);
        return builder.poolSize(poolSize).threadNamePrefix("router-io-").build();
    }
}
