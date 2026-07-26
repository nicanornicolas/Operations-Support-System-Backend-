package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.ImportClientResultDto;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientImportEvalTest {

    @Mock private CustomerUserRepository customerUserRepository;
    @Mock private SubscriberRepository subscriberRepository;
    @Mock private PppoePackageRepository pppoePackageRepository;
    @Mock private NetworkDeviceRepository networkDeviceRepository;
    @Mock private RadiusUserService radiusUserService;
    @Mock private HotspotRadiusService hotspotRadiusService;
    @Mock private PasswordEncoder passwordEncoder;

    @Test
    void csvSpecAcceptanceMatrix() {
        ClientImportService service = new ClientImportService(
                customerUserRepository,
                subscriberRepository,
                pppoePackageRepository,
                networkDeviceRepository,
                radiusUserService,
                hotspotRadiusService,
                passwordEncoder,
                new ImmediateTransactionManager()
        );
        when(customerUserRepository.findByUsernameIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByEmailIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByPhoneNumberIn(any(Collection.class))).thenReturn(List.of());
        when(pppoePackageRepository.findAll()).thenReturn(List.of(
                PppoePackage.builder().name("Home 10M").mikrotikRateLimit("10M/10M").build()
        ));

        ImportClientResultDto result = service.importClients(csvResource("client-import-sample.csv"), true);

        assertEquals(4, result.getTotalRows());
        assertEquals(2, result.getSuccessCount());
        assertEquals(2, result.getFailedCount());
    }

    @Test
    void import50kClientsPerformance() {
        ClientImportService service = new ClientImportService(
                customerUserRepository,
                subscriberRepository,
                pppoePackageRepository,
                networkDeviceRepository,
                radiusUserService,
                hotspotRadiusService,
                passwordEncoder,
                new ImmediateTransactionManager()
        );
        when(customerUserRepository.findByUsernameIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByEmailIn(any(Collection.class))).thenReturn(List.of());
        when(customerUserRepository.findByPhoneNumberIn(any(Collection.class))).thenReturn(List.of());
        when(pppoePackageRepository.findAll()).thenReturn(List.of(
                PppoePackage.builder().name("Home 10M").mikrotikRateLimit("10M/10M").build()
        ));
        when(passwordEncoder.encode(any())).thenReturn("hashed-pass");

        StringBuilder csvBuilder = new StringBuilder(50000 * 120);
        csvBuilder.append("Username,First name,Last name,Email,Phone,Account #,Connection,Status,Package,NAS,Last online,Expiry\n");
        for (int i = 1; i <= 50000; i++) {
            csvBuilder.append("user_").append(i)
                    .append(",User").append(i)
                    .append(",Test,user_").append(i).append("@example.com,0700")
                    .append(String.format("%06d", i))
                    .append(",ACC-").append(i)
                    .append(",PPPOE,Active,Home 10M,,2026-07-21 10:15:00,2026-08-21 10:15:00\n");
        }

        MockMultipartFile file = new MockMultipartFile(
                "file", "50k_clients.csv", "text/csv", csvBuilder.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)
        );

        long start = System.currentTimeMillis();
        ImportClientResultDto result = service.importClients(file, false);
        long elapsed = System.currentTimeMillis() - start;

        System.out.println("Imported 50,000 clients in " + elapsed + " ms (" + (elapsed / 1000.0) + " seconds)");

        assertEquals(50000, result.getTotalRows());
        assertEquals(50000, result.getSuccessCount());
        assertEquals(0, result.getFailedCount());
    }

    private MockMultipartFile csvResource(String path) {
        try (InputStream inputStream = getClass().getClassLoader().getResourceAsStream(path)) {
            if (inputStream == null) {
                throw new IllegalArgumentException("Missing test CSV resource: " + path);
            }
            return new MockMultipartFile(
                    "file",
                    path,
                    "text/csv",
                    inputStream.readAllBytes()
            );
        } catch (IOException ex) {
            throw new IllegalStateException("Unable to read test CSV resource: " + path, ex);
        }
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
