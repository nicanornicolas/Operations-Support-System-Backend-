package com.ikonex.ibs_api.config;

import jakarta.persistence.EntityManagerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Open-in-view for every request except the live streams (spring.jpa.open-in-view=false
 * turns off Spring Boot's own registration, which cannot leave paths out).
 *
 * <p>Open-in-view keeps the database connection a request first used until the request
 * ends, and a stream ends only when the browser leaves, or never when its end goes
 * unnoticed. Each open router monitor held one of the pool's ten connections for as long
 * as it was open, and the monitor page reopens its stream every 75 s while a router is
 * silent, so the dashboards waited for a connection and timed out (19 Oct). Without
 * open-in-view a stream's queries each borrow a connection and return it at once.
 */
@Configuration
public class OpenInViewConfig implements WebMvcConfigurer {

    static final String[] STREAMS = {
            "/api/v1/network/monitoring/router/*/live",
            "/api/v1/bulk-alerts/inbox/stream",
    };

    private final ObjectProvider<EntityManagerFactory> entityManagerFactory;

    public OpenInViewConfig(ObjectProvider<EntityManagerFactory> entityManagerFactory) {
        this.entityManagerFactory = entityManagerFactory;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        EntityManagerFactory factory = entityManagerFactory.getIfAvailable();
        if (factory == null) {
            return; // web slice tests without JPA
        }
        OpenEntityManagerInViewInterceptor interceptor = new OpenEntityManagerInViewInterceptor();
        interceptor.setEntityManagerFactory(factory);
        // first, so the other interceptors' reads run in the request's persistence session as before
        registry.addWebRequestInterceptor(interceptor)
                .excludePathPatterns(STREAMS)
                .order(Ordered.HIGHEST_PRECEDENCE);
    }
}
