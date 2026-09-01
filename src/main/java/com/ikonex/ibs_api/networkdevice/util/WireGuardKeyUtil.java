package com.ikonex.ibs_api.networkdevice.util;

import org.bouncycastle.crypto.generators.X25519KeyPairGenerator;
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters;
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters;
import org.bouncycastle.crypto.params.X25519PublicKeyParameters;

import java.security.SecureRandom;
import java.util.Base64;

public final class WireGuardKeyUtil {
    private WireGuardKeyUtil() {}
    public record KeyPair(String privateKey, String publicKey) {}
    public static KeyPair generateKeyPair() {
        X25519KeyPairGenerator generator = new X25519KeyPairGenerator();
        generator.init(new X25519KeyGenerationParameters(new SecureRandom()));
        var pair = generator.generateKeyPair();
        return new KeyPair(Base64.getEncoder().encodeToString(((X25519PrivateKeyParameters) pair.getPrivate()).getEncoded()),
                Base64.getEncoder().encodeToString(((X25519PublicKeyParameters) pair.getPublic()).getEncoded()));
    }
}
