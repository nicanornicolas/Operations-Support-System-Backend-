package com.ikonex.ibs_api.paymentintegration.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

class MpesaCallbackIpFilterTest {

    private static final String CALLBACK = "/api/v1/payments/mpesa/callback";

    private static int statusFor(String allowedIps, String sourceIp, String path) throws Exception {
        MpesaCallbackIpFilter filter = new MpesaCallbackIpFilter();
        ReflectionTestUtils.setField(filter, "allowedIpsConfig", allowedIps);
        ReflectionTestUtils.setField(filter, "callbackAuthToken", "");
        filter.loadAllowedSources();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(sourceIp);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response.getStatus();
    }

    @Test
    void builtInRangesAdmitSafaricomAndRefuseOthers() throws Exception {
        assertThat(statusFor("", "196.201.212.69", CALLBACK)).isEqualTo(200);
        assertThat(statusFor("", "196.201.214.200", CALLBACK)).isEqualTo(200);
        assertThat(statusFor("", "203.0.113.9", CALLBACK)).isEqualTo(403);
    }

    /** The production value of 2026-10-06: ranges, which used to match nothing. */
    @Test
    void configuredRangesAreMatchedAsRanges() throws Exception {
        String production = "196.201.214.0/24,196.201.213.0/24,196.201.212.0/24,196.201.215.0/24,41.86.0.0/24,127.0.0.1";
        assertThat(statusFor(production, "196.201.212.69", CALLBACK)).isEqualTo(200);
        assertThat(statusFor(production, "196.201.214.200", CALLBACK)).isEqualTo(200);
        assertThat(statusFor(production, "196.201.216.1", CALLBACK)).isEqualTo(403);
    }

    @Test
    void configuredListReplacesTheBuiltInRangesAndToleratesSpaces() throws Exception {
        assertThat(statusFor(" 10.0.0.5 , 10.1.0.0/16 ", "10.0.0.5", CALLBACK)).isEqualTo(200);
        assertThat(statusFor(" 10.0.0.5 , 10.1.0.0/16 ", "10.1.200.3", CALLBACK)).isEqualTo(200);
        assertThat(statusFor(" 10.0.0.5 , 10.1.0.0/16 ", "196.201.212.69", CALLBACK)).isEqualTo(403);
    }

    @Test
    void aListWithNoUsableEntryFallsBackToSafaricom() throws Exception {
        assertThat(statusFor("not-an-address", "196.201.212.69", CALLBACK)).isEqualTo(200);
        assertThat(statusFor("not-an-address", "203.0.113.9", CALLBACK)).isEqualTo(403);
    }

    @Test
    void otherPathsAreNotGated() throws Exception {
        assertThat(statusFor("", "203.0.113.9", "/api/v1/hotspot/initiate")).isEqualTo(200);
    }
}
