package com.ikonex.ibs_api.notification.promo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.notification.audience.AudienceScope;
import com.ikonex.ibs_api.notification.audience.NetworkAudienceService;
import com.ikonex.ibs_api.platform.tenancy.TenantRunner;
import com.ikonex.ibs_api.security.service.ScopedQueryService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Promotional SMS for one company (BE-27; owner decisions of 18 Oct). Drafts are written by company
 * admins (01) and managers (02); only 01 and system administrators send. Sending puts one message per
 * recipient on the normal SMS queue at the lowest priority: it goes out through NotifyHub, inside the
 * company's daily limit, after every operational SMS, 08:00-19:00 only (see SmsDispatcher). Every
 * promotion ends with the company's call/WhatsApp number for opting out.
 * <p>
 * A promotion goes to the whole company, or to the part of the network chosen for it (regions,
 * locations, stations, MikroTiks, customer types; see {@link NetworkAudienceService}). The choice is kept
 * with the draft and the audience is worked out again when it is sent.
 * </p>
 */
@Service
public class PromoService {

    static final int MAX_MESSAGE = 600;
    static final Set<String> CHANNELS = Set.of("CALL", "WHATSAPP", "IN_PERSON", "OTHER");

    private final PromoStore store;
    private final ScopedQueryService scope;
    private final TenantRunner tenants;
    private final int dailyLimit;
    private final int reserve;
    private final BigDecimal costPerSms;
    private final boolean smsEnabled;
    private final String windowStart;
    private final String windowEnd;
    private final NetworkAudienceService audience;
    private final ObjectMapper json;

    public PromoService(PromoStore store, ScopedQueryService scope, TenantRunner tenants,
                        @Value("${sms.daily-limit-per-company:${SMS_DAILY_LIMIT_PER_COMPANY:1000}}") int dailyLimit,
                        @Value("${sms.promo.reserve:${SMS_PROMO_RESERVE:300}}") int reserve,
                        @Value("${sms.promo.cost-per-sms:${SMS_PROMO_COST_PER_SMS:}}") String costPerSms,
                        @Value("${sms.enabled:${SMS_ENABLED:false}}") boolean smsEnabled,
                        @Value("${sms.promo.window-start:08:00}") String windowStart,
                        @Value("${sms.promo.window-end:19:00}") String windowEnd,
                        NetworkAudienceService audience, ObjectMapper json) {
        this.store = store;
        this.scope = scope;
        this.tenants = tenants;
        this.dailyLimit = dailyLimit;
        this.reserve = reserve;
        this.costPerSms = costPerSms == null || costPerSms.isBlank() ? null : new BigDecimal(costPerSms.trim());
        this.smsEnabled = smsEnabled;
        this.windowStart = windowStart;
        this.windowEnd = windowEnd;
        this.audience = audience;
        this.json = json;
    }

    record Company(String code, UUID tenantId) {
    }

    /** What a send would do, shown before anyone presses Send. */
    public record Preview(int recipients, int optedOut, String optOutLine, String fullText, int characters,
                          int smsPerRecipient, int totalSms, BigDecimal costPerSms, BigDecimal estimatedCost,
                          Integer promotionsPerDay, Integer daysNeeded, String sendingHours, boolean smsEnabled,
                          String problem) {
    }

    Company company() {
        String code = scope.resolveEffectiveCompanyScope(null);
        if (code == null || code.isBlank()) {
            throw new ApiException("Choose a company first: a promotion belongs to one company.", HttpStatus.BAD_REQUEST);
        }
        UUID tenantId = tenants.tenantIdOf(code);
        if (tenantId == null) {
            throw new ApiException("Unknown company " + code, HttpStatus.BAD_REQUEST);
        }
        return new Company(code, tenantId);
    }

    /** "To stop these messages call or WhatsApp 0712345678." or null when the company has no phone. */
    String optOutLine(String companyCode) {
        String phone = store.companyOptOutPhone(companyCode);
        if (phone == null) return null;
        String normalised = PromoText.normalise(phone);
        return "To stop these messages call or WhatsApp " + (normalised != null ? PromoText.local(normalised) : phone.trim()) + ".";
    }

    static String fullText(String message, String optOutLine) {
        return optOutLine == null ? message.trim() : message.trim() + "\n" + optOutLine;
    }

    public Preview preview(String message, AudienceScope scope) {
        Company c = company();
        String text = message == null ? "" : message;
        String line = optOutLine(c.code());
        String full = fullText(text, line);
        int recipients = isWholeCompany(scope) ? store.audienceCount(c.code(), c.tenantId())
                : store.countNotOptedOut(c.tenantId(), phones(c, scope));
        int parts = PromoText.parts(full);
        int total = recipients * parts;
        Integer perDay = dailyLimit > 0 ? Math.max(0, dailyLimit - reserve) : null;
        Integer days = perDay == null || perDay == 0 ? null : (int) Math.ceil(total / (double) perDay);
        String problem = line == null
                ? "The company has no support or contact phone, so customers could not opt out. Add one under Companies before sending."
                : !smsEnabled ? "SMS sending is switched off on this server (SMS_ENABLED); messages would wait in the queue." : null;
        return new Preview(recipients, store.optOutCount(c.tenantId()), line, full, full.length(), parts, total,
                costPerSms, costPerSms == null ? null : costPerSms.multiply(BigDecimal.valueOf(total)),
                perDay, days, windowStart + "-" + windowEnd, smsEnabled, problem);
    }

