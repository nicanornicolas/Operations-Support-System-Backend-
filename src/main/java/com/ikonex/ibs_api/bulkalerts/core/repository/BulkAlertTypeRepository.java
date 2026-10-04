package com.ikonex.ibs_api.bulkalerts.core.repository;

import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertType;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BulkAlertTypeRepository extends JpaRepository<BulkAlertType, Long> {

    Optional<BulkAlertType> findByCode(String code);

    List<BulkAlertType> findAllByActiveTrueOrderByModuleAscCodeAsc();
}
