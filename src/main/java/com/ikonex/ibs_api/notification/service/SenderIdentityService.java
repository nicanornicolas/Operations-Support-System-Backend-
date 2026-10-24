package com.ikonex.ibs_api.notification.service;

import com.ikonex.ibs_api.common.exception.ApiException;
import com.ikonex.ibs_api.platform.tenancy.TenantContext;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The sender each company's messages go out under: an SMS sender ID and an email "from".
 * Empty means "NotifyHub's own default for the business", so nothing changes until a value is
 * set. Set from the dashboard (Communications > Sender settings); no deploy is needed when, for
 * example, an Africa's Talking sender ID is approved.
 */
@Service
@RequiredArgsConstructor
public class SenderIdentityService {

    /** Alphanumeric SMS sender IDs are 3 to 11 letters, digits or spaces. */
    private static final Pattern SENDER_ID = Pattern.compile("^[A-Za-z0-9 ]{3,11}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");

    private final JdbcTemplate jdbc;

    public record Identity(String smsSenderId, String emailFromName, String emailFromAddress, String emailReplyTo) {

        static final Identity NONE = new Identity(null, null, null, null);

        /** The email "from" NotifyHub is asked to use: "Name <address>", the address alone, or null. */
        public String emailFrom() {
            if (emailFromAddress == null) {
                return null;
            }
            return emailFromName == null ? emailFromAddress : emailFromName + " <" + emailFromAddress + ">";
        }
    }

    public Identity of(UUID tenantId) {
        if (tenantId == null) {
            return Identity.NONE;
        }
        return jdbc.query("SELECT sms_sender_id, email_from_name, email_from_address, email_reply_to "
                        + "FROM tenant_settings WHERE tenant_id = ?",
                rs -> rs.next()
                        ? new Identity(blank(rs.getString(1)), blank(rs.getString(2)), blank(rs.getString(3)),
                        blank(rs.getString(4)))
                        : Identity.NONE, tenantId);
    }

    /** The sender of the company the current work is bound to (none for platform work). */
    public Identity current() {
        return of(TenantContext.current().map(TenantContext.Binding::tenantId).orElse(null));
    }

    public Identity update(UUID tenantId, Identity requested) {
        String senderId = blank(requested.smsSenderId());
        if (senderId != null && !SENDER_ID.matcher(senderId).matches()) {
            throw new ApiException("The SMS sender ID must be 3 to 11 letters, digits or spaces, exactly as "
                    + "approved by the SMS provider.", HttpStatus.BAD_REQUEST);
        }
        for (String address : new String[]{requested.emailFromAddress(), requested.emailReplyTo()}) {
            if (blank(address) != null && !EMAIL.matcher(address.trim()).matches()) {
                throw new ApiException("Not an email address: " + address.trim(), HttpStatus.BAD_REQUEST);
            }
        }
        String fromName = blank(requested.emailFromName());
        if (fromName != null && fromName.length() > 80) {
            throw new ApiException("The sender name is at most 80 characters.", HttpStatus.BAD_REQUEST);
        }
        int updated = jdbc.update("UPDATE tenant_settings SET sms_sender_id = ?, email_from_name = ?, "
                        + "email_from_address = ?, email_reply_to = ?, updated_at = now() WHERE tenant_id = ?",
                senderId, fromName, trimOrNull(requested.emailFromAddress()), trimOrNull(requested.emailReplyTo()),
                tenantId);
        if (updated == 0) {
            throw new ApiException("Company settings not found", HttpStatus.NOT_FOUND);
        }
        return of(tenantId);
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String trimOrNull(String value) {
        return blank(value);
    }
}