    public PromoStore.Campaign createDraft(String name, String message, AudienceScope scope, String actor) {
        validate(name, message);
        Company c = company();
        long id = store.createDraft(c.tenantId(), c.code(), name.trim(), message.trim(), toJson(scope), actor);
        return one(c, id);
    }

    public PromoStore.Campaign updateDraft(long id, String name, String message, AudienceScope scope) {
        validate(name, message);
        Company c = company();
        PromoStore.Campaign campaign = one(c, id);
        if (!"DRAFT".equals(campaign.status())) {
            throw new ApiException("Only a draft can be changed.", HttpStatus.CONFLICT);
        }
        store.updateDraft(id, c.tenantId(), name.trim(), message.trim(), toJson(scope));
        return one(c, id);
    }

    public PromoStore.Campaign send(long id, String actor) {
        Company c = company();
        PromoStore.Campaign campaign = one(c, id);
        if (!"DRAFT".equals(campaign.status())) {
            throw new ApiException("This promotion was already sent or cancelled.", HttpStatus.CONFLICT);
        }
        String line = optOutLine(c.code());
        if (line == null) {
            throw new ApiException("The company has no support or contact phone, so customers could not opt out. "
                    + "Add one under Companies, then send.", HttpStatus.CONFLICT);
        }
        AudienceScope scope = fromJson(campaign.audience());
        if (isWholeCompany(scope)) {
            store.queue(id, c.tenantId(), c.code(), fullText(campaign.message(), line), line, actor);
        } else {
            store.queuePhones(id, c.tenantId(), c.code(), fullText(campaign.message(), line), line, actor,
                    phones(c, scope));
        }
        return one(c, id);
    }

    public PromoStore.Campaign cancel(long id, String actor) {
        Company c = company();
        one(c, id);
        store.cancel(id, c.tenantId(), actor);
        return one(c, id);
    }

    public List<PromoStore.Campaign> campaigns() {
        return store.campaigns(company().tenantId(), null);
    }

    public List<PromoStore.OptOut> optOuts() {
        return store.optOuts(company().tenantId());
    }

    /** Returns the promotions withdrawn for that number. */
    public int addOptOut(String phone, String channel, String note, String actor) {
        String normalised = PromoText.normalise(phone);
        if (normalised == null) {
            throw new ApiException("Enter a Kenyan mobile number such as 0712345678.", HttpStatus.BAD_REQUEST);
        }
        String how = channel == null || channel.isBlank() ? "CALL" : channel.trim().toUpperCase();
        if (!CHANNELS.contains(how)) {
            throw new ApiException("How the customer asked must be one of " + CHANNELS, HttpStatus.BAD_REQUEST);
        }
        Company c = company();
        return store.addOptOut(c.tenantId(), c.code(), normalised, how,
                note == null ? null : note.trim().substring(0, Math.min(note.trim().length(), 200)), actor);
    }

    public void removeOptOut(long id) {
        if (store.removeOptOut(company().tenantId(), id) == 0) {
            throw new ApiException("Opt-out not found.", HttpStatus.NOT_FOUND);
        }
    }

    private static boolean isWholeCompany(AudienceScope scope) {
        return scope == null || scope.isEveryone();
    }

    /** The mobile numbers in this part of the network, once each. */
    private List<String> phones(Company c, AudienceScope scope) {
        return audience.people(c.tenantId(), scope).stream()
                .map(NetworkAudienceService.Person::phone).filter(java.util.Objects::nonNull).distinct().toList();
    }

    String toJson(AudienceScope scope) {
        if (isWholeCompany(scope)) {
            return null;
        }
        try {
            return json.writeValueAsString(scope.normalised());
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    AudienceScope fromJson(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return json.readValue(value, AudienceScope.class);
        } catch (JsonProcessingException ex) {
            throw new ApiException("This promotion's recipients could not be read; choose them again.", HttpStatus.CONFLICT);
        }
    }

    private PromoStore.Campaign one(Company c, long id) {
        return store.campaigns(c.tenantId(), id).stream().findFirst()
                .orElseThrow(() -> new ApiException("Promotion not found.", HttpStatus.NOT_FOUND));
    }

    private static void validate(String name, String message) {
        if (name == null || name.isBlank() || name.trim().length() > 120) {
            throw new ApiException("Give the promotion a name of up to 120 characters.", HttpStatus.BAD_REQUEST);
        }
        if (message == null || message.isBlank()) {
            throw new ApiException("Write the message.", HttpStatus.BAD_REQUEST);
        }
        if (message.trim().length() > MAX_MESSAGE) {
            throw new ApiException("The message is longer than " + MAX_MESSAGE + " characters.", HttpStatus.BAD_REQUEST);
        }
    }
}
