package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Standardized router asset-code engine.
 *
 * Canonical form: {@code RTR-<COMPANY>-<STATION>-<SEQ>}
 *     e.g. RTR-BDK-MSA-001  (Bedak Network → Mombasa South POP #1)
 *
 * Rules:
 *   - COMPANY  = first 3 alphanumerics of the company code, upper-cased
 *                ("CMP-BDK-001" → "BDK", "BEESMART" → "BEE", "BDK" → "BDK").
 *   - STATION  = first 3 alphanumerics of the station name, upper-cased
 *                ("Mombasa Station 01" → "MSA", "Likoni Tower" → "LIK").
 *   - SEQ      = next free 3-digit sequence under the generated prefix
 *                (derived from existing router inventory, collision-safe).
 *
 * An operator-supplied routerName that already looks like an asset code
 * (matches RTR-...-NNN) is accepted verbatim.
 */
@Component
public class RouterNamingService {

    private static final Pattern ASSET_CODE =
            Pattern.compile("^RTR-[A-Z0-9]{1,4}-[A-Z0-9]{1,4}-(\\d{3})$", Pattern.CASE_INSENSITIVE);

    /** Derive the operator's 3-char company abbreviation from an arbitrary company code. */
    public String companyAbbreviation(String companyCode) {
        if (companyCode == null || companyCode.isBlank()) return "BDK";
        String normalized = companyCode.toUpperCase(Locale.ROOT)
                .replaceAll("(?i)^(CMP|COMP|-|_)", "")
                .replaceAll("[^A-Z0-9]", "");
        return normalized.isEmpty() ? "BDK" : normalized.substring(0, Math.min(3, normalized.length()));
    }

    /** Derive the 3-char station abbreviation from a station name. */
    public String stationAbbreviation(String stationName) {
        if (stationName == null || stationName.isBlank()) return "POP";
        String normalized = stationName.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return normalized.isEmpty() ? "POP" : normalized.substring(0, Math.min(3, normalized.length()));
    }

    /**
     * Compute the final asset code for a router being onboarded.
     *
     * @param routerName     optional operator-supplied asset code or friendly identity
     * @param companyCode    optional company code (e.g. "BDK")
     * @param stationName    the target station POP name
     * @param existing       current router inventory (used for sequence allocation)
     * @return a unique, standardized asset code for this router
     */
    public String generateAssetCode(String routerName, String companyCode, String stationName,
                                    List<NetworkRouter> existing) {
        if (routerName != null && !routerName.isBlank() && ASSET_CODE.matcher(routerName).matches()) {
            return routerName.toUpperCase(Locale.ROOT);
        }

        String co = companyAbbreviation(companyCode);
        String stn = stationAbbreviation(stationName);
        String prefix = "RTR-" + co + "-" + stn + "-";

        int nextSequence = 1;
        if (existing != null) {
            for (NetworkRouter router : existing) {
                String name = router.getName();
                if (name == null) continue;
                if (name.toUpperCase(Locale.ROOT).startsWith(prefix)) {
                    String tail = name.substring(prefix.length());
                    if (tail.matches("\\d{3,}")) {
                        nextSequence = Math.max(nextSequence, Integer.parseInt(tail) + 1);
                    }
                }
            }
        }

        return String.format("%s%03d", prefix, nextSequence);
    }

    /** Human-readable friendly label derived from optional operator identity + station. */
    public String friendlyLabel(String routerName, String stationName) {
        if (routerName != null && !routerName.isBlank()) return routerName.trim();
        return stationName != null && !stationName.isBlank()
                ? stationName.trim() + " Edge Router"
                : "Edge Router";
    }
}