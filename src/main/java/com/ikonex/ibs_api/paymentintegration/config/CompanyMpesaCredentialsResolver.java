package com.ikonex.ibs_api.paymentintegration.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Resolves company-specific M-Pesa credentials from environment variables
 * as the fallback tier below the {@code payment_accounts} table.
 *
 * Variables (per company):
 *   MPESA_{BEESMART,BEDAK,ADRINOLD}_SHORTCODE
 *   MPESA_{BEESMART,BEDAK,ADRINOLD}_PASSKEY
 *   MPESA_{BEESMART,BEDAK,ADRINOLD}_CONSUMER_KEY
 *   MPESA_{BEESMART,BEDAK,ADRINOLD}_CONSUMER_SECRET
 *
 * Placeholder values (blank, too short, or matching your/place/xxx) are
 * treated as absent so unconfigured companies are never seeded with garbage.
 */
@Slf4j
@Component
public class CompanyMpesaCredentialsResolver {

    private final String beesmartShortcode;
    private final String beesmartPasskey;
    private final String beesmartConsumerKey;
    private final String beesmartConsumerSecret;

    private final String bedakShortcode;
    private final String bedakPasskey;
    private final String bedakConsumerKey;
    private final String bedakConsumerSecret;

    private final String adrinoldShortcode;
    private final String adrinoldPasskey;
    private final String adrinoldConsumerKey;
    private final String adrinoldConsumerSecret;

    public CompanyMpesaCredentialsResolver(
            @Value("${MPESA_BEESMART_SHORTCODE:}") String beesmartShortcode,
            @Value("${MPESA_BEESMART_PASSKEY:}") String beesmartPasskey,
            @Value("${MPESA_BEESMART_CONSUMER_KEY:}") String beesmartConsumerKey,
            @Value("${MPESA_BEESMART_CONSUMER_SECRET:}") String beesmartConsumerSecret,
            @Value("${MPESA_BEDAK_SHORTCODE:}") String bedakShortcode,
            @Value("${MPESA_BEDAK_PASSKEY:}") String bedakPasskey,
            @Value("${MPESA_BEDAK_CONSUMER_KEY:}") String bedakConsumerKey,
            @Value("${MPESA_BEDAK_CONSUMER_SECRET:}") String bedakConsumerSecret,
            @Value("${MPESA_ADRINOLD_SHORTCODE:}") String adrinoldShortcode,
            @Value("${MPESA_ADRINOLD_PASSKEY:}") String adrinoldPasskey,
            @Value("${MPESA_ADRINOLD_CONSUMER_KEY:}") String adrinoldConsumerKey,
            @Value("${MPESA_ADRINOLD_CONSUMER_SECRET:}") String adrinoldConsumerSecret) {
        this.beesmartShortcode = beesmartShortcode;
        this.beesmartPasskey = beesmartPasskey;
        this.beesmartConsumerKey = beesmartConsumerKey;
        this.beesmartConsumerSecret = beesmartConsumerSecret;
        this.bedakShortcode = bedakShortcode;
        this.bedakPasskey = bedakPasskey;
        this.bedakConsumerKey = bedakConsumerKey;
        this.bedakConsumerSecret = bedakConsumerSecret;
        this.adrinoldShortcode = adrinoldShortcode;
        this.adrinoldPasskey = adrinoldPasskey;
        this.adrinoldConsumerKey = adrinoldConsumerKey;
        this.adrinoldConsumerSecret = adrinoldConsumerSecret;
    }

    /**
     * Blueprint 13.12: the env tier is a migration aid only. When disabled,
     * payment flows use DB payment accounts exclusively (fail closed otherwise).
     * Seeding ({@link CompanyPaymentAccountSeeder}) is unaffected by this flag.
     */
    @Value("${mpesa.legacy-env-fallback.enabled:true}")
    private boolean legacyEnvFallbackEnabled = true;

    private final AtomicLong legacyEnvFallbackUses = new AtomicLong();

    public boolean isLegacyEnvFallbackEnabled() {
        return legacyEnvFallbackEnabled;
    }

    /**
     * Record that a live payment flow was served from env credentials. Removal of
     * the env tier is gated on this staying at zero in production.
     */
    public long recordLegacyEnvFallbackUse(String companyCode) {
        long total = legacyEnvFallbackUses.incrementAndGet();
        log.warn("LEGACY_ENV_FALLBACK_USED company={} totalSinceStartup={} — add a payment_accounts row "
                + "for this company; the MPESA_<COMPANY>_* env tier is scheduled for removal.", companyCode, total);
        return total;
    }

    public long getLegacyEnvFallbackUses() {
        return legacyEnvFallbackUses.get();
    }

    /** Immutable, validated per-company credential set (account type PAYBILL). */
    public record EnvMpesaCredentials(String shortCode, String consumerKey, String consumerSecret, String passkey) {
    }

    /**
     * Resolve credentials for a company code (any canonical spelling:
     * "CMP-BSM-001", "BEESMART", "BSM", ...). Empty when the company is
     * unconfigured or holds only placeholder values.
     */
    public Optional<EnvMpesaCredentials> forCompany(String companyCode) {
        if (companyCode == null || companyCode.isBlank()) {
            return Optional.empty();
        }
        String normalized = companyCode.toUpperCase();
        if (normalized.contains("BSM") || normalized.contains("BEESMART")) {
            return build(beesmartShortcode, beesmartConsumerKey, beesmartConsumerSecret, beesmartPasskey);
        }
        if (normalized.contains("ADR") || normalized.contains("ADRINOLD")) {
            return build(adrinoldShortcode, adrinoldConsumerKey, adrinoldConsumerSecret, adrinoldPasskey);
        }
        if (normalized.contains("BDK") || normalized.contains("BEDAK")) {
            return build(bedakShortcode, bedakConsumerKey, bedakConsumerSecret, bedakPasskey);
        }
        return Optional.empty();
    }

    private Optional<EnvMpesaCredentials> build(String shortcode, String consumerKey,
                                                String consumerSecret, String passkey) {
        if (!isReal(shortcode) || !isReal(consumerKey) || !isReal(consumerSecret) || !isReal(passkey)) {
            return Optional.empty();
        }
        return Optional.of(new EnvMpesaCredentials(shortcode.trim(), consumerKey.trim(),
                consumerSecret.trim(), passkey.trim()));
    }

    private boolean isReal(String value) {
        if (value == null || value.isBlank() || value.trim().length() < 6) {
            return false;
        }
        return !value.matches("(?i).*(your|place|xxx).*");
    }
}