package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushResponseDto;
import com.ikonex.ibs_api.paymentintegration.dto.StkPushQueryResponseDto;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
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
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class MpesaService {

    private final MpesaConfig mpesaConfig;
    private final WebClient.Builder webClientBuilder;
    private final PaymentAccountRepository paymentAccountRepository;
    private final EncryptionUtil encryptionUtil;

    @Value("${mpesa.default-company-code:}")
    private String defaultCompanyCode;

    private record MpesaCredentials(String shortCode, String tillNumber, String consumerKey, String consumerSecret, String passkey) {}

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
        return initiateStkPush(phoneNumber, amount, accountRef, transactionDesc, null);
    }

    public StkPushResponseDto initiateStkPush(String phoneNumber, String amount, String accountRef, String transactionDesc, String companyCode) {
        String token = getAccessToken();

        // 1. Force Nairobi TimeZone for Timestamp (UTC+3)
        String timestamp = ZonedDateTime.now(ZoneId.of("Africa/Nairobi"))
                .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));

        // 2. Resolve credentials
        MpesaCredentials credentials = resolvePaymentCredentials(companyCode);

        String rawPassword = credentials.shortCode() + credentials.passkey() + timestamp;
        String password = Base64.getEncoder().encodeToString(rawPassword.getBytes(StandardCharsets.UTF_8));

        // 3. Format Phone Number (254XXXXXXXXX)
        String formattedPhone = formatPhoneNumber(phoneNumber);

        // 4. Construct Safaricom Buy Goods Payload
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("BusinessShortCode", credentials.shortCode());
        requestBody.put("Password", password);
        requestBody.put("Timestamp", timestamp);
        requestBody.put("TransactionType", "CustomerBuyGoodsOnline");
        requestBody.put("Amount", amount);
        requestBody.put("PartyA", formattedPhone);
        requestBody.put("PartyB", credentials.tillNumber());
        requestBody.put("PhoneNumber", formattedPhone);
        requestBody.put("CallBackURL", mpesaConfig.getCallbackUrl());
        requestBody.put("AccountReference", accountRef != null ? accountRef : "IBS_WIFI");
        requestBody.put("TransactionDesc", transactionDesc != null ? transactionDesc : "Payment");

        log.info("Firing M-Pesa STK Push → Store: {}, Till: {}, Phone: {}, AccountRef: {}, Desc: {}",
                credentials.shortCode(), credentials.tillNumber(), formattedPhone, accountRef, transactionDesc);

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
        return queryStkPush(checkoutRequestId, null);
    }

    public StkPushQueryResponseDto queryStkPush(String checkoutRequestId, String companyCode) {
        if (checkoutRequestId == null || checkoutRequestId.isBlank()) {
            throw new IllegalArgumentException("CheckoutRequestID is required for an STK query");
        }

        String token = getAccessToken();
        String timestamp = ZonedDateTime.now(ZoneId.of("Africa/Nairobi"))
                .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));

        MpesaCredentials credentials = resolvePaymentCredentials(companyCode);
        String password = Base64.getEncoder().encodeToString(
                (credentials.shortCode() + credentials.passkey() + timestamp)
                        .getBytes(StandardCharsets.UTF_8));
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("BusinessShortCode", credentials.shortCode());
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

    private MpesaCredentials resolvePaymentCredentials(String companyCode) {
        String effectiveCompanyCode = (companyCode != null && !companyCode.isBlank())
                ? companyCode
                : defaultCompanyCode;

        if (effectiveCompanyCode != null && !effectiveCompanyCode.isBlank()) {
            Optional<PaymentAccount> accountOpt = paymentAccountRepository
                    .findByCompanyCodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(effectiveCompanyCode, "PAYBILL");
            if (accountOpt.isPresent()) {
                PaymentAccount account = accountOpt.get();
                return new MpesaCredentials(
                        account.getShortCode(),
                        account.getShortCode(),
                        encryptionUtil.decrypt(account.getEncryptedConsumerKey()),
                        encryptionUtil.decrypt(account.getEncryptedConsumerSecret()),
                        encryptionUtil.decrypt(account.getEncryptedPasskey())
                );
            }
        }

        if (mpesaConfig.getShortcode() != null) {
            log.warn("Using static MpesaConfig fallback for company: {}", effectiveCompanyCode);
            return new MpesaCredentials(
                    mpesaConfig.getShortcode(),
                    mpesaConfig.getTillNumber(),
                    mpesaConfig.getConsumerKey(),
                    mpesaConfig.getConsumerSecret(),
                    mpesaConfig.getPasskey()
            );
        }
        throw new IllegalStateException("No M-Pesa credentials found for company: " + effectiveCompanyCode);
    }

    private String formatPhoneNumber(String phone) {
        if (phone == null) return "";
        String clean = phone.trim();
        if (clean.startsWith("0")) return "254" + clean.substring(1);
        if (clean.startsWith("+254")) return clean.substring(1);
        return clean;
    }
}
