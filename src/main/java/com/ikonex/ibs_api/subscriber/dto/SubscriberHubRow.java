package com.ikonex.ibs_api.subscriber.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Data
@Builder
@Schema(description = "Unified subscriber hub row. Account lifecycle (status) and live connectivity (isOnline) "
        + "are independent: an ACTIVE account can be offline and an EXPIRED account can still hold a session "
        + "until the NAS drops it.")
public class SubscriberHubRow {
    private Long id;
    private String code;
    private String fullName;
    private String phone;
    private String email;
    @Schema(allowableValues = {"PPPOE", "HOTSPOT", "TV_BUNDLED"})
    private String type;
    private String planName;
    private String planSpeed;
    @DecimalString
    @Schema(description = "Catalog price of the current PPPoE plan, KES decimal string. A price, not revenue.",
            example = "2500.00", nullable = true)
    private BigDecimal planPrice;
    private String expiryText;
    @Schema(description = "Date-only subscription expiry, an Africa/Nairobi calendar date. The account is ACTIVE "
            + "through the whole of this date in Nairobi.", example = "2026-10-01", nullable = true)
    private LocalDate expiryDate;
    private Boolean isExpiringToday;
    @Schema(description = "Account lifecycle (entitlement), not connectivity. SUSPENDED: user disabled or account/"
            + "subscription suspended. EXPIRED: expiry date passed (or no subscription and not active). GRACE: "
            + "expired less than 3 days ago with an unpaid invoice balance. ACTIVE: otherwise.",
            allowableValues = {"ACTIVE", "GRACE", "EXPIRED", "SUSPENDED"})
    private String status;
    @Schema(description = "True when the subscriber has an open RADIUS accounting session (acctstoptime IS NULL) or "
            + "an ACTIVE hotspot session right now.")
    @JsonProperty("isOnline")
    private boolean isOnline;
    @Schema(description = "Most recent accounting activity (session start, interim update or stop, RADIUS or "
            + "hotspot) as a UTC instant. null when the subscriber has never connected.", nullable = true)
    private Instant lastSeenAt;
    @Schema(description = "Identifier of the open session: the RADIUS Acct-Session-Id, or HS-<hotspot session id>. "
            + "null when offline.", nullable = true)
    private String activeSessionId;
    private String nasName;
    private String deviceType;
    private String macAddress;
    @Schema(description = "Framed IP of the open RADIUS session; null when offline.", nullable = true)
    private String ipAddress;
}
