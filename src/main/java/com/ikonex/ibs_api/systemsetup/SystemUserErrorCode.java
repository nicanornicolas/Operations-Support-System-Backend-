package com.ikonex.ibs_api.systemsetup;

/** Published machine-readable error codes for system-user authorization and validation. */
public enum SystemUserErrorCode {
    ACCESS_DENIED,
    ROLE_ELEVATION_FORBIDDEN,
    CROSS_COMPANY_FORBIDDEN,
    STATION_BOUNDARY,
    ENTITY_NOT_FOUND,
    USERNAME_ALREADY_EXISTS,
    EMAIL_ALREADY_EXISTS,
    PHONE_ALREADY_EXISTS;

    public String value() {
        return name();
    }
}
