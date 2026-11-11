package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.service.HotspotRadiusService;
import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Constructor;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Owner, 2026-11-10: usage is kept across sign-ins, and a paid package's time starts at its
 * first sign-in, which must come within the package length and at most 3 hours.
 */
class HotspotUsageAndFirstSignInTest {

    private final HotspotSessionRepository sessions = mock(HotspotSessionRepository.class);
    private final TriggerPaymentRepository payments = mock(TriggerPaymentRepository.class);
    private final HotspotRadiusService radius = mock(HotspotRadiusService.class);

    private HotspotSessionService service() throws Exception {
        Constructor<?> constructor = Arrays.stream(HotspotSessionService.class.getConstructors())
                .max((a, b) -> Integer.compare(a.getParameterCount(), b.getParameterCount()))
                .orElseThrow();
        Object[] args = Arrays.stream(constructor.getParameterTypes())
                .map(type -> type == HotspotSessionRepository.class ? sessions
                        : type == TriggerPaymentRepository.class ? payments
                        : type == HotspotRadiusService.class ? radius
                        : mock(type))
                .toArray();
        return (HotspotSessionService) constructor.newInstance(args);
    }

    private static HotspotSession session(long packageSeconds) {
        HotspotSession session = new HotspotSession();
        session.setId(32601L);
        session.setVoucherCode("F5C8B8B5");
        session.setMacAddress("D6:A7:59:80:E4:72");
        session.setPayerPhone("254180148801");
        session.setClientPhone("254180148801");
        session.setCompanyId("CMP-BST-002");
        session.setSessionStatus("PENDING");
        session.setSessionTimeout(packageSeconds);
        return session;
    }

    private void accounting(HotspotSession session, String type, String signIn, long up, long down) throws Exception {
        when(sessions.findSessionsByAccountingIdentifier(any(), any())).thenReturn(List.of(session));
        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername(session.getVoucherCode());
        request.setAcctStatusType(type);
        request.setAcctSessionId(signIn);
        request.setAcctInputOctets(up);
        request.setAcctOutputOctets(down);
        service().handleRadiusAccounting(request);
    }

    private HotspotSession paid(long packageSeconds) throws Exception {
        HotspotSession session = session(packageSeconds);
        UUID paymentId = UUID.randomUUID();
        when(payments.findById(paymentId)).thenReturn(Optional.of(TriggerPayment.builder()
                .id(paymentId).sessionId(session.getId()).status("PAID_GL_POSTED").mpesaReceipt("UK3PC0ENZQ")
                .amount(new BigDecimal("40")).build()));
        when(sessions.findById(session.getId())).thenReturn(Optional.of(session));
        service().provisionSettledPayment(paymentId);
        return session;
    }

    @Test
    void usageAddsUpOverEverySignIn() throws Exception {
        HotspotSession session = session(3600);
        session.setSessionStatus("ACTIVE");
        session.setExpiresAt(BusinessTime.nowEat().plusHours(1));

        accounting(session, "Interim-Update", "81a00001", 1_000, 50_000);
        accounting(session, "Stop", "81a00001", 2_000, 90_000);       // phone dropped off
        accounting(session, "Start", "81a00002", 0, 0);                // signed back in
        accounting(session, "Interim-Update", "81a00002", 500, 10_000);

        assertThat(session.getDataUploadedBytes()).isEqualTo(2_500);
        assertThat(session.getDataDownloadedBytes()).isEqualTo(100_000);
    }

    @Test
    void aDayPackageWaitsAtMostThreeHoursForItsFirstSignInAndRunsADayFromIt() throws Exception {
        HotspotSession session = paid(86_400);
        LocalDateTime now = BusinessTime.nowEat();

        assertThat(session.getAwaitsFirstSignIn()).isTrue();
        assertThat(session.getExpiresAt()).isCloseTo(now.plusHours(3), within(5, java.time.temporal.ChronoUnit.SECONDS));
        // RADIUS gets the latest end, so the first sign-in is not cut at the 3-hour deadline
        ArgumentCaptor<List<HotspotRadiusService.HotspotRadiusBatchRequest>> written = ArgumentCaptor.forClass(List.class);
        verify(radius).createHotspotUsersBatch(written.capture());
        assertThat(Duration.between(now, written.getValue().get(0).expiryDate()).toHours()).isEqualTo(26);

        accounting(session, "Start", "81a00001", 0, 0);

        assertThat(session.getAwaitsFirstSignIn()).isFalse();
        assertThat(session.getFirstSignInAt()).isNotNull();
        assertThat(session.getExpiresAt()).isCloseTo(BusinessTime.nowEat().plusHours(24), within(5, java.time.temporal.ChronoUnit.SECONDS));
    }

    @Test
    void aShortPackageWaitsNoLongerThanItsOwnLength() throws Exception {
        HotspotSession session = paid(1_800); // 30 minutes

        assertThat(session.getExpiresAt()).isCloseTo(BusinessTime.nowEat().plusMinutes(30),
                within(5, java.time.temporal.ChronoUnit.SECONDS));
    }

    @Test
    void aPackageFirstUsedAfterItsDeadlineIsNotRestarted() throws Exception {
        HotspotSession session = session(86_400);
        session.setSessionStatus("ACTIVE");
        session.setAwaitsFirstSignIn(true);
        session.setExpiresAt(BusinessTime.nowEat().minusMinutes(1));

        accounting(session, "Start", "81a00001", 0, 0);

        assertThat(session.getAwaitsFirstSignIn()).isTrue();
        assertThat(session.getExpiresAt()).isBefore(BusinessTime.nowEat());
    }

    // The expiry job: the ingest misses a purchase booked to another company than its router's,
    // so a customer online since shortly after paying was cut at the deadline (10-11 Nov 2026).

