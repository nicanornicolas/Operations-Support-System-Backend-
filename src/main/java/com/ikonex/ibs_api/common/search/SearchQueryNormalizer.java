package com.ikonex.ibs_api.common.search;

import java.util.List;

/**
 * Classifies a raw omni-search query and produces the candidate pattern set
 * used by every category query (all patterns are fused into one PostgreSQL
 * trigram ILIKE per column, so bounding stays at per-category LIMIT).
 *
 * <ul>
 *   <li>PHONE — 9..12 digits (leading {@code +} stripped); expands to the
 *       local forms (0704… ↔ 254704…) so both storage shapes match.</li>
 *   <li>MAC — hex plus {@code :}/{@code -} separators or 12 raw hex chars;
 *       normalized into {@code AA:BB:…} and {@code AABB…} forms.</li>
 *   <li>RECEIPT — alphanumeric starting with upper-case letters (e.g.
 *       {@code QFE34…}, {@code MAN-…}); uppercased prefix match.</li>
 *   <li>TEXT — fallback fuzzy match on names/hostnames/titles.</li>
 * </ul>
 */
public final class SearchQueryNormalizer {

    public enum Kind { PHONE, MAC, RECEIPT, TEXT }

    /**
     * @param patterns candidate substrings for ILIKE containment (already
     *                 normalized: digits-only for PHONE, uppercase for MAC and
     *                 RECEIPT, raw text for TEXT). Never empty.
     */
    public record NormalizedQuery(Kind kind, List<String> patterns, String raw) {
    }

    private SearchQueryNormalizer() {
    }

    public static NormalizedQuery normalize(String query) {
        String raw = query == null ? "" : query.trim();
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("Search query must not be empty");
        }

        String withoutPlus = raw.startsWith("+") ? raw.substring(1) : raw;

        // MAC first: a separated/hex input like "c8-3a-35-11-22-33" strips to
        // 9+ digits and would otherwise be misread as a phone number.
        if (isMacLike(withoutPlus)) {
            String normalized = normalizeMac(withoutPlus);
            return new NormalizedQuery(Kind.MAC, List.of(normalized, normalized.replace(":", "")), raw);
        }

        String digitsOnly = withoutPlus.replaceAll("[^0-9]", "");
        if (digitsOnly.length() >= 9 && digitsOnly.length() <= 12) {
            return new NormalizedQuery(Kind.PHONE, phoneVariants(digitsOnly), raw);
        }

        if (looksLikeReceipt(raw)) {
            return new NormalizedQuery(Kind.RECEIPT, List.of(raw.toUpperCase()), raw);
        }

        return new NormalizedQuery(Kind.TEXT, List.of(raw), raw);
    }

    /** Digits-only variants: raw, 254-prefixed when local-form, 0-form when 254-form. */
    static List<String> phoneVariants(String digits) {
        java.util.Set<String> variants = new java.util.LinkedHashSet<>();
        variants.add(digits);
        if (digits.startsWith("0") && digits.length() >= 10) {
            variants.add("254" + digits.substring(1));
        }
        if (digits.startsWith("254") && digits.length() == 12) {
            variants.add("0" + digits.substring(3));
        }
        return List.copyOf(variants);
    }

    private static boolean isMacLike(String raw) {
        String compact = raw.replace(":", "").replace("-", "").replace(".", "").replace(" ", "");
        if (compact.length() == 12 && compact.matches("[0-9a-fA-F]{12}") && compact.matches(".*[a-fA-F].*")) {
            // At least one hex letter — a 12-digit all-numeric string is far
            // more likely a 2547… phone than a MAC.
            return true;
        }
        if (raw.contains(":") || raw.contains("-")) {
            String hexOnly = raw.replace(":", "").replace("-", "").replace(" ", "");
            return hexOnly.matches("[0-9a-fA-F]{12}");
        }
        return false;
    }

    static String normalizeMac(String raw) {
        String compact = raw.replace(":", "").replace("-", "").replace(".", "").replace(" ", "").toUpperCase();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < compact.length(); i++) {
            if (i > 0 && i % 2 == 0) {
                sb.append(':');
            }
            sb.append(compact.charAt(i));
        }
        return sb.toString();
    }

    private static boolean looksLikeReceipt(String raw) {
        if (raw.matches(".*[^A-Za-z0-9._-].*")) {
            return false;
        }
        boolean hasUpper = raw.chars().anyMatch(Character::isUpperCase);
        boolean hasLetter = raw.chars().anyMatch(Character::isLetter);
        boolean hasDigit = raw.chars().anyMatch(Character::isDigit);
        return hasUpper && hasLetter && hasDigit && raw.length() >= 5;
    }
}