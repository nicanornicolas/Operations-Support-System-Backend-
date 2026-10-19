package com.ikonex.ibs_api.domain.reconciliation.service;

import com.ikonex.ibs_api.customer.dto.CustomerDeviceRequest;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.service.CustomerDeviceService;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.entitlement.service.EntitlementService;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceOrder;
import com.ikonex.ibs_api.domain.reconciliation.repository.ServiceOrderRepository;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Production, 19 Oct: a paid TV purchase parked with a foreign-key error because the device row
 * was written with the customers id (11) while customer_devices.customer_idxno references users.
 */
class TvProvisioningDeviceOwnerTest {

    @Test
    void theTvDeviceRowPointsAtTheCustomersUsersRowNotTheCustomersRow() {
        CustomerRepository customers = mock(CustomerRepository.class);
        CustomerUserRepository users = mock(CustomerUserRepository.class);
        CompanyRepository companies = mock(CompanyRepository.class);
        NetPackageRepository packages = mock(NetPackageRepository.class);
        CustomerDeviceService devices = mock(CustomerDeviceService.class);
        ServiceOrderRepository orders = mock(ServiceOrderRepository.class);
        TvProvisioningService service = new TvProvisioningService(customers, users, companies, packages, devices,
                mock(EntitlementService.class), orders);

        when(packages.findById(64L)).thenReturn(Optional.of(NetPackage.builder().idxno(64L).price(new BigDecimal("500")).build()));
        Company company = new Company();
        company.setId(UUID.randomUUID());
        when(companies.findByCode("CMP-BDK-001")).thenReturn(Optional.of(company));
        when(orders.findByOrderNumber(anyString())).thenReturn(Optional.of(ServiceOrder.builder().id(UUID.randomUUID()).build()));

        // an existing customer: customers row 11 and users row 912 share the username
        CustomerUser user = CustomerUser.builder().username("tv_254700842535").companyId("CMP-BDK-001").build();
        user.setIdxno(912L);
        when(users.findByNormalizedPhone("254700842535")).thenReturn(List.of(user));
        when(customers.findByUsername("tv_254700842535")).thenReturn(Optional.of(Customer.builder().idxno(11L).username("tv_254700842535").build()));
        when(customers.findById(11L)).thenReturn(Optional.of(Customer.builder().idxno(11L).username("tv_254700842535").build()));
        when(users.findByUsername("tv_254700842535")).thenReturn(Optional.of(user));

        service.provisionTvForPayment(null, "254700842535", "D8:74:EF:B3:0B:09", 64L, "CMP-BDK-001", null, 64L,
                "TVP-1", new BigDecimal("500"));

        ArgumentCaptor<CustomerDeviceRequest> request = ArgumentCaptor.forClass(CustomerDeviceRequest.class);
        verify(devices).registerMabDevice(request.capture(), eq("TV"), any(), anyLong());
        assertEquals(912L, request.getValue().getCustomerIdxno());
    }
}
