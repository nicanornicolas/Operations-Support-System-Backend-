package com.ikonex.ibs_api.networkdevice.dto;

public class ReconnectResponse {
    private boolean hasActiveSession;
    private String message;
    private HotspotSessionResponse session;

    public boolean isHasActiveSession() { return hasActiveSession; }
    public void setHasActiveSession(boolean h) { this.hasActiveSession = h; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public HotspotSessionResponse getSession() { return session; }
    public void setSession(HotspotSessionResponse session) { this.session = session; }
}