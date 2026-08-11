package com.ikonex.ibs_api.paymentintegration.config;

import lombok.Data;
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
    private String passkey;
    private String callbackUrl;
    private String authUrl;
    private String stkPushUrl;
    private String pullTransactionsUrl;
    private String queryTransactionStatusUrl;
    private String stkQueryUrl;
}
