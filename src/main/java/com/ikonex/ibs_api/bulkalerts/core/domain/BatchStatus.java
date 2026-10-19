package com.ikonex.ibs_api.bulkalerts.core.domain;

public enum BatchStatus {
    QUEUED,
    PROCESSING,
    COMPLETED,
    /** Finished, but some messages failed. */
    PARTIAL,
    FAILED,
    CANCELLED
}
