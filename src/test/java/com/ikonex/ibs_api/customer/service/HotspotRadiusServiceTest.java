package com.ikonex.ibs_api.customer.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class HotspotRadiusServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private HotspotRadiusService hotspotRadiusService;

    @Test
    void createHotspotUserWritesConcurrentUserLimitFromVoucherLimit() {
        hotspotRadiusService.createHotspotUser(
                "VOUCHER5",
                "2M/5M",
                LocalDateTime.now().plusHours(1),
                5);

        verify(jdbcTemplate).batchUpdate(
                eq("DELETE FROM radcheck WHERE username = ?"),
                anyList());
        verify(jdbcTemplate).batchUpdate(
                eq("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'ConcurrentUserLimit', ':=', ?)"),
                anyList());
        verify(jdbcTemplate).batchUpdate(
                eq("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Simultaneous-Use', ':=', ?)"),
                anyList());
    }

    @Test
    void createHotspotUsersBatchWritesMultipleVouchers() {
        HotspotRadiusService.HotspotRadiusBatchRequest req1 = new HotspotRadiusService.HotspotRadiusBatchRequest(
                "V1", null, null, "1M/1M", LocalDateTime.now().plusHours(1), 2
        );
        HotspotRadiusService.HotspotRadiusBatchRequest req2 = new HotspotRadiusService.HotspotRadiusBatchRequest(
                "V2", null, null, "2M/2M", null, 1
        );

        hotspotRadiusService.createHotspotUsersBatch(List.of(req1, req2));

        verify(jdbcTemplate).batchUpdate(
                eq("DELETE FROM radcheck WHERE username = ?"),
                anyList());
        verify(jdbcTemplate).batchUpdate(
                eq("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)"),
                anyList());
    }
}
