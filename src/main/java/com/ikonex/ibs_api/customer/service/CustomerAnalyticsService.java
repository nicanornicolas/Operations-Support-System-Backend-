package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.dto.ActivityHeatmapPoint;
import com.ikonex.ibs_api.customer.dto.PeakHourDensity;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.radius.RadacctByteMath;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;

/**
 * Track 3 — RADIUS accounting aggregates for the Reports tab (365-day GitHub-style
 * activity heatmap) and the peak-hour 7×24 density grid. Username lists come from
 * the resolved PPPoE family (customer_idxno = users.idxno) and fall back to the
 * CustomerUser username for pure-hotspot billing rows. Byte totals are 64-bit
 * after V62 (gigawords × 2³² + octets, shared via RadacctByteMath); without
 * restore_octets the gigaword columns are 0 and the query degrades to
 * 32-bit-accurate octets, never errors.
 */
@Service
@RequiredArgsConstructor
public class CustomerAnalyticsService {

    private static final long BYTES_PER_GB = 1_000_000_000L;

    private final JdbcTemplate jdbcTemplate;
    private final PppoeAccountRepository pppoeAccountRepository;
    private final CustomerUserRepository customerUserRepository;

    @Transactional(readOnly = true)
    public List<ActivityHeatmapPoint> get365DayActivityHeatmap(Long userIdxno) {
        List<String> usernames = resolveUsernames(userIdxno);
        if (usernames.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT DATE(acctstarttime AT TIME ZONE 'Africa/Nairobi')                          AS session_date,
                       SUM(%s)   AS upload_bytes,
                       SUM(%s) AS download_bytes
                  FROM radacct
                 WHERE username IN (%s)
                   AND acctstarttime >= (CURRENT_TIMESTAMP AT TIME ZONE 'Africa/Nairobi') - INTERVAL '365 days'
                 GROUP BY DATE(acctstarttime AT TIME ZONE 'Africa/Nairobi')
                 ORDER BY session_date
                """.formatted(RadacctByteMath.INPUT_TOTAL_PG, RadacctByteMath.OUTPUT_TOTAL_PG,
                inPlaceholders(usernames.size()));
        return jdbcTemplate.query(sql, activityHeatmapRowMapper(), usernames.toArray());
    }

    @Transactional(readOnly = true)
    public List<PeakHourDensity> getPeakUsageHours(Long userIdxno) {
        List<String> usernames = resolveUsernames(userIdxno);
        if (usernames.isEmpty()) {
            return List.of();
        }
        String sql = """
                SELECT EXTRACT(ISODOW FROM acctstarttime AT TIME ZONE 'Africa/Nairobi')                      AS day_of_week,
                       EXTRACT(HOUR FROM acctstarttime AT TIME ZONE 'Africa/Nairobi')                       AS hour_of_day,
                       SUM(%s)
                         + SUM(%s) AS total_bytes,
                       COUNT(*)                                                                             AS session_count
                  FROM radacct
                 WHERE username IN (%s)
                   AND acctstarttime >= (CURRENT_TIMESTAMP AT TIME ZONE 'Africa/Nairobi') - INTERVAL '90 days'
                 GROUP BY EXTRACT(ISODOW FROM acctstarttime AT TIME ZONE 'Africa/Nairobi'),
                          EXTRACT(HOUR FROM acctstarttime AT TIME ZONE 'Africa/Nairobi')
                 ORDER BY day_of_week, hour_of_day
                """.formatted(RadacctByteMath.INPUT_TOTAL_PG, RadacctByteMath.OUTPUT_TOTAL_PG,
                inPlaceholders(usernames.size()));

        List<PeakHourDensity> cells = jdbcTemplate.query(sql, peakHourRowMapper(), usernames.toArray());
        long maxBytes = cells.stream().mapToLong(PeakHourDensity::getTotalBytes).max().orElse(0L);
        cells.forEach(cell -> cell.setIntensity(deriveIntensity(cell.getTotalBytes(), maxBytes)));
        return cells;
    }

    RowMapper<ActivityHeatmapPoint> activityHeatmapRowMapper() {
        return (rs, rowNum) -> {
            long upload = rs.getLong("upload_bytes");
            long download = rs.getLong("download_bytes");
            long total = upload + download;
            return ActivityHeatmapPoint.builder()
                    .date(rs.getDate("session_date").toLocalDate())
                    .uploadBytes(upload)
                    .downloadBytes(download)
                    .totalBytes(total)
                    .activityLevel(tierForTotalBytes(total))
                    .build();
        };
    }

    RowMapper<PeakHourDensity> peakHourRowMapper() {
        return (rs, rowNum) -> PeakHourDensity.builder()
                .dayOfWeek(rs.getInt("day_of_week"))
                .hourOfDay(rs.getInt("hour_of_day"))
                .totalBytes(rs.getLong("total_bytes"))
                .sessionCount(rs.getLong("session_count"))
                .intensity(0)
                .build();
    }

    List<String> resolveUsernames(Long userIdxno) {
        List<PppoeAccount> accounts = pppoeAccountRepository.findByCustomerIdxno(userIdxno);
        if (!accounts.isEmpty()) {
            return accounts.stream().map(PppoeAccount::getUsername).toList();
        }
        return customerUserRepository.findById(userIdxno)
                .map(CustomerUser::getUsername)
                .map(username -> List.of(username))
                .orElseGet(List::of);
    }

    static int tierForTotalBytes(long totalBytes) {
        if (totalBytes <= 0) {
            return 0;
        }
        if (totalBytes <= BYTES_PER_GB) {
            return 1;
        }
        if (totalBytes <= 5 * BYTES_PER_GB) {
            return 2;
        }
        if (totalBytes <= 10 * BYTES_PER_GB) {
            return 3;
        }
        return 4;
    }

    static int deriveIntensity(long totalBytes, long maxBytes) {
        if (totalBytes <= 0 || maxBytes <= 0) {
            return 0;
        }
        int intensity = (int) Math.round((double) totalBytes / maxBytes * 4);
        return Math.max(0, Math.min(4, intensity));
    }

    private static String inPlaceholders(int count) {
        return String.join(", ", Collections.nCopies(count, "?"));
    }
}