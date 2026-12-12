package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.notification.service.SmsSendResult;
import com.ikonex.ibs_api.notification.service.SmsSenderService;
import com.ikonex.ibs_api.platform.tenancy.TestTenantRunners;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** What the dispatcher does with each kind of provider answer. */
class SmsDispatcherTest {

    private static final UUID TENANT = UUID.randomUUID();

    private final SmsQueueStore store = mock(SmsQueueStore.class);
    private final SmsSenderService sender = mock(SmsSenderService.class);

    private SmsDispatcher dispatcher(boolean enabled) {
        SmsDispatcher dispatcher = new SmsDispatcher(store, sender, TestTenantRunners.of());
        ReflectionTestUtils.setField(dispatcher, "enabled", enabled);
        ReflectionTestUtils.setField(dispatcher, "batchSize", 50);
        ReflectionTestUtils.setField(dispatcher, "maxAttempts", 3);
        ReflectionTestUtils.setField(dispatcher, "dailyLimit", 1000);
        ReflectionTestUtils.setField(dispatcher, "maxQueueAgeMinutes", 120);
        return dispatcher;
    }

    private void queued(int attempts) {
        when(store.claim(TENANT, 50)).thenReturn(
                List.of(new SmsQueueStore.Claimed(7L, "+254712345678", "hello", attempts)));
    }

    @Test
    void switchedOffSendsNothingButStillExpiresOldMessages() {
        dispatcher(false).dispatchFor(TENANT, "CMP-A");

        verify(store).expireStale(TENANT, 120);
        verify(store, never()).claim(any(), anyInt());
        verify(sender, never()).sendSms(anyString(), anyString());
    }

    @Test
    void acceptedMessageIsMarkedSent() {
        queued(1);
        SmsSendResult ok = SmsSendResult.accepted("Success", "ATXid_1", "KES 0.8000");
        when(sender.sendSms("+254712345678", "hello")).thenReturn(ok);

        dispatcher(true).dispatchFor(TENANT, "CMP-A");

        verify(store).markSent(7L, ok);
    }

    @Test
    void retryableFailureWaitsOneMinuteThenFiveMinutes() {
        SmsSendResult low = SmsSendResult.retryable("InsufficientBalance", "InsufficientBalance (code 405)");
        when(sender.sendSms(anyString(), anyString())).thenReturn(low);

        queued(1);
        dispatcher(true).dispatchFor(TENANT, "CMP-A");
        verify(store).markRetry(7L, low, 60);

        queued(2);
        dispatcher(true).dispatchFor(TENANT, "CMP-A");
        verify(store).markRetry(7L, low, 300);
    }

    @Test
    void retryableFailureOnTheLastAttemptIsMarkedFailed() {
        queued(3);
        SmsSendResult low = SmsSendResult.retryable("InsufficientBalance", "InsufficientBalance (code 405)");
        when(sender.sendSms(anyString(), anyString())).thenReturn(low);

        dispatcher(true).dispatchFor(TENANT, "CMP-A");

        verify(store).markFailed(7L, low);
        verify(store, never()).markRetry(anyLong(), any(), anyInt());
    }

    @Test
    void permanentRefusalIsMarkedFailedAtOnce() {
        queued(1);
        SmsSendResult bad = SmsSendResult.rejected("InvalidPhoneNumber", "InvalidPhoneNumber (code 403)");
        when(sender.sendSms(anyString(), anyString())).thenReturn(bad);

        dispatcher(true).dispatchFor(TENANT, "CMP-A");

        verify(store).markFailed(7L, bad);
    }

    @Test
    void senderThatThrowsIsNotResent() {
        queued(1);
        when(sender.sendSms(anyString(), anyString())).thenThrow(new IllegalStateException("boom"));

        dispatcher(true).dispatchFor(TENANT, "CMP-A");

        verify(store).markFailed(eq(7L), any());
        verify(store, never()).markRetry(anyLong(), any(), anyInt());
    }

    @Test
    void dailyLimitReachedSendsNothingMore() {
        when(store.sentToday(TENANT)).thenReturn(1000);

        dispatcher(true).dispatchFor(TENANT, "CMP-A");

        verify(store, never()).claim(any(), anyInt());
        verify(sender, never()).sendSms(anyString(), anyString());
    }

    @Test
    void lastMessagesOfTheDayAreLimitedToWhatIsLeft() {
        when(store.sentToday(TENANT)).thenReturn(997);
        when(store.claim(TENANT, 3)).thenReturn(List.of());

        dispatcher(true).dispatchFor(TENANT, "CMP-A");

        verify(store).claim(TENANT, 3);
    }
}
