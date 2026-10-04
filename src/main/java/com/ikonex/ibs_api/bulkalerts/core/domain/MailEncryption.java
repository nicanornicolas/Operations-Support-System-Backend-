package com.ikonex.ibs_api.bulkalerts.core.domain;

/** SMTP transport security. SSL is implicit TLS (usually port 465). */
public enum MailEncryption {
    NONE,
    STARTTLS,
    SSL
}
