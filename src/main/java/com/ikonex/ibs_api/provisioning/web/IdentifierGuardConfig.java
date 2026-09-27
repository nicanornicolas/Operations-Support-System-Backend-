package com.ikonex.ibs_api.provisioning.web;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class IdentifierGuardConfig implements WebMvcConfigurer {

    private final IdentifierGuardInterceptor identifierGuardInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(identifierGuardInterceptor)
                .addPathPatterns(
                        "/api/v1/network-routers/*",
                        "/api/v1/network-routers/*/action",
                        "/api/v1/network/monitoring/router/*/*",
                        "/api/v1/network-devices/*",
                        "/api/v1/network-devices/*/*",
                        "/api/v1/network-devices/*/tunnel/*");
    }
}
