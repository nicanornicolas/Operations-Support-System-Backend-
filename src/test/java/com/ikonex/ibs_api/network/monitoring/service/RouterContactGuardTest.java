package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * BEESMART B - KONAMBAYA, 2026-11-03: the router was powered but cut off from the server, its
 * customers paid through the walled garden and were never connected (22 payments).
 */
class RouterContactGuardTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private RouterContactGuard guard(boolean enabled) {
        RouterContactGuard guard = new RouterContactGuard(jdbc, enabled, 5);
        guard.fleetAnsweringForTest(true);
        return guard;
    }

    private void routerSilent(boolean silent) {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(), any(), any())).thenReturn(silent);
    }

    @Test
    void aRouterWithNoContactAndNoSignInsSellsNothing() {
        routerSilent(true);

        assertThatThrownBy(() -> guard(true).requireReachable(74L))
                .isInstanceOf(CodedApiException.class)
                .hasMessageContaining("no payment was taken")
                .satisfies(e -> {
                    CodedApiException coded = (CodedApiException) e;
                    assertThat(coded.getCode()).isEqualTo(RouterContactGuard.ROUTER_UNREACHABLE);
                    assertThat(coded.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                });
    }

    @Test
    void aRouterStillSendingSignInsOrNotLongInAnOutageSells() {
        routerSilent(false);

        assertThatNoException().isThrownBy(() -> guard(true).requireReachable(74L));
    }

    @Test
    void whenNoRouterAtAllAnswersTheFaultIsOursAndNothingIsBlocked() {
        routerSilent(true);
        RouterContactGuard guard = guard(true);
        guard.fleetAnsweringForTest(false);

        assertThatNoException().isThrownBy(() -> guard.requireReachable(74L));
        verify(jdbc, never()).queryForObject(anyString(), eq(Boolean.class), any(), any(), any());
    }

    @Test
    void aFailedCheckNeverBlocksASale() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("database busy"));

        assertThatNoException().isThrownBy(() -> guard(true).requireReachable(74L));
    }

    @Test
    void switchedOffOrNoRouterNeverBlocks() {
        routerSilent(true);

        assertThatNoException().isThrownBy(() -> guard(false).requireReachable(74L));
        assertThatNoException().isThrownBy(() -> guard(true).requireReachable(null));
    }

    @Test
    void theFleetCheckReadsEveryRouter() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(false);
        RouterContactGuard guard = new RouterContactGuard(jdbc, true, 5);
        routerSilent(true);

        guard.refreshFleet();
        assertThatNoException().isThrownBy(() -> guard.requireReachable(74L));

        when(jdbc.queryForObject(anyString(), eq(Boolean.class))).thenReturn(true);
        guard.refreshFleet();
        assertThatThrownBy(() -> guard.requireReachable(74L)).isInstanceOf(CodedApiException.class);
    }
}
