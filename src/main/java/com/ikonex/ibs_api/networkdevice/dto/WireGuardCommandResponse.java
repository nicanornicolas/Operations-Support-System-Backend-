package com.ikonex.ibs_api.networkdevice.dto;

import java.util.Map;

public class WireGuardCommandResponse {

    private String status;
    private String message;
    private String tunnelIp;
    private String serverPublicKey;
    private Map<String, String> commands;
    private NextStep next;

    public static class NextStep {
        private String message;
        private String endpoint;
        private Map<String, Object> body;

        public String getMessage() { return message; }
        public void setMessage(String message) { this.message = message; }

        public String getEndpoint() { return endpoint; }
        public void setEndpoint(String endpoint) { this.endpoint = endpoint; }

        public Map<String, Object> getBody() { return body; }
        public void setBody(Map<String, Object> body) { this.body = body; }
    }

    // Getters and Setters
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public String getTunnelIp() { return tunnelIp; }
    public void setTunnelIp(String tunnelIp) { this.tunnelIp = tunnelIp; }

    public String getServerPublicKey() { return serverPublicKey; }
    public void setServerPublicKey(String serverPublicKey) { this.serverPublicKey = serverPublicKey; }

    public Map<String, String> getCommands() { return commands; }
    public void setCommands(Map<String, String> commands) { this.commands = commands; }

    public NextStep getNext() { return next; }
    public void setNext(NextStep next) { this.next = next; }
}