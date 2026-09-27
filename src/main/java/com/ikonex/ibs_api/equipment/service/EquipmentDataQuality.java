package com.ikonex.ibs_api.equipment.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Data-quality state of an asset's physical identity (BACKEND_API_CONCERNS #20).
 * Only the serial number is judged; the asset tag is an internal label and any
 * format is legal for it.
 * <ul>
 *   <li>{@code MISSING}: no serial number recorded ({@code serialNumber} is null).</li>
 *   <li>{@code PLACEHOLDER}: the serial is a stand-in, either because it matches
 *       {@link #PLACEHOLDER_REGEX} or because an operator flagged it.</li>
 *   <li>{@code VERIFIED}: a real serial is recorded, or an operator explicitly
 *       confirmed a serial that looks like a placeholder (audited with a reason).</li>
 * </ul>
 * The stored state is only re-derived when the serial changes; otherwise an
 * operator's decision (flag or confirmation) is kept.
 */
public final class EquipmentDataQuality {

    public static final String VERIFIED = "VERIFIED";
    public static final String PLACEHOLDER = "PLACEHOLDER";
    public static final String MISSING = "MISSING";
    public static final Set<String> VALUES = Set.of(VERIFIED, PLACEHOLDER, MISSING);

    /**
     * Serial values that are unambiguously not real identifiers. Applied
     * case-insensitively to the trimmed serial. Deliberately excludes shapes that
     * real serials use (e.g. S + digits). MUST stay identical to the regex in
     * migration V2026092631__asset_item_data_quality_and_audit.sql.
     */
    public static final String PLACEHOLDER_REGEX =
            "^(N/?A|NONE|NULL|NIL|UNKNOWN|TBD|TBA|PENDING|PLACEHOLDER|NO[ _-]?SERIAL|NOT[ _-]?AVAILABLE"
                    + "|-+|0+|X+|\\?+|(PLACEHOLDER|TEMP|TMP|NO[ _-]?SERIAL|UNKNOWN)[ _-].*)$";

    private static final Pattern PLACEHOLDER_PATTERN =
            Pattern.compile(PLACEHOLDER_REGEX, Pattern.CASE_INSENSITIVE);

    private EquipmentDataQuality() {
    }

    public static boolean isPlaceholder(String serial) {
        return serial != null && PLACEHOLDER_PATTERN.matcher(serial.trim()).matches();
    }

    /**
     * Resolves the stored state.
     *
     * @param serialNumber  the resulting serial (trimmed, null when absent)
     * @param requested     the value the operator sent, or null to derive
     * @param reason        the operator's reason for this write, or null
     * @param previous      the stored value before this write (null on create)
     * @param serialChanged whether this write changed the serial
     */
    public static String resolve(String serialNumber, String requested, String reason,
                                 String previous, boolean serialChanged) {
        boolean serialMissing = serialNumber == null || serialNumber.isBlank();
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
            if (VERIFIED.equals(value) && isPlaceholder(serialNumber) && (reason == null || reason.isBlank())) {
                throw new ApiException("serialNumber looks like a placeholder; confirming it as VERIFIED requires a reason",
                        HttpStatus.UNPROCESSABLE_ENTITY);
            }
            return value;
        }
        if (serialMissing) {
            return MISSING;
        }
        if (!serialChanged && previous != null && !MISSING.equals(previous)) {
            return previous;
        }
        return isPlaceholder(serialNumber) ? PLACEHOLDER : VERIFIED;
    }
}
