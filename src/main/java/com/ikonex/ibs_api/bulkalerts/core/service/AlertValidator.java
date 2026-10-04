package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.domain.ScheduleType;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlert;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertType;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertSetupRepository;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertAudienceProvider;
import com.ikonex.ibs_api.bulkalerts.core.support.TemplateRenderer;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.*;

/**
 * Checks an alert before it is saved or activated.
 * <ul>
 *   <li>{@link #validateDraft} runs on every save: structural problems only, so
 *       authors can save half-finished work.</li>
 *   <li>{@link #validateForActivation} runs before activate/send: everything
 *       needed to actually deliver must be present and correct.</li>
 * </ul>
 * All problems are collected and reported together, not one at a time.
 */
@Component
@RequiredArgsConstructor
public class AlertValidator {

    private static final String MANUAL = "MANUAL";

    private final AlertTypeService types;
    private final TemplateRenderer renderer;
    private final BulkAlertSetupRepository setups;
    private final ObjectProvider<AlertAudienceProvider> audienceProvider;

    public void validateDraft(BulkAlert alert, BulkAlertType type) {
        List<String> problems = new ArrayList<>();
        checkChannelsAllowed(alert, type, problems);
        checkSetup(alert, alert.getSmsSetupId(), AlertChannel.SMS, problems);
        checkSetup(alert, alert.getEmailSetupId(), AlertChannel.EMAIL, problems);
        if (MANUAL.equals(type.getCode()) && alert.isPlatform()) {
            problems.add("Campaigns belong to a company: choose a company instead of the platform.");
        }
        throwIfAny(problems);
    }

    public void validateForActivation(BulkAlert alert, BulkAlertType type) {
        validateForActivation(alert, type, false);
    }

    /**
     * @param audienceGivenAtSend true when the recipients are supplied with the send
     *                            request, so the campaign itself needs no saved audience
     */
    public void validateForActivation(BulkAlert alert, BulkAlertType type, boolean audienceGivenAtSend) {
        List<String> problems = new ArrayList<>();
        checkChannelsAllowed(alert, type, problems);
        checkSetup(alert, alert.getSmsSetupId(), AlertChannel.SMS, problems);
        checkSetup(alert, alert.getEmailSetupId(), AlertChannel.EMAIL, problems);

        if (alert.enabledChannels().isEmpty()) {
            problems.add("Enable at least one channel (SMS, email or in-app).");
        }
        if (alert.isSmsEnabled() && isBlank(alert.getSmsMessage())) {
            problems.add("SMS is enabled but the SMS message is empty.");
        }
        if (alert.isEmailEnabled() && (isBlank(alert.getEmailSubject()) || isBlank(alert.getEmailBody()))) {
            problems.add("Email is enabled but the subject or body is empty.");
        }
        if (alert.isRealtimeEnabled() && isBlank(alert.getRealtimeMessage())) {
            problems.add("In-app notifications are enabled but the message is empty.");
        }

        checkPlaceholders(alert, type, problems);
        checkRecipients(alert, type, audienceGivenAtSend, problems);
        checkSchedule(alert, type, problems);

        if (type.getPlaceholders().contains("daysLeft") && alert.getDaysBefore() == null) {
            problems.add("Set daysBefore (how many days before expiry to send) for a " + type.getCode() + " alert.");
        }
        throwIfAny(problems);
    }

    /** Placeholders used in the templates that the trigger does not provide. */
    public List<String> unknownPlaceholders(BulkAlert alert, BulkAlertType type) {
        return renderer.unknownPlaceholders(types.allowedPlaceholders(type), enabledTemplates(alert));
    }

    private void checkPlaceholders(BulkAlert alert, BulkAlertType type, List<String> problems) {
        List<String> unknown = unknownPlaceholders(alert, type);
        if (!unknown.isEmpty()) {
            problems.add("Unknown placeholder(s): " + String.join(", ", unknown.stream().map(p -> "{{" + p + "}}").toList())
                    + ". Available for " + type.getCode() + ": " + String.join(", ", types.allowedPlaceholders(type)) + ".");
        }
    }

