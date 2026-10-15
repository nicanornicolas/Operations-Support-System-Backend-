package com.ikonex.ibs_api.network.lanwatch;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AccessPointUnitsTest {

    @Test
    void addressesNumberedTogetherAreOneDevice() {
        List<List<String>> units = AccessPointUnits.group(List.of(
                "04:95:E6:00:31:48", "04:95:E6:00:31:49", "04:95:E6:00:31:4C", "04:95:E6:00:31:50"),
                Function.identity());
        assertEquals(1, units.size());
        assertEquals(4, units.get(0).size());
    }

    @Test
    void unitsOfOneBatchStaySeparate() {
        // three Tendas of one batch on ADRINOLD-WESTLANDS
        assertEquals(3, AccessPointUnits.group(List.of(
                "E8:65:D4:8C:CB:A8", "E8:65:D4:8C:C9:10", "E8:65:D4:8C:CC:38"), Function.identity()).size());
    }

    @Test
    void differentMakersOrPrefixesNeverMerge() {
        assertEquals(2, AccessPointUnits.group(List.of("04:95:E6:FF:FF:FF", "04:95:E7:00:00:01"),
                Function.identity()).size());
    }

    @Test
    void junkIsDropped() {
        assertEquals(List.of(List.of("08:40:F3:00:FE:88")),
                AccessPointUnits.group(List.of("not-a-mac", "08:40:f3:00:fe:88".toUpperCase()), Function.identity()));
    }
}
