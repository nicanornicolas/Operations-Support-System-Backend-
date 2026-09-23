package com.ikonex.ibs_api.settings.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.notification.entity.NotificationProvider;
import com.ikonex.ibs_api.notification.repository.NotificationProviderRepository;
import com.ikonex.ibs_api.paymentintegration.service.MpesaService;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.settings.dto.SettingsDto;
import com.ikonex.ibs_api.settings.entity.SystemSetting;
import com.ikonex.ibs_api.settings.repository.SystemSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Aggregates the two-pane settings catalog from the REAL sources
 * (payment_accounts, notification_providers, app_settings) with secret values
 * masked, plus an additive key-value store for settings that have no other home.
 * Mutations NEVER touch the M-Pesa/GL surface — gateway and provider edits keep
 * flowing through their existing endpoints (now step-up gated).
 */
@Service
@RequiredArgsConstructor
public class SettingsCatalogService {

    private final SystemSettingRepository systemSettingRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final NotificationProviderRepository notificationProviderRepository;
    private final AesEncryptionUtil aesEncryptionUtil;
    private final MpesaService mpesaService;

    @Value("${mpesa.consumer-key:}")
    private String envConsumerKey;

    @Transactional(readOnly = true)
    public SettingsDto.SettingsCatalogResponse catalog() {
        List<SettingsDto.SettingsSection> sections = staticSections();
        List<SettingsDto.GatewayStatus> gateways = buildGateways();
        List<SettingsDto.ProviderStatus> providers = buildProviders();
        Map<String, SettingsDto.AppSettingValue> settings = buildSettings();
        return new SettingsDto.SettingsCatalogResponse(
                sections, gateways, providers, settings, System.currentTimeMillis());
    }

    @Transactional(readOnly = true)
    public SettingsDto.AppSettingValue item(String key) {
        return systemSettingRepository.findById(key)
                .map(this::toValue)
                .orElseThrow(() -> new ApiException("Setting not found: " + key, HttpStatus.NOT_FOUND));
    }

    @Transactional
    public SettingsDto.AppSettingValue update(String key, String rawValue) {
        if (key == null || key.isBlank()) {
            throw new ApiException("Setting key is required", HttpStatus.BAD_REQUEST);
        }
        String value = rawValue == null ? "" : rawValue;
        SystemSetting setting = systemSettingRepository.findById(key)
                .orElseThrow(() -> new ApiException("Setting not found: " + key, HttpStatus.NOT_FOUND));

        validateValue(setting.getValueType(), value, key);

        String stored = setting.getIsSecret() && !value.isBlank()
                ? aesEncryptionUtil.encrypt(value)
                : value;
        setting.setValue(stored);
        setting.setUpdatedBy(SecurityUtils.getCurrentUsername());
        SystemSetting saved = systemSettingRepository.save(setting);
        return toValue(saved);
    }

    @Transactional(readOnly = true)
    public SettingsDto.GatewayTestResponse testDaraja(String companyCode) {
        long started = System.nanoTime();
        try {
            mpesaService.getAccessTokenForCompany(companyCode);
            long latencyMs = (System.nanoTime() - started) / 1_000_000L;
            return new SettingsDto.GatewayTestResponse(true, "M-Pesa connectivity OK for " + companyCode, latencyMs);
        } catch (RuntimeException e) {
            long latencyMs = (System.nanoTime() - started) / 1_000_000L;
            String reason = e.getMessage() == null ? "Unknown Daraja error" : e.getMessage();
            if (reason.contains("consumer key") || reason.toLowerCase().contains("missing")) {
                reason = "Not configured: M-Pesa credentials are missing for " + (companyCode == null ? "default" : companyCode);
            }
            return new SettingsDto.GatewayTestResponse(false, reason, latencyMs);
        }
    }

