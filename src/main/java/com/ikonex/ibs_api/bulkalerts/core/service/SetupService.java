package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.delivery.ChannelSender;
import com.ikonex.ibs_api.bulkalerts.core.delivery.SendResult;
import com.ikonex.ibs_api.bulkalerts.core.delivery.SenderRegistry;
import com.ikonex.ibs_api.bulkalerts.core.delivery.SmtpEmailSender;
import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.MailEncryption;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertSetupRepository;
import com.ikonex.ibs_api.bulkalerts.core.support.ContactNormalizer;
import com.ikonex.ibs_api.bulkalerts.core.support.SecretCipher;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.SetupRequest;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.SetupResponse;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.SetupTestResponse;
import jakarta.mail.MessagingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Manages sending setups (credentials) per tenant, and the platform defaults. */
@Slf4j
@Service
@RequiredArgsConstructor
public class SetupService {

    private final BulkAlertSetupRepository setups;
    private final TenantScope scope;
    private final SecretCipher cipher;
    private final SenderRegistry senders;
    private final SmtpEmailSender smtpSender;
    private final ContactNormalizer contacts;

    @Transactional(readOnly = true)
    public List<SetupResponse> list(String tenantId) {
        scope.requireManager();
        // Tenants never see platform credentials, even masked.
        TenantScope.ReadScope read = scope.readScope(tenantId, false);
        List<BulkAlertSetup> rows;
        if (read.allTenants()) {
            rows = setups.findAllByOrderByTenantIdAscChannelAscIdxnoAsc();
        } else if (read.tenantId() == null) {
            rows = setups.findByTenantIdIsNullOrderByChannelAscIdxnoAsc();
        } else {
            rows = setups.findByTenantIdOrderByChannelAscIdxnoAsc(read.tenantId());
        }
        return rows.stream().map(SetupResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public SetupResponse get(Long id) {
        BulkAlertSetup setup = load(id);
        scope.requireManager();
        scope.assertCanRead(setup.getTenantId(), false);
        return SetupResponse.of(setup);
    }

    @Transactional
    public SetupResponse create(SetupRequest request) {
        String tenant = scope.writeTenant(request.tenantId());
        BulkAlertSetup setup = new BulkAlertSetup();
        setup.setTenantId(tenant);
        setup.setCreatedBy(scope.username());
        apply(setup, request, true);
        demotePreviousDefault(setup);
        BulkAlertSetup saved = setups.save(setup);
        log.info("[BulkAlerts] {} created {} setup {} ({}) for {}", scope.username(), saved.getChannel(),
                saved.getIdxno(), saved.getProvider(), tenantLabel(tenant));
        return SetupResponse.of(saved);
    }

    @Transactional
    public SetupResponse update(Long id, SetupRequest request) {
        BulkAlertSetup setup = load(id);
        scope.assertCanModify(setup.getTenantId());
        if (request.channel() != setup.getChannel()) {
            throw BulkAlertException.badRequest("The channel of a setup cannot be changed. Create a new setup instead.");
        }
        // Demote before touching the entity: Hibernate flushes pending changes before the
        // demote query runs, and this row must not become default while another still is.
        boolean willBeDefault = (request.isDefault() != null ? request.isDefault() : setup.isDefaultSetup())
                && (request.active() != null ? request.active() : setup.isActive());
        if (willBeDefault) {
            setups.clearOtherDefaults(setup.getTenantId(), setup.getChannel(), setup.getIdxno());
        }
        setup.setUpdatedBy(scope.username());
        apply(setup, request, false);
        smtpSender.evict(setup);
        return SetupResponse.of(setups.save(setup));
    }

    /** Deactivates rather than deletes, so historic logs keep pointing at a real setup. */
    @Transactional
    public SetupResponse deactivate(Long id) {
        BulkAlertSetup setup = load(id);
        scope.assertCanModify(setup.getTenantId());
        setup.setActive(false);
        setup.setUpdatedBy(scope.username());
        smtpSender.evict(setup);
        return SetupResponse.of(setups.save(setup));
    }

    /**
     * Proves the credentials work. SMS sends a real message to {@code to};
     * email sends to {@code to} when given, otherwise only checks the SMTP login.
     */
    @Transactional
    public SetupTestResponse test(Long id, String to) {
        BulkAlertSetup setup = load(id);
        scope.assertCanModify(setup.getTenantId());
        ChannelSender.SetupSecrets secrets = new ChannelSender.SetupSecrets(
                cipher.decrypt(setup.getSmsApiKey()), cipher.decrypt(setup.getMailPassword()));

        SetupTestResponse result = setup.getChannel() == AlertChannel.SMS
                ? testSms(setup, secrets, to)
                : testEmail(setup, secrets, to);

        setup.setLastTestAt(result.testedAt());
        setup.setLastTestStatus(result.ok() ? "OK" : "FAILED");
        setup.setLastTestMessage(truncate(result.message()));
        setups.save(setup);
        return result;
    }

    private SetupTestResponse testSms(BulkAlertSetup setup, ChannelSender.SetupSecrets secrets, String to) {
        String phone = contacts.phone(to).orElseThrow(() ->
                BulkAlertException.badRequest("Give a valid phone number in 'to' to receive the test SMS."));
        ChannelSender sender = senders.find(AlertChannel.SMS, setup.getProvider()).orElseThrow(() ->
                BulkAlertException.badRequest("No sender installed for provider " + setup.getProvider()));
        SendResult r = sender.send(new ChannelSender.OutboundMessage(null, phone, null, null,
                "Test message from " + setup.getName() + ". Your SMS setup works."), setup, secrets);
        return new SetupTestResponse(r.success(), r.success() ? "Test SMS accepted for " + ContactNormalizer.maskPhone(phone) : r.error(),
                r.providerMessageId(), LocalDateTime.now());
    }

    private SetupTestResponse testEmail(BulkAlertSetup setup, ChannelSender.SetupSecrets secrets, String to) {
        if (to == null || to.isBlank()) {
            try {
                smtpSender.testConnection(setup, secrets);
                return new SetupTestResponse(true, "Logged in to " + setup.getMailHost() + " successfully.", null, LocalDateTime.now());
            } catch (MessagingException e) {
                return new SetupTestResponse(false, "Could not log in to " + setup.getMailHost() + ": " + e.getMessage(),
                        null, LocalDateTime.now());
            }
        }
        String email = contacts.email(to).orElseThrow(() ->
                BulkAlertException.badRequest("'to' must be a valid email address."));
        SendResult r = smtpSender.send(new ChannelSender.OutboundMessage(null, email, null,
                "Test email from " + setup.getName(),
                "<p>This is a test email. Your email setup <b>" + setup.getName() + "</b> works.</p>"), setup, secrets);
        return new SetupTestResponse(r.success(), r.success() ? "Test email sent to " + email : r.error(),
                r.providerMessageId(), LocalDateTime.now());
    }

    private void apply(BulkAlertSetup setup, SetupRequest r, boolean creating) {
        if (r.channel() == AlertChannel.REALTIME) {
            throw BulkAlertException.badRequest("Realtime alerts do not need a setup.");
        }
        String provider = r.provider().trim().toUpperCase(Locale.ROOT);
        if (senders.find(r.channel(), provider).isEmpty()) {
            throw BulkAlertException.badRequest("Unsupported " + r.channel() + " provider '" + provider
                    + "'. Available: " + senders.providers(r.channel()));
        }
        setup.setChannel(r.channel());
        setup.setProvider(provider);
        setup.setName(r.name().trim());
        setup.setDailyLimit(r.dailyLimit());
        if (r.isDefault() != null) setup.setDefaultSetup(r.isDefault());
        if (r.active() != null) setup.setActive(r.active());

        if (r.channel() == AlertChannel.SMS) {
            setup.setSmsUsername(trim(r.smsUsername()));
            setup.setSmsSenderId(trim(r.smsSenderId()));
            if (hasText(r.smsApiKey())) setup.setSmsApiKey(cipher.encrypt(r.smsApiKey().trim()));
        } else {
            setup.setMailHost(trim(r.mailHost()));
            setup.setMailPort(r.mailPort());
            setup.setMailUsername(trim(r.mailUsername()));
            if (r.mailSmtpAuth() != null) setup.setMailSmtpAuth(r.mailSmtpAuth());
            if (r.mailEncryption() != null) setup.setMailEncryption(r.mailEncryption());
            setup.setFromEmail(trim(r.fromEmail()));
            setup.setFromName(trim(r.fromName()));
            setup.setReplyTo(trim(r.replyTo()));
            if (hasText(r.mailPassword())) setup.setMailPassword(cipher.encrypt(r.mailPassword()));
        }
        validateComplete(setup, creating);
    }

    private static void validateComplete(BulkAlertSetup s, boolean creating) {
        List<String> problems = new ArrayList<>();
        if (s.getChannel() == AlertChannel.SMS) {
            if (!hasText(s.getSmsUsername())) problems.add("smsUsername is required for an SMS setup.");
            if (!hasText(s.getSmsApiKey())) problems.add("smsApiKey is required for an SMS setup.");
        } else {
            if (!hasText(s.getMailHost())) problems.add("mailHost is required for an email setup.");
            if (!hasText(s.getFromEmail())) problems.add("fromEmail is required for an email setup.");
            if (s.isMailSmtpAuth()) {
                if (!hasText(s.getMailUsername())) problems.add("mailUsername is required when SMTP authentication is on.");
                if (!hasText(s.getMailPassword())) problems.add("mailPassword is required when SMTP authentication is on.");
            }
            if (s.getMailEncryption() == MailEncryption.NONE && s.isMailSmtpAuth()) {
                log.warn("[BulkAlerts] Email setup '{}' sends credentials without encryption.", s.getName());
            }
        }
        if (!problems.isEmpty()) {
            throw BulkAlertException.validation(problems);
        }
    }

    /**
     * Choosing a new default demotes the previous default for the same tenant +
     * channel. Runs before the insert, because the database allows only one.
     */
    private void demotePreviousDefault(BulkAlertSetup setup) {
        if (setup.isDefaultSetup() && setup.isActive()) {
            setups.clearOtherDefaults(setup.getTenantId(), setup.getChannel(),
                    setup.getIdxno() == null ? -1L : setup.getIdxno());
        }
    }

    private BulkAlertSetup load(Long id) {
        return setups.findById(id).orElseThrow(() -> BulkAlertException.notFound("Setup", id));
    }

    private static String tenantLabel(String tenant) {
        return tenant == null ? "the platform" : "company " + tenant;
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
