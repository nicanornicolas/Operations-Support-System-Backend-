package com.ikonex.ibs_api.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Stable permission identifier for endpoint audit and permission-service integration. */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface PermissionKey {
    String value();
    String denialCode() default "ACCESS_DENIED";
}
