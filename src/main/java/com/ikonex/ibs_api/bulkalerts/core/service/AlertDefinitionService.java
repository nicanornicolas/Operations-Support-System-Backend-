package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.AlertStatus;
import com.ikonex.ibs_api.bulkalerts.core.domain.ScheduleType;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertType;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertRepository;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import com.ikonex.ibs_api.bulkalerts.core.support.TemplateRenderer;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.*;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/** Create, edit, activate and preview alerts (templates and campaigns). */
@Slf4j
@Service
@RequiredArgsConstructor
public class AlertDefinitionService {

    private static final String MANUAL = "MANUAL";

    private final BulkAlertRepository alerts;
    private final AlertTypeService types;
    private final AlertValidator validator;
    private final TenantScope scope;
    private final TemplateRenderer renderer;
    private final MessageComposer composer;
    private final CampaignSchedule schedule;
    private final AudienceService audiences;

    @Transactional(readOnly = true)
    public PageResponse<AlertResponse> list(String tenantId, String typeCode, AlertStatus status, int page, int size) {
        scope.requireManager();
        TenantScope.ReadScope read = scope.readScope(tenantId, true);
        Specification<BulkAlert> spec = (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            if (!read.allTenants()) {
                Predicate own = read.tenantId() == null ? cb.isNull(root.get("tenantId")) : cb.equal(root.get("tenantId"), read.tenantId());
                where.add(read.includePlatform() && read.tenantId() != null ? cb.or(own, cb.isNull(root.get("tenantId"))) : own);
            }
            if (typeCode != null && !typeCode.isBlank()) {
                where.add(cb.equal(root.get("alertTypeCode"), typeCode.trim().toUpperCase()));
            }
            if (status != null) {
                where.add(cb.equal(root.get("status"), status));
            }
            return cb.and(where.toArray(Predicate[]::new));
        };
        Page<BulkAlert> result = alerts.findAll(spec, PageRequest.of(Math.max(page, 0), clamp(size),
                Sort.by(Sort.Direction.DESC, "createdAt")));
        return PageResponse.of(result, a -> AlertResponse.of(a, canEdit(a)));
    }

    @Transactional(readOnly = true)
    public AlertResponse get(Long id) {
        scope.requireManager();
        BulkAlert alert = load(id);
        scope.assertCanRead(alert.getTenantId(), true);
        return AlertResponse.of(alert, canEdit(alert));
    }

    @Transactional
    public AlertResponse create(AlertRequest request) {
        BulkAlert alert = new BulkAlert();
        alert.setTenantId(scope.writeTenant(request.tenantId()));
        alert.setCreatedBy(scope.username());
        apply(alert, request);
        BulkAlertType type = types.require(alert.getAlertTypeCode());
        validator.validateDraft(alert, type);
        return AlertResponse.of(alerts.saveAndFlush(alert), true);
    }

    /** Editing an ACTIVE alert is allowed but must keep it valid; drafts may be incomplete. */
    @Transactional
    public AlertResponse update(Long id, AlertRequest request) {
        BulkAlert alert = load(id);
        scope.assertCanModify(alert.getTenantId());
        if (alert.getStatus() == AlertStatus.ARCHIVED) {
            throw BulkAlertException.conflict("Archived alerts cannot be edited. Copy it to create a new one.");
        }
        String previousType = alert.getAlertTypeCode();
        apply(alert, request);
        if (!Objects.equals(previousType, alert.getAlertTypeCode()) && alert.getStatus() != AlertStatus.DRAFT) {
            throw BulkAlertException.conflict("The trigger of an active alert cannot be changed. Pause it and create a new one.");
        }
        alert.setUpdatedBy(scope.username());
        BulkAlertType type = types.require(alert.getAlertTypeCode());
        if (alert.getStatus() == AlertStatus.ACTIVE) {
            validator.validateForActivation(alert, type);
            refreshSchedule(alert, type);
        } else {
            validator.validateDraft(alert, type);
        }
        return AlertResponse.of(alerts.save(alert), true);
    }

    @Transactional
    public AlertResponse activate(Long id) {
        BulkAlert alert = load(id);
        scope.assertCanModify(alert.getTenantId());
        if (alert.getStatus() == AlertStatus.ACTIVE) {
            return AlertResponse.of(alert, true);
        }
        if (alert.getStatus() == AlertStatus.ARCHIVED) {
            throw BulkAlertException.conflict("Archived alerts cannot be activated.");
        }
        BulkAlertType type = types.require(alert.getAlertTypeCode());
        validator.validateForActivation(alert, type);
        ensureNoOtherActive(alert);

        alert.setStatus(AlertStatus.ACTIVE);
        alert.setApprovedBy(scope.username());
        alert.setApprovedAt(LocalDateTime.now());
        alert.setUpdatedBy(scope.username());
        refreshSchedule(alert, type);
        log.info("[BulkAlerts] {} activated {} ({}) for {}", scope.username(), alert.getAlertNo(),
                alert.getAlertTypeCode(), alert.isPlatform() ? "the platform" : alert.getTenantId());
        return AlertResponse.of(alerts.save(alert), true);
    }

