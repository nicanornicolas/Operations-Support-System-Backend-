package com.ikonex.ibs_api.paymentintegration.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import java.util.Optional;
import java.util.UUID;

/**
 * Registers a company's shortcode for Safaricom Transaction Pull.
 *
 * Without registration, {@code pulltransactions/v1/query} returns nothing, every sweep
 * degrades to UNMATCHED_IN_DARAJA, and the reconciliation endpoint reports NOT_RUN --
 * which is the §19 state this service exists to leave.
 *
 * Registration is poll-only (CallbackMethod: Poll, no callback URL). The sweep already
 * polls hourly, so a confirmation callback would add an unauthenticated inbound surface
 * with no consumer, and the existing /api/v1/payments/mpesa/callback binds MpesaCallbackDto
 * and would reject a Pull payload anyway.
 *
 * NEVER throws. A shortcode that cannot be registered is a degraded-reconciliation
 * condition, not a broken tenant: onboarding, payment collection and startup must all
 * proceed. Every outcome is recorded on the payment_accounts row and the admin retry
 * endpoint (POST /api/v1/payments/mpesa/pull/register/{paymentAccountId}) re-runs it.
 */
@Slf4j
@Service
public class DarajaPullRegistrationService {

    public static final String STATUS_REGISTERED = "REGISTERED";
    public static final String STATUS_ALREADY_REGISTERED = "ALREADY_REGISTERED";
    public static final String STATUS_FAILED = "FAILED";

    private static final String ACTOR_SYSTEM = "SYSTEM";
    private static final int MAX_ERROR_CHARS = 2000;

    private final ObjectMapper objectMapper;
    private final DarajaPullRegisterClient registerClient;
    private final PaymentAccountRepository paymentAccountRepository;
    private final boolean autoOnStartup;

    public DarajaPullRegistrationService(
            ObjectMapper objectMapper,
            DarajaPullRegisterClient registerClient,
            PaymentAccountRepository paymentAccountRepository,
            @Value("${mpesa.pull-registration.auto-on-startup:false}") boolean autoOnStartup) {
        this.objectMapper = objectMapper;
        this.registerClient = registerClient;
        this.paymentAccountRepository = paymentAccountRepository;
        this.autoOnStartup = autoOnStartup;
    }

    public record RegistrationResult(String status, String shortCode, String detail) {
        public boolean succeeded() {
            return STATUS_REGISTERED.equals(status) || STATUS_ALREADY_REGISTERED.equals(status);
        }
    }

    /**
     * Registers one payment account. Runs in its own transaction (REQUIRES_NEW) so a
     * recorded FAILED state survives even when the caller's transaction later rolls
     * back -- a rolled-back registration record would make the next boot retry blindly.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    /**
     * {@link #register} for a dashboard caller. {@code companyScope} is the caller's company
     * (null for a SYSADMIN viewing all companies). An account of another company gets the
     * same "not found" answer as one that does not exist, and nothing is sent or recorded.
     */
    public RegistrationResult registerWithinCompany(UUID paymentAccountId, String actor, String companyScope) {
        if (companyScope != null) {
            boolean own = paymentAccountRepository.findById(paymentAccountId)
                    .map(account -> account.getCompany() != null
                            && companyScope.equalsIgnoreCase(account.getCompany().getCode()))
                    .orElse(false);
            if (!own) {
                return new RegistrationResult(STATUS_FAILED, null, "Payment account " + paymentAccountId + " not found");
            }
        }
        return register(paymentAccountId, actor);
    }

