package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.CodedApiException;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Single server-side gate every sale/mint path runs before it uses a package
 * (BACKEND_API_CONCERNS #12 "validates package ownership", #17 "rejects a package
 * from the wrong product/category with a clear error").
 * <p>
 * Checks, in this order (first failure wins):
 * <ol>
 *   <li>exists → else 404 {@code PACKAGE_NOT_FOUND}</li>
 *   <li>tenant: when a company scope is given and the package carries a company,
 *       they must match → else 404 {@code PACKAGE_NOT_FOUND} (a 404, not a 403,
 *       so one tenant cannot probe another tenant's package ids). Legacy packages
 *       with a NULL company are treated as platform-wide and pass.</li>
 *   <li>product: {@link #productOf(NetPackage)} must be in the allowed set →
 *       else 422 {@code PACKAGE_NOT_SELLABLE_FOR_PRODUCT}</li>
 *   <li>active → else 409 {@code PACKAGE_INACTIVE}</li>
 *   <li>approved → else 409 {@code PACKAGE_NOT_APPROVED}</li>
 * </ol>
 * Product is {@code net_packages.service_type} (HOTSPOT | TV), not
 * {@code package_category}: in live data the category holds the duration bucket
 * (Hourly, Daily, Weekly, Monthly, HOTSPOT), while service_type is set on insert
 * by {@link NetPackage#prePersist()}. A blank service_type falls back to the same
 * rule prePersist uses (category TV → TV, else HOTSPOT).
 */
@Component
@RequiredArgsConstructor
public class NetPackageGuard {

    public static final String PACKAGE_NOT_FOUND = "PACKAGE_NOT_FOUND";
    public static final String PACKAGE_NOT_SELLABLE_FOR_PRODUCT = "PACKAGE_NOT_SELLABLE_FOR_PRODUCT";
    public static final String PACKAGE_INACTIVE = "PACKAGE_INACTIVE";
    public static final String PACKAGE_NOT_APPROVED = "PACKAGE_NOT_APPROVED";

    /** Products a package can be sold as. */
    public enum Product { HOTSPOT, TV, OTHER }

    private final NetPackageRepository netPackageRepository;

    /** Loads the package and applies every check. */
    public NetPackage requireSellable(Long packageId, String companyScope, Product expected, Product... alsoAllowed) {
        if (packageId == null) {
            throw new CodedApiException(PACKAGE_NOT_FOUND, "Package ID is required", HttpStatus.NOT_FOUND);
        }
        NetPackage pkg = netPackageRepository.findById(packageId)
                .orElseThrow(() -> notFound(packageId));
        requireSellable(pkg, companyScope, expected, alsoAllowed);
        return pkg;
    }

    /** Applies every check to an already-loaded package. */
    public void requireSellable(NetPackage pkg, String companyScope, Product expected, Product... alsoAllowed) {
        if (pkg == null) {
            throw new CodedApiException(PACKAGE_NOT_FOUND, "Package not found", HttpStatus.NOT_FOUND);
        }
        requireCompany(pkg, companyScope);

        Set<Product> allowed = EnumSet.of(expected, alsoAllowed);
        Product actual = productOf(pkg);
        if (!allowed.contains(actual)) {
            throw new CodedApiException(PACKAGE_NOT_SELLABLE_FOR_PRODUCT,
                    "Package " + pkg.getIdxno() + " is a " + actual + " package and cannot be sold as "
                            + allowed.stream().map(Enum::name).collect(Collectors.joining(" or ")),
                    HttpStatus.UNPROCESSABLE_ENTITY);
        }
        if (!Boolean.TRUE.equals(pkg.getActiveStatus())) {
            throw new CodedApiException(PACKAGE_INACTIVE,
                    "Package " + pkg.getIdxno() + " is inactive", HttpStatus.CONFLICT);
        }
        if (!Boolean.TRUE.equals(pkg.getIsApproved())) {
            throw new CodedApiException(PACKAGE_NOT_APPROVED,
                    "Package " + pkg.getIdxno() + " is not approved for sale", HttpStatus.CONFLICT);
        }
    }

    /** Tenant check only. A null scope (SYSADMIN union, or public path before tenant resolution) skips it. */
    public void requireCompany(NetPackage pkg, String companyScope) {
        String pkgCompany = blankToNull(pkg.getCompanyId());
        String scope = blankToNull(companyScope);
        if (scope != null && pkgCompany != null && !pkgCompany.equalsIgnoreCase(scope)) {
            throw notFound(pkg.getIdxno());
        }
    }

    /** HOTSPOT | TV | OTHER, from service_type with the prePersist fallback. */
    public static Product productOf(NetPackage pkg) {
        String serviceType = blankToNull(pkg.getServiceType());
        if (serviceType == null) {
            return "TV".equalsIgnoreCase(blankToNull(pkg.getPackageCategory())) ? Product.TV : Product.HOTSPOT;
        }
        return switch (serviceType.toUpperCase(Locale.ROOT)) {
            case "HOTSPOT" -> Product.HOTSPOT;
            case "TV" -> Product.TV;
            default -> Product.OTHER;
        };
    }

    private static CodedApiException notFound(Long packageId) {
        return new CodedApiException(PACKAGE_NOT_FOUND, "Package not found: " + packageId, HttpStatus.NOT_FOUND);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
