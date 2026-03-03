package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CustomerUserRepository extends JpaRepository<CustomerUser, Long> {
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
    boolean existsByPhoneNumber(String phoneNumber);
    boolean existsByUsernameAndIdxnoNot(String username, Long idxno);
    boolean existsByEmailAndIdxnoNot(String email, Long idxno);
    boolean existsByPhoneNumberAndIdxnoNot(String phoneNumber, Long idxno);
    Page<CustomerUser> findAll(Pageable pageable);
}
