package com.ikonex.ibs_api.platform.tenancy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an action that changes data which belongs to the platform, not to one company:
 * creating a company or its payment account, sign-in and session actions, roles and menus,
 * shared reference data. It is the only kind of change a SYSADMIN may make while viewing
 * all companies; every other change needs a selected company ({@link CompanyRequiredInterceptor}).
 * <p>
 * Adding this annotation widens what can be written without a company: say why in
 * {@link #value()}, and expect the change to be reviewed.
 * </p>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface PlatformWrite {

    /** Why this action belongs to the platform and not to a company. */
    String value();
}
