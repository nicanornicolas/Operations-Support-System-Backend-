package com.ikonex.ibs_api.networkdevice.dto;

public class HotspotAccountingRequest {

    private String username;
    private String acctStatusType;
    private String callingStationId;
    private String framedIpAddress;
    private String acctSessionId;
    private Long acctInputOctets;
    private Long acctOutputOctets;
    /** Acct-Input-Gigawords: times the 32-bit input octet counter wrapped. Optional. */
    private Long acctInputGigawords;
    /** Acct-Output-Gigawords: times the 32-bit output octet counter wrapped. Optional. */
    private Long acctOutputGigawords;

    /** NAS-IP-Address of the router that sent the record. Optional; when sent it decides the company. */
    private String nasIpAddress;

    public String getNasIpAddress() { return nasIpAddress; }
    public void setNasIpAddress(String nasIpAddress) { this.nasIpAddress = nasIpAddress; }

    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }

    public String getAcctStatusType() { return acctStatusType; }
    public void setAcctStatusType(String acctStatusType) { this.acctStatusType = acctStatusType; }

    public String getCallingStationId() { return callingStationId; }
    public void setCallingStationId(String callingStationId) { this.callingStationId = callingStationId; }

    public String getFramedIpAddress() { return framedIpAddress; }
    public void setFramedIpAddress(String framedIpAddress) { this.framedIpAddress = framedIpAddress; }

    public String getAcctSessionId() { return acctSessionId; }
    public void setAcctSessionId(String acctSessionId) { this.acctSessionId = acctSessionId; }

    public Long getAcctInputOctets() { return acctInputOctets; }
    public void setAcctInputOctets(Long acctInputOctets) { this.acctInputOctets = acctInputOctets; }

    public Long getAcctOutputOctets() { return acctOutputOctets; }
    public void setAcctOutputOctets(Long acctOutputOctets) { this.acctOutputOctets = acctOutputOctets; }

    public Long getAcctInputGigawords() { return acctInputGigawords; }
    public void setAcctInputGigawords(Long acctInputGigawords) { this.acctInputGigawords = acctInputGigawords; }

    public Long getAcctOutputGigawords() { return acctOutputGigawords; }
    public void setAcctOutputGigawords(Long acctOutputGigawords) { this.acctOutputGigawords = acctOutputGigawords; }
}
