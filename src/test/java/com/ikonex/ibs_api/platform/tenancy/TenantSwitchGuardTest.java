package com.ikonex.ibs_api.platform.tenancy;

import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A web request keeps its first database connection, and that connection's company, to the
 * end. Switching company afterwards must fail loudly, never run under the first company.
 */
class TenantSwitchGuardTest {

    private static final UUID BDK = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADR = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private TenantSwitchGuard guard;

    /** A guard that believes it is on a web thread whose connection was taken with {@code pinned}. */
    private TenantRunner runnerOnWebThread(boolean webThread, Optional<Binding> pinned) {
        guard = new TenantSwitchGuard(null) {
            @Override
            protected boolean onWebRequestThread() {
                return webThread;
            }

            @Override
            protected Optional<Binding> bindingOfRequestConnection() {
                return pinned;
            }
        };
        guard.publishInstance();
        return TestTenantRunners.of(TestTenantRunners.company(BDK, "CMP-BDK-001"), TestTenantRunners.company(ADR, "CMP-ADR-001"));
    }

    private static Binding tenant(UUID id) {
        return new Binding(id, Scope.TENANT, "caller", null, null);
    }

    @AfterEach
    void tearDown() {
        if (guard != null) {
            guard.unpublishInstance();
        }
        TenantContext.clear();
    }

    @Test
    void switchingCompanyAfterTheRequestsConnectionIsTakenIsRefusedAndTheWorkNeverRuns() {
        TenantRunner runner = runnerOnWebThread(true, Optional.of(tenant(BDK)));
        List<String> ran = new ArrayList<>();

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> runner.runForTenant(ADR, "job", () -> ran.add("adrinold work")));

        assertTrue(refused.getMessage().contains("Company switch refused"));
        assertTrue(ran.isEmpty());
        // a connection taken with no company, or with platform scope, is just as fixed
        assertThrows(IllegalStateException.class, () -> runnerOnWebThread(true, Optional.empty())
                .callAsPlatform("job", () -> ran.add("platform work")));
        assertThrows(IllegalStateException.class, () -> runnerOnWebThread(true,
                Optional.of(new Binding(null, Scope.PLATFORM, "x", null, null))).runForTenant(BDK, "job", () -> ran.add("x")));
        assertTrue(ran.isEmpty());
    }

    @Test
    void theSameCompanyAgainIsNotASwitch() {
        TenantRunner runner = runnerOnWebThread(true, Optional.of(tenant(BDK)));
        assertEquals("done", runner.callForTenant(BDK, "another-actor", () -> "done"));
    }

    @Test
    void beforeTheFirstQueryAnySwitchIsStillSafe() {
        TenantRunner runner = runnerOnWebThread(true, null);     // the session holds no connection yet
        assertEquals("done", runner.callForTenant(ADR, "job", () -> "done"));
        assertEquals("done", runner.callAsPlatform("job", () -> "done"));
    }

    @Test
    void backgroundThreadsAreNotChecked() {
        TenantRunner runner = runnerOnWebThread(false, Optional.of(tenant(BDK)));
        assertEquals("done", runner.callForTenant(ADR, "job", () -> "done"));
    }
}
