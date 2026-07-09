package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.RadiusAuthRequest;
import com.ikonex.ibs_api.customer.dto.RadiusAuthResponse;
import com.ikonex.ibs_api.customer.entity.*;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.*;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class RadiusServiceTest {

    @Mock private PppoeAccountRepository pppoeAccountRepository;
    @Mock private PppoeSubscriptionRepository pppoeSubscriptionRepository;
    @Mock private PppoePackageRepository pppoePackageRepository;
    @Mock private PppoeRadiusLogRepository pppoeRadiusLogRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private CustomerUserRepository customerUserRepository;
    @Mock private SubscriberRepository subscriberRepository;
    @Mock private NetPackageRepository netPackageRepository;
    @Mock private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private RadiusService radiusService;

    private RadiusAuthRequest request;
    private PppoeAccount account;
    private PppoeSubscription subscription;
    private CustomerUser customerUser;
    private Subscriber subscriber;
    private NetPackage netPkg;
    private PppoePackage pppoePackage;

    @BeforeEach
    void setUp() {
        request = new RadiusAuthRequest();
        request.setUsername("test_pppoe");
        request.setPassword("password123");

        UUID customerId = UUID.randomUUID();
        account = PppoeAccount.builder()
                .id(UUID.randomUUID())
                .customerId(customerId)
                .username("test_pppoe")
                .passwordHash("hashed_password")
                .status(PppoeAccountStatus.ACTIVE)
                .build();

        subscription = PppoeSubscription.builder()
                .id(UUID.randomUUID())
                .customerId(customerId)
                .packageId(UUID.randomUUID())
                .status(PppoeSubscriptionStatus.ACTIVE)
                .expiryDate(LocalDate.now().plusDays(10))
                .createdAt(LocalDateTime.now())
                .build();

        customerUser = CustomerUser.builder()
                .idxno(10L)
                .userid(customerId.toString())
                .build();

        subscriber = Subscriber.builder()
                .idxno(20L)
                .userIdxno(10L)
                .packageName("Home 10Mbps")
                .build();

        netPkg = NetPackage.builder()
                .idxno(30L)
                .packageName("Home 10Mbps")
                .maxDevices(2)
                .build();

        pppoePackage = PppoePackage.builder()
                .id(subscription.getPackageId())
                .mikrotikRateLimit("10M/10M")
                .build();
    }

    @Test
    void testAuthenticate_SuccessUnderLimit() {
        when(pppoeAccountRepository.findByUsername("test_pppoe")).thenReturn(Optional.of(account));
        when(passwordEncoder.matches("password123", "hashed_password")).thenReturn(true);
        when(pppoeSubscriptionRepository.findByCustomerIdAndStatus(any(UUID.class), any())).thenReturn(Collections.singletonList(subscription));
        when(customerUserRepository.findByUserid(anyString())).thenReturn(Optional.of(customerUser));
        when(subscriberRepository.findByUserIdxno(10L)).thenReturn(Optional.of(subscriber));
        when(netPackageRepository.findByPackageNameIgnoreCase("Home 10Mbps")).thenReturn(Optional.of(netPkg));

        PppoeAccount otherAccount = PppoeAccount.builder().username("other_pppoe").build();
        when(pppoeAccountRepository.findByCustomerId(any(UUID.class))).thenReturn(Arrays.asList(account, otherAccount));
        when(jdbcTemplate.queryForObject(anyString(), any(Object[].class), eq(Integer.class))).thenReturn(0);

        when(pppoePackageRepository.findById(any(UUID.class))).thenReturn(Optional.of(pppoePackage));

        RadiusAuthResponse response = radiusService.authenticate(request);

        assertNotNull(response);
        assertEquals("ACCEPT", response.getResult());
        assertEquals("10M/10M", response.getMikrotikRateLimit());
    }

    @Test
    void testAuthenticate_RejectOverLimit() {
        when(pppoeAccountRepository.findByUsername("test_pppoe")).thenReturn(Optional.of(account));
        when(passwordEncoder.matches("password123", "hashed_password")).thenReturn(true);
        when(pppoeSubscriptionRepository.findByCustomerIdAndStatus(any(UUID.class), any())).thenReturn(Collections.singletonList(subscription));
        when(customerUserRepository.findByUserid(anyString())).thenReturn(Optional.of(customerUser));
        when(subscriberRepository.findByUserIdxno(10L)).thenReturn(Optional.of(subscriber));
        when(netPackageRepository.findByPackageNameIgnoreCase("Home 10Mbps")).thenReturn(Optional.of(netPkg));

        netPkg.setMaxDevices(1);
        PppoeAccount otherAccount = PppoeAccount.builder().username("other_pppoe").build();
        when(pppoeAccountRepository.findByCustomerId(any(UUID.class))).thenReturn(Arrays.asList(account, otherAccount));
        when(jdbcTemplate.queryForObject(anyString(), any(Object[].class), eq(Integer.class))).thenReturn(1);

        RadiusAuthResponse response = radiusService.authenticate(request);

        assertNotNull(response);
        assertEquals("REJECT", response.getResult());
        assertEquals("Concurrent device limit exceeded", response.getReason());
    }
}
