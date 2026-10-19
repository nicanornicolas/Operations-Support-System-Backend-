package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.DeliveryStatus;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertLog;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertLogRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The realtime (in-app) inbox: realtime alerts are log rows with channel
 * REALTIME, read through this service and pushed live over Server-Sent Events.
 * Live push reaches users connected to this instance; the inbox list itself
 * always works because it reads the database.
 */
@Slf4j
@Service
public class InboxService {

    private static final long STREAM_TIMEOUT_MS = 30 * 60 * 1000L;

    private final BulkAlertLogRepository logs;
    private final Map<String, List<SseEmitter>> streams = new ConcurrentHashMap<>();

    public InboxService(BulkAlertLogRepository logs) {
        this.logs = logs;
    }

    /** What the frontend shows for one notification. */
    public record InboxItem(Long id, String type, String title, String message, LocalDateTime createdAt, boolean read) {
        static InboxItem of(BulkAlertLog log) {
            return new InboxItem(log.getIdxno(), log.getAlertTypeCode(), log.getSubject(), log.getMessage(),
                    log.getCreatedAt(), log.getReadAt() != null);
        }
    }

    @Transactional(readOnly = true)
    public Page<InboxItem> list(String userRef, int page, int size) {
        return logs.findByRecipientUserRefAndChannelOrderByCreatedAtDesc(
                        userRef, AlertChannel.REALTIME, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100)))
                .map(InboxItem::of);
    }

    @Transactional(readOnly = true)
    public long unreadCount(String userRef) {
        return logs.countByRecipientUserRefAndChannelAndReadAtIsNullAndStatus(userRef, AlertChannel.REALTIME, DeliveryStatus.SENT);
    }

    @Transactional
    public void markRead(String userRef, Long id) {
        BulkAlertLog log = logs.findByIdxnoAndRecipientUserRefAndChannel(id, userRef, AlertChannel.REALTIME)
                .orElseThrow(() -> BulkAlertException.notFound("Notification", id));
        if (log.getReadAt() == null) {
            log.setReadAt(LocalDateTime.now());
        }
    }

    @Transactional
    public int markAllRead(String userRef) {
        return logs.markAllRead(userRef, AlertChannel.REALTIME, LocalDateTime.now());
    }

    /** Opens a live stream for the user; closed automatically on timeout or disconnect. */
    public SseEmitter subscribe(String userRef) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        List<SseEmitter> userStreams = streams.computeIfAbsent(userRef, k -> new CopyOnWriteArrayList<>());
        userStreams.add(emitter);
        Runnable remove = () -> removeStream(userRef, emitter);
        emitter.onCompletion(remove);
        emitter.onTimeout(remove);
        emitter.onError(e -> remove.run());
        try {
            emitter.send(SseEmitter.event().name("ready").data(Map.of("unread", unreadCount(userRef))));
        } catch (IOException e) {
            remove.run();
        }
        return emitter;
    }

    /** Pushes a delivered realtime alert to the user's open streams. Never throws. */
    public void push(BulkAlertLog log) {
        List<SseEmitter> userStreams = streams.get(log.getRecipientUserRef());
        if (userStreams == null || userStreams.isEmpty()) {
            return;
        }
        InboxItem item = InboxItem.of(log);
        for (SseEmitter emitter : userStreams) {
            try {
                emitter.send(SseEmitter.event().name("alert").id(String.valueOf(log.getIdxno())).data(item));
            } catch (IOException | IllegalStateException e) {
                endStream(log.getRecipientUserRef(), emitter, e);
            }
        }
    }

    /** Keeps idle connections alive through proxies (nginx closes silent streams). */
    @Scheduled(fixedDelay = 25_000, initialDelay = 25_000)
    public void heartbeat() {
        streams.forEach((user, userStreams) -> userStreams.forEach(emitter -> {
            try {
                emitter.send(SseEmitter.event().comment("keep-alive"));
            } catch (IOException | IllegalStateException e) {
                endStream(user, emitter, e);
            }
        }));
    }

    /** Drops the stream and ends its request, which otherwise stayed open on the server until it timed out. */
    private void endStream(String userRef, SseEmitter emitter, Exception cause) {
        removeStream(userRef, emitter);
        try {
            emitter.completeWithError(cause);
        } catch (RuntimeException ignored) {
            // already completed
        }
    }

    private void removeStream(String userRef, SseEmitter emitter) {
        List<SseEmitter> userStreams = streams.get(userRef);
        if (userStreams != null) {
            userStreams.remove(emitter);
            if (userStreams.isEmpty()) {
                streams.remove(userRef, userStreams);
            }
        }
    }
}
