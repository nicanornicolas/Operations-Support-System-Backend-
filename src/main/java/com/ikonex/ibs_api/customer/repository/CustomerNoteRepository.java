package com.ikonex.ibs_api.customer.repository;

import com.ikonex.ibs_api.customer.entity.CustomerNote;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface CustomerNoteRepository extends JpaRepository<CustomerNote, Long> {
    List<CustomerNote> findByCustomerIdxnoAndCompanyIdOrderByCreatedAtDesc(Long customerIdxno, String companyId);
}