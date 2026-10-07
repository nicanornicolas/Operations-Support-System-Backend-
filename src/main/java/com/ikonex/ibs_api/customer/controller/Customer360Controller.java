package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.customer.dto.*;
import com.ikonex.ibs_api.customer.entity.CustomerNote;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePayment;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.entity.SmsMessage;
import com.ikonex.ibs_api.customer.repository.*;
import com.ikonex.ibs_api.customer.service.CustomerAnalyticsService;
import com.ikonex.ibs_api.customer.service.CustomerService;
import com.ikonex.ibs_api.customer.service.SubscriberLiveMetricsService;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.permission.RequiresPermission;
import com.ikonex.ibs_api.tickets.dto.TicketResponse;
import com.ikonex.ibs_api.tickets.repository.TicketRepository;
import com.ikonex.ibs_api.tickets.service.TicketService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Track 3 — Customer 360 cockpit endpoints. No class-level @PreAuthorize
 * (Track 2 L2 model): every call passes through {@link CustomerService#getById}
 * which is the per-call company/station scope guard. All mappings sit under
 * /api/v1/customers/** so the existing AUTHENTICATED matrix row covers them.
 */
@RestController
@RequestMapping("/api/v1/customers")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
public class Customer360Controller {

    private final CustomerService customerService;
    private final SubscriberLiveMetricsService subscriberLiveMetricsService;
    private final CustomerAnalyticsService customerAnalyticsService;
    private final CustomerNoteRepository customerNoteRepository;
    private final SmsMessageRepository smsMessageRepository;
    private final PppoePaymentRepository pppoePaymentRepository;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PppoeSubscriptionRepository pppoeSubscriptionRepository;
    private final PppoePackageRepository pppoePackageRepository;
    private final CustomerRepository customerRepository;
    private final TicketRepository ticketRepository;
    private final TicketService ticketService;

    @Operation(summary = "Live download/upload speed gauge for the customer's PPPoE session")
    @RequiresPermission(menu = "CUSTOMERS")
    @GetMapping("/{id}/live-speed")
    public ResponseEntity<ApiResponse<LiveSpeedGaugeResponse>> getLiveSpeed(@PathVariable Long id) {
        CustomerResponse customer = customerService.getById(id);
        return ResponseFactory.success("Live speed retrieved",
                subscriberLiveMetricsService.queryLiveSpeed(id));
    }

    @Operation(summary = "Ping the customer's own router (CPE) from the MikroTik serving their PPPoE session",
            description = "Read-only on the router. state: REACHABLE, NO_REPLY, SESSION_OFFLINE, NO_PPPOE_ACCOUNT, NO_ROUTER or ROUTER_UNREACHABLE.")
    @RequiresPermission(menu = "CUSTOMERS")
    @PostMapping("/{id}/device-ping")
    public ResponseEntity<ApiResponse<java.util.Map<String, Object>>> pingCustomerDevice(@PathVariable Long id) {
        customerService.getById(id);
        return ResponseFactory.success("Customer device checked", subscriberLiveMetricsService.pingCustomerDevice(id));
    }

    @Operation(summary = "365-day usage activity heatmap (64-bit octet counters)")
    @RequiresPermission(menu = "CUSTOMERS")
    @GetMapping("/{id}/analytics/activity-heatmap")
    public ResponseEntity<ApiResponse<List<ActivityHeatmapPoint>>> getActivityHeatmap(@PathVariable Long id) {
        CustomerResponse customer = customerService.getById(id);
        return ResponseFactory.success("Activity heatmap retrieved",
                customerAnalyticsService.get365DayActivityHeatmap(id));
    }

    @Operation(summary = "90-day peak-hour density grid (ISO day 1=Mon..7=Sun, intensity 0..4)")
    @RequiresPermission(menu = "CUSTOMERS")
    @GetMapping("/{id}/analytics/peak-hours")
    public ResponseEntity<ApiResponse<List<PeakHourDensity>>> getPeakHours(@PathVariable Long id) {
        CustomerResponse customer = customerService.getById(id);
        return ResponseFactory.success("Peak hours retrieved",
                customerAnalyticsService.getPeakUsageHours(id));
    }

    @Operation(summary = "Company-scoped CRM notes for the customer")
    @RequiresPermission(menu = "CUSTOMERS")
    @GetMapping("/{id}/notes")
    public ResponseEntity<ApiResponse<List<CustomerNoteResponse>>> getNotes(@PathVariable Long id) {
        CustomerResponse customer = customerService.getById(id);
        String company = effectiveCompany(customer, false);
        List<CustomerNoteResponse> notes = customerNoteRepository
                .findByCustomerIdxnoAndCompanyIdOrderByCreatedAtDesc(id, company)
                .stream()
                .map(this::toNoteResponse)
                .toList();
        return ResponseFactory.success("Notes retrieved", notes);
    }

    @Operation(summary = "Create a company-scoped CRM note for the customer")
    @RequiresPermission(menu = "CUSTOMERS")
    @PostMapping("/{id}/notes")
    public ResponseEntity<ApiResponse<CustomerNoteResponse>> createNote(@PathVariable Long id,
                                                                        @Valid @RequestBody CreateNoteRequest request) {
        CustomerResponse customer = customerService.getById(id);
        String company = effectiveCompany(customer, true);
        CustomerNote note = CustomerNote.builder()
                .customerIdxno(id)
                .companyId(company)
                .authorUsername(SecurityUtils.getCurrentUsername())
                .note(request.getNote())
                .build();
        return ResponseFactory.created("Note added", toNoteResponse(customerNoteRepository.save(note)));
    }

    @Operation(summary = "Newest 50 PPPoE payment history rows for the customer")
    @RequiresPermission(menu = "CUSTOMERS")
    @GetMapping("/{id}/payments")
    public ResponseEntity<ApiResponse<List<PaymentHistoryResponse>>> getPayments(@PathVariable Long id) {
        CustomerResponse customer = customerService.getById(id);
        List<PaymentHistoryResponse> payments = pppoePaymentRepository
                .findByCustomerIdxnoAndIsActiveTrueOrderByCreatedAtDesc(id)
                .stream()
                .limit(50)
                .map(this::toPaymentHistory)
                .toList();
        return ResponseFactory.success("Payments retrieved", payments);
    }

    @Operation(summary = "PPPoE accounts + subscriptions overview for the Packages tab")
    @RequiresPermission(menu = "CUSTOMERS")
    @GetMapping("/{id}/pppoe-accounts")
    public ResponseEntity<ApiResponse<CustomerPppoeOverview>> getPppoeOverview(@PathVariable Long id) {
        CustomerResponse customer = customerService.getById(id);
        List<PppoeAccountSummary> accounts = pppoeAccountRepository.findByCustomerIdxno(id)
                .stream()
                .map(this::toAccountSummary)
                .toList();
        List<PppoeSubscriptionSummary> subscriptions = pppoeSubscriptionRepository.findByCustomerIdxno(id)
                .stream()
                .map(this::toSubscriptionSummary)
                .toList();
        return ResponseFactory.success("PPPoE overview retrieved",
                CustomerPppoeOverview.builder()
                        .accounts(accounts)
                        .subscriptions(subscriptions)
                        .build());
    }

    @Operation(summary = "Company-scoped SMS history written through from the expiry scheduler")
    @RequiresPermission(menu = "CUSTOMERS")
    @GetMapping("/{id}/sms")
    public ResponseEntity<ApiResponse<List<SmsHistoryResponse>>> getSmsHistory(@PathVariable Long id) {
        CustomerResponse customer = customerService.getById(id);
        String company = effectiveCompany(customer, false);
        List<SmsHistoryResponse> messages = smsMessageRepository
                .findByCustomerIdxnoAndCompanyIdOrderBySentAtDesc(id, company)
                .stream()
                .map(this::toSmsHistory)
                .toList();
        return ResponseFactory.success("SMS history retrieved", messages);
    }

    @Operation(summary = "Tickets linked to the customer by PPPoE username, legacy customer idxno or creator user")
    @RequiresPermission(menu = "CUSTOMERS_TICKETS")
    @GetMapping("/{id}/tickets")
    public ResponseEntity<ApiResponse<List<TicketResponse>>> getTickets(@PathVariable Long id) {
        CustomerResponse customer = customerService.getById(id);
        String company = effectiveCompany(customer, false);
        Long legacyCustomerIdxno = customerRepository.findByUsername(customer.getUsername())
                .map(c -> c.getIdxno())
                .orElse(-1L);
        List<TicketResponse> tickets = ticketRepository
                .findCustomerTickets(company, customer.getUsername(), legacyCustomerIdxno, id)
                .stream()
                .map(ticketService::mapToResponse)
                .toList();
        return ResponseFactory.success("Tickets retrieved", tickets);
    }

    private CustomerNoteResponse toNoteResponse(CustomerNote note) {
        return CustomerNoteResponse.builder()
                .id(note.getId())
                .customerIdxno(note.getCustomerIdxno())
                .authorUsername(note.getAuthorUsername())
                .note(note.getNote())
                .createdAt(note.getCreatedAt())
                .build();
    }

    private SmsHistoryResponse toSmsHistory(SmsMessage sms) {
        return SmsHistoryResponse.builder()
                .id(sms.getId())
                .phoneNumber(sms.getPhoneNumber())
                .direction(sms.getDirection())
                .templateCode(sms.getTemplateCode())
                .content(sms.getContent())
                .status(sms.getStatus())
                .sentAt(sms.getSentAt())
                .attempts(sms.getAttempts())
                .providerStatus(sms.getProviderStatus())
                .failureReason(sms.getLastError())
                .build();
    }

    private PaymentHistoryResponse toPaymentHistory(PppoePayment payment) {
        return PaymentHistoryResponse.builder()
                .id(payment.getId())
                .mpesaReceipt(payment.getMpesaReceipt())
                .phoneNumber(payment.getPhoneNumber())
                .amount(payment.getAmount())
                .status(payment.getStatus() != null ? payment.getStatus().name() : null)
                .createdAt(payment.getCreatedAt())
                .build();
    }

    private PppoeAccountSummary toAccountSummary(PppoeAccount account) {
        return PppoeAccountSummary.builder()
                .id(account.getId())
                .username(account.getUsername())
                .routerIp(account.getRouterIp())
                .networkDeviceId(account.getNetworkDeviceId())
                .status(account.getStatus() != null ? account.getStatus().name() : null)
                .isActive(account.getIsActive())
                .build();
    }

    private PppoeSubscriptionSummary toSubscriptionSummary(PppoeSubscription subscription) {
        String packageName = subscription.getPackageId() == null
                ? null
                : pppoePackageRepository.findById(subscription.getPackageId())
                        .map(pkg -> pkg.getName())
                        .orElse(null);
        return PppoeSubscriptionSummary.builder()
                .id(subscription.getId())
                .packageId(subscription.getPackageId())
                .packageName(packageName)
                .status(subscription.getStatus() != null ? subscription.getStatus().name() : null)
                .startDate(subscription.getStartDate())
                .expiryDate(subscription.getExpiryDate())
                .isActive(subscription.getIsActive())
                .build();
    }

    /**
     * Effective company scope: TenantContext (SYSADMIN-selected) → JWT claim →
     * the scoped customer's own company. Missing on legacy rows with no tenant
     * context fails closed for writes; lists simply match nothing.
     */
    private String effectiveCompany(CustomerResponse customer, boolean required) {
        String company = TenantContext.getCompanyCode();
        if (company == null || company.isBlank()) {
            UserPrincipal principal = SecurityUtils.getCurrentUser();
            company = principal != null ? principal.getCompanyId() : null;
        }
        if (company == null || company.isBlank()) {
            company = customer.getCompanyId();
        }
        if (company == null || company.isBlank()) {
            if (required) {
                throw new ApiException("Cannot record a note without a company scope", HttpStatus.BAD_REQUEST);
            }
            return null;
        }
        return company;
    }
}