package com.ikonex.ibs_api.networkdevice.client;

import org.springframework.stereotype.Component;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Low-level RouterOS API client.
 * Connects to MikroTik on port 8728 using the RouterOS API protocol.
 *
 * Usage:
 *   MikrotikClient client = new MikrotikClient("192.168.0.100", 8728, "admin", "password");
 *   client.connect();
 *   List<Map<String,String>> result = client.executeCommand("/ip/address/print");
 *   client.disconnect();
 */
@Component
public class MikrotikClient {

    private Socket socket;
    private InputStream inputStream;
    private OutputStream outputStream;
    private static final int TIMEOUT_MS = 10_000;

    // ── Connect & Login ────────────────────────────────────────────────────

    public void connect(String host, int port, String username, String password) {
        try {
            socket = new Socket(host, port);
            socket.setSoTimeout(TIMEOUT_MS);
            inputStream  = socket.getInputStream();
            outputStream = socket.getOutputStream();
            login(username, password);
        } catch (Exception e) {
            throw new RuntimeException("Failed to connect to MikroTik at " + host + ":" + port + " — " + e.getMessage(), e);
        }
    }

    private void login(String username, String password) throws Exception {
        // Step 1: send /login with username
        sendWord("/login");
        sendWord("=name=" + username);
        sendWord("=password=" + password);
        sendWord(""); // end of sentence

        List<Map<String, String>> response = readResponse();

        // RouterOS v6 uses challenge-response MD5; v7 accepts plain password above
        // If we get a !trap it means login failed
        for (Map<String, String> sentence : response) {
            if ("!trap".equals(sentence.get("type"))) {
                throw new RuntimeException("MikroTik login failed: " + sentence.getOrDefault("=message", "Invalid credentials"));
            }
        }
    }

    // ── Execute command ────────────────────────────────────────────────────

    /**
     * Execute a RouterOS API command and return list of result rows.
     * Each row is a Map of key → value pairs.
     *
     * @param command  e.g. "/ip/hotspot/active/print"
     * @param params   optional extra words e.g. "=comment=test"
     */
    public List<Map<String, String>> executeCommand(String command, String... params) {
        try {
            sendWord(command);
            for (String param : params) {
                sendWord(param);
            }
            sendWord(""); // end of sentence
            return readResponse();
        } catch (Exception e) {
            throw new RuntimeException("Failed to execute command: " + command + " — " + e.getMessage(), e);
        }
    }

    // ── Disconnect ─────────────────────────────────────────────────────────

    public void disconnect() {
        try {
            if (socket != null && !socket.isClosed()) {
                sendWord("/quit");
                sendWord("");
                socket.close();
            }
        } catch (Exception ignored) {}
    }

    public boolean isConnected() {
        return socket != null && socket.isConnected() && !socket.isClosed();
    }

    // ── Protocol internals ─────────────────────────────────────────────────

    private void sendWord(String word) throws IOException {
        byte[] bytes = word.getBytes(StandardCharsets.UTF_8);
        writeLength(bytes.length);
        outputStream.write(bytes);
        if (word.isEmpty()) {
            outputStream.flush();
        }
    }

    private void writeLength(int length) throws IOException {
        if (length < 0x80) {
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
                // end of sentence
                if (!current.isEmpty()) {
                    sentences.add(current);
                    current = new LinkedHashMap<>();
                }
                // if last sentence was !done or !trap, stop reading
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
            int n = inputStream.read(bytes, read, length - read);
            if (n < 0) throw new EOFException("Connection closed by MikroTik");
            read += n;
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private int readLength() throws IOException {
        int b = inputStream.read();
        if (b < 0) throw new EOFException("Connection closed");
        if ((b & 0x80) == 0x00) return b;
        if ((b & 0xC0) == 0x80) return ((b & 0x3F) << 8) | inputStream.read();
        if ((b & 0xE0) == 0xC0) return ((b & 0x1F) << 16) | (inputStream.read() << 8) | inputStream.read();
        if ((b & 0xF0) == 0xE0) return ((b & 0x0F) << 24) | (inputStream.read() << 16) | (inputStream.read() << 8) | inputStream.read();
        // 0xF0 — next 4 bytes are the length
        return (inputStream.read() << 24) | (inputStream.read() << 16) | (inputStream.read() << 8) | inputStream.read();
    }
}