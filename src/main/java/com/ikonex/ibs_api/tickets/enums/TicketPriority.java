package com.ikonex.ibs_api.tickets.enums;

import lombok.Getter;

@Getter
public enum TicketPriority {
    LOW(48),
    MEDIUM(24),
    HIGH(8),
    URGENT(4);

    private final int slaHours;

    TicketPriority(int slaHours) {
        this.slaHours = slaHours;
    }
}
