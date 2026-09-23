package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.Customer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, Long>,
        JpaSpecificationExecutor<Customer> {

    Optional<Customer> findByUsername(String username);
    Optional<Customer> findByPhoneNumber(String phoneNumber);
    Optional<Customer> findByCustomerId(java.util.UUID customerId);
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
    boolean existsByPhoneNumber(String phoneNumber);
    boolean existsByUsernameAndIdxnoNot(String username, Long idxno);
    boolean existsByEmailAndIdxnoNot(String email, Long idxno);
    boolean existsByPhoneNumberAndIdxnoNot(String phoneNumber, Long idxno);

    java.util.List<Customer> findByStationIdAndCompanyId(String stationId, String companyId);
}