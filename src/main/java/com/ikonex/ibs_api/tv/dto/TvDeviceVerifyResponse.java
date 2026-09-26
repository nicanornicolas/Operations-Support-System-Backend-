package com.ikonex.ibs_api.tv.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Result of TV device verification, including the short-lived portal token for the next calls.")
public class TvDeviceVerifyResponse {

    @Schema(description = "True when the device may buy TV packages in this tenant.")
    private Boolean eligible;

    @Schema(description = "Customer in THIS tenant that owns the verification phone, or null. Never a customer of another company.")
    private ExistingCustomer existingCustomer;

    @Schema(description = "Numeric station of the serving router or existing customer, when numeric.")
    private Long nearestStationId;

    @Schema(description = "Purchasable TV packages for the resolved tenant (same list as GET /api/v1/tv/packages/eligible).")
    private List<TvPackageOption> recommendedPackages;

    @Schema(description = "Non-blocking warnings: DEVICE_NOT_YET_SEEN_ON_NETWORK, PACKAGE_NOT_PURCHASABLE.")
    private List<String> softWarnings;

    @Schema(description = """
            Send as header X-TV-Portal-Token on eligible, initiate and status. HMAC-SHA256 signed; binds \
            companyCode, stationId, normalizedMac and normalizedPhone; valid until portalTokenExpiresAt. \
            A request naming a different company, MAC or customer phone is rejected (403 TV_PORTAL_TOKEN_MISMATCH).""")
    private String portalToken;

    @Schema(description = "Token expiry, UTC ISO-8601 instant.", example = "2026-09-26T10:30:00Z")
    private Instant portalTokenExpiresAt;

    @Schema(description = "Tenant the token is bound to.", example = "IBS")
    private String companyCode;

    @Schema(description = "Station (code or numeric id) the token is bound to; null when the router has none.", example = "STATION-001")
    private String stationId;

    @Schema(description = "Normalized verification phone (254XXXXXXXXX).", example = "254712345678")
    private String normalizedPhone;

    @Schema(description = "Normalized MAC.", example = "AA:BB:CC:DD:EE:FF")
    private String normalizedMac;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ExistingCustomer {
        @Schema(description = "customers.idxno")
        private Long id;
        @Schema(description = "Display name. For portal (unauthenticated) callers only the first name is returned.")
        private String name;
        @DecimalString
        @Schema(type = "string", description = "Pending TV credit, decimal string scale 2, KES.", example = "0.00")
        private BigDecimal pendingTvCredits;
    }
}
