package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class MpesaService {

    private final MpesaConfig mpesaConfig;
    private final WebClient.Builder webClientBuilder;

    public String getAccessToken() {
        String credentials = mpesaConfig.getConsumerKey() + ":" + mpesaConfig.getConsumerSecret();
        String encodedCredentials = Base64.getEncoder()
                .encodeToString(credentials.getBytes(StandardCharsets.UTF_8));

        log.info("Getting M-Pesa access token from: {}", mpesaConfig.getAuthUrl());

        try {
            Map response = webClientBuilder.build()
                    .get()
                    .uri(mpesaConfig.getAuthUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + encodedCredentials)
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block();

            if (response == null || !response.containsKey("access_token")) {
                throw new RuntimeException("Failed to get M-Pesa access token - empty response");
            }

            log.info("Access token retrieved successfully");
            return response.get("access_token").toString();

        } catch (WebClientResponseException e) {
            log.error("Auth failed - Status: {} Body: {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new RuntimeException("M-Pesa auth failed: " + e.getResponseBodyAsString());
        }
    }

    public String getAuthToken() {
        return getAccessToken();
    }

    public StkPushResponseDto initiateStkPush(String phoneNumber, String amount, String accountRef, String transactionDesc) {
        String token = getAccessToken();
        
        // 1. Force Nairobi TimeZone for Timestamp (UTC+3)
        String timestamp = ZonedDateTime.now(ZoneId.of("Africa/Nairobi"))
                .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));

        // 2. Calculate Password using Store Number (shortcode)
        String storeNumber = mpesaConfig.getShortcode();
        String tillNumber = mpesaConfig.getTillNumber();
        String passkey = mpesaConfig.getPasskey();

        String rawPassword = storeNumber + passkey + timestamp;
        String password = Base64.getEncoder().encodeToString(rawPassword.getBytes(StandardCharsets.UTF_8));

        // 3. Format Phone Number (254XXXXXXXXX)
        String formattedPhone = formatPhoneNumber(phoneNumber);

        // 4. Construct Safaricom Buy Goods Payload
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("BusinessShortCode", storeNumber);                // Store Number: 4326865
        requestBody.put("Password", password);
        requestBody.put("Timestamp", timestamp);
        requestBody.put("TransactionType", "CustomerBuyGoodsOnline");       // CRITICAL FOR BUY GOODS
        requestBody.put("Amount", amount);
        requestBody.put("PartyA", formattedPhone);
        requestBody.put("PartyB", tillNumber);                             // Till Number: 5606927
        requestBody.put("PhoneNumber", formattedPhone);
        requestBody.put("CallBackURL", mpesaConfig.getCallbackUrl());
        requestBody.put("AccountReference", accountRef != null ? accountRef : "IBS_WIFI");
        requestBody.put("TransactionDesc", transactionDesc != null ? transactionDesc : "Payment");

        log.info("Firing M-Pesa STK Push → Store: {}, Till: {}, Phone: {}, AccountRef: {}, Desc: {}",
                storeNumber, tillNumber, formattedPhone, accountRef, transactionDesc);

        try {
            StkPushResponseDto response = webClientBuilder.build()
                    .post()
                    .uri(mpesaConfig.getStkPushUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .bodyValue(requestBody)
                    .retrieve()
                    .bodyToMono(StkPushResponseDto.class)
                    .block();

            log.info("STK Push Response: {}", response);
            return response;

        } catch (WebClientResponseException e) {
            log.error("STK Push failed - Status: {} Body: {}",
                    e.getStatusCode(),
                    e.getResponseBodyAsString());
            throw new RuntimeException("STK Push failed: " + e.getResponseBodyAsString());
        }
    }

    /** Queries the final state of an accepted STK request when a webhook was not delivered. */
    public StkPushQueryResponseDto queryStkPush(String checkoutRequestId) {
        if (checkoutRequestId == null || checkoutRequestId.isBlank()) {
            throw new IllegalArgumentException("CheckoutRequestID is required for an STK query");
        }

        String token = getAccessToken();
        String timestamp = ZonedDateTime.now(ZoneId.of("Africa/Nairobi"))
                .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String password = Base64.getEncoder().encodeToString(
                (mpesaConfig.getShortcode() + mpesaConfig.getPasskey() + timestamp)
                        .getBytes(StandardCharsets.UTF_8));
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("BusinessShortCode", mpesaConfig.getShortcode());
        requestBody.put("Password", password);
        requestBody.put("Timestamp", timestamp);
        requestBody.put("CheckoutRequestID", checkoutRequestId);
        String queryUrl = mpesaConfig.getStkQueryUrl();
        if (queryUrl == null || queryUrl.isBlank()) {
            queryUrl = mpesaConfig.getStkPushUrl().replace("stkpush/v1/processrequest", "stkpushquery/v1/query");
        }

        try {
            StkPushQueryResponseDto response = webClientBuilder.build()
                    .post()
                    .uri(queryUrl)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .bodyValue(requestBody)
                    .retrieve()
                    .bodyToMono(StkPushQueryResponseDto.class)
                    .block();
            if (response == null) {
                throw new RuntimeException("Empty STK query response");
            }
            return response;
        } catch (WebClientResponseException e) {
            log.error("STK query failed for {} - Status: {} Body: {}", checkoutRequestId,
                    e.getStatusCode(), e.getResponseBodyAsString());
            throw new RuntimeException("M-Pesa STK query failed: " + e.getResponseBodyAsString(), e);
        }
    }

    private String formatPhoneNumber(String phone) {
        if (phone == null) return "";
        String clean = phone.trim();
        if (clean.startsWith("0")) return "254" + clean.substring(1);
        if (clean.startsWith("+254")) return clean.substring(1);
        return clean;
    }
}
