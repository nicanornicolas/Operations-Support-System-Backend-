package com.ikonex.ibs_api.security.permission;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares the {@code menu_items.permission_key} and catalog action an endpoint needs.
 * In {@code ENFORCE} a missing catalog row denies the caller; in {@code SHADOW} the
 * decision is logged and the request is allowed. Keep the existing {@code @PreAuthorize}
 * as the outer role gate for defence in depth.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface RequiresPermission {
    String menu();

    Action action() default Action.AUTO;

    String denialCode() default "ACCESS_DENIED";
}
