package com.ikonex.ibs_api.networkdevice.entity;

public enum ProvisioningSessionStatus {
    PENDING,
    DELIVERED,
    /** The router ran the script to its last line and reported back. */
    COMPLETED,
    EXPIRED,
    REVOKED
}
