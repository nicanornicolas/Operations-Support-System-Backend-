package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Standardized router asset-code engine.
 *
 * Canonical form: {@code RTR-<COMPANY>[-<SUBLOCATION>]-<LETTER>}
 *     e.g. RTR-BSM-A          (Beesmart, central hub, unit A)
 *          RTR-ADR-UKD-A      (Adrinold → Ukunda, unit A)
 *          RTR-BDK-MSA-A      (Bedak → Mombasa, unit A)
 *
 * Rules:
 *   - COMPANY  = curated abbreviation from the company code
 *                ("CMP-BSM-001"/"BEESMART"/"BSM" → "BSM",
 *                 "CMP-BDK-001"/"BEDAK"/"BDK"   → "BDK",
 *                 "CMP-ADR-001"/"ADRINOLD"/"ADR" → "ADR").
 *   - SUBLOCATION = curated abbreviation of the Location (sub-location) name
 *                ("Ukunda" → "UKD", "Mombasa" → "MSA", "Likoni" → "LIK").
 *                Omitted when the company operates a single central hub (Beesmart).
 *   - LETTER  = next free capital letter (A, B, C, ...) under the computed
 *                prefix, derived from existing router inventory (collision-safe).
 *
 * An operator-supplied routerName that already looks like an asset code
 * (new letter-suffix form or the legacy 3-digit form) is accepted verbatim.
 */
@Component
public class RouterNamingService {

    private static final Pattern ASSET_CODE =
            Pattern.compile("^RTR-[A-Z0-9]{1,4}(-[A-Z0-9]{1,4})?-[A-Z]$", Pattern.CASE_INSENSITIVE);

    private static final Pattern LEGACY_ASSET_CODE =
            Pattern.compile("^RTR-[A-Z0-9]{1,4}-[A-Z0-9]{1,4}-(\\d{3})$", Pattern.CASE_INSENSITIVE);

    /**
     * Mint the next collision-safe CPE asset code under a parent NAS asset:
     * {@code CPE-<NAS_ASSET>-<LETTERS>} e.g. {@code CPE-RTR-BDK-MSA-A-A}.
     * Letters roll over base-26 (A..Z, AA, AB, ...) so uniqueness holds past 26.
     */
    public String generateCpeAssetCode(String parentAssetName, List<NetworkRouter> existing) {
        String base = parentAssetName == null || parentAssetName.isBlank()
                ? "RTR-UNREG"
                : parentAssetName.trim().toUpperCase(Locale.ROOT);
        String prefix = "CPE-" + base + "-";

        int maxIndex = -1;
        if (existing != null) {
            for (NetworkRouter router : existing) {
                String name = router.getName();
                if (name == null) continue;
                String upper = name.toUpperCase(Locale.ROOT);
                if (upper.startsWith(prefix)) {
                    int idx = lettersToIndex(upper.substring(prefix.length()));
                    if (idx >= 0) maxIndex = Math.max(maxIndex, idx);
                }
            }
        }

        return prefix + indexToLetters(maxIndex + 1);
    }

    private static String indexToLetters(int index) {
        if (index < 0) index = 0;
        StringBuilder sb = new StringBuilder();
        int value = index;
        do {
            value--;
            sb.append((char) ('A' + (value % 26)));
            value /= 26;
        } while (value > 0);
        return sb.reverse().toString();
    }

    private static int lettersToIndex(String letters) {
        if (letters == null || letters.isEmpty()) return -1;
        int result = 0;
        for (int i = 0; i < letters.length(); i++) {
            char c = letters.charAt(i);
            if (c < 'A' || c > 'Z') return -1;
            result = result * 26 + (c - 'A' + 1);
        }
        return result - 1;
    }