    public RegistrationResult register(UUID paymentAccountId, String actor) {
        Optional<PaymentAccount> found = paymentAccountRepository.findById(paymentAccountId);
        if (found.isEmpty()) {
            return record(paymentAccountId, null, STATUS_FAILED, "SYSTEM",
                    "Payment account " + paymentAccountId + " not found");
        }
        PaymentAccount account = found.get();
        String shortCode = account.getShortCode();
        try {
            String raw = registerClient.register(account);
            String outcome = classify(raw);
            if (STATUS_ALREADY_REGISTERED.equals(outcome)) {
                log.info("[Daraja-Pull] Shortcode {} was already registered; recording and moving on", shortCode);
            } else {
                log.info("[Daraja-Pull] Registered shortcode {} for company {}",
                        shortCode, account.getCompany() != null ? account.getCompany().getCode() : "?");
            }
            return record(paymentAccountId, shortCode, outcome, actor, truncate(raw));
        } catch (Exception ex) {
            log.warn("[Daraja-Pull] Registration failed for shortcode {}: {}", shortCode, ex.getMessage());
            return record(paymentAccountId, shortCode, STATUS_FAILED, actor, truncate(ex.toString()));
        }
    }

    /**
     * Startup path only. Registration POSTs to Safaricom with decrypted production consumer
     * keys, so it is opt-in via mpesa.pull-registration.auto-on-startup (default false).
     * The manual admin endpoint calls {@link #register} directly and is never gated, so an
     * operator can always register a shortcode deliberately.
     */
    public int registerUnregisteredIfEnabled(String actor) {
        if (!autoOnStartup) {
            log.info("Daraja Pull auto-registration is disabled "
                    + "(mpesa.pull-registration.auto-on-startup=false); not calling Safaricom at startup.");
            return 0;
        }
        return registerUnregistered(actor);
    }

    /** Registers every active account that has never been successfully registered. */
    public int registerUnregistered(String actor) {
        int attempted = 0;
        for (PaymentAccount account : paymentAccountRepository.findByIsActiveTrue()) {
            if (account.getPullRegistrationStatus() == null
                    || STATUS_FAILED.equals(account.getPullRegistrationStatus())) {
                register(account.getId(), actor);
                attempted++;
            }
        }
        return attempted;
    }

    private String classify(String raw) {
        if (raw == null || raw.isBlank()) {
            return STATUS_FAILED;
        }
        try {
            JsonNode root = objectMapper.readTree(raw);
            String responseCode = text(root, "ResponseCode", text(root, "ResultCode", ""));
            if ("0".equals(responseCode)) {
                return STATUS_REGISTERED;
            }
            String description = text(root, "ResponseDescription", "");
            // Safaricom answers a repeat register with a non-zero code and a description
            // saying so. That is a success for us: the shortcode IS registered.
            String normalized = description.toLowerCase();
            if (normalized.contains("already registered") || normalized.contains("already subscribed")) {
                return STATUS_ALREADY_REGISTERED;
            }
            return STATUS_FAILED;
        } catch (Exception ex) {
            return STATUS_FAILED;
        }
    }

    private String text(JsonNode node, String field, String defaultValue) {
        JsonNode value = node.path(field);
        return value.isMissingNode() || value.isNull() || value.asText().isBlank() ? defaultValue : value.asText();
    }

    private String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= MAX_ERROR_CHARS ? value : value.substring(0, MAX_ERROR_CHARS);
    }

    private RegistrationResult record(UUID paymentAccountId, String shortCode, String status,
                                      String actor, String detail) {
        paymentAccountRepository.findById(paymentAccountId).ifPresent(account -> {
            account.setPullRegistrationStatus(status);
            account.setPullRegisteredAt(BusinessTime.nowEat());
            account.setPullRegisteredBy(actor == null || actor.isBlank() ? ACTOR_SYSTEM : actor);
            // A success has no error to report; keeping the previous one would be
            // actively misleading to whoever reads this row next.
            account.setPullRegistrationError(STATUS_FAILED.equals(status) ? truncate(detail) : null);
            paymentAccountRepository.save(account);
        });
        return new RegistrationResult(status, shortCode, truncate(detail));
    }

    /** Distinguishes "Safaricom said no" from "we could not reach Safaricom". */
    public static class DarajaRegistrationException extends RuntimeException {
        public DarajaRegistrationException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
