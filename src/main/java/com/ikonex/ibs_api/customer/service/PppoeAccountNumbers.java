package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Account numbers of PPPoE accounts: what a customer types as the M-Pesa "Account Number" on the
 * company's paybill, and on the "Renew my internet" page.
 * <p>
 * Company letters + the customer's number, at least 4 digits: CMP-BDK-001 and customer 69 give
 * BDK0069. The customer's number is unique across companies, so the account number is unique on a
 * paybill several companies share. A second account of the same customer gets a letter
 * (BDK0069B). Same rule as migration V2026110341, which numbered the accounts that existed then.
 * At most 12 characters for a customer number below 100 million, within M-Pesa's account field.
 */
@Component
@RequiredArgsConstructor
public class PppoeAccountNumbers {

    private static final Pattern COMPANY_LETTERS = Pattern.compile("^[A-Za-z]+-([A-Za-z0-9]+)-");

    private final PppoeAccountRepository accountRepository;

    /** Gives the account its number when it has none (needs the customer's number). */
    public void assign(PppoeAccount account) {
        if (account.getAccountNumber() != null || account.getCustomerIdxno() == null) {
            return;
        }
        String base = prefixOf(account.getCompanyId()) + String.format("%04d", account.getCustomerIdxno());
        String candidate = base;
        for (char suffix = 'B'; accountRepository.existsByAccountNumberIgnoreCase(candidate) && suffix <= 'Z'; suffix++) {
            candidate = base + suffix;
        }
        account.setAccountNumber(candidate);
    }

    /** "CMP-BDK-001" gives "BDK"; another code its first three letters or digits; none gives "AC". */
    static String prefixOf(String companyCode) {
        if (companyCode == null) {
            return "AC";
        }
        Matcher m = COMPANY_LETTERS.matcher(companyCode);
        String letters;
        if (m.find()) {
            letters = m.group(1);
        } else {
            String plain = companyCode.replaceAll("[^A-Za-z0-9]", "");
            letters = plain.length() > 3 ? plain.substring(0, 3) : plain;
        }
        return letters.isEmpty() ? "AC" : letters.toUpperCase(Locale.ROOT);
    }

    /** As a customer may type it: spaces, dashes and lower case ignored. */
    public static String normalize(String typed) {
        return typed == null ? null : typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
    }
}
