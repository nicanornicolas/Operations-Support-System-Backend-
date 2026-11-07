package com.ikonex.ibs_api.domain.investor.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeCollectionService;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeCollectionService.ReceivingAccount;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService;
import com.ikonex.ibs_api.domain.platformfee.PlatformFeeService.AgreementBalance;
import com.ikonex.ibs_api.platform.tenancy.CompanyWork;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * An invoice for paying the system fee straight into the platform's account (owner request,
 * 2026-11-07): what the investor owes, agreement by agreement, and exactly what to enter on
 * M-Pesa (paybill and account = the agreement code) or the bank transfer to make. Sent by email
 * and/or text through {@link InvestorMessageService}, so it is kept in the investor's messages.
 *
 * <p>A payment made this way is not matched to the agreement by itself: it shows in the paybill
 * register as a system fee receipt, and the administrator records it (Record payment) with the
 * M-Pesa reference. The M-Pesa prompt ("Pay now") needs no such step.</p>
 */
@Service
@RequiredArgsConstructor
public class InvestorInvoiceService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    private final CompanyWork companyWork;
    private final PlatformFeeService fees;
    private final PlatformFeeCollectionService collection;
    private final InvestorMessageService messages;

    /**
     * @param agreementId one agreement, or null for every agreement of the investor that owes
     */
    public InvestorMessageService.SendResult sendPaybillInvoice(UUID investorId, UUID agreementId, boolean email, boolean sms) {
        // the investor's agreements in every company, and the platform's own account: platform scope
        List<AgreementBalance> owing = companyWork.callUnder(null, "investor:invoice", () -> fees.balances(null, investorId))
                .stream()
                .filter(b -> "INVESTOR".equals(b.kind()) && b.balance().signum() > 0)
                .filter(b -> agreementId == null || agreementId.equals(b.agreementId()))
                .toList();
        if (owing.isEmpty()) {
            throw new ApiException("Nothing is owed" + (agreementId == null ? "" : " on this agreement") + ".", HttpStatus.CONFLICT);
        }
        ReceivingAccount account = companyWork.callUnder(null, "investor:invoice", collection::receivingAccount)
                .orElseThrow(() -> new ApiException("Choose the account the system fee is paid into first "
                        + "(bottom of Finance > Investors).", HttpStatus.CONFLICT));
        String name = owing.get(0).investorName();
        String subject = "Invoice: system fee owed " + kes(total(owing));
        return messages.sendToInvestor(investorId, owing.get(0).companyCode(),
                new InvestorMessageService.Message(subject, body(name, owing, account), text(owing, account), email, sms));
    }

    static String body(String investorName, List<AgreementBalance> owing, ReceivingAccount account) {
        StringBuilder b = new StringBuilder("Dear ").append(investorName).append(",\n\n")
                .append("This is an invoice for the system fee you owe the platform: ").append(kes(total(owing)))
                .append(".\n\n");
        for (AgreementBalance a : owing) {
            b.append("- ").append(a.agreementCode()).append(" ").append(a.agreementName()).append(" (")
                    .append(a.companyName()).append("): ").append(kes(a.balance()));
            if (a.oldestDueDate() != null) {
                b.append(", due ").append(a.oldestDueDate().format(DAY));
            }
            if (a.suspendDate() != null) {
                b.append("; service on its routers is suspended from ").append(a.suspendDate().format(DAY))
                        .append(" while unpaid");
            }
            b.append('\n');
        }
        b.append("\nHow to pay\n");
        for (AgreementBalance a : owing) {
            b.append("- ").append(kes(a.balance())).append(": ").append(instructions(account, a.agreementCode())).append('\n');
        }
        if (account.promptAvailable()) {
            b.append("\nOr sign in, open your investor page and choose Pay the system fee: an M-Pesa prompt comes to "
                    + "your phone and the payment is recorded at once.\n");
        }
        b.append("\nA payment made straight to the account is recorded once it is matched; quote the agreement code. "
                + "Your month-end statements (PDF) are on your investor page.");
        return b.toString();
    }

    static String text(List<AgreementBalance> owing, ReceivingAccount account) {
        StringBuilder t = new StringBuilder("System fee owed ").append(kes(total(owing))).append(". ");
        for (AgreementBalance a : owing) {
            t.append(a.agreementCode()).append(": ").append(kes(a.balance()));
            if (a.oldestDueDate() != null) {
                t.append(" due ").append(a.oldestDueDate().format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)));
            }
            t.append(", ").append(instructions(account, a.agreementCode())).append(' ');
        }
        String all = t.toString().strip();
        // a text is at most InvestorMessageService.MAX_SMS: with many agreements, the email has the rest
        int max = InvestorMessageService.MAX_SMS;
        return all.length() <= max ? all : all.substring(0, max - 3) + "...";
    }

    /** What to enter to pay one agreement: the same words as the investor page's payment card. */
    static String instructions(ReceivingAccount account, String agreementCode) {
        return switch (account.accountType()) {
            case "BANK" -> "bank transfer to account " + account.shortCode()
                    + (account.accountReference() == null ? "" : " (" + account.accountReference() + ")")
                    + ", quoting " + agreementCode;
            case "TILL" -> "M-Pesa till " + (account.accountReference() == null ? account.shortCode() : account.accountReference())
                    + ", then send the M-Pesa code quoting " + agreementCode;
            default -> "M-Pesa paybill " + account.shortCode() + ", account " + agreementCode;
        };
    }

    private static BigDecimal total(List<AgreementBalance> owing) {
        return owing.stream().map(AgreementBalance::balance).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static String kes(BigDecimal value) {
        return "KSh " + String.format(Locale.ENGLISH, "%,.2f", value.setScale(2, RoundingMode.HALF_UP));
    }
}
