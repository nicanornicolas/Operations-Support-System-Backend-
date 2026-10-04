package com.ikonex.ibs_api.bulkalerts.core.domain;

/** Delivery channel of a single message. */
public enum AlertChannel {
    SMS,
    EMAIL,
    /** In-app notification, delivered live over Server-Sent Events. */
    REALTIME;

    /** Channels that need a sending setup (credentials). */
    public boolean requiresSetup() {
        return this != REALTIME;
    }
}
