package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.radius.service.RadiusPasswordHashService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RadiusUserServiceTest {

    private static final String RADCHECK_LOGINTIME_SQL =
            "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Login-Time', ':=', ?)";

    private JdbcTemplate jdbcTemplate;
    private RadiusUserService service;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        RadiusPasswordHashService passwordHashService = new RadiusPasswordHashService();
        service = new RadiusUserService(jdbcTemplate, passwordHashService);
        when(jdbcTemplate.batchUpdate(anyString(), anyList())).thenReturn(new int[0]);
    }

    private List<Object[]> loginTimeRows() {
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<Object[]>> argsCaptor = ArgumentCaptor.forClass(List.class);
        verify(jdbcTemplate, atLeastOnce()).batchUpdate(sqlCaptor.capture(), argsCaptor.capture());

        List<Object[]> rows = new ArrayList<>();
        List<String> sqls = sqlCaptor.getAllValues();
        List<List<Object[]>> allArgs = argsCaptor.getAllValues();
        for (int i = 0; i < sqls.size(); i++) {
            if (RADCHECK_LOGINTIME_SQL.equals(sqls.get(i))) {
                rows.addAll(allArgs.get(i));
            }
        }
        return rows;
    }

    @Test
    void stringPlaceholderLoginTimeWindowIsNotInserted() {
        service.createUsersBatch(List.of(new RadiusUserService.RadiusUserBatchRequest(
                "USER1", "secret", "10M/10M", null, null, null, null, "string", null)));

        List<Object[]> rows = loginTimeRows();
        assertTrue(rows.isEmpty(),
                "Swagger 'string' placeholder for loginTimeWindow must not be inserted into radcheck");
    }

    @Test
    void validLoginTimeWindowIsInserted() {
        String window = "Wk0900-1800";
        service.createUsersBatch(List.of(new RadiusUserService.RadiusUserBatchRequest(
                "USER1", "secret", "10M/10M", null, null, null, null, window, null)));

        List<Object[]> rows = loginTimeRows();
        assertEquals(1, rows.size(), "valid loginTimeWindow must be inserted");
        assertEquals(window, rows.get(0)[1],
                "valid loginTimeWindow must be inserted trimmed and verbatim");
    }

    @Test
    void updatingAPlanClearsItsOldCheckRowsBeforeWritingNewOnes() {
        service.updateUserPlan("USER1", "10M/10M", null, null, null, 500, "Al0800-1800", null);

        org.mockito.InOrder order = org.mockito.Mockito.inOrder(jdbcTemplate);
        order.verify(jdbcTemplate).update(
                "DELETE FROM radcheck WHERE username = ? AND attribute IN ('Max-Octets', 'Login-Time')", "USER1");
        order.verify(jdbcTemplate).update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Max-Octets', ':=', ?)",
                "USER1", String.valueOf(500L * 1024 * 1024));
        order.verify(jdbcTemplate).update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Login-Time', ':=', ?)",
                "USER1", "Al0800-1800");
    }
}
