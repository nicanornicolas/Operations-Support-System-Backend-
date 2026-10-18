package com.ikonex.ibs_api.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.task.TaskSchedulingAutoConfiguration;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** With both schedulers defined, a job lands on the scheduler it names and every other job on the default one. */
class SchedulingConfigContextTest {

    static class Jobs {
        final CountDownLatch ran = new CountDownLatch(2);
        final Set<String> routerThreads = ConcurrentHashMap.newKeySet();
        final Set<String> defaultThreads = ConcurrentHashMap.newKeySet();

        @Scheduled(scheduler = SchedulingConfig.ROUTER_IO_SCHEDULER, fixedDelay = 60_000)
        public void routerJob() {
            routerThreads.add(Thread.currentThread().getName());
            ran.countDown();
        }

        @Scheduled(fixedDelay = 60_000)
        public void businessJob() {
            defaultThreads.add(Thread.currentThread().getName());
            ran.countDown();
        }
    }

    static final AtomicInteger customized = new AtomicInteger();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(TaskSchedulingAutoConfiguration.class))
            .withUserConfiguration(SchedulingConfig.class)
            .withBean(Jobs.class)
            .withBean(ThreadPoolTaskSchedulerCustomizer.class, () -> scheduler -> customized.incrementAndGet());

    @Test
    void eachJobRunsOnItsOwnSchedulerAndBothGetTheCustomizer() {
        customized.set(0);
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBeansOfType(ThreadPoolTaskScheduler.class))
                    .containsOnlyKeys("taskScheduler", SchedulingConfig.ROUTER_IO_SCHEDULER);
            assertThat(context.getBean("taskScheduler", ThreadPoolTaskScheduler.class).getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(1);
            assertThat(context.getBean(SchedulingConfig.ROUTER_IO_SCHEDULER, ThreadPoolTaskScheduler.class)
                    .getScheduledThreadPoolExecutor().getCorePoolSize()).isEqualTo(4);

            Jobs jobs = context.getBean(Jobs.class);
            assertThat(jobs.ran.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(jobs.routerThreads).allMatch(name -> name.startsWith("router-io-"));
            assertThat(jobs.defaultThreads).allMatch(name -> name.startsWith("scheduling-"));
            assertThat(customized.get()).isEqualTo(2); // tenancy's platform-scope decorator reaches both
        });
    }

    @Test
    void noSchedulersWhenSchedulingIsOff() {
        runner.withPropertyValues("ibs.scheduling.enabled=false").run(context ->
                assertThat(context.getBeansOfType(ThreadPoolTaskScheduler.class)).isEmpty());
    }
}
