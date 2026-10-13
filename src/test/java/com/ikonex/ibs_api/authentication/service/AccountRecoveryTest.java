package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.repository.RoleAssignableRepository;
import com.ikonex.ibs_api.systemsetup.repository.RoleRepository;
import com.ikonex.ibs_api.systemsetup.repository.UsersRepository;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import com.ikonex.ibs_api.systemsetup.service.SystemUserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unlock, administrator reset and change-own-password, for staff accounts and SYSADMIN accounts. */
class AccountRecoveryTest {

    private static final String NEW_PASSWORD = "NewPassword123x";
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private UsersRepository users;
    private ApiUserRepository admins;
    private RoleAssignableRepository assignable;
    private SystemUserService staff;
    private AccountRecoveryService recovery;

    @BeforeEach
    void setUp() {
        users = mock(UsersRepository.class);
        admins = mock(ApiUserRepository.class);
        assignable = mock(RoleAssignableRepository.class);
        RoleRepository roles = mock(RoleRepository.class);
        when(roles.findByRoleCode(any())).thenReturn(Optional.empty());
        staff = new SystemUserService(users, roles, assignable, mock(CompanyAssignment.class),
                mock(com.ikonex.ibs_api.domain.investor.repository.InvestorRepository.class), encoder);
        recovery = new AccountRecoveryService(users, admins, encoder, mock(AuditLogService.class));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
        com.ikonex.ibs_api.security.context.TenantContext.clear();
    }

    @Test
    void companyAdminUnlocksOwnStaffWithoutChangingThePassword() {
        CustomerUser target = lockedStaff("company-a", "03");
        String hash = target.getPassword();
        signIn("admin", "01", "company-a");
        when(assignable.isAssignable("01", "03")).thenReturn(true);

        staff.unlockUser(7L);

        assertFalse(target.getAccountLocked());
        assertEquals(0, target.getFailedLoginAttempts());
        assertEquals(hash, target.getPassword());
        verify(users).save(target);
    }

    @Test
    void anotherCompanysAccountIsRefused() {
        CustomerUser target = lockedStaff("company-b", "03");
        signIn("admin", "01", "company-a");
        when(assignable.isAssignable("01", "03")).thenReturn(true);

        assertThrows(ApiException.class, () -> staff.unlockUser(7L));
        assertThrows(ApiException.class, () -> staff.resetPassword(7L, NEW_PASSWORD));
        assertTrue(target.getAccountLocked());
        verify(users, never()).save(any());
    }

    @Test
    void aRoleTheCallerMayNotManageIsRefused() {
        CustomerUser target = lockedStaff("company-a", "01");
        signIn("admin", "01", "company-a");
        when(assignable.isAssignable("01", "01")).thenReturn(false);

        assertThrows(ApiException.class, () -> staff.unlockUser(7L));
        assertTrue(target.getAccountLocked());
    }

    @Test
    void aCustomerAccountIsNotAStaffAccount() {
        lockedStaff("company-a", "05");
        signIn("admin", "01", "company-a");
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(ApiException.class, () -> staff.unlockUser(7L)).getStatus());
    }

    @Test
    void administratorResetSetsThePasswordAndClearsTheLock() {
        CustomerUser target = lockedStaff("company-a", "02");
        signIn("admin", "01", "company-a");
        when(assignable.isAssignable("01", "02")).thenReturn(true);

        staff.resetPassword(7L, NEW_PASSWORD);

        assertTrue(encoder.matches(NEW_PASSWORD, target.getPassword()));
        assertFalse(target.getAccountLocked());
        assertEquals(0, target.getFailedLoginAttempts());
    }

    @Test
    void administratorResetIsNotForTheCallersOwnAccount() {
        CustomerUser target = lockedStaff("company-a", "02");
        target.setUsername("admin");
        signIn("admin", "01", "company-a");
        when(assignable.isAssignable("01", "02")).thenReturn(true);

        assertEquals(HttpStatus.BAD_REQUEST,
                assertThrows(ApiException.class, () -> staff.resetPassword(7L, NEW_PASSWORD)).getStatus());
    }

    @Test
    void staffChangeTheirOwnPasswordOnlyWithTheCurrentOne() {
        CustomerUser me = CustomerUser.builder().username("jane").password(encoder.encode("OldPassword123x")).build();
        when(users.findByUsername("jane")).thenReturn(Optional.of(me));
        signIn("jane", "03", "company-a");

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
                () -> recovery.changeOwnPassword("WrongPassword1x", NEW_PASSWORD)).getStatus());
        assertTrue(encoder.matches("OldPassword123x", me.getPassword()));

        recovery.changeOwnPassword("OldPassword123x", NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, me.getPassword()));
    }

    @Test
    void theNewPasswordMustDiffer() {
        signIn("jane", "03", "company-a");
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
                () -> recovery.changeOwnPassword(NEW_PASSWORD, NEW_PASSWORD)).getStatus());
    }

    @Test
    void sysAdminChangesOwnPasswordUnderThePlatformPasswordRule() {
        ApiUser me = new ApiUser();
        me.setUsername("root");
        me.setLoginpassword(encoder.encode("OldPassword123x"));
        when(admins.findByUsername("root")).thenReturn(Optional.of(me));
        signIn("root", "SYSADMIN", null);

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ApiException.class,
                () -> recovery.changeOwnPassword("OldPassword123x", "alllowercaseandlong")).getStatus());

        recovery.changeOwnPassword("OldPassword123x", NEW_PASSWORD);
        assertTrue(encoder.matches(NEW_PASSWORD, me.getLoginpassword()));
        verify(users, never()).findByUsername(any());
    }

    @Test
    void sysAdminUnlocksAnotherSysAdmin() {
        ApiUser other = new ApiUser();
        other.setUsername("second");
        other.setLocked(true);
        other.setLoginattempts(5);
        when(admins.findByUsername("second")).thenReturn(Optional.of(other));
        signIn("root", "SYSADMIN", null);

        recovery.unlockSysAdmin("second");

        assertFalse(other.getLocked());
        assertEquals(0, other.getLoginattempts());
        assertEquals(HttpStatus.NOT_FOUND,
                assertThrows(ApiException.class, () -> recovery.unlockSysAdmin("nobody")).getStatus());
    }

    private CustomerUser lockedStaff(String company, String role) {
        CustomerUser target = CustomerUser.builder().username("target").role(role).companyId(company)
                .password(encoder.encode("OldPassword123x")).build();
        target.setAccountLocked(true);
        target.setFailedLoginAttempts(5);
        when(users.findById(7L)).thenReturn(Optional.of(target));
        return target;
    }

    private static void signIn(String username, String role, String company) {
        var principal = UserPrincipal.builder().username(username).role(role).companyId(company).companyScope(company).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, "", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }
}
