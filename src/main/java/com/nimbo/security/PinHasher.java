package com.nimbo.security;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Deriva e confere o PIN de movimentação com PBKDF2-HMAC-SHA256.
 *
 * <p>Cada PIN ganha um salt aleatório de 16 bytes do {@link SecureRandom}. O número de iterações
 * fica guardado junto do hash, então mudar a configuração não invalida PINs já cadastrados.
 * O PIN em texto nunca é guardado; o array recebido é apagado pelo chamador.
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

    /** Comparação em tempo constante: não revela quantos bytes do hash coincidiram. */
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
