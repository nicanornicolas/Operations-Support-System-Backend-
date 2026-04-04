package com.ikonex.ibs_api.networkdevice.dto;

public class WgPeerResponse {

    private String vpnIp;
    private String publicKey;
    private String privateKey;

    public String getVpnIp() { return vpnIp; }
    public void setVpnIp(String vpnIp) { this.vpnIp = vpnIp; }

    public String getPublicKey() { return publicKey; }
    public void setPublicKey(String publicKey) { this.publicKey = publicKey; }

    public String getPrivateKey() { return privateKey; }
    public void setPrivateKey(String privateKey) { this.privateKey = privateKey; }
}