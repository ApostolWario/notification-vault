package com.zygisk_enc.notivault.shared;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Immutable pairing configuration exchanged between Server and Client via a compact
 * {@code NV1:<base64url>} code.
 */
public final class PairingConfig {

    public static final String CODE_PREFIX = "NV1:";

    public final String serverId;
    public final String pairingKeyBase64;
    public final int port;
    public final String tailnetHost;
    public final String lanHostHint;
    public final String serverName;

    public PairingConfig(String serverId,
                         String pairingKeyBase64,
                         int port,
                         String tailnetHost,
                         String lanHostHint,
                         String serverName) {
        this.serverId = safeTrim(serverId);
        this.pairingKeyBase64 = safeTrim(pairingKeyBase64);
        this.port = (port > 0 && port <= 65535) ? port : VaultProtocol.DEFAULT_PORT;
        this.tailnetHost = safeTrim(tailnetHost);
        this.lanHostHint = safeTrim(lanHostHint);
        this.serverName = safeTrim(serverName);
    }

    public boolean isValid() {
        return !serverId.isEmpty()
                && !pairingKeyBase64.isEmpty()
                && port > 0
                && port <= 65535;
    }

    public String toPairingCode() {
        StringBuilder sb = new StringBuilder();
        sb.append("sid=").append(encodeValue(serverId)).append('\n');
        sb.append("key=").append(encodeValue(pairingKeyBase64)).append('\n');
        sb.append("port=").append(port).append('\n');
        sb.append("ts=").append(encodeValue(tailnetHost)).append('\n');
        sb.append("lan=").append(encodeValue(lanHostHint)).append('\n');
        sb.append("name=").append(encodeValue(serverName));
        String encoded = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(sb.toString().getBytes(StandardCharsets.UTF_8));
        return CODE_PREFIX + encoded;
    }

    public static PairingConfig fromPairingCode(String rawCode) {
        if (rawCode == null) {
            throw new IllegalArgumentException("Pairing code is null");
        }
        String trimmed = rawCode.trim();
        if (!trimmed.startsWith(CODE_PREFIX)) {
            throw new IllegalArgumentException("Pairing code must start with " + CODE_PREFIX);
        }
        String payload = trimmed.substring(CODE_PREFIX.length()).trim();
        if (payload.isEmpty()) {
            throw new IllegalArgumentException("Pairing code payload is empty");
        }

        byte[] decodedBytes;
        try {
            decodedBytes = Base64.getUrlDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Malformed base64 in pairing code", e);
        }

        String text = new String(decodedBytes, StandardCharsets.UTF_8);
        Map<String, String> fields = new LinkedHashMap<>();
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            int eq = line.indexOf('=');
            if (eq <= 0) continue;
            String k = line.substring(0, eq).trim();
            String v = decodeValue(line.substring(eq + 1));
            fields.put(k, v);
        }

        int parsedPort = VaultProtocol.DEFAULT_PORT;
        String portStr = fields.get("port");
        if (portStr != null && !portStr.isEmpty()) {
            try {
                parsedPort = Integer.parseInt(portStr.trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid port in pairing code: " + portStr, e);
            }
        }

        PairingConfig config = new PairingConfig(
                fields.get("sid"),
                fields.get("key"),
                parsedPort,
                fields.get("ts"),
                fields.get("lan"),
                fields.get("name")
        );
        if (!config.isValid()) {
            throw new IllegalArgumentException("Incomplete pairing code");
        }
        return config;
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }

    private static String encodeValue(String value) {
        if (value == null || value.isEmpty()) return "";
        return value.replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D");
    }

    private static String decodeValue(String value) {
        if (value == null || value.isEmpty()) return "";
        return value.replace("%0D", "\r").replace("%0A", "\n").replace("%25", "%");
    }
}
