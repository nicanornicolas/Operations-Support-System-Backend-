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
 * The request is Daraja's "Pull API - Register URL": ShortCode, RequestType "Pull",
 * NominatedNumber and CallBackURL, sent with the company's OAuth token. The nominated
 * number is a Safaricom line of the organisation that owns the shortcode. It is given with
 * the payment account and kept on it; an account without one is never sent.
 * <p>
 * Registering a registered shortcode again is how a registration is confirmed: Safaricom
 * answers "already registered", which is recorded with the time of the answer.
 * </p>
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
    /** Not sent: no nominated number was given. Nothing is recorded on the account. */
    public static final String STATUS_SKIPPED = "SKIPPED";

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
     * {@link #register} for a dashboard caller. {@code companyScope} is the caller's company
     * (null for a SYSADMIN viewing all companies). An account of another company gets the
     * same "not found" answer as one that does not exist, and nothing is sent or recorded.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RegistrationResult registerWithinCompany(UUID paymentAccountId, String actor, String companyScope,
                                                    String nominatedNumber) {
        if (companyScope != null) {
            boolean own = paymentAccountRepository.findById(paymentAccountId)
                    .map(account -> account.getCompany() != null
                            && companyScope.equalsIgnoreCase(account.getCompany().getCode()))
                    .orElse(false);
            if (!own) {
                return new RegistrationResult(STATUS_FAILED, null, "Payment account " + paymentAccountId + " not found");
            }
        }
        return register(paymentAccountId, actor, nominatedNumber);
    }

    /**
     * Registers with the nominated number already stored on the account, if there is one.
     * Its own transaction, like the other entry points: it is called after the commit of the
     * transaction that added the account, where a joined transaction would never be saved.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RegistrationResult register(UUID paymentAccountId, String actor) {
        return register(paymentAccountId, actor, null);
    }

    /**
     * A nominated number as it is stored and sent: digits only, a Kenyan mobile as 2547... /
     * 2541.... Null when nothing was given.
     *
     * @throws IllegalArgumentException when something was given that is not a phone number
     */
    public static String normalizeNominatedNumber(String raw) {
        String digits = raw == null ? "" : raw.replaceAll("[\\s+-]", "");
        if (digits.isEmpty()) {
            return null;
        }
        if (!digits.matches("\\d{9,12}")) {
            throw new IllegalArgumentException("The nominated number must be a phone number, for example 0722000000.");
        }
        // Safaricom refuses 0722000000 ("Invalid NominatedNumber") and takes 254722000000 (7 Nov 2026)
        String international = com.ikonex.ibs_api.common.util.PhoneUtil.toKenyanMobile(digits);
        return international != null ? international : digits;
    }

    /**
     * Registers one payment account. Runs in its own transaction (REQUIRES_NEW) so a
     * recorded FAILED state survives even when the caller's transaction later rolls
     * back -- a rolled-back registration record would make the next boot retry blindly.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public RegistrationResult register(UUID paymentAccountId, String actor, String nominatedNumber) {
        Optional<PaymentAccount> found = paymentAccountRepository.findById(paymentAccountId);
        if (found.isEmpty()) {
            return record(paymentAccountId, null, STATUS_FAILED, "SYSTEM",
                    "Payment account " + paymentAccountId + " not found");
        }
        PaymentAccount account = found.get();
        String shortCode = account.getShortCode();
        String nominated;
        try {
            nominated = normalizeNominatedNumber(nominatedNumber);
        } catch (IllegalArgumentException invalid) {
            return new RegistrationResult(STATUS_SKIPPED, shortCode, invalid.getMessage());
        }
        if (nominated == null) {
            nominated = account.getPullNominatedNumber();   // the one given when the account was set up
        } else if (!nominated.equals(account.getPullNominatedNumber())) {
            // kept, so the registration can be repeated later to confirm it
            account.setPullNominatedNumber(nominated);
            paymentAccountRepository.save(account);
        }
        if (nominated == null || nominated.isBlank()) {
            log.info("[Daraja-Pull] Shortcode {} not registered: no nominated number given", shortCode);
            return new RegistrationResult(STATUS_SKIPPED, shortCode,
                    "Safaricom needs a nominated number: a Safaricom line of the organisation that owns this shortcode.");
        }
        try {
            String raw = registerClient.register(account, nominated);
            String outcome = classify(raw);
            if (STATUS_ALREADY_REGISTERED.equals(outcome)) {
                log.info("[Daraja-Pull] Shortcode {} was already registered; recording and moving on", shortCode);
            } else if (STATUS_REGISTERED.equals(outcome)) {
                log.info("[Daraja-Pull] Registered shortcode {} for company {}",
                        shortCode, account.getCompany() != null ? account.getCompany().getCode() : "?");
            } else {
                log.warn("[Daraja-Pull] Safaricom did not register shortcode {}: {}", shortCode, truncate(raw));
            }
            return record(paymentAccountId, shortCode, outcome, actor, truncate(raw));
        } catch (Exception ex) {
            String reason = safaricomAnswer(ex);
            log.warn("[Daraja-Pull] Registration failed for shortcode {}: {}", shortCode, reason);
            return record(paymentAccountId, shortCode, STATUS_FAILED, actor, truncate(reason));
        }
    }

    /**
     * What Safaricom actually said. The circuit-breaker fallback wraps the real failure, and
     * its own message ("circuit breaker fallback") tells an operator nothing; the HTTP status
     * and body of the refused call are what they need.
     */
    private static String safaricomAnswer(Throwable ex) {
        for (Throwable t = ex; t != null && t != t.getCause(); t = t.getCause()) {
            if (t instanceof WebClientResponseException http) {
                return "HTTP " + http.getStatusCode().value() + " " + http.getResponseBodyAsString();
            }
        }
        Throwable root = ex;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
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

    /**
     * Registers every active account that has never been successfully registered and has a
     * nominated number. One without a number cannot be sent and is not counted.
     */
    public int registerUnregistered(String actor) {
        int attempted = 0;
        for (PaymentAccount account : paymentAccountRepository.findByIsActiveTrue()) {
            boolean hasNumber = account.getPullNominatedNumber() != null && !account.getPullNominatedNumber().isBlank();
            if (hasNumber && (account.getPullRegistrationStatus() == null
                    || STATUS_FAILED.equals(account.getPullRegistrationStatus()))) {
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
            // Daraja answers the register call with ResponseStatus: 1000 registered,
            // 1001 already registered. The other names and "0" are kept for older answers.
            String responseCode = text(root, "ResponseStatus", text(root, "ResponseCode", text(root, "ResultCode", "")));
            if ("1000".equals(responseCode) || "0".equals(responseCode)) {
                return STATUS_REGISTERED;
            }
            String description = text(root, "ResponseDescription", text(root, "ResponseMessage", ""));
            if ("1001".equals(responseCode)) {
                return STATUS_ALREADY_REGISTERED;
            }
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

    /**
     * A field of Safaricom's answer, its name compared without spaces or case: the production
     * register answer spells it "Response Status" / "Response Description" (7 Nov 2026), the
     * documentation "ResponseStatus".
     */
    private String text(JsonNode node, String field, String defaultValue) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() && node.isObject()) {
            String wanted = field.replace(" ", "").toLowerCase(java.util.Locale.ROOT);
            var names = node.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (name.replace(" ", "").toLowerCase(java.util.Locale.ROOT).equals(wanted)) {
                    value = node.get(name);
                    break;
                }
            }
        }
        return value == null || value.isMissingNode() || value.isNull() || value.asText().isBlank() ? defaultValue : value.asText();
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
