package com.ikonex.ibs_api.customer.controller;

import com.ikonex.ibs_api.customer.service.RadAcctIngestService;
import com.ikonex.ibs_api.networkdevice.dto.HotspotAccountingRequest;
import com.ikonex.ibs_api.security.permission.PublicEndpoint;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/radius/accounting")
@RequiredArgsConstructor
@PublicEndpoint("RADIUS accounting webhook (X-Radius-Api-Key/IP gated in SecurityConfig)")
public class RadiusAccountingController {
    private final RadAcctIngestService radAcctIngestService;

    @PostMapping
    public ResponseEntity<String> ingest(@RequestBody HotspotAccountingRequest request) {
        radAcctIngestService.ingestWebhook(request);
        return ResponseEntity.ok("OK");
    }
}
