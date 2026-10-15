package com.ikonex.ibs_api.domain.platformfee;

import com.ikonex.ibs_api.common.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** New sales stop on a suspended router or company; nothing is blocked while the switch is off. */
class FeeSuspensionGuardTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);

    private void company(int suspended) {
        when(jdbc.queryForObject(contains("tenant_settings"), eq(Integer.class), any(), any())).thenReturn(suspended);
    }

    private void router(int suspended) {
        when(jdbc.queryForObject(contains("router_ownership_history"), eq(Integer.class), any(Object.class)))
                .thenReturn(suspended);
    }

    @Test
    void nothingIsCheckedOrBlockedWhileTheSwitchIsOff() {
        assertDoesNotThrow(() -> new FeeSuspensionGuard(jdbc, false).requireSalesAllowed(54L, "CMP-ADR-001"));
        verifyNoInteractions(jdbc);
    }

    @Test
    void saleIsAllowedWhenNeitherCompanyNorRouterIsSuspended() {
        company(0);
        router(0);
        assertDoesNotThrow(() -> new FeeSuspensionGuard(jdbc, true).requireSalesAllowed(54L, "CMP-ADR-001"));
    }

    @Test
    void saleIsRefusedOnARouterWhoseInvestorIsSuspended() {
        company(0);
        router(1);
        ApiException ex = assertThrows(ApiException.class,
                () -> new FeeSuspensionGuard(jdbc, true).requireSalesAllowed(54L, "CMP-ADR-001"));
        assertEquals(FeeSuspensionGuard.MESSAGE, ex.getMessage());
    }

    @Test
    void saleIsRefusedEverywhereInASuspendedCompanyEvenWithoutARouter() {
        company(1);
        assertThrows(ApiException.class,
                () -> new FeeSuspensionGuard(jdbc, true).requireSalesAllowed(null, "CMP-ADR-001"));
    }

    @Test
    void aFaultInTheCheckNeverBlocksASale() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("database away"));
        assertDoesNotThrow(() -> new FeeSuspensionGuard(jdbc, true).requireSalesAllowed(54L, "CMP-ADR-001"));
    }

    @Test
    void staffSalesFollowTheSameRuleAndAreToldWhy() {
        assertDoesNotThrow(() -> new FeeSuspensionGuard(jdbc, false).requireStaffSaleAllowed(54L, "CMP-ADR-001"));
        company(1);
        ApiException refused = org.junit.jupiter.api.Assertions.assertThrows(ApiException.class,
                () -> new FeeSuspensionGuard(jdbc, true).requireStaffSaleAllowed(null, "CMP-ADR-001"));
        org.junit.jupiter.api.Assertions.assertEquals(FeeSuspensionGuard.STAFF_MESSAGE, refused.getMessage());
    }
}
