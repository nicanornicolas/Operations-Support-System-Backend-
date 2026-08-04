package com.ikonex.ibs_api.radius.coa;

import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
public class RadiusCoaClient {
    public static final byte CODE_DISCONNECT_REQUEST = (byte) 40;
    public static final byte CODE_COA_REQUEST = (byte) 43;
    public static final byte CODE_DISCONNECT_ACK = (byte) 41;
    public static final byte CODE_DISCONNECT_NAK = (byte) 42;
    public static final byte CODE_COA_ACK = (byte) 44;
    public static final byte CODE_COA_NAK = (byte) 45;
    public static final int DEFAULT_COA_PORT = 3799;
    public static final int ATTR_USER_NAME = 1;
    public static final int ATTR_NAS_IP_ADDRESS = 4;
    public static final int ATTR_ACCT_SESSION_ID = 44;
    public static final int ATTR_VENDOR_SPECIFIC = 26;
    public static final int VENDOR_MIKROTIK = 14988;
    public static final int MIKROTIK_RATE_LIMIT = 8;
    public static final int MAX_PACKET_SIZE = 4096;
    public static final int SOCKET_TIMEOUT_MS = 3000;
    public static final int MAX_RETRIES = 2;

    private final AtomicInteger identifiers = new AtomicInteger();

    private byte nextIdentifier() {
        return (byte) (identifiers.getAndUpdate(value -> (value + 1) & 0xFF) & 0xFF);
    }

    private void encodeAttribute(ByteArrayOutputStream out, int type, byte[] value) {
        if (value.length > 253) {
            throw new IllegalArgumentException("RADIUS attribute value exceeds 253 bytes");
        }
        out.write(type & 0xFF);
        out.write((2 + value.length) & 0xFF);
        out.writeBytes(value);
    }

    private void encodeVendorAttribute(ByteArrayOutputStream out, int vendorId, int vendorType, byte[] value) {
        if (value.length > 247) {
            throw new IllegalArgumentException("RADIUS vendor attribute value exceeds 247 bytes");
        }
        out.write(ATTR_VENDOR_SPECIFIC);
        out.write((8 + value.length) & 0xFF);
        out.writeBytes(ByteBuffer.allocate(4).putInt(vendorId).array());
        out.write(vendorType & 0xFF);
        out.write((2 + value.length) & 0xFF);
        out.writeBytes(value);
    }

    private byte[] buildRadiusPacket(byte code, byte identifier, byte[] attributes, String sharedSecret) {
        try {
            int length = 20 + attributes.length;
            if (length > MAX_PACKET_SIZE) {
                throw new IllegalArgumentException("RADIUS packet exceeds maximum size");
            }
            byte[] packet = new byte[length];
            packet[0] = code;
            packet[1] = identifier;
            packet[2] = (byte) ((length >>> 8) & 0xFF);
            packet[3] = (byte) (length & 0xFF);
            System.arraycopy(attributes, 0, packet, 20, attributes.length);

            MessageDigest md5 = MessageDigest.getInstance("MD5");
            md5.update(packet);
            md5.update(sharedSecret.getBytes(StandardCharsets.UTF_8));
            byte[] authenticator = md5.digest();
            System.arraycopy(authenticator, 0, packet, 4, 16);
            return packet;
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to build RADIUS CoA packet", ex);
        }
    }

