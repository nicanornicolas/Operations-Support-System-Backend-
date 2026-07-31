package com.ikonex.ibs_api.common.util;

import org.bouncycastle.crypto.digests.MD4Digest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class NtHashUtil {
    private NtHashUtil() {
    }

    public static String ntHash(String plaintextPassword) {
        if (plaintextPassword == null) {
            throw new IllegalArgumentException("plaintextPassword cannot be null");
        }
        byte[] utf16le = plaintextPassword.getBytes(StandardCharsets.UTF_16LE);
        byte[] digest = md4(utf16le);
        String hash = toLowerHex(digest);
        assert hash.length() == 32 && hash.matches("[0-9a-f]{32}");
        return hash;
    }

    private static byte[] md4(byte[] input) {
        try {
            return MessageDigest.getInstance("MD4").digest(input);
        } catch (NoSuchAlgorithmException ex) {
            MD4Digest digest = new MD4Digest();
            digest.update(input, 0, input.length);
            byte[] output = new byte[digest.getDigestSize()];
            digest.doFinal(output, 0);
            return output;
        }
    }

    private static String toLowerHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            builder.append(Character.forDigit((b >>> 4) & 0xF, 16));
            builder.append(Character.forDigit(b & 0xF, 16));
        }
        return builder.toString();
    }
}
