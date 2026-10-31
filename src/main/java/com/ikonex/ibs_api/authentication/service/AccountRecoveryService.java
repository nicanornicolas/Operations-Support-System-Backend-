package com.ikonex.ibs_api.authentication.service;

import com.ikonex.ibs_api.authentication.entity.ApiUser;
import com.ikonex.ibs_api.authentication.repository.ApiUserRepository;
import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.systemsetup.repository.UsersRepository;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recovery that needs no email: a signed-in account changes its own password, and a
 * SYSADMIN unlocks another SYSADMIN. Staff accounts are unlocked and reset through
 * {@code SystemUserService}, which holds the company and role checks.
 */
@Service
@RequiredArgsConstructor
public class AccountRecoveryService {

    private final UsersRepository usersRepository;
    private final ApiUserRepository apiUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogService auditLogService;

    @Transactional
    public void changeOwnPassword(String currentPassword, String newPassword) {
        UserPrincipal caller = SecurityUtils.getCurrentUser();
        if (caller == null) {
            throw new ApiException("Not authenticated", HttpStatus.UNAUTHORIZED);
        }
        if (currentPassword != null && currentPassword.equals(newPassword)) {
            throw new ApiException("The new password must differ from the current one", HttpStatus.BAD_REQUEST);
        }
        if (SecurityUtils.isPlatformAdmin(caller)) {
            ApiUser admin = apiUserRepository.findByUsername(caller.getUsername())
                    .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
            requireCurrent(currentPassword, admin.getLoginpassword());
            SysAdminAuthService.requirePasswordPolicy(newPassword);
            admin.setLoginpassword(passwordEncoder.encode(newPassword));
            apiUserRepository.save(admin);
        } else {
            CustomerUser user = usersRepository.findByUsername(caller.getUsername())
                    .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
            requireCurrent(currentPassword, user.getPassword());
            user.setPassword(passwordEncoder.encode(newPassword));
            usersRepository.save(user);
        }
        auditLogService.log(caller.getUsername(), AuditModules.AUTHENTICATION, AuditModules.Sub.PASSWORD_CHANGE,
                AuditModules.Action.POST, "Password changed by the account holder", "/api/v1/auth/change-password", true);
    }

    @Transactional
    public void unlockSysAdmin(String username) {
        ApiUser admin = apiUserRepository.findByUsername(username)
                .orElseThrow(() -> new ApiException("System administrator not found", HttpStatus.NOT_FOUND));
        admin.setLocked(false);
        admin.setLoginattempts(0);
        apiUserRepository.save(admin);
        auditLogService.log(SecurityUtils.getCurrentUsername(), AuditModules.AUTHENTICATION, AuditModules.Sub.ACCOUNT_UNLOCK,
                AuditModules.Action.POST, "System administrator unlocked: " + admin.getUsername(),
                "/api/v1/auth/sysadmins/" + admin.getUsername() + "/unlock", true);
    }

    /**
     * A platform administrator sets another administrator's password (a forgotten one with no
     * working email). The account is unlocked too, and the change is audited.
     */
    @Transactional
    public void resetSysAdminPassword(String username, String newPassword) {
        ApiUser admin = apiUserRepository.findByUsername(username)
                .orElseThrow(() -> new ApiException("System administrator not found", HttpStatus.NOT_FOUND));
        SysAdminAuthService.requirePasswordPolicy(newPassword);
        admin.setLoginpassword(passwordEncoder.encode(newPassword));
        admin.setLocked(false);
        admin.setLoginattempts(0);
        apiUserRepository.save(admin);
        auditLogService.log(SecurityUtils.getCurrentUsername(), AuditModules.AUTHENTICATION, AuditModules.Sub.PASSWORD_CHANGE,
                AuditModules.Action.POST, "Password of system administrator '" + admin.getUsername() + "' reset by an administrator",
                "/api/v1/auth/sysadmins/" + admin.getUsername() + "/reset-password", true);
    }

    private void requireCurrent(String supplied, String storedHash) {
        if (supplied == null || storedHash == null || !passwordEncoder.matches(supplied, storedHash)) {
            throw new ApiException("The current password is not correct", HttpStatus.BAD_REQUEST);
        }
    }
}
