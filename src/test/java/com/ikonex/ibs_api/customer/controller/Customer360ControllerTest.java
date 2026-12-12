package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.customer.dto.CustomerNoteResponse;
import com.ikonex.ibs_api.customer.dto.CustomerPppoeOverview;
import com.ikonex.ibs_api.customer.dto.CreateNoteRequest;
import com.ikonex.ibs_api.customer.dto.LiveSpeedGaugeResponse;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.entity.CustomerNote;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerNoteRepository;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.customer.repository.SmsMessageRepository;
import com.ikonex.ibs_api.customer.service.CustomerAnalyticsService;
import com.ikonex.ibs_api.customer.service.CustomerService;
import com.ikonex.ibs_api.customer.service.SubscriberLiveMetricsService;
import com.ikonex.ibs_api.customer.dto.CustomerResponse;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.tickets.dto.TicketResponse;
import com.ikonex.ibs_api.tickets.repository.TicketRepository;
import com.ikonex.ibs_api.tickets.service.TicketService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Track 3 — cockpit controller wiring: every handler funnels through the
 * CustomerService per-call scope guard (403 propagates), note creation applies the
 * effective-company rule (TenantContext → principal → customer), and the
 * Packages tab maps accounts + subscriptions (incl. package names).
 */
class Customer360ControllerTest {

    private CustomerService customerService;
    private SubscriberLiveMetricsService liveMetricsService;
    private CustomerAnalyticsService analyticsService;
    private CustomerNoteRepository customerNoteRepository;
    private SmsMessageRepository smsMessageRepository;
    private PppoePaymentRepository pppoePaymentRepository;
    private PppoeAccountRepository pppoeAccountRepository;
    private PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private PppoePackageRepository pppoePackageRepository;
    private CustomerRepository customerRepository;
    private TicketRepository ticketRepository;
    private TicketService ticketService;

    private Customer360Controller controller;

