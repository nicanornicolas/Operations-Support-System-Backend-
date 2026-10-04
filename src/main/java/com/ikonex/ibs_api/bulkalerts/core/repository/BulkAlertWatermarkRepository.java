package com.ikonex.ibs_api.bulkalerts.core.repository;

import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertWatermark;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BulkAlertWatermarkRepository extends JpaRepository<BulkAlertWatermark, String> {
}
