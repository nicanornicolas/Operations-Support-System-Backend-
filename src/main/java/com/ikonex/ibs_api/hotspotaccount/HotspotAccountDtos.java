package com.ikonex.ibs_api.hotspotaccount;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** What the hotspot account API returns. */
public final class HotspotAccountDtos {

    private HotspotAccountDtos() {
    }

    /**
     * One device's account.
     *
     * @param latestPurchase the device's most recent purchase; extend it with
     *                       POST /api/v1/subscriber-time/hotspot-sessions/{latestPurchase.sessionId}/add-time
     */
    public record HotspotAccountView(long id, String username, String macAddress, String phone, String status,
                                     Long routerId, String routerName, String stationId,
                                     int paymentsCount, BigDecimal totalPaid,
                                     LocalDateTime firstSeenAt, LocalDateTime lastPaymentAt,
                                     LocalDateTime credentialsSentAt, Purchase latestPurchase) {
    }

    /** One hotspot purchase (a hotspot_session row) of the account. */
    public record Purchase(long sessionId, String packageName, BigDecimal amount, String status,
                           LocalDateTime startedAt, LocalDateTime expiresAt, String mpesaReference, Long routerId) {
    }

    public record AccountPage(List<HotspotAccountView> items, long total, int page, int size) {
    }

    /** The account's sign-in details, shown to staff on request (audited). */
    public record Credentials(String username, String pin) {
    }

    /** @param queued false when the SMS could not be queued (no valid phone, or SMS switched off) */
    public record CredentialsSent(String username, String phone, boolean queued) {
    }
}
