package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.network.infrastructure.entity.Station;
import com.ikonex.ibs_api.network.infrastructure.repository.StationRepository;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenRequest;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenResponse;
import com.ikonex.ibs_api.networkdevice.dto.ProvisioningStatusResponse;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession;
import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSessionStatus;
import com.ikonex.ibs_api.networkdevice.portal.HotspotLoginPageService;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdevice.util.RouterOsVersion;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import com.ikonex.ibs_api.networkdevice.util.WireGuardKeyUtil;
import com.ikonex.ibs_api.networkdiscovery.entity.NetworkRouter;
import com.ikonex.ibs_api.networkdiscovery.repository.NetworkRouterRepository;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Zero-touch provisioning of a MikroTik router, in this order:
 * <ol>
 *   <li>register: the dashboard creates the router's records, reserves its tunnel address and
 *       issues a one-line fetch command ({@link #createBootstrapToken});</li>
 *   <li>deliver: the router fetches its script, which brings up the tunnel and the services
 *       ({@link #deliverProvisioningScript});</li>
 *   <li>complete: the last line of the script reports back ({@link #completeProvisioning}).</li>
 * </ol>
 * The backend can reach a router only over the tunnel this creates, so reading the router
 * (model, serial, monitoring) always comes after it.
 */
@Slf4j
@Service
public class RouterProvisioningService {

    /** {@code network_device.wireguard_status} of a router this service created. */
    static final String STATUS_PENDING = "ZTP_PENDING";
    static final String STATUS_PROVISIONED = "PROVISIONED";
    static final String STATUS_CONNECTED = "CONNECTED";
    private static final Set<String> ZTP_STATUSES = Set.of(STATUS_PENDING, STATUS_PROVISIONED, STATUS_CONNECTED);
    private static final String DEFAULT_API_USERNAME = "ibs-api";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final NetworkDeviceRepository deviceRepository;
    private final NetworkRouterRepository routerRepository;
    private final ProvisioningSessionRepository sessionRepository;
    private final StationRepository stationRepository;
    private final CompanyRepository companyRepository;
    private final ScriptTemplateEngine templateEngine;
    private final WireGuardService wireGuardService;
    private final HotspotLoginPageService loginPageService;
    private final AesEncryptionUtil encryption;
    private final TunnelIpAllocator tunnelIpAllocator;
    private final String publicBaseUrl;
    private final String portalBaseUrl;
    private final int tokenTtlMinutes;
    private final boolean checkCertificate;
    /** Same range the ZTP script gives the hotspot (ScriptTemplateEngine). */
    @org.springframework.beans.factory.annotation.Value("${ztp.hotspot.network-prefix:10.50.50}")
    private String hotspotPrefix = "10.50.50";


    public RouterProvisioningService(NetworkDeviceRepository deviceRepository, NetworkRouterRepository routerRepository,
                                     ProvisioningSessionRepository sessionRepository, StationRepository stationRepository,
                                     CompanyRepository companyRepository, ScriptTemplateEngine templateEngine,
                                     WireGuardService wireGuardService, HotspotLoginPageService loginPageService,
                                     AesEncryptionUtil encryption, TunnelIpAllocator tunnelIpAllocator,
                                     @Value("${ztp.public-base-url:${hotspot.branding.base-url:}}") String publicBaseUrl,
                                     @Value("${hotspot.portal.base-url:}") String portalBaseUrl,
                                     @Value("${ztp.token-ttl-minutes:60}") int tokenTtlMinutes,
                                     @Value("${ztp.fetch.check-certificate:false}") boolean checkCertificate) {
        this.deviceRepository = deviceRepository; this.routerRepository = routerRepository;
        this.sessionRepository = sessionRepository; this.stationRepository = stationRepository;
        this.companyRepository = companyRepository; this.templateEngine = templateEngine;
        this.wireGuardService = wireGuardService; this.loginPageService = loginPageService;
        this.encryption = encryption; this.tunnelIpAllocator = tunnelIpAllocator;
        this.publicBaseUrl = publicBaseUrl == null ? "" : publicBaseUrl.trim().replaceAll("/+$", "");
        this.portalBaseUrl = portalBaseUrl == null ? "" : portalBaseUrl.trim();
        this.tokenTtlMinutes = tokenTtlMinutes;
        this.checkCertificate = checkCertificate;
    }

    /** Optional so that tests building this class by hand need not supply it. */
    private com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker radiusSecretTracker;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setRadiusPasswordTracker(com.ikonex.ibs_api.network.radiuspassword.RadiusPasswordTracker tracker) {
        this.radiusSecretTracker = tracker;
    }

    /** True for a router this service created: its records, credentials and tunnel belong to zero-touch provisioning. */
    public static boolean isZtpManaged(NetworkDevice device) {
        return device != null && device.getWireguardStatus() != null && ZTP_STATUSES.contains(device.getWireguardStatus());
    }

    @Transactional
    public BootstrapTokenResponse createBootstrapToken(BootstrapTokenRequest request, String principalCompany, HttpServletRequest httpRequest) {
        if (!Boolean.TRUE.equals(request.getAcknowledgeDestructiveReset())) throw new IllegalArgumentException("Destructive reset acknowledgement is required");
        templateEngine.validateProvisioningConfiguration();
        try {
            wireGuardService.requireInterfaceReady();
        } catch (RuntimeException ex) {
            // without this the command is issued and every router that runs it is refused
            log.error("[ZTP] WireGuard interface is not usable: {}", ex.getMessage());
            throw new ApiException("The server's WireGuard interface cannot be used by the API, so no router can be "
                    + "provisioned right now. Ask the platform administrator to check it. (" + ex.getMessage() + ")",
                    HttpStatus.SERVICE_UNAVAILABLE);
        }
        String company = effectiveCompany(request.getCompanyCode(), principalCompany);
        String identity = request.getIdentity().trim();
        Station station = station(request.getStationIdxno(), company);

        NetworkDevice device = deviceRepository.findByNameAndCompanyId(identity, company).orElseGet(NetworkDevice::new);
        boolean existing = device.getId() != null;
        // a router that was set up by hand keeps its credentials and address: ZTP never takes it over by name
        if (existing && !isZtpManaged(device)) {
            throw new ApiException("A router named '" + identity + "' already exists and was not set up by zero-touch "
                    + "provisioning. Choose another name.", HttpStatus.CONFLICT);
        }
        revokeSessions(device.getId());
        if (!existing) {
            // the tunnel address is the router's address everywhere; its own LAN address is never stored
            String vpnIp = allocateTunnelAddress("ztp:" + company + ":" + identity);
            device.setVpnIp(vpnIp); device.setIpAddress(vpnIp);
            device.setName(identity); device.setPort(8728); device.setDeviceType("MIKROTIK"); device.setSnmpVersion("v2c");
            device.setCompanyId(company); device.setWireguardStatus(STATUS_PENDING);
            device.setActive(true); device.setOnline(false); device.setApiAuthenticated(false);
        }
        if (notBlank(request.getApiUsername())) device.setUsername(request.getApiUsername().trim());
        else if (!notBlank(device.getUsername())) device.setUsername(DEFAULT_API_USERNAME);
        if (notBlank(request.getApiPassword())) device.setPassword(encryption.encrypt(request.getApiPassword()));
        else if (!notBlank(device.getPassword())) device.setPassword(encryption.encrypt(randomSecret(24)));
        if (notBlank(request.getSnmpCommunity())) device.setSnmpCommunity(request.getSnmpCommunity().trim());
        else if (!notBlank(device.getSnmpCommunity())) device.setSnmpCommunity("ibs-" + randomSecret(12));
        if (station != null) device.setStationId(String.valueOf(station.getLocation().getIdxno()));
        else if (request.getStationId() != null) device.setStationId(request.getStationId());
        if (request.getLocation() != null) device.setLocation(request.getLocation());
        if (request.getRegion() != null) device.setRegion(request.getRegion());
        if (request.getSite() != null) device.setSite(request.getSite());
        if (request.getDescription() != null) device.setDescription(request.getDescription());
        // the ZTP script serves the hotspot on this range; portal checks ask whether a client is in it
        if (!notBlank(device.getHotspotSubnet())) device.setHotspotSubnet(hotspotPrefix + ".0/24");
        device = deviceRepository.save(device);

        NetworkRouter router = routerFor(device).orElseGet(NetworkRouter::new);
        if (router.getIdxno() == null) {
            router.setIpAddress(device.getVpnIp()); router.setVpnIp(device.getVpnIp()); router.setCompanyId(company);
            router.setStatus(true); router.setApiPort(8728); router.setWireguardEnabled(true);
            router.setAuthenticationStatus("PENDING"); router.setDiscoveryStatus("PROVISIONED"); router.setNodeStatus("PROVISIONING");
            router.setHotspotEnabled(true); router.setPppoeEnabled(true);
        }
        router.setName(device.getName());
        router.setRouterUsername(device.getUsername()); router.setRouterPassword(device.getPassword());
        if (station != null) router.setStationIdxno(station.getIdxno());
        if (request.getLocation() != null) router.setLocation(request.getLocation());
        if (request.getDescription() != null) router.setNotes(request.getDescription());
        if (request.getHotspotEnabled() != null) router.setHotspotEnabled(request.getHotspotEnabled());
        if (request.getPppoeEnabled() != null) router.setPppoeEnabled(request.getPppoeEnabled());
        if (notBlank(request.getWanInterface())) router.setInterfaceUplink(request.getWanInterface().trim());
        router = routerRepository.save(router);

        String expectedUplink = notBlank(request.getWanInterface()) ? request.getWanInterface().trim() : null;
        List<String> downlinks = downlinks(request.getDownlinkInterfaces(), expectedUplink);

        LocalDateTime expiresAt = BusinessTime.nowEat().plusMinutes(tokenTtlMinutes);
        String jti = UUID.randomUUID().toString();
        String origin = publicBaseUrl.isEmpty() ? externalOrigin(httpRequest) : publicBaseUrl;
        ProvisioningSession session = new ProvisioningSession();
        session.setSessionTokenId(jti); session.setDeviceId(device.getId()); session.setCompanyId(company);
        session.setBootstrapOrigin(origin); session.setVpnIp(device.getVpnIp()); session.setExpiresAt(expiresAt);
        // this run's choices only: the stored router field says ether1 for every router linked before
        session.setExpectedUplink(expectedUplink);
        session.setDownlinkInterfaces(downlinks.isEmpty() ? null : String.join(",", downlinks));
        sessionRepository.save(session);
        String token = templateEngine.generateBootstrapJwt(device.getId(), company, jti, expiresAt);
        // The router adds its RouterOS version to the fetch ("7.16.2", "6.49.20"; the text before the
        // first space), so a router the script is not written for is refused before its tunnel key is
        // made, and the command stays usable once the router is upgraded.
        String command = "/tool fetch url=(\"" + origin + "/api/v1/provision/bootstrap?token=" + token
                + "&ros=\" . [:pick [/system resource get version] 0 [:find ([/system resource get version] . \" \") \" \"]])"
                + " dst-path=ibs-init.rsc check-certificate=" + (checkCertificate ? "yes" : "no")
                // run detached from the terminal: the script re-homes the port the technician is plugged
                // into and rebuilds the tunnel, and an import tied to that session would stop half-way
                + "; :delay 2s; :execute script=\"/import ibs-init.rsc\" file=ibs-ztp-result"
                + "; :put \"IBS ZTP is running in the background. Wait 2 minutes, then: /log print where message~\\\"IBS ZTP\\\"\";";
        return new BootstrapTokenResponse(device.getId(), device.getName(), device.getVpnIp(), command, expiresAt,
                session.getStatus().name(), router.getIdxno(), ScriptTemplateEngine.preflightCommand(downlinks));
    }

    /** Why a router was refused: a code for its log, advice for the technician, the detail for the server log. */
    private static final class Rejection extends RuntimeException {
        private final String code;
        private final String advice;

        Rejection(String code, String advice, String detail) {
            super(detail);
            this.code = code;
            this.advice = advice;
        }
    }

    private static final String ADVICE_NEW_COMMAND = "Ask the office for a new provisioning command.";
    private static final String ADVICE_PLATFORM = "Nothing is wrong on this router: ask the office to contact the platform administrator.";

    /** What a router is served when the company of its token is not recognised. */
    public String rejection() {
        log.warn("[ZTP] Bootstrap script refused (UNKNOWN_COMMAND): the token is not valid or names no known company");
        return templateEngine.renderErrorScript("UNKNOWN_COMMAND", "Copy the whole command again, or ask the office for a new one.");
    }

    /** The company a bootstrap token was issued for, or null when the token is not valid. No database access. */
    public String companyOf(String token) {
        try {
            return templateEngine.parseBootstrapJwt(token).get("companyId", String.class);
        } catch (Exception ex) {
            return null;
        }
    }

    /** For a command issued before routers reported their version: the script checks it itself. */
    @Transactional
    public String deliverProvisioningScript(String token) {
        return deliverProvisioningScript(token, null);
    }

    /**
     * {@code reportedVersion} is what the router's {@code /system resource get version} printed. A
     * RouterOS older than {@link RouterOsVersion#MINIMUM_ZTP} is refused before anything changes:
     * no tunnel key is made and the session stays PENDING, so the same command works once the
     * router is upgraded.
     */
    @Transactional
    public String deliverProvisioningScript(String token, String reportedVersion) {
        try {
            ProvisioningSession session = openSession(token);
            Optional<RouterOsVersion> version = RouterOsVersion.parse(reportedVersion);
            if (version.isPresent() && !version.get().supportsZtp()) {
                throw new Rejection("ROUTEROS_TOO_OLD", "This router runs RouterOS " + version.get()
                        + ". Upgrade it to RouterOS " + RouterOsVersion.MINIMUM_ZTP + " or later (System > Packages > "
                        + "Check For Updates), reboot, then paste the same command again.",
                        "device " + session.getDeviceId() + " reported RouterOS " + reportedVersion);
            }
            NetworkDevice device = deviceRepository.findById(session.getDeviceId()).orElseThrow(() -> new IllegalArgumentException("Missing device"));
            String privateKey;
            if (session.getWireguardPublicKey() == null) {
                // a router provisioned before gets a new key pair: its old peer gives up the address first
                String previousKey = device.getWireguardPublicKey();
                if (notBlank(previousKey)) wireGuardService.removePeer(previousKey);
                // The record may have lost its key (written over before 2026-10-20, see
                // NetworkDeviceRepository.writeHealth) while the server still holds the address
                // under the key of an earlier command for this router: that peer gives it up too.
                for (ProvisioningSession earlier : sessionRepository.findByDeviceIdAndStatusIn(device.getId(),
                        List.of(ProvisioningSessionStatus.DELIVERED, ProvisioningSessionStatus.COMPLETED,
                                ProvisioningSessionStatus.REVOKED, ProvisioningSessionStatus.EXPIRED))) {
                    String earlierKey = earlier.getWireguardPublicKey();
                    if (notBlank(earlierKey) && !earlierKey.equals(previousKey) && !java.util.Objects.equals(earlier.getSessionTokenId(), session.getSessionTokenId())) {
                        try {
                            wireGuardService.removePeer(earlierKey);
                        } catch (RuntimeException ex) {
                            log.warn("[ZTP] Earlier tunnel peer of {} not removed: {}", device.getName(), ex.getMessage());
                        }
                    }
                }
                WireGuardKeyUtil.KeyPair keyPair = WireGuardKeyUtil.generateKeyPair();
                try {
                    wireGuardService.registerZtpPeer(keyPair.publicKey(), session.getVpnIp());
                } catch (RuntimeException ex) {
                    throw new Rejection("TUNNEL_NOT_READY", ADVICE_PLATFORM, "tunnel peer for " + session.getVpnIp()
                            + " was not added: " + ex.getMessage());
                }
                session.setWireguardPublicKey(keyPair.publicKey());
                session.setEncryptedWireguardPrivateKey(encryption.encrypt(keyPair.privateKey()));
                device.setWireguardPublicKey(keyPair.publicKey()); device.setWireguardStatus(STATUS_PROVISIONED);
                deviceRepository.save(device);
                privateKey = keyPair.privateKey();
            } else {
                privateKey = encryption.decrypt(session.getEncryptedWireguardPrivateKey());
            }
            NetworkRouter router = routerFor(device).orElse(null);
            if (router != null) {
                router.setWireguardPublicKey(device.getWireguardPublicKey());
                routerRepository.save(router);
            }
            session.setStatus(ProvisioningSessionStatus.DELIVERED); session.setDeliveredAt(BusinessTime.nowEat());
            String origin = session.getBootstrapOrigin();
            return templateEngine.compile(new ScriptTemplateEngine.ScriptParameters(
                    device.getName(), device.getUsername(), encryption.decrypt(device.getPassword()), device.getSnmpCommunity(),
                    privateKey, session.getVpnIp(),
                    session.getExpectedUplink(),
                    router == null || !Boolean.FALSE.equals(router.getHotspotEnabled()),
                    router == null || !Boolean.FALSE.equals(router.getPppoeEnabled()),
                    portalHosts(session.getCompanyId(), origin),
                    // the address this router is fetching from right now is the fallback
                    loginPageService.fetchUrl(device, origin).orElse(null),
                    origin + "/api/v1/provision/bootstrap/complete?token=" + token,
                    checkCertificate,
                    session.getDownlinkInterfaces() == null ? List.of() : List.of(session.getDownlinkInterfaces().split(","))));
        } catch (Rejection ex) {
            log.warn("[ZTP] Bootstrap script refused ({}): {}", ex.code, ex.getMessage());
            return templateEngine.renderErrorScript(ex.code, ex.advice);
        } catch (Exception ex) {
            // unexpected: keep the stack trace, the router only learns that the fault is not its own
            log.error("[ZTP] Bootstrap script refused (SERVER_ERROR)", ex);
            return templateEngine.renderErrorScript("SERVER_ERROR", ADVICE_PLATFORM);
        }
    }

    /** Called by the last line of the script. After it the token is spent: the script is not served again. */
    @Transactional
    public boolean completeProvisioning(String token) {
        return completeProvisioning(token, false);
    }

    /**
     * {@code noHotspot}: the router's RouterOS has no hotspot menu, so the script skipped the
     * hotspot (hAP lite on smips builds). The router is then recorded with its hotspot off, so the
     * dashboard does not show or sync a hotspot it cannot run.
     */
    @Transactional
    public boolean completeProvisioning(String token, boolean noHotspot) {
        try {
            ProvisioningSession session = openSession(token);
            if (session.getStatus() != ProvisioningSessionStatus.DELIVERED) return false;
            session.setStatus(ProvisioningSessionStatus.COMPLETED);
            session.setEncryptedWireguardPrivateKey(null);
            NetworkDevice device = deviceRepository.findById(session.getDeviceId()).orElseThrow(() -> new IllegalArgumentException("Missing device"));
            device.setWireguardStatus(STATUS_CONNECTED);
            deviceRepository.save(device);
            routerFor(device).ifPresent(router -> {
                router.setNodeStatus("ONLINE");
                // the telemetry collector only reads routers marked as authenticated: without this a
                // linked router gets no readings and its page shows it offline with no figures
                router.setAuthenticationStatus("AUTHENTICATED");
                if (noHotspot && !Boolean.FALSE.equals(router.getHotspotEnabled())) {
                    router.setHotspotEnabled(false);
                    log.warn("[ZTP] Router {} ({}) has no hotspot in its RouterOS: hotspot switched off for it",
                            device.getName(), device.getVpnIp());
                }
                routerRepository.save(router);
                // the script it just ran was built when it was fetched, with the server's password then
                if (radiusSecretTracker != null) radiusSecretTracker.recordCurrent(router.getIdxno(), "ZTP");
            });
            log.info("[ZTP] Router {} ({}) completed provisioning", device.getName(), device.getVpnIp());
            return true;
        } catch (Exception ex) {
            log.warn("[ZTP] Completion report refused: {}", ex.getMessage());
            return false;
        }
    }

    /** Latest provisioning state of a router the caller is allowed to see ({@code device} is already scope-checked). */
    @Transactional(readOnly = true)
    public ProvisioningStatusResponse status(NetworkDevice device) {
        Optional<ProvisioningSession> latest = sessionRepository.findFirstByDeviceIdOrderByCreatedAtDesc(device.getId());
        String status = latest.map(session -> session.getStatus() != ProvisioningSessionStatus.COMPLETED
                && session.getStatus() != ProvisioningSessionStatus.REVOKED
                && session.getExpiresAt().isBefore(BusinessTime.nowEat())
                ? ProvisioningSessionStatus.EXPIRED : session.getStatus()).map(Enum::name).orElse("NONE");
        return new ProvisioningStatusResponse(device.getId(), routerFor(device).map(NetworkRouter::getIdxno).orElse(null),
                device.getName(), device.getVpnIp(), status,
                latest.map(ProvisioningSession::getExpiresAt).orElse(null), latest.map(ProvisioningSession::getDeliveredAt).orElse(null),
                Boolean.TRUE.equals(device.getOnline()), Boolean.TRUE.equals(device.getApiAuthenticated()));
    }

    /** The session a token names, when the token is genuine, unexpired and not yet spent or revoked. */
    private ProvisioningSession openSession(String token) {
        String copyAgain = "Copy the whole command again, or ask the office for a new one.";
        Claims claims;
        try {
            claims = templateEngine.parseBootstrapJwt(token);
        } catch (io.jsonwebtoken.ExpiredJwtException ex) {
            throw new Rejection("EXPIRED", ADVICE_NEW_COMMAND, "token expired at " + ex.getClaims().getExpiration());
        } catch (RuntimeException ex) {
            throw new Rejection("UNKNOWN_COMMAND", copyAgain, "token not valid: " + ex.getMessage());
        }
        ProvisioningSession session = sessionRepository.findBySessionTokenId(claims.getId())
                .orElseThrow(() -> new Rejection("UNKNOWN_COMMAND", copyAgain, "no session " + claims.getId()
                        + " (deleted with its router, or not visible under this company)"));
        Long claimedDeviceId = claims.get("deviceId", Number.class).longValue();
        String claimedCompany = claims.get("companyId", String.class);
        if (!session.getDeviceId().equals(claimedDeviceId) || !session.getCompanyId().equals(claimedCompany)) {
            throw new Rejection("UNKNOWN_COMMAND", copyAgain, "session " + claims.getId() + " does not match its token");
        }
        switch (session.getStatus()) {
            case REVOKED -> throw new Rejection("REPLACED", "A newer command was issued for this router: use the newest one.",
                    "session " + claims.getId() + " was revoked by a later registration of device " + claimedDeviceId);
            case COMPLETED -> throw new Rejection("ALREADY_USED", "This router already finished provisioning with this command.",
                    "session " + claims.getId() + " is completed");
            case EXPIRED -> throw new Rejection("EXPIRED", ADVICE_NEW_COMMAND, "session " + claims.getId() + " is expired");
            default -> { }
        }
        if (session.getExpiresAt().isBefore(BusinessTime.nowEat())) {
            throw new Rejection("EXPIRED", ADVICE_NEW_COMMAND, "session " + claims.getId() + " expired at " + session.getExpiresAt());
        }
        return session;
    }

    private Optional<NetworkRouter> routerFor(NetworkDevice device) {
        if (device.getId() == null) return Optional.empty();
        return routerRepository.findByVpnIpAndCompanyId(device.getVpnIp(), device.getCompanyId()).stream().findFirst();
    }

    private Station station(Long stationIdxno, String company) {
        if (stationIdxno == null) return null;
        Station station = stationRepository.findById(stationIdxno)
                .orElseThrow(() -> new ApiException("Station not found: " + stationIdxno, HttpStatus.NOT_FOUND));
        String owner = station.getLocation() == null ? null : station.getLocation().getCompanyId();
        if (owner == null || !owner.equalsIgnoreCase(company)) {
            // same answer as an unknown station: another company's stations are not disclosed
            throw new ApiException("Station not found: " + stationIdxno, HttpStatus.NOT_FOUND);
        }
        return station;
    }

    /** Hosts a customer must reach before signing in: the purchase page, the company's own domain, the API. */
    private List<String> portalHosts(String companyCode, String origin) {
        Set<String> hosts = new LinkedHashSet<>();
        addHost(hosts, portalBaseUrl);
        addHost(hosts, origin);
        addHost(hosts, publicBaseUrl);
        companyRepository.findByCode(companyCode)
                .filter(company -> Boolean.TRUE.equals(company.getCustomDomainVerified()))
                .map(Company::getCustomDomain)
                .ifPresent(domain -> addHost(hosts, "https://" + domain.trim()));
        return new ArrayList<>(hosts);
    }

    private static void addHost(Set<String> hosts, String url) {
        if (url == null || url.isBlank()) return;
        try {
            String host = URI.create(url.trim()).getHost();
            if (host != null && host.matches("^[A-Za-z0-9.-]+$")) hosts.add(host.toLowerCase());
        } catch (IllegalArgumentException ignored) {
        }
    }

    private void revokeSessions(Long deviceId) {
        if (deviceId == null) return;
        for (ProvisioningSession session : sessionRepository.findByDeviceIdAndStatusIn(deviceId, List.of(ProvisioningSessionStatus.PENDING, ProvisioningSessionStatus.DELIVERED))) {
            if (session.getWireguardPublicKey() != null) wireGuardService.removePeer(session.getWireguardPublicKey());
            session.setStatus(ProvisioningSessionStatus.REVOKED);
        }
    }
    private String effectiveCompany(String requested, String principal) {
        if (principal != null && !principal.isBlank()) {
            if (requested != null && !requested.isBlank() && !principal.equals(requested)) throw new ApiException("Company scope mismatch", HttpStatus.BAD_REQUEST);
            return principal;
        }
        if (requested == null || requested.isBlank()) {
            throw new ApiException("Company scope is required: select a company before registering a router.", HttpStatus.BAD_REQUEST);
        }
        return requested;
    }
    /** An exhausted pool is reported as it is, not as an unclassified server error. */
    private String allocateTunnelAddress(String holder) {
        try {
            return tunnelIpAllocator.allocate(holder);
        } catch (IllegalStateException ex) {
            throw new ApiException(ex.getMessage(), HttpStatus.SERVICE_UNAVAILABLE);
        }
    }
    private String externalOrigin(HttpServletRequest request) {
        return ServletUriComponentsBuilder.fromRequestUri(request).replacePath(null).replaceQuery(null).build().toUriString().replaceAll("/$", "");
    }
    /** Downstream ports as asked: trimmed, each once, never the expected internet port, at most four. */
    static List<String> downlinks(List<String> requested, String expectedUplink) {
        if (requested == null) return List.of();
        List<String> ports = new ArrayList<>();
        for (String port : requested) {
            if (!notBlank(port)) continue;
            String name = port.trim();
            if (!name.matches("^[A-Za-z0-9._-]{1,32}$")) {
                throw new ApiException("Downstream port '" + name + "' is not a valid interface name", HttpStatus.BAD_REQUEST);
            }
            if (name.equals(expectedUplink)) {
                throw new ApiException(name + " is the internet port, so it cannot also feed another router", HttpStatus.BAD_REQUEST);
            }
            if (!ports.contains(name)) ports.add(name);
        }
        if (ports.size() > 4) throw new ApiException("At most 4 downstream ports", HttpStatus.BAD_REQUEST);
        return ports;
    }

    private static boolean notBlank(String value) { return value != null && !value.isBlank(); }
    private static String randomSecret(int bytes) {
        byte[] buffer = new byte[bytes];
        RANDOM.nextBytes(buffer);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buffer);
    }
}
