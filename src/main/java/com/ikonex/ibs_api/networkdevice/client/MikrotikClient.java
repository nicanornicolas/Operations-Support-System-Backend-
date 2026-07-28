package com.ikonex.ibs_api.networkdevice.client;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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

    /** A RouterOS connection belongs to the calling thread, never to the singleton bean. */
    private final ThreadLocal<ConnectionState> connection = new ThreadLocal<>();

    @Value("${wireguard.server.ip:disabled}")
    private String wireguardServerIp;


    public void connect(String host, int port, String username, String password) {
        try {
            disconnect();
            Socket socket = new Socket(host, port);
            socket.setSoTimeout(TIMEOUT_MS);
            connection.set(new ConnectionState(socket, socket.getInputStream(), socket.getOutputStream()));
            login(username, password);
        } catch (Exception e) {
            disconnect();
            throw new RuntimeException("Failed to connect to MikroTik at " + host + ":" + port + " — " + e.getMessage(), e);
        }
    }

    private void login(String username, String password) throws Exception {
        sendWord("/login");
        sendWord("=name=" + username);
        sendWord("=password=" + password);
        sendWord("");

        List<Map<String, String>> response = readResponse();

        for (Map<String, String> sentence : response) {
            if ("!trap".equals(sentence.get("type"))) {
                throw new RuntimeException("MikroTik login failed: " + sentence.getOrDefault("=message", "Invalid credentials"));
            }
        }
    }

 
    public List<Map<String, String>> executeCommand(String command, String... params)
    {
        try {
            sendWord(command);
            for (String param : params) {
                sendWord(param);
            }
            sendWord("");
            return readResponse();
        } catch (Exception e) {
            throw new RuntimeException("Failed to execute command: " + command + " — " + e.getMessage(), e);
        }
    }

  
    public void disconnect() {
        try {
            ConnectionState state = connection.get();
            if (state == null) return;
            Socket socket = state.socket();
            if (socket != null && !socket.isClosed()) {
                try {
                    sendWord("/quit");
                    sendWord("");
                } catch (Exception ignored) {}
                try {
                    socket.close();
                } catch (Exception ignored) {}
            }
        } finally {
            connection.remove();
        }
    }

    public boolean isConnected() {
        ConnectionState state = connection.get();
        if (state == null) return false;
        try {
            Socket socket = state.socket();
            return socket != null && socket.isConnected() && !socket.isClosed();
        } catch (Exception ignored) { return false; }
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
                    "Failed to " + action + ": " + sentence.getOrDefault("=message", "unknown error")
                );
            }
        }
    }
 
    private void sendWord(String word) throws IOException {
        ConnectionState state = requireConnection();
        byte[] bytes = word.getBytes(StandardCharsets.UTF_8);
        writeLength(bytes.length);
        state.outputStream().write(bytes);
        if (word.isEmpty()) {
            state.outputStream().flush();
        }
    }

    private void writeLength(int length) throws IOException {
        OutputStream outputStream = requireConnection().outputStream();
        if (length < 0x80)
        {
            outputStream.write(length);
        } else if (length < 0x4000) {
            length |= 0x8000;
            outputStream.write((length >> 8) & 0xFF);
            outputStream.write(length & 0xFF);
        } else if (length < 0x200000) {
            length |= 0xC00000;
            outputStream.write((length >> 16) & 0xFF);
            outputStream.write((length >> 8) & 0xFF);
            outputStream.write(length & 0xFF);
        } else {
            outputStream.write(0xF0);
            outputStream.write((length >> 24) & 0xFF);
            outputStream.write((length >> 16) & 0xFF);
            outputStream.write((length >>  8) & 0xFF);
            outputStream.write(length & 0xFF);
        }
    }
    
    private List<Map<String, String>> readResponse() throws IOException {
        List<Map<String, String>> sentences = new ArrayList<>();
        Map<String, String> current = new LinkedHashMap<>();

        while (true) {
            String word = readWord();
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
            int n = requireConnection().inputStream().read(bytes, read, length - read);
            if (n < 0) throw new EOFException("Connection closed by MikroTik");
            read += n;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private int readLength() throws IOException {
        InputStream inputStream = requireConnection().inputStream();
        int b = inputStream.read();
        if (b < 0) throw new EOFException("Connection closed");
        if ((b & 0x80) == 0x00) return b;
        if ((b & 0xC0) == 0x80) return ((b & 0x3F) << 8) | inputStream.read();
        if ((b & 0xE0) == 0xC0) return ((b & 0x1F) << 16) | (inputStream.read() << 8) | inputStream.read();
        if ((b & 0xF0) == 0xE0) return ((b & 0x0F) << 24) | (inputStream.read() << 16) | (inputStream.read() << 8) | inputStream.read();
        return (inputStream.read() << 24) | (inputStream.read() << 16) | (inputStream.read() << 8) | inputStream.read();
    }

    private ConnectionState requireConnection() throws IOException {
        ConnectionState state = connection.get();
        if (state == null) throw new IOException("No RouterOS connection is open for this thread");
        return state;
    }

    private record ConnectionState(Socket socket, InputStream inputStream, OutputStream outputStream) { }
}
