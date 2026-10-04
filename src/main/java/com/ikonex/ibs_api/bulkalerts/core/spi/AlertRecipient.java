package com.ikonex.ibs_api.bulkalerts.core.spi;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One person to notify, with the contact details read from the host system's
 * own records (e.g. hotspot_session.client_phone) and any per-recipient
 * placeholder values such as {{customerName}}.
 *
 * @param userRef host user reference for the realtime inbox (IBS: username); may be null
 */
public record AlertRecipient(
        String name,
        String phone,
        String email,
        String userRef,
        Map<String, String> variables) {

    public AlertRecipient {
        variables = variables == null ? Map.of() : Map.copyOf(withoutNullValues(variables));
    }

    public static AlertRecipient of(String name, String phone, String email, String userRef) {
        return new AlertRecipient(name, phone, email, userRef, Map.of());
    }

    public static AlertRecipient phoneOnly(String name, String phone) {
        return of(name, phone, null, null);
    }

    public static AlertRecipient emailOnly(String email) {
        return of(null, null, email, null);
    }

    private static Map<String, String> withoutNullValues(Map<String, String> source) {
        Map<String, String> copy = new LinkedHashMap<>();
        source.forEach((k, v) -> {
            if (k != null && v != null) {
                copy.put(k, v);
            }
        });
        return copy;
    }
}
