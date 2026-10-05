package com.ikonex.ibs_api.radius.service;

import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.platform.tenancy.TestTenantRunners;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** RADIUS requests have no caller: the router, else the subscriber's own record, gives the company. */
class RadiusTenantResolverTest {

    private static final UUID BDK = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADR = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RadiusTenantResolver resolver = new RadiusTenantResolver(jdbc,
            TestTenantRunners.of(TestTenantRunners.company(BDK, "CMP-BDK-001"), TestTenantRunners.company(ADR, "CMP-ADR-001")));

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @SuppressWarnings("unchecked")
    private void table(String fragment, UUID tenant) {
        when(jdbc.query(contains(fragment), any(RowMapper.class), any(Object[].class)))
                .thenReturn(tenant == null ? List.of() : List.of(tenant));
    }

    @Test
    void theRouterDecidesEvenWhenTheSubscriberRecordSaysOtherwise() {
        table("FROM network_device", ADR);
        table("FROM pppoe_accounts", BDK);
        table("FROM hotspot_session", BDK);

        assertEquals(ADR, resolver.forPppoeAuth("10.8.1.11", null, "user1"));
        assertEquals(ADR, resolver.forAccounting("10.8.1.11", "VOUCHER1", "AA-BB-CC-DD-EE-FF"));
    }

    @Test
    void withoutAKnownRouterTheSubscribersOwnRecordIsUsed() {
        table("FROM network_device", null);
        table("FROM radacct", null);
        table("FROM pppoe_accounts", BDK);
        table("voucher_code", ADR);

        assertEquals(BDK, resolver.forPppoeAuth("192.168.88.1", null, "user1"));
        assertEquals(ADR, resolver.forAccounting(null, "VOUCHER1", null));
        assertEquals(ADR, resolver.forRadacctRow(7L, "VOUCHER1", null));
    }

    @Test
    void nothingKnownMeansNoCompanyAndTheWorkRunsUnderPlatformScope() {
        assertNull(resolver.forAccounting(null, "nobody", "not-a-mac"));
        assertEquals(Scope.PLATFORM, resolver.call(null, "radius:accounting",
                () -> TenantContext.current().orElseThrow().scope()));
        assertEquals(BDK, resolver.call(BDK, "radius:accounting",
                () -> TenantContext.current().orElseThrow().tenantId()));
    }

    @Test
    void aFailingLookupDoesNotFailTheRadiusRequest() {
        when(jdbc.query(any(String.class), any(RowMapper.class), any(Object[].class)))
                .thenThrow(new IllegalStateException("database unavailable"));
        assertNull(resolver.forPppoeAuth("10.8.1.11", null, "user1"));
    }

    @Test
    void macSpellingsAreNormalised() {
        assertEquals("26:76:08:86:C8:34", RadiusTenantResolver.normalizeMac("26760886C834"));
        assertEquals("EE:20:33:9D:DF:B5", RadiusTenantResolver.normalizeMac("ee-20-33-9d-df-b5"));
        assertNull(RadiusTenantResolver.normalizeMac("EB1AFE35"));
        assertNull(RadiusTenantResolver.normalizeMac("voucher-26760886C834"));
    }
}
