package com.ikonex.ibs_api.common.util;

/**
 * Utility class for phone number operations
 */
public class PhoneUtil {

    /**
     * Normalizes phone numbers to 254XXXXXXXXX format.
     * Handles formats: 07XXXXXXXX, +254XXXXXXXXX, 254XXXXXXXXX. Visual separators
     * (spaces, dashes, dots, parentheses) are stripped first, so "0712 345-678" and
     * "+254 (712) 345 678" normalize to the same value. The result is not validated;
     * callers that need a strict MSISDN check it themselves (e.g. ^254[17]\d{8}$).
     *
     * @param phone the phone number to normalize
     * @return normalized phone number in 254XXXXXXXXX format, or null if input is null
     */
    public static String normalizePhone(String phone) {
        if (phone == null) {
            return null;
        }

        String clean = phone.trim().replaceAll("[\\s\\-.()]", "");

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
}
