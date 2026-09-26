package com.ikonex.ibs_api.provisioning.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Rejects a router id sent to a device endpoint, or a device id sent to a router
 * endpoint (BACKEND_API_CONCERNS #10).
 * <p>
 * routerId = network_routers.idxno, deviceId = network_device.id. When the path id
 * does not exist in the expected table but does exist in the other one, the call
 * is answered with 400 WRONG_ID_TYPE instead of a confusing 404 or, worse, acting
 * on an unrelated record. Limitation: both are plain integer sequences, so an id
 * that exists in BOTH tables cannot be told apart here. Clients should use the
 * per-row {@code links} returned by GET /api/v1/provisioning/nas-routers, which
 * always carry the correct identifier.
 */
@Component
@RequiredArgsConstructor
public class IdentifierGuardInterceptor implements HandlerInterceptor {

    public static final String WRONG_ID_TYPE = "WRONG_ID_TYPE";

    /** Which identifier a guarded path family expects. Registered in IdentifierGuardConfig. */
    public enum Expected {
        ROUTER("routerId", "network_routers", "idxno", "deviceId", "network_device", "id"),
        DEVICE("deviceId", "network_device", "id", "routerId", "network_routers", "idxno");

        final String name;
        final String table;
        final String column;
        final String otherName;
        final String otherTable;
        final String otherColumn;

        Expected(String name, String table, String column, String otherName, String otherTable, String otherColumn) {
            this.name = name;
            this.table = table;
            this.column = column;
            this.otherName = otherName;
            this.otherTable = otherTable;
            this.otherColumn = otherColumn;
        }
    }

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final ScopedQueryService scopedQueryService;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        Expected expected = expectedFor(request.getRequestURI());
        Long id = pathId(request);
        if (expected == null || id == null) {
            return true;
        }
        // Existence is checked inside the caller's company only, so the guard cannot be
        // used to learn whether another tenant's router/device id exists.
        String company = null;
        if (!scopedQueryService.isCurrentUserSuperAdmin()) {
            UserPrincipal user = scopedQueryService.getCurrentUser();
            company = user == null ? null : user.getCompanyScope();
            if (company == null) {
                return true; // no tenant to check against; the endpoint's own rules apply
            }
        }
        if (exists(expected.table, expected.column, id, company)
                || !exists(expected.otherTable, expected.otherColumn, id, company)) {
            return true; // correct id, or unknown everywhere (the endpoint's own 404 applies)
        }
        HttpStatus status = HttpStatus.BAD_REQUEST;
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(), ApiResponse.<Map<String, String>>builder()
                .status(status.value())
                .success(false)
                .message(WRONG_ID_TYPE)
                .data(Map.of(
                        "expected", expected.name,
                        "received", expected.otherName,
                        "detail", "This endpoint expects a " + expected.name + " (" + expected.table + "."
                                + expected.column + "); " + id + " is a " + expected.otherName + " ("
                                + expected.otherTable + "." + expected.otherColumn + ")."))
                .timestamp(LocalDateTime.now())
                .build());
        return false;
    }

    static Expected expectedFor(String uri) {
        if (uri == null) {
            return null;
        }
        if (uri.matches("/api/v1/network-routers/\\d+(/action)?")
                || uri.matches("/api/v1/network/monitoring/router/\\d+/(latest|history|live)")) {
            return Expected.ROUTER;
        }
        if (uri.matches("/api/v1/network-devices/\\d+(/(interfaces|status|activity|deactivate|tunnel/allocate|tunnel/deallocate))?")) {
            return Expected.DEVICE;
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static Long pathId(HttpServletRequest request) {
        Object vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(vars instanceof Map<?, ?> map)) {
            return null;
        }
        Object raw = ((Map<String, Object>) map).getOrDefault("id", ((Map<String, Object>) map).get("routerId"));
        if (raw == null) {
            return null;
        }
        try {
            return Long.valueOf(raw.toString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private boolean exists(String table, String column, long id, String company) {
        // table/column come from the Expected enum only, never from the request.
        Boolean found = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM " + table + " WHERE " + column + " = ?"
                        + " AND (CAST(? AS varchar) IS NULL OR company_id = CAST(? AS varchar)))",
                Boolean.class, id, company, company);
        return Boolean.TRUE.equals(found);
    }
}
