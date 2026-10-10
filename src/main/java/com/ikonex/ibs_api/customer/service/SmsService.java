package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.entity.SmsMessage;
import com.ikonex.ibs_api.customer.repository.SmsMessageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The one way to send an SMS: {@link #enqueue} writes a QUEUED row in sms_messages and
 * {@link SmsDispatcher} sends it and records the provider's answer on the same row. Callers
 * never talk to the provider, so a slow or failing provider cannot fail the caller's work.
 * <p>
 * Nothing leaves the server unless sms.enabled is true; queued rows that wait too long are
 * marked EXPIRED, so switching SMS on later never releases a backlog of stale messages.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SmsService {

    /** Kenyan mobile numbers: 2547XXXXXXXX or 2541XXXXXXXX. */
    private static final Pattern KENYAN_MOBILE = Pattern.compile("^254[17]\\d{8}$");

    private final SmsMessageRepository smsMessageRepository;
    private final com.ikonex.ibs_api.platform.tenancy.CompanyWork companyWork;

    /**
     * @param phone         any common format (07..., 2547..., +2547..., with separators)
     * @param companyCode   the company the message belongs to; required (tenant table)
     * @param customerIdxno users.idxno when the recipient is a registered customer, else null
     * @param dedupeKey     null, or a key that makes a repeat of this call return the first row
     *                      instead of queueing again (e.g. "outage:<id>:<phone>")
     */
    public record SmsRequest(String phone, String content, String templateCode, String companyCode,
                             Long customerIdxno, String dedupeKey) {
    }

    /**
     * Queues one message. Returns empty when it cannot be sent at all (no company, or not a
     * Kenyan mobile number): that is logged and skipped rather than thrown, because one bad
     * number must not stop a batch.
     */
    public Optional<SmsMessage> enqueue(SmsRequest request) {
        if (request.companyCode() == null || request.companyCode().isBlank()) {
            log.warn("[SMS] not queued: no company for template {}", request.templateCode());
            return Optional.empty();
        }
        if (request.content() == null || request.content().isBlank()) {
            log.warn("[SMS] not queued: empty message for template {}", request.templateCode());
            return Optional.empty();
        }
        String normalized = PhoneUtil.normalizeLenient(request.phone());
        if (normalized == null || !KENYAN_MOBILE.matcher(normalized).matches()) {
            log.warn("[SMS] not queued: template {} has no valid Kenyan mobile number", request.templateCode());
            return Optional.empty();
        }
        // Queued under the message's own company, whatever the work is bound to: under row
        // security a row can only be written by work of its company.
        java.util.UUID tenant = com.ikonex.ibs_api.platform.tenancy.TenantRegistry.lookupId(request.companyCode());
        if (tenant == null) {
            log.warn("[SMS] not queued: unknown company {} for template {}", request.companyCode(), request.templateCode());
            return Optional.empty();
        }
        return companyWork.callUnder(tenant, "sms:enqueue", () -> store(request, normalized));
    }

    private Optional<SmsMessage> store(SmsRequest request, String normalized) {
        String dedupeKey = request.dedupeKey() == null || request.dedupeKey().isBlank() ? null : request.dedupeKey();
        if (dedupeKey != null) {
            Optional<SmsMessage> existing =
                    smsMessageRepository.findFirstByCompanyIdAndDedupeKey(request.companyCode(), dedupeKey);
            if (existing.isPresent()) {
                return existing;
            }
        }
        try {
            return Optional.of(smsMessageRepository.save(SmsMessage.builder()
                    .customerIdxno(request.customerIdxno())
                    .phoneNumber("+" + normalized)
                    .direction("OUTBOUND")
                    .templateCode(request.templateCode())
                    .content(request.content())
                    .status("QUEUED")
                    .companyId(request.companyCode())
                    .dedupeKey(dedupeKey)
                    .build()));
        } catch (DataIntegrityViolationException race) {
            // Two callers queued the same dedupe key at once: the unique index kept one.
            return dedupeKey == null ? Optional.empty()
                    : smsMessageRepository.findFirstByCompanyIdAndDedupeKey(request.companyCode(), dedupeKey);
        }
    }
}
