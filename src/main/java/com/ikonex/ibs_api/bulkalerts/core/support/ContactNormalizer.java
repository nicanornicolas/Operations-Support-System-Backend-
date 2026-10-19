package com.ikonex.ibs_api.bulkalerts.core.support;

import com.ikonex.ibs_api.bulkalerts.core.config.BulkAlertProperties;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Normalises contact details so the same person is recognised however their
 * number was typed (0712..., +254712..., 254712..., 712...), and so opt-outs
 * and idempotency match reliably.
 */
@Component
public class ContactNormalizer {

    private static final Pattern NON_DIGITS = Pattern.compile("\\D");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final String countryCode;

    public ContactNormalizer(BulkAlertProperties properties) {
        this.countryCode = NON_DIGITS.matcher(properties.getDefaultCountryCode()).replaceAll("");
    }

    /** International digits without '+', e.g. 254712345678; empty when not a plausible mobile number. */
    public Optional<String> phone(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String digits = NON_DIGITS.matcher(raw.trim()).replaceAll("");
        if (digits.startsWith("00")) {
            digits = digits.substring(2);
        }
        if (digits.startsWith("0") && digits.length() == 10) {
            digits = countryCode + digits.substring(1);
        } else if (digits.length() == 9 && !digits.startsWith(countryCode)) {
            digits = countryCode + digits;
        }
        return digits.length() >= 10 && digits.length() <= 15 ? Optional.of(digits) : Optional.empty();
    }

    public Optional<String> email(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String email = raw.trim().toLowerCase(Locale.ROOT);
        return EMAIL.matcher(email).matches() ? Optional.of(email) : Optional.empty();
    }

    /** Masks a phone for logs: 2547****1501. */
    public static String maskPhone(String phone) {
        if (phone == null || phone.length() < 8) {
            return phone;
        }
        return phone.substring(0, 4) + "****" + phone.substring(phone.length() - 4);
    }
}
