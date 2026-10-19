package com.ikonex.ibs_api.networkdevice.client;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MikrotikConnection implements AutoCloseable {

    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private final String ipAddress;
    private final int port;
    private final int timeout;

    public MikrotikConnection(String ipAddress, int port, int timeout) throws IOException {
        this.ipAddress = ipAddress;
        this.port = port;
        this.timeout = timeout;
        connect();
    }

    private void connect() throws IOException {
        RouterConnectGuard guard = RouterConnectGuard.shared();
        guard.check(ipAddress, port);
        this.socket = new Socket();
        try {
            // a slow reply still gets the full read timeout; only "no answer at all" is cut short
            this.socket.connect(new InetSocketAddress(ipAddress, port),
                    Math.min(timeout, RouterConnectGuard.CONNECT_TIMEOUT_MS));
        } catch (IOException e) {
            guard.record(ipAddress, port, e);
            this.socket.close();
            throw e;
        }
        guard.record(ipAddress, port, null);
        this.socket.setSoTimeout(timeout);
        this.in = socket.getInputStream();
        this.out = socket.getOutputStream();
    }

    public void login(String username, String password) throws IOException {
        try {
            sendWord("/login");
            sendWord("=name=" + username);
            sendWord("=password=" + password);
            sendWord("");
            if (loginSucceeded(readResponse())) {
                return;
            }
        } catch (IOException ignored) {
        }

        close();
        connect();

        sendWord("/login");
        sendWord("");
        List<Map<String, String>> response = readResponse();

        boolean hasTrap = response.stream().anyMatch(s -> "!trap".equals(s.get("type")));
        if (hasTrap) {
            throw new IOException("Failed to initiate login handshake with " + ipAddress);
        }

        String challenge = null;
        for (Map<String, String> sentence : response) {
            String ret = sentence.get("ret");
            if (ret != null) {
                challenge = ret;
                break;
            }
        }

        if (challenge == null) {
            throw new IOException("No challenge received from " + ipAddress);
        }

        String hashedResponse = encodePassword(password, challenge);

        sendWord("/login");
        sendWord("=name=" + username);
        sendWord("=response=" + hashedResponse);
        sendWord("");

        List<Map<String, String>> loginResponse = readResponse();
        for (Map<String, String> sentence : loginResponse) {
            if ("!trap".equals(sentence.get("type"))) {
                throw new IOException("Authentication failed for " + ipAddress + ": "
                        + sentence.getOrDefault("message", "Invalid credentials"));
            }
            if ("!fatal".equals(sentence.get("type"))) {
                throw new IOException("Fatal error during login to " + ipAddress + ": "
                        + sentence.getOrDefault("message", "Unknown fatal error"));
            }
        }
    }

    private boolean loginSucceeded(List<Map<String, String>> response) throws IOException {
        for (Map<String, String> sentence : response) {
            if ("!trap".equals(sentence.get("type"))) {
                throw new IOException("Authentication failed for " + ipAddress + ": "
                        + sentence.getOrDefault("message", "Invalid credentials"));
            }
            if ("!fatal".equals(sentence.get("type"))) {
                throw new IOException("Fatal error during login to " + ipAddress + ": "
                        + sentence.getOrDefault("message", "Unknown fatal error"));
            }
        }
        return true;
    }

    public List<Map<String, String>> executeCommand(String command, String... params) throws IOException {
        sendWord(command);
        for (String param : params) {
            sendWord(param);
        }
        sendWord("");
        return readResponse();
    }

    public void configureWireguard(String serverPublicKey, String vpnIp, String wireguardServerIp) throws IOException {
        List<Map<String, String>> existingInterfaces = executeCommand("/interface/wireguard/print", "?name=wg-ibs");
        if (existingInterfaces.stream().noneMatch(s -> "!re".equals(s.get("type")))) {
            executeCommand("/interface/wireguard/add", "=name=wg-ibs", "=listen-port=51820");
        }

        List<Map<String, String>> existingPeers = executeCommand(
                "/interface/wireguard/peers/print", "?interface=wg-ibs", "?public-key=" + serverPublicKey);
        if (existingPeers.stream().noneMatch(s -> "!re".equals(s.get("type")))) {
            executeCommand(
                    "/interface/wireguard/peers/add",
                    "=interface=wg-ibs",
                    "=public-key=" + serverPublicKey,
                    "=endpoint-address=" + wireguardServerIp,
                    "=endpoint-port=51820",
                    "=allowed-address=10.8.0.0/24",
                    "=persistent-keepalive=25s");
        }

        List<Map<String, String>> existingAddresses = executeCommand(
                "/ip/address/print", "?interface=wg-ibs", "?address=" + vpnIp + "/24");
        if (existingAddresses.stream().noneMatch(s -> "!re".equals(s.get("type")))) {
            executeCommand("/ip/address/add", "=address=" + vpnIp + "/24", "=interface=wg-ibs");
        }
    }

    private void sendWord(String word) throws IOException {
        byte[] bytes = word.getBytes(StandardCharsets.UTF_8);
        writeLength(bytes.length);
        out.write(bytes);
        if (word.isEmpty()) {
            out.flush();
        }
    }

    private void writeLength(int length) throws IOException {
        if (length < 0x80) {
            out.write(length);
        } else if (length < 0x4000) {
            length |= 0x8000;
            out.write((length >> 8) & 0xFF);
            out.write(length & 0xFF);
        } else if (length < 0x200000) {
            length |= 0xC00000;
            out.write((length >> 16) & 0xFF);
            out.write((length >> 8) & 0xFF);
            out.write(length & 0xFF);
        } else {
            out.write(0xF0);
            out.write((length >> 24) & 0xFF);
            out.write((length >> 16) & 0xFF);
            out.write((length >> 8) & 0xFF);
            out.write(length & 0xFF);
        }
    }

    private List<Map<String, String>> readResponse() throws IOException {
        List<Map<String, String>> sentences = new ArrayList<>();
        Map<String, String> current = new LinkedHashMap<>();

        while (true) {
            String word = readWord();
            if (word.isEmpty()) {
                if (!current.isEmpty()) {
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

    private String readWord() throws IOException {
        int length = readLength();
        if (length == 0) return "";
        byte[] bytes = new byte[length];
        int read = 0;
        while (read < length) {
            int n = in.read(bytes, read, length - read);
            if (n < 0) throw new EOFException("Connection closed by MikroTik");
            read += n;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private int readLength() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("Connection closed");
        if ((b & 0x80) == 0x00) return b;
        if ((b & 0xC0) == 0x80) return ((b & 0x3F) << 8) | in.read();
        if ((b & 0xE0) == 0xC0) return ((b & 0x1F) << 16) | (in.read() << 8) | in.read();
        if ((b & 0xF0) == 0xE0) return ((b & 0x0F) << 24) | (in.read() << 16) | (in.read() << 8) | in.read();
        return (in.read() << 24) | (in.read() << 16) | (in.read() << 8) | in.read();
    }

    private String encodePassword(String password, String challenge) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            md.update((byte) 0);
            md.update(password.getBytes(StandardCharsets.UTF_8));
            md.update(hexStringToByteArray(challenge));
            byte[] hash = md.digest();
            return "00" + bytesToHex(hash);
        } catch (Exception e) {
            throw new RuntimeException("Failed to hash MikroTik password", e);
        }
    }

    private byte[] hexStringToByteArray(String s) {
        int len = s.length();
        byte[] data = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            data[i / 2] = (byte) ((Character.digit(s.charAt(i), 16) << 4)
                    + Character.digit(s.charAt(i + 1), 16));
        }
        return data;
    }

    private String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    @Override
    public void close() {
        try {
            if (socket != null && !socket.isClosed()) {
                sendWord("/quit");
                sendWord("");
            }
        } catch (Exception ignored) {
        }
        try {
            if (socket != null && !socket.isClosed()) {
                socket.close();
            }
        } catch (IOException ignored) {
        }
    }
}