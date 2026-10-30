package com.ikonex.ibs_api.notification.staffalerts;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.platform.tenancy.PlatformWrite;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** A person's own alert settings, and the alerts the system sent recently. */
@RestController
@RequiredArgsConstructor
public class StaffAlertController {

    private final StaffAlertSettingsService settings;

    @GetMapping("/api/v1/me/alert-preferences")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03','04','COMPANY_ADMIN','MANAGEMENT','FINANCE_MANAGER',"
            + "'CUSTOMER_SERVICE','FINANCE_OFFICER','INVESTOR')")
    public ResponseEntity<ApiResponse<StaffAlertSettingsService.MySettings>> mine() {
        return ResponseFactory.success("Your alerts", settings.mine());
    }

    /** Personal, not company data: a platform admin changes their own without choosing a company. */
    @PutMapping("/api/v1/me/alert-preferences")
    @PlatformWrite("A person's own alert settings belong to no company")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','02','03','04','COMPANY_ADMIN','MANAGEMENT','FINANCE_MANAGER',"
            + "'CUSTOMER_SERVICE','FINANCE_OFFICER','INVESTOR')")
    public ResponseEntity<ApiResponse<StaffAlertSettingsService.MySettings>> saveMine(
            @RequestBody List<StaffAlertSettingsService.Change> changes) {
        return ResponseFactory.success("Your alerts were saved", settings.saveMine(changes));
    }

    @GetMapping("/api/v1/staff-alerts")
    @PreAuthorize("hasAnyRole('SYSADMIN','ADMIN','01','COMPANY_ADMIN')")
    public ResponseEntity<ApiResponse<List<StaffAlertSettingsService.SentAlert>>> recent(
            @RequestParam(defaultValue = "50") int limit) {
        return ResponseFactory.success("Recent alerts", settings.recent(limit));
    }
}
