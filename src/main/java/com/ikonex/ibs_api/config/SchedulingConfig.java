package com.ikonex.ibs_api.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Turns every {@code @Scheduled} job on or off in one place.
 * <p>
 * Off ({@code ibs.scheduling.enabled=false}) when the app runs against a copy of
 * production data: those jobs disconnect PPPoE users, push CoA to routers, send SMS,
 * query Daraja and post investor billing, and a stale copy would do that to real
 * customers. Defaults to on, so deployed environments are unchanged.
 * </p>
 */
@Slf4j
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "ibs.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class SchedulingConfig {

    public SchedulingConfig() {
        log.info("[Scheduling] @Scheduled jobs enabled (ibs.scheduling.enabled=true)");
    }
}
