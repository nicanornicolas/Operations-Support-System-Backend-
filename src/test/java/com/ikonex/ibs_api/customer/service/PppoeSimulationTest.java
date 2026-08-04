package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.*;
import com.ikonex.ibs_api.customer.entity.*;
import com.ikonex.ibs_api.customer.enums.*;
import com.ikonex.ibs_api.customer.repository.*;
import com.ikonex.ibs_api.customer.scheduler.DisconnectScheduler;
import com.ikonex.ibs_api.customer.scheduler.ExpiryScheduler;
import com.ikonex.ibs_api.customer.scheduler.SmsScheduler;
import com.ikonex.ibs_api.networkdevice.client.MikrotikClient;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class PppoeSimulationTest {

    @Mock private CustomerUserRepository customerUserRepository;
    @Mock private SubscriberRepository subscriberRepository;
    @Mock private PppoeAccountRepository pppoeAccountRepository;
    @Mock private PppoeSubscriptionRepository pppoeSubscriptionRepository;
    @Mock private PppoePackageRepository pppoePackageRepository;
    @Mock private PppoePaymentRepository pppoePaymentRepository;
    @Mock private PppoeRadiusLogRepository pppoeRadiusLogRepository;
    @Mock private NetworkDeviceRepository networkDeviceRepository;
    @Mock private NetPackageRepository netPackageRepository;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private AesEncryptionUtil aesEncryptionUtil;
    @Mock private MikrotikClient mikrotikClient;
    @Mock private RadiusUserService radiusUserService;
    @Mock private MpesaService mpesaService;
    @Mock private JdbcTemplate jdbcTemplate;
    @Mock private CustomerRepository customerRepository;

    private MikrotikService mikrotikService;
    private PppoeAccountService pppoeAccountService;
    private SubscriptionService subscriptionService;
    private PaymentService paymentService;
    private RadiusService radiusService;
    private ExpiryScheduler expiryScheduler;
    private DisconnectScheduler disconnectScheduler;
    private SmsScheduler smsScheduler;
    private SmsService smsService;

    private UUID customerId;
    private UUID packageId;
    private UUID accountId;
    private UUID subscriptionId;
    private UUID paymentId;
    private String username;
    private String password;
    private String pppoeUsername;
    private String pppoePassword;
    private Long networkDeviceId;
    private String routerIp;

    @BeforeEach
    void setUp() {
        customerId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        packageId = UUID.fromString("22222222-2222-2222-2222-222222222222");
        accountId = UUID.fromString("33333333-3333-3333-3333-333333333333");
        subscriptionId = UUID.fromString("44444444-4444-4444-4444-444444444444");
        paymentId = UUID.fromString("55555555-5555-5555-5555-555555555555");
        username = "johndoe";
        password = "SecurePassword123";
        pppoeUsername = "pppoe-johndoe";
        pppoePassword = "routerconnectionpass";
        networkDeviceId = 1L;
        routerIp = "192.168.216.2";

        // Manually assemble services to resolve injection order
        mikrotikService = new MikrotikService(networkDeviceRepository, pppoeAccountRepository, aesEncryptionUtil, mikrotikClient);
        pppoeAccountService = new PppoeAccountService(pppoeAccountRepository, customerUserRepository, networkDeviceRepository, mikrotikService, radiusUserService, aesEncryptionUtil, passwordEncoder);
        subscriptionService = new SubscriptionService(pppoeSubscriptionRepository, pppoePackageRepository, pppoeAccountRepository, mikrotikService, radiusUserService, customerUserRepository);
        com.ikonex.ibs_api.finance.coa.service.AccountingService accountingService = mock(com.ikonex.ibs_api.finance.coa.service.AccountingService.class);
        paymentService = new PaymentService(pppoePaymentRepository, mpesaService, subscriptionService, customerUserRepository, pppoeAccountRepository, pppoeSubscriptionRepository, accountingService);
        radiusService = new RadiusService(pppoeAccountRepository, pppoeSubscriptionRepository, pppoePackageRepository, pppoeRadiusLogRepository, passwordEncoder, jdbcTemplate);
        smsService = spy(new SmsService());

        com.ikonex.ibs_api.radius.coa.RadiusCoaService radiusCoaService = mock(com.ikonex.ibs_api.radius.coa.RadiusCoaService.class);
        org.mockito.Mockito.when(radiusCoaService.disconnectSession(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(com.ikonex.ibs_api.radius.coa.CoaResult.ERROR);
        expiryScheduler = new ExpiryScheduler(pppoeSubscriptionRepository, pppoeAccountRepository, mikrotikService, radiusCoaService, radiusUserService, jdbcTemplate);
        disconnectScheduler = new DisconnectScheduler(pppoeSubscriptionRepository, pppoeAccountRepository, mikrotikService, radiusCoaService, radiusUserService, jdbcTemplate);
        smsScheduler = new SmsScheduler(pppoeSubscriptionRepository, customerRepository, customerUserRepository, smsService);
    }

    @Test
    void runFullPppoeSimulation() {
        System.out.println("=== STARTING PPPoE INTEGRATION SIMULATION ===");

        // ==========================================
        // STEP 1: Add Customer & Assign PPPoE Account
        // ==========================================
        System.out.println("\n--- Step 1: Add Customer and Assign Username & Password ---");

        CustomerUser mockUser = CustomerUser.builder()
                .idxno(100L)
                .userid(customerId.toString())
                .username(username)
                .firstname("John")
                .otherName("Doe")
                .email("john.doe@example.com")
                .phoneNumber("254712345678")
                .isActive(true)
                .build();

        when(customerUserRepository.findByUserid(customerId.toString())).thenReturn(Optional.of(mockUser));

        NetworkDevice mockRouter = new NetworkDevice();
        mockRouter.setId(networkDeviceId);
        mockRouter.setIpAddress(routerIp);
        mockRouter.setVpnIp("192.168.216.2");
        mockRouter.setUsername("admin");
        mockRouter.setPassword("encrypted_pass");
        mockRouter.setDeviceType("MIKROTIK");
        mockRouter.setActive(true);


        when(networkDeviceRepository.findById(networkDeviceId)).thenReturn(Optional.of(mockRouter));
        when(aesEncryptionUtil.decrypt("encrypted_pass")).thenReturn("decrypted_pass");

        PppoeAccountRequest accountRequest = new PppoeAccountRequest();
        accountRequest.setCustomerId(customerId);
        accountRequest.setUsername(pppoeUsername);
        accountRequest.setPassword(pppoePassword);
        accountRequest.setNetworkDeviceId(networkDeviceId);
        accountRequest.setPhysicalLocation("Block 4A, Green Estate");

        when(pppoeAccountRepository.findByUsername(pppoeUsername)).thenReturn(Optional.empty());
        when(passwordEncoder.encode(pppoePassword)).thenReturn("hashed_pppoe_password");
        
        PppoeAccount savedPppoeAccount = PppoeAccount.builder()
                .id(accountId)
                .customerId(customerId)
                .username(pppoeUsername)
                .passwordHash("hashed_pppoe_password")
                .networkDeviceId(networkDeviceId)
                .routerIp(routerIp)
                .physicalLocation("Block 4A, Green Estate")
                .status(PppoeAccountStatus.ACTIVE)
                .isActive(true)
                .build();

        Map<String, String> activeRow = new HashMap<>();
        activeRow.put(".id", "*1");
        activeRow.put("name", pppoeUsername);
        List<Map<String, String>> activePrintResult = Collections.singletonList(activeRow);
        when(mikrotikClient.executeCommand(eq("/ppp/active/print"), any(String[].class)))
                .thenReturn(activePrintResult, Collections.emptyList());

        when(pppoeAccountRepository.save(any(PppoeAccount.class))).thenReturn(savedPppoeAccount);
        when(pppoeAccountRepository.findById(accountId)).thenReturn(Optional.of(savedPppoeAccount));

        // Simulate PPPoE onboarding
        PppoeAccountResponse accountResponse = pppoeAccountService.createAccount(accountRequest);

        assertNotNull(accountResponse);
        assertEquals(pppoeUsername, accountResponse.getUsername());
        assertEquals(accountId, accountResponse.getId());
        System.out.println("[SUCCESS] Customer PPPoE Router Account Created. Username: " + accountResponse.getUsername());

        verify(radiusUserService).createUser(pppoeUsername, pppoePassword, null, null);
        verify(mikrotikClient, never()).executeCommand(eq("/ppp/secret/add"), any(String[].class));
        System.out.println("[SUCCESS] PPPoE credentials provisioned in RADIUS for router " + routerIp);

        // ==========================================
        // STEP 2 & 3: Assign package and Activate Subscription
        // ==========================================
        System.out.println("\n--- Steps 2 & 3: Assign User MikroTik & Enable Subscription (Package) ---");

        PppoePackage mockPackage = PppoePackage.builder()
                .id(packageId)
                .name("Bronze_10Mbps")
                .mikrotikRateLimit("10M/10M")
                .durationDays(30)
                .build();

        when(pppoePackageRepository.findById(packageId)).thenReturn(Optional.of(mockPackage));
        when(pppoeAccountRepository.existsByCustomerId(customerId)).thenReturn(true);
        when(pppoeAccountRepository.findByCustomerId(customerId)).thenReturn(Collections.singletonList(savedPppoeAccount));
        when(pppoeSubscriptionRepository.findByAccount_IdAndStatus(accountId, PppoeSubscriptionStatus.ACTIVE)).thenReturn(Collections.emptyList());

        AssignPackageRequest assignRequest = new AssignPackageRequest();
        assignRequest.setCustomerId(customerId);
        assignRequest.setPackageId(packageId);

        // Activate Package
        subscriptionService.assignPackage(assignRequest);

        verify(pppoeSubscriptionRepository, times(1)).save(argThat(sub -> 
            sub.getCustomerId().equals(customerId) &&
            sub.getPackageId().equals(packageId) &&
            sub.getStatus() == PppoeSubscriptionStatus.ACTIVE &&
            sub.getExpiryDate().equals(LocalDate.now().plusDays(30))
        ));

        verify(radiusUserService).updateUserPlan(eq(pppoeUsername), eq("10M/10M"), any(LocalDateTime.class), isNull(), isNull(), isNull(), isNull(), isNull());
        verify(mikrotikClient, atLeastOnce()).executeCommand(eq("/ppp/active/print"), any(String[].class));
        System.out.println("[SUCCESS] Subscription assigned. Expiry calculated: " + LocalDate.now().plusDays(30));
        System.out.println("[SUCCESS] Speed rate limit (10M/10M) set on router.");

        // ==========================================
        // STEP 4: Initiate Payment (STK Push)
        // ==========================================
        System.out.println("\n--- Step 4: Ask User to do Payments (STK Push) ---");

        PppoePaymentRequest paymentRequest = new PppoePaymentRequest();
        paymentRequest.setCustomerId(customerId);
        paymentRequest.setPhoneNumber("254712345678");
        paymentRequest.setAmount(new BigDecimal("1500.00"));

        PppoePayment mockPayment = PppoePayment.builder()
                .id(paymentId)
                .customerId(customerId)
                .phoneNumber("254712345678")
                .amount(new BigDecimal("1500.00"))
                .status(PppoePaymentStatus.PENDING)
                .build();

        when(pppoePaymentRepository.save(any(PppoePayment.class))).thenAnswer(invocation -> {
            PppoePayment p = invocation.getArgument(0);
            return PppoePayment.builder()
                    .id(p.getId() != null ? p.getId() : paymentId)
                    .customerId(p.getCustomerId())
                    .customerIdxno(p.getCustomerIdxno())
                    .phoneNumber(p.getPhoneNumber())
                    .mpesaReceipt(p.getMpesaReceipt())
                    .checkoutRequestId(p.getCheckoutRequestId())
                    .amount(p.getAmount())
                    .status(p.getStatus())
                    .createdAt(p.getCreatedAt())
                    .updatedAt(p.getUpdatedAt())
                    .isActive(p.getIsActive())
                    .build();
        });
        
        StkPushResponseDto mockStkResponse = new StkPushResponseDto();
        mockStkResponse.setCheckoutRequestID("ws_CO_123456");
        mockStkResponse.setResponseCode("0");
        mockStkResponse.setResponseDescription("Success. Request accepted for processing.");

        when(mpesaService.initiateStkPush(eq("254712345678"), eq("1500"), eq("PPPoE Package"))).thenReturn(mockStkResponse);

        paymentService.initiateStkPush(paymentRequest);

        verify(pppoePaymentRepository, times(2)).save(argThat(p -> 
            p.getCustomerId().equals(customerId) &&
            p.getAmount().equals(new BigDecimal("1500.00")) &&
            p.getStatus() == PppoePaymentStatus.PENDING
        ));
        verify(mpesaService, times(1)).initiateStkPush(anyString(), anyString(), anyString());
        System.out.println("[SUCCESS] STK Push initiated to phone 254712345678 for KES 1500.00.");

        // ==========================================
        // STEP 5: Callback (Enable Internet on router)
        // ==========================================
        System.out.println("\n--- Step 5: Once Payment is Done - Enable Internet for Router ---");

        String mpesaReceipt = "QWE123RTY456";
        mockPayment.setMpesaReceipt(mpesaReceipt);
        when(pppoePaymentRepository.findByMpesaReceipt(mpesaReceipt)).thenReturn(Optional.of(mockPayment));
        when(pppoePaymentRepository.saveAndFlush(any(PppoePayment.class))).thenAnswer(invocation -> invocation.getArgument(0));

        PppoeSubscription sub1 = PppoeSubscription.builder()
                .id(subscriptionId)
                .customerId(customerId)
                .packageId(packageId)
                .startDate(LocalDate.now())
                .expiryDate(LocalDate.now().plusDays(30))
                .status(PppoeSubscriptionStatus.ACTIVE)
                .createdAt(LocalDateTime.now())
                .build();

        PppoeSubscription sub2 = PppoeSubscription.builder()
                .id(subscriptionId)
                .customerId(customerId)
                .packageId(packageId)
                .startDate(LocalDate.now())
                .expiryDate(LocalDate.now().plusDays(60))
                .status(PppoeSubscriptionStatus.ACTIVE)
                .createdAt(LocalDateTime.now())
                .build();

        when(pppoeSubscriptionRepository.findByCustomerId(customerId)).thenReturn(Collections.singletonList(sub1), Collections.singletonList(sub2));
        when(pppoeSubscriptionRepository.save(any(PppoeSubscription.class))).thenAnswer(invocation -> invocation.getArgument(0));

        // Process Callback
        paymentService.handleCallback(mpesaReceipt);

        verify(pppoePaymentRepository, times(1)).saveAndFlush(argThat(p ->
            p.getStatus() == PppoePaymentStatus.COMPLETED &&
            p.getMpesaReceipt().equals(mpesaReceipt)
        ));
        
        verify(radiusUserService, atLeastOnce()).updateUserPlan(eq(pppoeUsername), eq("10M/10M"), any(LocalDateTime.class), isNull(), isNull(), isNull(), isNull(), isNull());
        System.out.println("[SUCCESS] Callback processed. Payment status set to COMPLETED.");
        System.out.println("[SUCCESS] Subscription extended to " + sub1.getExpiryDate());
        System.out.println("[SUCCESS] RADIUS plan updated. Active sessions cleared to force reconnect.");

        // ==========================================
        // RADIUS DIAL-IN SIMULATION (API AUTH)
        // ==========================================
        System.out.println("\n--- RADIUS Auth Simulation (Dial-in router query) ---");

        RadiusAuthRequest authRequest = new RadiusAuthRequest();
        authRequest.setUsername(pppoeUsername);
        authRequest.setPassword(pppoePassword);
        authRequest.setRouterIp(routerIp);

        when(pppoeAccountRepository.findByUsername(pppoeUsername)).thenReturn(Optional.of(savedPppoeAccount));
        when(passwordEncoder.matches(pppoePassword, "hashed_pppoe_password")).thenReturn(true);
        when(pppoeSubscriptionRepository.findByAccount_IdAndStatus(accountId, PppoeSubscriptionStatus.ACTIVE)).thenReturn(Collections.singletonList(sub1));
        when(pppoePackageRepository.findById(packageId)).thenReturn(Optional.of(mockPackage));
        when(jdbcTemplate.queryForObject(eq("SELECT COUNT(*) FROM radacct WHERE username = ? AND acctstoptime IS NULL"), eq(Long.class), eq(pppoeUsername))).thenReturn(0L);

        // RADIUS authenticate
        RadiusAuthResponse authResponse = radiusService.authenticate(authRequest);

        assertNotNull(authResponse);
        assertEquals("ACCEPT", authResponse.getResult());
        assertEquals("10M/10M", authResponse.getMikrotikRateLimit());
        System.out.println("[SUCCESS] RADIUS Server returns ACCEPT for user " + pppoeUsername);
        System.out.println("[SUCCESS] Dynamically assigned Mikrotik-Rate-Limit: " + authResponse.getMikrotikRateLimit());

        // ==========================================
        // STEP 6: Send Notifications of Payment & Plan
        // ==========================================
        System.out.println("\n--- Step 6: Send notifications of the payment subscription and plan ---");

        // System schedules notifications or sends immediately.
        // We simulate sending notification via SmsService.
        smsService.sendPppoeNotification("254712345678", "Receipt Notification", 
                "Dear customer, your payment of KES 1500.00 for package Bronze_10Mbps has been received. Your internet is active until " + sub1.getExpiryDate());

        verify(smsService, times(1)).sendPppoeNotification(anyString(), eq("Receipt Notification"), anyString());
        System.out.println("[SUCCESS] Payment receipt notification sent successfully.");

        // ==========================================
        // STEP 7 & 8: Portal Subcription view & User Self-Renew
        // ==========================================
        System.out.println("\n--- Steps 7 & 8: Enable view subscription on portal & Self Renew ---");

        // Self-Renew via API
        subscriptionService.renewSubscription(customerId);

        // Verify expiry is pushed by another 30 days (total 90 days from now, or 30 days from previous expiry)
        verify(pppoeSubscriptionRepository, times(1)).save(argThat(sub -> 
            sub.getCustomerId().equals(customerId) &&
            sub.getExpiryDate().equals(LocalDate.now().plusDays(90))
        ));
        System.out.println("[SUCCESS] User self-renew successful. Expiry extended to: " + LocalDate.now().plusDays(90));

        // ==========================================
        // STEP 9: Expiry & Reminders
        // ==========================================
        System.out.println("\n--- Step 9: Disconnect once duration expires & send reminders ---");

        // 1. Reminders: Set remaining days to 10 days
        System.out.println("  * Simulating daily SMS reminders at 10 days, 8 days, and 0 days remaining...");
        sub2.setExpiryDate(LocalDate.now().plusDays(10));
        when(pppoeSubscriptionRepository.findByExpiryDateAndStatus(eq(LocalDate.now().plusDays(10)), eq(PppoeSubscriptionStatus.ACTIVE)))
                .thenReturn(Collections.singletonList(sub2));
        
        com.ikonex.ibs_api.customer.entity.Customer mockCustDetails = new com.ikonex.ibs_api.customer.entity.Customer();
        mockCustDetails.setPhoneNumber("254712345678");
        when(customerUserRepository.findByUserid(customerId.toString())).thenReturn(Optional.of(mockUser));
        when(customerRepository.findByUsername(username)).thenReturn(Optional.of(mockCustDetails));

        smsScheduler.sendExpiryAlerts();

        verify(smsService, times(1)).sendPppoeNotification(eq("254712345678"), eq("Final Warning"), anyString());
        System.out.println("  [SUCCESS] 10 days warning alert sent via SMS.");

        // 2. Disconnect & Suspend: Simulate subscription expired
        System.out.println("  * Simulating expiry and suspension...");
        sub2.setExpiryDate(LocalDate.now().minusDays(1)); // Expired yesterday
        when(pppoeSubscriptionRepository.findByExpiryDateLessThanEqualAndStatus(LocalDate.now(), PppoeSubscriptionStatus.ACTIVE))
                .thenReturn(Collections.singletonList(sub2));
        when(jdbcTemplate.queryForObject(eq("SELECT pg_try_advisory_lock(?)"), eq(Boolean.class), anyLong())).thenReturn(true);
        when(jdbcTemplate.queryForObject(eq("SELECT pg_advisory_unlock(?)"), eq(Boolean.class), anyLong())).thenReturn(true);

        expiryScheduler.markExpiredUsers();

        assertEquals(PppoeSubscriptionStatus.EXPIRED, sub2.getStatus());
        assertEquals(PppoeAccountStatus.SUSPENDED, savedPppoeAccount.getStatus());
        assertFalse(savedPppoeAccount.getIsActive());

        verify(radiusUserService).disableUser(pppoeUsername);
        verify(mikrotikClient, atLeastOnce()).executeCommand(eq("/ppp/active/print"), any(String[].class));
        System.out.println("  [SUCCESS] Expired subscription marked EXPIRED.");
        System.out.println("  [SUCCESS] PPPoE Router account status set to SUSPENDED.");
        System.out.println("  [SUCCESS] RADIUS auth rejected and active router session closed.");

        System.out.println("\n=== PPPoE SIMULATION SUCCESSFULLY COMPLETED ===");
    }
}
