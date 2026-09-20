package com.ikonex.ibs_api.settings.dto;

import java.util.List;
import java.util.Map;

/** Settings catalog payloads — additive DTOs for /api/v1/settings (Track 6 Phase 3). */
public final class SettingsDto {

    private SettingsDto() {
    }

    /** One catalog section (left stale navigation / right pane grouping). */
    public record SettingsSection(String id, String title, String description, List<SettingsEntry> entries) {
    }

    /** One navigable/previewable catalog entry backed by a panel. */
    public record SettingsEntry(String key, String title, String description, List<String> keywords, String panel) {
    }

    /** Payment-account gateway row (masked creds only — never secrets). */
    public record GatewayStatus(
            String companyCode,
            String companyName,
            String accountType,
            String provider,
            String shortCode,
            String status,
            boolean active,
            boolean useEnvBackend) {
    }

    /** Notification-provider channel row. */
    public record ProviderStatus(Long id, String name, String channel, String status, boolean active) {
    }

    /** app_settings value surfaced to the UI (secret values are masked). */
    public record AppSettingValue(
            String key,
            String value,
            String valueType,
            boolean isSecret,
            boolean configured,
            String description) {
    }

    /** Full catalog payload consumed by the two-pane settings shell. */
    public record SettingsCatalogResponse(
            List<SettingsSection> sections,
            List<GatewayStatus> gateways,
            List<ProviderStatus> providers,
            Map<String, AppSettingValue> settings,
            long generatedAtMs) {
    }

    /** PUT /items/{key} body. */
    public record SettingsPutRequest(String value) {
    }

    /** Read-only Daraja probe result. */
    public record GatewayTestResponse(boolean ok, String message, long latencyMs) {
    }
}