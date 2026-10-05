package com.ikonex.ibs_api.config;

import com.ikonex.ibs_api.systemsetup.service.AuditLogService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records each time a SYSADMIN changes the company they work in (blueprint 5.2). The
 * selection travels on every request, so only a change against the last selection seen
 * for that user is written to the platform audit log.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CompanyContextSwitchLog {

    static final String ALL = "ALL";

    private final AuditLogService auditLogService;
    private final Map<String, String> lastSelection = new ConcurrentHashMap<>();

    /** @param selectedCompany the selected company code, or null for all companies */
    public void record(String username, String selectedCompany, String requestPath) {
        if (username == null) {
            return;
        }
        String selection = selectedCompany == null || selectedCompany.isBlank()
                ? ALL : selectedCompany.trim().toUpperCase(Locale.ROOT);
        String previous = lastSelection.put(username, selection);
        // the first request after a restart in the default view is not a switch
        if (selection.equals(previous) || (previous == null && ALL.equals(selection))) {
            return;
        }
        try {
            auditLogService.logPlatform(username, "PLATFORM", "COMPANY_CONTEXT", "SWITCH",
                    "Company view changed from " + (previous == null ? ALL : previous) + " to " + selection,
                    requestPath);
        } catch (RuntimeException ex) {
            // retried on the next request: the selection is not remembered until it is recorded
            lastSelection.remove(username, selection);
            log.error("Could not record the company switch of {} to {}: {}", username, selection, ex.getMessage(), ex);
        }
    }
}
