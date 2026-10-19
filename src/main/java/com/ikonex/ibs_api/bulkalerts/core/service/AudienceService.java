package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.config.BulkAlertProperties;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertAudienceProvider;
import com.ikonex.ibs_api.bulkalerts.core.spi.AlertRecipient;
import com.ikonex.ibs_api.bulkalerts.core.support.ContactNormalizer;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.AudiencePreviewResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Wraps the host's AudienceProvider with limits, masking and friendly errors. */
@Service
@RequiredArgsConstructor
public class AudienceService {

    private static final int SAMPLE_SIZE = 5;

    private final ObjectProvider<AlertAudienceProvider> provider;
    private final ContactNormalizer contacts;
    private final BulkAlertProperties properties;

    public List<AlertAudienceProvider.AudienceDefinition> definitions() {
        AlertAudienceProvider p = provider.getIfAvailable();
        return p == null ? List.of() : p.audiences();
    }

    public AudiencePreviewResponse preview(String tenantId, String audienceType, Map<String, Object> filter) {
        int max = properties.getCampaign().getMaxRecipients();
        List<AlertRecipient> recipients = resolve(tenantId, audienceType, filter, max + 1);
        long total = recipients.size() > max ? count(tenantId, audienceType, filter) : recipients.size();
        long withPhone = recipients.stream().filter(r -> contacts.phone(r.phone()).isPresent()).count();
        long withEmail = recipients.stream().filter(r -> contacts.email(r.email()).isPresent()).count();
        long withUser = recipients.stream().filter(r -> r.userRef() != null && !r.userRef().isBlank()).count();
        List<AudiencePreviewResponse.Sample> sample = recipients.stream().limit(SAMPLE_SIZE)
                .map(r -> new AudiencePreviewResponse.Sample(r.name(),
                        contacts.phone(r.phone()).map(ContactNormalizer::maskPhone).orElse(null),
                        contacts.email(r.email()).orElse(null)))
                .toList();
        return new AudiencePreviewResponse(audienceType, total, withPhone, withEmail, withUser, sample);
    }

    public Optional<AlertRecipient> first(String tenantId, String audienceType, Map<String, Object> filter) {
        return resolve(tenantId, audienceType, filter, 1).stream().findFirst();
    }

    /** All recipients of a segment, refusing segments larger than the configured cap. */
    public List<AlertRecipient> resolveForSend(String tenantId, String audienceType, Map<String, Object> filter) {
        int max = properties.getCampaign().getMaxRecipients();
        List<AlertRecipient> recipients = resolve(tenantId, audienceType, filter, max + 1);
        if (recipients.size() > max) {
            throw BulkAlertException.badRequest("This audience has more than " + max
                    + " recipients. Narrow it with a filter, or raise bulkalerts.campaign.max-recipients.");
        }
        return recipients;
    }

    private List<AlertRecipient> resolve(String tenantId, String audienceType, Map<String, Object> filter, int limit) {
        AlertAudienceProvider p = requireProvider();
        try {
            return p.resolve(tenantId, audienceType, filter == null ? Map.of() : filter, limit);
        } catch (IllegalArgumentException e) {
            throw BulkAlertException.badRequest(e.getMessage());
        } catch (DataAccessException e) {
            throw BulkAlertException.unavailable("AUDIENCE_UNAVAILABLE", "Could not load the audience right now. Try again shortly.");
        }
    }

    private long count(String tenantId, String audienceType, Map<String, Object> filter) {
        try {
            return requireProvider().count(tenantId, audienceType, filter == null ? Map.of() : filter);
        } catch (IllegalArgumentException e) {
            throw BulkAlertException.badRequest(e.getMessage());
        }
    }

    private AlertAudienceProvider requireProvider() {
        AlertAudienceProvider p = provider.getIfAvailable();
        if (p == null) {
            throw BulkAlertException.badRequest("Campaign audiences are not available in this system.");
        }
        return p;
    }
}
