package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.security.permission.PermissionRequestInterceptor;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Registers the RBAC catalog gate (inert while {@code rbac.enforcement=OFF}) and the
 * "writes need a selected company" check.
 */
@Configuration
@RequiredArgsConstructor
public class RbacWebMvcConfigurer implements WebMvcConfigurer {

    private final PermissionRequestInterceptor permissionRequestInterceptor;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyRequiredInterceptor companyRequiredInterceptor;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(permissionRequestInterceptor);
        // a SYSADMIN viewing all companies may only change platform data (tenancy D-08)
        registry.addInterceptor(companyRequiredInterceptor);
    }
}
