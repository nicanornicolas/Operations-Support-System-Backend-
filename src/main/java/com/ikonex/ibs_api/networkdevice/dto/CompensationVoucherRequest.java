package com.ikonex.ibs_api.networkdevice.dto;

import lombok.Data;

import java.util.UUID;

@Data
public class CompensationVoucherRequest {

    /** trigger_payments.id of the settled purchase being re-instated. */
    private UUID paymentId;

    /** Alternative to paymentId: the M-Pesa receipt from the customer's SMS (e.g. UIOAC7SJ5A). */
    private String mpesaReceipt;

    /** Operator note for the audit log (e.g. "paid, never connected"). */
    private String reason;
}
