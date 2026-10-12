package com.ikonex.ibs_api.security.permission;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PermissionShadowRecorderTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PermissionShadowRecorder recorder = new PermissionShadowRecorder(jdbc);

    @SuppressWarnings("unchecked")
    private List<Object[]> written(int call) {
        ArgumentCaptor<List<Object[]>> rows = ArgumentCaptor.forClass(List.class);
        verify(jdbc, times(call)).batchUpdate(anyString(), rows.capture());
        return rows.getAllValues().get(call - 1);
    }

    @Test
    void sameDecisionOnTheSameEndpointIsOneRowWithItsCount() {
        recorder.record("02", "NETWORK_EQUIPMENT", Action.VIEW, false, "GET", "/api/v1/equipment");
        recorder.record("02", "NETWORK_EQUIPMENT", Action.VIEW, false, "GET", "/api/v1/equipment");
        recorder.record("01", "NETWORK_EQUIPMENT", Action.VIEW, true, "GET", "/api/v1/equipment");
        recorder.flush();

        List<Object[]> rows = written(1);
        assertEquals(2, rows.size());
        Object[] denied = rows.stream().filter(row -> "DENY".equals(row[3])).findFirst().orElseThrow();
        assertEquals("02", denied[0]);
        assertEquals(2L, denied[6]);
    }

    @Test
    void nothingRecordedWritesNothing() {
        recorder.flush();
        verify(jdbc, never()).batchUpdate(anyString(), anyList());
    }

    @Test
    void countsAreWrittenOnceAndNotAgain() {
        recorder.record("01", "SYSTEM", Action.EDIT, true, "PUT", "/api/v1/settings/items/{key}");
        recorder.flush();
        recorder.flush();
        verify(jdbc, times(1)).batchUpdate(anyString(), anyList());
    }

    @Test
    void aFailedWriteKeepsTheCountsForTheNextTry() {
        when(jdbc.batchUpdate(anyString(), anyList()))
                .thenThrow(new DataAccessResourceFailureException("database away"))
                .thenReturn(new int[] {1});
        recorder.record("03", "CUSTOMERS", Action.VIEW, false, "GET", "/api/v1/subscribers/hub");
        recorder.flush();
        recorder.record("03", "CUSTOMERS", Action.VIEW, false, "GET", "/api/v1/subscribers/hub");
        recorder.flush();

        assertEquals(2L, written(2).get(0)[6]);
    }
}
