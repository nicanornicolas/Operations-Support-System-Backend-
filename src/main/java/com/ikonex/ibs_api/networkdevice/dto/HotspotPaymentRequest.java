package com.ikonex.ibs_api.networkdevice.dto;

public class HotspotPaymentRequest {

    private Long packageId;       // required — selected package
    private String phone;         // required — who pays (STK push goes here)
    private String paymentMode;   // required — "MPESA"
    private String macAddress;    // optional — null for mobile/wifi packages
                                  //            filled only for TV/fixed device packages

    // Captured silently by the system from MikroTik redirect URL — not from client
    private String clientMac;     // injected server-side from $(mac) in redirect URL
    private String clientIp;      // injected server-side from $(ip) in redirect URL

    public Long getPackageId() { return packageId; }
    public void setPackageId(Long packageId) { this.packageId = packageId; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getPaymentMode() { return paymentMode; }
    public void setPaymentMode(String paymentMode) { this.paymentMode = paymentMode; }
    public String getMacAddress() { return macAddress; }
    public void setMacAddress(String macAddress) { this.macAddress = macAddress; }
    public String getClientMac() { return clientMac; }
    public void setClientMac(String clientMac) { this.clientMac = clientMac; }
    public String getClientIp() { return clientIp; }
    public void setClientIp(String clientIp) { this.clientIp = clientIp; }
}