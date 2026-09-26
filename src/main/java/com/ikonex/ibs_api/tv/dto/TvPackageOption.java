package com.ikonex.ibs_api.tv.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = """
        TV package from the TV catalog (net_packages where package_category or service_type is TV, \
        active, approved, and company_id equal to the caller's tenant or NULL for legacy shared packages). \
        packageId is a net_packages.idxno and is only valid on the TV endpoints; hotspot/voucher package ids \
        are rejected by initiate with 422 TV_PACKAGE_NOT_TV. Packages are not station-scoped (net_packages has no station).""")
public class TvPackageOption {

    @Schema(description = "net_packages.idxno", example = "42")
    private Long packageId;

    private String name;

    @Schema(example = "30 days")
    private String validityLabel;

    @Schema(example = "10 Mbps")
    private String speedLabel;

    @DecimalString
    @Schema(type = "string", description = "Server price, decimal string scale 2. Send it back unchanged as submittedAmount.", example = "1500.00")
    private BigDecimal price;

    @Schema(example = "KES")
    private String currency;

    @Schema(description = """
            False when the package cannot be bought over M-Pesa STK right now (price missing, zero, or not \
            whole shillings: STK only accepts whole KES). unavailableReason says why.""")
    private Boolean availableForDevice;

    @Schema(description = "PRICE_MISSING or PRICE_NOT_WHOLE_SHILLINGS when availableForDevice is false.")
    private String unavailableReason;

    @Schema(description = "Informational note, e.g. 'Known TV device'.")
    private String notes;
}
