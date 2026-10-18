package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.CustomerUser;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import java.util.Collection;
import java.util.List;

public interface CustomerUserRepository extends JpaRepository<CustomerUser, Long>, JpaSpecificationExecutor<CustomerUser> {
    boolean existsByUsername(String username);
    boolean existsByEmail(String email);
    boolean existsByPhoneNumber(String phoneNumber);
    boolean existsByUsernameAndIdxnoNot(String username, Long idxno);
    boolean existsByEmailAndIdxnoNot(String email, Long idxno);
    boolean existsByPhoneNumberAndIdxnoNot(String phoneNumber, Long idxno);
    Page<CustomerUser> findAll(Pageable pageable);
    Page<CustomerUser> findByStationIdAndCompanyId(String stationId, String companyId, Pageable pageable);
    // The users table also holds staff (01-03) and investors; customer listings filter on role.
    Page<CustomerUser> findByRole(String role, Pageable pageable);
    Page<CustomerUser> findByRoleAndCompanyId(String role, String companyId, Pageable pageable);
    Page<CustomerUser> findByRoleAndStationIdAndCompanyId(String role, String stationId, String companyId, Pageable pageable);
    java.util.List<CustomerUser> findByStationIdAndCompanyId(String stationId, String companyId);
    java.util.Optional<CustomerUser> findByUserid(String userid);
    java.util.Optional<CustomerUser> findByUsername(String username);
    java.util.Optional<CustomerUser> findByPhoneNumber(String phoneNumber);
    java.util.Optional<CustomerUser> findByEmail(String email);
    List<CustomerUser> findByUsernameIn(Collection<String> usernames);
    List<CustomerUser> findByEmailIn(Collection<String> emails);
    List<CustomerUser> findByPhoneNumberIn(Collection<String> phoneNumbers);

    /**
     * Users whose stored phone normalizes to {@code msisdn} (254XXXXXXXXX): separators
     * are ignored and 07.../7... forms are mapped to 254..., so legacy rows stored as
     * "+254 712 345678" or "0712-345-678" still match without a data backfill.
     * Oldest first; more than one row is possible because the raw column's unique
     * index does not see formatting variants.
     */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT * FROM users u
            WHERE u.deleted_at IS NULL
              AND (CASE
                     WHEN regexp_replace(COALESCE(u.phone_number, ''), '[^0-9]', '', 'g') ~ '^0[0-9]{9}$'
                       THEN '254' || substring(regexp_replace(u.phone_number, '[^0-9]', '', 'g') from 2)
                     WHEN regexp_replace(COALESCE(u.phone_number, ''), '[^0-9]', '', 'g') ~ '^[17][0-9]{8}$'
                       THEN '254' || regexp_replace(u.phone_number, '[^0-9]', '', 'g')
                     ELSE regexp_replace(COALESCE(u.phone_number, ''), '[^0-9]', '', 'g')
                   END) = :msisdn
            ORDER BY u.idxno ASC
            """, nativeQuery = true)
    List<CustomerUser> findByNormalizedPhone(@org.springframework.data.repository.query.Param("msisdn") String msisdn);

    // Import lookups below are native on purpose: they bypass the entity's deleted_at restriction,
    // because the unique indexes on username, email and phone_number include soft-deleted rows.

    /** Users (soft-deleted included) whose username, lower-cased, is one of the given lower-cased values. */
    @org.springframework.data.jpa.repository.Query(value = "SELECT * FROM users WHERE LOWER(username) IN (:usernames)", nativeQuery = true)
    List<CustomerUser> findAnyByUsernameLowerIn(@org.springframework.data.repository.query.Param("usernames") Collection<String> usernames);

    /** Users (soft-deleted included) whose email, lower-cased, is one of the given lower-cased values. */
    @org.springframework.data.jpa.repository.Query(value = "SELECT * FROM users WHERE LOWER(email) IN (:emails)", nativeQuery = true)
    List<CustomerUser> findAnyByEmailLowerIn(@org.springframework.data.repository.query.Param("emails") Collection<String> emails);

    /**
     * Users (soft-deleted included) whose stored phone, normalized as in {@link #findByNormalizedPhone}
     * (254XXXXXXXXX), is one of the given MSISDNs.
     */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT * FROM users u
            WHERE (CASE
                     WHEN regexp_replace(COALESCE(u.phone_number, ''), '[^0-9]', '', 'g') ~ '^0[0-9]{9}$'
                       THEN '254' || substring(regexp_replace(u.phone_number, '[^0-9]', '', 'g') from 2)
                     WHEN regexp_replace(COALESCE(u.phone_number, ''), '[^0-9]', '', 'g') ~ '^[17][0-9]{8}$'
                       THEN '254' || regexp_replace(u.phone_number, '[^0-9]', '', 'g')
                     ELSE regexp_replace(COALESCE(u.phone_number, ''), '[^0-9]', '', 'g')
                   END) IN (:msisdns)
            ORDER BY u.idxno ASC
            """, nativeQuery = true)
    List<CustomerUser> findAnyByNormalizedPhoneIn(@org.springframework.data.repository.query.Param("msisdns") Collection<String> msisdns);
}
