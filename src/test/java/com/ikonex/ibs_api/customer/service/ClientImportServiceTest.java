package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.ImportClientResultDto;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientImportServiceTest {

    @Mock private CustomerUserRepository customerUserRepository;
    @Mock private SubscriberRepository subscriberRepository;
    @Mock private PppoePackageRepository pppoePackageRepository;
    @Mock private NetworkDeviceRepository networkDeviceRepository;
    @Mock private RadiusUserService radiusUserService;
    @Mock private HotspotRadiusService hotspotRadiusService;
    @Mock private PasswordEncoder passwordEncoder;

    private ClientImportService clientImportService;

    @BeforeEach
    void setUp() {
        clientImportService = new ClientImportService(
                customerUserRepository,
                subscriberRepository,
                pppoePackageRepository,
                networkDeviceRepository,
                radiusUserService,
                hotspotRadiusService,
                passwordEncoder,
                new ImmediateTransactionManager()
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        UserPrincipal.builder()
                                .username("admin")
                                .role("ADMIN")
                                .stationId("ST-1")
                                .companyId("CO-1")
                                .build(),
                        null
                )
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void dryRunValidatesRowsWithoutWriting() {
        PppoePackage packageEntity = PppoePackage.builder()
                .name("Home 10M")
                .mikrotikRateLimit("10M/10M")
                .build();
        when(customerUserRepository.findByUsernameIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByEmailIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByPhoneNumberIn(any(Collection.class))).thenReturn(List.of());
        when(pppoePackageRepository.findAll()).thenReturn(List.of(packageEntity));

        ImportClientResultDto result = clientImportService.importClients(csv("""
                Username,"First name","Last name",Email,Phone,"Account #",Connection,Status,Package,NAS,"Last online",Expiry
                alice,Alice,Otieno,alice@example.com,0700000001,ACC-1,PPPOE,Active,Home 10M,,2026-07-21 10:15:00,2026-08-21T10:15:00
                alice2,Alice,Otieno,alice2@example.com,0700000002,ACC-2,BAD,Active,Home 10M,,,
                """), true);

        assertEquals(2, result.getTotalRows());
        assertEquals(1, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertTrue(result.getErrors().get(0).getMessage().contains("Connection must be PPPOE or HOTSPOT"));
        verify(customerUserRepository, never()).saveAll(any());
        verify(subscriberRepository, never()).saveAll(any());
        verify(radiusUserService, never()).createUsersBatch(any());
    }

    @Test
    void importsNewPppoeClientWithDefaultsAndRadiusProvisioning() {
        PppoePackage packageEntity = PppoePackage.builder()
                .name("Home 10M")
                .mikrotikRateLimit("10M/10M")
                .build();
        when(customerUserRepository.findByUsernameIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByEmailIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByPhoneNumberIn(any(Collection.class))).thenReturn(List.of());
        when(pppoePackageRepository.findAll()).thenReturn(List.of(packageEntity));
        when(passwordEncoder.encode(any())).thenReturn("hashed-password");
        doAnswer(invocation -> {
            Iterable<CustomerUser> users = invocation.getArgument(0);
            long id = 10;
            for (CustomerUser user : users) {
                user.setIdxno(id++);
            }
            return users;
        }).when(customerUserRepository).saveAll(any());

        ImportClientResultDto result = clientImportService.importClients(csv("""
                Username,"First name","Last name",Email,Phone,"Account #",Connection,Status,Package,NAS,"Last online",Expiry
                alice,,Otieno,alice@example.com,0700000001,,PPPOE,Active,Home 10M,,2026-07-21 10:15:00,2026-08-21 10:15:00
                """), false);

        assertEquals(1, result.getTotalRows());
        assertEquals(1, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());

        ArgumentCaptor<Iterable<CustomerUser>> userCaptor = ArgumentCaptor.forClass(Iterable.class);
        verify(customerUserRepository).saveAll(userCaptor.capture());
        CustomerUser savedUser = userCaptor.getValue().iterator().next();
        assertEquals("alice", savedUser.getUsername());
        assertTrue(savedUser.getUserid().startsWith("U-"));
        assertEquals("hashed-password", savedUser.getPassword());
        assertEquals("Imported", savedUser.getFirstname());
        assertEquals("Otieno", savedUser.getOtherName());
        assertEquals("ST-1", savedUser.getStationId());
        assertEquals("CO-1", savedUser.getCompanyId());
        assertTrue(savedUser.getIsActive());

        ArgumentCaptor<Iterable<Subscriber>> subscriberCaptor = ArgumentCaptor.forClass(Iterable.class);
        verify(subscriberRepository).saveAll(subscriberCaptor.capture());
        Subscriber savedSubscriber = subscriberCaptor.getValue().iterator().next();
        assertEquals(10L, savedSubscriber.getUserIdxno());
        assertEquals("alice", savedSubscriber.getAcno());
        assertEquals("127.0.0.1", savedSubscriber.getIp());
        assertEquals("Home 10M", savedSubscriber.getPackageName());
        assertEquals("pppoe", savedSubscriber.getCusttype());
        assertNotNull(savedSubscriber.getLastActiveDate());
        assertNotNull(savedSubscriber.getExpiryDate());

        ArgumentCaptor<List<RadiusUserService.RadiusUserBatchRequest>> pppoeBatchCaptor = ArgumentCaptor.forClass(List.class);
        verify(radiusUserService).createUsersBatch(pppoeBatchCaptor.capture());
        List<RadiusUserService.RadiusUserBatchRequest> batchReqs = pppoeBatchCaptor.getValue();
        assertEquals(1, batchReqs.size());
        RadiusUserService.RadiusUserBatchRequest batchReq = batchReqs.get(0);
        assertEquals("alice", batchReq.username());
        assertTrue(batchReq.password().startsWith("IBS-"));
        assertEquals("10M/10M", batchReq.rateLimit());
        assertEquals(savedSubscriber.getExpiryDate(), batchReq.expiryDate());
    }

    @Test
    void rejectsEmailOwnedByDifferentCustomer() {
        CustomerUser otherUser = CustomerUser.builder()
                .idxno(99L)
                .username("other")
                .email("alice@example.com")
                .build();
        when(customerUserRepository.findByUsernameIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByEmailIn(any(Collection.class))).thenReturn(List.of(otherUser));
        when(customerUserRepository.findByPhoneNumberIn(any(Collection.class))).thenReturn(List.of());
        when(pppoePackageRepository.findAll()).thenReturn(List.of());

        ImportClientResultDto result = clientImportService.importClients(csv("""
                Username,"First name","Last name",Email,Phone,"Account #",Connection,Status,Package,NAS,"Last online",Expiry
                alice,Alice,Otieno,alice@example.com,0700000001,ACC-1,HOTSPOT,Active,,,,
                """), false);

        assertEquals(1, result.getTotalRows());
        assertEquals(0, result.getSuccessCount());
        assertEquals(1, result.getFailedCount());
        assertTrue(result.getErrors().get(0).getMessage().contains("Email already belongs to another customer"));
        verify(hotspotRadiusService, never()).createHotspotUsersBatch(any());
    }

    @Test
    void updatesExistingPppoeClientWithoutOverwritingRadiusPasswordWithNull() {
        CustomerUser existingUser = CustomerUser.builder()
                .idxno(10L)
                .username("alice")
                .firstname("Alice")
                .email("alice@example.com")
                .phoneNumber("0700000001")
                .build();
        Subscriber existingSubscriber = Subscriber.builder()
                .idxno(20L)
                .userIdxno(10L)
                .acno("OLD-ACC")
                .ip("10.0.0.5")
                .packageName("Old Package")
                .custtype("pppoe")
                .build();
        PppoePackage packageEntity = PppoePackage.builder()
                .name("Home 10M")
                .mikrotikRateLimit("10M/10M")
                .build();
        when(customerUserRepository.findByUsernameIn(any(Collection.class))).thenReturn(List.of(existingUser));
        when(customerUserRepository.findByEmailIn(any(Collection.class))).thenReturn(List.of(existingUser));
        when(customerUserRepository.findByPhoneNumberIn(any(Collection.class))).thenReturn(List.of(existingUser));
        when(subscriberRepository.findByUserIdxnoIn(any(Collection.class))).thenReturn(List.of(existingSubscriber));
        when(pppoePackageRepository.findAll()).thenReturn(List.of(packageEntity));

        ImportClientResultDto result = clientImportService.importClients(csv("""
                Username,"First name","Last name",Email,Phone,"Account #",Connection,Status,Package,NAS,"Last online",Expiry
                alice,Alicia,Otieno,alice@example.com,0700000001,ACC-1,PPPOE,Active,Home 10M,,2026-07-21 10:15:00,2026-08-21 10:15:00
                """), false);

        assertEquals(1, result.getSuccessCount());
        assertEquals("Alicia", existingUser.getFirstname());
        assertEquals("ACC-1", existingSubscriber.getAcno());
        assertEquals("10.0.0.5", existingSubscriber.getIp());
        assertEquals("Home 10M", existingSubscriber.getPackageName());
        verify(radiusUserService, never()).createUsersBatch(any());
    }

    @Test
    void rejectsMissingRequiredHeader() {
        ImportClientResultDto result = clientImportService.importClients(csv("""
                Username,Email
                alice,alice@example.com
                """), true);

        assertFalse(result.getErrors().isEmpty());
        assertTrue(result.getErrors().stream().anyMatch(error -> error.getMessage().contains("Missing required CSV header: First name")));
        verify(customerUserRepository, never()).findByUsernameIn(any());
    }

    private MockMultipartFile csv(String content) {
        return new MockMultipartFile(
                "file",
                "clients.csv",
                "text/csv",
                content.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static class ImmediateTransactionManager implements PlatformTransactionManager {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    }
}
