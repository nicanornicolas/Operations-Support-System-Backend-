package com.ikonex.ibs_api.common.util;

/**
 * Utility class for phone number operations
 */
public class PhoneUtil {

    /**
     * Normalizes phone numbers to 254XXXXXXXXX format.
     * Handles formats: 07XXXXXXXX, +254XXXXXXXXX, 254XXXXXXXXX
     * <p>
     * Behaviour is unchanged on purpose: existing rows (hotspot sessions, device
     * history, users) were written with this exact normalization and are looked up
     * by equality. Use {@link #normalizeLenient} where separators must be ignored.
     *
     * @param phone the phone number to normalize
     * @return normalized phone number in 254XXXXXXXXX format, or null if input is null
     */
    public static String normalizePhone(String phone) {
        if (phone == null) {
            return null;
        }

        String clean = phone.trim();

        if (clean.startsWith("254")) {
            return clean;
        }
        if (clean.startsWith("+254")) {
            return clean.substring(1);
        }
        if (clean.startsWith("0")) {
            return "254" + clean.substring(1);
        }

        return clean;
    }

    /**
     * Like {@link #normalizePhone} but first strips visual separators (spaces,
     * dashes, dots, parentheses), so "0712 345-678" and "+254 (712) 345 678" both
     * become 254712345678. Opt-in (TV flow, orphan callback evidence); stored values
     * must be compared with the same rule on both sides (see
     * CustomerUserRepository#findByNormalizedPhone). Not validated.
     */
    public static String normalizeLenient(String phone) {
        if (phone == null) {
            return null;
        }
        return normalizePhone(phone.trim().replaceAll("[\\s\\-.()]", ""));
    }
}
