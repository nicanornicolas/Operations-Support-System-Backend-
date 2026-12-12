package com.ikonex.ibs_api.common.search;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OmniSearchNormalizerTest {

    @Test
    void localPhoneProducesBothForms() {
        SearchQueryNormalizer.NormalizedQuery q = SearchQueryNormalizer.normalize("0704814593");
        assertEquals(SearchQueryNormalizer.Kind.PHONE, q.kind());
        assertTrue(q.patterns().contains("0704814593"));
        assertTrue(q.patterns().contains("254704814593"));
    }

    @Test
    void plusPrefixedPhoneStripsPlusAndProducesLocalForms() {
        SearchQueryNormalizer.NormalizedQuery q = SearchQueryNormalizer.normalize("+254704814593");
        assertEquals(SearchQueryNormalizer.Kind.PHONE, q.kind());
        assertTrue(q.patterns().contains("254704814593"));
        assertTrue(q.patterns().contains("0704814593"));
    }

    @Test
    void macWithSeparatorsIsNormalizedToColons() {
        SearchQueryNormalizer.NormalizedQuery q = SearchQueryNormalizer.normalize("c8-3a-35-11-22-33");
        assertEquals(SearchQueryNormalizer.Kind.MAC, q.kind());
        assertTrue(q.patterns().contains("C8:3A:35:11:22:33"));
        assertTrue(q.patterns().contains("C83A35112233"));
    }

    @Test
    void twelveRawHexCharsAreMac() {
        SearchQueryNormalizer.NormalizedQuery q = SearchQueryNormalizer.normalize("c83a35112233");
        assertEquals(SearchQueryNormalizer.Kind.MAC, q.kind());
        assertEquals(List.of("C8:3A:35:11:22:33", "C83A35112233"), q.patterns());
    }

    @Test
    void receiptFormIsUppercased() {
        SearchQueryNormalizer.NormalizedQuery q = SearchQueryNormalizer.normalize("QFE34");
        assertEquals(SearchQueryNormalizer.Kind.RECEIPT, q.kind());
        assertEquals("QFE34", q.patterns().get(0));
    }

    @Test
    void lowercaseReceiptFallsBackToTextAndMatchesCaseInsensitively() {
        SearchQueryNormalizer.NormalizedQuery q = SearchQueryNormalizer.normalize("qfe34");
        assertEquals(SearchQueryNormalizer.Kind.TEXT, q.kind());
        assertEquals("qfe34", q.raw());
    }

    @Test
    void lowercaseReceiptWithDigitsIsStillReceipt() {
        SearchQueryNormalizer.NormalizedQuery q = SearchQueryNormalizer.normalize("RBA1234");
        assertEquals(SearchQueryNormalizer.Kind.RECEIPT, q.kind());
        assertEquals("RBA1234", q.patterns().get(0));
    }

    @Test
    void genericTextFallsBackToTextKind() {
        SearchQueryNormalizer.NormalizedQuery q = SearchQueryNormalizer.normalize("John Kamau");
        assertEquals(SearchQueryNormalizer.Kind.TEXT, q.kind());
        assertEquals("John Kamau", q.raw());
    }

    @Test
    void whitespaceOnlyQueryIsRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> SearchQueryNormalizer.normalize("   "));
    }
}