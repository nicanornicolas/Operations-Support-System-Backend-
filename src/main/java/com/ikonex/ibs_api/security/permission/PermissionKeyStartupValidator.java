package com.ikonex.ibs_api.security.permission;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Startup assertion (mirrors {@code RoleKeysStartupValidator}): every declared
 * {@code @RequiresPermission.menu} must resolve to a {@code menu_items.permission_key}.
 * A typo'd menu would otherwise deny every caller once ENFORCE. Warns in SHADOW, fails
 * startup in ENFORCE; skipped entirely while OFF.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PermissionKeyStartupValidator {

    private final ApplicationContext applicationContext;
    private final PermissionService permissionService;
    private final RbacProperties rbacProperties;

    @EventListener(ApplicationReadyEvent.class)
    public void validate() {
        RbacProperties.Enforcement mode = rbacProperties.enforcement();
        if (mode == RbacProperties.Enforcement.OFF) {
            return;
        }
        if (mode == RbacProperties.Enforcement.ENFORCE && rbacProperties.enforceModules().isEmpty()) {
            log.warn("RBAC: rbac.enforcement=ENFORCE with no rbac.enforce-modules allowlist — only handlers annotated "
                    + "with @RequiresPermission are gated; unannotated endpoints are still allowed. Set "
                    + "rbac.enforce-modules to enforce a module (unannotated handlers in it are then denied).");
        }
        Set<String> declared = declaredMenuKeys();
        if (declared.isEmpty()) {
            return;
        }
        List<String> missing = declared.stream()
                .filter(menu -> !permissionService.menuExists(menu))
                .toList();
        if (missing.isEmpty()) {
            log.info("RBAC startup assertion passed: {} declared menu permission key(s)", declared.size());
            return;
        }
        String message = "RBAC: @RequiresPermission.menu keys with no menu_items.permission_key: " + missing;
        if (mode == RbacProperties.Enforcement.ENFORCE) {
            throw new IllegalStateException(message);
        }
        log.warn(message);
    }

    private Set<String> declaredMenuKeys() {
        Set<String> menus = new TreeSet<>();
        for (Object bean : applicationContext.getBeansWithAnnotation(RestController.class).values()) {
            collect(bean, menus);
        }
        for (Object bean : applicationContext.getBeansWithAnnotation(Controller.class).values()) {
            collect(bean, menus);
        }
        return menus;
    }

    private void collect(Object bean, Set<String> menus) {
        Class<?> type = AopUtils.getTargetClass(bean);
        RequiresPermission onType = AnnotatedElementUtils.findMergedAnnotation(type, RequiresPermission.class);
        if (onType != null) {
            menus.add(onType.menu());
        }
        for (Method method : ReflectionUtils.getAllDeclaredMethods(type)) {
            RequiresPermission onMethod =
                    AnnotatedElementUtils.findMergedAnnotation(method, RequiresPermission.class);
            if (onMethod != null) {
                menus.add(onMethod.menu());
            }
        }
    }
}
