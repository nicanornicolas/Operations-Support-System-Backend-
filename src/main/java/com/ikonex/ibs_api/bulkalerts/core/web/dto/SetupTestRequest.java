package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import jakarta.validation.constraints.Size;

/**
 * @param to phone (SMS) or email (EMAIL) that receives a real test message.
 *           For email it may be omitted: the SMTP login is checked without sending.
 */
public record SetupTestRequest(@Size(max = 150) String to) {
}
