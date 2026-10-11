package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.platform.tenancy.CompanyAccess;
import com.ikonex.ibs_api.platform.tenancy.CompanyAssignment;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.dto.PublicPackageResponse;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which routers of a company a package is offered on.
 * <ul>
 *   <li>Scope ALL (the default): every MikroTik of the company, including ones added later.</li>
 *   <li>Scope SELECTED: only the routers switched on for the package.</li>
 * </ul>
 * Switching ONE router off for an ALL package turns it into SELECTED with every other
 * router still on, so the price list of the other sites does not change. A router whose
 * identity cannot be established is shown and sold ALL packages only.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PackageRouterService {

    public static final String SCOPE_ALL = "ALL";
    public static final String SCOPE_SELECTED = "SELECTED";
    public static final String PACKAGE_NOT_OFFERED_HERE = "PACKAGE_NOT_OFFERED_HERE";

    private final JdbcTemplate jdbc;
    private final NetPackageRepository packageRepository;
    private final NetworkDeviceRepository deviceRepository;
    private final CompanyAssignment companyAssignment;
    private final CompanyAccess companyAccess;

    public record RouterView(Long id, String name, String location, boolean online) { }

    public record PackageAvailability(Long idxno, String packageName, String packageCategory, BigDecimal price,
                                      boolean active, boolean approved, String routerScope, List<Long> routerIds) { }

    public record Availability(String companyCode, List<RouterView> routers, List<PackageAvailability> packages) { }

    public record RoutersRequest(String scope, List<Long> routerIds) { }

    // ------------------------------------------------------------------ reading

    /** Routers and packages of the caller's company (a SYSADMIN must have one selected). */
    @Transactional(readOnly = true)
    public Availability availability() {
        String company = companyAssignment.resolveForNewRecord(null);
        List<NetworkDevice> routers = routersOf(company);
        Set<Long> routerIds = new HashSet<>();
        routers.forEach(r -> routerIds.add(r.getId()));
        List<NetPackage> packages = packageRepository.findAll().stream()
                .filter(p -> p.getCompanyId() != null && p.getCompanyId().trim().equalsIgnoreCase(company))
                .sorted(java.util.Comparator.comparing(NetPackage::getPackageCategory,
                                java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                        .thenComparing(NetPackage::getPrice, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .toList();
        Map<Long, Set<Long>> links = linksOf(packages.stream().map(NetPackage::getIdxno).toList());
        List<PackageAvailability> rows = new ArrayList<>();
        for (NetPackage p : packages) {
            // a link to a router that has since been retired is not shown
            List<Long> on = links.getOrDefault(p.getIdxno(), Set.of()).stream().filter(routerIds::contains).sorted().toList();
            rows.add(new PackageAvailability(p.getIdxno(), p.getPackageName(), p.getPackageCategory(), p.getPrice(),
                    Boolean.TRUE.equals(p.getActiveStatus()), Boolean.TRUE.equals(p.getIsApproved()), scopeOf(p), on));
        }
        return new Availability(company, routers.stream()
                .map(r -> new RouterView(r.getId(), r.getName(), firstText(r.getSite(), r.getLocation()),
                        Boolean.TRUE.equals(r.getOnline())))
                .toList(), rows);
    }

    /** True when the package may be shown and sold on this router ({@code null} = router unknown). */
    public boolean offeredOn(NetPackage pkg, Long routerId) {
        if (!SCOPE_SELECTED.equals(scopeOf(pkg))) {
            return true;
        }
        if (routerId == null) {
            return false;
        }
        Integer n = jdbc.queryForObject("SELECT count(*) FROM net_package_routers WHERE package_id = ? AND router_id = ?",
                Integer.class, pkg.getIdxno(), routerId);
        return n != null && n > 0;
    }

    /** Refuses a sale of a package that is not offered on the router the customer is connected to. */
    public void requireOfferedOn(NetPackage pkg, Long routerId) {
        if (!offeredOn(pkg, routerId)) {
            log.warn("[Packages] sale refused: package {} ({}) is not offered on router {}", pkg.getIdxno(),
                    pkg.getPackageName(), routerId);
            throw new CodedApiException(PACKAGE_NOT_OFFERED_HERE,
                    "This package is not available at this location. Please choose another package.",
                    HttpStatus.CONFLICT);
        }
    }

    public static final String PACKAGE_NEEDS_ROUTER = "PACKAGE_NEEDS_ROUTER";

    /**
     * Vouchers are minted for a package on a router. A voucher is never refused at
     * redemption because of where its package is sold (the customer already holds it), so
     * the rule is applied here, when the stock is made:
     * <ul>
     *   <li>minted for a named router (every sale): the package must be offered on it;</li>
     *   <li>minted for no particular router: only a package offered on every router, since
     *       such a voucher can be redeemed at any site of the company.</li>
     * </ul>
     */
    public void requireMintableOn(NetPackage pkg, NetworkDevice router, boolean routerNamed) {
        if (!SCOPE_SELECTED.equals(scopeOf(pkg))) {
            return;
        }
        if (!routerNamed) {
            throw new CodedApiException(PACKAGE_NEEDS_ROUTER,
                    "\"" + pkg.getPackageName() + "\" is sold only at chosen routers. Choose the router these "
                            + "vouchers are for.", HttpStatus.BAD_REQUEST);
        }
        if (router == null || !offeredOn(pkg, router.getId())) {
            throw new CodedApiException(PACKAGE_NOT_OFFERED_HERE,
                    "\"" + pkg.getPackageName() + "\" is not sold at " + (router == null ? "this router" : router.getName())
                            + ". Switch it on for that router under System > Packages, or choose another package.",
                    HttpStatus.CONFLICT);
        }
    }

    /** The packages of a list that are offered on one router ({@code null} router: the list as it is). */
    public List<com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse> offeredOn(
            List<com.ikonex.ibs_api.systemsetup.dto.NetPackageResponse> packages, Long routerId) {
        if (routerId == null || packages == null || packages.isEmpty()) {
            return packages;
        }
        Set<Long> onThisRouter = new HashSet<>(jdbc.queryForList(
                "SELECT package_id FROM net_package_routers WHERE router_id = ?", Long.class, routerId));
        return packages.stream()
                .filter(p -> !SCOPE_SELECTED.equalsIgnoreCase(p.getRouterScope()) || onThisRouter.contains(p.getIdxno()))
                .toList();
    }

    /** The portal's package list, without the packages that are not offered on its router. */
    public List<PublicPackageResponse> filterOfferedOn(List<PublicPackageResponse> catalog, Long routerId) {
        if (catalog == null || catalog.isEmpty()) {
            return catalog;
        }
        List<Long> ids = catalog.stream().map(PublicPackageResponse::getIdxno).filter(java.util.Objects::nonNull).toList();
        if (ids.isEmpty()) {
            return catalog;
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        Set<Long> selectedScope = new HashSet<>(jdbc.queryForList(
                "SELECT idxno FROM net_packages WHERE router_scope = 'SELECTED' AND idxno IN (" + in + ")",
                Long.class, ids.toArray()));
        if (selectedScope.isEmpty()) {
            return catalog;
        }
        Set<Long> onThisRouter = routerId == null ? Set.of() : new HashSet<>(jdbc.queryForList(
                "SELECT package_id FROM net_package_routers WHERE router_id = ?", Long.class, routerId));
        return catalog.stream()
                .filter(p -> !selectedScope.contains(p.getIdxno()) || onThisRouter.contains(p.getIdxno()))
                .toList();
    }

    // ------------------------------------------------------------------ changing

    /** Sets the whole list at once: ALL, or SELECTED with the routers named. */
    @Transactional
    public PackageAvailability setRouters(Long packageId, RoutersRequest request) {
        NetPackage pkg = requirePackage(packageId);
        String scope = request == null || request.scope() == null ? "" : request.scope().trim().toUpperCase();
        if (!SCOPE_ALL.equals(scope) && !SCOPE_SELECTED.equals(scope)) {
            throw new ApiException("scope must be ALL or SELECTED.", HttpStatus.BAD_REQUEST);
        }
        Set<Long> wanted = new LinkedHashSet<>();
        if (SCOPE_SELECTED.equals(scope)) {
            Set<Long> own = companyRouterIds(pkg.getCompanyId());
            for (Long id : request.routerIds() == null ? List.<Long>of() : request.routerIds()) {
                if (id == null || !own.contains(id)) {
                    throw new ApiException("Router not found in the package's company.", HttpStatus.NOT_FOUND);
                }
                wanted.add(id);
            }
        }
        write(pkg, scope, wanted);
        return view(pkg);
    }

    /** One switch of the grid: this package on this router, on or off. */
    @Transactional
    public PackageAvailability toggle(Long packageId, Long routerId, boolean offered) {
        NetPackage pkg = requirePackage(packageId);
        Set<Long> own = companyRouterIds(pkg.getCompanyId());
        if (routerId == null || !own.contains(routerId)) {
            throw new ApiException("Router not found in the package's company.", HttpStatus.NOT_FOUND);
        }
        Set<Long> on = SCOPE_SELECTED.equals(scopeOf(pkg))
                ? new LinkedHashSet<>(linksOf(List.of(packageId)).getOrDefault(packageId, Set.of()))
                : new LinkedHashSet<>(own);            // ALL: every router is on today
        on.retainAll(own);
        if (offered) {
            on.add(routerId);
        } else {
            on.remove(routerId);
        }
        // every router on again: back to ALL, so routers added later get the package too
        boolean all = on.containsAll(own);
        write(pkg, all ? SCOPE_ALL : SCOPE_SELECTED, all ? Set.of() : on);
        return view(pkg);
    }

    private void write(NetPackage pkg, String scope, Set<Long> routerIds) {
        jdbc.update("DELETE FROM net_package_routers WHERE package_id = ?", pkg.getIdxno());
        if (SCOPE_SELECTED.equals(scope)) {
            for (Long routerId : routerIds) {
                jdbc.update("INSERT INTO net_package_routers (tenant_id, package_id, router_id, created_by) "
                                + "SELECT p.tenant_id, p.idxno, ?, ? FROM net_packages p WHERE p.idxno = ?",
                        routerId, SecurityUtils.getCurrentUsername(), pkg.getIdxno());
            }
        }
        pkg.setRouterScope(scope);
        packageRepository.saveAndFlush(pkg);
        log.info("[Packages] package {} ({}) now offered on {} by {}", pkg.getIdxno(), pkg.getPackageName(),
                SCOPE_ALL.equals(scope) ? "all routers" : "routers " + routerIds, SecurityUtils.getCurrentUsername());
    }

    // ------------------------------------------------------------------ helpers

    private PackageAvailability view(NetPackage pkg) {
        List<Long> on = linksOf(List.of(pkg.getIdxno())).getOrDefault(pkg.getIdxno(), Set.of()).stream().sorted().toList();
        return new PackageAvailability(pkg.getIdxno(), pkg.getPackageName(), pkg.getPackageCategory(), pkg.getPrice(),
                Boolean.TRUE.equals(pkg.getActiveStatus()), Boolean.TRUE.equals(pkg.getIsApproved()), scopeOf(pkg), on);
    }

    /** A package of another company is "not found", like every other record of another company. */
    private NetPackage requirePackage(Long packageId) {
        NetPackage pkg = packageRepository.findById(packageId)
                .orElseThrow(() -> new ApiException("Package not found", HttpStatus.NOT_FOUND));
        companyAccess.requireOrNotFound(pkg.getCompanyId(), "Package not found");
        return pkg;
    }

    private List<NetworkDevice> routersOf(String company) {
        return deviceRepository.findByActiveTrueAndCompanyIdIgnoreCase(company).stream()
                .filter(d -> d.getDeviceType() == null || "MIKROTIK".equalsIgnoreCase(d.getDeviceType()))
                .sorted(java.util.Comparator.comparing(NetworkDevice::getName,
                        java.util.Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)))
                .toList();
    }

    private Set<Long> companyRouterIds(String company) {
        Set<Long> ids = new LinkedHashSet<>();
        if (company != null) {
            routersOf(company.trim()).forEach(r -> ids.add(r.getId()));
        }
        return ids;
    }

    private Map<Long, Set<Long>> linksOf(Collection<Long> packageIds) {
        Map<Long, Set<Long>> result = new HashMap<>();
        if (packageIds.isEmpty()) {
            return result;
        }
        String in = String.join(",", java.util.Collections.nCopies(packageIds.size(), "?"));
        jdbc.query("SELECT package_id, router_id FROM net_package_routers WHERE package_id IN (" + in + ")",
                rs -> {
                    result.computeIfAbsent(rs.getLong(1), k -> new LinkedHashSet<>()).add(rs.getLong(2));
                }, packageIds.toArray());
        return result;
    }

    private static String scopeOf(NetPackage pkg) {
        return SCOPE_SELECTED.equalsIgnoreCase(pkg.getRouterScope()) ? SCOPE_SELECTED : SCOPE_ALL;
    }

    private static String firstText(String a, String b) {
        return a != null && !a.isBlank() ? a : (b != null && !b.isBlank() ? b : null);
    }
}
