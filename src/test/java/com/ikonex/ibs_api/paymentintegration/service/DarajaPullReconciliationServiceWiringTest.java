package com.ikonex.ibs_api.paymentintegration.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import java.lang.reflect.Constructor;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the Spring wiring of {@link DarajaPullReconciliationService}.
 *
 * Why this test exists: that class carries two constructors — the Spring one and a
 * package-private clock seam — and with neither marked {@code @Autowired}, Spring cannot
 * choose between them and falls back to a no-arg constructor. The context then dies with
 *
 * <pre>
 *   NoSuchMethodException: DarajaPullReconciliationService.&lt;init&gt;()
 * </pre>
 *
 * which is exactly how it reached production on 2026-10-02. Every other test for this
 * class constructs it with {@code new}, so nothing exercised autowiring. A full
 * {@code @SpringBootTest} is deliberately not used here: it cannot load in this project
 * (see {@code JpaQueryValidationTest}), so this stays a focused, fast check.
 */
class DarajaPullReconciliationServiceWiringTest {

    @Test
    void theSpringConstructorIsAnnotatedSoAutowiringIsUnambiguous() {
        Constructor<?>[] constructors = DarajaPullReconciliationService.class.getDeclaredConstructors();
        assertTrue(constructors.length > 1,
                "this class is expected to have the Spring constructor plus the test seam; "
                        + "if that changes the autowiring guard below must be revisited");

        long annotated = Arrays.stream(constructors)
                .filter(c -> c.isAnnotationPresent(Autowired.class))
                .count();

        assertEquals(1L, annotated,
                "with more than one constructor, exactly one must be @Autowired or Spring "
                        + "cannot choose and the application will not start");
    }

    @Test
    void theAnnotatedConstructorTakesOnlyRealBeans() {
        Constructor<?> injected = Arrays.stream(DarajaPullReconciliationService.class.getDeclaredConstructors())
                .filter(c -> c.isAnnotationPresent(Autowired.class))
                .findFirst()
                .orElse(null);

        assertNotNull(injected, "no @Autowired constructor found");
        assertEquals(3, injected.getParameterCount(),
                "the injected constructor must take only real beans; Clock is supplied internally");
        assertTrue(Arrays.stream(injected.getParameterTypes()).noneMatch(java.time.Clock.class::equals),
                "Clock is not a bean: it must never be a parameter of the injected constructor");
        assertEquals(DarajaReconciliationService.class, injected.getParameterTypes()[0]);
        assertTrue(java.lang.reflect.Modifier.isPublic(injected.getModifiers()),
                "Spring requires the @Autowired constructor to be public");
    }

    @Test
    void theClockSeamStaysNonPublicSoItCannotBeMistakenForTheInjectionPoint() throws Exception {
        Constructor<?> seam = DarajaPullReconciliationService.class.getDeclaredConstructor(
                DarajaReconciliationService.class, java.time.Clock.class);

        assertTrue(!java.lang.reflect.Modifier.isPublic(seam.getModifiers()),
                "the clock seam must stay package-private; making it public is how wiring gets "
                        + "ambiguous again");
    }

    /**
     * Demonstrates the mechanism on a real ApplicationContext, so the annotation above is
     * justified by observed behaviour rather than by assertion about Spring internals.
     *
     * Two local beans mirror the production shape: one with two constructors and no
     * @Autowired (which Spring cannot instantiate), one identical but annotated (which it
     * can). If this ever stops discriminating, the guard above has lost its justification.
     */
    static class AmbiguousBean {
        AmbiguousBean(String a) { }
        AmbiguousBean(String a, String b) { }
    }

    static class AnnotatedBean {
        @Autowired
        AnnotatedBean(String a) { }
        AnnotatedBean(String a, String b) { }
    }

    @Test
    void springRefusesAnAmbiguousConstructorSetButAcceptsTheAnnotatedOne() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.registerBean(String.class, () -> "x");
            ctx.register(AnnotatedBean.class);
            ctx.refresh();

            assertNotNull(ctx.getBean(AnnotatedBean.class),
                    "a single @Autowired constructor must be injectable");
        }

        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.registerBean(String.class, () -> "x");
            ctx.register(AmbiguousBean.class);
            // Spring surfaces this as "No default constructor found" and, when the
            // lookup is retried by path, as NoSuchMethodException: <init>(). Assert on the
            // stable half so the test survives a Spring wording change.
            org.assertj.core.api.Assertions.assertThatThrownBy(ctx::refresh)
                    .hasMessageContaining("No default constructor found");
        }
    }
}
