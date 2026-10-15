package com.ikonex.ibs_api.domain.company.dto;

import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Changes to an existing payment account. Every field is optional: only what is sent is
 * changed, so credentials can be replaced one at a time without re-typing the others.
 * The short code and account type cannot be changed: a different paybill or till is a new
 * account (add it, make it the default, then deactivate the old one).
 */
@Data
public class PaymentAccountUpdateRequest {

    @Size(max = 512, message = "Client key must be at most 512 characters")
    private String clientKey;

    @Size(max = 512, message = "Client secret must be at most 512 characters")
    private String clientSecret;

    @Size(max = 512, message = "Passkey must be at most 512 characters")
    private String passkey;

    /** The organisation's nominated Safaricom line; setting it registers an unregistered account. */
    @Size(max = 20, message = "Nominated number must be at most 20 characters")
    private String nominatedNumber;

    private Boolean isDefault;

    private Boolean isActive;
    /** Shared with other companies; it cannot be unshared while another company still uses it. */
    private Boolean shared;
}
