package com.ikonex.ibs_api.networkdevice.client;

import com.ikonex.ibs_api.networkdevice.util.AesEncryptionUtil;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;

@Service
@RequiredArgsConstructor
@Slf4j
public class MikrotikClientManager {

    private final AesEncryptionUtil encryptionUtil;

    @Value("${mikrotik.connection.timeout:10000}")
    private int connectionTimeout;

    @Value("${wireguard.server.ip:disabled}")
    private String wireguardServerIp;

    public MikrotikConnection openConnection(String ipAddress, int port,
                                              String username, String encryptedPassword) {
        String decryptedPassword = encryptionUtil.decrypt(encryptedPassword);
        return openConnectionPlaintext(ipAddress, port, username, decryptedPassword);
    }

    public MikrotikConnection openConnectionPlaintext(String ipAddress, int port,
                                                       String username, String password) {
        try {
            MikrotikConnection connection = new MikrotikConnection(ipAddress, port, connectionTimeout);
            connection.login(username, password);
            return connection;
        } catch (IOException e) {
            throw new RuntimeException("Failed to connect to MikroTik at " + ipAddress + ":" + port
                    + " \u2014 " + e.getMessage(), e);
        }
    }

    /**
     * Opens and logs in with an explicit connect/read timeout. Unlike
     * {@link #openConnection}, the IOException is not wrapped, so callers can tell a
     * timeout or refused connection from an authentication failure. The connection is
     * closed when login fails.
     */
    public MikrotikConnection openConnectionWithTimeout(String ipAddress, int port, String username,
                                                        String encryptedPassword, int timeoutMs) throws IOException {
        String decryptedPassword = encryptionUtil.decrypt(encryptedPassword);
        MikrotikConnection connection = new MikrotikConnection(ipAddress, port, timeoutMs);
        try {
            connection.login(username, decryptedPassword);
            return connection;
        } catch (IOException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    public boolean isVpnEnabled() {
        return wireguardServerIp != null && !"disabled".equals(wireguardServerIp);
    }

    public String getWireguardServerIp() {
        return wireguardServerIp;
    }
}