package com.ikonex.ibs_api.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import com.ikonex.ibs_api.notification.repository.NotificationProviderRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Set;

/**
 * Sends one SMS through Africa's Talking.
 * <p>
 * Credentials come from the environment (AFRICASTALKING_USERNAME, AFRICASTALKING_API_KEY,
 * AFRICASTALKING_SENDER_ID). When those are not set, the active SMS row in
 * notification_providers is used instead, as before.
 * <p>
 * Africa's Talking answers HTTP 201 even when it refuses a message: the real outcome is the
 * recipient's statusCode in the body (100/101/102 = taken; 405 = no balance; 402 = sender
 * name not approved; 403 = bad number ...). This class reads that code. It never logs the
 * API key or the message text.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AfricaTalkingSmsSenderService implements SmsSenderService {

    private static final String LIVE_URL = "https://api.africastalking.com/version1/messaging";
    private static final String SANDBOX_URL = "https://api.sandbox.africastalking.com/version1/messaging";

    /** 100 Processed, 101 Sent, 102 Queued. */
    private static final Set<Integer> ACCEPTED = Set.of(100, 101, 102);
    /** 405 InsufficientBalance, 407 CouldNotRoute, 500 InternalServerError, 501 GatewayError. */
    private static final Set<Integer> RETRYABLE = Set.of(405, 407, 500, 501);

    private final NotificationProviderRepository repository;
    private final EncryptionUtil encryptionUtil;
    /**
     * Own client with time limits: the shared one waits for ever, and one hung call
     * would hold up every company's queue behind it.
     */
    private final RestTemplate restTemplate = timeLimitedClient();
    private final ObjectMapper objectMapper;

    @Value("${sms.africastalking.username:${AFRICASTALKING_USERNAME:}}")
    private String envUsername;

    @Value("${sms.africastalking.api-key:${AFRICASTALKING_API_KEY:}}")
    private String envApiKey;

    @Value("${sms.africastalking.sender-id:${AFRICASTALKING_SENDER_ID:}}")
    private String envSenderId;

    record Credentials(String username, String apiKey, String senderId) {
    }

    @Override
    public SmsSendResult sendSms(String phoneNumber, String message) {
        if (phoneNumber == null || phoneNumber.isBlank() || message == null || message.isBlank()) {
            return SmsSendResult.rejected("InvalidRequest", "Phone number and message are required");
        }
        Credentials credentials;
        try {
            credentials = resolveCredentials();
        } catch (RuntimeException ex) {
            // Missing or undecryptable credentials: an operator must fix it, then the queue retries.
            return SmsSendResult.retryable("NotConfigured", ex.getMessage());
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        headers.set("apiKey", credentials.apiKey());

        MultiValueMap<String, String> body = new LinkedMultiValueMap<>();
        body.add("username", credentials.username());
        body.add("to", phoneNumber);
        body.add("message", message);
        if (credentials.senderId() != null && !credentials.senderId().isBlank()) {
            body.add("from", credentials.senderId());
        }

        String url = "sandbox".equalsIgnoreCase(credentials.username()) ? SANDBOX_URL : LIVE_URL;
        try {
            ResponseEntity<String> response = restTemplate.postForEntity(url, new HttpEntity<>(body, headers), String.class);
            SmsSendResult result = parse(response.getBody());
            log.info("[SMS] Africa's Talking to={} accepted={} status={} messageId={} cost={}",
                    maskPhone(phoneNumber), result.accepted(), result.providerStatus(), result.messageId(), result.cost());
            return result;
        } catch (HttpStatusCodeException ex) {
            // 401 = wrong username or API key: nothing will work until an operator fixes it.
            int code = ex.getStatusCode().value();
            log.warn("[SMS] Africa's Talking HTTP {} for to={}", code, maskPhone(phoneNumber));
            return code >= 500
                    ? SmsSendResult.retryable("Http" + code, "Provider error (HTTP " + code + ")")
                    : SmsSendResult.retryable("Http" + code, "Provider refused the request (HTTP " + code
                            + "). Check the Africa's Talking username and API key.");
        } catch (RuntimeException ex) {
            log.warn("[SMS] Africa's Talking call failed for to={}: {}", maskPhone(phoneNumber), ex.getMessage());
            if (neverLeft(ex)) {
                return SmsSendResult.retryable("Unreachable", "Could not reach the SMS provider");
            }
            // The request went out and the answer never came back: the customer may already have
            // the message. Sending again risks a duplicate (and a second charge), so it is not retried.
            return SmsSendResult.rejected("OutcomeUnknown",
                    "No answer from the SMS provider; the message may or may not have been delivered. Not resent.");
        }
    }

    private static RestTemplate timeLimitedClient() {
        org.springframework.http.client.SimpleClientHttpRequestFactory factory =
                new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(15_000);
        return new RestTemplate(factory);
    }

    /** True when the connection was never made, so the provider cannot have received the message. */
    private static boolean neverLeft(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof java.net.ConnectException || t instanceof java.net.UnknownHostException
                    || t instanceof java.net.NoRouteToHostException
                    || t instanceof java.net.http.HttpConnectTimeoutException) {
                return true;
            }
            if (t instanceof java.net.SocketTimeoutException && t.getMessage() != null
                    && t.getMessage().toLowerCase().contains("connect")) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    /** Reads {@code SMSMessageData.Recipients[0]}; with no recipient the provider's Message says why. */
    SmsSendResult parse(String responseBody) {
        try {
            JsonNode data = objectMapper.readTree(responseBody == null ? "" : responseBody).path("SMSMessageData");
            JsonNode recipient = data.path("Recipients").path(0);
            if (recipient.isMissingNode()) {
                String reason = data.path("Message").asText("No recipient in the provider's answer");
                // e.g. "InvalidSenderId", "InsufficientBalance" arrive here on some accounts
                boolean retry = reason.toLowerCase().contains("balance");
                return retry ? SmsSendResult.retryable(truncate(reason, 60), reason)
                        : SmsSendResult.rejected(truncate(reason, 60), reason);
            }
            int code = recipient.path("statusCode").asInt(-1);
            String status = recipient.path("status").asText("Unknown");
            if (ACCEPTED.contains(code)) {
                return SmsSendResult.accepted(status, recipient.path("messageId").asText(null),
                        recipient.path("cost").asText(null));
            }
            String reason = status + " (code " + code + ")";
            return RETRYABLE.contains(code) ? SmsSendResult.retryable(status, reason)
                    : SmsSendResult.rejected(status, reason);
        } catch (Exception ex) {
            // The provider answered but not in a form we understand; it may well have sent the message.
            return SmsSendResult.rejected("UnreadableAnswer",
                    "Could not read the SMS provider's answer; the message may or may not have been delivered. Not resent.");
        }
    }

    private Credentials resolveCredentials() {
        if (envUsername != null && !envUsername.isBlank() && envApiKey != null && !envApiKey.isBlank()) {
            return new Credentials(envUsername.trim(), envApiKey.trim(), envSenderId == null ? null : envSenderId.trim());
        }
        NotificationProvider provider = repository
                .findFirstByChannelAndProviderNameAndIsActive("SMS", "AFRICASTALKING", true)
                .orElseThrow(() -> new IllegalStateException(
                        "No Africa's Talking credentials: set AFRICASTALKING_USERNAME and AFRICASTALKING_API_KEY"));
        return new Credentials(provider.getApiKey(), encryptionUtil.decrypt(provider.getApiSecret()), provider.getSenderId());
    }

    private static String maskPhone(String phone) {
        return phone.length() <= 6 ? "***" : phone.substring(0, phone.length() - 6) + "***" + phone.substring(phone.length() - 3);
    }

    private static String truncate(String value, int max) {
        return value.length() > max ? value.substring(0, max) : value;
    }
}
