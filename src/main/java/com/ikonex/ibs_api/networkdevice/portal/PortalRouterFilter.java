package com.ikonex.ibs_api.networkdevice.portal;

import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Binding;
import com.ikonex.ibs_api.platform.tenancy.TenantContext.Scope;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Gives anonymous hotspot-portal requests their company (tenancy R2, blueprint 5.2 / 6.4).
 * <p>
 * The portal sends the router public id and its signature ({@code X-Hotspot-Router} /
 * {@code X-Hotspot-Router-Sig}, or {@code rid} / {@code sig} in the query). A valid pair
 * names one active router; the request is then bound to that router's company BEFORE
 * any database work starts, and the router is available to the portal code through
 * {@link PortalRouterContext}. An id that is malformed, wrongly signed or unknown is
 * answered 404, never with another router or a default company.
 * </p>
 * Runs after {@code CompanyContextFilter}; a signed-in caller keeps their own binding.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PortalRouterFilter extends OncePerRequestFilter {

    public static final String HEADER_ROUTER = "X-Hotspot-Router";
    public static final String HEADER_SIGNATURE = "X-Hotspot-Router-Sig";
    public static final String ERROR_ROUTER_UNKNOWN = "HOTSPOT_ROUTER_UNKNOWN";
    public static final String ERROR_ROUTER_REQUIRED = "HOTSPOT_ROUTER_REQUIRED";

    /** Portal calls that depend on the serving router; refused without a signed id in REQUIRE mode. */
    private static final Set<String> ROUTER_BOUND_PATHS = Set.of(
            "GET /api/v1/hotspot/packages",
            "POST /api/v1/hotspot/initiate",
            "POST /api/v1/hotspot/vouchers/activate",
            "POST /api/v1/hotspot/reconnect-by-receipt",
            "POST /api/v1/hotspot/reconnect",
            "POST /api/v1/tv/devices/verify");

    private final RouterIdSigner signer;
    private final NetworkDeviceRepository deviceRepository;
    private final TenantRegistry tenantRegistry;
    private final TenantRunner tenantRunner;

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return signer.mode() == PortalRouterMode.OFF
                || !(path.startsWith("/api/v1/hotspot/") || path.startsWith("/api/v1/tv/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        boolean anonymous = TenantContext.current().isEmpty();
        String rid = firstNonBlank(request.getHeader(HEADER_ROUTER), request.getParameter("rid"));
        if (rid == null) {
            if (anonymous && signer.mode() == PortalRouterMode.REQUIRE
                    && ROUTER_BOUND_PATHS.contains(request.getMethod() + " " + request.getRequestURI())) {
                refuse(response, HttpServletResponse.SC_BAD_REQUEST, ERROR_ROUTER_REQUIRED,
                        "Please reconnect to the Wi-Fi hotspot and try again.");
                return;
            }
            chain.doFilter(request, response);
            return;
        }

        String sig = firstNonBlank(request.getHeader(HEADER_SIGNATURE), request.getParameter("sig"));
        Optional<NetworkDevice> router = signer.verify(rid, sig).flatMap(this::activeRouter);
        UUID tenantId = router.map(device -> tenantRegistry.getId(device.getCompanyId())).orElse(null);
        if (router.isEmpty() || tenantId == null) {
            log.warn("[Hotspot] Refused portal request {} {}: router id is not valid", request.getMethod(),
                    request.getRequestURI());
            refuse(response, HttpServletResponse.SC_NOT_FOUND, ERROR_ROUTER_UNKNOWN,
                    "This Wi-Fi hotspot is not recognised. Please reconnect and try again.");
            return;
        }

        NetworkDevice device = router.get();
        PortalRouterContext.set(new PortalRouterContext.Router(device.getId(), device.getCompanyId(), device.getName()));
        if (anonymous) {
            TenantContext.bind(new Binding(tenantId, Scope.TENANT, "portal:" + device.getName(), null, null));
        }
        try {
            chain.doFilter(request, response);
        } finally {
            PortalRouterContext.clear();
            if (anonymous) {
                TenantContext.clear();
            }
        }
    }

    /** The lookup itself belongs to no company yet: it runs with platform scope. */
    private Optional<NetworkDevice> activeRouter(UUID publicId) {
        return tenantRunner.callAsPlatform("portal:router-lookup", () -> deviceRepository.findByPublicId(publicId))
                .filter(device -> Boolean.TRUE.equals(device.getActive())
                        && "MIKROTIK".equalsIgnoreCase(device.getDeviceType()));
    }

    private static void refuse(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"success\":false,\"code\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }

    private static String firstNonBlank(String a, String b) {
        if (a != null && !a.isBlank()) {
            return a.trim();
        }
        return b != null && !b.isBlank() ? b.trim() : null;
    }
}
