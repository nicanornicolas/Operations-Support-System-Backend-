package com.ikonex.ibs_api.networkdiscovery.notification;

import com.ikonex.ibs_api.notification.staffalerts.RouterStaffAlerts;
import com.ikonex.ibs_api.notification.staffalerts.StaffAlertService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Tells the admins of the company that owns the scanning MikroTik that discovery found a new router. */
@Slf4j
@Service
@RequiredArgsConstructor
public class RouterNotificationService {

    private final StaffAlertService staffAlerts;

    public void sendNewRouterDetected(String companyCode, String ip, String mac, String port) {
        UUID tenantId = staffAlerts.tenantOf(companyCode);
        if (tenantId == null) {
            log.warn("New router {} ({}) found by a MikroTik of no known company ({}): nobody alerted", ip, mac, companyCode);
            return;
        }
        staffAlerts.raise(RouterStaffAlerts.discovered(tenantId, ip, mac, port));
    }
}
