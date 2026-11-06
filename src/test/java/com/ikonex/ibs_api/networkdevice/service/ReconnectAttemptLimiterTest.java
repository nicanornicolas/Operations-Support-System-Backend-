package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReconnectAttemptLimiterTest {

    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final ReconnectAttemptLimiter limiter = new ReconnectAttemptLimiter(5, 15, now::get);

    @Test
    void fiveWrongCodesPauseTheNumberForTheRestOfTheWindow() {
        for (int i = 0; i < 4; i++) {
            limiter.failed("254712345678");
        }
        assertThatNoException().isThrownBy(() -> limiter.requireAllowed("254712345678"));

        limiter.failed("254712345678");
        assertThatThrownBy(() -> limiter.requireAllowed("254712345678")).isInstanceOf(CodedApiException.class);
        // another number is not affected
        assertThatNoException().isThrownBy(() -> limiter.requireAllowed("254700000000"));

        now.addAndGet(15 * 60_000L);
        assertThatNoException().isThrownBy(() -> limiter.requireAllowed("254712345678"));
    }
}
