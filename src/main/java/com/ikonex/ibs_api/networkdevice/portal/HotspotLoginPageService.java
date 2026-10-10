package com.ikonex.ibs_api.networkdevice.portal;

import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * Renders the {@code login.html} a MikroTik hotspot serves (blueprint 6.4). One page per
 * router: it carries the router's signed public id and the name of the company that owns
 * the router, and sends the customer to that company's purchase page. The page is a
 * template rendered here, never a hand-edited file.
 */
@Slf4j
@Service
public class HotspotLoginPageService {

    private static final String TEMPLATE = "hotspot/branding/router-login.html";

    private final RouterIdSigner signer;
    private final CompanyRepository companyRepository;
    private final NetworkDeviceRepository deviceRepository;
    private final String portalBaseUrl;
    private final String brandingBaseUrl;
    private final String template;

    /** Field-injected so the constructor used by existing callers and tests stays as it is. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository sessionRepository;

    public HotspotLoginPageService(RouterIdSigner signer,
                                   CompanyRepository companyRepository,
                                   NetworkDeviceRepository deviceRepository,
                                   @Value("${hotspot.portal.base-url:}") String portalBaseUrl,
                                   @Value("${hotspot.branding.base-url:${IBS_BRANDING_BASE:}}") String brandingBaseUrl) {
        this.signer = signer;
        this.companyRepository = companyRepository;
        this.deviceRepository = deviceRepository;
        this.portalBaseUrl = trimSlash(portalBaseUrl);
        this.brandingBaseUrl = trimSlash(brandingBaseUrl);
        this.template = loadTemplate();
    }

    /** The page for one router. Fails when no signing key or no purchase-page address is configured. */
    public String render(NetworkDevice router) {
        Company company = companyRepository.findByCode(router.getCompanyId())
                .orElseThrow(() -> new IllegalStateException("Router " + router.getName() + " has no company"));
        String portalUrl = portalUrl(company);
        return template
                .replace("${companyName}", HtmlUtils.htmlEscape(company.getName()))
                .replace("${portalUrl}", portalUrl)
                .replace("${rid}", router.getPublicId().toString())
                .replace("${sig}", signer.sign(router.getPublicId()));
    }

    /**
     * Address a router fetches its own page from ({@code /tool fetch}). The signature is
     * part of the address, so only the holder of a router's signed id can get its page.
     */
    public Optional<String> fetchUrl(NetworkDevice router) {
        return fetchUrl(router, null);
    }

    /**
     * {@link #fetchUrl(NetworkDevice)} with an address to use when none is configured. The
     * page must never depend on one optional setting: without it a router keeps whatever
     * {@code login.html} it had before, which on a reused router is another network's page.
     * Order: the configured address, the caller's, then the address this router fetched its
     * provisioning script from (it is known to reach that one).
     */
    public Optional<String> fetchUrl(NetworkDevice router, String fallbackBaseUrl) {
        if (!signer.canSign() || router.getPublicId() == null) {
            return Optional.empty();
        }
        String base = brandingBaseUrl;
        if (base.isEmpty()) {
            base = trimSlash(fallbackBaseUrl);
        }
        if (base.isEmpty() && sessionRepository != null && router.getId() != null) {
            base = sessionRepository.findFirstByDeviceIdOrderByCreatedAtDesc(router.getId())
                    .map(session -> trimSlash(session.getBootstrapOrigin())).orElse("");
        }
        if (base.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(base + "/api/v1/hotspot/branding/router/" + router.getPublicId()
                + "/login.html?sig=" + signer.sign(router.getPublicId()));
    }

    /**
     * Size in bytes of the page this router gets now, for {@link HotspotLoginPageCheck}.
     * Empty when the page cannot be rendered (no signing key, no company).
     */
    public Optional<Integer> expectedBytes(NetworkDevice router) {
        if (!signer.canSign() || router.getPublicId() == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(render(router).getBytes(StandardCharsets.UTF_8).length);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The device row reached at one of these management addresses. */
    public Optional<NetworkDevice> deviceForAddress(String... addresses) {
        for (String address : addresses) {
            if (address == null || address.isBlank()) {
                continue;
            }
            Optional<NetworkDevice> device = deviceRepository.findByIpAddress(address.trim());
            if (device.isPresent()) {
                return device;
            }
        }
        return Optional.empty();
    }

    /** {@link #fetchUrl} for the router reached at one of these management addresses. */
    public Optional<String> fetchUrlForAddress(String... addresses) {
        for (String address : addresses) {
            if (address == null || address.isBlank()) {
                continue;
            }
            Optional<String> url = deviceRepository.findByIpAddress(address.trim()).flatMap(this::fetchUrl);
            if (url.isPresent()) {
                return url;
            }
        }
        return Optional.empty();
    }

    /** A company's own verified domain when it has one, else the platform purchase page. */
    private String portalUrl(Company company) {
        if (Boolean.TRUE.equals(company.getCustomDomainVerified())
                && company.getCustomDomain() != null && !company.getCustomDomain().isBlank()) {
            return "https://" + company.getCustomDomain().trim() + "/hotspot";
        }
        if (portalBaseUrl.isEmpty()) {
            throw new IllegalStateException("hotspot.portal.base-url is not configured");
        }
        return portalBaseUrl;
    }

    private static String trimSlash(String url) {
        return url == null ? "" : url.trim().replaceAll("/+$", "");
    }

    private static String loadTemplate() {
        try {
            return new String(new ClassPathResource(TEMPLATE).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Missing hotspot login page template " + TEMPLATE, ex);
        }
    }
}
