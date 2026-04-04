package com.ikonex.ibs_api.customer.service;

import java.time.LocalDateTime;
import java.util.UUID;

import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.CustomerRequest;
import com.ikonex.ibs_api.customer.dto.CustomerResponse;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CustomerService {

    private final CustomerUserRepository customerUserRepository;
    private final SubscriberRepository subscriberRepository;
    private final PasswordEncoder passwordEncoder;
    private final RadiusUserService radiusUserService;

    // ─────────────────────────────────────────
    // CREATE
    // ─────────────────────────────────────────
    @Transactional
    public CustomerResponse create(CustomerRequest request) {

        if (customerUserRepository.existsByUsername(request.getUsername()))
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);

        CustomerUser user = CustomerUser.builder()
                .username(request.getUsername())
                .userid(generateUserId())
                .password(passwordEncoder.encode(request.getPassword()))
                .firstname(request.getFirstname())
                .otherName(request.getLname())
                .email(request.getEmail())
                .phoneNumber(request.getPhoneNumber())
                .role("05")
                .isActive(true)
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

    // ─────────────────────────────────────────
    // RENEW
    // ─────────────────────────────────────────
    @Transactional
    public CustomerResponse renew(Long userIdxno, Integer duration, String unit) {

        CustomerUser user = findUserOrThrow(userIdxno);

        Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno)
                .orElseThrow(() -> new ApiException("Subscriber not found", HttpStatus.NOT_FOUND));

        LocalDateTime newExpiry = calculateExpiry(duration, unit);
        sub.setExpiryDate(newExpiry);

        subscriberRepository.save(sub);

        radiusUserService.createUser(
                user.getUsername(),
                null,
                sub.getPackageName(),
                newExpiry
        );

        return toResponse(user, sub);
    }

    // ─────────────────────────────────────────
    // TOGGLE ACTIVE
    // ─────────────────────────────────────────
    @Transactional
    public CustomerResponse toggleActive(Long userIdxno) {

        CustomerUser user = findUserOrThrow(userIdxno);
        user.setIsActive(!user.getIsActive());

        customerUserRepository.save(user);

        Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno).orElse(null);

        return toResponse(user, sub);
    }

    // ─────────────────────────────────────────
    // READ
    // ─────────────────────────────────────────
    public Page<CustomerResponse> getAll(int page, int size) {
        Pageable pageable = PageRequest.of(page, size);
        return customerUserRepository.findAll(pageable).map(u ->
                toResponse(u, subscriberRepository.findByUserIdxno(u.getIdxno()).orElse(null))
        );
    }

    public CustomerResponse getById(Long id) {
        CustomerUser u = findUserOrThrow(id);
        Subscriber s = subscriberRepository.findByUserIdxno(id).orElse(null);
        return toResponse(u, s);
    }

    // ─────────────────────────────────────────
    // DELETE
    // ─────────────────────────────────────────
    @Transactional
    public void delete(Long id) {
        subscriberRepository.findByUserIdxno(id).ifPresent(subscriberRepository::delete);
        customerUserRepository.deleteById(id);
    }

    // ─────────────────────────────────────────
    // HELPERS
    // ─────────────────────────────────────────

    private CustomerUser findUserOrThrow(Long id) {
        return customerUserRepository.findById(id)
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
    }

    private String generateUserId() {
        return "U-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
    }

    private LocalDateTime calculateExpiry(Integer duration, String unit) {

        LocalDateTime now = LocalDateTime.now();

        switch (unit.toUpperCase()) {
            case "MINUTES": return now.plusMinutes(duration);
            case "HOURS": return now.plusHours(duration);
            case "DAYS": return now.plusDays(duration);
            case "WEEKS": return now.plusWeeks(duration);
            case "MONTHS": return now.plusMonths(duration);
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
                .createdAt(u.getCreatedAt());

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
    
    
 // ─────────────────────────────────────────
 // UPDATE (FULL)
 // ─────────────────────────────────────────
 @Transactional
 public CustomerResponse update(Long userIdxno, CustomerRequest request) {

     CustomerUser user = findUserOrThrow(userIdxno);

     // 🔹 UPDATE USER DETAILS
     user.setUsername(request.getUsername());
     user.setFirstname(request.getFirstname());
     user.setOtherName(request.getLname());
     user.setEmail(request.getEmail());
     user.setPhoneNumber(request.getPhoneNumber());
     user.setIsActive(Boolean.TRUE.equals(request.getIsActive()));

     // 🔥 PASSWORD UPDATE (optional)
     if (request.getPassword() != null && !request.getPassword().isBlank()) {
         user.setPassword(passwordEncoder.encode(request.getPassword()));

         // update RADIUS password
         radiusUserService.createUser(
                 request.getUsername(),
                 request.getPassword(),
                 null,
                 null
         );
     }

     customerUserRepository.save(user);

     // 🔹 GET OR CREATE SUBSCRIBER
     Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno)
             .orElse(Subscriber.builder().userIdxno(userIdxno).build());

     sub.setAcno(request.getAcno());
     sub.setPackageName(request.getPackageName());
     sub.setCusttype("pppoe");
     sub.setIsSubActive(Boolean.TRUE.equals(request.getIsSubActive()));

     // 🔥 OPTIONAL: UPDATE EXPIRY (if provided)
     if (request.getDuration() != null && request.getUnit() != null) {

         LocalDateTime newExpiry = calculateExpiry(
                 request.getDuration(),
                 request.getUnit()
         );

         sub.setExpiryDate(newExpiry);

         // update RADIUS expiry
         radiusUserService.createUser(
                 user.getUsername(),
                 request.getPassword(),
                 request.getPackageName(),
                 newExpiry
         );
     }

     Subscriber savedSub = subscriberRepository.save(sub);

     return toResponse(user, savedSub);
 }
 
//─────────────────────────────────────────
//CHANGE PASSWORD (PPPoE)
//─────────────────────────────────────────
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