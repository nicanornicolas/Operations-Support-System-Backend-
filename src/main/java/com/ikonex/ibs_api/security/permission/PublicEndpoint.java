package com.ikonex.ibs_api.security.permission;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a handler that is genuinely reachable without a role/catalog gate
 * (auth login, hotspot captive-portal, payment callbacks, ...). {@code value} is the
 * human reason (method + surface); the ArchUnit UNGATED guard requires every
 * controller method to carry {@code @PreAuthorize}, {@code @RequiresPermission}, or this.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface PublicEndpoint {
    String value();
}
