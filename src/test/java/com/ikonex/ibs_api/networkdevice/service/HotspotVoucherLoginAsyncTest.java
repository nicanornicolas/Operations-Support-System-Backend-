package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.util.RouterCredentialService;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HotspotVoucherLoginAsyncTest {

    private final MikrotikClient mikrotikClient = mock(MikrotikClient.class);
    private final RouterCredentialService credentials = mock(RouterCredentialService.class);

    /** Every collaborator a mock; the two this path uses are the ones above. */
    private HotspotSessionService service() throws Exception {
        Constructor<?> constructor = Arrays.stream(HotspotSessionService.class.getConstructors())
                .max((a, b) -> Integer.compare(a.getParameterCount(), b.getParameterCount()))
                .orElseThrow();
        Object[] args = Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == MikrotikClient.class ? mikrotikClient
                        : type == RouterCredentialService.class ? credentials
                        : mock(type))
                .toArray();
        return (HotspotSessionService) constructor.newInstance(args);
    }

    private static HotspotSession paidSession() {
        NetworkDevice router = new NetworkDevice();
        router.setName("ADRINOLD-WESTLANDS");
        router.setIpAddress("10.8.1.11");
        router.setPort(8728);
        router.setUsername("api");
        router.setPassword("cipher");
        HotspotSession session = new HotspotSession();
        session.setId(10478L);
        session.setVoucherCode("D5751B7C");
        session.setMacAddress("F6:D2:39:AD:3E:B2");
        session.setIpAddress("10.50.50.209");
        session.setCompanyId("CMP-ADR-001");
        session.setDevice(router);
        return session;
    }

    @Test
    void theCallbackDoesNotWaitForTheRouterLogin() throws Exception {
        when(credentials.decryptWithFallback(anyString(), any())).thenReturn("secret");
        CountDownLatch routerAnswers = new CountDownLatch(1);
        CountDownLatch loggedIn = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        AtomicReference<TenantContext.Scope> scope = new AtomicReference<>();
        doAnswer(call -> {
            thread.set(Thread.currentThread().getName());
            scope.set(TenantContext.current().map(TenantContext.Binding::scope).orElse(null));
            routerAnswers.await(10, TimeUnit.SECONDS); // a slow site tunnel
            return null;
        }).when(mikrotikClient).connect(anyString(), any(), anyString(), anyString());
        doAnswer(call -> {
            loggedIn.countDown();
            return java.util.List.of();
        }).when(mikrotikClient).executeCommand(anyString(), any(String[].class));

        long start = System.nanoTime();
        service().queueVoucherLogin(paidSession());

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
        routerAnswers.countDown();
        assertThat(loggedIn.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(thread.get()).isEqualTo("hotspot-auto-login");
        // bound to the session's company, not to whatever the callback thread held
        assertThat(scope.get()).isEqualTo(TenantContext.Scope.TENANT);
    }
}
