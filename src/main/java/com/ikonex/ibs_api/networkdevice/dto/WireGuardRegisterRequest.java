package com.ikonex.ibs_api.networkdevice.dto;

public class WireGuardRegisterRequest {

    private String publicKey;
    private String deviceName;

    public String getPublicKey() {
        return publicKey;
    }

    public void setPublicKey(String publicKey) {
        this.publicKey = publicKey;
    }

    public String getDeviceName() {
        return deviceName;
    }

    public void setDeviceName(String deviceName) {
        this.deviceName = deviceName;
    }
}