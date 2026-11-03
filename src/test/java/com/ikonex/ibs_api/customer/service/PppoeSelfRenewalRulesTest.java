package com.ikonex.ibs_api.customer.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The small rules of PPPoE self-renewal: periods paid for, account numbers, masking. */
class PppoeSelfRenewalRulesTest {

    @Test
    void aPaymentRenewsOnePeriodPerPackagePrice() {
        BigDecimal price = new BigDecimal("1500");
        assertEquals(1, PaymentService.periodsFor(new BigDecimal("1500"), price));
        assertEquals(1, PaymentService.periodsFor(new BigDecimal("2999"), price));
        assertEquals(2, PaymentService.periodsFor(new BigDecimal("3000"), price));
        assertEquals(12, PaymentService.periodsFor(new BigDecimal("1000000"), price), "capped against a mistyped amount");
        assertEquals(1, PaymentService.periodsFor(new BigDecimal("3000"), null), "a package without a price renews one period");
    }

    @Test
    void accountNumbersStartWithTheCompanyLetters() {
        assertEquals("BDK", PppoeAccountNumbers.prefixOf("CMP-BDK-001"));
        assertEquals("ADR", PppoeAccountNumbers.prefixOf("CMP-ADR-001"));
        assertEquals("BEE", PppoeAccountNumbers.prefixOf("beesmart"));
        assertEquals("AC", PppoeAccountNumbers.prefixOf(null));
    }

    @Test
    void aTypedAccountNumberIgnoresCaseSpacesAndDashes() {
        assertEquals("BDK0069", PppoeAccountNumbers.normalize(" bdk 0069 "));
        assertEquals("BDK0069", PppoeAccountNumbers.normalize("BDK-0069"));
        assertNull(PppoeAccountNumbers.normalize(null));
    }

    @Test
    void theRenewalPageMasksNameAndPhone() {
        assertEquals("S***** C.", PppoeSelfRenewalService.maskName("Shaban", "Chapu"));
        assertEquals("07** *** 972", PppoeSelfRenewalService.maskPhone("0746052972"));
        assertEquals("07** *** 972", PppoeSelfRenewalService.maskPhone("+254746052972"));
        assertNull(PppoeSelfRenewalService.maskPhone("12"));
    }
}
