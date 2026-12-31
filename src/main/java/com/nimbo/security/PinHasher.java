package com.nimbo.security;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Derives and verifies transaction PINs using PBKDF2-HMAC-SHA256.
 *
 * <p>Each PIN receives a random 16-byte salt from {@link SecureRandom}. Store each hash's iteration count with
 * it so configuration changes do not invalidate existing PINs. Plaintext PINs are never persisted; callers wipe
 * the received array after verification.
 */
final class PinHasher {

    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int SALT_BYTES = 16;
    private static final int HASH_BITS = 256;

    private final SecureRandom random = new SecureRandom();
    private final int iterations;

    PinHasher(int iterations) {
        this.iterations = iterations;
    }

    record PinHash(byte[] salt, int iterations, byte[] hash) {
    }

    PinHash hash(char[] pin) {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return new PinHash(salt, iterations, derive(pin, salt, iterations));
    }

    /** Constant-time comparison avoids revealing how many bytes of the hash matched. */
    static boolean matches(char[] pin, PinHash stored) {
        byte[] candidate = derive(pin, stored.salt(), stored.iterations());
        try {
            return MessageDigest.isEqual(candidate, stored.hash());
        } finally {
            Arrays.fill(candidate, (byte) 0);
        }
    }

    private static byte[] derive(char[] pin, byte[] salt, int iterations) {
        PBEKeySpec spec = new PBEKeySpec(pin, salt, iterations, HASH_BITS);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("PBKDF2-HMAC-SHA256 is not available in this JVM.", e);
        } finally {
            spec.clearPassword();
        }
    }
}
