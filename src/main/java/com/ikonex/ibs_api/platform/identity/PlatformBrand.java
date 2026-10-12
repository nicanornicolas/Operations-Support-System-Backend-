package com.ikonex.ibs_api.platform.identity;

import com.ikonex.ibs_api.domain.company.service.TenantBranding;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The Ikonex brand: shown on the sign-in page before the account is known, to system
 * administrators, and on a hotspot portal whose router is not recognised.
 * Settings (api.env): PLATFORM_BRAND_NAME, PLATFORM_BRAND_PRIMARY_COLOR, PLATFORM_BRAND_SECONDARY_COLOR,
 * PLATFORM_BRAND_LOGO_URL, PLATFORM_BRAND_SUPPORT_PHONE, PLATFORM_BRAND_SUPPORT_EMAIL.
 */
@Component
public class PlatformBrand {

    @Value("${platform.brand.name:Ikonex Systems}")
    private String name;

    @Value("${platform.brand.primary-color:#f59e0b}")
    private String primaryColor;

    @Value("${platform.brand.secondary-color:#18181b}")
    private String secondaryColor;

    @Value("${platform.brand.logo-url:}")
    private String logoUrl;

    @Value("${platform.brand.support-phone:}")
    private String supportPhone;

    @Value("${platform.brand.support-email:}")
    private String supportEmail;

    public TenantBranding get() {
        return new TenantBranding(null, name, name, null, primaryColor, secondaryColor,
                blankToNull(logoUrl), blankToNull(supportPhone), blankToNull(supportEmail));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}