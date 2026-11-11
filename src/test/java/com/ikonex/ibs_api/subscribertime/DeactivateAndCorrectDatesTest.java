package com.ikonex.ibs_api.subscribertime;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.customer.repository.CustomerDeviceRepository;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.entitlement.service.ExpiryCalculator;
import com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.networkdiscovery.service.RouterScopeGuard;
import com.ikonex.ibs_api.radius.coa.RadiusCoaService;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Owner, 2026-11-11: Deactivate/Activate and Correct dates for hotspot packages and TVs, like
 * PPPoE's, and End package for TVs.
 */
class DeactivateAndCorrectDatesTest {

    private final HotspotSessionRepository sessions = mock(HotspotSessionRepository.class);
    private final HotspotSessionService sessionService = mock(HotspotSessionService.class);
    private final TimeAdjustmentRules rules = new TimeAdjustmentRules();
    private final HotspotSessionTimeService hotspot = new HotspotSessionTimeService(
            sessions, sessionService, mock(RouterScopeGuard.class), rules, mock(JdbcTemplate.class));

    private final ServiceEntitlementRepository entitlements = mock(ServiceEntitlementRepository.class);
    private TvCustomerTimeService tvService;
    private final UUID tvId = UUID.randomUUID();
    private ServiceEntitlement tv;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(rules, "staffMaxMinutes", 1440L);
        ExpiryCalculator expiry = mock(ExpiryCalculator.class);
        // a one-day TV package: too short to pause, but it can be deactivated
        when(expiry.calculateHotspotExpiryFrom(eq(64L), any())).thenAnswer(a -> ((LocalDateTime) a.getArgument(1)).plusDays(1));
        TvCustomerTimeService real = new TvCustomerTimeService(entitlements, mock(CustomerDeviceRepository.class),
                mock(NetworkDeviceRepository.class), mock(TvProvisioningService.class), sessionService,
                mock(RadiusCoaService.class), expiry, mock(RouterScopeGuard.class), rules, mock(JdbcTemplate.class));
        tvService = spy(real);
        doReturn(null).when(tvService).get(tvId);
        tv = ServiceEntitlement.builder().id(tvId).serviceType(ServiceType.TV).macAddress("F4:20:15:28:C7:47")
                .packageId(64L).routerId(64L).status(EntitlementStatus.ACTIVE)
                .startsAt(BusinessTime.nowEat().minusHours(20)).expiresAt(BusinessTime.nowEat().plusHours(4)).build();
        when(entitlements.findById(tvId)).thenReturn(Optional.of(tv));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signIn(String role) {
        var principal = UserPrincipal.builder().username("care").role(role).build();
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                principal, "", List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private HotspotSession daily(LocalDateTime expiresAt) {
        HotspotSession s = new HotspotSession();
        s.setId(9001L);
        s.setVoucherCode("CDC87607");
        s.setCompanyId("CMP-BDK-001");
        s.setSessionStatus("ACTIVE");
        s.setDurationHours(24);
        s.setStartedAt(BusinessTime.nowEat().minusHours(2));
        s.setExpiresAt(expiresAt);
        when(sessions.findById(9001L)).thenReturn(Optional.of(s));
        return s;
    }

    private static OffsetDateTime eat(LocalDateTime t) {
        return t.atOffset(ZoneOffset.ofHours(3));
    }

    // ── Deactivate / Activate ───────────────────────────────────────────────

    @Test
    void aOneDayHotspotPackageCanBeDeactivatedThoughItCannotBePaused() {
        HotspotSession s = daily(BusinessTime.nowEat().plusHours(22));

        assertThatThrownBy(() -> hotspot.pause(9001L, "Travelling", null)).isInstanceOf(ApiException.class);

        hotspot.deactivate(9001L, "Abusive use, call the office");

        assertThat(s.getSessionStatus()).isEqualTo("PAUSED");
        assertThat(s.getDeactivated()).isTrue();
        assertThat(s.getPauseCount()).isZero(); // not one of the customer's pauses
        assertThat(s.getPausedRemainingSeconds()).isBetween(22 * 3600L - 60, 22 * 3600L);
        verify(sessionService).cutOff(s);
    }

    @Test
    void activatingGivesTheTimeBackAndClearsTheFlag() {
        signIn("02");
        HotspotSession s = daily(BusinessTime.nowEat().plusHours(22));
        hotspot.deactivate(9001L, "Check payment");

        hotspot.resume(9001L);

        assertThat(s.getSessionStatus()).isEqualTo("ACTIVE");
        assertThat(s.getDeactivated()).isFalse();
        assertThat(s.getExpiresAt()).isAfter(BusinessTime.nowEat().plusHours(22).minusMinutes(2));
        verify(sessionService).resyncRadius(s);
    }

    @Test
    void staffCannotActivateWhatManagementDeactivated() {
        HotspotSession s = daily(BusinessTime.nowEat().plusHours(22));
        hotspot.deactivate(9001L, "Check payment");
        signIn("03");

        assertThatThrownBy(() -> hotspot.resume(9001L)).isInstanceOf(ApiException.class)
                .hasMessageContaining("only they can activate");
        assertThat(s.getSessionStatus()).isEqualTo("PAUSED");
    }

    @Test
    void aPurchaseStillWaitingForItsFirstSignInKeepsItsWholePackage() {
        // the expiry is only the sign-in deadline (3 h): stopping the clock from it lost the rest of the day
        HotspotSession s = daily(BusinessTime.nowEat().plusHours(3));
        s.setAwaitsFirstSignIn(true);

        hotspot.deactivate(9001L, "Wrong router");

        assertThat(s.getPausedRemainingSeconds()).isEqualTo(24 * 3600L);
        assertThat(s.getAwaitsFirstSignIn()).isFalse();
    }

    @Test
    void aOneDayTvCanBeDeactivatedAndIsSignedOff() {
        tvService.deactivate(tvId, "Unpaid balance");

        assertThat(tv.getStatus()).isEqualTo(EntitlementStatus.SUSPENDED);
        assertThat(tv.getDeactivated()).isTrue();
        assertThat(tv.getPauseCount()).isZero();
        assertThat(tv.getPausedRemainingSeconds()).isBetween(4 * 3600L - 60, 4 * 3600L);
    }

    // ── End package (TV) ────────────────────────────────────────────────────

    @Test
    void endingARunningTvHandsItToTheExpirySweepNow() {
        tvService.endNow(tvId, "Customer asked to stop");

        assertThat(tv.getStatus()).isEqualTo(EntitlementStatus.ACTIVE); // the sweep revokes it within a minute
        assertThat(tv.getExpiresAt()).isBefore(BusinessTime.nowEat());
    }

    @Test
    void endingAPausedTvEndsItAtOnce() {
        tvService.deactivate(tvId, "Unpaid balance");

        tvService.endNow(tvId, "Never paid");

        assertThat(tv.getStatus()).isEqualTo(EntitlementStatus.EXPIRED);
        assertThat(tv.getPausedRemainingSeconds()).isNull();
        assertThat(tv.getDeactivated()).isFalse();
    }

    // ── Correct dates ───────────────────────────────────────────────────────

    @Test
    void onlyAnAdministratorCanCorrectDates() {
        signIn("02");
        daily(BusinessTime.nowEat().plusHours(22));
        LocalDateTime now = BusinessTime.nowEat();

        assertThatThrownBy(() -> hotspot.correctDates(9001L, eat(now.minusHours(1)), eat(now.plusHours(5)), "Typo"))
                .isInstanceOf(ApiException.class).hasMessageContaining("administrator");
    }

    @Test
    void anAdministratorCanShortenAHotspotPackage() {
        signIn("01");
        HotspotSession s = daily(BusinessTime.nowEat().plusHours(22));
        LocalDateTime now = BusinessTime.nowEat().withNano(0);

        hotspot.correctDates(9001L, eat(now.minusHours(2)), eat(now.plusHours(3)), "Sold a day instead of 5 hours");

        assertThat(s.getStartedAt()).isEqualTo(now.minusHours(2));
        assertThat(s.getExpiresAt()).isEqualTo(now.plusHours(3));
        verify(sessionService).resyncRadius(s);
        verify(sessionService, never()).expireSession(any(), any());
    }

    @Test
    void anEndThatHasPassedEndsTheHotspotPackageNow() {
        signIn("SYSADMIN");
        HotspotSession s = daily(BusinessTime.nowEat().plusHours(22));
        LocalDateTime now = BusinessTime.nowEat();

        hotspot.correctDates(9001L, eat(now.minusHours(3)), eat(now.minusMinutes(10)), "Was refunded");

        verify(sessionService).expireSession(eq(s), any());
        assertThat(s.getAwaitsFirstSignIn()).isFalse();
    }

    @Test
    void theStartCannotBeInTheFutureNorTheEndBeforeIt() {
        signIn("01");
        daily(BusinessTime.nowEat().plusHours(22));
        LocalDateTime now = BusinessTime.nowEat();

        assertThatThrownBy(() -> hotspot.correctDates(9001L, eat(now.plusHours(1)), eat(now.plusHours(5)), "x"))
                .isInstanceOf(ApiException.class).hasMessageContaining("future");
        assertThatThrownBy(() -> hotspot.correctDates(9001L, eat(now.minusHours(1)), eat(now.minusHours(2)), "x"))
                .isInstanceOf(ApiException.class).hasMessageContaining("after the start");
        assertThatThrownBy(() -> hotspot.correctDates(9001L, eat(now.minusHours(1)), eat(now.plusDays(400)), "x"))
                .isInstanceOf(ApiException.class).hasMessageContaining("366 days");
    }

    @Test
    void anAdministratorCanCorrectATvsDatesAndAPastEndGoesToTheSweep() {
        signIn("ADMIN");
        LocalDateTime now = BusinessTime.nowEat().withNano(0);

        tvService.correctDates(tvId, eat(now.minusDays(2)), eat(now.plusDays(28)), "Monthly sold as daily");
        assertThat(tv.getStartsAt()).isEqualTo(now.minusDays(2));
        assertThat(tv.getExpiresAt()).isEqualTo(now.plusDays(28));

        tvService.correctDates(tvId, eat(now.minusDays(2)), eat(now.minusHours(1)), "Refunded");
        assertThat(tv.getExpiresAt()).isBefore(BusinessTime.nowEat());
        assertThat(tv.getStatus()).isEqualTo(EntitlementStatus.ACTIVE);
    }
}