    /** Curated company abbreviation from an arbitrary company code. */
    public String companyAbbreviation(String companyCode) {
        if (companyCode == null || companyCode.isBlank()) return "BDK";
        String normalized = companyCode.toUpperCase(Locale.ROOT);
        // CMP-BST-001 is BeeSmart's company code since the old CMP-BSM-001 was retired.
        if (normalized.contains("BSM") || normalized.contains("BST") || normalized.contains("BEESMART")) return "BSM";
        if (normalized.contains("ADR") || normalized.contains("ADRINOLD")) return "ADR";
        if (normalized.contains("BDK") || normalized.contains("BEDAK")) return "BDK";
        String cleaned = normalized.replaceAll("[^A-Z0-9]", "");
        return cleaned.isEmpty() ? "BDK" : cleaned.substring(0, Math.min(3, cleaned.length()));
    }

    /** Curated sub-location abbreviation from a Location (sub-location) name. */
    public String subLocationAbbreviation(String subLocationName) {
        if (subLocationName == null || subLocationName.isBlank()) return null;
        String normalized = subLocationName.toUpperCase(Locale.ROOT);
        if (normalized.contains("UKUNDA")) return "UKD";
        if (normalized.contains("MOMBASA")) return "MSA";
        if (normalized.contains("LIKONI")) return "LIK";
        String cleaned = normalized.replaceAll("[^A-Z0-9]", "");
        return cleaned.isEmpty() ? null : cleaned.substring(0, Math.min(3, cleaned.length()));
    }

    /** Human-readable company display name from a company code. */
    public String companyDisplayName(String companyCode) {
        return switch (companyAbbreviation(companyCode)) {
            case "BSM" -> "Beesmart";
            case "ADR" -> "Adrinold";
            default -> "Bedak";
        };
    }

    /** Human-readable display name: "Beesmart-A", "Adrinold Ukunda A", ... */
    public String displayName(String companyCode, String subLocationName, String suffixLetter) {
        String company = companyDisplayName(companyCode);
        String letter = suffixLetter != null && !suffixLetter.isBlank() ? suffixLetter : "A";
        String sub = subLocationName != null && !subLocationName.isBlank()
                ? subLocationName.trim() + " "
                : "";
        return sub.isEmpty() ? company + "-" + letter : company + " " + sub + letter;
    }

    /**
     * Compute the final asset code for a router being onboarded.
     *
     * @param routerName      optional operator-supplied asset code or friendly identity
     * @param companyCode     optional company code (e.g. "CMP-BDK-001", "BDK")
     * @param subLocationName the target Location (sub-location) name
     * @param existing        current router inventory (used for letter allocation)
     * @return a unique, standardized asset code for this router
     */
    public String generateAssetCode(String routerName, String companyCode, String subLocationName,
                                    List<NetworkRouter> existing) {
        if (routerName != null && !routerName.isBlank()) {
            String upper = routerName.toUpperCase(Locale.ROOT);
            if (ASSET_CODE.matcher(upper).matches() || LEGACY_ASSET_CODE.matcher(upper).matches()) {
                return upper;
            }
        }

        String co = companyAbbreviation(companyCode);
        String sub = "BSM".equals(co) ? null : subLocationAbbreviation(subLocationName);
        String prefix = "RTR-" + co + (sub != null ? "-" + sub : "") + "-";

        int nextLetter = 0;
        if (existing != null) {
            for (NetworkRouter router : existing) {
                String name = router.getName();
                if (name == null) continue;
                String upper = name.toUpperCase(Locale.ROOT);
                if (upper.startsWith(prefix)) {
                    String tail = upper.substring(prefix.length());
                    if (tail.matches("[A-Z]")) {
                        nextLetter = Math.max(nextLetter, tail.charAt(0) - 'A' + 1);
                    }
                }
            }
        }

        return prefix + (char) ('A' + nextLetter);
    }

    /** Human-readable friendly label derived from optional operator identity + location. */
    public String friendlyLabel(String routerName, String companyCode, String subLocationName, String suffixLetter) {
        if (routerName != null && !routerName.isBlank()
                && (ASSET_CODE.matcher(routerName).matches() || LEGACY_ASSET_CODE.matcher(routerName).matches())) {
            return displayName(companyCode, subLocationName, suffixLetter);
        }
        return displayName(companyCode, subLocationName, suffixLetter);
    }
}