package com.zygisk_enc.notivault.client.transport;

import androidx.annotation.NonNull;
import com.zygisk_enc.notivault.shared.VaultCrypto;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.GeneralSecurityException;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Sends AES-256-GCM encrypted HTTP/1.1 requests to the NotiVault Server and verifies
 * the server's encrypted response envelope.
 */
public final class VaultHttpClient {

    private VaultHttpClient() {}

    @NonNull
    public static JSONObject sendEncrypted(@NonNull String host,
                                           int port,
                                           @NonNull String method,
                                           @NonNull String path,
                                           @NonNull String serverId,
                                           @NonNull String deviceId,
                                           @NonNull byte[] keyBytes,
                                           @NonNull String plaintextJson,
                                           int connectTimeoutMs,
                                           int readTimeoutMs) throws IOException, GeneralSecurityException, JSONException {
        long timestampMs = System.currentTimeMillis();
        String nonce = VaultCrypto.generateNonce();
        String reqAad = VaultCrypto.buildRequestAad(method, path, serverId, timestampMs, nonce);
        byte[] encryptedBody = VaultCrypto.encryptUtf8(plaintextJson, keyBytes, reqAad);

        String formattedHost = host.contains(":") && !host.startsWith("[") ? ("[" + host + "]") : host;
        URL url = new URL("http://" + formattedHost + ":" + port + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setDoOutput(true);
            conn.setDoInput(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("Content-Type", VaultProtocol.CONTENT_TYPE_ENCRYPTED);
            conn.setRequestProperty(VaultProtocol.HEADER_PROTOCOL_VERSION,
                    String.valueOf(VaultProtocol.PROTOCOL_VERSION));
            conn.setRequestProperty(VaultProtocol.HEADER_SERVER_ID, serverId);
            conn.setRequestProperty(VaultProtocol.HEADER_DEVICE_ID, deviceId);
            conn.setRequestProperty(VaultProtocol.HEADER_TIMESTAMP, String.valueOf(timestampMs));
            conn.setRequestProperty(VaultProtocol.HEADER_NONCE, nonce);
            conn.setFixedLengthStreamingMode(encryptedBody.length);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(encryptedBody);
                os.flush();
            }

            int statusCode = conn.getResponseCode();
            InputStream stream = (statusCode >= 200 && statusCode < 300)
                    ? conn.getInputStream()
                    : conn.getErrorStream();
            byte[] responseBytes = readAllBytes(stream);

            if (statusCode < 200 || statusCode >= 300) {
                throw new IOException("Server returned HTTP " + statusCode);
            }

            String resAad = VaultCrypto.buildResponseAad(path, serverId, timestampMs, nonce, statusCode);
            String plainResponse = VaultCrypto.decryptUtf8(responseBytes, keyBytes, resAad);
            return new JSONObject(plainResponse);
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        try (InputStream is = in; ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            int total = 0;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > VaultProtocol.MAX_BODY_BYTES) {
                    throw new IOException("Response exceeds max allowed size");
                }
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }
}
