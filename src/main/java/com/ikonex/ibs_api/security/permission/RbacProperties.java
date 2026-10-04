package com.ikonex.ibs_api.security.permission;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** {@code rbac.*} rollout switches. Default {@code OFF}: the gate is inert until flipped. */
@Component
public class RbacProperties {

    public enum Enforcement { OFF, SHADOW, ENFORCE }

    @Value("${rbac.enforcement:OFF}")
    private String enforcement = "OFF";

    @Value("${rbac.enforce-modules:}")
    private String enforceModules = "";

    /**
     * Strict parse: an unrecognized value is a configuration error, never a silent
     * downgrade to {@code OFF} (which would disable the gate while reporting normal
     * startup). {@link #validateOnStartup()} fails the application context on a typo.
     */
    public Enforcement enforcement() {
        String raw = enforcement == null ? "OFF" : enforcement.trim().toUpperCase(Locale.ROOT);
        try {
            return Enforcement.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(
                    "Invalid rbac.enforcement='" + enforcement + "'. Expected one of OFF, SHADOW, ENFORCE.", e);
        }
    }

    @PostConstruct
    void validateOnStartup() {
        enforcement();
    }

    /**
     * Optional module allowlist for a staged ENFORCE flip. When non-empty, only the
     * listed modules are enforced (and unannotated handlers in them are denied); other
     * modules stay ungated. When empty, only handlers carrying {@code @RequiresPermission}
     * are enforced.
     */
    public List<String> enforceModules() {
        if (enforceModules == null || enforceModules.isBlank()) {
            return List.of();
        }
        return Arrays.stream(enforceModules.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}
