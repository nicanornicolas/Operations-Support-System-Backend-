package com.ikonex.ibs_api.customer.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.customer.entity.CustomerUser;
import com.ikonex.ibs_api.customer.entity.PppoeAccount;
import com.ikonex.ibs_api.customer.entity.PppoePackage;
import com.ikonex.ibs_api.customer.entity.PppoeSubscription;
import com.ikonex.ibs_api.customer.enums.PppoeSubscriptionStatus;
import com.ikonex.ibs_api.customer.repository.CustomerUserRepository;
import com.ikonex.ibs_api.customer.repository.PppoeAccountRepository;
import com.ikonex.ibs_api.customer.repository.PppoePackageRepository;
import com.ikonex.ibs_api.customer.repository.PppoeSubscriptionRepository;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccount;
import com.ikonex.ibs_api.domain.company.entity.PaymentAccountType;
import com.ikonex.ibs_api.domain.company.repository.CompanyRepository;
import com.ikonex.ibs_api.domain.company.repository.PaymentAccountRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * What a PPPoE customer needs to renew on their own: the account summary shown on the "Renew my
 * internet" page, and the payment instructions written into expiry reminders. Callers are bound
 * to the company that owns the account.
 */
@Service
public class PppoeSelfRenewalService {

    private final PppoeAccountRepository accountRepository;
    private final PppoeSubscriptionRepository subscriptionRepository;
    private final PppoePackageRepository packageRepository;
    private final CustomerUserRepository customerUserRepository;
    private final CompanyRepository companyRepository;
    private final PaymentAccountRepository paymentAccountRepository;
    private final String publicUrl;

    public PppoeSelfRenewalService(PppoeAccountRepository accountRepository,
                                   PppoeSubscriptionRepository subscriptionRepository,
                                   PppoePackageRepository packageRepository,
                                   CustomerUserRepository customerUserRepository,
                                   CompanyRepository companyRepository,
                                   PaymentAccountRepository paymentAccountRepository,
                                   @Value("${app.public-url:${APP_PUBLIC_URL:https://beesmartbedak.com}}") String publicUrl) {
        this.accountRepository = accountRepository;
        this.subscriptionRepository = subscriptionRepository;
        this.packageRepository = packageRepository;
        this.customerUserRepository = customerUserRepository;
        this.companyRepository = companyRepository;
        this.paymentAccountRepository = paymentAccountRepository;
        this.publicUrl = publicUrl.endsWith("/") ? publicUrl.substring(0, publicUrl.length() - 1) : publicUrl;
    }

    /**
     * The renewal page's view of one account. Name and phone are masked: account numbers can be guessed.
     *
     * @param status   RUNNING, EXPIRED, PAUSED or NO_PACKAGE
     * @param paybill  the company's paybill number, when it has one; null for a till (pay by prompt only)
     */
    public record RenewalInfo(String accountNumber, String customerName, String companyName, String packageName,
                              BigDecimal price, String status, LocalDate expiryDate, String phoneHint,
                              String paybill, boolean canPayByPrompt) {
    }

    /** How to pay, for an expiry reminder: paybill and account number (when there is a paybill) and the page. */
    public record PaymentInstructions(String accountNumber, BigDecimal price, String paybill, String renewUrl) {
    }

    @Transactional(readOnly = true)
    public RenewalInfo info(String accountNumber) {
        PppoeAccount account = accountRepository.findByAccountNumberIgnoreCase(accountNumber)
                .orElseThrow(() -> new ApiException("No account with that number.", HttpStatus.NOT_FOUND));
        PppoeSubscription subscription = latestRenewable(account);
        PppoePackage pkg = subscription == null ? null : packageRepository.findById(subscription.getPackageId()).orElse(null);
        CustomerUser customer = customerUserRepository.findByUserid(account.getCustomerId().toString()).orElse(null);
        String status = subscription == null ? "NO_PACKAGE"
                : subscription.getPausedAt() != null ? "PAUSED"
                : subscription.getStatus() == PppoeSubscriptionStatus.ACTIVE
                  && subscription.getExpiryDate() != null && subscription.getExpiryDate().isAfter(LocalDate.now(com.ikonex.ibs_api.common.util.BusinessTime.EAT_ZONE))
                ? "RUNNING" : "EXPIRED";
        BigDecimal price = pkg == null ? null : pkg.getPrice();
        return new RenewalInfo(
                account.getAccountNumber(),
                customer == null ? null : maskName(customer.getFirstname(), customer.getOtherName()),
                companyRepository.findByCode(account.getCompanyId()).map(c -> c.getName()).orElse(null),
                pkg == null ? null : pkg.getName(),
                price,
                status,
                subscription == null || subscription.getPausedAt() != null ? null : subscription.getExpiryDate(),
                customer == null ? null : maskPhone(customer.getPhoneNumber()),
                paybillOf(account.getCompanyId()),
                pkg != null && price != null && price.signum() > 0);
    }

    /** Null when the account has no number yet (it cannot be paid by number or page then). */
    @Transactional(readOnly = true)
    public PaymentInstructions instructionsFor(PppoeAccount account, PppoeSubscription subscription) {
        if (account == null || account.getAccountNumber() == null) {
            return null;
        }
        BigDecimal price = subscription == null ? null
                : packageRepository.findById(subscription.getPackageId()).map(PppoePackage::getPrice).orElse(null);
        return new PaymentInstructions(account.getAccountNumber(), price, paybillOf(account.getCompanyId()),
                renewUrl(account.getAccountNumber()));
    }

    public String renewUrl(String accountNumber) {
        return publicUrl + "/renew/" + accountNumber;
    }

    /** A till takes no account number, so only a paybill can be paid "by account number". */
    private String paybillOf(String companyCode) {
        if (companyCode == null) {
            return null;
        }
        return paymentAccountRepository.findByCompany_CodeAndAccountTypeAndIsDefaultTrueAndIsActiveTrue(companyCode, PaymentAccountType.PAYBILL)
                .map(PaymentAccount::getShortCode)
                .filter(code -> code != null && !code.isBlank())
                .orElse(null);
    }

    private PppoeSubscription latestRenewable(PppoeAccount account) {
        return subscriptionRepository.findByAccount_Id(account.getId()).stream()
                .filter(s -> s.getStatus() != PppoeSubscriptionStatus.CANCELLED)
                .max((a, b) -> a.getCreatedAt().compareTo(b.getCreatedAt()))
                .orElse(null);
    }

    /** "Shaban Chapu" gives "S***** C." */
    static String maskName(String first, String last) {
        StringBuilder out = new StringBuilder();
        if (first != null && !first.isBlank()) {
            String f = first.trim();
            out.append(Character.toUpperCase(f.charAt(0))).append("*".repeat(Math.max(1, f.length() - 1)));
        }
        if (last != null && !last.isBlank()) {
            out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(last.trim().charAt(0))).append('.');
        }
        return out.isEmpty() ? null : out.toString();
    }

    /** "0746052972" gives "07** *** 972". */
    static String maskPhone(String phone) {
        if (phone == null) {
            return null;
        }
        String digits = phone.replaceAll("\\D", "");
        if (digits.startsWith("254") && digits.length() == 12) {
            digits = "0" + digits.substring(3);
        }
        if (digits.length() < 6) {
            return null;
        }
        return digits.substring(0, 2) + "** *** " + digits.substring(digits.length() - 3);
    }
}
