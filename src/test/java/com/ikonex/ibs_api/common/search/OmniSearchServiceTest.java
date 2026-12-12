package com.ikonex.ibs_api.common.search;

import com.ikonex.ibs_api.security.SecurityUtils;
import com.ikonex.ibs_api.security.jwt.UserPrincipal;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OmniSearchServiceTest {

    private final JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
    private final ScopedQueryService scopedQueryService = mock(ScopedQueryService.class);

    private OmniSearchService service;

    private final List<String> appliedSqls = new ArrayList<>();
    private final List<Object[]> appliedArgs = new ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new OmniSearchService(jdbcTemplate, scopedQueryService);
        authAs("staff1", "CMP-BSM-001", "STN-1");

        when(scopedQueryService.resolveEffectiveCompanyScope(null)).thenReturn("CMP-BSM-001");

        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenAnswer(invocation -> {
                    String sql = invocation.getArgument(0);
                    Object[] all = invocation.getArguments();
                    Object[] args = java.util.Arrays.copyOfRange(all, 2, all.length);
                    appliedSqls.add(sql);
                    appliedArgs.add(args);
                    return rowsFor(sql);
                });
        // Enrichment / other extractor-style reads never matter in these tests.
        when(jdbcTemplate.query(anyString(), any(org.springframework.jdbc.core.ResultSetExtractor.class), any(Object[].class)))
                .thenAnswer(invocation -> null);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void authAs(String username, String companyId, String stationId) {
        UserPrincipal principal = UserPrincipal.builder()
                .username(username)
                .companyId(companyId)
                .companyScope(companyId)
                .stationId(stationId)
                .role("01")
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null));
    }

    private List<SearchResultItem> rowsFor(String sql) {
        int count = 1;
        if (sql.contains("FROM users")) {
            count = 8;
        }
        List<SearchResultItem> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String category;
            String table;
            if (sql.contains("FROM users")) {
                category = SearchResultItem.CATEGORY_SUBSCRIBER;
                table = "SUB" + i;
            } else if (sql.contains("network_device")) {
                category = SearchResultItem.CATEGORY_ROUTER;
                table = "NAS" + i;
            } else if (sql.contains("network_routers")) {
                category = SearchResultItem.CATEGORY_ROUTER;
                table = "RTR" + i;
            } else if (sql.contains("customer_devices")) {
                category = SearchResultItem.CATEGORY_CPE;
                table = "CPE" + i;
            } else if (sql.contains("trigger_payments")) {
                category = SearchResultItem.CATEGORY_PAYMENT;
                table = "TP" + i;
            } else if (sql.contains("pppoe_payments")) {
                category = SearchResultItem.CATEGORY_PAYMENT;
                table = "PP" + i;
            } else if (sql.contains("tickets")) {
                category = SearchResultItem.CATEGORY_TICKET;
                table = "TKT" + i;
            } else {
                continue;
            }
            String ownerId = category.equals(SearchResultItem.CATEGORY_SUBSCRIBER) ? String.valueOf(1000 + i) : "";
            rows.add(new SearchResultItem(table, table, "", category, "ACTIVE", "emerald", "/",
                    ownerId.isEmpty() ? Map.of() : Map.of("idxno", ownerId)));
        }
        return rows;
    }

    @Test
    void phoneQueryTargetsSubscribersAndPaymentsOnly() {
        OmniSearchResponse response = service.search("0704814593", 20);

        List<String> categories = response.results().stream().map(SearchResultItem::category).distinct().toList();
        assertEquals(List.of(SearchResultItem.CATEGORY_SUBSCRIBER, SearchResultItem.CATEGORY_PAYMENT), categories);

        verify(jdbcTemplate, never()).query(org.mockito.ArgumentMatchers.contains("FROM network_device"),
                any(RowMapper.class), any(Object[].class));
        verify(jdbcTemplate, never()).query(org.mockito.ArgumentMatchers.contains("FROM tickets"),
                any(RowMapper.class), any(Object[].class));
    }

    @Test
    void textQuerySurfacesEveryCategory() {
        OmniSearchResponse response = service.search("john", 20);

        var categories = response.results().stream().map(SearchResultItem::category).collect(Collectors.toSet());
        assertEquals(Set.of(
                SearchResultItem.CATEGORY_SUBSCRIBER,
                SearchResultItem.CATEGORY_ROUTER,
                SearchResultItem.CATEGORY_CPE,
                SearchResultItem.CATEGORY_PAYMENT,
                SearchResultItem.CATEGORY_TICKET), categories);
        assertTrue(response.results().size() <= 20);
    }

    @Test
    void denseSingleCategoryIsCappedAtFiveAndNeverStarvesOthers() {
        OmniSearchResponse response = service.search("john", 20);

        long subscriberHits = response.results().stream()
                .filter(r -> r.category().equals(SearchResultItem.CATEGORY_SUBSCRIBER))
                .count();
        assertEquals(5, subscriberHits);
        assertTrue(response.results().stream()
                .anyMatch(r -> r.category().equals(SearchResultItem.CATEGORY_ROUTER)));
        assertTrue(response.results().stream()
                .anyMatch(r -> r.category().equals(SearchResultItem.CATEGORY_PAYMENT)));
    }

    @Test
    void staffStationScopeIsForwardedToStringStationTablesAndSkippedOnLongKeyedTables() {
        service.search("john", 20);

        String usersSql = appliedSqls.stream().filter(s -> s.contains("FROM users")).findFirst().orElseThrow();
        Object[] usersArgs = appliedArgs.get(appliedSqls.indexOf(usersSql));
        assertTrue(String.join(" ", usersSql).contains("company_id = ?"));
        assertTrue(String.join(" ", usersSql).contains("station_id = ?"));
        assertEquals("CMP-BSM-001", usersArgs[0]);
        assertEquals("STN-1", usersArgs[1]);

        // network_routers is Long-station-scoped — company only.
        String routerSql = appliedSqls.stream().filter(s -> s.contains("FROM network_routers")).findFirst().orElseThrow();
        assertTrue(!String.join(" ", routerSql).contains("station_id = ?"));
    }
}