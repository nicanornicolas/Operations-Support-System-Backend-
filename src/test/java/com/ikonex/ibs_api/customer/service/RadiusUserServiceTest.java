package com.ikonex.ibs_api.customer.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class RadiusUserServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private RadiusUserService radiusUserService;

    @Test
    void createUserDelegatesToBatchUpdate() {
        radiusUserService.createUser("user1", "pass1", "10M/10M", LocalDateTime.now().plusDays(1));

        verify(jdbcTemplate).batchUpdate(
                eq("DELETE FROM radcheck WHERE username = ?"),
                anyList());
        verify(jdbcTemplate).batchUpdate(
                eq("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, ?, ':=', ?)"),
                anyList());
        verify(jdbcTemplate).batchUpdate(
                eq("INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)"),
                anyList());
        verify(jdbcTemplate).batchUpdate(
                eq("INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Session-Timeout', ':=', ?)"),
                anyList());
    }

    @Test
    void createUsersBatchProcessesMultipleUsers() {
        RadiusUserService.RadiusUserBatchRequest user1 = new RadiusUserService.RadiusUserBatchRequest(
                "u1", "p1", "5M/5M", LocalDateTime.now().plusHours(2)
        );
        RadiusUserService.RadiusUserBatchRequest user2 = new RadiusUserService.RadiusUserBatchRequest(
                "u2", "p2", null, null
        );

        radiusUserService.createUsersBatch(List.of(user1, user2));

        verify(jdbcTemplate).batchUpdate(
                eq("DELETE FROM radcheck WHERE username = ?"),
                anyList());
        verify(jdbcTemplate).batchUpdate(
                eq("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, ?, ':=', ?)"),
                anyList());
    }

    @Test
    void ntHashMatchesKnownVector() {
        assertThat(com.ikonex.ibs_api.common.util.NtHashUtil.ntHash("password"))
                .isEqualTo("8846f7eaee8fb117ad06bdd830b7586c");
    }
}
