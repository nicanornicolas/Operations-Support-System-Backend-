package com.ikonex.ibs_api.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The one way IBS sends anything: SMS, email, WhatsApp, push, Slack, webhook. All go to NotifyHub
 * (POST /api/v1/notifications). Providers, sender IDs and email accounts are set up per business in
 * NotifyHub; IBS only holds each company's NotifyHub API key.
 *   NOTIFYHUB_BASE_URL      https://notifyhub.ikonexsystem.com
 *   NOTIFYHUB_API_KEY       default key, used by any company without its own key
 *   NOTIFYHUB_COMPANY_KEYS  optional, per company: CMP-001=nh_live_aaa,CMP-002=nh_live_bbb
 * The company is taken from the current TenantContext. Never throws; never logs keys or message text.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class NotifyHubClient {

    public enum Channel { SMS, EMAIL, WHATSAPP, PUSH, SLACK, WEBHOOK }

    public enum Category { TRANSACTIONAL, OTP, MARKETING }

    /** What to send. Only channel, to and body are required. */
    public record Message(Channel channel, String to, String subject, String body, String html,
                          Category category, String from, Map<String, Object> metadata) {

        public static Message sms(String to, String body) {
            return new Message(Channel.SMS, to, null, body, null, Category.TRANSACTIONAL, null, null);
        }

        public static Message email(String to, String subject, String text, String html) {
            return new Message(Channel.EMAIL, to, subject, text, html, Category.TRANSACTIONAL, null, null);
        }

        public static Message whatsapp(String to, String body) {
            return new Message(Channel.WHATSAPP, to, null, body, null, Category.TRANSACTIONAL, null, null);
        }

        public Message withCategory(Category value) {
            return new Message(channel, to, subject, body, html, value, from, metadata);
        }

        /** Ask NotifyHub to send as this sender (SMS sender ID or email "from"); null keeps its default. */
        public Message withFrom(String value) {
            return new Message(channel, to, subject, body, html, category, value, metadata);
        }

        public Message withMetadata(Map<String, Object> value) {
            return new Message(channel, to, subject, body, html, category, from, value);
        }
    }

    /** accepted = NotifyHub took it; retryable = try again later; otherwise permanently refused. */
    public record Result(boolean accepted, boolean retryable, String status, String id, String error) {
        static Result ok(String status, String id) { return new Result(true, false, status, id, null); }
        static Result retry(String status, String error) { return new Result(false, true, status, null, error); }
        static Result refused(String status, String error) { return new Result(false, false, status, null, error); }
    }

    private final TenantRegistry tenantRegistry;
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate = timeLimitedClient();

    @Value("${notifyhub.base-url:${NOTIFYHUB_BASE_URL:https://notifyhub.ikonexsystem.com}}")
    private String baseUrl;

    @Value("${notifyhub.api-key:${NOTIFYHUB_API_KEY:}}")
    private String defaultApiKey;

    @Value("${notifyhub.company-keys:${NOTIFYHUB_COMPANY_KEYS:}}")
    private String companyKeys;

    /** True when a key exists for the current company (or a default key is set). */
    public boolean isConfigured() {
        return keyFor(currentCompanyCode()) != null;
    }

    public Result send(Message message) {
        if (message == null || message.channel() == null || isBlank(message.to())
                || (isBlank(message.body()) && isBlank(message.html()))) {
            return Result.refused("InvalidRequest", "channel, to and body are required");
        }
        String company = currentCompanyCode();
        String apiKey = keyFor(company);
        if (apiKey == null) {
            return Result.retry("NotConfigured", "No NotifyHub API key for company " + company);
        }

        Map<String, Object> metadata = new HashMap<>();
        if (message.metadata() != null) {
            metadata.putAll(message.metadata());
        }
        metadata.put("source", "ibs");
        if (company != null) {
            metadata.put("company", company);
        }
        if (!isBlank(message.html())) {
            metadata.put("html", message.html());
        }

        Map<String, Object> body = new HashMap<>();
        body.put("channel", message.channel().name());
        body.put("to", message.to().trim());
        body.put("body", isBlank(message.body()) ? htmlToText(message.html()) : message.body());
        body.put("category", (message.category() == null ? Category.TRANSACTIONAL : message.category()).name());
        body.put("metadata", metadata);
        if (!isBlank(message.subject())) {
            body.put("subject", message.subject());
        }
        if (!isBlank(message.from())) {
            body.put("from", message.from());
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-API-Key", apiKey);

        String url = baseUrl.replaceAll("/+$", "") + "/api/v1/notifications";
        String channel = message.channel().name();
        try {
            ResponseEntity<String> response = restTemplate.postForEntity(url, new HttpEntity<>(body, headers), String.class);
            JsonNode json = objectMapper.readTree(response.getBody() == null ? "{}" : response.getBody());
            String id = json.path("id").asText(null);
            String status = json.path("status").asText("QUEUED");
            log.info("[notifyhub] {} company={} accepted id={} status={}", channel, company, id, status);
            return Result.ok(status, id);
        } catch (HttpStatusCodeException ex) {
            int code = ex.getStatusCode().value();
            String error = shortError(ex.getResponseBodyAsString());
            log.warn("[notifyhub] {} company={} HTTP {} {}", channel, company, code, error);
            if (code == 401 || code == 403) {
                return Result.retry("NotConfigured", "NotifyHub refused the API key: " + error);
            }
            if (code == 408 || code == 429 || code >= 500) {
                return Result.retry("HTTP_" + code, error);
            }
            return Result.refused("HTTP_" + code, error);
        } catch (ResourceAccessException ex) {
            log.warn("[notifyhub] {} company={} unreachable: {}", channel, company, ex.getMessage());
            return Result.retry("Unreachable", ex.getMessage());
        } catch (Exception ex) {
            log.warn("[notifyhub] {} company={} unexpected: {}", channel, company, ex.getMessage());
            return Result.retry("Error", ex.getMessage());
        }
    }

    private String currentCompanyCode() {
        return TenantContext.current()
                .map(TenantContext.Binding::tenantId)
                .map(this::codeOf)
                .orElse(null);
    }

    private String codeOf(UUID tenantId) {
        String code = tenantRegistry.getCode(tenantId);
        return code != null ? code : tenantId.toString();
    }

    /** The company's own key when listed in NOTIFYHUB_COMPANY_KEYS, else the default key. */
    private String keyFor(String company) {
        if (company != null && !isBlank(companyKeys)) {
            for (String pair : companyKeys.split(",")) {
                int eq = pair.indexOf('=');
                if (eq > 0 && pair.substring(0, eq).trim().equalsIgnoreCase(company)) {
                    String key = pair.substring(eq + 1).trim();
                    if (!key.isEmpty()) {
                        return key;
                    }
                }
            }
        }
        return isBlank(defaultApiKey) ? null : defaultApiKey.trim();
    }

    private String shortError(String responseBody) {
        if (isBlank(responseBody)) {
            return "";
        }
        try {
            JsonNode json = objectMapper.readTree(responseBody);
            for (String field : new String[]{"detail", "message", "error", "title"}) {
                if (json.hasNonNull(field)) {
                    return json.get(field).asText();
                }
            }
        } catch (Exception ignored) {
            // not JSON
        }
        return responseBody.length() > 300 ? responseBody.substring(0, 300) : responseBody;
    }

    private static String htmlToText(String html) {
        if (html == null) {
            return "";
        }
        return html.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", "")
                .replaceAll("(?i)<br\\s*/?>|</p>|</div>|</tr>|</h[1-6]>", "\n")
                .replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replaceAll("[ \\t]+", " ")
                .replaceAll("\\n\\s*\\n+", "\n\n")
                .trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static RestTemplate timeLimitedClient() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5_000);
        factory.setReadTimeout(15_000);
        return new RestTemplate(factory);
    }
}