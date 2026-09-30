package com.ikonex.ibs_api.customer.service;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ikonex.ibs_api.common.constants.AppConstants;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.CustomerRequest;
import com.ikonex.ibs_api.customer.dto.CustomerResponse;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.context.TenantContext;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class CustomerService {
    private static final java.time.ZoneId EAT_ZONE = java.time.ZoneId.of("Africa/Nairobi");

    private final CustomerUserRepository customerUserRepository;
    private final SubscriberRepository subscriberRepository;
    private final PasswordEncoder passwordEncoder;
    private final RadiusUserService radiusUserService;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyAssignment companyAssignment;

 
    @Transactional
    public CustomerResponse create(CustomerRequest request) {

        if (customerUserRepository.existsByUsername(request.getUsername()))
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);

        String stationId = request.getStationId() != null ? request.getStationId() : (com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser() != null ? com.ikonex.ibs_api.security.SecurityUtils.getCurrentUser().getStationId() : null);
        // Tenancy R1: a customer always belongs to one existing company (see CompanyAssignment).
        String companyId = companyAssignment.resolveForNewRecord(request.getCompanyId());

        CustomerUser user = CustomerUser.builder()
                .username(request.getUsername())
                .userid(generateUserId())
                .password(passwordEncoder.encode(request.getPassword()))
                .firstname(request.getFirstname())
                .otherName(request.getLname())
                .email(request.getEmail())
                .phoneNumber(request.getPhoneNumber())
                .role(AppConstants.CUSTOMER_ROLE_CODE)
                .isActive(true)
                .stationId(stationId)
                .companyId(companyId)
                .build();

        customerUserRepository.save(user);

        LocalDateTime expiryDate = calculateExpiry(request.getDuration(), request.getUnit());

        Subscriber sub = Subscriber.builder()
                .acno(request.getAcno())
                .packageName(request.getPackageName())
                .custtype("pppoe")
                .expiryDate(expiryDate)
                .isSubActive(true)
                .userIdxno(user.getIdxno())
                .stationId(stationId)
                .companyId(companyId)
                .build();

        subscriberRepository.save(sub);

        radiusUserService.createUser(
                user.getUsername(),
                request.getPassword(),
                request.getPackageName(),
                expiryDate
        );

        return toResponse(user, sub);
    }

    
    @Transactional
    public CustomerResponse renew(Long userIdxno, Integer duration, String unit) {

        CustomerUser user = findUserOrThrow(userIdxno);

        Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno).orElseThrow(() -> new ApiException("Subscriber not found", HttpStatus.NOT_FOUND));

        LocalDateTime now = LocalDateTime.now(EAT_ZONE);
        LocalDateTime existingExpiry = sub.getExpiryDate();
        LocalDateTime baseDate = existingExpiry != null && existingExpiry.isAfter(now) ? existingExpiry : now;
        LocalDateTime newExpiry = calculateExpiry(baseDate, duration, unit);
        sub.setExpiryDate(newExpiry);

        subscriberRepository.save(sub);

        radiusUserService.createUser(
                user.getUsername(),
                null,
                sub.getPackageName(),
                newExpiry
        );
        org.slf4j.LoggerFactory.getLogger(CustomerService.class)
                .info("Legacy subscriber renewal anchored for userIdxno={} baseExpiry={} newExpiry={}", userIdxno, baseDate, newExpiry);

        return toResponse(user, sub);
    }

 
    @Transactional
    public CustomerResponse toggleActive(Long userIdxno) {

        CustomerUser user = findUserOrThrow(userIdxno);
        user.setIsActive(!user.getIsActive());

        customerUserRepository.save(user);

        Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno).orElse(null);

        return toResponse(user, sub);
    }

    public Page<CustomerResponse> getAll(int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        Page<CustomerUser> usersPage;
        if (!SecurityUtils.isSystemOrAdmin()) {
            UserPrincipal user = SecurityUtils.getCurrentUser();
            if (user != null && user.getStationId() != null && user.getCompanyId() != null) {
                usersPage = customerUserRepository.findByRoleAndStationIdAndCompanyId(
                        AppConstants.CUSTOMER_ROLE_CODE, user.getStationId(), user.getCompanyId(), pageable);
            } else {
                // Fail-closed (Track 2 L1): a non-sysadmin without complete
                // scope claims must never see every company's customers.
                log.warn("[SECURITY] Customer list denied for user '{}' — incomplete station/company claims.",
                        user != null ? user.getUsername() : "anonymous");
                usersPage = Page.empty(pageable);
            }
        } else {
            // Customers only (staff and investors share the users table). A SYSADMIN who
            // selected a company in the dashboard sees that company; otherwise all companies.
            String selectedCompany = TenantContext.getCompanyCode();
            usersPage = selectedCompany != null
                    ? customerUserRepository.findByRoleAndCompanyId(AppConstants.CUSTOMER_ROLE_CODE, selectedCompany, pageable)
                    : customerUserRepository.findByRole(AppConstants.CUSTOMER_ROLE_CODE, pageable);
        }
        return usersPage.map(u ->
                toResponse(u, subscriberRepository.findByUserIdxno(u.getIdxno()).orElse(null))
        );
    }

    public CustomerResponse getById(Long id) {
        CustomerUser u = findUserOrThrow(id);
        Subscriber s = subscriberRepository.findByUserIdxno(id).orElse(null);
        return toResponse(u, s);
    }

   
    @Transactional
    public void delete(Long id) {
        CustomerUser user = findUserOrThrow(id);
        if (!AppConstants.CUSTOMER_ROLE_CODE.equals(user.getRole())) {
            throw new ApiException("Only customer accounts can be deleted here. Staff and investor accounts are "
                    + "managed under System Users.", HttpStatus.CONFLICT);
        }
        try {
            subscriberRepository.findByUserIdxno(id).ifPresent(subscriberRepository::delete);
            customerUserRepository.delete(user);
            customerUserRepository.flush();
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            log.warn("Customer {} not deleted, still referenced: {}", id, e.getMostSpecificCause().getMessage());
            throw new ApiException("This customer has linked records (tickets, expenses, equipment or history) "
                    + "and cannot be deleted. Deactivate the customer instead.", HttpStatus.CONFLICT);
        }
    }

    

    private CustomerUser findUserOrThrow(Long id) {
        CustomerUser user = customerUserRepository.findById(id)
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
        assertCustomerScopeAccess(user);
        return user;
    }

    /**
     * Track 2 (L2) — authorize-on-use against the effective company scope.
     *
     * SYSADMIN/ADMIN/01/02 bypass (historical global convention). Roles 03–05
     * must own the customer: effective company is the SYSADMIN-selected
     * {@link TenantContext} code when present, otherwise the JWT company scope;
     * if a station claim exists it must match too.
     */
    private void assertCustomerScopeAccess(CustomerUser customer) {
        if (SecurityUtils.isSystemOrAdmin()) {
            return;
        }
        UserPrincipal principal = SecurityUtils.getCurrentUser();
        if (principal == null) {
            throw new ApiException("Not authenticated.", HttpStatus.FORBIDDEN);
        }
        String effectiveCompany = TenantContext.getCompanyCode();
        if (effectiveCompany == null || effectiveCompany.isBlank()) {
            effectiveCompany = principal.getCompanyId();
        }
        if (effectiveCompany == null || !effectiveCompany.equalsIgnoreCase(customer.getCompanyId())) {
            log.warn("[SECURITY] Cross-tenant access attempt on customer {} by user '{}'.",
                    customer.getIdxno(), principal.getUsername());
            throw new ApiException("Access denied: customer is not in your company scope", HttpStatus.FORBIDDEN);
        }
        if (principal.getStationId() != null
                && customer.getStationId() != null
                && !principal.getStationId().equalsIgnoreCase(customer.getStationId())) {
            log.warn("[SECURITY] Cross-station access attempt on customer {} by user '{}'.",
                    customer.getIdxno(), principal.getUsername());
            throw new ApiException("Access denied: customer does not belong to your station", HttpStatus.FORBIDDEN);
        }
    }

    private String generateUserId() {
        return "U-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    /**
     * Anchors to EAT now and is intended for new customer creation only.
     * Renewal and duration updates must call calculateExpiry(baseDate, duration, unit) to avoid stealing active days.
     */
    @Deprecated
    private LocalDateTime calculateExpiry(Integer duration, String unit) {
        return calculateExpiry(LocalDateTime.now(EAT_ZONE), duration, unit);
    }

    private LocalDateTime calculateExpiry(LocalDateTime baseDate, Integer duration, String unit) {
        switch (unit.toUpperCase()) {
            case "MINUTES": return baseDate.plusMinutes(duration);
            case "HOURS": return baseDate.plusHours(duration);
            case "DAYS": return baseDate.plusDays(duration);
            case "WEEKS": return baseDate.plusWeeks(duration);
            case "MONTHS": return baseDate.plusMonths(duration);
            default: throw new ApiException("Invalid unit", HttpStatus.BAD_REQUEST);
        }
    }

    private CustomerResponse toResponse(CustomerUser u, Subscriber s) {

        CustomerResponse.CustomerResponseBuilder builder = CustomerResponse.builder()
                .userIdxno(u.getIdxno())
                .username(u.getUsername())
                .firstname(u.getFirstname())
                .lname(u.getOtherName())
                .fullName(u.getFullName())
                .email(u.getEmail())
                .phoneNumber(u.getPhoneNumber())
                .role(u.getRole())
                .isActive(u.getIsActive())
                .canLogin(u.getIsActive())
                .createdAt(u.getCreatedAt())
                .stationId(u.getStationId())
                .companyId(u.getCompanyId());

        if (s != null) {
            builder
                    .subscriberIdxno(s.getIdxno())
                    .acno(s.getAcno())
                    .packageName(s.getPackageName())
                    .custtype(s.getCusttype())
                    .isSubActive(s.getIsSubActive())
                    .expiryDate(s.getExpiryDate());
        }

        return builder.build();
    }
    
    

 @Transactional
 public CustomerResponse update(Long userIdxno, CustomerRequest request) {

     CustomerUser user = findUserOrThrow(userIdxno);

     user.setUsername(request.getUsername());
     user.setFirstname(request.getFirstname());
     user.setOtherName(request.getLname());
     user.setEmail(request.getEmail());
     user.setPhoneNumber(request.getPhoneNumber());
     user.setIsActive(Boolean.TRUE.equals(request.getIsActive()));

     if (request.getPassword() != null && !request.getPassword().isBlank()) {
         user.setPassword(passwordEncoder.encode(request.getPassword()));

         radiusUserService.createUser(
                 request.getUsername(),
                 request.getPassword(),
                 null,
                 null
         );
     }

     customerUserRepository.save(user);

      Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno)
              .orElse(Subscriber.builder().userIdxno(userIdxno).build());

      if (request.getStationId() != null) {
          user.setStationId(request.getStationId());
          sub.setStationId(request.getStationId());
      }
      if (request.getCompanyId() != null) {
          user.setCompanyId(request.getCompanyId());
          sub.setCompanyId(request.getCompanyId());
      }

      sub.setAcno(request.getAcno());
      sub.setPackageName(request.getPackageName());
      sub.setCusttype("pppoe");
      sub.setIsSubActive(Boolean.TRUE.equals(request.getIsSubActive()));

     if (request.getDuration() != null && request.getUnit() != null) {

         LocalDateTime now = LocalDateTime.now(EAT_ZONE);
         LocalDateTime existingExpiry = sub.getExpiryDate();
         LocalDateTime baseDate = existingExpiry != null && existingExpiry.isAfter(now) ? existingExpiry : now;
         LocalDateTime newExpiry = calculateExpiry(
                 baseDate,
                 request.getDuration(),
                 request.getUnit()
         );

         sub.setExpiryDate(newExpiry);

         radiusUserService.createUser(
                 user.getUsername(),
                 request.getPassword(),
                 request.getPackageName(),
                 newExpiry
         );
         org.slf4j.LoggerFactory.getLogger(CustomerService.class)
                 .info("Legacy subscriber duration update anchored for userIdxno={} baseExpiry={} newExpiry={}", userIdxno, baseDate, newExpiry);
     }

     Subscriber savedSub = subscriberRepository.save(sub);

     return toResponse(user, savedSub);
 }
 

	@Transactional
	public void changePassword(Long userIdxno, String newPassword) {
	
	  if (newPassword == null || newPassword.isBlank()) {
	      throw new ApiException("New password cannot be empty", HttpStatus.BAD_REQUEST);
	  }
	
	  CustomerUser user = findUserOrThrow(userIdxno);
	
	  user.setPassword(passwordEncoder.encode(newPassword));
	  customerUserRepository.save(user);
	
	  radiusUserService.createUser(
	          user.getUsername(),
	          newPassword,
	          null,
	          null
	  );
	 }
}
