package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.network.lanwatch.LanWatchScanner;
import com.ikonex.ibs_api.network.monitoring.scheduler.RouterHealthScheduler;
import com.ikonex.ibs_api.networkdevice.scheduler.DeviceHealthScheduler;
import com.ikonex.ibs_api.networkdiscovery.scheduler.RouterDiscoveryScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The jobs that log in to routers run on their own scheduler, away from the business jobs. */
class RouterJobsSchedulerTest {

    @Test
    void routerPollingJobsUseTheRouterScheduler() {
        List<Class<?>> routerJobs = List.of(RouterHealthScheduler.class, DeviceHealthScheduler.class,
                RouterDiscoveryScheduler.class, LanWatchScanner.class);
        for (Class<?> job : routerJobs) {
            List<Scheduled> scheduled = Arrays.stream(job.getDeclaredMethods())
                    .map((Method m) -> m.getAnnotation(Scheduled.class))
                    .filter(a -> a != null)
                    .toList();
            assertThat(scheduled).as(job.getSimpleName()).isNotEmpty();
            assertThat(scheduled).as(job.getSimpleName())
                    .allSatisfy(a -> assertThat(a.scheduler()).isEqualTo(SchedulingConfig.ROUTER_IO_SCHEDULER));
        }
    }
}
