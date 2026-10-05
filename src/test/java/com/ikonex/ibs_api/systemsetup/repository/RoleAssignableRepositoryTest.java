package com.ikonex.ibs_api.systemsetup.repository;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * T-47 (RB-4) — the delegation matrix resolves any role label to its canonical
 * {@code role_key} before the {@code role_assignable} lookup, and fails closed for an
 * unknown label or a missing matrix row.
 */
class RoleAssignableRepositoryTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final RoleAssignableRepository repository = new RoleAssignableRepository(jdbc);

    @Test
    void resolvesStoredCodeAndAliasToCanonicalKeys() {
        // ADMIN is the stored code 01 -> COMPANY_ADMIN; FINANCE_OFFICER collapses to FINANCE_MANAGER.
        when(jdbc.queryForObject(anyString(), eq(Integer.class),
                eq("COMPANY_ADMIN"), eq("FINANCE_MANAGER"))).thenReturn(1);

        assertTrue(repository.isAssignable("ADMIN", "FINANCE_OFFICER"));

        verify(jdbc).queryForObject(anyString(), eq(Integer.class),
                eq("COMPANY_ADMIN"), eq("FINANCE_MANAGER"));
    }

    @Test
    void resolvesRolePrefixAndInvestorLabel() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class),
                eq("SYSADMIN"), eq("INVESTOR"))).thenReturn(1);

        assertTrue(repository.isAssignable("ROLE_SYSADMIN", "NETWORK_PARTNER"));

        verify(jdbc).queryForObject(anyString(), eq(Integer.class),
                eq("SYSADMIN"), eq("INVESTOR"));
    }

    @Test
    void matrixMissIsNotAssignable() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class),
                eq("COMPANY_ADMIN"), eq("INVESTOR"))).thenReturn(0);

        assertFalse(repository.isAssignable("01", "04"));

        verify(jdbc).queryForObject(anyString(), eq(Integer.class),
                eq("COMPANY_ADMIN"), eq("INVESTOR"));
    }

    @Test
    void unknownLabelFailsClosedWithoutHittingTheDatabase() {
        assertFalse(repository.isAssignable("NOT_A_ROLE", "03"));
        assertFalse(repository.isAssignable("ADMIN", "NOT_A_ROLE"));
        verifyNoInteractions(jdbc);
        verify(jdbc, never()).queryForObject(anyString(), eq(Integer.class), anyString(), anyString());
    }
}
