package com.ikonex.ibs_api.domain.company.service;

import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The directory's queries against the real schema, on the rehearsal database, rolled back. */
class PaymentShortCodeDirectoryRehearsalTest {

    private Connection connection;

    @AfterEach
    void rollBack() throws Exception {
        if (connection != null) {
            connection.rollback();
            connection.close();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void sharedGroupsAndReceiptOwnersComeFromEveryCompany() throws Exception {
        try {
            connection = DriverManager.getConnection("jdbc:postgresql://localhost:5433/ibsdb_rehearsal", "ibsuser", "ibspass");
        } catch (Exception e) {
            Assumptions.abort("rehearsal database not reachable: " + e.getMessage());
        }
        connection.setAutoCommit(false);
        JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        for (String file : List.of("V2026101451__shared_paybills.sql")) {
            connection.createStatement().execute(Files.readString(Path.of("src/main/resources/db/migration", file)));
        }
        if (jdbc.queryForObject("SELECT to_regclass('platform_fee_payment_requests') IS NULL", Boolean.class)) {
            jdbc.execute("CREATE TABLE platform_fee_payment_requests (receipt varchar(50))");
        }
        CompanyWork work = mock(CompanyWork.class);
        when(work.callUnder(any(), anyString(), any(Supplier.class))).thenAnswer(c -> ((Supplier<?>) c.getArgument(2)).get());
        doAnswer(c -> { ((Runnable) c.getArgument(2)).run(); return null; }).when(work).runUnder(any(), anyString(), any(Runnable.class));
        PaymentShortCodeDirectory directory = new PaymentShortCodeDirectory(jdbc, work);

        // Adrinold's paybill shared with Bedak, as each company's default
        jdbc.update("UPDATE payment_accounts SET shared = true WHERE short_code = '4327155'");
        jdbc.update("UPDATE payment_accounts SET is_default = false WHERE company_id = '11111111-1111-1111-1111-111111111111'");
        jdbc.update("INSERT INTO payment_accounts (company_id, tenant_id, provider, account_type, short_code, shared, "
                + "is_default, created_at) VALUES ('11111111-1111-1111-1111-111111111111', "
                + "'11111111-1111-1111-1111-111111111111', 'MPESA', 'PAYBILL', '4327155', true, true, now())");

        assertEquals(2, directory.activeUses("MPESA", "4327155").size());
        Map<String, List<String>> groups = directory.sharedPaybillGroups();
        assertEquals(List.of("CMP-ADR-001", "CMP-BDK-001"), groups.get("CMP-BDK-001"));
        assertEquals(groups.get("CMP-BDK-001"), groups.get("CMP-ADR-001"));

        String hotspotReceipt = jdbc.queryForObject("SELECT mpesa_receipt FROM trigger_payments WHERE mpesa_receipt IS NOT NULL "
                + "AND company_id IS NOT NULL LIMIT 1", String.class);
        String hotspotOwner = jdbc.queryForObject("SELECT upper(trim(company_id)) FROM trigger_payments WHERE mpesa_receipt = ? LIMIT 1",
                String.class, hotspotReceipt);
        jdbc.update("INSERT INTO platform_fee_payment_requests (tenant_id, investor_id, agreement_id, amount, phone, "
                + "payment_account_id, short_code, status, receipt) SELECT tenant_id, investor_id, id, 10, '254700000000', "
                + "gen_random_uuid(), '4327155', 'PAID', 'FEETEST01' FROM investor_agreements LIMIT 1");
        Map<String, String> owners = directory.ownersOfReceipts(List.of(hotspotReceipt, "FEETEST01", "NOBODY000"));
        assertEquals(hotspotOwner, owners.get(hotspotReceipt));
        assertEquals("PLATFORM_FEE", owners.get("FEETEST01"));
        assertTrue(!owners.containsKey("NOBODY000"));
    }
}
