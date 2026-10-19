package com.ikonex.ibs_api.network.monitoring.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class RouterTelemetryBrokerTest {

    @Test
    void aStreamWhoseBrowserHasGoneIsEndedNotOnlyForgotten() {
        RouterTelemetryBroker broker = new RouterTelemetryBroker();
        SseEmitter emitter = mock(SseEmitter.class);
        IOException gone = new IOException("Broken pipe");

        broker.end(7L, emitter, gone);

        // completing is what ends the request on the server and releases what it holds
        verify(emitter).completeWithError(gone);
    }

    @Test
    void streamsNoLongerLiveForever() {
        assertThat(RouterTelemetryBroker.STREAM_TIMEOUT_MS).isEqualTo(30 * 60 * 1000L);
        assertThat(new RouterTelemetryBroker().subscribe(7L).getTimeout()).isEqualTo(30 * 60 * 1000L);
    }
}