    private void checkChannelsAllowed(BulkAlert alert, BulkAlertType type, List<String> problems) {
        Set<String> allowed = type.allowedChannelSet();
        for (AlertChannel channel : alert.enabledChannels()) {
            if (!allowed.contains(channel.name())) {
                problems.add(type.getCode() + " alerts cannot be sent by " + channel + ". Allowed: " + allowed + ".");
            }
        }
    }

    private void checkRecipients(BulkAlert alert, BulkAlertType type, boolean audienceGivenAtSend, List<String> problems) {
        String target = alert.getRecipientTarget();
        boolean fixedList = AlertDispatcher.FIXED_LIST.equals(target);
        if (!MANUAL.equals(type.getCode()) && !fixedList && !type.availableTargetSet().contains(target)) {
            problems.add("Recipient '" + target + "' is not available for " + type.getCode()
                    + ". Choose one of " + type.availableTargetSet() + ".");
        }
        if (fixedList && AlertDispatcher.parseExtraRecipients(alert.getExtraRecipients()).isEmpty()) {
            problems.add("Recipient FIXED_LIST needs at least one phone or email in extraRecipients.");
        }
        if (MANUAL.equals(type.getCode()) && !fixedList && !audienceGivenAtSend) {
            if (isBlank(alert.getAudienceType())) {
                problems.add("Choose an audience for the campaign.");
            } else {
                AlertAudienceProvider provider = audienceProvider.getIfAvailable();
                if (provider == null) {
                    problems.add("Campaign audiences are not available in this system.");
                } else if (provider.audiences().stream().noneMatch(a -> a.code().equals(alert.getAudienceType()))) {
                    problems.add("Unknown audience '" + alert.getAudienceType() + "'.");
                }
            }
        }
    }

    private void checkSchedule(BulkAlert alert, BulkAlertType type, List<String> problems) {
        if (!MANUAL.equals(type.getCode())) {
            return; // triggered alerts send when their event happens
        }
        ScheduleType schedule = alert.getScheduleType();
        if (schedule == ScheduleType.ONE_TIME) {
            if (alert.getScheduledAt() == null) {
                problems.add("Choose the date and time for a one-time campaign.");
            } else if (alert.getScheduledAt().isBefore(LocalDateTime.now().minusMinutes(1))) {
                problems.add("The scheduled time is in the past.");
            }
        }
        if (schedule == ScheduleType.RECURRING
                && (alert.getFrequencyUnit() == null || alert.getFrequencyValue() == null || alert.getFrequencyValue() < 1)) {
            problems.add("A recurring campaign needs frequencyUnit and a frequencyValue of at least 1.");
        }
        if (alert.getStartDate() != null && alert.getEndDate() != null && alert.getEndDate().isBefore(alert.getStartDate())) {
            problems.add("endDate is before startDate.");
        }
    }

    private void checkSetup(BulkAlert alert, Long setupId, AlertChannel channel, List<String> problems) {
        if (setupId == null) {
            return;
        }
        Optional<BulkAlertSetup> setup = setups.findById(setupId);
        if (setup.isEmpty()) {
            problems.add(channel + " setup " + setupId + " does not exist.");
            return;
        }
        BulkAlertSetup s = setup.get();
        if (s.getChannel() != channel) {
            problems.add("Setup " + setupId + " is a " + s.getChannel() + " setup, not " + channel + ".");
        }
        if (!s.isActive()) {
            problems.add(channel + " setup '" + s.getName() + "' is inactive.");
        }
        if (s.getTenantId() != null && !Objects.equals(s.getTenantId(), alert.getTenantId())) {
            problems.add(channel + " setup '" + s.getName() + "' belongs to another company.");
        }
    }

    private static String[] enabledTemplates(BulkAlert a) {
        List<String> templates = new ArrayList<>();
        if (a.isSmsEnabled()) templates.add(a.getSmsMessage());
        if (a.isEmailEnabled()) {
            templates.add(a.getEmailSubject());
            templates.add(a.getEmailBody());
        }
        if (a.isRealtimeEnabled()) {
            templates.add(a.getRealtimeTitle());
            templates.add(a.getRealtimeMessage());
        }
        return templates.toArray(String[]::new);
    }

    private static void throwIfAny(List<String> problems) {
        if (!problems.isEmpty()) {
            throw BulkAlertException.validation(problems);
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
