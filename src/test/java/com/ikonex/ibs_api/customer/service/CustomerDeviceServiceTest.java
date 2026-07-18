package com.ikonex.ibs_api.customer.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ikonex.ibs_api.customer.dto.CustomerDeviceRequest;
import com.ikonex.ibs_api.customer.dto.CustomerDeviceResponse;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerDevice;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.CustomerDeviceStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerDeviceRepository;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

@ExtendWith(MockitoExtension.class)
class CustomerDeviceServiceTest {

    @Mock private CustomerDeviceRepository customerDeviceRepository;
    @Mock private CustomerRepository customerRepository;
    @Mock private CustomerUserRepository customerUserRepository;
    @Mock private PppoeAccountRepository pppoeAccountRepository;
    @Mock private PppoeSubscriptionRepository pppoeSubscriptionRepository;
    @Mock private PppoePackageRepository pppoePackageRepository;
    @Mock private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private CustomerDeviceService customerDeviceService;

    private UUID pppoeCustomerId;
    private UUID packageId;
    private Customer customer;
    private CustomerUser customerUser;
    private PppoeSubscription subscription;
    private PppoePackage pppoePackage;

    @BeforeEach
    void setUp() {
        pppoeCustomerId = UUID.randomUUID();
        packageId = UUID.randomUUID();
        customer = Customer.builder()
                .idxno(11L)
                .username("brian")
                .isActive(true)
                .isSubActive(true)
                .build();
        customerUser = CustomerUser.builder()
                .idxno(11L)
                .username("brian")
                .userid(pppoeCustomerId.toString())
                .build();
        subscription = PppoeSubscription.builder()
                .id(UUID.randomUUID())
                .customerId(pppoeCustomerId)
                .packageId(packageId)
                .status(PppoeSubscriptionStatus.ACTIVE)
                .expiryDate(LocalDate.now().plusDays(7))
                .createdAt(LocalDateTime.now())
                .isActive(true)
                .build();
        pppoePackage = PppoePackage.builder()
                .id(packageId)
                .downloadSpeed(10L)
                .uploadSpeed(5L)
                .build();
    }

    @Test
    void registerDeviceNormalizesMacAndWritesRadiusRows() {
        CustomerDeviceRequest request = new CustomerDeviceRequest();
        request.setCustomerIdxno(11L);
        request.setMacAddress("ac:bb:cc:dd:ee:ff");
        request.setDeviceName("Living Room TV");

        when(customerDeviceRepository.existsByMacAddress("AC:BB:CC:DD:EE:FF")).thenReturn(false);
        when(customerRepository.findById(11L)).thenReturn(Optional.of(customer));
        when(customerUserRepository.findByUsername("brian")).thenReturn(Optional.of(customerUser));
        when(pppoeAccountRepository.findByUsername("brian")).thenReturn(Optional.empty());
        when(pppoeSubscriptionRepository.findByCustomerIdAndStatus(pppoeCustomerId, PppoeSubscriptionStatus.ACTIVE))
                .thenReturn(List.of(subscription));
        when(pppoePackageRepository.findById(packageId)).thenReturn(Optional.of(pppoePackage));
        when(customerDeviceRepository.save(any(CustomerDevice.class))).thenAnswer(invocation -> {
            CustomerDevice device = invocation.getArgument(0);
            device.setIdxno(99L);
            return device;
        });

        CustomerDeviceResponse response = customerDeviceService.registerDevice(request);

        assertEquals(99L, response.getIdxno());
        assertEquals("AC:BB:CC:DD:EE:FF", response.getMacAddress());
        assertEquals(CustomerDeviceStatus.ACTIVE, response.getStatus());
        assertFalse(response.getLocallyAdministeredMac());
        verify(jdbcTemplate).update("DELETE FROM radcheck WHERE username = ?", "AC:BB:CC:DD:EE:FF");
        verify(jdbcTemplate).update("DELETE FROM radreply WHERE username = ?", "AC:BB:CC:DD:EE:FF");
        verify(jdbcTemplate).update(
                eq("INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)"),
                eq("AC:BB:CC:DD:EE:FF"),
                eq("AC:BB:CC:DD:EE:FF"));
        verify(jdbcTemplate).update(
                eq("INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)"),
                eq("AC:BB:CC:DD:EE:FF"),
                eq("10M/5M"));
    }

    @Test
    void deleteDeviceRemovesRadiusRowsBeforeDeletingDevice() {
        CustomerDevice device = CustomerDevice.builder()
                .idxno(99L)
                .customerIdxno(11L)
                .macAddress("AA:BB:CC:DD:EE:FF")
                .deviceName("Living Room TV")
                .status(CustomerDeviceStatus.ACTIVE)
                .build();
        when(customerDeviceRepository.findById(99L)).thenReturn(Optional.of(device));

        customerDeviceService.deleteDevice(99L);

        verify(jdbcTemplate).update("DELETE FROM radcheck WHERE username = ?", "AA:BB:CC:DD:EE:FF");
        verify(jdbcTemplate).update("DELETE FROM radreply WHERE username = ?", "AA:BB:CC:DD:EE:FF");
        verify(customerDeviceRepository).delete(device);
    }

    @Test
    void syncDeviceDisablesRadiusWhenSubscriptionExpired() {
        CustomerDevice device = CustomerDevice.builder()
                .idxno(99L)
                .customerIdxno(11L)
                .macAddress("AA:BB:CC:DD:EE:FF")
                .deviceName("Living Room TV")
                .status(CustomerDeviceStatus.ACTIVE)
                .build();
        subscription.setExpiryDate(LocalDate.now().minusDays(1));
        when(customerDeviceRepository.findById(99L)).thenReturn(Optional.of(device));
        when(customerRepository.findById(11L)).thenReturn(Optional.of(customer));
        when(customerUserRepository.findByUsername("brian")).thenReturn(Optional.of(customerUser));
        when(pppoeAccountRepository.findByUsername("brian")).thenReturn(Optional.empty());
        when(pppoeSubscriptionRepository.findByCustomerIdAndStatus(pppoeCustomerId, PppoeSubscriptionStatus.ACTIVE))
                .thenReturn(List.of(subscription));
        when(customerDeviceRepository.save(any(CustomerDevice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        CustomerDeviceResponse response = customerDeviceService.syncDeviceWithBilling(99L);

        assertEquals(CustomerDeviceStatus.DISABLED, response.getStatus());
        verify(jdbcTemplate).update("DELETE FROM radcheck WHERE username = ?", "AA:BB:CC:DD:EE:FF");
        verify(jdbcTemplate).update("DELETE FROM radreply WHERE username = ?", "AA:BB:CC:DD:EE:FF");
    }

    @Test
    void locallyAdministeredMacReturnsWarning() {
        CustomerDevice device = CustomerDevice.builder()
                .idxno(99L)
                .customerIdxno(11L)
                .macAddress("02:BB:CC:DD:EE:FF")
                .deviceName("Console")
                .status(CustomerDeviceStatus.ACTIVE)
                .build();
        when(customerRepository.existsById(11L)).thenReturn(true);
        when(customerDeviceRepository.findByCustomerIdxno(11L)).thenReturn(List.of(device));

        CustomerDeviceResponse response = customerDeviceService.getCustomerDevices(11L).get(0);

        assertEquals(true, response.getLocallyAdministeredMac());
        assertNotNull(response.getMacWarning());
    }
}
