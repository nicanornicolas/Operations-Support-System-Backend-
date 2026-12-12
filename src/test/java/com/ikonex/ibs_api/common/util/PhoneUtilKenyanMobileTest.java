package com.ikonex.ibs_api.common.util;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class PhoneUtilKenyanMobileTest {

    @ParameterizedTest
    @CsvSource({
            "0712345678, 254712345678",
            "0112345678, 254112345678",
            "712345678, 254712345678",
            "254712345678, 254712345678",
            "+254712345678, 254712345678",
            "'+254 712 345 678', 254712345678",
            "'0712 345-678', 254712345678",
            "2540712345678, 254712345678",
            "'+254 (0) 712 345 678', 254712345678",
            "'  0712345678  ', 254712345678",
    })
    void theUsualWaysOfWritingANumberAreAccepted(String typed, String expected) {
        assertEquals(expected, PhoneUtil.toKenyanMobile(typed));
    }

    /** Shapes seen in production between 2026-09-30 and 2026-10-11, none of which M-Pesa accepted. */
    @ParameterizedTest
    @ValueSource(strings = {"", "2018", "8888", "79312345", "25471234567", "25471234567890123", "0812345678",
            "071234567", "07123456789", "abc", "254", "+255712345678"})
    void anythingElseIsRefused(String typed) {
        assertNull(PhoneUtil.toKenyanMobile(typed));
    }

    @org.junit.jupiter.api.Test
    void nullIsRefused() {
        assertNull(PhoneUtil.toKenyanMobile(null));
    }
}