    @Transactional
    public AlertResponse pause(Long id) {
        return changeStatus(id, AlertStatus.PAUSED);
    }

    @Transactional
    public AlertResponse archive(Long id) {
        return changeStatus(id, AlertStatus.ARCHIVED);
    }

    /** Copies an alert (typically a platform starter template) into a company as a new DRAFT. */
    @Transactional
    public AlertResponse copy(Long id, String targetTenant) {
        BulkAlert source = load(id);
        scope.assertCanRead(source.getTenantId(), true);
        BulkAlert copy = new BulkAlert();
        copy.setTenantId(scope.writeTenant(targetTenant));
        copyContent(source, copy);
        copy.setAlertName(truncate("Copy of " + source.getAlertName(), 150));
        copy.setCreatedBy(scope.username());
        // Setups from another company cannot be reused; fall back to the defaults.
        if (!Objects.equals(copy.getTenantId(), source.getTenantId())) {
            copy.setSmsSetupId(null);
            copy.setEmailSetupId(null);
        }
        return AlertResponse.of(alerts.saveAndFlush(copy), true);
    }

    /** Renders each enabled channel exactly as a recipient would see it. */
    @Transactional(readOnly = true)
    public PreviewResponse preview(Long id, PreviewRequest request) {
        scope.requireManager();
        BulkAlert alert = load(id);
        scope.assertCanRead(alert.getTenantId(), true);
        BulkAlertType type = types.require(alert.getAlertTypeCode());
        List<String> allowed = new ArrayList<>(types.allowedPlaceholders(type));

        Map<String, String> values = new HashMap<>();
        for (String placeholder : allowed) {
            values.put(placeholder, "[" + placeholder + "]");
        }
        values.putAll(composer.tenantVariables(alert.getTenantId()));

        String sampleName = null;
        AudiencePreviewResponse audience = null;
        if (MANUAL.equals(type.getCode()) && alert.getTenantId() != null && alert.getAudienceType() != null) {
            audience = audiences.preview(alert.getTenantId(), alert.getAudienceType(), alert.getAudienceFilter());
            Optional<AlertRecipient> first = audiences.first(alert.getTenantId(), alert.getAudienceType(), alert.getAudienceFilter());
            if (first.isPresent()) {
                AlertRecipient r = first.get();
                sampleName = r.name();
                if (r.name() != null) {
                    values.put("recipientName", r.name());
                    values.put("customerName", r.name());
                }
                values.putAll(r.variables());
            }
        }
        if (request != null && request.sampleVariables() != null) {
            values.putAll(request.sampleVariables());
        }

        List<PreviewResponse.ChannelPreview> channels = new ArrayList<>();
        for (AlertChannel channel : alert.enabledChannels()) {
            channels.add(switch (channel) {
                case SMS -> {
                    String body = renderer.render(alert.getSmsMessage(), values, false);
                    yield new PreviewResponse.ChannelPreview(channel, null, body, length(body), TemplateRenderer.smsParts(body));
                }
                case EMAIL -> {
                    String body = renderer.render(alert.getEmailBody(), values, true);
                    yield new PreviewResponse.ChannelPreview(channel, renderer.render(alert.getEmailSubject(), values, false),
                            body, length(body), null);
                }
                case REALTIME -> {
                    String body = renderer.render(alert.getRealtimeMessage(), values, false);
                    yield new PreviewResponse.ChannelPreview(channel, renderer.render(alert.getRealtimeTitle(), values, false),
                            body, length(body), null);
                }
            });
        }
        return new PreviewResponse(channels, validator.unknownPlaceholders(alert, type), allowed, sampleName, audience);
    }

    BulkAlert load(Long id) {
        return alerts.findById(id).orElseThrow(() -> BulkAlertException.notFound("Alert", id));
    }

    private AlertResponse changeStatus(Long id, AlertStatus target) {
        BulkAlert alert = load(id);
        scope.assertCanModify(alert.getTenantId());
        if (alert.getStatus() == AlertStatus.ARCHIVED && target != AlertStatus.ARCHIVED) {
            throw BulkAlertException.conflict("Archived alerts cannot be changed.");
        }
        alert.setStatus(target);
        alert.setNextRunAt(null);
        alert.setUpdatedBy(scope.username());
        return AlertResponse.of(alerts.save(alert), true);
    }

