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

    @CircuitBreaker(name = "darajaRegister", fallbackMethod = "registerFallback")
    @Retry(name = "darajaCall")
    public String register(PaymentAccount account) {
        MpesaService.MpesaCredentials credentials = mpesaService.credentialsForAccount(account);

        Map<String, Object> body = new HashMap<>();
        body.put("ShortCode", credentials.shortCode());
        // Poll-only: no CallbackURL key at all, and the method is explicit. Sending a
        // callback URL would open an inbound surface this system does not consume.
        body.put("CallbackMethod", mpesaConfig.getPullRegisterCallbackMethod());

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

    public String registerFallback(PaymentAccount account, Throwable throwable) {
        throw new DarajaPullRegistrationService.DarajaRegistrationException(
                "Daraja Pull registration circuit breaker fallback", throwable);
    }

    /**
     * BASIC is the scheme Safaricom documents for this endpoint; the query endpoint uses a
     * Bearer token instead. The two genuinely differ and the difference is not discoverable
     * from this repository, so it is configuration rather than a constant — see
     * {@code mpesa.pull-register-auth}.
     */
    private void applyAuth(HttpHeaders headers, PaymentAccount account,
                           MpesaService.MpesaCredentials credentials) {
        if ("BEARER".equalsIgnoreCase(mpesaConfig.getPullRegisterAuth())) {
            String companyCode = account.getCompany() != null ? account.getCompany().getCode() : null;
            if (companyCode == null || companyCode.isBlank()) {
                throw new DarajaPullRegistrationService.DarajaRegistrationException(
                        "Cannot register with a Bearer token: payment account " + account.getId()
                                + " has no company to resolve a token for.", null);
            }
            headers.set(HttpHeaders.AUTHORIZATION,
                    "Bearer " + mpesaService.getAccessTokenForCompany(companyCode));
            return;
        }
        String basic = credentials.consumerKey() + ":" + credentials.consumerSecret();
        headers.set(HttpHeaders.AUTHORIZATION, "Basic " + Base64.getEncoder()
                .encodeToString(basic.getBytes(StandardCharsets.UTF_8)));
    }
}