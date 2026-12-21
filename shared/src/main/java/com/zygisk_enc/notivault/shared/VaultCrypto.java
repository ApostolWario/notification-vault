package com.zygisk_enc.notivault.shared;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * End-to-end AES-256-GCM framing for LAN and Tailnet transport.
 *
 * <p>Binary envelope format:
 * {@code [1 byte version = 1][12 bytes random IV][ciphertext + 16-byte GCM authentication tag]}
 */
public final class VaultCrypto {

    public static final byte ENVELOPE_VERSION = 1;
    public static final int KEY_LENGTH_BYTES = 32; // 256-bit
    public static final int IV_LENGTH_BYTES = 12;
    public static final int GCM_TAG_BITS = 128;
    private static final int MIN_ENVELOPE_BYTES = 1 + IV_LENGTH_BYTES + (GCM_TAG_BITS / 8);

    private static final String AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private VaultCrypto() {}

    public static String generateServerId() {
        return UUID.randomUUID().toString();
    }

    public static String generateNonce() {
        byte[] bytes = new byte[12];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String generatePairingKeyBase64() {
        byte[] key = new byte[KEY_LENGTH_BYTES];
        SECURE_RANDOM.nextBytes(key);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(key);
    }

    public static byte[] decodePairingKey(String keyBase64) throws GeneralSecurityException {
        if (keyBase64 == null || keyBase64.trim().isEmpty()) {
            throw new GeneralSecurityException("Pairing key is empty");
        }
        byte[] decoded;
        try {
            String trimmed = keyBase64.trim();
            if (trimmed.contains("-") || trimmed.contains("_")) {
                decoded = Base64.getUrlDecoder().decode(trimmed);
            } else {
                decoded = Base64.getDecoder().decode(trimmed);
            }
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("Invalid base64 pairing key", e);
        }
        if (decoded.length != KEY_LENGTH_BYTES) {
            throw new GeneralSecurityException("Pairing key must be 32 bytes (256 bits)");
        }
        return decoded;
    }

    public static String buildRequestAad(String method, String path, String serverId, long timestampMs, String nonce) {
        return "REQ|"
                + (method != null ? method : "") + "|"
                + (path != null ? path : "") + "|"
                + (serverId != null ? serverId : "") + "|"
                + timestampMs + "|"
                + (nonce != null ? nonce : "");
    }

    public static String buildResponseAad(String path, String serverId, long requestTimestampMs, String nonce, int statusCode) {
        return "RES|"
                + (path != null ? path : "") + "|"
                + (serverId != null ? serverId : "") + "|"
                + requestTimestampMs + "|"
                + (nonce != null ? nonce : "") + "|"
                + statusCode;
    }

    public static boolean isTimestampWithinWindow(long requestTimestampMs, long nowMs) {
        return Math.abs(nowMs - requestTimestampMs) <= VaultProtocol.REPLAY_WINDOW_MS;
    }

    public static byte[] encryptEnvelope(byte[] plaintext, byte[] keyBytes, String aad) throws GeneralSecurityException {
        if (plaintext == null) {
            plaintext = new byte[0];
        }
        if (keyBytes == null || keyBytes.length != KEY_LENGTH_BYTES) {
            throw new GeneralSecurityException("Invalid AES-256 key");
        }
        byte[] iv = new byte[IV_LENGTH_BYTES];
        SECURE_RANDOM.nextBytes(iv);

        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        SecretKeySpec keySpec = new SecretKeySpec(keyBytes, "AES");
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, new GCMParameterSpec(GCM_TAG_BITS, iv));
        if (aad != null && !aad.isEmpty()) {
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        }
        byte[] cipherText = cipher.doFinal(plaintext);

        byte[] envelope = new byte[1 + IV_LENGTH_BYTES + cipherText.length];
        envelope[0] = ENVELOPE_VERSION;
        System.arraycopy(iv, 0, envelope, 1, IV_LENGTH_BYTES);
        System.arraycopy(cipherText, 0, envelope, 1 + IV_LENGTH_BYTES, cipherText.length);
        return envelope;
    }

    public static byte[] decryptEnvelope(byte[] envelope, byte[] keyBytes, String aad) throws GeneralSecurityException {
        if (envelope == null || envelope.length < MIN_ENVELOPE_BYTES) {
            throw new GeneralSecurityException("Encrypted envelope too short");
        }
        if (keyBytes == null || keyBytes.length != KEY_LENGTH_BYTES) {
            throw new GeneralSecurityException("Invalid AES-256 key");
        }
        if (envelope[0] != ENVELOPE_VERSION) {
            throw new GeneralSecurityException("Unsupported envelope version: " + envelope[0]);
        }

        byte[] iv = new byte[IV_LENGTH_BYTES];
        System.arraycopy(envelope, 1, iv, 0, IV_LENGTH_BYTES);

        int cipherOffset = 1 + IV_LENGTH_BYTES;
        int cipherLen = envelope.length - cipherOffset;

        Cipher cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION);
        SecretKeySpec keySpec = new SecretKeySpec(keyBytes, "AES");
        cipher.init(Cipher.DECRYPT_MODE, keySpec, new GCMParameterSpec(GCM_TAG_BITS, iv));
        if (aad != null && !aad.isEmpty()) {
            cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        }
        return cipher.doFinal(envelope, cipherOffset, cipherLen);
    }

    public static byte[] encryptUtf8(String plaintext, byte[] keyBytes, String aad) throws GeneralSecurityException {
        byte[] raw = plaintext != null ? plaintext.getBytes(StandardCharsets.UTF_8) : new byte[0];
        return encryptEnvelope(raw, keyBytes, aad);
    }

    public static String decryptUtf8(byte[] envelope, byte[] keyBytes, String aad) throws GeneralSecurityException {
        byte[] plain = decryptEnvelope(envelope, keyBytes, aad);
        return new String(plain, StandardCharsets.UTF_8);
    }
}
