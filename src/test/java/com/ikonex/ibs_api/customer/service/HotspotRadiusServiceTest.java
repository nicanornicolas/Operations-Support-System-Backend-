package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.radius.service.RadiusPasswordHashService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HotspotRadiusServiceTest {

    private static final String RADCHECK_PASSWORD_SQL =
            "INSERT INTO radcheck (username, attribute, op, value) VALUES (?, ?, ':=', ?)";

    private JdbcTemplate jdbcTemplate;
    private HotspotRadiusService service;

    @BeforeEach
    void setUp() {
        jdbcTemplate = mock(JdbcTemplate.class);
        RadiusPasswordHashService passwordHashService = new RadiusPasswordHashService();
        service = new HotspotRadiusService(jdbcTemplate, passwordHashService);
        when(jdbcTemplate.batchUpdate(anyString(), anyList())).thenReturn(new int[0]);
    }

    private List<Object[]> radcheckPasswordRows() {
        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<Object[]>> argsCaptor = ArgumentCaptor.forClass(List.class);
        verify(jdbcTemplate, atLeastOnce()).batchUpdate(sqlCaptor.capture(), argsCaptor.capture());

        List<String> sqls = sqlCaptor.getAllValues();
        List<List<Object[]>> allArgs = argsCaptor.getAllValues();

        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < sqls.size(); i++) {
            if (!RADCHECK_PASSWORD_SQL.equals(sqls.get(i))) {
                continue;
            }
            rows.addAll(allArgs.get(i));
        }
        return rows;
    }

    private String cleartextValueFor(List<Object[]> rows, String username) {
        return rows.stream()
                .filter(row -> username.equals(row[0]) && "Cleartext-Password".equals(row[1]))
                .map(row -> (String) row[2])
                .findFirst()
                .orElse(null);
    }

    @Test
    void batchInsertProducesThreeElementRadcheckRowsForPhoneAndMac() {
        service.createHotspotUsersBatch(List.of(new HotspotRadiusService.HotspotRadiusBatchRequest(
                "VOUCHER123", "10M/10M", LocalDateTime.now().plusDays(1), 1,
                "AA:BB:CC:DD:EE:FF", "0712345678")));

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<List<Object[]>> argsCaptor = ArgumentCaptor.forClass(List.class);
        verify(jdbcTemplate, atLeastOnce()).batchUpdate(sqlCaptor.capture(), argsCaptor.capture());

        List<String> sqls = sqlCaptor.getAllValues();
        List<List<Object[]>> allArgs = argsCaptor.getAllValues();

        List<String> radcheckUsernames = new ArrayList<>();
        boolean foundRadcheckPasswordInsert = false;
        for (int i = 0; i < sqls.size(); i++) {
            if (!RADCHECK_PASSWORD_SQL.equals(sqls.get(i))) {
                continue;
            }
            foundRadcheckPasswordInsert = true;
            List<Object[]> rows = allArgs.get(i);
            assertFalse(rows.isEmpty(), "radcheck password insert must not be empty");
            for (Object[] row : rows) {
                assertEquals(3, row.length, "radcheck row must have exactly 3 elements");
                radcheckUsernames.add((String) row[0]);
            }
        }
        assertTrue(foundRadcheckPasswordInsert, "expected radcheck password batch insert");

        assertTrue(radcheckUsernames.contains("VOUCHER123"), "voucher username missing");
        assertTrue(radcheckUsernames.contains("254712345678"), "254-formatted phone missing");
        assertTrue(radcheckUsernames.contains("AA:BB:CC:DD:EE:FF"), "normalized MAC missing");
    }

    @Test
    void macUsernameUsesTheMacAsPasswordWhileVoucherAndPhoneKeepVoucherCode() {
        service.createHotspotUsersBatch(List.of(new HotspotRadiusService.HotspotRadiusBatchRequest(
                "VOUCHER123", "10M/10M", LocalDateTime.now().plusDays(1), 1,
                "AA:BB:CC:DD:EE:FF", "0712345678")));

        List<Object[]> rows = radcheckPasswordRows();

        assertEquals("AA:BB:CC:DD:EE:FF", cleartextValueFor(rows, "AA:BB:CC:DD:EE:FF"),
                "MAC username must authenticate against the MAC itself (mac-as-username-and-password)");
        assertEquals("VOUCHER123", cleartextValueFor(rows, "VOUCHER123"),
                "voucher username must keep the voucher code as its password");
        assertEquals("VOUCHER123", cleartextValueFor(rows, "254712345678"),
                "phone alias must keep the voucher code as its password");
    }

    @Test
    void manualVoucherBatchWhereMacEqualsVoucherOnlyCreatesVoucherUsername() {
        service.createHotspotUsersBatch(List.of(new HotspotRadiusService.HotspotRadiusBatchRequest(
                "46BFB937", "5M/5M", LocalDateTime.now().plusDays(7), 1,
                "46BFB937", "MANUAL")));

        List<Object[]> rows = radcheckPasswordRows();
        assertFalse(rows.isEmpty(), "manual voucher must still provision password rows");

        List<String> usernames = rows.stream()
                .map(row -> (String) row[0])
                .distinct()
                .toList();

        assertEquals(List.of("46BFB937"), usernames,
                "sentinel macAddress == voucherCode must not be normalized or split into extra usernames");
    }

    @Test
    void provisioningUsesPhoneAsLegacyVoucherButRejectsMissingPackagePolicy() {
        service.provisionHotspotSubscriber("0712345678", null, null, 3600, "10M/10M");
        List<Object[]> rows = radcheckPasswordRows();
        assertEquals("254712345678", cleartextValueFor(rows, "254712345678"));

        assertThrows(IllegalArgumentException.class,
                () -> service.provisionHotspotSubscriber("0712345678", null, "VOUCHER", 0, "10M/10M"));
    }
}
