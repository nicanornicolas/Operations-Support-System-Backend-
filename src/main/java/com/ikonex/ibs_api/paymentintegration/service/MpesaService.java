package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushRequestDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class MpesaService {

    private final MpesaConfig mpesaConfig;
    private final WebClient.Builder webClientBuilder;

    // ── Step 1: Get OAuth Token ───────────────────────────────────────────────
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

    // ── Step 2: Initiate STK Push ─────────────────────────────────────────────
    public StkPushResponseDto initiateStkPush(String phoneNumber, String amount, String accountRef) {

        String token = getAccessToken();
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String password = generatePassword(timestamp);
        String formattedPhone = formatPhoneNumber(phoneNumber);

        StkPushRequestDto stkRequest = StkPushRequestDto.builder()
                .businessShortCode(mpesaConfig.getShortcode())
                .password(password)
                .timestamp(timestamp)
                .transactionType("CustomerPayBillOnline")
                .amount(amount)
                .partyA(formattedPhone)
                .partyB(mpesaConfig.getShortcode())
                .phoneNumber(formattedPhone)
                .callBackURL(mpesaConfig.getCallbackUrl())
                .accountReference(accountRef)
                .transactionDesc("Payment for: " + accountRef)
                .build();

        log.info("STK Push Request → ShortCode: {} Phone: {} Amount: {} Timestamp: {}",
                mpesaConfig.getShortcode(), formattedPhone, amount, timestamp);
        log.info("STK Push URL: {}", mpesaConfig.getStkPushUrl());

        try {
            StkPushResponseDto response = webClientBuilder.build()
                    .post()
                    .uri(mpesaConfig.getStkPushUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(stkRequest)
                    .retrieve()
                    .bodyToMono(StkPushResponseDto.class)
                    .block();

            log.info("STK Push Response: {}", response);
            return response;

        } catch (WebClientResponseException e) {
            // ── This logs the FULL Safaricom error message ────────────────────
            log.error("STK Push failed - Status: {} Body: {}",
                    e.getStatusCode(),
                    e.getResponseBodyAsString());
            throw new RuntimeException("STK Push failed: " + e.getResponseBodyAsString());
        }
    }

    // ── Generate password ─────────────────────────────────────────────────────
    private String generatePassword(String timestamp) {
        String raw = mpesaConfig.getShortcode() + mpesaConfig.getPasskey() + timestamp;
        return Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    // ── Format phone to 2547XXXXXXXX ─────────────────────────────────────────
    private String formatPhoneNumber(String phone) {
        phone = phone.trim();
        if (phone.startsWith("+")) phone = phone.substring(1);
        if (phone.startsWith("0"))  phone = "254" + phone.substring(1);
        if (!phone.startsWith("254")) phone = "254" + phone;
        return phone;
    }
}