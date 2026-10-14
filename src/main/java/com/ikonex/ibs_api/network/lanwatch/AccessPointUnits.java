package com.ikonex.ibs_api.network.lanwatch;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * One physical access point shows up under several MAC addresses: its LAN port, its WAN port and
 * each Wi-Fi radio, numbered one after another by the maker (Tenda: base, base+1, base+2...).
 * Counting every address as an access point overcounted (210 "seen" on Beesmart C Consolata on
 * 2026-10-14 for a site with about 100 customer devices).
 * <p>
 * Addresses with the same maker prefix whose numbers lie within {@link #SAME_UNIT_GAP} of the
 * previous one are taken as one unit. Separate units of one batch are far apart (on
 * ADRINOLD-WESTLANDS: ...8C:C9:10, ...8C:CB:A8, ...8C:CC:38), so they stay separate.
 */
public final class AccessPointUnits {

    static final long SAME_UNIT_GAP = 8;

    private AccessPointUnits() {
    }

    /** Groups items by unit; each group is sorted by address, groups in address order. */
    public static <T> List<List<T>> group(List<T> items, Function<T, String> macOf) {
        List<T> sorted = new ArrayList<>(items);
        sorted.removeIf(item -> value(macOf.apply(item)) < 0);
        sorted.sort(Comparator.comparingLong(item -> value(macOf.apply(item))));
        List<List<T>> units = new ArrayList<>();
        List<T> current = null;
        long previous = -1;
        String previousPrefix = null;
        for (T item : sorted) {
            String mac = macOf.apply(item);
            long number = value(mac);
            String prefix = mac.substring(0, 8);
            if (current == null || !prefix.equals(previousPrefix) || number - previous > SAME_UNIT_GAP) {
                current = new ArrayList<>();
                units.add(current);
            }
            current.add(item);
            previous = number;
            previousPrefix = prefix;
        }
        return units;
    }

    /** The 48-bit number of AA:BB:CC:DD:EE:FF, or -1 when it is not a MAC address. */
    static long value(String mac) {
        String normal = LanScanAnalyser.normaliseMac(mac);
        return normal == null ? -1 : Long.parseLong(normal.replace(":", ""), 16);
    }
}
