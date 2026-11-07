package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.paymentintegration.repository.TriggerPaymentRepository;
import com.ikonex.ibs_api.paymentintegration.entity.TriggerPayment;
import com.ikonex.ibs_api.customer.repository.PppoePaymentRepository;
import com.ikonex.ibs_api.common.exception.ApiException;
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
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class MpesaService {

    private final MpesaConfig mpesaConfig;
    private final WebClient.Builder webClientBuilder;
    private final PaymentAccountRepository paymentAccountRepository;
    private final EncryptionUtil encryptionUtil;
    private final CompanyMpesaCredentialsResolver companyMpesaCredentialsResolver;
    private final TriggerPaymentRepository triggerPaymentRepository;
    private final PppoePaymentRepository pppoePaymentRepository;

    record MpesaCredentials(PaymentAccountType accountType, String shortCode, String partyB,
                            String consumerKey, String consumerSecret, String passkey) {}

    // Token cache: keyed by consumerKey, 55-min TTL (5 min buffer before 60-min expiry)
    private record CachedToken(String token, Instant expiresAt) {}
    private final Map<String, CachedToken> tokenCache = new ConcurrentHashMap<>();

    public String getAccessTokenForCompany(String companyCode) {
        MpesaCredentials credentials = resolvePaymentCredentials(companyCode);
        return getAccessToken(credentials);
    }

    public String getAccessTokenForTransaction(String checkoutRequestId, String receiptNo) {
        // 1. Try TriggerPayment (hotspot)
        String companyCode = triggerPaymentRepository
                .findByTransactionIdentifiers(checkoutRequestId, receiptNo)
                .map(TriggerPayment::getCompanyId)
                .orElse(null);

        // 2. Fallback to PppoePayment
        if (companyCode == null) {
            companyCode = pppoePaymentRepository
                    .findByTransactionIdentifiers(checkoutRequestId, receiptNo)
                    .map(p -> p.getAccount().getCompanyId())
                    .orElse(null);
        }

        if (companyCode == null || companyCode.isBlank()) {
            throw new ApiException("Cannot resolve company for transaction: " + checkoutRequestId, HttpStatus.BAD_REQUEST);
        }
        return getAccessTokenForCompany(companyCode);
    }

    private String getAccessToken(MpesaCredentials credentials) {
        requireCredentialValue(credentials.consumerKey(), "consumer key");
        requireCredentialValue(credentials.consumerSecret(), "consumer secret");

        String cacheKey = credentials.consumerKey();
        CachedToken cached = tokenCache.get(cacheKey);

        // Reuse token if valid for at least another 5 minutes (300 seconds)
        if (cached != null && cached.expiresAt().isAfter(Instant.now().plusSeconds(300))) {
            return cached.token();
        }

        // Call Safaricom OAuth endpoint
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
                    // Bounded: a hung OAuth call happens before any prompt is sent, and must not
                    // stall request threads or the (single-threaded) scheduler.
                    .block(java.time.Duration.ofSeconds(stkPushTimeoutSeconds > 0 ? stkPushTimeoutSeconds : 30));

            if (response == null || !response.containsKey("access_token")) {
                throw new RuntimeException("Failed to get M-Pesa access token - empty response");
            }

            log.info("Access token retrieved successfully");
            String freshToken = response.get("access_token").toString();
            tokenCache.put(cacheKey, new CachedToken(freshToken, Instant.now().plusSeconds(3500)));
            return freshToken;

        } catch (WebClientResponseException e) {
            log.error("Auth failed - Status: {} Body: {}", e.getStatusCode(), e.getResponseBodyAsString());
            throw new RuntimeException("M-Pesa auth failed: " + e.getResponseBodyAsString());
        }
    }

    /**
     * Whether Safaricom issues a token for this key and secret, asked fresh (no cache). Used
     * before saving replaced credentials: on 7 Nov 2026 a browser's saved login password was
     * filled into a payment account's consumer key field and saved, and that company's
     * prompts failed until it was noticed.
     *
     * @return null when accepted, otherwise why not
     */
    public String credentialsRefusal(String consumerKey, String consumerSecret) {
        if (consumerKey == null || consumerKey.isBlank() || consumerSecret == null || consumerSecret.isBlank()) {
            return "The consumer key and secret are both required.";
        }
        String encoded = Base64.getEncoder().encodeToString(
                (consumerKey.trim() + ":" + consumerSecret.trim()).getBytes(StandardCharsets.UTF_8));
        try {
            Map response = webClientBuilder.build()
                    .get()
                    .uri(mpesaConfig.getAuthUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Basic " + encoded)
                    .retrieve()
                    .bodyToMono(Map.class)
                    .block(java.time.Duration.ofSeconds(15));
            return response != null && response.containsKey("access_token") ? null
                    : "Safaricom gave no access token for this consumer key and secret.";
        } catch (WebClientResponseException e) {
            return "Safaricom refused this consumer key and secret (HTTP " + e.getStatusCode().value() + ").";
        } catch (RuntimeException e) {
            return "Safaricom could not be reached to check the consumer key and secret: " + e.getMessage();
        }
    }

    public record AccessTokenProbe(boolean ok, String message, long latencyMs) {}

    public AccessTokenProbe probeAccessToken(String companyCode) {
        long start = System.currentTimeMillis();
        try {
            MpesaCredentials credentials = resolvePaymentCredentials(companyCode);
            String token = getAccessToken(credentials);
            long latency = System.currentTimeMillis() - start;
            return new AccessTokenProbe(true, "Access token retrieved successfully", latency);
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            return new AccessTokenProbe(false, e.getMessage(), latency);
        }
    }

    public StkPushResponseDto initiateStkPush(String phoneNumber, String amount, String accountRef, String transactionDesc) {
        return initiateStkPush(phoneNumber, amount, accountRef, transactionDesc, null);
    }

    /**
     * Legacy callers (hotspot, PPPoE) treat any exception as "not sent" and mark the
     * payment failed, so they keep the original unbounded wait: a timeout there would
     * turn "prompt maybe on the phone" into a wrongly FAILED payment. Only the TV flow,
     * which handles an unknown outcome, uses the bounded {@link #sendStkPush}.
     */
    public StkPushResponseDto initiateStkPush(String phoneNumber, String amount, String accountRef, String transactionDesc, String companyCode) {
        return send(prepareStkPush(phoneNumber, amount, accountRef, transactionDesc, companyCode), null);
    }

    /** A fully built STK request: credentials resolved, OAuth token obtained. Nothing sent yet. */
    public record PreparedStkPush(Map<String, Object> body, String token, String accountRef) {
    }

    /**
     * Thrown when Daraja answered the STK push with an HTTP error. A 4xx means Daraja
     * refused the request (no prompt reached the phone); a 5xx is ambiguous. The
     * message is the same one callers saw before this type existed.
     */
    public static class StkPushHttpException extends RuntimeException {
        private final int statusCode;

        public StkPushHttpException(int statusCode, String message, Throwable cause) {
            super(message, cause);
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }

        public boolean isDefinitiveRejection() {
            return statusCode >= 400 && statusCode < 500;
        }
    }

    @org.springframework.beans.factory.annotation.Value("${mpesa.stk-push.timeout-seconds:30}")
    private long stkPushTimeoutSeconds = 30;

    /**
     * Everything that happens before the request leaves this server. A failure here
     * is proof that no STK prompt was sent.
     */
    public PreparedStkPush prepareStkPush(String phoneNumber, String amount, String accountRef, String transactionDesc, String companyCode) {
        // Resolve the account before OAuth: each company must authenticate with its
        // own Daraja consumer key and secret.
        return prepare(resolvePaymentCredentials(companyCode), phoneNumber, amount, accountRef, transactionDesc,
                mpesaConfig.getCallbackUrl());
    }

    /**
     * An STK request to one SPECIFIC payment account, answered on {@code callbackUrl}. For money
     * that is not a company's own sale: the system fee is paid into the platform's receiving
     * account, whichever company's paybill or till that is, and answered on its own callback
     * address so it never enters a company's sales.
     */
    public PreparedStkPush prepareStkPushForAccount(PaymentAccount account, String phoneNumber, String amount,
                                                    String accountRef, String transactionDesc, String callbackUrl) {
        if (callbackUrl == null || callbackUrl.isBlank()) {
            throw new IllegalStateException("Missing M-Pesa callback address");
        }
        return prepare(credentialsFor(account), phoneNumber, amount, accountRef, transactionDesc, callbackUrl);
    }

    private PreparedStkPush prepare(MpesaCredentials credentials, String phoneNumber, String amount, String accountRef,
                                    String transactionDesc, String callbackUrl) {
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
        requestBody.put("CallBackURL", callbackUrl);
        requestBody.put("AccountReference", accountRef != null ? accountRef : "IBS_WIFI");
        requestBody.put("TransactionDesc", transactionDesc != null ? transactionDesc : "Payment");

        log.info("Prepared M-Pesa STK Push → type: {}, store: {}, PartyB: {}, phone: {}, accountRef: {}, desc: {}",
                credentials.accountType(), credentials.shortCode(), credentials.partyB(), formattedPhone, accountRef, transactionDesc);
        return new PreparedStkPush(requestBody, token, accountRef);
    }

    /**
     * Sends a prepared STK push, bounded by {@code mpesa.stk-push.timeout-seconds}
     * (default 30). A timeout or transport error is ambiguous: the prompt may have
     * reached the phone.
     */
    public StkPushResponseDto sendStkPush(PreparedStkPush prepared) {
        return send(prepared, java.time.Duration.ofSeconds(stkPushTimeoutSeconds > 0 ? stkPushTimeoutSeconds : 30));
    }

    /** @param timeout null waits without bound (legacy behaviour) */
    private StkPushResponseDto send(PreparedStkPush prepared, java.time.Duration timeout) {
        try {
            reactor.core.publisher.Mono<StkPushResponseDto> call = webClientBuilder.build()
                    .post()
                    .uri(mpesaConfig.getStkPushUrl())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + prepared.token())
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                    .bodyValue(prepared.body())
                    .retrieve()
                    .bodyToMono(StkPushResponseDto.class);
            StkPushResponseDto response = timeout == null ? call.block() : call.block(timeout);

            log.info("STK Push Response: {}", response);
            return response;

        } catch (WebClientResponseException e) {
            log.error("STK Push failed - Status: {} Body: {}",
                    e.getStatusCode(),
                    e.getResponseBodyAsString());
            throw new StkPushHttpException(e.getStatusCode().value(), "STK Push failed: " + e.getResponseBodyAsString(), e);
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

        return query(resolvePaymentCredentials(companyCode), checkoutRequestId);
    }

    /** The final state of an STK request that was sent to one specific payment account. */
    public StkPushQueryResponseDto queryStkPushForAccount(PaymentAccount account, String checkoutRequestId) {
        if (checkoutRequestId == null || checkoutRequestId.isBlank()) {
            throw new IllegalArgumentException("CheckoutRequestID is required for an STK query");
        }
        return query(credentialsFor(account), checkoutRequestId);
    }

    private StkPushQueryResponseDto query(MpesaCredentials credentials, String checkoutRequestId) {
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
                    // Bounded: a query moves no money, and callers (reconciliation, orphan matcher)
                    // run on the scheduler thread.
                    .block(java.time.Duration.ofSeconds(stkPushTimeoutSeconds > 0 ? stkPushTimeoutSeconds : 30));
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
        if (companyCode == null || companyCode.isBlank()) {
            // R-09/R-04: STK flows always carry company context (pushed at
            // initiation). Charging a default/legacy merchant without knowing the
            // tenant would be cross-tenant — fail closed instead.
            throw new ApiException("No company context for M-Pesa credentials resolution",
                    HttpStatus.BAD_GATEWAY);
        }

        // 1. DB-first: runtime multi-tenant payment_accounts (AES-decrypted).
        PaymentAccount account = paymentAccountRepository
                .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                        companyCode, PaymentAccountType.PAYBILL)
                .or(() -> paymentAccountRepository
                        .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(
                                companyCode, PaymentAccountType.TILL))
                .orElse(null);
        if (account != null) {
            return credentialsFor(account);
        }

        // 2. Company-specific environment fallback (MPESA_<COMPANY>_*), a migration
        //    aid behind mpesa.legacy-env-fallback.enabled; every use is counted.
        Optional<CompanyMpesaCredentialsResolver.EnvMpesaCredentials> envCreds =
                companyMpesaCredentialsResolver.isLegacyEnvFallbackEnabled()
                        ? companyMpesaCredentialsResolver.forCompany(companyCode)
                        : Optional.empty();
        if (envCreds.isPresent()) {
            CompanyMpesaCredentialsResolver.EnvMpesaCredentials c = envCreds.get();
            companyMpesaCredentialsResolver.recordLegacyEnvFallbackUse(companyCode);
            return new MpesaCredentials(PaymentAccountType.PAYBILL, c.shortCode(), c.shortCode(),
                    c.consumerKey(), c.consumerSecret(), c.passkey());
        }

        // 3. Fail closed (R-09): never charge through a default company or legacy
        //    global credentials — that would post money into the wrong tenant.
        throw new ApiException("No payment account or env credentials for company " + companyCode,
                HttpStatus.BAD_GATEWAY);
    }

    /**
     * Raw consumer credentials for one SPECIFIC payment account. Package-private so
     * DarajaPullRegistrationService can authenticate a register call for the exact
     * shortcode it is registering, instead of "whatever the default account happens to
     * be" as {@link #resolvePaymentCredentials} would return. Never env-fallbacks: a
     * registration sent with another tenant's key would register the wrong shortcode.
     */
    MpesaCredentials credentialsForAccount(PaymentAccount account) {
        return credentialsFor(account);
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
