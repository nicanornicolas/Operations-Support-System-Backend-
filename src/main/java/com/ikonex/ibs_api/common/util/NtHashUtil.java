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

    /**
     * MD5 hash of the plaintext password as a 32-character lowercase hex string.
     * <p>
     * This is the {@code MD5-Password} form FreeRADIUS uses for CHAP
     * authentication. Together with {@link #ntHash(String)} (MS-CHAPv2) and the
     * stored {@code Cleartext-Password} (PAP), it completes the triple-write so a
     * single provisioned user can authenticate over PAP, CHAP, and MS-CHAPv2.
     *
     * @param plaintextPassword the cleartext password/voucher code
     * @return lowercase 32-char hex MD5 digest
     * @throws IllegalArgumentException if {@code plaintextPassword} is null
     */
    public static String md5Hash(String plaintextPassword) {
        if (plaintextPassword == null) {
            throw new IllegalArgumentException("plaintextPassword cannot be null");
        }
        byte[] digest = md5(plaintextPassword.getBytes(StandardCharsets.UTF_8));
        String hash = toLowerHex(digest);
        assert hash.length() == 32 && hash.matches("[0-9a-f]{32}");
        return hash;
    }

    private static byte[] md5(byte[] input) {
        try {
            return MessageDigest.getInstance("MD5").digest(input);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("MD5 algorithm unavailable", ex);
        }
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
