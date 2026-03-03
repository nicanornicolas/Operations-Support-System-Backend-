package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.CustomerRequest;
import com.ikonex.ibs_api.customer.dto.CustomerResponse;
import com.ikonex.ibs_api.customer.entity.Customer;
import com.ikonex.ibs_api.customer.repository.CustomerRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CustomerService {

    private final CustomerRepository customerRepository;
    private final PasswordEncoder passwordEncoder;


    public CustomerResponse create(CustomerRequest request) {
        if (customerRepository.existsByUsername(request.getUsername()))
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        if (request.getEmail() != null && customerRepository.existsByEmail(request.getEmail()))
            throw new ApiException("Email already exists", HttpStatus.CONFLICT);
        if (request.getPhoneNumber() != null && customerRepository.existsByPhoneNumber(request.getPhoneNumber()))
            throw new ApiException("Phone number already exists", HttpStatus.CONFLICT);

        Customer customer = Customer.builder()
                .username(request.getUsername())
                .password(passwordEncoder.encode(request.getPassword()))
                .firstname(request.getFirstname())
                .lname(request.getLname())
                .email(request.getEmail())
                .phoneNumber(request.getPhoneNumber())
                .acno(request.getAcno())
                .accesspoint(request.getAccesspoint())
                .ip(request.getIp())
                .packageName(request.getPackageName())
                .custtype(request.getCusttype())
                .role(request.getRole())
                .roleId(request.getRoleId())
                .isActive(request.getIsActive())
                .isSubActive(request.getIsSubActive())
                .canLogin(request.getCanLogin())
                .build();

        return toResponse(customerRepository.save(customer));
    }

  
    public Page<CustomerResponse> getAll(int page, int size) {
        Pageable pageable = PageRequest.of(page, size, Sort.by("dateCreated").descending());
        return customerRepository.findAll(pageable).map(this::toResponse);
    }

   
    public CustomerResponse getById(Long idxno) {
        return toResponse(findOrThrow(idxno));
    }

  
    public CustomerResponse update(Long idxno, CustomerRequest request) {
        Customer customer = findOrThrow(idxno);

        if (customerRepository.existsByUsernameAndIdxnoNot(request.getUsername(), idxno))
            throw new ApiException("Username already exists", HttpStatus.CONFLICT);
        if (request.getEmail() != null && customerRepository.existsByEmailAndIdxnoNot(request.getEmail(), idxno))
            throw new ApiException("Email already exists", HttpStatus.CONFLICT);
        if (request.getPhoneNumber() != null && customerRepository.existsByPhoneNumberAndIdxnoNot(request.getPhoneNumber(), idxno))
            throw new ApiException("Phone number already exists", HttpStatus.CONFLICT);

        customer.setUsername(request.getUsername());
        customer.setFirstname(request.getFirstname());
        customer.setLname(request.getLname());
        customer.setEmail(request.getEmail());
        customer.setPhoneNumber(request.getPhoneNumber());
        customer.setAcno(request.getAcno());
        customer.setAccesspoint(request.getAccesspoint());
        customer.setIp(request.getIp());
        customer.setPackageName(request.getPackageName());
        customer.setCusttype(request.getCusttype());
        customer.setRole(request.getRole());
        customer.setRoleId(request.getRoleId());
        customer.setIsActive(request.getIsActive());
        customer.setIsSubActive(request.getIsSubActive());
        customer.setCanLogin(request.getCanLogin());

   
        if (request.getPassword() != null && !request.getPassword().isBlank()) {
            customer.setPassword(passwordEncoder.encode(request.getPassword()));
        }

        return toResponse(customerRepository.save(customer));
    }

  
    public void delete(Long idxno) {
        customerRepository.delete(findOrThrow(idxno));
    }

  
    public CustomerResponse toggleActive(Long idxno) {
        Customer customer = findOrThrow(idxno);
        customer.setIsActive(!Boolean.TRUE.equals(customer.getIsActive()));
        return toResponse(customerRepository.save(customer));
    }

   
    private Customer findOrThrow(Long idxno) {
        return customerRepository.findById(idxno)
                .orElseThrow(() -> new ApiException("Customer not found", HttpStatus.NOT_FOUND));
    }

    private CustomerResponse toResponse(Customer c) {
        return CustomerResponse.builder()
                .idxno(c.getIdxno())
                .username(c.getUsername())
                .firstname(c.getFirstname())
                .lname(c.getLname())
                .fullName(c.getFullName())
                .email(c.getEmail())
                .phoneNumber(c.getPhoneNumber())
                .acno(c.getAcno())
                .accesspoint(c.getAccesspoint())
                .ip(c.getIp())
                .packageName(c.getPackageName())
                .custtype(c.getCusttype())
                .role(c.getRole())
                .roleId(c.getRoleId())
                .isActive(c.getIsActive())
                .isSubActive(c.getIsSubActive())
                .canLogin(c.getCanLogin())
                .dateCreated(c.getDateCreated())
                .lastActiveDate(c.getLastActiveDate())
                .build();
    }
}