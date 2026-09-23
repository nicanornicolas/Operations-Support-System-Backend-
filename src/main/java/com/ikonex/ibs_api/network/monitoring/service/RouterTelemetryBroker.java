package com.ikonex.ibs_api.network.monitoring.service;

import com.ikonex.ibs_api.network.monitoring.entity.RouterHealthSnapshot;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Per-router registry of live SSE subscribers. The telemetry worker publishes
 * every collected snapshot here; each router's subscribers receive a named
 * `telemetry` event carrying the {@link RouterHealthSnapshot} JSON. A scheduled
 * `: ping` comment keeps intermediaries from closing idle streams.
 */
@Service
@Slf4j
public class RouterTelemetryBroker {

    private static final long NEVER_TIMEOUT = 0L;

    private final Map<Long, List<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    public SseEmitter subscribe(Long routerId) {
        SseEmitter emitter = new SseEmitter(NEVER_TIMEOUT);
        emitter.onCompletion(() -> unsubscribe(routerId, emitter));
        emitter.onTimeout(() -> unsubscribe(routerId, emitter));
        emitter.onError(error -> unsubscribe(routerId, emitter));
        subscribers.computeIfAbsent(routerId, key -> new CopyOnWriteArrayList<>()).add(emitter);
        return emitter;
    }

    public void publish(Long routerId, RouterHealthSnapshot snapshot) {
        List<SseEmitter> emitters = subscribers.get(routerId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        emitters.forEach(emitter -> {
            try {
                emitter.send(SseEmitter.event()
                        .name("telemetry")
                        .id(String.valueOf(snapshot.getIdxno()))
                        .data(snapshot));
            } catch (IOException e) {
                log.debug("Emitter for router {} disconnected while publishing", routerId);
                unsubscribe(routerId, emitter);
            }
        });
    }

    @Scheduled(fixedRateString = "${monitoring.sse.heartbeat-ms:15000}")
    public void heartbeat() {
        subscribers.forEach((routerId, emitters) -> emitters.forEach(emitter -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (IOException e) {
                unsubscribe(routerId, emitter);
            }
        }));
    }

    private void unsubscribe(Long routerId, SseEmitter emitter) {
        List<SseEmitter> emitters = subscribers.get(routerId);
        if (emitters == null) {
            return;
        }
        emitters.remove(emitter);
        if (emitters.isEmpty()) {
            subscribers.remove(routerId);
        }
    }
}