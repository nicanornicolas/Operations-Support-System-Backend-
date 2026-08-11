package com.ikonex.ibs_api.radius.coa;

public enum CoaResult {
    ACK("RADIUS dynamic authorization acknowledged"),
    NAK("RADIUS dynamic authorization rejected"),
    TIMEOUT("RADIUS dynamic authorization timed out"),
    ERROR("RADIUS dynamic authorization failed");

    private final String message;

    CoaResult(String message) {
        this.message = message;
    }

    public String message() {
        return message;
    }
}
