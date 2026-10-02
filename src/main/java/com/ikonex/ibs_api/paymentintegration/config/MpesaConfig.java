package com.ikonex.ibs_api.paymentintegration.config;

import lombok.Data;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Data
@Configuration
@ConfigurationProperties(prefix = "mpesa")
public class MpesaConfig {

    private String consumerKey;
    private String consumerSecret;
    private String shortcode;    // Store Number: 4326865
    private String tillNumber;   // Till Number: 5606927
    private String paybillNumber;
    private String passkey;
    private String callbackUrl;
    private String authUrl;
    private String stkPushUrl;
    private String pullTransactionsUrl;
    private String queryTransactionStatusUrl;
    private String stkQueryUrl;
    /**
     * Daraja Pull registration endpoint. Registering a shortcode is what makes
     * pulltransactions/v1/query return anything; without it every sweep degrades to
     * UNMATCHED_IN_DARAJA and the reconciliation endpoint reports NOT_RUN.
     */
    private String pullRegisterUrl = "https://api.safaricom.co.ke/pulltransactions/v1/register";
    /**
     * Auth scheme for the register call: BASIC (consumer key/secret, the scheme
     * Safaricom documents for this endpoint) or BEARER (the OAuth token the query
     * endpoint uses). The two endpoints differ and the difference is not discoverable
     * from this repository -- there is no Postman collection or capture committed here.
     * Defaulting to the documented scheme keeps it overridable if Safaricom's sandbox
     * turns out to want the token.
     */
    private String pullRegisterAuth = "BASIC";
    /** Poll-only registration: the sweep already polls, so no callback URL is registered. */
    private String pullRegisterCallbackMethod = "Poll";
    /** Per-request timeout for the register call. Never block indefinitely on the boot path. */
    private java.time.Duration pullRegisterTimeout = java.time.Duration.ofSeconds(20);
    private PaymentAccountType fallbackAccountType = PaymentAccountType.PAYBILL;
}
