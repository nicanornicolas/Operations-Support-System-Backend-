package com.ikonex.ibs_api.networkdevice.dto;

public class HotspotPaymentRequest {

    private Long packageId;
    private String phone;
    private String paymentMode;
    private String macAddress;

    private String clientMac;
    private String clientIp;

    /**
     * Owning company code for the captive portal tenant.
     * <p>
     * The public /hotspot/initiate endpoint has no JWT principal, and iOS/Android
     * captive-network-assistant sheets routinely strip the router-supplied URL
     * params ({@code ip}, {@code mac}) that would otherwise resolve the network
     * device.  Legacy rows in {@code network_device} and {@code net_packages} may
     * also carry {@code NULL} {@code company_id}.  The captive portal frontend is
     * the only party that always knows which tenant it belongs to — so it MUST
     * set this field explicitly.  It is honoured as a fallback (never overrides a
     * device-resolved company, and a mismatch with a known device company is
     * rejected hard to prevent tenant cross-contamination).
     */
    private String companyId;

    /**
     * RouterOS identity of the serving router — the captive portal forwards the
     * hotspot login page variable {@code $(identity)}. ZTP sets the identity to
     * {@code network_device.name}, so this pins the exact router. Every router
     * shares the 10.5.50.0/24 hotspot subnet, so {@code clientIp} alone cannot.
     */
    private String routerIdentity;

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

    public String getCompanyId() { return companyId; }
    public void setCompanyId(String companyId) { this.companyId = companyId; }

    public String getRouterIdentity() { return routerIdentity; }
    public void setRouterIdentity(String routerIdentity) { this.routerIdentity = routerIdentity; }
}