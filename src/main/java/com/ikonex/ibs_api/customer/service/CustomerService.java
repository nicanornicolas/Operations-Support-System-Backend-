package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.CustomerRequest;
import com.ikonex.ibs_api.customer.dto.CustomerResponse;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.Subscriber;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.SubscriberRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CustomerService {

    private final CustomerUserRepository customerUserRepository;
    private final SubscriberRepository subscriberRepository;
    private final PasswordEncoder passwordEncoder;

    // ─────────────────────────────────────────────────────────────
    // CREATE
    // ─────────────────────────────────────────────────────────────
    @Transactional
    public CustomerResponse create(CustomerRequest request) {

        if (customerUserRepository.existsByUsername(request.getUsername()))
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        if (request.getEmail() != null && customerUserRepository.existsByEmail(request.getEmail()))
            throw new ApiException("Email already exists", HttpStatus.CONFLICT);
        if (request.getPhoneNumber() != null && customerUserRepository.existsByPhoneNumber(request.getPhoneNumber()))
            throw new ApiException("Phone number already exists", HttpStatus.CONFLICT);

        CustomerUser user = CustomerUser.builder()
                .username(request.getUsername())
                .userid(generateUserId())
                .password(passwordEncoder.encode(request.getPassword()))
                .firstname(request.getFirstname())
                .otherName(request.getLname())
                .email(request.getEmail())
                .phoneNumber(request.getPhoneNumber())
                .role("05")
                .isActive(Boolean.TRUE.equals(request.getIsActive()))
                .build();

        customerUserRepository.saveAndFlush(user);
        CustomerUser savedUser = customerUserRepository.findById(user.getIdxno()).orElse(user);

        Subscriber subscriber = Subscriber.builder()
                .acno(request.getAcno())
                .accesspoint(request.getAccesspoint())
                .ip(request.getIp())
                .packageName(request.getPackageName())
                .custtype(request.getCusttype())
                .isSubActive(Boolean.TRUE.equals(request.getIsSubActive()))
                .userIdxno(savedUser.getIdxno())
                .build();

        Subscriber savedSubscriber = subscriberRepository.save(subscriber);

        return toResponse(savedUser, savedSubscriber);
    }

    // ─────────────────────────────────────────────────────────────
    // READ ALL (paginated)
    // ─────────────────────────────────────────────────────────────
    public Page<CustomerResponse> getAll(int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by("createdAt").descending());
        return customerUserRepository.findAll(pageable).map(user -> {
            Subscriber sub = subscriberRepository.findByUserIdxno(user.getIdxno()).orElse(null);
            return toResponse(user, sub);
        });
    }

    // ─────────────────────────────────────────────────────────────
    // READ ONE
    // ─────────────────────────────────────────────────────────────
    public CustomerResponse getById(Long userIdxno) {
        CustomerUser user = findUserOrThrow(userIdxno);
        Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno).orElse(null);
        return toResponse(user, sub);
    }

    // ─────────────────────────────────────────────────────────────
    // UPDATE
    // ─────────────────────────────────────────────────────────────
    @Transactional
    public CustomerResponse update(Long userIdxno, CustomerRequest request) {
        CustomerUser user = findUserOrThrow(userIdxno);

        if (customerUserRepository.existsByUsernameAndIdxnoNot(request.getUsername(), userIdxno))
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        if (request.getEmail() != null && customerUserRepository.existsByEmailAndIdxnoNot(request.getEmail(), userIdxno))
            throw new ApiException("Email already exists", HttpStatus.CONFLICT);
        if (request.getPhoneNumber() != null && customerUserRepository.existsByPhoneNumberAndIdxnoNot(request.getPhoneNumber(), userIdxno))
            throw new ApiException("Phone number already exists", HttpStatus.CONFLICT);

        user.setUsername(request.getUsername());
        user.setFirstname(request.getFirstname());
        user.setOtherName(request.getLname());
        user.setEmail(request.getEmail());
        user.setPhoneNumber(request.getPhoneNumber());
        user.setIsActive(Boolean.TRUE.equals(request.getIsActive()));

        if (request.getPassword() != null && !request.getPassword().isBlank()) {
            user.setPassword(passwordEncoder.encode(request.getPassword()));
        }

        customerUserRepository.saveAndFlush(user);
        CustomerUser savedUser = customerUserRepository.findById(user.getIdxno()).orElse(user);

        Subscriber subscriber = subscriberRepository.findByUserIdxno(userIdxno)
                .orElse(Subscriber.builder().userIdxno(userIdxno).build());

        subscriber.setAcno(request.getAcno());
        subscriber.setAccesspoint(request.getAccesspoint());
        subscriber.setIp(request.getIp());
        subscriber.setPackageName(request.getPackageName());
        subscriber.setCusttype(request.getCusttype());
        subscriber.setIsSubActive(Boolean.TRUE.equals(request.getIsSubActive()));

        Subscriber savedSubscriber = subscriberRepository.save(subscriber);

        return toResponse(savedUser, savedSubscriber);
    }

    // ─────────────────────────────────────────────────────────────
    // DELETE
    // ─────────────────────────────────────────────────────────────
    @Transactional
    public void delete(Long userIdxno) {
        CustomerUser user = findUserOrThrow(userIdxno);
        subscriberRepository.findByUserIdxno(userIdxno).ifPresent(subscriberRepository::delete);
        customerUserRepository.delete(user);
    }

    // ─────────────────────────────────────────────────────────────
    // TOGGLE ACTIVE
    // ─────────────────────────────────────────────────────────────
    @Transactional
    public CustomerResponse toggleActive(Long userIdxno) {
        CustomerUser user = findUserOrThrow(userIdxno);
        user.setIsActive(!Boolean.TRUE.equals(user.getIsActive()));
        customerUserRepository.saveAndFlush(user);
        CustomerUser saved = customerUserRepository.findById(user.getIdxno()).orElse(user);
        Subscriber sub = subscriberRepository.findByUserIdxno(userIdxno).orElse(null);
        return toResponse(saved, sub);
    }

    // ─────────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────────

    private CustomerUser findUserOrThrow(Long idxno) {
        return customerUserRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
    }

    private String generateUserId() {
        return "U-" + UUID.randomUUID().toString().substring(0, 6).toUpperCase();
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
                    .accesspoint(s.getAccesspoint())
                    .ip(s.getIp())
                    .packageName(s.getPackageName())
                    .custtype(s.getCusttype())
                    .isSubActive(s.getIsSubActive())
                    .lastActiveDate(s.getLastActiveDate());
        }

        return builder.build();
    }
}
