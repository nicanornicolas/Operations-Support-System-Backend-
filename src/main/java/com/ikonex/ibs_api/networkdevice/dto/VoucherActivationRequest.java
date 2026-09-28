package com.ikonex.ibs_api.networkdevice.dto;

public class VoucherActivationRequest {

    private String voucherCode;
    private String macAddress;
    private String clientIp;
    /** RouterOS $(identity) of the serving router — see HotspotPaymentRequest.routerIdentity. */
    private String routerIdentity;

    public String getVoucherCode() { return voucherCode; }
    public void setVoucherCode(String voucherCode) { this.voucherCode = voucherCode; }

    public String getMacAddress() { return macAddress; }
    public void setMacAddress(String macAddress) { this.macAddress = macAddress; }

    public String getClientIp() { return clientIp; }
    public void setClientIp(String clientIp) { this.clientIp = clientIp; }

    public String getRouterIdentity() { return routerIdentity; }
    public void setRouterIdentity(String routerIdentity) { this.routerIdentity = routerIdentity; }
}