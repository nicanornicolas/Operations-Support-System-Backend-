package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import com.ikonex.ibs_api.paymentintegration.config.CompanyMpesaCredentialsResolver;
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
    private final CompanyMpesaCredentialsResolver companyMpesaCredentialsResolver;

    @Value("${mpesa.default-company-code:}")
    private String defaultCompanyCode;

    record MpesaCredentials(PaymentAccountType accountType, String shortCode, String partyB,
                            String consumerKey, String consumerSecret, String passkey) {}

    public String getAccessToken() {
        return getAccessToken(fallbackCredentials());
    }

    private String getAccessToken(MpesaCredentials credentials) {
        requireCredentialValue(credentials.consumerKey(), "consumer key");
        requireCredentialValue(credentials.consumerSecret(), "consumer secret");
        String basicCredentials = credentials.consumerKey() + ":" + credentials.consumerSecret();
        String encodedCredentials = Base64.getEncoder()
                .encodeToString(basicCredentials.getBytes(StandardCharsets.UTF_8));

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
        // Resolve the account before OAuth: each company must authenticate with its
        // own Daraja consumer key and secret.
        MpesaCredentials credentials = resolvePaymentCredentials(companyCode);
        String token = getAccessToken(credentials);

        // 1. Force Nairobi TimeZone for Timestamp (UTC+3)
        String timestamp = ZonedDateTime.now(ZoneId.of("Africa/Nairobi"))
                .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));

        String rawPassword = credentials.shortCode() + credentials.passkey() + timestamp;
        String password = Base64.getEncoder().encodeToString(rawPassword.getBytes(StandardCharsets.UTF_8));

        // 3. Format Phone Number (254XXXXXXXXX)
        String formattedPhone = formatPhoneNumber(phoneNumber);

        // 4. Construct a request matching the resolved merchant account type.
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("BusinessShortCode", credentials.shortCode());
        requestBody.put("Password", password);
        requestBody.put("Timestamp", timestamp);
        requestBody.put("TransactionType", transactionTypeFor(credentials.accountType()));
        requestBody.put("Amount", amount);
        requestBody.put("PartyA", formattedPhone);
        requestBody.put("PartyB", credentials.partyB());
        requestBody.put("PhoneNumber", formattedPhone);
        requestBody.put("CallBackURL", mpesaConfig.getCallbackUrl());
        requestBody.put("AccountReference", accountRef != null ? accountRef : "IBS_WIFI");
        requestBody.put("TransactionDesc", transactionDesc != null ? transactionDesc : "Payment");

        log.info("Firing M-Pesa STK Push → type: {}, store: {}, PartyB: {}, phone: {}, accountRef: {}, desc: {}",
                credentials.accountType(), credentials.shortCode(), credentials.partyB(), formattedPhone, accountRef, transactionDesc);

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

        MpesaCredentials credentials = resolvePaymentCredentials(companyCode);
        String token = getAccessToken(credentials);
        String timestamp = ZonedDateTime.now(ZoneId.of("Africa/Nairobi"))
                .format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));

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

    MpesaCredentials resolvePaymentCredentials(String companyCode) {
        boolean companyWasSupplied = companyCode != null && !companyCode.isBlank();
        String effectiveCompanyCode = companyWasSupplied ? companyCode : defaultCompanyCode;

        if (effectiveCompanyCode != null && !effectiveCompanyCode.isBlank()) {
            // 1. DB-first: runtime multi-tenant payment_accounts (AES-decrypted).
            PaymentAccount account = paymentAccountRepository
                    .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                            effectiveCompanyCode, PaymentAccountType.PAYBILL)
                    .or(() -> paymentAccountRepository
                            .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                                    effectiveCompanyCode, PaymentAccountType.TILL))
                    .orElse(null);
            if (account != null) {
                return credentialsFor(account);
            }

            // 2. Company-specific environment fallback (MPESA_<COMPANY>_*).
            Optional<CompanyMpesaCredentialsResolver.EnvMpesaCredentials> envCreds =
                    companyMpesaCredentialsResolver.forCompany(effectiveCompanyCode);
            if (envCreds.isPresent()) {
                CompanyMpesaCredentialsResolver.EnvMpesaCredentials c = envCreds.get();
                log.warn("No DB payment account for company {} — using MPESA_* env credentials fallback.",
                        effectiveCompanyCode);
                return new MpesaCredentials(PaymentAccountType.PAYBILL, c.shortCode(), c.shortCode(),
                        c.consumerKey(), c.consumerSecret(), c.passkey());
            }

            if (companyWasSupplied) {
                log.warn("No DB payment account and no env credentials for company {} — falling back to the default company.",
                        effectiveCompanyCode);
            }
        }

        // 3. Default-company env fallback, then legacy YAML.
        if (defaultCompanyCode != null && !defaultCompanyCode.isBlank()) {
            Optional<CompanyMpesaCredentialsResolver.EnvMpesaCredentials> defaultCreds =
                    companyMpesaCredentialsResolver.forCompany(defaultCompanyCode);
            if (defaultCreds.isPresent()) {
                CompanyMpesaCredentialsResolver.EnvMpesaCredentials c = defaultCreds.get();
                log.warn("Using default-company env credentials for company {}", defaultCompanyCode);
                return new MpesaCredentials(PaymentAccountType.PAYBILL, c.shortCode(), c.shortCode(),
                        c.consumerKey(), c.consumerSecret(), c.passkey());
            }
        }

        log.warn("Using legacy YAML M-Pesa fallback because no company context is available.");
        return fallbackCredentials();
    }

    private MpesaCredentials credentialsFor(PaymentAccount account) {
        PaymentAccountType type = account.getAccountType();
        if (type != PaymentAccountType.PAYBILL && type != PaymentAccountType.TILL) {
            throw new IllegalStateException("Payment account " + account.getId()
                    + " has unsupported STK account type: " + type);
        }
        String partyB = type == PaymentAccountType.PAYBILL
                ? account.getShortCode()
                : requireCredentialValue(account.getAccountReference(), "TILL account reference");
        return new MpesaCredentials(type, requireCredentialValue(account.getShortCode(), "short code"), partyB,
                decryptRequired(account.getEncryptedConsumerKey(), "encrypted consumer key"),
                decryptRequired(account.getEncryptedConsumerSecret(), "encrypted consumer secret"),
                decryptRequired(account.getEncryptedPasskey(), "encrypted passkey"));
    }

    private MpesaCredentials fallbackCredentials() {
        PaymentAccountType type = mpesaConfig.getFallbackAccountType();
        if (type != PaymentAccountType.PAYBILL && type != PaymentAccountType.TILL) {
            throw new IllegalStateException("mpesa.fallback-account-type must be PAYBILL or TILL");
        }
        String shortCode = requireCredentialValue(mpesaConfig.getShortcode(), "MPESA_SHORTCODE");
        String partyB = type == PaymentAccountType.PAYBILL
                ? shortCode
                : requireCredentialValue(mpesaConfig.getTillNumber(), "MPESA_TILL_NUMBER");
        return new MpesaCredentials(type, shortCode, partyB,
                requireCredentialValue(mpesaConfig.getConsumerKey(), "MPESA_CONSUMER_KEY"),
                requireCredentialValue(mpesaConfig.getConsumerSecret(), "MPESA_CONSUMER_SECRET"),
                requireCredentialValue(mpesaConfig.getPasskey(), "MPESA_PASSKEY"));
    }

    private String decryptRequired(String encryptedValue, String field) {
        return requireCredentialValue(encryptionUtil.decrypt(requireCredentialValue(encryptedValue, field)), field);
    }

    private String requireCredentialValue(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing M-Pesa " + field);
        }
        return value;
    }

    String transactionTypeFor(PaymentAccountType type) {
        return switch (type) {
            case PAYBILL -> "CustomerPayBillOnline";
            case TILL -> "CustomerBuyGoodsOnline";
            case BANK -> throw new IllegalStateException("BANK accounts cannot initiate STK pushes");
        };
    }

    private String formatPhoneNumber(String phone) {
        if (phone == null) return "";
        String clean = phone.trim();
        if (clean.startsWith("0")) return "254" + clean.substring(1);
        if (clean.startsWith("+254")) return clean.substring(1);
        return clean;
    }
}
