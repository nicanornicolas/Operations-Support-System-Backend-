package com.ikonex.ibs_api.networkdevice.controller;

import com.ikonex.ibs_api.common.audit.AuditModules;
import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.networkdevice.dto.WireGuardCommandResponse;
import com.ikonex.ibs_api.networkdevice.dto.WireGuardRegisterRequest;
import com.ikonex.ibs_api.networkdevice.service.WireGuardService;
import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

// ═══════════════════════════════════════════════════════════════════════════
// WIREGUARD CONTROLLER
// Handles WireGuard key exchange and peer registration
// Separate from NetworkDeviceController to keep concerns clean
// ═══════════════════════════════════════════════════════════════════════════

@RestController
@RequestMapping("/api/v1/network-devices/wireguard")
@RequiredArgsConstructor
@Tag(name = "WireGuard", description = "WireGuard VPN peer registration for MikroTik devices")
public class WireGuardController {

    private final WireGuardService wireGuardService;
    private final AuditLogService auditLogService;

    // ── POST /api/v1/network-devices/wireguard/register ──────────────────────
    // Technician pastes MikroTik public key here.
    // Returns ready-made commands to paste back into MikroTik terminal.
    @Operation(
        summary = "Register a MikroTik WireGuard peer",
        description = "Accepts the MikroTik's WireGuard public key, assigns a tunnel IP, " +
                      "updates the server WireGuard config, and returns ready-made MikroTik " +
                      "terminal commands to complete the tunnel setup.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    @PostMapping("/register")
    public ResponseEntity<ApiResponse<WireGuardCommandResponse>> registerPeer(
            @RequestBody WireGuardRegisterRequest request) {

        // Prevent duplicate registrations
        if (wireGuardService.peerExists(request.getPublicKey())) {
            return ResponseFactory.error(HttpStatus.CONFLICT, "This WireGuard public key is already registered.");
        }

        WireGuardCommandResponse response = wireGuardService.registerPeer(request);

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "WireGuard Peer Registration",
                AuditModules.Action.POST,
                "Registered WireGuard peer: " + request.getDeviceName() +
                " → tunnelIp: " + response.getTunnelIp(),
                "/api/v1/network-devices/wireguard/register",
                true
        );

        return ResponseFactory.created("WireGuard peer registered successfully", response);
    }

    // ── DELETE /api/v1/network-devices/wireguard/{publicKey} ─────────────────
    // Removes a peer from WireGuard when a device is deleted
    @Operation(
        summary = "Remove a WireGuard peer",
        description = "Removes the peer from the server WireGuard config. " +
                      "Call this when deleting a MikroTik device.",
        security = @SecurityRequirement(name = "bearerAuth")
    )
    @DeleteMapping("/{publicKey}")
    public ResponseEntity<ApiResponse<Void>> removePeer(
            @PathVariable String publicKey) {

        wireGuardService.removePeer(publicKey);

        auditLogService.log(
                "anonymous",
                AuditModules.SYSTEM_SETUP,
                "WireGuard Peer Removal",
                AuditModules.Action.DELETE,
                "Removed WireGuard peer: " + publicKey,
                "/api/v1/network-devices/wireguard/" + publicKey,
                true
        );

        return ResponseFactory.success("WireGuard peer removed successfully", null);
    }
}