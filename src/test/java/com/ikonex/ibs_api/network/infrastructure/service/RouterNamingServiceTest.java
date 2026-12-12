package com.ikonex.ibs_api.network.infrastructure.service;

import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RouterNamingServiceTest {

    private final RouterNamingService service = new RouterNamingService();

    @Test
    void mapsCompanyCodesToCuratedAbbreviations() {
        assertEquals("BSM", service.companyAbbreviation("CMP-BSM-001"));
        assertEquals("BSM", service.companyAbbreviation("BEESMART"));
        assertEquals("BSM", service.companyAbbreviation("bsm"));
        assertEquals("BDK", service.companyAbbreviation("CMP-BDK-001"));
        assertEquals("BDK", service.companyAbbreviation("BEDAK"));
        assertEquals("ADR", service.companyAbbreviation("CMP-ADR-001"));
        assertEquals("ADR", service.companyAbbreviation("ADRINOLD"));
    }

    @Test
    void derivesUnknownCompanyFromFirstThreeChars() {
        assertEquals("XYZ", service.companyAbbreviation("XYZ Corp"));
        assertEquals("BDK", service.companyAbbreviation(null));
    }

    @Test
    void mapsSubLocationsToCuratedCodes() {
        assertEquals("UKD", service.subLocationAbbreviation("Ukunda"));
        assertEquals("MSA", service.subLocationAbbreviation("Mombasa Central"));
        assertEquals("LIK", service.subLocationAbbreviation("Likoni"));
        assertEquals("WES", service.subLocationAbbreviation("Westlands"));
        assertNull(service.subLocationAbbreviation(null));
        assertNull(service.subLocationAbbreviation("  "));
    }

    @Test
    void buildsDisplayNames() {
        assertEquals("Beesmart-A", service.displayName("CMP-BSM-001", null, "A"));
        assertEquals("Adrinold Ukunda A", service.displayName("CMP-ADR-001", "Ukunda", "A"));
        assertEquals("Bedak Mombasa B", service.displayName("CMP-BDK-001", "Mombasa", "B"));
    }

    @Test
    void generatesLetterSuffixAllocatingNextFreeLetter() {
        NetworkRouter a = router("RTR-BDK-MSA-A");
        NetworkRouter b = router("RTR-BDK-MSA-B");
        String next = service.generateAssetCode(null, "CMP-BDK-001", "Mombasa", List.of(a, b));
        assertEquals("RTR-BDK-MSA-C", next);
    }

    @Test
    void restartsLettersPerSubLocation() {
        NetworkRouter msa = router("RTR-BDK-MSA-A");
        NetworkRouter lik = router("RTR-BDK-LIK-A");
        assertEquals("RTR-BDK-MSA-B", service.generateAssetCode(null, "CMP-BDK-001", "Mombasa", List.of(msa, lik)));
        assertEquals("RTR-BDK-LIK-B", service.generateAssetCode(null, "CMP-BDK-001", "Likoni", List.of(msa, lik)));
    }

    @Test
    void omitsSubLocationForBeesmartCentralHub() {
        assertEquals("RTR-BSM-A", service.generateAssetCode(null, "CMP-BSM-001", "Central", List.of()));
        assertEquals("RTR-BSM-B", service.generateAssetCode(null, "CMP-BSM-001", "Central",
                List.of(router("RTR-BSM-A"))));
    }

    @Test
    void acceptsNewAndLegacyAssetCodesVerbatim() {
        assertEquals("RTR-BDK-LIK-A", service.generateAssetCode("rtr-bdk-lik-a", "CMP-BDK-001", "Likoni", List.of()));
        assertEquals("RTR-BDK-MSA-001", service.generateAssetCode("RTR-BDK-MSA-001", "CMP-BDK-001", "Mombasa", List.of()));
    }

    private NetworkRouter router(String name) {
        NetworkRouter r = new NetworkRouter();
        r.setName(name);
        return r;
    }
}