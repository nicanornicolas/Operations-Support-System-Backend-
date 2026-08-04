package com.ikonex.ibs_api.customer.scheduler;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.service.MikrotikService;
import com.ikonex.ibs_api.customer.service.RadiusUserService;
import com.ikonex.ibs_api.radius.coa.CoaResult;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DisconnectSchedulerTest {
    @Test
    void retryPassKeepsFailedDisconnectUnconfirmedThenConfirmsOnSuccess() {
        PppoeAccountRepository accountRepository = mock(PppoeAccountRepository.class);
        MikrotikService mikrotikService = mock(MikrotikService.class);
        RadiusCoaService radiusCoaService = mock(RadiusCoaService.class);
        when(radiusCoaService.disconnectSession("retry-user", null, null)).thenReturn(CoaResult.ERROR);
        DisconnectScheduler scheduler = new DisconnectScheduler(
                mock(PppoeSubscriptionRepository.class),
                accountRepository,
                mikrotikService,
                radiusCoaService,
                mock(RadiusUserService.class),
                mock(JdbcTemplate.class)
        );
        LocalDateTime now = LocalDateTime.now();
        PppoeAccount account = PppoeAccount.builder()
                .username("retry-user")
                .status(PppoeAccountStatus.SUSPENDED)
                .disconnectAttemptedAt(now.minusMinutes(5))
                .disconnectAttemptCount(0)
                .build();
        when(accountRepository.findByStatusAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(PppoeAccountStatus.SUSPENDED))
                .thenReturn(List.of(account));
        doThrow(new RuntimeException(new java.io.IOException("router down")))
                .doNothing()
                .when(mikrotikService).disconnectUser(account);

        scheduler.processDisconnectRetryPass(now);
        assertThat(account.getDisconnectConfirmedAt()).isNull();
        assertThat(account.getDisconnectAttemptCount()).isEqualTo(1);

        scheduler.processDisconnectRetryPass(now.plusMinutes(5));
        assertThat(account.getDisconnectConfirmedAt()).isEqualTo(now.plusMinutes(5));
        assertThat(account.getDisconnectAttemptCount()).isEqualTo(2);
    }

    @Test
    void alreadyExpiredSuspendedAccountIsNotReprocessedByFirstPassAndUsesRetryBucket() {
        PppoeSubscriptionRepository subscriptionRepository = mock(PppoeSubscriptionRepository.class);
        PppoeAccountRepository accountRepository = mock(PppoeAccountRepository.class);
        MikrotikService mikrotikService = mock(MikrotikService.class);
        RadiusUserService radiusUserService = mock(RadiusUserService.class);
        RadiusCoaService radiusCoaService = mock(RadiusCoaService.class);
        when(radiusCoaService.disconnectSession("retry-bucket-user", null, null)).thenReturn(CoaResult.ERROR);
        DisconnectScheduler scheduler = new DisconnectScheduler(
                subscriptionRepository,
                accountRepository,
                mikrotikService,
                radiusCoaService,
                radiusUserService,
                mock(JdbcTemplate.class)
        );
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        UUID customerId = UUID.randomUUID();
        PppoeAccount account = PppoeAccount.builder()
                .username("retry-bucket-user")
                .customerId(customerId)
                .status(PppoeAccountStatus.SUSPENDED)
                .disconnectAttemptedAt(now.minusMinutes(5))
                .disconnectAttemptCount(0)
                .build();
        PppoeSubscription alreadyExpired = PppoeSubscription.builder()
                .customerId(customerId)
                .expiryDate(today.minusDays(1))
                .status(PppoeSubscriptionStatus.EXPIRED)
                .account(account)
                .build();
        when(subscriptionRepository.findByExpiryDateLessThanEqualAndStatus(today, PppoeSubscriptionStatus.ACTIVE))
                .thenReturn(List.of());
        when(accountRepository.findByStatusAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(PppoeAccountStatus.SUSPENDED))
                .thenReturn(List.of(account));

        scheduler.processExpiredSubscriptionPass(today, now);
        verify(subscriptionRepository, never()).save(alreadyExpired);
        verify(radiusUserService, never()).disableUser("retry-bucket-user");

        scheduler.processDisconnectRetryPass(now);
        verify(mikrotikService).disconnectUser(account);
        assertThat(account.getDisconnectConfirmedAt()).isEqualTo(now);
    }
}
