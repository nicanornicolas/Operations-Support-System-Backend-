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
     * Auth scheme for the register call: BEARER (the OAuth token, as in Safaricom's Postman
     * collection and Daraja reference) or BASIC (consumer key/secret). Kept as a setting
     * because the two were confused before; BEARER is the documented one.
     */
    private String pullRegisterAuth = "BEARER";
    /** RequestType of the register call. Daraja documents one value, "Pull". */
    private String pullRegisterRequestType = "Pull";
    /**
     * CallBackURL of the register call (Daraja requires "a valid secure URL"). Empty means
     * the STK callback address with /pull/callback in place of /callback. Nothing is served
     * there: transactions are fetched with the query call, never pushed.
     */
    private String pullCallbackUrl;
    /** Per-request timeout for the register call. Never block indefinitely on the boot path. */
    private java.time.Duration pullRegisterTimeout = java.time.Duration.ofSeconds(20);
    private PaymentAccountType fallbackAccountType = PaymentAccountType.PAYBILL;
}
