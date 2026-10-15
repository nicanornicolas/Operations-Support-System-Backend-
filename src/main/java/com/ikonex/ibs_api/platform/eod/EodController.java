package com.ikonex.ibs_api.platform.eod;

import com.ikonex.ibs_api.common.response.ApiResponse;
import com.ikonex.ibs_api.common.response.ResponseFactory;
import com.ikonex.ibs_api.platform.tenancy.PlatformWrite;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/** End of day: see what ran, and re-run a range of business dates (system administrators only). */
@RestController
@RequestMapping("/api/v1/eod")
@RequiredArgsConstructor
@PreAuthorize("hasRole('SYSADMIN')")
@Tag(name = "End of day")
@SecurityRequirement(name = "bearerAuth")
public class EodController {

    private static final int MAX_RANGE_DAYS = 366;

    private final EndOfDayJob job;
    private final EodRunLog runLog;

    @Operation(summary = "End-of-day runs of the last days, newest first")
    @GetMapping("/runs")
    public ResponseEntity<ApiResponse<Map<String, Object>>> runs(@RequestParam(defaultValue = "14") int days) {
        List<EodRunLog.Run> runs = runLog.recent(Math.min(Math.max(days, 1), 400));
        return ResponseFactory.success("End-of-day runs", Map.of("running", job.isRunning(), "runs", runs));
    }

    @Operation(summary = "Rebuild the daily summaries for a range of business dates (in the background)")
    @PlatformWrite("End of day is a platform batch over every company")
    @PostMapping("/run")
    public ResponseEntity<ApiResponse<Map<String, Object>>> run(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "false") boolean housekeeping,
            Authentication authentication) {
        LocalDate today = LocalDate.now(EndOfDayJob.BUSINESS_ZONE);
        if (from.isAfter(to) || !to.isBefore(today)) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, "from must be on or before to, and to must be before today");
        }
        if (ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
            return ResponseFactory.error(HttpStatus.BAD_REQUEST, "at most " + MAX_RANGE_DAYS + " days per run");
        }
        String by = authentication == null ? "api" : authentication.getName();
        if (!job.startManual(from, to, housekeeping, by)) {
            return ResponseFactory.error(HttpStatus.CONFLICT, "an end-of-day run is already going on");
        }
        return ResponseFactory.success("End-of-day run started",
                Map.of("from", from, "to", to, "housekeeping", housekeeping, "by", by));
    }
}
