package com.ikonex.ibs_api.systemsetup.dto;

/**
 * Package source-of-truth table (BACKEND_API_CONCERNS #17), shared by the
 * {@code @Operation} descriptions of every package-listing and package-consuming
 * endpoint so the contract is stated once.
 */
public final class PackageCatalogDocs {

    private PackageCatalogDocs() {
    }

    public static final String SOURCE_OF_TRUTH = """
            Package source of truth (BACKEND_API_CONCERNS #17):

            | Product | List endpoint -> consuming endpoint | Package ID type | Price source |
            |---|---|---|---|
            | Admin package management | GET/POST/PATCH /api/v1/system/packages (auth, tenant-scoped) | net_packages.idxno (Long) | net_packages.price |
            | Hotspot purchase (captive portal) | GET /api/v1/hotspot/packages?routerIdentity=&clientIp=&companyId= -> POST /api/v1/hotspot/initiate | net_packages.idxno, serviceType HOTSPOT (TV also accepted: the portal sells TV) | net_packages.price re-read at initiate; the STK amount is that price |
            | Voucher generation | GET /api/v1/system/packages/category/{category}?includeInactive=false or /api/v1/system/packages/active (auth) -> POST /api/v1/hotspot/vouchers/create or POST /api/v1/finance/voucher-batches | net_packages.idxno, serviceType HOTSPOT only | net_packages.price at mint, snapshotted per voucher (amountPaid) and per batch (unitPrice); send expectedUnitPrice to get 409 PACKAGE_CHANGED (data.serverUnitPrice) if it moved |
            | TV purchase | GET /api/v1/tv/packages/eligible -> POST /api/v1/tv/payments/initiate | net_packages.idxno, serviceType/category TV | net_packages.price; submittedAmount must match (409 AMOUNT_MISMATCH) |

            All four catalogs share one id space (net_packages.idxno), so an id is only valid for the product its
            serviceType names: a mismatch is 422 PACKAGE_NOT_SELLABLE_FOR_PRODUCT, another tenant's package is
            404 PACKAGE_NOT_FOUND, an inactive one 409 PACKAGE_INACTIVE, an unapproved one 409 PACKAGE_NOT_APPROVED.
            Price, validity, speed and active status are read from the same net_packages row on every request;
            the only copies are the per-voucher / per-batch snapshots taken at sale time.
            Public catalogs accept a bare companyId by design: price lists are public, not secret.
            Money fields (price, amountPaid, unitPrice, totalValue) are KES decimal strings at scale 2.
            PPPoE plans live in pppoe_packages (separate id space, not tenant-scoped yet) and are not interchangeable.
            """;
}
