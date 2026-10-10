package com.ikonex.ibs_api.networkdevice.portal;

import com.ikonex.ibs_api.networkdevice.client.RouterOsReplies;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Whether a router serves our login page. RouterOS keeps its own default login.html until
 * ours is fetched, and a failed {@code /tool fetch} inside a script is not reported back
 * over the API, so the file on the router is compared with the page we would serve it:
 * same size means it is ours and current.
 * <ul>
 *   <li>CURRENT: the file matches the page this router would get now.</li>
 *   <li>OUTDATED: a login.html exists but differs: RouterOS's default page, or ours from
 *       before a company name or address change. Syncing hotspot files fixes both.</li>
 *   <li>MISSING: no login.html in the hotspot folder.</li>
 *   <li>NO_HOTSPOT: the router has no hotspot profile of its own.</li>
 *   <li>UNKNOWN: the expected page could not be rendered, or the size could not be read.</li>
 * </ul>
 */
public final class HotspotLoginPageCheck {

    private HotspotLoginPageCheck() {
    }

    /**
     * @param command       runs one RouterOS API command with its words and returns the reply
     * @param expectedBytes size of the page we serve this router, or null when unknown
     */
    public static Map<String, Object> check(BiFunction<String, String[], List<Map<String, String>>> command,
                                            Integer expectedBytes) {
        String dir = htmlDirectory(command.apply("/ip/hotspot/profile/print", new String[0]));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("htmlDirectory", dir);
        result.put("expectedBytes", expectedBytes);
        if (dir == null) {
            result.put("status", "NO_HOTSPOT");
            return result;
        }
        String path = dir + "/login.html";
        List<Map<String, String>> files = command.apply("/file/print", new String[]{"?name=" + path}).stream()
                .filter(RouterOsReplies::isRecord)
                .toList();
        boolean exists = !files.isEmpty();
        Long size = exists ? parseSize(files.get(0).get("size")) : null;
        result.put("path", path);
        result.put("actualBytes", size);
        if (!exists) {
            result.put("status", "MISSING");
        } else if (expectedBytes == null || size == null) {
            result.put("status", "UNKNOWN");
        } else {
            result.put("status", size.longValue() == expectedBytes.longValue() ? "CURRENT" : "OUTDATED");
        }
        return result;
    }

    /**
     * Folder the hotspot reads its pages from: the html-directory of the first profile other
     * than "default" that names one (the setup script's hsprof-ibs), else "hotspot".
     * Null when no profile other than "default" exists.
     */
    static String htmlDirectory(List<Map<String, String>> profiles) {
        List<Map<String, String>> own = profiles.stream()
                .filter(RouterOsReplies::isRecord)
                .filter(p -> !"default".equals(p.get("name")))
                .toList();
        if (own.isEmpty()) {
            return null;
        }
        return own.stream()
                .map(p -> p.get("html-directory"))
                .filter(d -> d != null && !d.isBlank())
                .findFirst()
                .orElse("hotspot");
    }

    public static Long parseSize(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
