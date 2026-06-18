package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.dto.PppoeAccountRequest;
import com.ikonex.ibs_api.customer.dto.PppoeAccountResponse;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.enums.PppoeAccountStatus;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PppoeAccountService {
    private final PppoeAccountRepository pppoeAccountRepository;
    private final PasswordEncoder passwordEncoder;

    @Transactional
    public PppoeAccountResponse createAccount(PppoeAccountRequest request) {
        if (pppoeAccountRepository.findByUsername(request.getUsername()).isPresent()) {
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        }

        log.info("Creating PPPoE account for customer {} with router {}", request.getCustomerId(), request.getRouterId());

        PppoeAccount account = PppoeAccount.builder()
                .customerId(request.getCustomerId())
                .username(request.getUsername())
                .passwordHash(passwordEncoder.encode(request.getPassword()))
                .routerId(request.getRouterId())
                .status(PppoeAccountStatus.ACTIVE)
                .isActive(true)
                .build();

        PppoeAccount savedAccount = pppoeAccountRepository.save(account);

        return PppoeAccountResponse.builder()
                .id(savedAccount.getId())
                .customerId(savedAccount.getCustomerId())
                .username(savedAccount.getUsername())
                .routerId(savedAccount.getRouterId())
                .status(savedAccount.getStatus())
                .build();
    }

    public PppoeAccountResponse getAccountById(UUID id) {
        PppoeAccount account = pppoeAccountRepository.findById(id)
                .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
        return PppoeAccountResponse.builder()
                .id(account.getId())
                .customerId(account.getCustomerId())
                .username(account.getUsername())
                .routerId(account.getRouterId())
                .status(account.getStatus())
                .build();
    }

    public List<PppoeAccountResponse> getAccountsByCustomerId(UUID customerId) {
        return pppoeAccountRepository.findByCustomerId(customerId).stream()
                .map(account -> PppoeAccountResponse.builder()
                        .id(account.getId())
                        .customerId(account.getCustomerId())
                        .username(account.getUsername())
                        .routerId(account.getRouterId())
                        .status(account.getStatus())
                        .build())
                .collect(Collectors.toList());
    }

    @Transactional
    public void suspendAccount(UUID id) {
        PppoeAccount account = pppoeAccountRepository.findById(id)
                .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
        account.setStatus(PppoeAccountStatus.SUSPENDED);
        pppoeAccountRepository.save(account);
        log.info("Suspended PPPoE account {} on router {}", id, account.getRouterId());
    }

    @Transactional
    public void activateAccount(UUID id) {
        PppoeAccount account = pppoeAccountRepository.findById(id)
                .orElseThrow(() -> new ApiException("Account not found", HttpStatus.NOT_FOUND));
        account.setStatus(PppoeAccountStatus.ACTIVE);
        pppoeAccountRepository.save(account);
        log.info("Activated PPPoE account {} on router {}", id, account.getRouterId());
    }
}
