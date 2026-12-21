package com.zygisk_enc.notivault.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.security.GeneralSecurityException;
import org.junit.Test;

public class VaultCryptoTest {

    @Test
    public void encryptAndDecryptRoundTripWorks() throws Exception {
        String keyB64 = VaultCrypto.generatePairingKeyBase64();
        byte[] key = VaultCrypto.decodePairingKey(keyB64);
        String aad = VaultCrypto.buildRequestAad("POST", VaultProtocol.PATH_NOTIFICATIONS, "srv-1", 1700000000000L, "nonce1");

        byte[] enc = VaultCrypto.encryptUtf8("{\"hello\":\"mundo\"}", key, aad);
        String dec = VaultCrypto.decryptUtf8(enc, key, aad);

        assertEquals("{\"hello\":\"mundo\"}", dec);
    }

    @Test
    public void differentNoncesProduceDifferentCiphertexts() throws Exception {
        byte[] key = VaultCrypto.decodePairingKey(VaultCrypto.generatePairingKeyBase64());
        String aad = "AAD";
        byte[] enc1 = VaultCrypto.encryptUtf8("same-text", key, aad);
        byte[] enc2 = VaultCrypto.encryptUtf8("same-text", key, aad);
        assertNotEquals(java.util.Base64.getEncoder().encodeToString(enc1),
                java.util.Base64.getEncoder().encodeToString(enc2));
    }

    @Test
    public void tamperedAadFailsAuthentication() throws Exception {
        byte[] key = VaultCrypto.decodePairingKey(VaultCrypto.generatePairingKeyBase64());
        byte[] enc = VaultCrypto.encryptUtf8("secret", key, "REQ|/v1/notifications|srv-1");
        try {
            VaultCrypto.decryptUtf8(enc, key, "REQ|/v1/toasts|srv-1");
            fail("Expected AEAD failure for mismatched AAD");
        } catch (GeneralSecurityException expected) {
            // expected
        }
    }

    @Test
    public void wrongKeyFailsDecryption() throws Exception {
        byte[] key1 = VaultCrypto.decodePairingKey(VaultCrypto.generatePairingKeyBase64());
        byte[] key2 = VaultCrypto.decodePairingKey(VaultCrypto.generatePairingKeyBase64());
        byte[] enc = VaultCrypto.encryptUtf8("secret", key1, "AAD");
        try {
            VaultCrypto.decryptUtf8(enc, key2, "AAD");
            fail("Expected failure with wrong key");
        } catch (GeneralSecurityException expected) {
            // expected
        }
    }

    @Test
    public void timestampReplayWindowValidationWorks() {
        long now = 1_700_000_000_000L;
        assertTrue(VaultCrypto.isTimestampWithinWindow(now, now));
        assertTrue(VaultCrypto.isTimestampWithinWindow(now - 4 * 60 * 1000L, now));
        assertFalse(VaultCrypto.isTimestampWithinWindow(now - 6 * 60 * 1000L, now));
        assertFalse(VaultCrypto.isTimestampWithinWindow(now + 6 * 60 * 1000L, now));
    }
}
