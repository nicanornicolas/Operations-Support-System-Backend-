package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertWatermark;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertWatermarkRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Remembers how far each watcher has read. The first time a watcher runs its
 * mark starts at "now" (application clock), so enabling the module never
 * messages customers about old payments or tickets.
 */
@Service
@RequiredArgsConstructor
public class WatermarkService {

    private final BulkAlertWatermarkRepository watermarks;

    @Transactional
    public LocalDateTime current(String sourceCode) {
        return watermarks.findById(sourceCode)
                .orElseGet(() -> watermarks.save(new BulkAlertWatermark(sourceCode, LocalDateTime.now())))
                .getLastSeenAt();
    }

    /** Id stored with the mark (e.g. the last day a daily job covered), without creating it. */
    @Transactional(readOnly = true)
    public Optional<String> lastId(String sourceCode) {
        return watermarks.findById(sourceCode).map(BulkAlertWatermark::getLastSeenId);
    }

    /** Moves the mark forward only (never backwards). */
    @Transactional
    public void advance(String sourceCode, LocalDateTime seenAt, String seenId) {
        BulkAlertWatermark mark = watermarks.findById(sourceCode)
                .orElseGet(() -> new BulkAlertWatermark(sourceCode, seenAt));
        if (seenAt.isAfter(mark.getLastSeenAt()) || mark.getLastSeenId() == null) {
            mark.setLastSeenAt(seenAt);
            mark.setLastSeenId(seenId);
        }
        mark.setUpdatedAt(LocalDateTime.now());
        watermarks.save(mark);
    }
}