    @BeforeEach
    void setUp() {
        customerService = mock(CustomerService.class);
        liveMetricsService = mock(SubscriberLiveMetricsService.class);
        analyticsService = mock(CustomerAnalyticsService.class);
        customerNoteRepository = mock(CustomerNoteRepository.class);
        smsMessageRepository = mock(SmsMessageRepository.class);
        pppoePaymentRepository = mock(PppoePaymentRepository.class);
        pppoeAccountRepository = mock(PppoeAccountRepository.class);
        pppoeSubscriptionRepository = mock(PppoeSubscriptionRepository.class);
        pppoePackageRepository = mock(PppoePackageRepository.class);
        customerRepository = mock(CustomerRepository.class);
        ticketRepository = mock(TicketRepository.class);
        ticketService = mock(TicketService.class);
        controller = new Customer360Controller(customerService, liveMetricsService, analyticsService,
                customerNoteRepository, smsMessageRepository, pppoePaymentRepository, pppoeAccountRepository,
                pppoeSubscriptionRepository, pppoePackageRepository, customerRepository, ticketRepository, ticketService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    @Test
    void liveSpeedFunnelsThroughScopeGuardAndReturnsGauge() {
        when(customerService.getById(1L)).thenReturn(customer("user1", "CMP-A"));
        when(liveMetricsService.queryLiveSpeed(1L)).thenReturn(LiveSpeedGaugeResponse.builder()
                .online(true)
                .downloadMbps(new BigDecimal("2.50"))
                .uploadMbps(new BigDecimal("1.25"))
                .routerName("R1")
                .build());

        ResponseEntity<ApiResponse<LiveSpeedGaugeResponse>> response = controller.getLiveSpeed(1L);

        assertNotNull(response.getBody());
        org.junit.jupiter.api.Assertions.assertTrue(response.getBody().isSuccess());
        assertEquals(2.50, response.getBody().getData().getDownloadMbps().doubleValue());
    }

    @Test
    void crossTenantScopeFailurePropagatesFromGetById() {
        when(customerService.getById(1L))
                .thenThrow(new ApiException("Access denied: customer is not in your company scope", HttpStatus.FORBIDDEN));

        ApiException ex = assertThrows(ApiException.class, () -> controller.getLiveSpeed(1L));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());

        ex = assertThrows(ApiException.class, () -> controller.getPppoeOverview(1L));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
    }

    @Test
    void noteCreatePrefersTenantContextCompany() throws Exception {
        setPrincipal("staff", "03", "st1", "CMP-PRINCIPAL");
        TenantContext.setCompanyCode("CMP-TENANT");
        when(customerService.getById(1L)).thenReturn(customer("user1", "CMP-CUSTOMER"));
        when(customerNoteRepository.save(any(CustomerNote.class))).thenAnswer(inv -> inv.getArgument(0));

        ResponseEntity<ApiResponse<CustomerNoteResponse>> response =
                controller.createNote(1L, new CreateNoteRequest2("hello"));

        ArgumentCaptor<CustomerNote> captor = ArgumentCaptor.forClass(CustomerNote.class);
        verify(customerNoteRepository).save(captor.capture());
        assertEquals("CMP-TENANT", captor.getValue().getCompanyId());
        assertEquals("staff", captor.getValue().getAuthorUsername());
    }

    @Test
    void noteCreateFallsBackToPrincipalCompanyClaim() throws Exception {
        setPrincipal("staff", "03", "st1", "CMP-PRINCIPAL");
        when(customerService.getById(1L)).thenReturn(customer("user1", "CMP-CUSTOMER"));
        when(customerNoteRepository.save(any(CustomerNote.class))).thenAnswer(inv -> inv.getArgument(0));

        controller.createNote(1L, new CreateNoteRequest2("hello"));

        ArgumentCaptor<CustomerNote> captor = ArgumentCaptor.forClass(CustomerNote.class);
        verify(customerNoteRepository).save(captor.capture());
        assertEquals("CMP-PRINCIPAL", captor.getValue().getCompanyId());
    }

    @Test
    void noteCreateFallsBackToCustomerCompanyForBypassRoles() throws Exception {
        setPrincipal("root", "SYSADMIN", null, null);
        when(customerService.getById(1L)).thenReturn(customer("user1", "CMP-CUSTOMER"));
        when(customerNoteRepository.save(any(CustomerNote.class))).thenAnswer(inv -> inv.getArgument(0));

        controller.createNote(1L, new CreateNoteRequest2("hello"));

        ArgumentCaptor<CustomerNote> captor = ArgumentCaptor.forClass(CustomerNote.class);
        verify(customerNoteRepository).save(captor.capture());
        assertEquals("CMP-CUSTOMER", captor.getValue().getCompanyId());
    }

    @Test
    void noteCreateWithoutAnyCompanyThrowsBadRequest() {
        when(customerService.getById(1L)).thenReturn(customer("user1", null));

        ApiException ex = assertThrows(ApiException.class, () -> controller.createNote(1L, new CreateNoteRequest2("hello")));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
    }

    @Test
    void pppoeOverviewMapsAccountsAndSubscriptionsWithPackageNames() {
        when(customerService.getById(1L)).thenReturn(customer("user1", "CMP-A"));
        UUID accountId = UUID.randomUUID();
        UUID packageId = UUID.randomUUID();
        when(pppoeAccountRepository.findByCustomerIdxno(1L)).thenReturn(List.of(
                PppoeAccount.builder()
                        .id(accountId)
                        .username("user1")
                        .routerIp("10.0.0.1")
                        .networkDeviceId(10L)
                        .status(PppoeAccountStatus.ACTIVE)
                        .isActive(true)
                        .build()));
        when(pppoeSubscriptionRepository.findByCustomerIdxno(1L)).thenReturn(List.of(
                PppoeSubscription.builder()
                        .id(UUID.randomUUID())
                        .packageId(packageId)
                        .status(PppoeSubscriptionStatus.ACTIVE)
                        .startDate(LocalDate.of(2026, 9, 1))
                        .expiryDate(LocalDate.of(2026, 10, 1))
                        .isActive(true)
                        .build()));
        when(pppoePackageRepository.findById(packageId)).thenReturn(Optional.of(
                PppoePackage.builder().id(packageId).name("Home Plus").build()));

        ResponseEntity<ApiResponse<CustomerPppoeOverview>> response = controller.getPppoeOverview(1L);

        assertNotNull(response.getBody());
        CustomerPppoeOverview overview = response.getBody().getData();
        assertEquals(1, overview.getAccounts().size());
        assertEquals("user1", overview.getAccounts().get(0).getUsername());
        assertEquals(10L, overview.getAccounts().get(0).getNetworkDeviceId());
        assertEquals("Home Plus", overview.getSubscriptions().get(0).getPackageName());
        assertEquals(LocalDate.of(2026, 10, 1), overview.getSubscriptions().get(0).getExpiryDate());
    }

    @Test
    void ticketsResolveLegacyCustomerAndMapResponses() {
        when(customerService.getById(1L)).thenReturn(customer("user1", "CMP-A"));
        Customer legacy = Customer.builder().idxno(5L).username("user1").build();
        when(customerRepository.findByUsername("user1")).thenReturn(Optional.of(legacy));
        when(ticketRepository.findCustomerTickets("CMP-A", "user1", 5L, 1L))
                .thenReturn(List.of(com.ikonex.ibs_api.tickets.entity.Ticket.builder().idxno(101L).build()));
        when(ticketService.mapToResponse(any(com.ikonex.ibs_api.tickets.entity.Ticket.class)))
                .thenReturn(TicketResponse.builder().idxno(101L).ticketNumber("TKT-1").build());

        ResponseEntity<ApiResponse<List<TicketResponse>>> response = controller.getTickets(1L);

        assertNotNull(response.getBody());
        assertEquals(1, response.getBody().getData().size());
        assertEquals("TKT-1", response.getBody().getData().get(0).getTicketNumber());
    }

    private void setPrincipal(String username, String role, String stationId, String companyId) {
        UserPrincipal principal = UserPrincipal.builder()
                .username(username)
                .role(role)
                .stationId(stationId)
                .companyId(companyId)
                .companyScope(companyId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of()));
    }

    private static CustomerResponse customer(String username, String companyId) {
        return CustomerResponse.builder()
                .userIdxno(1L)
                .username(username)
                .companyId(companyId)
                .build();
    }

    /** Request DTO without bean validation so direct unit-test calls don't fail @Valid. */
    private static final class CreateNoteRequest2 extends CreateNoteRequest {
        CreateNoteRequest2(String note) {
            setNote(note);
        }
    }
}