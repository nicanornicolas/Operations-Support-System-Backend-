package com.ikonex.ibs_api.bulkalerts.core.domain;

/** Lifecycle of an alert definition (template). Only ACTIVE alerts send. */
public enum AlertStatus {
    DRAFT,
    ACTIVE,
    PAUSED,
    ARCHIVED
}
