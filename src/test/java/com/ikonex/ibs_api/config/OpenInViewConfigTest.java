package com.ikonex.ibs_api.config;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.handler.MappedInterceptor;
import org.springframework.web.util.ServletRequestPathUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class OpenInViewConfigTest {

    /** Exposes the registered interceptors, which InterceptorRegistry keeps protected. */
    static class Registry extends InterceptorRegistry {
        List<Object> registered() {
            return getInterceptors();
        }
    }

    private MappedInterceptor registeredInterceptor() {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("entityManagerFactory", mock(EntityManagerFactory.class));
        Registry registry = new Registry();
        new OpenInViewConfig(beans.getBeanProvider(EntityManagerFactory.class)).addInterceptors(registry);
        assertThat(registry.registered()).hasSize(1);
        return (MappedInterceptor) registry.registered().get(0);
    }

    private static MockHttpServletRequest get(String path) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setServletPath(path);
        ServletRequestPathUtils.parseAndCache(request); // as the dispatcher does before matching
        return request;
    }

    @Test
    void everyOrdinaryRequestKeepsOpenInView() {
        MappedInterceptor interceptor = registeredInterceptor();

        assertThat(interceptor.matches(get("/api/v1/dashboard/operations-cockpit"))).isTrue();
        assertThat(interceptor.matches(get("/api/v1/network/monitoring/router/12/latest"))).isTrue();
        assertThat(interceptor.matches(get("/api/v1/bulk-alerts/inbox"))).isTrue();
    }

    @Test
    void theLiveStreamsAreLeftOutSoTheyHoldNoConnection() {
        MappedInterceptor interceptor = registeredInterceptor();

        assertThat(interceptor.matches(get("/api/v1/network/monitoring/router/12/live"))).isFalse();
        assertThat(interceptor.matches(get("/api/v1/bulk-alerts/inbox/stream"))).isFalse();
    }

    @Test
    void nothingIsRegisteredWithoutJpa() {
        Registry registry = new Registry();
        new OpenInViewConfig(new StaticListableBeanFactory().getBeanProvider(EntityManagerFactory.class))
                .addInterceptors(registry);

        assertThat(registry.registered()).isEmpty();
    }
}