    // ----------------------------------------------------------------

private List<SettingsDto.SettingsSection> staticSections() {
        return List.of(
                new SettingsDto.SettingsSection("network", "Network", "Topology, domains and portal surfaces", List.of(
                        new SettingsDto.SettingsEntry("network.domain-dns", "Domain & DNS", "Custom domains and branding (companies)", List.of("domain", "dns", "branding", "subdomain"), "networking/domain"),
                        new SettingsDto.SettingsEntry("network.pppoe-fup", "PPPoE & FUP", "Package plans and fair-usage policy", List.of("pppoe", "fup", "packages", "bandwidth"), "networking/pppoe"),
                        new SettingsDto.SettingsEntry("network.captive-portal", "Hotspot Captive Portal", "Landing page and voucher surface", List.of("hotspot", "captive", "portal", "voucher"), "networking/captive")
                )),
                new SettingsDto.SettingsSection("billing", "Billing & Messaging", "Gateways, SMS and templates", List.of(
                        new SettingsDto.SettingsEntry("billing.gateways", "Payments & Gateways", "M-Pesa / payment accounts and Daraja test", List.of("mpesa", "daraja", "gateway", "payment", "stk"), "billing/gateways"),
                        new SettingsDto.SettingsEntry("billing.sms", "SMS Providers", "Channels and provider credentials", List.of("sms", "africa", "talking", "provider", "channel"), "billing/sms"),
                        new SettingsDto.SettingsEntry("billing.templates", "Message Templates", "SMS notification copy (follow-up)", List.of("template", "sms", "message"), "billing/templates")
                )),
                new SettingsDto.SettingsSection("policies", "Notifications & Policies", "Alerts and operational defaults", List.of(
                        new SettingsDto.SettingsEntry("operator-alerts", "Operator Alerts", "Alert channels (existing settings/alerts surface)", List.of("alerts", "whatsapp", "notify", "operator"), "policies/alerts"),
                        new SettingsDto.SettingsEntry("outage.compensation.notify-by-default", "Outage Compensation Rules", "Default SMS notification for bulk compensation", List.of("outage", "compensation", "credit", "bonus", "extend"), "policies/compensation")
                )),
                new SettingsDto.SettingsSection("integrations", "Integrations", "Developer surfaces and webhooks", List.of(
                        new SettingsDto.SettingsEntry("integrations.developer-api", "Developer API", "Swagger open API documentation", List.of("api", "swagger", "token", "developer"), "integrations/api"),
                        new SettingsDto.SettingsEntry("integrations.webhooks", "Webhooks", "Inbound notification endpoints (app_settings store)", List.of("webhook", "callback"), "integrations/webhooks")
                )),
                new SettingsDto.SettingsSection("security", "Account & Security", "Profile and second factor", List.of(
                        new SettingsDto.SettingsEntry("security.profile", "Profile", "Operator profile details (existing surface)", List.of("profile", "user"), "security/profile"),
                        new SettingsDto.SettingsEntry("security.password", "Password & 2FA", "Change password and MFA (existing surface)", List.of("password", "two-factor", "2fa", "mfa"), "security/password")
                ))
        );
    }

    private List<SettingsDto.GatewayStatus> buildGateways() {
        List<SettingsDto.GatewayStatus> result = new java.util.ArrayList<>();
        for (PaymentAccount account : paymentAccountRepository.findAll()) {
            boolean active = Boolean.TRUE.equals(account.getIsActive());
            result.add(new SettingsDto.GatewayStatus(
                    account.getCompany() == null || account.getCompany().getCode() == null
                            ? "?" : account.getCompany().getCode(),
                    account.getCompany() == null || account.getCompany().getName() == null
                            ? "?" : account.getCompany().getName(),
                    account.getAccountType() == null ? "?" : account.getAccountType().name(),
                    account.getProvider(),
                    account.getShortCode(),
                    active ? "Configured" : "Inactive",
                    active,
                    false));
        }
        return result;
    }

    private List<SettingsDto.ProviderStatus> buildProviders() {
        return notificationProviderRepository.findAll().stream()
                .map(p -> {
                    boolean active = Boolean.TRUE.equals(p.getIsActive());
                    return new SettingsDto.ProviderStatus(
                            p.getIdxno(),
                            p.getProviderName(),
                            p.getChannel(),
                            active ? "Connected" : "Inactive",
                            active);
                })
                .toList();
    }

    private Map<String, SettingsDto.AppSettingValue> buildSettings() {
        Map<String, SettingsDto.AppSettingValue> result = new LinkedHashMap<>();
        for (SystemSetting setting : systemSettingRepository.findAll()) {
            result.put(setting.getKey(), toValue(setting));
        }
        return result;
    }

    private SettingsDto.AppSettingValue toValue(SystemSetting setting) {
        boolean secret = Boolean.TRUE.equals(setting.getIsSecret());
        String stored = setting.getValue();
        String shown;
        if (secret) {
            shown = stored == null || stored.isBlank()
                    ? null
                    : maskSecret(stored);
        } else {
            shown = stored;
        }
        return new SettingsDto.AppSettingValue(
                setting.getKey(),
                shown,
                setting.getValueType(),
                secret,
                stored != null && !stored.isBlank(),
                setting.getDescription());
    }

    private String maskSecret(String encrypted) {
        try {
            String plain = aesEncryptionUtil.decrypt(encrypted);
            if (plain != null && plain.length() >= 4) {
                return "••••••••" + plain.substring(plain.length() - 4);
            }
            return "••••••••";
        } catch (Exception e) {
            return "••••••••";
        }
    }

    private void validateValue(String valueType, String value, String key) {
        String type = valueType == null ? "STRING" : valueType.toUpperCase();
        switch (type) {
            case "BOOL" -> {
                if (!"true".equalsIgnoreCase(value) && !"false".equalsIgnoreCase(value)) {
                    throw new ApiException("Setting '" + key + "' expects true or false", HttpStatus.BAD_REQUEST);
                }
            }
            case "INT" -> {
                try {
                    Long.parseLong(value.trim());
                } catch (NumberFormatException e) {
                    throw new ApiException("Setting '" + key + "' expects an integer", HttpStatus.BAD_REQUEST);
                }
            }
            default -> {
                if (value.isBlank()) {
                    throw new ApiException("Setting '" + key + "' cannot be empty", HttpStatus.BAD_REQUEST);
                }
            }
        }
    }
}