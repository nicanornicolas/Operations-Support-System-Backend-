package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import org.springframework.core.task.TaskDecorator;

/**
 * Carries the company binding onto another thread and removes it when the work ends.
 * <ul>
 *   <li>{@link #propagating()}: {@code @Async} work runs with the binding of the request
 *       that submitted it.</li>
 *   <li>{@link #platform(String)}: work with no submitter (scheduled jobs) runs with
 *       platform scope unless it binds a company itself via {@link TenantRunner}.</li>
 * </ul>
 */
public final class TenantTaskDecorator implements TaskDecorator {

    private final String platformActor;

    private TenantTaskDecorator(String platformActor) {
        this.platformActor = platformActor;
    }

    public static TenantTaskDecorator propagating() {
        return new TenantTaskDecorator(null);
    }

    public static TenantTaskDecorator platform(String actor) {
        return new TenantTaskDecorator(actor);
    }

    @Override
    public Runnable decorate(Runnable task) {
        Binding submitted = TenantContext.current().orElse(null);
        Binding binding = submitted != null || platformActor == null
                ? submitted
                : new Binding(null, Scope.PLATFORM, platformActor, null, null);
        return () -> {
            Binding previous = TenantContext.current().orElse(null);
            TenantContext.bind(binding);
            try {
                task.run();
            } finally {
                TenantContext.bind(previous);
            }
        };
    }
}
