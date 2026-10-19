package com.ikonex.ibs_api.networkdevice.client;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class MikrotikClient {

    private static final Logger log = LoggerFactory.getLogger(MikrotikClient.class);
    private static final int TIMEOUT_MS = 10_000;

    private final ThreadLocal<ConnectionState> connectionState = new ThreadLocal<>();

    @Value("${wireguard.server.ip:disabled}")
    private String wireguardServerIp;


    public void connect(String host, Integer port, String username, String password) {
        // RouterOS API socket defaults to 8728; guard against null/0 from nullable entity columns.
        int effectivePort = (port == null || port <= 0) ? 8728 : port;
        disconnect();
        try {
            // new Socket(host, port) had no connect timeout: a router with no tunnel kept the
            // caller (and a web request's database connection) for about two minutes
            Socket socket = openSocket(host, effectivePort);
            socket.setSoTimeout(TIMEOUT_MS);
            ConnectionState state = new ConnectionState(
                    socket,
                    socket.getInputStream(),
                    socket.getOutputStream(),
                    host,
                    effectivePort,
                    username,
                    password
            );
            connectionState.set(state);
            login(state, username, password);
        } catch (Exception e) {
            disconnect();
            throw new RuntimeException("Failed to connect to MikroTik at " + host + ":" + effectivePort + " - " + e.getMessage(), e);
        }
    }

    private static Socket openSocket(String host, int port) throws IOException {
        RouterConnectGuard guard = RouterConnectGuard.shared();
        guard.check(host, port);
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), RouterConnectGuard.CONNECT_TIMEOUT_MS);
        } catch (IOException e) {
            guard.record(host, port, e);
            socket.close();
            throw e;
        }
        guard.record(host, port, null);
        return socket;
    }

    private void reconnect() {
        ConnectionState state = requireConnection();
        connect(state.host(), state.port(), state.username(), state.password());
    }

    private void login(ConnectionState state, String username, String password) throws Exception {
        sendWord(state, "/login");
        sendWord(state, "=name=" + username);
        sendWord(state, "=password=" + password);
        sendWord(state, "");

        List<Map<String, String>> response = readResponse(state);

        for (Map<String, String> sentence : response) {
            if ("!trap".equals(sentence.get("type"))) {
                throw new RuntimeException("MikroTik login failed: " + sentence.getOrDefault("message", "Invalid credentials"));
            }
        }
    }

 
    public List<Map<String, String>> executeCommand(String command, String... params)
    {
        ConnectionState state = requireConnection();
        try {
            sendWord(state, command);
            for (String param : params) {
                sendWord(state, param);
            }
            sendWord(state, "");
            return readResponse(state);
        } catch (Exception e) {
            throw new RuntimeException("Failed to execute command: " + command + " - " + e.getMessage(), e);
        }
    }

  
    public void disconnect() {
        ConnectionState state = connectionState.get();
        if (state == null) {
            return;
        }
        try {
            if (state.socket() != null && !state.socket().isClosed()) {
                try {
                    sendWord(state, "/quit");
                    sendWord(state, "");
                } catch (Exception ignored) {}
                try {
                    state.socket().close();
                } catch (Exception ignored) {}
            }
        } finally {
            connectionState.remove();
        }
    }

    public boolean isConnected() {
        ConnectionState state = connectionState.get();
        return state != null && state.socket() != null && state.socket().isConnected() && !state.socket().isClosed();
    }

   
    public boolean isVpnEnabled() {
        return wireguardServerIp != null && !"disabled".equals(wireguardServerIp);
    }

    public void configureWireguard(String serverPublicKey, String vpnIp) {
        if (!isVpnEnabled()) return;
  
        List<Map<String, String>> existingInterfaces = executeCommand("/interface/wireguard/print", "?name=wg-ibs");

        if (existingInterfaces.stream().noneMatch(s -> "!re".equals(s.get("type"))))
        {
            List<Map<String, String>> addResult = executeCommand("/interface/wireguard/add", "=name=wg-ibs", "=listen-port=51820");
            checkForError(addResult, "create wg-ibs interface");
        }
       
        List<Map<String, String>> existingPeers = executeCommand
        		("/interface/wireguard/peers/print","?interface=wg-ibs", "?public-key=" + serverPublicKey);

        if (existingPeers.stream().noneMatch(s -> "!re".equals(s.get("type")))) {
            List<Map<String, String>> peerResult = executeCommand(
                "/interface/wireguard/peers/add",
                "=interface=wg-ibs",
                "=public-key=" + serverPublicKey,
                "=endpoint-address=" + wireguardServerIp,
                "=endpoint-port=51820",
                "=allowed-address=10.8.0.0/24",
                "=persistent-keepalive=25s"
            );
            checkForError(peerResult, "add wireguard peer");
        }
 
        List<Map<String, String>> existingAddresses = executeCommand("/ip/address/print","?interface=wg-ibs", "?address=" + vpnIp + "/24");

        if (existingAddresses.stream().noneMatch(s -> "!re".equals(s.get("type"))))
        {
            List<Map<String, String>> addrResult = executeCommand("/ip/address/add", "=address=" + vpnIp + "/24", "=interface=wg-ibs");
            checkForError(addrResult, "assign tunnel address");
        }
    }

    private void checkForError(List<Map<String, String>> response, String action) {
        for (Map<String, String> sentence : response) {
            if ("!trap".equals(sentence.get("type")) || "!fatal".equals(sentence.get("type"))) {
                throw new RuntimeException(
                    "Failed to " + action + ": " + sentence.getOrDefault("message", "unknown error")
                );
            }
        }
    }
 
    private ConnectionState requireConnection() {
        ConnectionState state = connectionState.get();
        if (state == null || state.socket() == null || state.socket().isClosed()) {
            throw new IllegalStateException("MikroTik connection is not open for this thread");
        }
        return state;
    }

    private void sendWord(ConnectionState state, String word) throws IOException {
        byte[] bytes = word.getBytes(StandardCharsets.UTF_8);
        writeLength(state, bytes.length);
        state.outputStream().write(bytes);
        if (word.isEmpty()) {
            state.outputStream().flush();
        }
    }

    private void writeLength(ConnectionState state, int length) throws IOException {
        if (length < 0x80)
        {
            state.outputStream().write(length);
        } else if (length < 0x4000) {
            length |= 0x8000;
            state.outputStream().write((length >> 8) & 0xFF);
            state.outputStream().write(length & 0xFF);
        } else if (length < 0x200000) {
            length |= 0xC00000;
            state.outputStream().write((length >> 16) & 0xFF);
            state.outputStream().write((length >> 8) & 0xFF);
            state.outputStream().write(length & 0xFF);
        } else {
            state.outputStream().write(0xF0);
            state.outputStream().write((length >> 24) & 0xFF);
            state.outputStream().write((length >> 16) & 0xFF);
            state.outputStream().write((length >>  8) & 0xFF);
            state.outputStream().write(length & 0xFF);
        }
    }
    
    private List<Map<String, String>> readResponse(ConnectionState state) throws IOException {
        List<Map<String, String>> sentences = new ArrayList<>();
        Map<String, String> current = new LinkedHashMap<>();

        while (true) {
            String word = readWord(state);
            if (word.isEmpty()) {
                if (!current.isEmpty())
                {
                    sentences.add(current);
                    current = new LinkedHashMap<>();
                }
                String type = sentences.isEmpty() ? "" : sentences.get(sentences.size() - 1).getOrDefault("type", "");
                if ("!done".equals(type) || "!trap".equals(type) || "!fatal".equals(type)) {
                    break;
                }
            } else if (word.startsWith("!")) {
                current.put("type", word);
                // A record's own "type" attribute (interfaces: ether, bridge) overwrites the key
                // above, so the reply marker is kept a second time where no attribute can reach it.
                current.put(RouterOsReplies.REPLY_KEY, word);
            } else if (word.startsWith("=")) {
                int eq = word.indexOf("=", 1);
                if (eq > 0) {
                    current.put(word.substring(1, eq), word.substring(eq + 1));
                }
            }
        }
        return sentences;
    }

    private String readWord(ConnectionState state) throws IOException {
        int length = readLength(state);
        if (length == 0) return "";
        byte[] bytes = new byte[length];
        int read = 0;
        while (read < length) {
            int n = state.inputStream().read(bytes, read, length - read);
            if (n < 0) throw new EOFException("Connection closed by MikroTik");
            read += n;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private int readLength(ConnectionState state) throws IOException {
        int b = state.inputStream().read();
        if (b < 0) throw new EOFException("Connection closed");
        if ((b & 0x80) == 0x00) return b;
        if ((b & 0xC0) == 0x80) return ((b & 0x3F) << 8) | state.inputStream().read();
        if ((b & 0xE0) == 0xC0) return ((b & 0x1F) << 16) | (state.inputStream().read() << 8) | state.inputStream().read();
        if ((b & 0xF0) == 0xE0) return ((b & 0x0F) << 24) | (state.inputStream().read() << 16) | (state.inputStream().read() << 8) | state.inputStream().read();
        return (state.inputStream().read() << 24) | (state.inputStream().read() << 16) | (state.inputStream().read() << 8) | state.inputStream().read();
    }

    private record ConnectionState(
            Socket socket,
            InputStream inputStream,
            OutputStream outputStream,
            String host,
            int port,
            String username,
            String password
    ) {}
}
