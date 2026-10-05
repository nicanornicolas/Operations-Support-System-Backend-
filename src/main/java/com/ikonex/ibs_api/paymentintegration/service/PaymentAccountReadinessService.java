package com.ikonex.ibs_api.paymentintegration.service;

import com.ikonex.ibs_api.domain.company.dto.PaymentReadinessResponse;
import com.ikonex.ibs_api.domain.company.entity.Company;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import com.ikonex.ibs_api.notification.util.EncryptionUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Says, for any company, whether it can take mobile-money payments, from its stored
 * payment account alone. The same rule the payment path applies (default active PAYBILL,
 * else TILL, with complete credentials), so "ready" here means a payment request will
 * find usable credentials. Works for every company in the database: no company is named
 * in code.
 */
@Service
@RequiredArgsConstructor
public class PaymentAccountReadinessService {

    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final EncryptionUtil encryptionUtil;

    @Transactional(readOnly = true)
    public List<PaymentReadinessResponse> checkActiveCompanies() {
        return companyRepository.findByIsActiveTrue().stream().map(this::check).toList();
    }

    @Transactional(readOnly = true)
    public PaymentReadinessResponse check(Company company) {
        PaymentAccount account = paymentAccountRepository
                .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(company.getCode(), PaymentAccountType.PAYBILL)
                .or(() -> paymentAccountRepository
                        .findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(company.getCode(), PaymentAccountType.TILL))
                .orElse(null);
        if (account == null) {
            return new PaymentReadinessResponse(company.getCode(), company.getName(), false,
                    "No default active PAYBILL or TILL payment account", null, null, null, null);
        }
        String problem = problemWith(account);
        return new PaymentReadinessResponse(company.getCode(), company.getName(), problem == null, problem,
                account.getProvider(), account.getAccountType(), account.getShortCode(),
                account.getPullRegistrationStatus());
    }

    /** True when the account's own credentials are all stored and readable. */
    public boolean credentialsComplete(PaymentAccount account) {
        return problemWith(account) == null;
    }

    private String problemWith(PaymentAccount account) {
        if (account.getShortCode() == null || account.getShortCode().isBlank()) {
            return "Short code is missing";
        }
        if (account.getAccountType() == PaymentAccountType.TILL
                && (account.getAccountReference() == null || account.getAccountReference().isBlank())) {
            return "Till number is missing";
        }
        String missing = firstUnreadable("consumer key", account.getEncryptedConsumerKey(),
                "consumer secret", account.getEncryptedConsumerSecret(),
                "passkey", account.getEncryptedPasskey());
        return missing == null ? null : "The " + missing + " is missing or cannot be read";
    }

    private String firstUnreadable(String... nameThenValue) {
        for (int i = 0; i < nameThenValue.length; i += 2) {
            String stored = nameThenValue[i + 1];
            try {
                String value = stored == null || stored.isBlank() ? null : encryptionUtil.decrypt(stored);
                if (value == null || value.isBlank()) {
                    return nameThenValue[i];
                }
            } catch (RuntimeException ex) {
                return nameThenValue[i];
            }
        }
        return null;
    }
}
