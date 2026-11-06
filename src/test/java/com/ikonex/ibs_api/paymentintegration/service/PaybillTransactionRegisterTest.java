package com.ikonex.ibs_api.paymentintegration.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.customer.service.PaymentService.AccountNumberOutcome;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaybillTransactionRegisterTest {

    @Test
    void readsTheTimesSafaricomWrites() {
        assertEquals(LocalDateTime.of(2026, 11, 6, 13, 45, 12), PaybillTransactionRegister.parseTime("20261106134512"));
        assertEquals(LocalDateTime.of(2026, 11, 6, 13, 45, 12), PaybillTransactionRegister.parseTime("2026-11-06 13:45:12"));
        // an instant in UTC is shown in Nairobi time
        assertEquals(LocalDateTime.of(2026, 11, 6, 13, 45, 12), PaybillTransactionRegister.parseTime("2026-11-06T10:45:12Z"));
        assertNull(PaybillTransactionRegister.parseTime("yesterday"));
        assertNull(PaybillTransactionRegister.parseTime(null));
    }

    @Test
    void keepsOnlyAPlainNumberAsThePhone() {
        assertEquals("254712345678", PaybillTransactionRegister.plainPhone("254712345678"));
        assertNull(PaybillTransactionRegister.plainPhone("2547*****678"));
        assertNull(PaybillTransactionRegister.plainPhone(PaybillTransactionRegister.hashedPhone("0712345678")));
    }

    @Test
    void hashesTheNumberAsC2bV2Does() {
        String hash = PaybillTransactionRegister.hashedPhone("0712 345 678");
        assertEquals(64, hash.length());
        assertEquals(hash, PaybillTransactionRegister.hashedPhone("+254712345678"));
        assertNull(PaybillTransactionRegister.hashedPhone("not a phone"));
    }

    @Test
    void showsThePayerAsSafaricomAllowed() {
        assertEquals("254712345678", PaybillTransactionRegister.payerOf("254712345678", "254712345678"));
        assertEquals("2547*****678", PaybillTransactionRegister.payerOf(null, "2547*****678"));
        assertEquals("Hidden by M-Pesa", PaybillTransactionRegister.payerOf(null, "a".repeat(64)));
        assertNull(PaybillTransactionRegister.payerOf(null, null));
    }

    @Test
    void mapsTheSettlementToTheRegister() {
        assertEquals("RENEWED", PaybillTransactionRegister.outcomeOf(AccountNumberOutcome.RENEWED));
        assertEquals("RENEWED", PaybillTransactionRegister.outcomeOf(AccountNumberOutcome.ALREADY_SETTLED));
        assertEquals("NEEDS_REVIEW", PaybillTransactionRegister.outcomeOf(AccountNumberOutcome.UNDERPAID));
        assertEquals("NEEDS_REVIEW", PaybillTransactionRegister.outcomeOf(null));
        assertEquals("UNDERPAID", PaybillTransactionRegister.reasonOf(AccountNumberOutcome.UNDERPAID));
        assertEquals("NO_PACKAGE", PaybillTransactionRegister.reasonOf(AccountNumberOutcome.NO_PACKAGE));
        assertEquals("FAILED", PaybillTransactionRegister.reasonOf(null));
        assertNull(PaybillTransactionRegister.reasonOf(AccountNumberOutcome.RENEWED));
    }

    @Test
    void aPhoneSearchAlsoMatchesTheHiddenForms() {
        StringBuilder where = new StringBuilder();
        List<Object> args = new ArrayList<>();
        PaybillTransactionRegister.appendSearch(where, args, "0712345678");
        assertTrue(where.toString().contains("lower(t.msisdn) = ?"));
        assertTrue(args.contains("254712345678"));
        assertTrue(args.contains(PaybillTransactionRegister.hashedPhone("254712345678")));
    }

    @Test
    void anAccountSearchMatchesTheNormalisedNumber() {
        StringBuilder where = new StringBuilder();
        List<Object> args = new ArrayList<>();
        PaybillTransactionRegister.appendSearch(where, args, "bdk 0069");
        assertTrue(args.contains("BDK0069"));
        assertTrue(!where.toString().contains("t.phone"));
    }

    /** The reply shape Safaricom documents for Pull Transactions, and the older one. */
    @Test
    void readsBothPullReplyShapes() throws Exception {
        DarajaReconciliationService service = new DarajaReconciliationService(null, null, null, new ObjectMapper(),
                null, null, null, null, null, null, null, null, null, null, null, null, null, null);
        var documented = service.parseTransactions("CMP-BST-001", """
                {"ResponseRefID":"x","ResponseCode":"1000","ResponseMessage":"Success","Response":[[
                  {"transactionId":"TKF1AB2CD3","trxDate":"2026-11-06T10:45:12Z","msisdn":254712345678,
                   "sender":"JOHN","transactiontype":"c2b-pay-bill-debit","billreference":"bdk0069",
                   "amount":"1500.0","organizationname":"Beesmart"}]]}
                """);
        assertEquals(1, documented.size());
        assertEquals("TKF1AB2CD3", documented.get(0).receiptNo());
        assertEquals(new BigDecimal("1500.0"), documented.get(0).amount());
        assertEquals("bdk0069", documented.get(0).billReference());
        assertEquals("254712345678", documented.get(0).msisdn());
        assertEquals(LocalDateTime.of(2026, 11, 6, 13, 45, 12), documented.get(0).transactionDate());

        var older = service.parseTransactions("CMP-BST-001", """
                {"Transactions":[{"ReceiptNo":"TKF9","Amount":"20","TransactionDate":"2026-11-06 13:00:00"}]}
                """);
        assertEquals(1, older.size());
        assertEquals("TKF9", older.get(0).receiptNo());

        var none = service.parseTransactions("CMP-BST-001", """
                {"RequestID":"x","ResponseCode":"1001","ResponseMessage":"No records found or Organization Name not available"}
                """);
        assertTrue(none.isEmpty());
    }
}
