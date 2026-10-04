package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertOptout;
import com.ikonex.ibs_api.bulkalerts.core.exception.BulkAlertException;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertOptoutRepository;
import com.ikonex.ibs_api.bulkalerts.core.support.ContactNormalizer;
import com.ikonex.ibs_api.bulkalerts.core.web.dto.OptoutRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Marketing opt-outs per company. Purchase receipts, OTPs and reminders are never blocked. */
@Service
@RequiredArgsConstructor
public class OptoutService {

    private final BulkAlertOptoutRepository optouts;
    private final TenantScope scope;
    private final ContactNormalizer contacts;

    @Transactional(readOnly = true)
    public List<BulkAlertOptout> list(String tenantId) {
        return optouts.findByTenantIdOrderByOptedOutAtDesc(scope.operationalTenant(tenantId));
    }

    @Transactional
    public BulkAlertOptout add(OptoutRequest request) {
        String tenant = scope.operationalTenant(request.tenantId());
        String recipient = normalise(request.channel(), request.recipient());
        return optouts.findByTenantIdAndChannelAndRecipient(tenant, request.channel(), recipient).orElseGet(() -> {
            BulkAlertOptout optout = new BulkAlertOptout();
            optout.setTenantId(tenant);
            optout.setChannel(request.channel());
            optout.setRecipient(recipient);
            optout.setReason(request.reason());
            optout.setCreatedBy(scope.username());
            return optouts.save(optout);
        });
    }

    @Transactional
    public void remove(Long id) {
        BulkAlertOptout optout = optouts.findById(id).orElseThrow(() -> BulkAlertException.notFound("Opt-out", id));
        scope.assertCanModify(optout.getTenantId());
        optouts.delete(optout);
    }

    private String normalise(AlertChannel channel, String raw) {
        return switch (channel) {
            case SMS -> contacts.phone(raw).orElseThrow(() -> BulkAlertException.badRequest("Invalid phone number: " + raw));
            case EMAIL -> contacts.email(raw).orElseThrow(() -> BulkAlertException.badRequest("Invalid email address: " + raw));
            case REALTIME -> throw BulkAlertException.badRequest("In-app notifications cannot be opted out of.");
        };
    }
}
