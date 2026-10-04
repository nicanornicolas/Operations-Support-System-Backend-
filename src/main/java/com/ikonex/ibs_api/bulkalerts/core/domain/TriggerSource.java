package com.ikonex.ibs_api.bulkalerts.core.domain;

/** What started a send. */
public enum TriggerSource {
    MANUAL,
    SCHEDULER,
    EVENT,
    WATCHER,
    API
}
