package com.ikonex.ibs_api.bulkalerts.core.service;

import com.ikonex.ibs_api.bulkalerts.core.domain.AlertChannel;
import com.ikonex.ibs_api.bulkalerts.core.entity.BulkAlertSetup;
import com.ikonex.ibs_api.bulkalerts.core.repository.BulkAlertSetupRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Objects;
import java.util.Optional;

/**
 * Chooses which credentials send a message:
 * <ol>
 *   <li>the setup the alert explicitly selected, if it is active, on the right
 *       channel, and owned by the same tenant or the platform;</li>
 *   <li>otherwise the tenant's own active default for the channel;</li>
 *   <li>otherwise the platform (Ikonex) default.</li>
 * </ol>
 * Example: a hotspot bought on company A's network sends from company A's
 * sender ID; if company A has no SMS setup it sends from Ikonex's.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SetupResolver {

    private final BulkAlertSetupRepository setups;

    /** The chosen setup and whether it came from the platform fallback. */
    public record Resolved(BulkAlertSetup setup, boolean platformFallback) {
    }

    public Optional<Resolved> resolve(String tenantId, AlertChannel channel, Long preferredSetupId) {
        if (!channel.requiresSetup()) {
            return Optional.empty();
        }
        if (preferredSetupId != null) {
            Optional<BulkAlertSetup> preferred = setups.findById(preferredSetupId)
                    .filter(BulkAlertSetup::isActive)
                    .filter(s -> s.getChannel() == channel)
                    .filter(s -> s.getTenantId() == null || Objects.equals(s.getTenantId(), tenantId));
            if (preferred.isPresent()) {
                return preferred.map(s -> new Resolved(s, s.isPlatform() && tenantId != null));
            }
            log.warn("[BulkAlerts] Selected {} setup {} is unavailable for tenant {}; using the default instead.",
                    channel, preferredSetupId, tenantId);
        }
        if (tenantId != null) {
            Optional<BulkAlertSetup> own = setups
                    .findFirstByTenantIdAndChannelAndDefaultSetupTrueAndActiveTrue(tenantId, channel);
            if (own.isPresent()) {
                return own.map(s -> new Resolved(s, false));
            }
        }
        return setups.findFirstByTenantIdIsNullAndChannelAndDefaultSetupTrueAndActiveTrue(channel)
                .map(s -> new Resolved(s, tenantId != null));
    }

    /** Human-readable reason used when nothing could be resolved. */
    public static String noSetupReason(String tenantId, AlertChannel channel) {
        return tenantId == null
                ? "No active " + channel + " setup is configured for the platform."
                : "No active " + channel + " setup for company " + tenantId + " and no platform default.";
    }
}
