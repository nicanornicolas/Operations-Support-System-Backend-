package com.ikonex.ibs_api.radius.service;

import com.ikonex.ibs_api.common.util.NtHashUtil;
import lombok.extern.slf4j.Slf4j;
import org.bouncycastle.crypto.digests.MD4Digest;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Service providing triple password hashing for FreeRADIUS authentication.
 * Generates Cleartext-Password, NT-Password (MS-CHAPv2), and MD5-Password (CHAP).
 */
@Slf4j
@Service
public class RadiusPasswordHashService {

    public record TriplePasswordHashes(
            String cleartextPassword,
            String ntPassword,
            String md5Password
    ) {}

    public TriplePasswordHashes generateTripleHashes(String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new IllegalArgumentException("Raw password cannot be null or empty.");
        }
        String ntHash = generateNtPasswordHash(rawPassword);
        String md5Hash = generateMd5PasswordHash(rawPassword);
        return new TriplePasswordHashes(rawPassword, ntHash, md5Hash);
    }

    public String generateNtPasswordHash(String rawPassword) {
        byte[] unicodeBytes = rawPassword.getBytes(StandardCharsets.UTF_16LE);
        byte[] ntHashBytes = md4(unicodeBytes);
        return toLowerHex(ntHashBytes);
    }

    public String generateMd5PasswordHash(String rawPassword) {
        byte[] md5HashBytes = md5(rawPassword.getBytes(StandardCharsets.UTF_8));
        return toLowerHex(md5HashBytes);
    }

    private static byte[] md4(byte[] input) {
        try {
            return MessageDigest.getInstance("MD4").digest(input);
        } catch (Exception ex) {
            MD4Digest digest = new MD4Digest();
            digest.update(input, 0, input.length);
            byte[] output = new byte[digest.getDigestSize()];
            digest.doFinal(output, 0);
            return output;
        }
    }

    private static byte[] md5(byte[] input) {
        try {
            return MessageDigest.getInstance("MD5").digest(input);
        } catch (Exception ex) {
            throw new IllegalStateException("MD5 algorithm unavailable", ex);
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
