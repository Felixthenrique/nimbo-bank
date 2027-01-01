package com.nimbo.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Test-only WebAuthn software authenticator. Creates a real P-256 key pair, builds
 * authenticatorData/clientDataJSON/attestationObject, and signs as a device would.
 *
 * <p>This is not biometric authentication or a real user credential: it verifies that the server
 * checks the challenge, origin, RP ID, flags, signature, and counter through the Yubico library.
 * Public fields let tests simulate faulty or hostile authenticators.
 */
public final class SoftwareAuthenticator {

    static final int UP = 0x01;
    static final int UV = 0x04;
    static final int AT = 0x40;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    final byte[] credentialId = new byte[32];
    final KeyPair keys;
    String origin = "http://localhost:5173";
    String rpId = "localhost";
    int flags = UP | UV;
    long counter = 0;
    byte[] userHandle;

    public SoftwareAuthenticator() throws Exception {
        new SecureRandom().nextBytes(credentialId);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        keys = generator.generateKeyPair();
    }

    public String credentialIdB64() {
        return B64.encodeToString(credentialId);
    }

    /** Response to navigator.credentials.create() in WebAuthn Level 3 JSON format. */
    public ObjectNode register(JsonNode publicKey) throws Exception {
        userHandle = Base64.getUrlDecoder().decode(publicKey.path("user").path("id").asText());
        byte[] clientData = clientData("webauthn.create", publicKey.path("challenge").asText());
        ByteArrayOutputStream auth = new ByteArrayOutputStream();
        auth.write(sha256(rpId.getBytes(StandardCharsets.UTF_8)));
        auth.write(flags | AT);
        auth.write(ByteBuffer.allocate(4).putInt((int) counter).array());
        auth.write(new byte[16]); // Zero AAGUID: no attestation.
        auth.write(ByteBuffer.allocate(2).putShort((short) credentialId.length).array());
        auth.write(credentialId);
        auth.write(coseKey());

        Map<Object, Object> attestation = new LinkedHashMap<>();
        attestation.put("fmt", "none");
        attestation.put("attStmt", Map.of());
        attestation.put("authData", auth.toByteArray());

        ObjectNode response =
                JSON.createObjectNode()
                        .put("clientDataJSON", B64.encodeToString(clientData))
                        .put("attestationObject", B64.encodeToString(Cbor.encode(attestation)));
        response.putArray("transports").add("internal");
        return credential(response);
    }

    /** Response to navigator.credentials.get(). Every call increments the counter. */
    public ObjectNode assert_(JsonNode publicKey) throws Exception {
        counter++;
        return assertWithCounter(publicKey, counter);
    }

    public ObjectNode assertWithCounter(JsonNode publicKey, long signCount) throws Exception {
        byte[] clientData = clientData("webauthn.get", publicKey.path("challenge").asText());
        ByteArrayOutputStream auth = new ByteArrayOutputStream();
        auth.write(sha256(rpId.getBytes(StandardCharsets.UTF_8)));
        auth.write(flags);
        auth.write(ByteBuffer.allocate(4).putInt((int) signCount).array());
        byte[] authData = auth.toByteArray();

        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(keys.getPrivate());
        signer.update(authData);
        signer.update(sha256(clientData));

        ObjectNode response =
                JSON.createObjectNode()
                        .put("clientDataJSON", B64.encodeToString(clientData))
                        .put("authenticatorData", B64.encodeToString(authData))
                        .put("signature", B64.encodeToString(signer.sign()))
                        .put("userHandle", B64.encodeToString(userHandle));
        return credential(response);
    }

    private ObjectNode credential(ObjectNode response) {
        ObjectNode credential =
                JSON.createObjectNode()
                        .put("id", credentialIdB64())
                        .put("rawId", credentialIdB64())
                        .put("type", "public-key")
                        .put("authenticatorAttachment", "platform");
        credential.set("response", response);
        credential.putObject("clientExtensionResults");
        return credential;
    }

    private byte[] clientData(String type, String challenge) throws Exception {
        ObjectNode data =
                JSON.createObjectNode()
                        .put("type", type)
                        .put("challenge", challenge)
                        .put("origin", origin)
                        .put("crossOrigin", false);
        return JSON.writeValueAsBytes(data);
    }

    // COSE-format public key (EC2, ES256, P-256).
    private byte[] coseKey() {
        ECPublicKey key = (ECPublicKey) keys.getPublic();
        Map<Object, Object> cose = new LinkedHashMap<>();
        cose.put(1L, 2L);
        cose.put(3L, -7L);
        cose.put(-1L, 1L);
        cose.put(-2L, unsigned32(key.getW().getAffineX()));
        cose.put(-3L, unsigned32(key.getW().getAffineY()));
        return Cbor.encode(cose);
    }

    private static byte[] unsigned32(BigInteger value) {
        byte[] raw = value.toByteArray();
        byte[] out = new byte[32];
        int length = Math.min(raw.length, 32);
        System.arraycopy(raw, raw.length - length, out, 32 - length, length);
        return out;
    }

    static byte[] sha256(byte[] data) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(data);
    }

    /** Minimal CBOR encoder supporting integers, bytes, text, and maps, sufficient for WebAuthn. */
    static final class Cbor {
        static byte[] encode(Object value) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            write(out, value);
            return out.toByteArray();
        }

        private static void write(ByteArrayOutputStream out, Object value) {
            if (value instanceof Long n) {
                if (n >= 0) {
                    head(out, 0, n);
                } else {
                    head(out, 1, -1 - n);
                }
            } else if (value instanceof byte[] bytes) {
                head(out, 2, bytes.length);
                out.writeBytes(bytes);
            } else if (value instanceof String text) {
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                head(out, 3, bytes.length);
                out.writeBytes(bytes);
            } else if (value instanceof Map<?, ?> map) {
                head(out, 5, map.size());
                map.forEach(
                        (k, v) -> {
                            write(out, k);
                            write(out, v);
                        });
            } else {
                throw new IllegalArgumentException("Unsupported CBOR value: " + value);
            }
        }

        private static void head(ByteArrayOutputStream out, int major, long length) {
            int type = major << 5;
            if (length < 24) {
                out.write(type | (int) length);
            } else if (length < 256) {
                out.write(type | 24);
                out.write((int) length);
            } else if (length < 65_536) {
                out.write(type | 25);
                out.writeBytes(ByteBuffer.allocate(2).putShort((short) length).array());
            } else {
                out.write(type | 26);
                out.writeBytes(ByteBuffer.allocate(4).putInt((int) length).array());
            }
        }
    }

    // Suppress an unused-field warning when comparing IDs in tests.
    boolean sameId(String base64Url) {
        return Arrays.equals(credentialId, Base64.getUrlDecoder().decode(base64Url));
    }
}
