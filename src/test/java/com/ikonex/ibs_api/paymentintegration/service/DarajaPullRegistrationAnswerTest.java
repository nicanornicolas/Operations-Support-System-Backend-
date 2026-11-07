package com.ikonex.ibs_api.paymentintegration.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** What Safaricom's production register answer of 7 Nov 2026 means, and the number form it takes. */
class DarajaPullRegistrationAnswerTest {

    @Test
    void sendsTheNominatedNumberAs254() {
        assertEquals("254721836176", DarajaPullRegistrationService.normalizeNominatedNumber("0721836176"));
        assertEquals("254721836176", DarajaPullRegistrationService.normalizeNominatedNumber("+254 721 836 176"));
        assertEquals("254110000000", DarajaPullRegistrationService.normalizeNominatedNumber("0110000000"));
        assertEquals(null, DarajaPullRegistrationService.normalizeNominatedNumber("  "));
    }

    @Test
    void readsTheAnswerWithSpacesInItsFieldNames() throws Exception {
        var service = (DarajaPullRegistrationService) org.springframework.objenesis.ObjenesisHelper
                .newInstance(DarajaPullRegistrationService.class);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
        String already = "{\"ResponseRefID\":\"a7174495\",\"Response Status\":\"1001\",\"ShortCode\":\"4327155\","
                + "\"Response Description\":\"Shortcode already Registered!\"}";
        assertEquals(DarajaPullRegistrationService.STATUS_ALREADY_REGISTERED,
                ReflectionTestUtils.invokeMethod(service, "classify", already));
        assertEquals(DarajaPullRegistrationService.STATUS_REGISTERED,
                ReflectionTestUtils.invokeMethod(service, "classify", "{\"ResponseStatus\":\"1000\"}"));
        assertEquals(DarajaPullRegistrationService.STATUS_FAILED, ReflectionTestUtils.invokeMethod(service, "classify",
                "{\"errorCode\":\"400.001\",\"errorMessage\":\"Bad Request - Invalid NominatedNumber\"}"));
    }
}
