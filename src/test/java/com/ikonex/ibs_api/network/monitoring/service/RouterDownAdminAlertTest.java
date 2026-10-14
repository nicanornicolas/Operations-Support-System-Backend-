package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RouterDownAdminAlertTest {

    @Test
    @SuppressWarnings("unchecked")
    void eachCompanyAdminIsTextedOncePerOutage() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        SmsService sms = mock(SmsService.class);
        UUID outage = UUID.randomUUID();
        when(jdbc.query(anyString(), any(ResultSetExtractor.class), eq(outage))).thenReturn("ADRINOLD-WESTLANDS");
        when(jdbc.queryForList(anyString(), eq(String.class), eq("CMP-ADRINOLD")))
                .thenReturn(List.of("0712345678", "0722000000"));
        when(sms.enqueue(any())).thenReturn(Optional.of(new com.ikonex.ibs_api.customer.entity.SmsMessage()));
        OutageResponseService service = new OutageResponseService(jdbc, mock(TransactionTemplate.class),
                mock(TenantRunner.class), mock(HotspotSessionRepository.class), mock(HotspotSessionService.class), sms);

        assertEquals(2, service.queueToAdmins(outage, "CMP-ADRINOLD"));

        ArgumentCaptor<SmsService.SmsRequest> sent = ArgumentCaptor.forClass(SmsService.SmsRequest.class);
        verify(sms, times(2)).enqueue(sent.capture());
        SmsService.SmsRequest first = sent.getAllValues().get(0);
        assertEquals("CMP-ADRINOLD", first.companyCode());
        assertEquals("router-down:" + outage + ":0712345678", first.dedupeKey());
        assertTrue(first.content().contains("ADRINOLD-WESTLANDS"));
        assertTrue(first.content().length() <= 160);
    }
}