    /** Clear message instead of a raw unique-index error when another alert already covers the trigger. */
    private void ensureNoOtherActive(BulkAlert alert) {
        if (MANUAL.equals(alert.getAlertTypeCode())) {
            return;
        }
        alerts.findActive(alert.getTenantId(), alert.getAlertTypeCode(), alert.getDaysBefore())
                .filter(other -> !other.getIdxno().equals(alert.getIdxno()))
                .ifPresent(other -> {
                    throw BulkAlertException.conflict("Alert " + other.getAlertNo() + " '" + other.getAlertName()
                            + "' is already active for " + alert.getAlertTypeCode()
                            + (alert.getDaysBefore() == null ? "" : " (" + alert.getDaysBefore() + " days before)")
                            + ". Pause it first.");
                });
    }

    private void refreshSchedule(BulkAlert alert, BulkAlertType type) {
        alert.setNextRunAt(MANUAL.equals(type.getCode()) ? schedule.firstRun(alert, LocalDateTime.now()) : null);
    }

    private void apply(BulkAlert a, AlertRequest r) {
        a.setAlertName(r.alertName().trim());
        a.setAlertDescription(r.alertDescription());
        a.setAlertTypeCode(r.alertTypeCode().trim().toUpperCase());
        a.setSmsEnabled(Boolean.TRUE.equals(r.smsEnabled()));
        a.setEmailEnabled(Boolean.TRUE.equals(r.emailEnabled()));
        a.setRealtimeEnabled(Boolean.TRUE.equals(r.realtimeEnabled()));
        a.setSmsSetupId(r.smsSetupId());
        a.setEmailSetupId(r.emailSetupId());
        a.setSmsMessage(blankToNull(r.smsMessage()));
        a.setEmailSubject(blankToNull(r.emailSubject()));
        a.setEmailBody(blankToNull(r.emailBody()));
        a.setRealtimeTitle(blankToNull(r.realtimeTitle()));
        a.setRealtimeMessage(blankToNull(r.realtimeMessage()));
        a.setAttachmentUrl(blankToNull(r.attachmentUrl()));
        a.setRecipientTarget(r.recipientTarget() == null || r.recipientTarget().isBlank()
                ? "CUSTOMER" : r.recipientTarget().trim().toUpperCase());
        a.setExtraRecipients(blankToNull(r.extraRecipients()));
        a.setDaysBefore(r.daysBefore());
        a.setScheduleType(r.scheduleType() == null ? ScheduleType.IMMEDIATE : r.scheduleType());
        a.setScheduledAt(r.scheduledAt());
        a.setFrequencyUnit(r.frequencyUnit());
        a.setFrequencyValue(r.frequencyValue());
        a.setStartDate(r.startDate());
        a.setEndDate(r.endDate());
        a.setAudienceType(r.audienceType() == null || r.audienceType().isBlank() ? null : r.audienceType().trim().toUpperCase());
        a.setAudienceFilter(r.audienceFilter() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(r.audienceFilter()));
        if (r.maxAttempts() != null) a.setMaxAttempts(r.maxAttempts());
        if (r.retryIntervalMin() != null) a.setRetryIntervalMin(r.retryIntervalMin());
    }

    private static void copyContent(BulkAlert s, BulkAlert c) {
        c.setAlertDescription(s.getAlertDescription());
        c.setAlertTypeCode(s.getAlertTypeCode());
        c.setSmsEnabled(s.isSmsEnabled());
        c.setEmailEnabled(s.isEmailEnabled());
        c.setRealtimeEnabled(s.isRealtimeEnabled());
        c.setSmsSetupId(s.getSmsSetupId());
        c.setEmailSetupId(s.getEmailSetupId());
        c.setSmsMessage(s.getSmsMessage());
        c.setEmailSubject(s.getEmailSubject());
        c.setEmailBody(s.getEmailBody());
        c.setRealtimeTitle(s.getRealtimeTitle());
        c.setRealtimeMessage(s.getRealtimeMessage());
        c.setAttachmentUrl(s.getAttachmentUrl());
        c.setRecipientTarget(s.getRecipientTarget());
        c.setExtraRecipients(s.getExtraRecipients());
        c.setDaysBefore(s.getDaysBefore());
        c.setScheduleType(s.getScheduleType());
        c.setFrequencyUnit(s.getFrequencyUnit());
        c.setFrequencyValue(s.getFrequencyValue());
        c.setAudienceType(s.getAudienceType());
        c.setAudienceFilter(new LinkedHashMap<>(s.getAudienceFilter()));
        c.setMaxAttempts(s.getMaxAttempts());
        c.setRetryIntervalMin(s.getRetryIntervalMin());
        c.setStatus(AlertStatus.DRAFT);
    }

    private boolean canEdit(BulkAlert alert) {
        try {
            scope.assertCanModify(alert.getTenantId());
            return alert.getStatus() != AlertStatus.ARCHIVED;
        } catch (BulkAlertException e) {
            return false;
        }
    }

    private static int clamp(int size) {
        return Math.min(Math.max(size, 1), 100);
    }

    private static int length(String value) {
        return value == null ? 0 : value.length();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String truncate(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
