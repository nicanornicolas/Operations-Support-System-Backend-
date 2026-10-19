package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertBatch;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertBatchRepository;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertLogRepository;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.BatchResponse;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.LogResponse;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.PageResponse;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** Delivery history: logs and batches, filtered and always tenant-scoped. */
@Service
@RequiredArgsConstructor
public class DeliveryHistoryService {

    private final BulkAlertLogRepository logs;
    private final BulkAlertBatchRepository batches;
    private final TenantScope scope;

    /** Filters for the logs screen; every field is optional. */
    public record LogFilter(String tenantId, AlertChannel channel, DeliveryStatus status, String alertTypeCode,
                            Long alertId, Long batchId, String recipient, String referenceType, String referenceId,
                            LocalDate from, LocalDate to) {
    }

    @Transactional(readOnly = true)
    public PageResponse<LogResponse> logs(LogFilter f, int page, int size) {
        scope.requireManager();
        TenantScope.ReadScope read = scope.readScope(f.tenantId(), false);
        Specification<BulkAlertLog> spec = (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (!read.allTenants()) {
                where.add(read.tenantId() == null ? cb.isNull(root.get("tenantId")) : cb.equal(root.get("tenantId"), read.tenantId()));
            }
            if (f.channel() != null) where.add(cb.equal(root.get("channel"), f.channel()));
            if (f.status() != null) where.add(cb.equal(root.get("status"), f.status()));
            if (hasText(f.alertTypeCode())) where.add(cb.equal(root.get("alertTypeCode"), f.alertTypeCode().trim().toUpperCase()));
            if (f.alertId() != null) where.add(cb.equal(root.get("alertId"), f.alertId()));
            if (f.batchId() != null) where.add(cb.equal(root.get("batchId"), f.batchId()));
            if (hasText(f.recipient())) where.add(cb.like(cb.lower(root.get("recipient")), "%" + f.recipient().trim().toLowerCase() + "%"));
            if (hasText(f.referenceType())) where.add(cb.equal(root.get("referenceType"), f.referenceType()));
            if (hasText(f.referenceId())) where.add(cb.equal(root.get("referenceId"), f.referenceId()));
            if (f.from() != null) where.add(cb.greaterThanOrEqualTo(root.get("createdAt"), f.from().atStartOfDay()));
            if (f.to() != null) where.add(cb.lessThan(root.get("createdAt"), f.to().plusDays(1).atStartOfDay()));
            return cb.and(where.toArray(Predicate[]::new));
        };
        return PageResponse.of(logs.findAll(spec, pageOf(page, size)), LogResponse::of);
    }

    @Transactional(readOnly = true)
    public LogResponse log(Long id) {
        scope.requireManager();
        BulkAlertLog log = logs.findById(id).orElseThrow(() -> BulkAlertException.notFound("Log", id));
        scope.assertCanRead(log.getTenantId(), false);
        return LogResponse.of(log);
    }

    /** Puts a FAILED message back in the queue with a fresh set of attempts. */
    @Transactional
    public LogResponse retry(Long id) {
        BulkAlertLog log = logs.findById(id).orElseThrow(() -> BulkAlertException.notFound("Log", id));
        scope.assertCanModify(log.getTenantId() == null ? null : log.getTenantId());
        if (log.getStatus() != DeliveryStatus.FAILED) {
            throw BulkAlertException.conflict("Only failed messages can be retried (this one is " + log.getStatus() + ").");
        }
        if (log.getMessage() != null && log.getMessage().contains("******") && log.getBodyEncrypted() == null) {
            throw BulkAlertException.conflict("This message contained a one-time code that is no longer stored. Trigger a new one instead.");
        }
        log.setStatus(DeliveryStatus.PENDING);
        log.setAttempts(0);
        log.setNextAttemptAt(LocalDateTime.now());
        log.setErrorMessage(null);
        return LogResponse.of(logs.save(log));
    }

    @Transactional(readOnly = true)
    public PageResponse<BatchResponse> batches(String tenantId, Long alertId, int page, int size) {
        scope.requireManager();
        TenantScope.ReadScope read = scope.readScope(tenantId, false);
        Specification<BulkAlertBatch> spec = (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (!read.allTenants()) {
                where.add(read.tenantId() == null ? cb.isNull(root.get("tenantId")) : cb.equal(root.get("tenantId"), read.tenantId()));
            }
            if (alertId != null) where.add(cb.equal(root.get("alertId"), alertId));
            return cb.and(where.toArray(Predicate[]::new));
        };
        return PageResponse.of(batches.findAll(spec, pageOf(page, size)), BatchResponse::of);
    }

    @Transactional(readOnly = true)
    public BatchResponse batch(Long id) {
        scope.requireManager();
        BulkAlertBatch batch = batches.findById(id).orElseThrow(() -> BulkAlertException.notFound("Batch", id));
        scope.assertCanRead(batch.getTenantId(), false);
        return BatchResponse.of(batch);
    }

    private static PageRequest pageOf(int page, int size) {
        return PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200), Sort.by(Sort.Direction.DESC, "createdAt"));
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
