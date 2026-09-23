package com.ikonex.ibs_api.networkdevice.service;

import com.ikonex.ibs_api.common.util.BusinessTime;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenRequest;
import com.ikonex.ibs_api.networkdevice.dto.BootstrapTokenResponse;
import com.ikonex.ibs_api.networkdevice.entity.NetworkDevice;
import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSession;
import com.ikonex.ibs_api.networkdevice.entity.ProvisioningSessionStatus;
import com.ikonex.ibs_api.networkdevice.repository.NetworkDeviceRepository;
import com.ikonex.ibs_api.networkdevice.repository.ProvisioningSessionRepository;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.networkdevice.util.TunnelIpAllocator;
import com.ikonex.ibs_api.networkdevice.util.WireGuardKeyUtil;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class RouterProvisioningService {
    private final NetworkDeviceRepository deviceRepository;
    private final ProvisioningSessionRepository sessionRepository;
    private final ScriptTemplateEngine templateEngine;
    private final WireGuardService wireGuardService;
    private final AesEncryptionUtil encryption;
    private final TunnelIpAllocator tunnelIpAllocator;

    public RouterProvisioningService(NetworkDeviceRepository deviceRepository, ProvisioningSessionRepository sessionRepository,
                                     ScriptTemplateEngine templateEngine, WireGuardService wireGuardService,
                                     AesEncryptionUtil encryption, TunnelIpAllocator tunnelIpAllocator) {
        this.deviceRepository = deviceRepository; this.sessionRepository = sessionRepository;
        this.templateEngine = templateEngine; this.wireGuardService = wireGuardService;
        this.encryption = encryption; this.tunnelIpAllocator = tunnelIpAllocator;
    }

    @Transactional
    public BootstrapTokenResponse createBootstrapToken(BootstrapTokenRequest request, String principalCompany, HttpServletRequest httpRequest) {
        if (!Boolean.TRUE.equals(request.getAcknowledgeDestructiveReset())) throw new IllegalArgumentException("Destructive reset acknowledgement is required");
        templateEngine.validateProvisioningConfiguration();
        String company = effectiveCompany(request.getCompanyCode(), principalCompany);
        Optional<NetworkDevice> byName = deviceRepository.findByNameAndCompanyId(request.getIdentity(), company);
        Optional<NetworkDevice> byIp = deviceRepository.findByIpAddress(request.getIpAddress());
        if (byIp.isPresent() && !company.equals(byIp.get().getCompanyId())) throw new IllegalArgumentException("Initial IP belongs to another company");
        if (byName.isPresent() && byIp.isPresent() && !byName.get().getId().equals(byIp.get().getId())) throw new IllegalArgumentException("Identity and initial IP identify different devices");
        NetworkDevice device = byName.orElseGet(() -> byIp.orElseGet(NetworkDevice::new));
        revokeSessions(device.getId());
        device.setName(request.getIdentity()); device.setIpAddress(request.getIpAddress()); device.setPort(8728);
        device.setDeviceType("MIKROTIK"); device.setUsername(request.getApiUsername());
        device.setPassword(encryption.encrypt(request.getApiPassword())); device.setSnmpCommunity(request.getSnmpCommunity());
        device.setSnmpVersion("v2c"); device.setCompanyId(company); device.setStationId(request.getStationId());
        device.setLocation(request.getLocation()); device.setRegion(request.getRegion()); device.setSite(request.getSite()); device.setDescription(request.getDescription());
        device.setActive(true); device.setOnline(false); device.setApiAuthenticated(false);
        if (device.getVpnIp() == null || device.getVpnIp().isBlank()) device.setVpnIp(tunnelIpAllocator.assignNextZtpTunnelIp());
        device = deviceRepository.save(device);

        LocalDateTime expiresAt = BusinessTime.nowEat().plusHours(24);
        String jti = UUID.randomUUID().toString();
        String origin = externalOrigin(httpRequest);
        ProvisioningSession session = new ProvisioningSession();
        session.setSessionTokenId(jti); session.setDeviceId(device.getId()); session.setCompanyId(company);
        session.setBootstrapOrigin(origin); session.setVpnIp(device.getVpnIp()); session.setExpiresAt(expiresAt);
        sessionRepository.save(session);
        String token = templateEngine.generateBootstrapJwt(device.getId(), company, jti, expiresAt);
        String command = "/tool fetch mode=https url=\"" + origin + "/api/v1/provision/bootstrap?token=" + token
                + "\" dst-path=ibs-init.rsc check-certificate=no; :delay 2s; /import ibs-init.rsc;";
        return new BootstrapTokenResponse(device.getId(), device.getName(), device.getVpnIp(), command, expiresAt, session.getStatus().name());
    }

    @Transactional
    public String deliverProvisioningScript(String token) {
        try {
            Claims claims = templateEngine.parseBootstrapJwt(token);
            ProvisioningSession session = sessionRepository.findBySessionTokenId(claims.getId())
                    .orElseThrow(() -> new IllegalArgumentException("Unknown session"));
            Long claimedDeviceId = claims.get("deviceId", Number.class).longValue();
            String claimedCompany = claims.get("companyId", String.class);
            if (!session.getDeviceId().equals(claimedDeviceId) || !session.getCompanyId().equals(claimedCompany)) throw new IllegalArgumentException("Session claims mismatch");
            if (session.getExpiresAt().isBefore(BusinessTime.nowEat())) { session.setStatus(ProvisioningSessionStatus.EXPIRED); return templateEngine.renderErrorScript(); }
            if (session.getStatus() == ProvisioningSessionStatus.REVOKED || session.getStatus() == ProvisioningSessionStatus.EXPIRED) return templateEngine.renderErrorScript();
            NetworkDevice device = deviceRepository.findById(session.getDeviceId()).orElseThrow(() -> new IllegalArgumentException("Missing device"));
            String privateKey;
            if (session.getWireguardPublicKey() == null) {
                WireGuardKeyUtil.KeyPair keyPair = WireGuardKeyUtil.generateKeyPair();
                wireGuardService.registerZtpPeer(keyPair.publicKey(), session.getVpnIp());
                session.setWireguardPublicKey(keyPair.publicKey());
                session.setEncryptedWireguardPrivateKey(encryption.encrypt(keyPair.privateKey()));
                device.setWireguardPublicKey(keyPair.publicKey()); device.setWireguardStatus("PROVISIONED");
                deviceRepository.save(device);
                privateKey = keyPair.privateKey();
            } else {
                privateKey = encryption.decrypt(session.getEncryptedWireguardPrivateKey());
            }
            session.setStatus(ProvisioningSessionStatus.DELIVERED); session.setDeliveredAt(BusinessTime.nowEat());
            return templateEngine.compile(device, session, privateKey, encryption.decrypt(device.getPassword()));
        } catch (Exception ignored) {
            return templateEngine.renderErrorScript();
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
            if (requested != null && !requested.isBlank() && !principal.equals(requested)) throw new IllegalArgumentException("Company scope mismatch");
            return principal;
        }
        if (requested == null || requested.isBlank()) throw new IllegalArgumentException("Company scope is required");
        return requested;
    }
    private String externalOrigin(HttpServletRequest request) {
        return ServletUriComponentsBuilder.fromRequestUri(request).replacePath(null).replaceQuery(null).build().toUriString().replaceAll("/$", "");
    }
}