    private HotspotSession waitingSince(LocalDateTime paidAt) {
        HotspotSession session = session(86_400);
        session.setSessionStatus("ACTIVE");
        session.setAwaitsFirstSignIn(true);
        session.setStartedAt(paidAt);
        session.setExpiresAt(paidAt.plusHours(3));
        return session;
    }

    @Test
    void theExpiryJobStartsAPackageFromASignInTheIngestMissed() throws Exception {
        LocalDateTime now = BusinessTime.nowEat();
        HotspotSession session = waitingSince(now.minusHours(3).minusMinutes(2));
        LocalDateTime signedIn = now.minusHours(3).plusMinutes(1);

        service().expireOrStartAtSignIn(session, now, signedIn);

        assertThat(session.getSessionStatus()).isEqualTo("ACTIVE");
        assertThat(session.getAwaitsFirstSignIn()).isFalse();
        assertThat(session.getFirstSignInAt()).isEqualTo(signedIn);
        assertThat(session.getExpiresAt()).isEqualTo(signedIn.plusHours(24));
        verify(radius).createHotspotUsersBatch(any());
    }

    @Test
    void theExpiryJobEndsAWaitingPackageThatNeverSignedIn() throws Exception {
        LocalDateTime now = BusinessTime.nowEat();
        HotspotSession session = waitingSince(now.minusHours(3).minusMinutes(2));

        service().expireOrStartAtSignIn(session, now, null);

        assertThat(session.getSessionStatus()).isEqualTo("EXPIRED");
    }

    @Test
    void aPackageWhosePackageTimeFromItsSignInHasRunOutStillEnds() throws Exception {
        LocalDateTime now = BusinessTime.nowEat();
        HotspotSession session = waitingSince(now.minusHours(30));
        session.setExpiresAt(now.minusHours(27)); // job was down: found long after the deadline
        LocalDateTime signedIn = now.minusHours(29);

        service().expireOrStartAtSignIn(session, now, signedIn);

        assertThat(session.getSessionStatus()).isEqualTo("EXPIRED");
        assertThat(session.getExpiresAt()).isEqualTo(signedIn.plusHours(24));
    }

    // Paid again while online on another purchase (production, 10-11 Nov 2026: the device stayed
    // on the earlier purchase's code, the new one never saw a first sign-in and ended at its deadline).

    private HotspotSession runningOnTheSameDevice(LocalDateTime endsAt) {
        HotspotSession running = new HotspotSession();
        running.setId(32500L);
        running.setVoucherCode("7FF835B8");
        running.setMacAddress("D6:A7:59:80:E4:72");
        running.setSessionStatus("ACTIVE");
        running.setAwaitsFirstSignIn(false);
        running.setExpiresAt(endsAt);
        return running;
    }

    @Test
    void aPurchaseMadeWhileTheDeviceRunsAnotherWaitsFromWhenThatOneEnds() throws Exception {
        LocalDateTime runningEnds = BusinessTime.nowEat().plusHours(20);
        when(sessions.findActiveSessionsByMacAddress("D6:A7:59:80:E4:72"))
                .thenReturn(List.of(runningOnTheSameDevice(runningEnds)));

        HotspotSession session = paid(86_400);

        assertThat(session.getAwaitsFirstSignIn()).isTrue();
        assertThat(session.getExpiresAt()).isEqualTo(runningEnds.plusHours(3));
    }

    @Test
    void aDevicesMacLoginCountsForTheRunningPurchaseNotTheOneQueuedBehindIt() throws Exception {
        HotspotSession running = runningOnTheSameDevice(BusinessTime.nowEat().plusHours(5));
        HotspotSession queued = session(86_400);
        queued.setSessionStatus("ACTIVE");
        queued.setAwaitsFirstSignIn(true);
        queued.setExpiresAt(BusinessTime.nowEat().plusHours(8));
        // newest first, as the repository orders them
        when(sessions.findSessionsByAccountingIdentifier(any(), any())).thenReturn(List.of(queued, running));
        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername("D6:A7:59:80:E4:72");
        request.setCallingStationId("D6:A7:59:80:E4:72");
        request.setAcctStatusType("Interim-Update");
        request.setAcctSessionId("80c00545");
        request.setAcctOutputOctets(5_000L);

        service().handleRadiusAccounting(request);

        assertThat(running.getDataDownloadedBytes()).isEqualTo(5_000);
        assertThat(queued.getAwaitsFirstSignIn()).isTrue();
    }

    @Test
    void onceTheRunningPurchaseHasEndedTheQueuedOneStartsAtTheNextRecord() throws Exception {
        HotspotSession ended = runningOnTheSameDevice(BusinessTime.nowEat().minusMinutes(2));
        ended.setSessionStatus("EXPIRED");
        HotspotSession queued = session(86_400);
        queued.setSessionStatus("ACTIVE");
        queued.setAwaitsFirstSignIn(true);
        queued.setExpiresAt(BusinessTime.nowEat().plusHours(3));
        when(sessions.findSessionsByAccountingIdentifier(any(), any())).thenReturn(List.of(queued, ended));
        HotspotAccountingRequest request = new HotspotAccountingRequest();
        request.setUsername("D6:A7:59:80:E4:72");
        request.setAcctStatusType("Start");
        request.setAcctSessionId("80c00600");

        service().handleRadiusAccounting(request);

        assertThat(queued.getAwaitsFirstSignIn()).isFalse();
        assertThat(queued.getExpiresAt()).isCloseTo(BusinessTime.nowEat().plusHours(24),
                within(5, java.time.temporal.ChronoUnit.SECONDS));
    }
}
