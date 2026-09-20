package com.ikonex.ibs_api.security.stepup;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method as requiring a fresh step-up verification token
 * in the {@code X-Step-Up-Token} header. Enforced by {@link StepUpRequestInterceptor}
 * (HTTP 428 Precondition Required when absent/invalid/expired).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface RequireStepUp {
}