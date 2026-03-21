package com.ikonex.ibs_api.networkdevice.exception;

public class DeviceOfflineException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final String deviceName;
    private final String ipAddress;

    public DeviceOfflineException(String deviceName, String ipAddress) {
        super("Device '" + deviceName + "' (" + ipAddress + ") is currently offline or unreachable");
        this.deviceName = deviceName;
        this.ipAddress  = ipAddress;
    }

    public String getDeviceName() { return deviceName; }
    public String getIpAddress()  { return ipAddress;  }
}