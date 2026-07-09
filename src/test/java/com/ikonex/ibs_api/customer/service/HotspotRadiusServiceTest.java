package com.ikonex.ibs_api.customer.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;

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

        verify(jdbcTemplate).update(
                eq("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'ConcurrentUserLimit', ':=', ?)"),
                eq("VOUCHER5"),
                eq("5"));
        verify(jdbcTemplate).update(
                eq("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Simultaneous-Use', ':=', ?)"),
                eq("VOUCHER5"),
                eq("5"));
    }
}
