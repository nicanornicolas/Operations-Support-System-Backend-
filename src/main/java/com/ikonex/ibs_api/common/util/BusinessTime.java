package com.ikonex.ibs_api.common.util;

import java.time.LocalDateTime;
import java.time.ZoneId;

public final class BusinessTime {
    public static final ZoneId EAT_ZONE = ZoneId.of("Africa/Nairobi");

    private BusinessTime() {
    }

    public static LocalDateTime nowEat() {
        return LocalDateTime.now(EAT_ZONE);
    }
}
