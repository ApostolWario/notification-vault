package com.zygisk_enc.notivault.shared;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;

public class VaultPayloadsTest {

    @Test
    public void notificationEventRoundTripPreservesUnicodeAndMedia() {
        VaultPayloads.NotificationEvent original = new VaultPayloads.NotificationEvent(
                "evt-1",
                "dev-1",
                "Mi Teléfono \"Principal\"",
                "com.whatsapp",
                "WhatsApp",
                "Ana",
                "Hola\n¿Cómo estás? 📷",
                "Ana: Hola\n¿Cómo estás? 📷",
                1700000001234L,
                10,
                "{\"channelId\":\"msg\",\"isOngoing\":false}",
                Arrays.asList("AAAA", "BBBB"),
                "12345:67:10"
        );

        String json = original.toJsonString();
        VaultPayloads.NotificationEvent parsed = VaultPayloads.NotificationEvent.fromJsonString(json);

        assertEquals(original.eventId, parsed.eventId);
        assertEquals(original.deviceName, parsed.deviceName);
        assertEquals(original.packageName, parsed.packageName);
        assertEquals(original.title, parsed.title);
        assertEquals(original.text, parsed.text);
        assertEquals(original.bigText, parsed.bigText);
        assertEquals(original.timestamp, parsed.timestamp);
        assertEquals(original.userId, parsed.userId);
        assertEquals(original.metadataJson, parsed.metadataJson);
        assertEquals(2, parsed.imagesBase64.size());
        assertEquals("AAAA", parsed.imagesBase64.get(0));
        assertEquals(original.iconStamp, parsed.iconStamp);
    }

    @Test
    public void catalogSyncRoundTripWorks() {
        VaultPayloads.AppCatalogSync sync = new VaultPayloads.AppCatalogSync(
                "dev-2",
                "Pixel",
                Collections.singletonList(new VaultPayloads.CatalogAppItem(
                        "org.telegram.messenger", "Telegram", false, false, 0, "99:1:0"))
        );

        VaultPayloads.AppCatalogSync parsed = VaultPayloads.AppCatalogSync.fromJsonString(sync.toJsonString());
        assertEquals("dev-2", parsed.deviceId);
        assertEquals(1, parsed.apps.size());
        assertEquals("org.telegram.messenger", parsed.apps.get(0).packageName);
        assertTrue(!parsed.apps.get(0).isSystem);
    }
}