    private CoaResult sendUdpPacketAndParseResponse(String nasIp,
                                                    int port,
                                                    byte[] requestPacket,
                                                    byte expectedRequestCode,
                                                    byte expectedAckCode,
                                                    byte expectedNakCode) {
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try (DatagramSocket socket = new DatagramSocket()) {
                socket.setSoTimeout(SOCKET_TIMEOUT_MS);
                InetAddress address = InetAddress.getByName(nasIp);
                socket.send(new DatagramPacket(requestPacket, requestPacket.length, address, port));
                byte[] response = new byte[MAX_PACKET_SIZE];
                DatagramPacket responsePacket = new DatagramPacket(response, response.length);
                socket.receive(responsePacket);
                byte code = response[0];
                if (code == expectedAckCode) {
                    return CoaResult.ACK;
                }
                if (code == expectedNakCode) {
                    return CoaResult.NAK;
                }
                log.warn("Unexpected RADIUS dynamic authorization response code {} for request code {}", code, expectedRequestCode);
                return CoaResult.ERROR;
            } catch (SocketTimeoutException ex) {
                log.warn("RADIUS CoA attempt {} timed out for NAS {}", attempt + 1, nasIp);
            } catch (Exception ex) {
                log.warn("RADIUS CoA attempt {} failed for NAS {}: {}", attempt + 1, nasIp, ex.getMessage());
                return CoaResult.ERROR;
            }
        }
        return CoaResult.TIMEOUT;
    }

    public CoaResult disconnect(String username, InetAddress nasIp, String sharedSecret) {
        return disconnect(username, nasIp, sharedSecret, null, DEFAULT_COA_PORT);
    }

    public CoaResult disconnect(String username, InetAddress nasIp, String sharedSecret, String acctSessionId, int port) {
        ByteArrayOutputStream attributes = new ByteArrayOutputStream();
        encodeAttribute(attributes, ATTR_USER_NAME, username.getBytes(StandardCharsets.UTF_8));
        encodeAttribute(attributes, ATTR_NAS_IP_ADDRESS, nasIp.getAddress());
        if (acctSessionId != null && !acctSessionId.isBlank()) {
            encodeAttribute(attributes, ATTR_ACCT_SESSION_ID, acctSessionId.getBytes(StandardCharsets.UTF_8));
        }
        byte[] packet = buildRadiusPacket(CODE_DISCONNECT_REQUEST, nextIdentifier(), attributes.toByteArray(), sharedSecret);
        return sendUdpPacketAndParseResponse(nasIp.getHostAddress(), port, packet, CODE_DISCONNECT_REQUEST, CODE_DISCONNECT_ACK, CODE_DISCONNECT_NAK);
    }

    public CoaResult disconnect(String username, String nasIp, String sharedSecret) {
        return disconnect(username, nasIp, sharedSecret, DEFAULT_COA_PORT);
    }

    public CoaResult disconnect(String username, String nasIp, String sharedSecret, int port) {
        try {
            return disconnect(username, InetAddress.getByName(nasIp), sharedSecret, null, port);
        } catch (Exception ex) {
            log.warn("Unable to resolve NAS IP {} for CoA disconnect: {}", nasIp, ex.getMessage());
            return CoaResult.ERROR;
        }
    }

    public CoaResult changeRateLimit(String username, InetAddress nasIp, String sharedSecret, String mikrotikRateLimitValue) {
        return changeRateLimit(username, nasIp, sharedSecret, mikrotikRateLimitValue, DEFAULT_COA_PORT);
    }

    public CoaResult changeRateLimit(String username, InetAddress nasIp, String sharedSecret, String mikrotikRateLimitValue, int port) {
        ByteArrayOutputStream attributes = new ByteArrayOutputStream();
        encodeAttribute(attributes, ATTR_USER_NAME, username.getBytes(StandardCharsets.UTF_8));
        encodeAttribute(attributes, ATTR_NAS_IP_ADDRESS, nasIp.getAddress());
        encodeVendorAttribute(attributes, VENDOR_MIKROTIK, MIKROTIK_RATE_LIMIT, mikrotikRateLimitValue.getBytes(StandardCharsets.UTF_8));
        byte[] packet = buildRadiusPacket(CODE_COA_REQUEST, nextIdentifier(), attributes.toByteArray(), sharedSecret);
        return sendUdpPacketAndParseResponse(nasIp.getHostAddress(), port, packet, CODE_COA_REQUEST, CODE_COA_ACK, CODE_COA_NAK);
    }

    public CoaResult changeRateLimit(String username, String nasIp, String sharedSecret, String mikrotikRateLimitValue) {
        return changeRateLimit(username, nasIp, sharedSecret, mikrotikRateLimitValue, DEFAULT_COA_PORT);
    }

    public CoaResult changeRateLimit(String username, String nasIp, String sharedSecret, String mikrotikRateLimitValue, int port) {
        try {
            return changeRateLimit(username, InetAddress.getByName(nasIp), sharedSecret, mikrotikRateLimitValue, port);
        } catch (Exception ex) {
            log.warn("Unable to resolve NAS IP {} for CoA rate-limit update: {}", nasIp, ex.getMessage());
            return CoaResult.ERROR;
        }
    }
}
