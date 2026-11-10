package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.OffsetDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Owner, 2026-11-10: a pause may name the date and time it ends, and it is resumed by itself then. */
class ScheduledResumeTest {

    private final TimeAdjustmentRules rules = new TimeAdjustmentRules();
    private final HotspotSessionRepository sessions = mock(HotspotSessionRepository.class);
    private final HotspotSessionService sessionService = mock(HotspotSessionService.class);
    private final HotspotSessionTimeService service = new HotspotSessionTimeService(
            sessions, sessionService, mock(RouterScopeGuard.class), rules, mock(JdbcTemplate.class));

    @Test
    void theResumeTimeMustBeInTheFutureAndWithinNinetyDays() {
        assertThat(rules.requireResumeAt(null)).isNull(); // a person resumes it
        assertThatThrownBy(() -> rules.requireResumeAt(OffsetDateTime.now().minusMinutes(5)))
                .isInstanceOf(ApiException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> rules.requireResumeAt(OffsetDateTime.now().plusDays(91)))
                .isInstanceOf(ApiException.class).hasMessageContaining("90 days");
        OffsetDateTime friday = OffsetDateTime.now().plusDays(3);
        assertThat(rules.requireResumeAt(friday)).isEqualTo(friday);
    }

    private HotspotSession paused(OffsetDateTime resumeAt) {
        HotspotSession session = new HotspotSession();
        session.setId(7001L);
        session.setVoucherCode("F5C8B8B5");
        session.setCompanyId("CMP-BST-002");
        session.setSessionStatus("PAUSED");
        session.setPausedRemainingSeconds(3 * 24 * 3600L);
        session.setResumeAt(resumeAt);
        when(sessions.findById(7001L)).thenReturn(Optional.of(session));
        return session;
    }

    @Test
    void aPauseWhoseTimeHasComeIsResumedWithTheTimeItHadLeft() {
        HotspotSession session = paused(OffsetDateTime.now().minusSeconds(30));

        assertThat(service.resumeIfDue(7001L)).isTrue();

        assertThat(session.getSessionStatus()).isEqualTo("ACTIVE");
        assertThat(session.getResumeAt()).isNull();
        assertThat(session.getExpiresAt()).isAfter(BusinessTime.nowEat().plusDays(3).minusMinutes(1));
        verify(sessionService).resyncRadius(session);
    }

    @Test
    void aPauseNotYetDueIsLeftAlone() {
        HotspotSession session = paused(OffsetDateTime.now().plusHours(5));

        assertThat(service.resumeIfDue(7001L)).isFalse();

        assertThat(session.getSessionStatus()).isEqualTo("PAUSED");
        verify(sessionService, never()).resyncRadius(any());
    }
}
