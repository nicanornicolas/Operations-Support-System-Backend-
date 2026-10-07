package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.paymentintegration.config.MpesaConfig;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * The HTTP call for Daraja Transaction Pull registration, and nothing else.
 *
 * It is a separate bean on purpose. {@code @Retry} and {@code @CircuitBreaker} are applied by
 * Spring AOP proxies, so annotating a method that its own class calls via {@code this} does
 * nothing — the proxy is bypassed entirely and the resilience silently never runs. Calling
 * across a bean boundary is what makes those annotations real.
 */
@Component
@RequiredArgsConstructor
public class DarajaPullRegisterClient {

    private final WebClient.Builder webClientBuilder;
    private final MpesaConfig mpesaConfig;
    private final MpesaService mpesaService;

    /**
     * @param nominatedNumber a Safaricom number of the organisation that owns the shortcode;
     *                        Daraja refuses the registration without it
     */
    @CircuitBreaker(name = "darajaRegister", fallbackMethod = "registerFallback")
    @Retry(name = "darajaCall")
    public String register(PaymentAccount account, String nominatedNumber) {
        MpesaService.MpesaCredentials credentials = mpesaService.credentialsForAccount(account);

        // The four fields of Daraja's "Pull API - Register URL" request, and no others.
        Map<String, Object> body = new HashMap<>();
        body.put("ShortCode", credentials.shortCode());
        body.put("RequestType", mpesaConfig.getPullRegisterRequestType());
        body.put("NominatedNumber", nominatedNumber);
        body.put("CallBackURL", pullCallbackUrl());

        return webClientBuilder.build()
                .post()
                .uri(mpesaConfig.getPullRegisterUrl())
                .headers(headers -> applyAuth(headers, account, credentials))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(String.class)
                // Never block indefinitely. Registration may run on the boot path, so an
                // unresponsive Safaricom must fail the account, not hang a startup thread.
                .block(mpesaConfig.getPullRegisterTimeout());
    }

    public String registerFallback(PaymentAccount account, String nominatedNumber, Throwable throwable) {
        throw new DarajaPullRegistrationService.DarajaRegistrationException(
                "Daraja Pull registration circuit breaker fallback", throwable);
    }

    String pullCallbackUrl() {
        String configured = mpesaConfig.getPullCallbackUrl();
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        String stk = mpesaConfig.getCallbackUrl() == null ? "" : mpesaConfig.getCallbackUrl().trim();
        return stk.endsWith("/callback")
                ? stk.substring(0, stk.length() - "/callback".length()) + "/pull/callback"
                : stk;
    }

    /**
     * BEARER (the default) is the scheme in Safaricom's Postman collection and Daraja
     * reference, the same token the query endpoint uses. BASIC stays selectable through
     * {@code mpesa.pull-register-auth}.
     */
    private void applyAuth(HttpHeaders headers, PaymentAccount account,
                           MpesaService.MpesaCredentials credentials) {
        if ("BASIC".equalsIgnoreCase(mpesaConfig.getPullRegisterAuth())) {
            String basic = credentials.consumerKey() + ":" + credentials.consumerSecret();
            headers.set(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder()
                    .encodeToString(basic.getBytes(StandardCharsets.UTF_8)));
            return;
        }
        String companyCode = account.getCompany() != null ? account.getCompany().getCode() : null;
        if (companyCode == null || companyCode.isBlank()) {
            throw new DarajaPullRegistrationService.DarajaRegistrationException(
                    "Cannot register with a Bearer token: payment account " + account.getId()
                            + " has no company to resolve a token for.", null);
        }
        headers.set(HttpHeaders.AUTHORIZATION,
                "Bearer " + mpesaService.getAccessTokenForCompany(companyCode));
    }
}