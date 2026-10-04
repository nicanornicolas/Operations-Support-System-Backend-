package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.security.permission.PermissionRequestInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers the RBAC catalog gate. It is inert while {@code rbac.enforcement=OFF}. */
@Configuration
@RequiredArgsConstructor
public class RbacWebMvcConfigurer implements WebMvcConfigurer {

    private final PermissionRequestInterceptor permissionRequestInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(permissionRequestInterceptor);
    }
}
