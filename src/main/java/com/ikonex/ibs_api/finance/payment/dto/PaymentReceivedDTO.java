package com.ikonex.ibs_api.finance.payment.dto;

import com.ikonex.ibs_api.common.json.DecimalString;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One M-Pesa receipt from the ledger (debit to 1110), traced to who paid it and
 * whether the purchase turned into a connection.
 */
@Data
@Builder
@Schema(description = "An M-Pesa payment received (ledger account 1110), with the payer and connection outcome.")
public class PaymentReceivedDTO {

    @Schema(description = "account_postings.id of the 1110 debit leg.")
    private UUID postingId;

    @Schema(description = "trigger_payments.id or pppoe_payments.id; null when the posting links to no payment.")
    private UUID paymentId;

    private Instant occurredAt;

    @DecimalString
    @Schema(example = "1.00")
    private BigDecimal amount;

    private String currency;

    @Schema(description = "HOTSPOT | TV | PPPOE | OTHER")
    private String service;

    @Schema(description = "Payer phone as M-Pesa reported it (2547XXXXXXXX).", example = "254725134318")
    private String phone;

    @Schema(description = "Registered customer of the same company with that phone, if any.")
    private String customerName;

    @Schema(example = "UIR4T8DKZG")
    private String mpesaReceipt;

    private String packageName;

    private String routerName;

    private String voucherCode;

    @Schema(description = "hotspot_session.id of the purchase, if one was created.")
    private Long sessionId;

    @Schema(description = """
            CONNECTED       the router accounted traffic for this purchase's voucher/device within its validity
            CONNECTING      paid less than 5 minutes ago, no accounting yet
            NOT_CONNECTED   paid, a device was bound, but the router never reported it (compensation candidate)
            COMPENSATED     a compensation voucher was issued for this payment
            NO_DEVICE       paid through a path that bound no device (legacy /trigger-payment)
            NOT_APPLICABLE  PPPoE renewal (connection is tracked on the account, not per payment)
            UNLINKED        the ledger posting references no payment row""")
    private String connection;

    @Schema(description = "Voucher code issued by compensation, when connection = COMPENSATED.")
    private String compensationVoucher;

    private String companyId;
}
