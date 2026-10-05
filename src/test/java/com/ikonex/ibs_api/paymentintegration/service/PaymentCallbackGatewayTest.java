package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.customer.service.PaymentService;
import com.ikonex.ibs_api.paymentintegration.dto.MpesaCallbackDto;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.platform.tenancy.TestTenantRunners;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A callback has no caller: its settlement must run for the company of the stored payment. */
class PaymentCallbackGatewayTest {

    private static final UUID BDK = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ADR = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final UnifiedPaymentCallbackService callbackService = mock(UnifiedPaymentCallbackService.class);
    private final PaymentService pppoeService = mock(PaymentService.class);
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final AtomicReference<Binding> duringLookup = new AtomicReference<>();
    private final AtomicReference<Binding> duringSettlement = new AtomicReference<>();
    private PaymentCallbackGateway gateway;

    @BeforeEach
    void setUp() {
        gateway = new PaymentCallbackGateway(callbackService, pppoeService, jdbc,
                TestTenantRunners.of(TestTenantRunners.company(BDK, "CMP-BDK-001"), TestTenantRunners.company(ADR, "CMP-ADR-001")));
        owner(HOTSPOT_SQL, null, false);
        owner(PPPOE_SQL, null, false);
        doAnswer(call -> {
            duringSettlement.set(TenantContext.current().orElse(null));
            return null;
        }).when(callbackService).processCallback(any());
        doAnswer(call -> {
            duringSettlement.set(TenantContext.current().orElse(null));
            return null;
        }).when(pppoeService).handleCallback(any(MpesaCallbackDto.class));
    }

    private static final String HOTSPOT_SQL = "trigger_payments";
    private static final String PPPOE_SQL = "pppoe_payments";

    /** The payment table answers with this company for any checkout id (found=false: no such payment). */
    @SuppressWarnings("unchecked")
    private void owner(String table, UUID tenantId, boolean found) {
        when(jdbc.query(contains(table), any(RowMapper.class), any(Object[].class))).thenAnswer(call -> {
            duringLookup.set(TenantContext.current().orElse(null));
            return found ? java.util.Collections.singletonList(tenantId) : List.of();
        });
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private static MpesaCallbackDto callback(String checkoutRequestId) {
        MpesaCallbackDto.StkCallback stk = new MpesaCallbackDto.StkCallback();
        stk.setCheckoutRequestID(checkoutRequestId);
        stk.setResultCode(0);
        MpesaCallbackDto.Body body = new MpesaCallbackDto.Body();
        body.setStkCallback(stk);
        MpesaCallbackDto dto = new MpesaCallbackDto();
        dto.setBody(body);
        return dto;
    }

    @Test
    void hotspotCallbackSettlesUnderThePaymentsCompany() {
        owner(HOTSPOT_SQL, ADR, true);

        gateway.process(callback("ws_CO_1"));

        assertEquals(Scope.PLATFORM, duringLookup.get().scope());      // the lookup belongs to no company yet
        assertEquals(ADR, duringSettlement.get().tenantId());
        assertEquals(Scope.TENANT, duringSettlement.get().scope());
        assertTrue(TenantContext.current().isEmpty());                 // nothing leaks to the next callback
    }

    @Test
    void pppoeCallbackSettlesUnderThePaymentsCompany() {
        owner(PPPOE_SQL, BDK, true);

        gateway.processPppoe(callback("ws_CO_2"));

        assertEquals(BDK, duringSettlement.get().tenantId());
    }

    @Test
    void aCallbackForNoKnownPaymentIsRecordedUnderPlatformScopeNeverACompany() {
        gateway.process(callback("ws_CO_unknown"));

        assertEquals(Scope.PLATFORM, duringSettlement.get().scope());
        assertNull(duringSettlement.get().tenantId());
    }

    @Test
    void aPaymentWhoseCompanyIsUnknownIsNotSettledUnderAnotherCompany() {
        owner(HOTSPOT_SQL, null, true);   // the payment exists but has no company

        gateway.process(callback("ws_CO_3"));

        assertNull(duringSettlement.get().tenantId());
    }

    @Test
    void aMalformedCallbackStillReachesTheSettlementCodeWhichAnswersIt() {
        gateway.process(new MpesaCallbackDto());
        assertEquals(Scope.PLATFORM, duringSettlement.get().scope());
    }
}
