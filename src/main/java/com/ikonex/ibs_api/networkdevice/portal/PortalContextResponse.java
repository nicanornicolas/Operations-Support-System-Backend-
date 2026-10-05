package com.ikonex.ibs_api.networkdevice.portal;

/**
 * What the hotspot purchase page shows about the company whose router served it. Brand
 * values only: no ids beyond the public company code, no secrets.
 *
 * @param routerVerified true when the company came from a signed router id
 */
public record PortalContextResponse(String companyCode, String companyName, String logoUrl,
                                    String primaryColor, String secondaryColor,
                                    String supportPhone, String supportEmail, boolean routerVerified) {
}
