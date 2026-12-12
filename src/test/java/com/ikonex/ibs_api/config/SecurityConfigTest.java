package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.paymentintegration.config.PaymentAccountStartupValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Defense-in-depth check: every controller method mapping under /api/**
 * must be declared in src/test/resources/auth-matrix.csv. A new endpoint
 * shipped without updating the CSV fails this test, preventing accidental
 * public exposure or undocumented role changes.
 */
@SpringBootTest
@ActiveProfiles("test")
class SecurityConfigTest {

    @Autowired
    private RequestMappingHandlerMapping handlerMapping;

    @MockBean
    private PaymentAccountStartupValidator paymentAccountStartupValidator;

    @MockBean
    private HotspotCorsCoverageValidator hotspotCorsCoverageValidator;

    @Test
    @DisplayName("No two handler methods share the same (HTTP method, path)")
    void testNoDuplicateHandlerMappings() {
        // Regression guard for R-14: a content-negotiation duplicate
        // (MpesaCommonCallbackController vs the /v1 + legacy controllers) raced
        // for JSON callbacks. Exactly one handler per (method, path) is required.
        Map<RequestMappingInfo, HandlerMethod> mappings = handlerMapping.getHandlerMethods();
        Set<String> seen = new HashSet<>();
        List<String> duplicates = new ArrayList<>();
        for (RequestMappingInfo info : mappings.keySet()) {
            Set<String> paths = info.getDirectPaths();
            if (paths == null) continue;
            Set<RequestMethod> methods = info.getMethodsCondition().getMethods();
            for (String path : paths) {
                // Only /api/** registrations are ours to govern; framework beans
                // (e.g. Spring Boot's /error controller) are out of scope.
                if (!path.startsWith("/api/")) continue;
                if (methods.isEmpty()) {
                    String key = "ALL " + path;
                    if (!seen.add(key)) duplicates.add(key);
                    continue;
                }
                for (RequestMethod method : methods) {
                    String key = method + " " + path;
                    if (!seen.add(key)) duplicates.add(key);
                }
            }
        }
        assertTrue(duplicates.isEmpty(),
                "Duplicate (method, path) handler mappings detected: " + String.join(", ", duplicates));
    }

    @Test
    @DisplayName("All /api/** @RequestMapping paths are declared in auth-matrix.csv")
    void testAllApiEndpointsCoveredByAuthMatrix() throws Exception {
        List<String> csvPrefixes = loadAuthMatrixPrefixes();
        assertTrue(csvPrefixes.size() > 0,
                "auth-matrix.csv is empty or unreadable from classpath");

        List<String> undocumented = new ArrayList<>();

        Map<RequestMappingInfo, HandlerMethod> mappings = handlerMapping.getHandlerMethods();
        for (RequestMappingInfo info : mappings.keySet()) {
            Set<String> paths = info.getDirectPaths();
            if (paths == null) continue;
            for (String path : paths) {
                if (!path.startsWith("/api/")) continue;
                if (!isCovered(path, csvPrefixes)) {
                    undocumented.add(path);
                }
            }
        }

        if (!undocumented.isEmpty()) {
            fail("Undocumented /api/** endpoints detected. Update src/test/resources/auth-matrix.csv "
                    + "to include each prefix below, then re-run:\n  - " + String.join("\n  - ", undocumented));
        }
    }

    private boolean isCovered(String path, List<String> csvPrefixes) {
        for (String prefix : csvPrefixes) {
            if (prefix.endsWith("/**")) {
                String base = prefix.substring(0, prefix.length() - 3);
                if (path.equals(base) || path.startsWith(base + "/")) {
                    return true;
                }
            } else if (path.equals(prefix)) {
                return true;
            }
        }
        return false;
    }

    private List<String> loadAuthMatrixPrefixes() throws Exception {
        Set<String> prefixes = new HashSet<>();
        ClassPathResource resource = new ClassPathResource("auth-matrix.csv");
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                String[] parts = trimmed.split(",");
                if (parts.length == 0) continue;
                String prefix = parts[0].trim();
                if (!prefix.isEmpty()) {
                    prefixes.add(prefix);
                }
            }
        }
        return new ArrayList<>(prefixes);
    }
}
