package com.ikonex.ibs_api.hotspotaccount;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.common.util.PhoneUtil;
import com.ikonex.ibs_api.customer.service.SmsService;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.AccountPage;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.Credentials;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.CredentialsSent;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.HotspotAccountView;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountDtos.Purchase;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountRepository.AccountSecret;
import com.ikonex.ibs_api.hotspotaccount.HotspotAccountRepository.PaidSession;
import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import com.ikonex.ibs_api.platform.tenancy.TenantRegistry;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Hotspot accounts: one per device (MAC address) per company.
 * <ul>
 *   <li>Created the first time a device pays (after the payment is saved, never inside it).</li>
 *   <li>Username = company alias + number (BDK1001); a 4-digit PIN, sent once by SMS.</li>
 *   <li>Every later purchase of that device is linked to the account and counted.</li>
 * </ul>
 * A problem here never touches the payment or the customer's connection: the purchase is
 * already paid and connected before this runs, and a failure only means the account is
 * created at the device's next purchase.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HotspotAccountService {

    static final String SMS_TEMPLATE = "HOTSPOT_ACCOUNT_CREDENTIALS";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final HotspotAccountRepository repository;
    private final TenantRunner tenantRunner;
    private final TenantRegistry tenantRegistry;
    private final PlatformTransactionManager transactionManager;
    private final AesEncryptionUtil encryption;
    private final SmsService smsService;

    @Value("${hotspot.accounts.enabled:true}")
    private boolean enabled;

    @Value("${hotspot.accounts.welcome-sms.enabled:true}")
    private boolean welcomeSms;

    private record Linked(long accountId, boolean created, String pin) {
    }

    // ---- after a hotspot payment settles --------------------------------------------------

    /** Finds or creates the paying device's account and links the purchase to it. */
    public void onPaymentSettled(UUID paymentId) {
        if (!enabled) {
            return;
        }
        PaidSession paid = tenantRunner.callAsPlatform("hotspot-account",
                () -> repository.findPaidSession(paymentId)).orElse(null);
        if (paid == null || paid.accountId() != null) {
            return;                                   // not a hotspot purchase, or already linked
        }
        String mac = normaliseMac(paid.macAddress());
        if (mac == null || paid.tenantId() == null) {
            log.info("[HotspotAccount] payment {} session {}: no usable MAC address or company, no account",
                    paymentId, paid.sessionId());
            return;
        }
        String phone = phoneOf(paid);
        Linked linked = tenantRunner.callForTenant(paid.tenantId(), "hotspot-account",
                () -> new TransactionTemplate(transactionManager).execute(tx -> link(paid, mac, phone)));
        if (linked == null) {
            return;
        }
        if (linked.created()) {
            String username = tenantRunner.callForTenant(paid.tenantId(), "hotspot-account",
                    () -> repository.username(linked.accountId())).orElse("?");
            log.info("[HotspotAccount] created {} for {} (payment {})", username, mac, paymentId);
            if (welcomeSms) {
                send(paid.tenantId(), linked.accountId(), username, phone, linked.pin(), "welcome", true);
            }
        }
    }

    private Linked link(PaidSession paid, String mac, String phone) {
        Long accountId = repository.findIdByMac(paid.tenantId(), mac).orElse(null);
        boolean created = false;
        String pin = null;
        if (accountId == null) {
            pin = newPin();
            accountId = repository.insertIfAbsent(paid.tenantId(), usernamePrefix(paid.tenantId()), mac, phone,
                    encryption.encrypt(pin), paid.routerId(), paid.stationId()).orElse(null);
            if (accountId != null) {
                created = true;
            } else {                                   // the same device's other purchase won the race
                accountId = repository.findIdByMac(paid.tenantId(), mac)
                        .orElseThrow(() -> new IllegalStateException("hotspot account vanished for " + mac));
                pin = null;
            }
        }
        if (repository.linkSession(paid.sessionId(), accountId)) {
            repository.recordPayment(accountId, paid.amount(), phone, paid.routerId(), paid.stationId());
        }
        return new Linked(accountId, created, pin);
    }

    // ---- staff actions (run under the request's company) ----------------------------------

    public AccountPage list(String search, Long routerId, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 200);
        int safePage = Math.max(page, 0);
        List<HotspotAccountView> items = repository.search(search, routerId, safeSize, safePage * safeSize);
        return new AccountPage(items, repository.count(search, routerId), safePage, safeSize);
    }

    public HotspotAccountView get(long id) {
        return repository.find(id).orElseThrow(HotspotAccountService::notFound);
    }

    public List<Purchase> purchases(long id, int limit) {
        get(id);
        return repository.purchases(id, Math.min(Math.max(limit, 1), 500));
    }

    public Credentials credentials(long id) {
        AccountSecret secret = repository.secret(id).orElseThrow(HotspotAccountService::notFound);
        return new Credentials(secret.username(), encryption.decrypt(secret.pinEncrypted()));
    }

    public CredentialsSent sendCredentials(long id) {
        AccountSecret secret = repository.secret(id).orElseThrow(HotspotAccountService::notFound);
        boolean queued = send(secret.tenantId(), id, secret.username(), secret.phone(),
                encryption.decrypt(secret.pinEncrypted()), "resend:" + System.currentTimeMillis() / 60_000, false);
        return new CredentialsSent(secret.username(), secret.phone(), queued);
    }

    public CredentialsSent resetPin(long id) {
        AccountSecret secret = repository.secret(id).orElseThrow(HotspotAccountService::notFound);
        String pin = newPin();
        if (repository.updatePin(id, encryption.encrypt(pin)) != 1) {
            throw new ApiException("Open the account's company first, then reset the PIN", HttpStatus.BAD_REQUEST);
        }
        boolean queued = send(secret.tenantId(), id, secret.username(), secret.phone(), pin,
                "reset:" + System.currentTimeMillis(), false);
        return new CredentialsSent(secret.username(), secret.phone(), queued);
    }

    // ---- helpers ------------------------------------------------------------------------

    /**
     * Queues the credentials SMS; never throws (an SMS problem must not fail anything else).
     *
     * @param background true on the payment thread (binds the company itself); false inside a
     *                   staff request, which is already bound to its company
     */
    private boolean send(UUID tenantId, long accountId, String username, String phone, String pin, String reason,
                         boolean background) {
        if (phone == null || pin == null) {
            return false;
        }
        try {
            String companyCode = tenantRegistry.getCode(tenantId);
            String companyName = (background
                    ? tenantRunner.callForTenant(tenantId, "hotspot-account", () -> repository.companyName(tenantId))
                    : repository.companyName(tenantId)).orElse("your Wi-Fi provider");
            String message = "Welcome to " + companyName + ". Your account is " + username + ", PIN " + pin
                    + ". Quote it when you contact customer care.";
            boolean queued = smsService.enqueue(new SmsService.SmsRequest(phone, message, SMS_TEMPLATE, companyCode,
                    null, "hotspot-account:" + accountId + ":" + reason)).isPresent();
            if (queued && background) {
                tenantRunner.runForTenant(tenantId, "hotspot-account", () -> repository.markCredentialsSent(accountId));
            } else if (queued) {
                repository.markCredentialsSent(accountId);
            }
            return queued;
        } catch (RuntimeException e) {
            log.warn("[HotspotAccount] credentials SMS for account {} not queued: {}", accountId, e.getMessage());
            return false;
        }
    }

    private String usernamePrefix(UUID tenantId) {
        String alias = repository.companyAlias(tenantId).orElse("");
        String prefix = alias.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        if (prefix.length() > 10) {
            prefix = prefix.substring(0, 10);
        }
        return prefix.isEmpty() ? "H" : prefix;
    }

    private static String newPin() {
        return String.format("%04d", RANDOM.nextInt(10_000));
    }

    /** The device's phone (2547...): the customer's own number, else the one that paid. */
    private static String phoneOf(PaidSession paid) {
        String client = PhoneUtil.toKenyanMobile(paid.clientPhone());
        return client != null ? client : PhoneUtil.toKenyanMobile(paid.payerPhone());
    }

    /** AA:BB:CC:DD:EE:FF, or null when the value is not a MAC address (e.g. a voucher code). */
    static String normaliseMac(String value) {
        if (value == null) {
            return null;
        }
        String hex = value.toUpperCase(Locale.ROOT).replaceAll("[^0-9A-F]", "");
        String cleaned = value.trim().toUpperCase(Locale.ROOT).replaceAll("[:\\-.\\s]", "");
        if (hex.length() != 12 || !cleaned.equals(hex)) {
            return null;
        }
        StringBuilder mac = new StringBuilder(17);
        for (int i = 0; i < 12; i += 2) {
            if (i > 0) {
                mac.append(':');
            }
            mac.append(hex, i, i + 2);
        }
        return mac.toString();
    }

    /** A phone typed in the search box, in the stored spelling (2547...) when it looks like one. */
    static String phoneSearchTerm(String term) {
        String mobile = PhoneUtil.toKenyanMobile(term);
        if (mobile != null) {
            return mobile;
        }
        String digits = term.replaceAll("[\\s\\-.()]", "");
        if (digits.matches("^0\\d+$")) {
            return "254" + digits.substring(1);             // part of a number typed as 0712...
        }
        if (digits.matches("^\\+\\d+$")) {
            return digits.substring(1);
        }
        return term;
    }

    private static ApiException notFound() {
        return new ApiException("Hotspot account not found", HttpStatus.NOT_FOUND);
    }
}
