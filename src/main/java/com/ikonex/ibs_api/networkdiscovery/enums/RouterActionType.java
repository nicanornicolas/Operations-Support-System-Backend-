package com.ikonex.ibs_api.networkdiscovery.enums;

public enum RouterActionType {

    REBOOT,
    RESET,

    ENABLE,
    DISABLE,

    DISCONNECT,
    RECONNECT,

    PING,
    REFRESH,
    HEALTH_CHECK,

    START_DISCOVERY,
    STOP_DISCOVERY,

    BACKUP_CONFIG,
    RESTORE_CONFIG,

    UPDATE_FIRMWARE,

    DIAGNOSE,
    SYNC_ROUTER_TIME,
    SYNC_HOTSPOT_FILES,
    REPROVISION
}