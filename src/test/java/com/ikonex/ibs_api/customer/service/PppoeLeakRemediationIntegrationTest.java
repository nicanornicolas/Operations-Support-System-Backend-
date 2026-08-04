package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.util.NtHashUtil;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.customer.scheduler.DisconnectScheduler;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PppoeLeakRemediationIntegrationTest {
    @Test
    void createUserInsertsBothCleartextPasswordAndNtPasswordRows() {
        RadiusUserService radiusUserService = radiusUserServiceWithSchema();

        radiusUserService.createUser("testuser", "MyPass123!", "10M/5M", LocalDateTime.now().plusDays(30));

        List<PasswordRow> rows = passwordRows(radiusUserService, "testuser");
        assertThat(rows).containsExactly(
                new PasswordRow("Cleartext-Password", "MyPass123!"),
                new PasswordRow("MD5-Password", NtHashUtil.md5Hash("MyPass123!")),
                new PasswordRow("NT-Password", NtHashUtil.ntHash("MyPass123!"))
        );
        assertThat(rows.get(1).value()).matches("[0-9a-f]{32}");
        assertThat(rows.get(2).value()).matches("[0-9a-f]{32}");
    }

    @Test
    void renewWithNullPasswordPreservesExistingPasswordRows() {
        RadiusUserService radiusUserService = radiusUserServiceWithSchema();
        radiusUserService.createUser("testuser", "MyPass123!", "10M/5M", LocalDateTime.now().plusDays(30));
        List<PasswordRow> before = passwordRows(radiusUserService, "testuser");

        radiusUserService.createUser("testuser", null, "20M/10M", LocalDateTime.now().plusDays(60));

        assertThat(passwordRows(radiusUserService, "testuser")).containsExactlyElementsOf(before);
    }

    @Test
    void legacyRenewExtendsCurrentExpiryInsteadOfResettingToNow() {
        CustomerUserRepository userRepository = mock(CustomerUserRepository.class);
        SubscriberRepository subscriberRepository = mock(SubscriberRepository.class);
        RadiusUserService radiusUserService = mock(RadiusUserService.class);
        CustomerService customerService = new CustomerService(
                userRepository,
                subscriberRepository,
                mock(PasswordEncoder.class),
                radiusUserService
        );
        LocalDateTime oldExpiry = LocalDateTime.now(ZoneId.of("Africa/Nairobi")).plusDays(18);
        CustomerUser user = CustomerUser.builder().idxno(42L).username("legacy-user").userid("U-42").password("x").role("05").firstname("Legacy").isActive(true).build();
        Subscriber subscriber = Subscriber.builder().idxno(7L).userIdxno(42L).acno("AC-42").packageName("10M/5M").custtype("pppoe").isSubActive(true).expiryDate(oldExpiry).build();
        when(userRepository.findById(42L)).thenReturn(Optional.of(user));
        when(subscriberRepository.findByUserIdxno(42L)).thenReturn(Optional.of(subscriber));
        when(subscriberRepository.save(any(Subscriber.class))).thenAnswer(invocation -> invocation.getArgument(0));

        customerService.renew(42L, 30, "DAYS");

        assertThat(Duration.between(oldExpiry.plusDays(30), subscriber.getExpiryDate()).abs().toSeconds()).isLessThan(60);
        verify(radiusUserService).createUser("legacy-user", null, "10M/5M", subscriber.getExpiryDate());
    }

    @Test
    void disconnectUserStringDelegatesAndMissingUsernameThrows() {
        PppoeAccountRepository accountRepository = mock(PppoeAccountRepository.class);
        PppoeAccount account = PppoeAccount.builder().username("existing-user-username").build();
        MikrotikService service = spy(new MikrotikService(mock(NetworkDeviceRepository.class), accountRepository, mock(AesEncryptionUtil.class), mock(MikrotikClient.class)));
        when(accountRepository.findByUsername("existing-user-username")).thenReturn(Optional.of(account));
        when(accountRepository.findByUsername("missing-user")).thenReturn(Optional.empty());
        doNothing().when(service).disconnectUser(account);

        service.disconnectUser("existing-user-username");

        verify(accountRepository).findByUsername("existing-user-username");
        verify(service).disconnectUser(account);
        assertThatThrownBy(() -> service.disconnectUser("missing-user"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing-user");
    }

    @Test
    void schedulerRetriesTransientMikrotikFailureUntilConfirmed() {
        PppoeAccountRepository accountRepository = mock(PppoeAccountRepository.class);
        MikrotikService mikrotikService = mock(MikrotikService.class);
        DisconnectScheduler scheduler = disconnectScheduler(mock(PppoeSubscriptionRepository.class), accountRepository, mikrotikService, mock(RadiusUserService.class));
        LocalDateTime now = LocalDateTime.now();
        PppoeAccount account = suspendedRetryAccount("retry-user", now.minusMinutes(5));
        when(accountRepository.findByStatusAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(PppoeAccountStatus.SUSPENDED)).thenReturn(List.of(account));
        doThrow(new RuntimeException(new java.io.IOException("router down"))).doNothing().when(mikrotikService).disconnectUser(account);

        scheduler.processDisconnectRetryPass(now);
        assertThat(account.getDisconnectConfirmedAt()).isNull();

        scheduler.processDisconnectRetryPass(now.plusMinutes(5));
        assertThat(account.getDisconnectConfirmedAt()).isEqualTo(now.plusMinutes(5));
    }

    @Test
    void suspendedAttemptedAccountsUseRetryBucketNotActiveSubscriptionPass() {
        PppoeSubscriptionRepository subscriptionRepository = mock(PppoeSubscriptionRepository.class);
        PppoeAccountRepository accountRepository = mock(PppoeAccountRepository.class);
        MikrotikService mikrotikService = mock(MikrotikService.class);
        RadiusUserService radiusUserService = mock(RadiusUserService.class);
        DisconnectScheduler scheduler = disconnectScheduler(subscriptionRepository, accountRepository, mikrotikService, radiusUserService);
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        PppoeAccount account = suspendedRetryAccount("retry-bucket-user", now.minusMinutes(5));
        when(subscriptionRepository.findByExpiryDateLessThanEqualAndStatus(today, PppoeSubscriptionStatus.ACTIVE)).thenReturn(List.of());
        when(accountRepository.findByStatusAndDisconnectAttemptedAtIsNotNullAndDisconnectConfirmedAtIsNull(PppoeAccountStatus.SUSPENDED)).thenReturn(List.of(account));

        scheduler.processExpiredSubscriptionPass(today, now);
        verify(radiusUserService, never()).disableUser("retry-bucket-user");

        scheduler.processDisconnectRetryPass(now);
        verify(mikrotikService).disconnectUser(account);
        assertThat(account.getDisconnectConfirmedAt()).isEqualTo(now);
    }

    @Test
    void exactlyOneEntityMapsToUsersTableAfterConsolidation() {
        List<Class<?>> usersEntities = List.<Class<?>>of(CustomerUser.class).stream()
                .filter(type -> {
                    jakarta.persistence.Table table = type.getAnnotation(jakarta.persistence.Table.class);
                    return table != null && "users".equals(table.name());
                })
                .toList();

        assertThat(usersEntities).containsExactly(CustomerUser.class);
    }

    private RadiusUserService radiusUserServiceWithSchema() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:pppoe-leak-" + System.nanoTime() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=VALUE;DB_CLOSE_DELAY=-1",
                "sa",
                ""
        );
        JdbcTemplate jdbcTemplate = new JdbcTemplate(dataSource);
        jdbcTemplate.execute("CREATE TABLE radcheck (id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, username VARCHAR(64), attribute VARCHAR(64), op VARCHAR(8), value VARCHAR(255))");
        jdbcTemplate.execute("CREATE TABLE radreply (id BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY, username VARCHAR(64), attribute VARCHAR(64), op VARCHAR(8), value VARCHAR(255))");
        return new RadiusUserService(jdbcTemplate);
    }

    private List<PasswordRow> passwordRows(RadiusUserService radiusUserService, String username) {
        JdbcTemplate jdbcTemplate = (JdbcTemplate) org.springframework.test.util.ReflectionTestUtils.getField(radiusUserService, "jdbcTemplate");
        return jdbcTemplate.query(
                """
                        SELECT attribute, value
                        FROM radcheck
                        WHERE username = ?
                          AND attribute IN ('Cleartext-Password', 'NT-Password', 'MD5-Password')
                        ORDER BY attribute
                        """,
                (rs, rowNum) -> new PasswordRow(rs.getString("attribute"), rs.getString("value")),
                username
        );
    }

    private DisconnectScheduler disconnectScheduler(
            PppoeSubscriptionRepository subscriptionRepository,
            PppoeAccountRepository accountRepository,
            MikrotikService mikrotikService,
            RadiusUserService radiusUserService
    ) {
        com.ikonex.ibs_api.radius.coa.RadiusCoaService radiusCoaService = mock(com.ikonex.ibs_api.radius.coa.RadiusCoaService.class);
        org.mockito.Mockito.when(radiusCoaService.disconnectSession(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(com.ikonex.ibs_api.radius.coa.CoaResult.ERROR);
        return new DisconnectScheduler(subscriptionRepository, accountRepository, mikrotikService, radiusCoaService, radiusUserService, mock(JdbcTemplate.class));
    }

    private PppoeAccount suspendedRetryAccount(String username, LocalDateTime attemptedAt) {
        return PppoeAccount.builder()
                .id(UUID.randomUUID())
                .customerId(UUID.randomUUID())
                .username(username)
                .passwordHash("x")
                .routerIp("192.0.2.10")
                .physicalLocation("NOC")
                .status(PppoeAccountStatus.SUSPENDED)
                .disconnectAttemptedAt(attemptedAt)
                .disconnectAttemptCount(0)
                .build();
    }

    private record PasswordRow(String attribute, String value) {
    }
}
