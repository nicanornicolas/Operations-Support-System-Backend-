package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface CustomerUserRepository extends JpaRepository<CustomerUser, Long> {
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
    boolean existsByPhoneNumber(String phoneNumber);
    boolean existsByUsernameAndIdxnoNot(String username, Long idxno);
    boolean existsByEmailAndIdxnoNot(String email, Long idxno);
    boolean existsByPhoneNumberAndIdxnoNot(String phoneNumber, Long idxno);
    Page<CustomerUser> findAll(Pageable pageable);
    Page<CustomerUser> findByStationIdAndCompanyId(String stationId, String companyId, Pageable pageable);
    java.util.List<CustomerUser> findByStationIdAndCompanyId(String stationId, String companyId);
    java.util.Optional<CustomerUser> findByUserid(String userid);
    java.util.Optional<CustomerUser> findByUsername(String username);
    java.util.Optional<CustomerUser> findByPhoneNumber(String phoneNumber);
    java.util.Optional<CustomerUser> findByEmail(String email);
    List<CustomerUser> findByUsernameIn(Collection<String> usernames);
    List<CustomerUser> findByEmailIn(Collection<String> emails);
    List<CustomerUser> findByPhoneNumberIn(Collection<String> phoneNumbers);
}
