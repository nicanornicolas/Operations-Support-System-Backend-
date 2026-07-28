package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.MacUtils;
import com.ikonex.ibs_api.customer.dto.CustomerDeviceRequest;
import com.ikonex.ibs_api.customer.dto.CustomerDeviceResponse;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerDevice;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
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
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class CustomerDeviceService {

    private static final Pattern MAC_PATTERN = Pattern.compile("^([0-9A-F]{2}:){5}[0-9A-F]{2}$");
    private static final String RANDOMIZED_MAC_WARNING =
            "This MAC address is locally administered and may be randomized. Use the device hardware MAC for reliable MAB.";

    private final CustomerDeviceRepository customerDeviceRepository;
    private final CustomerRepository customerRepository;
    private final CustomerUserRepository customerUserRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final JdbcTemplate jdbcTemplate;

    @Transactional
    public CustomerDeviceResponse registerDevice(CustomerDeviceRequest request) {
        String normalizedMac = normalizeMacAddress(request.getMacAddress());
        if (customerDeviceRepository.existsByMacAddress(normalizedMac)) {
            throw new ApiException("MAC address is already registered", HttpStatus.CONFLICT);
        }

        Customer customer = findActiveCustomer(request.getCustomerIdxno());
        PppoeSubscription subscription = findActiveSubscription(customer);
        PppoePackage pppoePackage = pppoePackageRepository.findById(subscription.getPackageId())
                .orElseThrow(() -> new ApiException("Active subscription package not found", HttpStatus.NOT_FOUND));

        CustomerDevice device = CustomerDevice.builder()
                .customerIdxno(customer.getIdxno())
                .macAddress(normalizedMac)
                .deviceName(request.getDeviceName().trim())
                .status(CustomerDeviceStatus.ACTIVE)
                .build();

        CustomerDevice savedDevice = customerDeviceRepository.save(device);
        syncRadiusUser(savedDevice.getMacAddress(), buildRateLimit(pppoePackage));
        return toResponse(savedDevice);
    }

    @Transactional
    public CustomerDeviceResponse syncDeviceWithBilling(Long deviceIdxno) {
        CustomerDevice device = findDevice(deviceIdxno);
        Customer customer = findActiveCustomer(device.getCustomerIdxno());
        Optional<PppoeSubscription> activeSubscription = findActiveSubscriptionOptional(customer);

        if (activeSubscription.isEmpty()) {
            disableDevice(device);
            return toResponse(device);
        }

        PppoePackage pppoePackage = pppoePackageRepository.findById(activeSubscription.get().getPackageId())
                .orElseThrow(() -> new ApiException("Active subscription package not found", HttpStatus.NOT_FOUND));
        device.setStatus(CustomerDeviceStatus.ACTIVE);
        CustomerDevice savedDevice = customerDeviceRepository.save(device);
        syncRadiusUser(savedDevice.getMacAddress(), buildRateLimit(pppoePackage));
        return toResponse(savedDevice);
    }

    public List<CustomerDeviceResponse> getCustomerDevices(Long customerIdxno) {
        if (!customerRepository.existsById(customerIdxno)) {
            throw new ApiException("Customer not found", HttpStatus.NOT_FOUND);
        }
        return customerDeviceRepository.findByCustomerIdxno(customerIdxno).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public void deleteDevice(Long deviceIdxno) {
        CustomerDevice device = findDevice(deviceIdxno);
        deleteRadiusUser(device.getMacAddress());
        customerDeviceRepository.delete(device);
    }

    private Customer findActiveCustomer(Long customerIdxno) {
        Customer customer = customerRepository.findById(customerIdxno)
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        if (!Boolean.TRUE.equals(customer.getIsActive()) || !Boolean.TRUE.equals(customer.getIsSubActive())) {
            throw new ApiException("Customer is not active", HttpStatus.BAD_REQUEST);
        }
        return customer;
    }

    private PppoeSubscription findActiveSubscription(Customer customer) {
        return findActiveSubscriptionOptional(customer)
                .orElseThrow(() -> new ApiException("Customer has no active PPPoE subscription", HttpStatus.BAD_REQUEST));
    }

    private Optional<PppoeSubscription> findActiveSubscriptionOptional(Customer customer) {
        return resolvePppoeCustomerIds(customer).stream()
                .flatMap(customerId -> pppoeSubscriptionRepository
                        .findByCustomerIdAndStatus(customerId, PppoeSubscriptionStatus.ACTIVE)
                        .stream())
                .filter(subscription -> Boolean.TRUE.equals(subscription.getIsActive()))
                .filter(subscription -> subscription.getExpiryDate() != null)
                .filter(subscription -> !subscription.getExpiryDate().isBefore(LocalDate.now()))
                .max(Comparator.comparing(PppoeSubscription::getCreatedAt, Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    private Set<UUID> resolvePppoeCustomerIds(Customer customer) {
        Set<UUID> customerIds = new LinkedHashSet<>();
        customerUserRepository.findByUsername(customer.getUsername())
                .map(user -> parseUuid(user.getUserid()))
                .filter(Optional::isPresent)
                .map(Optional::get)
                .ifPresent(customerIds::add);
        pppoeAccountRepository.findByUsername(customer.getUsername())
                .map(PppoeAccount::getCustomerId)
                .ifPresent(customerIds::add);
        if (customerIds.isEmpty()) {
            throw new ApiException("No PPPoE customer mapping found for customer " + customer.getIdxno(), HttpStatus.NOT_FOUND);
        }
        return customerIds;
    }

    private Optional<UUID> parseUuid(String value) {
        try {
            return value == null ? Optional.empty() : Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    private CustomerDevice findDevice(Long deviceIdxno) {
        return customerDeviceRepository.findById(deviceIdxno)
                .orElseThrow(() -> new ApiException("Customer device not found", HttpStatus.NOT_FOUND));
    }

    private void disableDevice(CustomerDevice device) {
        device.setStatus(CustomerDeviceStatus.DISABLED);
        customerDeviceRepository.save(device);
        deleteRadiusUser(device.getMacAddress());
    }

    private void syncRadiusUser(String macAddress, String rateLimit) {
        deleteRadiusUser(macAddress);
        jdbcTemplate.update(
                "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, 'Cleartext-Password', ':=', ?)",
                macAddress,
                macAddress);
        jdbcTemplate.update(
                "INSERT INTO radreply (username, attribute, op, value) VALUES (?, 'Mikrotik-Rate-Limit', ':=', ?)",
                macAddress,
                rateLimit);
    }

    private void deleteRadiusUser(String macAddress) {
        jdbcTemplate.update("DELETE FROM radcheck WHERE username = ?", macAddress);
        jdbcTemplate.update("DELETE FROM radreply WHERE username = ?", macAddress);
    }

    private String buildRateLimit(PppoePackage pppoePackage) {
        Long downloadSpeed = pppoePackage.getDownloadSpeed();
        Long uploadSpeed = pppoePackage.getUploadSpeed();
        if (downloadSpeed == null || downloadSpeed <= 0 || uploadSpeed == null || uploadSpeed <= 0) {
            throw new ApiException("Package download and upload speeds are required for MAB", HttpStatus.BAD_REQUEST);
        }
        return downloadSpeed + "M/" + uploadSpeed + "M";
    }

    private String normalizeMacAddress(String macAddress) {
        String normalizedMac;
        try {
            normalizedMac = MacUtils.normalize(macAddress);
        } catch (IllegalArgumentException ex) {
            throw new ApiException("MAC address must use XX:XX:XX:XX:XX:XX format", HttpStatus.BAD_REQUEST);
        }
        if (!MAC_PATTERN.matcher(normalizedMac).matches()) {
            throw new ApiException("MAC address must use XX:XX:XX:XX:XX:XX format", HttpStatus.BAD_REQUEST);
        }
        if (!normalizedMac.equals(macAddress == null ? null : macAddress.trim())) {
            log.info("[CustomerDevice] Normalized MAC input from '{}' to '{}'", macAddress, normalizedMac);
        }
        return normalizedMac;
    }

    private CustomerDeviceResponse toResponse(CustomerDevice device) {
        boolean locallyAdministered = isLocallyAdministered(device.getMacAddress());
        return CustomerDeviceResponse.builder()
                .idxno(device.getIdxno())
                .customerIdxno(device.getCustomerIdxno())
                .macAddress(device.getMacAddress())
                .deviceName(device.getDeviceName())
                .status(device.getStatus())
                .createdAt(device.getCreatedAt())
                .updatedAt(device.getUpdatedAt())
                .locallyAdministeredMac(locallyAdministered)
                .macWarning(locallyAdministered ? RANDOMIZED_MAC_WARNING : null)
                .build();
    }

    private boolean isLocallyAdministered(String macAddress) {
        int firstOctet = Integer.parseInt(macAddress.substring(0, 2), 16);
        return (firstOctet & 0x02) == 0x02;
    }
}
