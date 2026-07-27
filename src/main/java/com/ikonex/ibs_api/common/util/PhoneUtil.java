package com.ikonex.ibs_api.common.util;

/**
 * Utility class for phone number operations
 */
public class PhoneUtil {

    /**
     * Normalizes phone numbers to 254XXXXXXXXX format.
     * Handles formats: 07XXXXXXXX, +254XXXXXXXXX, 254XXXXXXXXX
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
            return "0" + clean.substring(4);
        }
        if (clean.startsWith("0")) {
            return "254" + clean.substring(1);
        }

        return clean;
    }
}
