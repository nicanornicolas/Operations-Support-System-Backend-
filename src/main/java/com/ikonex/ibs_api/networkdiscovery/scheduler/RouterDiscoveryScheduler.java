package com.ikonex.ibs_api.networkdiscovery.scheduler;

import com.ikonex.ibs_api.networkdiscovery.service.RouterDiscoveryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class RouterDiscoveryScheduler {

    private final RouterDiscoveryService routerDiscoveryService;

    @Scheduled(fixedDelay = 60000)
    public void scanNetwork() {

        routerDiscoveryService.discoverRouters();
    }
}