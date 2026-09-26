package com.ikonex.ibs_api.equipment.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Data-quality state of an asset's physical identity (BACKEND_API_CONCERNS #20).
 * <ul>
 *   <li>{@code MISSING}: no serial number recorded ({@code serialNumber} is null).</li>
 *   <li>{@code PLACEHOLDER}: the serial or asset tag is a stand-in, either because it
 *       matches {@link #PLACEHOLDER_REGEX} or because an operator flagged it.</li>
 *   <li>{@code VERIFIED}: a real serial is recorded and nothing marks it as a stand-in.</li>
 * </ul>
 * {@code PLACEHOLDER} and {@code MISSING} both mean "needs correction".
 */
public final class EquipmentDataQuality {

    public static final String VERIFIED = "VERIFIED";
    public static final String PLACEHOLDER = "PLACEHOLDER";
    public static final String MISSING = "MISSING";
    public static final Set<String> VALUES = Set.of(VERIFIED, PLACEHOLDER, MISSING);

    /**
     * Values that are not real identifiers. Applied case-insensitively to the trimmed
     * value. MUST stay identical to the regex in migration
     * V2026092631__asset_item_data_quality_and_audit.sql (Postgres ARE and Java regex
     * agree on every construct used here).
     */
    public static final String PLACEHOLDER_REGEX =
            "^(S[0-9]{1,6}|N/?A|NONE|NULL|NIL|UNKNOWN|TBD|TBA|PENDING|PLACEHOLDER|NO[ _-]?SERIAL"
                    + "|NOT[ _-]?AVAILABLE|-+|0+|X+|\\?+|(PLACEHOLDER|TEMP|TMP|NO[ _-]?SERIAL|UNKNOWN)[ _-].*)$";

    private static final Pattern PLACEHOLDER_PATTERN =
            Pattern.compile(PLACEHOLDER_REGEX, Pattern.CASE_INSENSITIVE);

    private EquipmentDataQuality() {
    }

    public static boolean isPlaceholder(String value) {
        return value != null && PLACEHOLDER_PATTERN.matcher(value.trim()).matches();
    }

    /**
     * Resolves the stored state.
     *
     * @param serialNumber   the resulting serial (already trimmed, null when absent)
     * @param assetTag       the resulting asset tag
     * @param requested      the value the operator sent, or null to derive
     * @param previous       the stored value before this write (null on create)
     * @param identityChanged whether this write changed serialNumber or assetTag
     */
    public static String resolve(String serialNumber, String assetTag, String requested,
                                 String previous, boolean identityChanged) {
        boolean serialMissing = serialNumber == null || serialNumber.isBlank();
        boolean patternHit = isPlaceholder(serialNumber) || isPlaceholder(assetTag);
        if (requested != null) {
            String value = requested.trim().toUpperCase(Locale.ROOT);
            if (!VALUES.contains(value)) {
                throw new ApiException("dataQuality must be one of VERIFIED, PLACEHOLDER, MISSING",
                        HttpStatus.UNPROCESSABLE_ENTITY);
            }
            if (MISSING.equals(value) != serialMissing) {
                throw new ApiException(serialMissing
                        ? "dataQuality must be MISSING when serialNumber is empty"
                        : "dataQuality MISSING requires an empty serialNumber", HttpStatus.UNPROCESSABLE_ENTITY);
            }
            if (VERIFIED.equals(value) && patternHit) {
                throw new ApiException("dataQuality cannot be VERIFIED: serialNumber or assetTag is a placeholder value",
                        HttpStatus.UNPROCESSABLE_ENTITY);
            }
            return value;
        }
        if (serialMissing) {
            return MISSING;
        }
        if (patternHit) {
            return PLACEHOLDER;
        }
        // An operator's PLACEHOLDER flag survives unrelated edits; changing the
        // serial or tag is the correction that clears it.
        if (PLACEHOLDER.equals(previous) && !identityChanged) {
            return PLACEHOLDER;
        }
        return VERIFIED;
    }
}
