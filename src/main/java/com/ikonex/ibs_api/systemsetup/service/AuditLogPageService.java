package com.ikonex.ibs_api.systemsetup.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.systemsetup.dto.AuditLogDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * One page of an audit log, newest first, filtered in the database (BE-24). The platform log had
 * 48 818 rows on 17 Oct and the page loaded all of them on every visit.
 * <p>
 * The company log follows the single data-scope rule: platform admin = all companies or the selected
 * one; company admin = the company; station staff = the station; no company = nothing. The platform
 * log is for system administrators only.
 * </p>
 */
@Service
@RequiredArgsConstructor
public class AuditLogPageService {

    static final int MAX_SIZE = 200;

    private final JdbcTemplate jdbc;

    public record Filter(String search, String module, String action, LocalDate from, LocalDate to) {
    }

    /** A page of entries plus the modules and actions that exist in this log, for the filter lists. */
    public record AuditLogPage(List<AuditLogDTO> content, long totalElements, int page, int size,
                               List<String> modules, List<String> actions) {
    }

    public AuditLogPage companyLog(Filter filter, int page, int size) {
        SecurityUtils.DataScope scope = SecurityUtils.currentDataScope();
        StringBuilder where = new StringBuilder(" WHERE TRUE");
        List<Object> args = new ArrayList<>();
        switch (scope.level()) {
            case COMPANY -> {
                where.append(" AND company_id = ?");
                args.add(scope.companyId());
            }
            case STATION -> {
                where.append(" AND company_id = ? AND station_id = ?");
                args.add(scope.companyId());
                args.add(scope.stationId());
            }
            case NONE -> {
                return new AuditLogPage(List.of(), 0, page, clamp(size), List.of(), List.of());
            }
            default -> { }
        }
        return query("audit_log", "company_id", where, args, filter, page, size);
    }

    public AuditLogPage platformLog(Filter filter, int page, int size) {
        if (!SecurityUtils.isPlatformAdmin()) {
            throw new ApiException("Only a system administrator can view the platform audit log.", HttpStatus.FORBIDDEN);
        }
        return query("platform_audit_log", "NULL", new StringBuilder(" WHERE TRUE"), new ArrayList<>(), filter, page, size);
    }

    private AuditLogPage query(String table, String companyColumn, StringBuilder scopeWhere, List<Object> scopeArgs,
                               Filter f, int page, int size) {
        int pageSize = clamp(size);
        int pageNo = Math.max(0, page);

        // the filter lists cover the whole log in scope, not only the filtered rows
        List<String> modules = jdbc.queryForList("SELECT DISTINCT module FROM " + table + scopeWhere
                + " AND module IS NOT NULL ORDER BY 1", String.class, scopeArgs.toArray());
        List<String> actions = jdbc.queryForList("SELECT DISTINCT action FROM " + table + scopeWhere
                + " AND action IS NOT NULL ORDER BY 1", String.class, scopeArgs.toArray());

        StringBuilder where = new StringBuilder(scopeWhere);
        List<Object> args = new ArrayList<>(scopeArgs);
        if (has(f.module())) {
            where.append(" AND module = ?");
            args.add(f.module().trim());
        }
        if (has(f.action())) {
            where.append(" AND action = ?");
            args.add(f.action().trim());
        }
        if (f.from() != null) {
            where.append(" AND access_time >= ?");
            args.add(f.from().atStartOfDay());
        }
        if (f.to() != null) {
            where.append(" AND access_time < ?");
            args.add(f.to().plusDays(1).atStartOfDay());
        }
        if (has(f.search())) {
            String like = "%" + f.search().trim().toLowerCase(Locale.ROOT)
                    .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            where.append(" AND (lower(username) LIKE ? OR lower(module) LIKE ? OR lower(sub_module) LIKE ?"
                    + " OR lower(action_description) LIKE ? OR lower(access_to) LIKE ?)");
            for (int i = 0; i < 5; i++) args.add(like);
        }

        Long total = jdbc.queryForObject("SELECT count(*) FROM " + table + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((long) pageNo * pageSize);
        List<AuditLogDTO> rows = jdbc.query("SELECT idxno, username, module, sub_module, action_description, action,"
                        + " access_time, access_to, station_id, " + companyColumn + " AS company_id FROM " + table + where
                        + " ORDER BY access_time DESC NULLS LAST, idxno DESC LIMIT ? OFFSET ?",
                (rs, i) -> new AuditLogDTO(rs.getLong("idxno"), rs.getString("username"), rs.getString("module"),
                        rs.getString("sub_module"), rs.getString("action_description"), rs.getString("action"),
                        rs.getTimestamp("access_time") == null ? null : rs.getTimestamp("access_time").toLocalDateTime(),
                        rs.getString("access_to"), rs.getString("station_id"), rs.getString("company_id")),
                pageArgs.toArray());
        return new AuditLogPage(rows, total == null ? 0 : total, pageNo, pageSize, modules, actions);
    }

    private static int clamp(int size) {
        return Math.max(1, Math.min(size, MAX_SIZE));
    }

    private static boolean has(String value) {
        return value != null && !value.isBlank();
    }
}
