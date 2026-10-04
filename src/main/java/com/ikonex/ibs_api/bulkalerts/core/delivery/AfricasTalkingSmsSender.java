package com.ikonex.ibs_api.bulkalerts.core.delivery;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.bulkalerts.core.config.BulkAlertProperties;
import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Africa's Talking bulk SMS. Username "sandbox" uses the sandbox endpoint.
 * Status codes (per recipient): 100-102 accepted; 403/406 invalid or blacklisted
 * number and 401/402/405 account problems are permanent; 500/501 and network
 * errors are retried.
 */
@Slf4j
@Component
public class AfricasTalkingSmsSender implements ChannelSender {

    private static final Set<Integer> ACCEPTED = Set.of(100, 101, 102);
    private static final Set<Integer> RETRYABLE = Set.of(500, 501, 502, 503);
    private static final Pattern AMOUNT = Pattern.compile("(\\d+(?:\\.\\d+)?)");

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final BulkAlertProperties.Sms config;

    public AfricasTalkingSmsSender(BulkAlertProperties properties, ObjectMapper objectMapper) {
        this.config = properties.getSms();
        this.objectMapper = objectMapper;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(config.getConnectTimeoutMs());
        factory.setReadTimeout(config.getReadTimeoutMs());
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public AlertChannel channel() {
        return AlertChannel.SMS;
    }

    @Override
    public String provider() {
        return "AFRICASTALKING";
    }

    @Override
    public SendResult send(OutboundMessage message, BulkAlertSetup setup, SetupSecrets secrets) {
        if (setup.getSmsUsername() == null || secrets.smsApiKey() == null) {
            return SendResult.permanentFailure("SMS setup is incomplete (username or API key missing).", null);
        }
        boolean sandbox = "sandbox".equalsIgnoreCase(setup.getSmsUsername());
        String url = sandbox ? config.getAfricasTalkingSandboxUrl() : config.getAfricasTalkingUrl();

        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("username", setup.getSmsUsername());
        form.add("to", "+" + message.recipient());
        form.add("message", message.body());
        if (setup.getSmsSenderId() != null && !setup.getSmsSenderId().isBlank()) {
            form.add("from", setup.getSmsSenderId());
        }

        Reply reply;
        try {
            reply = restClient.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("apiKey", secrets.smsApiKey())
                    .body(form)
                    .exchange((request, response) -> new Reply(response.getStatusCode().value(), readBody(response)), true);
        } catch (ResourceAccessException e) {
            return SendResult.retry("Could not reach Africa's Talking: " + e.getMessage(), null);
        } catch (RestClientException e) {
            return SendResult.retry("Africa's Talking request failed: " + e.getMessage(), null);
        }
        if (reply == null) {
            return SendResult.retry("No response from Africa's Talking.", null);
        }
        log.debug("[BulkAlerts] Africa's Talking replied HTTP {}: {}", reply.httpStatus(), truncate(reply.body()));
        return interpret(reply.httpStatus(), reply.body());
    }

    /** HTTP status plus raw body, so errors are reported even when the body is empty. */
    private record Reply(int httpStatus, String body) {
    }

    private static String readBody(org.springframework.http.client.ClientHttpResponse response) {
        try (var in = response.getBody()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";   // HttpURLConnection has no stream for some error replies
        }
    }

    private SendResult interpret(int httpStatus, String body) {
        boolean empty = body == null || body.isBlank();

        // Account / access problems: retrying will not help.
        if (httpStatus == 401 || httpStatus == 403) {
            String hint = httpStatus == 401
                    ? "check the username and API key (the key must belong to that username, and sandbox keys only work with username 'sandbox')"
                    : "the account refused this request; if IP whitelisting is on in Africa's Talking, add this server's public IP";
            return SendResult.permanentFailure("Africa's Talking HTTP " + httpStatus + ": " + hint + ".",
                    empty ? null : truncate(body));
        }
        if (empty) {
            return httpStatus >= 500 || httpStatus == 429
                    ? SendResult.retry("Africa's Talking HTTP " + httpStatus + " with an empty reply.", null)
                    : SendResult.permanentFailure("Africa's Talking HTTP " + httpStatus + " with an empty reply.", null);
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(body);
        } catch (Exception e) {
            // Non-JSON replies are how AT reports bad credentials ("The supplied authentication is invalid").
            String lower = body.toLowerCase();
            if (lower.contains("authentication") || lower.contains("invalid") || lower.contains("unauthori")) {
                return SendResult.permanentFailure("Africa's Talking rejected the credentials. Check the username and API key.", truncate(body));
            }
            String error = "Unexpected response from Africa's Talking (HTTP " + httpStatus + "): " + truncate(body, 200);
            return httpStatus >= 500 ? SendResult.retry(error, truncate(body)) : SendResult.permanentFailure(error, truncate(body));
        }

        JsonNode recipient = root.path("SMSMessageData").path("Recipients").path(0);
        if (recipient.isMissingNode()) {
            String note = root.path("SMSMessageData").path("Message").asText("No recipient accepted");
            return SendResult.permanentFailure("Africa's Talking did not accept the message: " + note, truncate(body));
        }
        int code = recipient.path("statusCode").asInt(-1);
        String status = recipient.path("status").asText("");
        if (ACCEPTED.contains(code)) {
            return SendResult.sent(recipient.path("messageId").asText(null), truncate(body),
                    parseCost(recipient.path("cost").asText(null)));
        }
        String error = "Africa's Talking: " + (status.isBlank() ? "status " + code : status) + describe(code);
        return RETRYABLE.contains(code)
                ? SendResult.retry(error, truncate(body))
                : SendResult.permanentFailure(error, truncate(body));
    }

    private static String describe(int code) {
        return switch (code) {
            case 401 -> " (account on risk hold)";
            case 402 -> " (sender ID not approved for this account)";
            case 403 -> " (invalid phone number)";
            case 405 -> " (insufficient SMS balance)";
            case 406 -> " (recipient has blocked promotional SMS)";
            case 407 -> " (could not route to this network)";
            default -> "";
        };
    }

    private static BigDecimal parseCost(String cost) {
        if (cost == null) {
            return null;
        }
        Matcher m = AMOUNT.matcher(cost);
        return m.find() ? new BigDecimal(m.group(1)) : null;
    }

    private static String truncate(String value) {
        return truncate(value, 2000);
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
