package com.ikonex.ibs_api.tv.service;

import com.ikonex.ibs_api.common.util.ApiTime;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.entitlement.entity.EntitlementStatus;
import com.ikonex.ibs_api.domain.entitlement.entity.ServiceEntitlement;
import com.ikonex.ibs_api.domain.entitlement.repository.ServiceEntitlementRepository;
import com.ikonex.ibs_api.domain.reconciliation.service.TvProvisioningService;
import com.ikonex.ibs_api.networkdevice.entity.HotspotSession;
import com.ikonex.ibs_api.networkdevice.repository.HotspotSessionRepository;
import com.ikonex.ibs_api.networkdevice.service.HotspotSessionService;
import com.ikonex.ibs_api.systemsetup.entity.NetPackage;
import com.ikonex.ibs_api.systemsetup.repository.NetPackageRepository;
import com.ikonex.ibs_api.systemsetup.service.NetPackageGuard;
import com.ikonex.ibs_api.tv.dto.TvVoucherRedeemRequest;
import com.ikonex.ibs_api.tv.dto.TvVoucherRedeemResponse;
import com.ikonex.ibs_api.tv.exception.TvApiException;
import com.ikonex.ibs_api.tv.exception.TvErrorCodes;
import com.ikonex.ibs_api.tv.security.TvCaller;
import com.ikonex.ibs_api.tv.security.TvRateLimiter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Redeems a TV voucher for a TV's MAC.
 * <p>
 * A TV voucher grants exactly what a paid TV purchase grants: the TV entitlement and the
 * MAC login, through {@link TvProvisioningService}. A TV that still has time gets the
 * voucher's time added on top. Nothing is posted to the ledger here: a sold voucher batch
 * was posted when it was sold.
 * <p>
 * The voucher row is marked used (MAC bound, redeemedAt set) but keeps no expiry of its
 * own, so the hotspot expiry sweep never acts on it; the entitlement's expiry is the only
 * one for the TV, whether its time was paid for or came from a voucher.
 * <p>
 * Who may redeem: the TV portal at the router the voucher was sold for (a voucher minted
 * for no particular router is valid on any router of its company), or staff of the
 * voucher's company from the dashboard against a typed MAC.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TvVoucherService {

    private static final Set<String> STAFF_ROLES = Set.of("SYSADMIN", "ADMIN", "01", "02", "03");
    private static final Set<String> VOID_STATUSES = Set.of("DISCONNECTED", "FAILED", "EXPIRED", "REVOKED");

    private final HotspotSessionRepository sessionRepository;
    private final NetPackageRepository netPackageRepository;
    private final ServiceEntitlementRepository entitlementRepository;
    private final TvProvisioningService tvProvisioningService;
    private final HotspotSessionService hotspotSessionService;
    private final TvRateLimiter rateLimiter;

    @Transactional
    public TvVoucherRedeemResponse redeem(TvVoucherRedeemRequest request, TvCaller caller, String serverClientIp) {
        // the same per-address limit as device verification: codes cannot be guessed at speed
        rateLimiter.checkVerify(serverClientIp);

        String mac;
        String ownerPhone;
        if (caller.isPortal()) {
            mac = caller.boundMac();
            ownerPhone = caller.boundPhone();
            if (request.getMacAddress() != null && !request.getMacAddress().isBlank()
                    && !TvPrepaymentService.normalizeMac(request.getMacAddress()).equals(mac)) {
                throw mismatch("device");
            }
            if (request.getCustomerPhone() != null && !request.getCustomerPhone().isBlank()
                    && !TvPrepaymentService.normalizePhone(request.getCustomerPhone()).equals(ownerPhone)) {
                throw mismatch("phone");
            }
        } else {
            if (caller.role() == null || !STAFF_ROLES.contains(caller.role().toUpperCase(Locale.ROOT))) {
                throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.TENANT_FORBIDDEN,
                        "Only staff can redeem a TV voucher for a typed MAC");
            }
            mac = TvPrepaymentService.normalizeMac(request.getMacAddress());
            ownerPhone = TvPrepaymentService.normalizePhone(request.getCustomerPhone());
        }
        String company = caller.companyCode();
        String code = request.getVoucherCode() == null ? "" : request.getVoucherCode().trim().toUpperCase(Locale.ROOT);
        if (code.isEmpty()) {
            throw notFound();
        }

        // Locked: a second redemption of the same code waits here and then sees it used.
        HotspotSession voucher = sessionRepository.lockByVoucherCode(code).stream().findFirst()
                .filter(s -> company != null && company.equalsIgnoreCase(s.getCompanyId()))
                .orElseThrow(TvVoucherService::notFound);
        NetPackage pkg = voucher.getPackageId() == null ? null
                : netPackageRepository.findById(voucher.getPackageId()).orElse(null);
        if (pkg == null || NetPackageGuard.productOf(pkg) != NetPackageGuard.Product.TV) {
            throw new TvApiException(HttpStatus.CONFLICT, TvErrorCodes.VOUCHER_NOT_TV,
                    "This is not a TV voucher. Use it on the Wi-Fi page under \"Hotspot\".");
        }
        String status = voucher.getSessionStatus() == null ? "" : voucher.getSessionStatus().toUpperCase(Locale.ROOT);
        if (VOID_STATUSES.contains(status) || "PAUSED".equals(status) || "PENDING".equals(status)) {
            throw new TvApiException(HttpStatus.GONE, TvErrorCodes.VOUCHER_VOID,
                    "This voucher has been disabled or revoked.");
        }

        if (voucher.getRedeemedAt() != null) {
            if (mac.equalsIgnoreCase(voucher.getMacAddress())) {
                // a retry of a redemption that already went through
                return response(code, mac, pkg, false, true, currentExpiry(mac, company));
            }
            throw new TvApiException(HttpStatus.CONFLICT, TvErrorCodes.VOUCHER_USED,
                    "This voucher has already been used for another TV.");
        }

        Long servingRouterId = voucher.getDevice() != null ? voucher.getDevice().getId() : null;
        if (caller.isPortal()) {
            if (Boolean.TRUE.equals(voucher.getDeviceLocked()) && servingRouterId != null
                    && !servingRouterId.equals(caller.routerId())) {
                throw new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.VOUCHER_WRONG_SITE,
                        "This voucher is only valid at the site where it was sold.");
            }
            if (caller.routerId() != null) {
                servingRouterId = caller.routerId();
            }
        }
        if (tvProvisioningService.phoneOwnedByOtherTenant(ownerPhone, company)) {
            throw new TvApiException(HttpStatus.CONFLICT, TvErrorCodes.CUSTOMER_PHONE_OTHER_TENANT,
                    "This phone is registered with another provider; contact support");
        }

        boolean extended = entitlementRepository.countByMacAddressAndStatus(mac, EntitlementStatus.ACTIVE) > 0;
        ServiceEntitlement entitlement = tvProvisioningService.provisionTvForPayment(
                null, ownerPhone, mac, pkg.getIdxno(), company, stationOf(voucher), servingRouterId,
                orderNumber(code), voucher.getAmountPaid());

        LocalDateTime now = BusinessTime.nowEat();
        voucher.setMacAddress(mac);
        voucher.setClientPhone(ownerPhone);
        voucher.setRedeemedAt(now);
        voucher.setStartedAt(now);
        voucher.setExpiresAt(null);
        sessionRepository.save(voucher);

        Long routerForLogin = servingRouterId;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    // the login rows are committed: have the router log the TV in without a reconnect
                    hotspotSessionService.retryMacLogin(routerForLogin, mac);
                }
            });
        }
        log.info("[TV-VOUCHER] Voucher {} redeemed for MAC {} (company {}, router {}, by {}, extended={})",
                code, mac, company, servingRouterId, caller.isPortal() ? "portal" : caller.username(), extended);
        return response(code, mac, pkg, extended, false,
                entitlement != null ? entitlement.getExpiresAt() : currentExpiry(mac, company));
    }

    /** Anchors the entitlement's service order; one per voucher code, so a retry never adds time twice. */
    static String orderNumber(String code) {
        String number = "TVV-" + code;
        return number.length() > 50 ? number.substring(0, 50) : number;
    }

    private LocalDateTime currentExpiry(String mac, String company) {
        try {
            return entitlementRepository.findByMacAddressAndServiceTypeAndStatus(
                            mac, com.ikonex.ibs_api.domain.reconciliation.entity.ServiceType.TV, EntitlementStatus.ACTIVE)
                    .map(ServiceEntitlement::getExpiresAt)
                    .orElse(null);
        } catch (org.springframework.dao.IncorrectResultSizeDataAccessException several) {
            return null; // the same MAC active in two companies: only informational here
        }
    }

    private static Long stationOf(HotspotSession voucher) {
        String station = voucher.getStationId();
        return station != null && station.matches("\\d{1,18}") ? Long.valueOf(station) : null;
    }

    private static TvVoucherRedeemResponse response(String code, String mac, NetPackage pkg, boolean extended,
                                                    boolean alreadyRedeemed, LocalDateTime expiresAt) {
        return TvVoucherRedeemResponse.builder()
                .voucherCode(code)
                .macAddress(mac)
                .packageName(pkg.getPackageName())
                .extended(extended)
                .alreadyRedeemed(alreadyRedeemed)
                .tvAccessExpiresAt(Optional.ofNullable(expiresAt).map(ApiTime::fromEat).orElse(null))
                .build();
    }

    private static TvApiException notFound() {
        // the same answer for an unknown code and another company's code
        return new TvApiException(HttpStatus.NOT_FOUND, TvErrorCodes.VOUCHER_NOT_FOUND,
                "Voucher not found. Check the code and try again.");
    }

    private static TvApiException mismatch(String field) {
        return new TvApiException(HttpStatus.FORBIDDEN, TvErrorCodes.PORTAL_TOKEN_MISMATCH,
                "TV portal token was issued for a different " + field, java.util.Map.of("field", field));
    }
}
