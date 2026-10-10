package com.ikonex.ibs_api.networkdevice.portal;

import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HotspotLoginPageCheckTest {

    private static Map<String, String> row(String... pairs) {
        java.util.Map<String, String> row = new java.util.HashMap<>();
        row.put(RouterOsReplies.REPLY_KEY, "!re");
        for (int i = 0; i < pairs.length; i += 2) row.put(pairs[i], pairs[i + 1]);
        return row;
    }

    private static final Map<String, String> DONE = Map.of(RouterOsReplies.REPLY_KEY, "!done");

    private static BiFunction<String, String[], List<Map<String, String>>> router(
            List<Map<String, String>> profiles, List<Map<String, String>> files) {
        return (command, words) -> switch (command) {
            case "/ip/hotspot/profile/print" -> profiles;
            case "/file/print" -> files;
            default -> List.of(DONE);
        };
    }

    private static final List<Map<String, String>> IBS_PROFILE = List.of(
            row("name", "default", "html-directory", "hotspot"),
            row("name", "hsprof-ibs", "html-directory", "flash/hotspot"), DONE);

    @Test
    void sameSizeIsCurrent() {
        Map<String, Object> result = HotspotLoginPageCheck.check(
                router(IBS_PROFILE, List.of(row("name", "flash/hotspot/login.html", "size", "5120"), DONE)), 5120);
        assertEquals("CURRENT", result.get("status"));
        assertEquals("flash/hotspot/login.html", result.get("path"));
    }

    @Test
    void routerOsDefaultPageIsOutdated() {
        Map<String, Object> result = HotspotLoginPageCheck.check(
                router(IBS_PROFILE, List.of(row("name", "flash/hotspot/login.html", "size", "3263"), DONE)), 5120);
        assertEquals("OUTDATED", result.get("status"));
    }

    @Test
    void noFileIsMissing() {
        Map<String, Object> result = HotspotLoginPageCheck.check(router(IBS_PROFILE, List.of(DONE)), 5120);
        assertEquals("MISSING", result.get("status"));
    }

    @Test
    void onlyDefaultProfileMeansNoHotspot() {
        Map<String, Object> result = HotspotLoginPageCheck.check(
                router(List.of(row("name", "default", "html-directory", "hotspot"), DONE), List.of(DONE)), 5120);
        assertEquals("NO_HOTSPOT", result.get("status"));
    }

    @Test
    void unknownExpectedSizeIsUnknown() {
        Map<String, Object> result = HotspotLoginPageCheck.check(
                router(IBS_PROFILE, List.of(row("name", "flash/hotspot/login.html", "size", "5120"), DONE)), null);
        assertEquals("UNKNOWN", result.get("status"));
    }
}
