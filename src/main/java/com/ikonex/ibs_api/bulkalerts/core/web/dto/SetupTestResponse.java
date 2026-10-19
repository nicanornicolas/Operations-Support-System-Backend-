package com.ikonex.ibs_api.bulkalerts.core.web.dto;

import java.time.LocalDateTime;

public record SetupTestResponse(boolean ok, String message, String providerMessageId, LocalDateTime testedAt) {
}
