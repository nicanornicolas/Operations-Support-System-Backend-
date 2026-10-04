package com.ikonex.ibs_api.platform.tenancy;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.task.ThreadPoolTaskSchedulerCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import javax.sql.DataSource;

/** Wires the company binding into database connections and scheduled jobs (tenancy R2, Tier 3.1). */
@Slf4j
@Configuration
public class TenancyConfig {

    public static final String MODE_PROPERTY = "tenancy.strict-binding";

    /**
     * Wraps every DataSource so each connection is told the caller's company. Static, and
     * resolves its collaborators lazily, so it does not force other beans to start early.
     */
    @Bean
    public static BeanPostProcessor tenantAwareDataSourcePostProcessor(Environment environment,
                                                                       BeanFactory beanFactory) {
        // an invalid value stops the app here, at startup
        TenantBindingMode mode = TenantBindingMode.parse(environment.getProperty(MODE_PROPERTY, "LOG"));
        log.info("[Tenancy] {}={}", MODE_PROPERTY, mode);
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if (bean instanceof DataSource dataSource && !(bean instanceof TenantAwareDataSource)) {
                    return new TenantAwareDataSource(dataSource, mode,
                            () -> beanFactory.getBeanProvider(TenantBindingMonitor.class).getIfAvailable());
                }
                return bean;
            }
        };
    }

    /** Scheduled jobs start with platform scope; a job narrows to one company with TenantRunner. */
    @Bean
    public ThreadPoolTaskSchedulerCustomizer tenantSchedulerCustomizer() {
        return scheduler -> scheduler.setTaskDecorator(TenantTaskDecorator.platform("system:scheduler"));
    }
}
