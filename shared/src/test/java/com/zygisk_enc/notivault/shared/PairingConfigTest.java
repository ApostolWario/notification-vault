package com.zygisk_enc.notivault.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

public class PairingConfigTest {

    @Test
    public void pairingCodeRoundTripPreservesFields() {
        String key = VaultCrypto.generatePairingKeyBase64();
        PairingConfig original = new PairingConfig(
                "srv-abc-123",
                key,
                8447,
                "100.88.12.34",
                "192.168.1.50",
                "Pixel Server"
        );

        String code = original.toPairingCode();
        assertTrue(code.startsWith(PairingConfig.CODE_PREFIX));

        PairingConfig parsed = PairingConfig.fromPairingCode(code);
        assertEquals(original.serverId, parsed.serverId);
        assertEquals(original.pairingKeyBase64, parsed.pairingKeyBase64);
        assertEquals(original.port, parsed.port);
        assertEquals(original.tailnetHost, parsed.tailnetHost);
        assertEquals(original.lanHostHint, parsed.lanHostHint);
        assertEquals(original.serverName, parsed.serverName);
    }

    @Test
    public void invalidPrefixIsRejected() {
        try {
            PairingConfig.fromPairingCode("BAD:12345");
            fail("Expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
    }
}
