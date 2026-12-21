package com.zygisk_enc.notivault.server;

import android.util.Log;
import androidx.annotation.NonNull;
import com.zygisk_enc.notivault.shared.TailnetAddressUtil;
import com.zygisk_enc.notivault.shared.VaultCrypto;
import com.zygisk_enc.notivault.shared.VaultPayloads;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * Embedded HTTP/1.1 server for NotiVault Server.
 *
 * <p>Security properties:
 * <ul>
 *   <li>Only accepts peer connections from RFC 1918 LAN, Tailscale CGNAT/ULA, or loopback.</li>
 *   <li>Requires AES-256-GCM authenticated envelopes with matching {@code serverId}, AAD, and
 *       replay-window timestamp + nonce tracking on every route.</li>
 *   <li>Enforces strict body size ({@link VaultProtocol#MAX_BODY_BYTES}) and socket timeouts.</li>
 * </ul>
 */
public final class VaultHttpServer {

    private static final String TAG = "VaultHttpServer";
    private static final int MAX_HEADER_LINE_BYTES = 8192;
    private static final int MAX_HEADERS = 64;
    private static final int MAX_NONCE_CACHE_SIZE = 4096;

    public interface StatusListener {
        void onEventProcessed(String route);
    }

    private final ServerConfigManager configManager;
    private final RemoteIngestProcessor processor;
    private final StatusListener statusListener;
    private final ConcurrentHashMap<String, Long> seenNonces = new ConcurrentHashMap<>();

    private volatile boolean running = false;
    private ServerSocket serverSocket;
    private Thread acceptThread;
    private ExecutorService workerPool;

    public VaultHttpServer(@NonNull ServerConfigManager configManager,
                           @NonNull RemoteIngestProcessor processor,
                           StatusListener statusListener) {
        this.configManager = configManager;
        this.processor = processor;
        this.statusListener = statusListener;
    }

    public synchronized void start(int port) throws IOException {
        if (running) return;
        serverSocket = new ServerSocket(port);
        serverSocket.setReuseAddress(true);
        workerPool = Executors.newFixedThreadPool(4, r -> {
            Thread t = new Thread(r, "NotiVault-HttpWorker");
            return t;
        });
        running = true;
        acceptThread = new Thread(this::acceptLoop, "NotiVault-HttpAccept");
        acceptThread.start();
    }

    public synchronized void stop() {
        running = false;
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {}
            serverSocket = null;
        }
        if (workerPool != null) {
            workerPool.shutdownNow();
            workerPool = null;
        }
        acceptThread = null;
    }

    public boolean isRunning() {
        return running && serverSocket != null && !serverSocket.isClosed();
    }

    public int getBoundPort() {
        ServerSocket ss = serverSocket;
        return (ss != null && !ss.isClosed()) ? ss.getLocalPort() : -1;
    }

    private void acceptLoop() {
        while (running) {
            try {
                ServerSocket ss = serverSocket;
                if (ss == null || ss.isClosed()) break;
                Socket client = ss.accept();
                ExecutorService pool = workerPool;
                if (pool != null && !pool.isShutdown()) {
                    pool.execute(() -> handleClient(client));
                } else {
                    closeQuietly(client);
                }
            } catch (SocketException se) {
                if (running) {
                    Log.w(TAG, "Socket accept error", se);
                }
                break;
            } catch (Throwable t) {
                if (running) {
                    Log.w(TAG, "Accept loop error", t);
                }
            }
        }
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket) {
            s.setSoTimeout(VaultProtocol.SERVER_SOCKET_READ_TIMEOUT_MS);

            InetAddress remoteAddr = s.getInetAddress();
            if (!TailnetAddressUtil.isAllowedPeerAddress(remoteAddr)) {
                writePlainResponse(s.getOutputStream(), 403, "Forbidden");
                return;
            }
            String route = TailnetAddressUtil.classifyRoute(remoteAddr);

            BufferedInputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) {
                return;
            }
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                writePlainResponse(out, 400, "Bad Request");
                return;
            }
            String method = parts[0].trim().toUpperCase(Locale.ROOT);
            String fullTarget = parts[1].trim();
            int queryIdx = fullTarget.indexOf('?');
            String path = queryIdx >= 0 ? fullTarget.substring(0, queryIdx) : fullTarget;

            Map<String, String> headers = new HashMap<>();
            int headerCount = 0;
            while (headerCount < MAX_HEADERS) {
                String line = readLine(in);
                if (line == null || line.isEmpty()) break;
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String v = line.substring(colon + 1).trim();
                    headers.put(k, v);
                }
                headerCount++;
            }

            int contentLength = 0;
            String clHeader = headers.get("content-length");
            if (clHeader != null) {
                try {
                    contentLength = Integer.parseInt(clHeader);
                } catch (NumberFormatException e) {
                    writePlainResponse(out, 400, "Invalid Content-Length");
                    return;
                }
            }
            if (contentLength < 0 || contentLength > VaultProtocol.MAX_BODY_BYTES) {
                writePlainResponse(out, 413, "Payload Too Large");
                return;
            }

            byte[] rawBody = readExact(in, contentLength);
            if (rawBody == null) {
                writePlainResponse(out, 400, "Incomplete Body");
                return;
            }

            // Validate protocol headers & E2E envelope
            String reqServerId = headers.get(VaultProtocol.HEADER_SERVER_ID.toLowerCase(Locale.ROOT));
            String reqTimestampStr = headers.get(VaultProtocol.HEADER_TIMESTAMP.toLowerCase(Locale.ROOT));
            String reqNonce = headers.get(VaultProtocol.HEADER_NONCE.toLowerCase(Locale.ROOT));
            String expectedServerId = configManager.getServerId();

            if (reqServerId == null || !reqServerId.equals(expectedServerId)
                    || reqTimestampStr == null || reqNonce == null || reqNonce.isEmpty()) {
                writePlainResponse(out, 401, "Unauthorized");
                return;
            }

            long reqTimestamp;
            try {
                reqTimestamp = Long.parseLong(reqTimestampStr);
            } catch (NumberFormatException e) {
                writePlainResponse(out, 400, "Invalid Timestamp");
                return;
            }

            long now = System.currentTimeMillis();
            if (!VaultCrypto.isTimestampWithinWindow(reqTimestamp, now)) {
                writePlainResponse(out, 401, "Timestamp Expired");
                return;
            }
            if (!registerNonce(reqNonce, now)) {
                writePlainResponse(out, 409, "Replay Detected");
                return;
            }

            byte[] keyBytes;
            String decryptedJson;
            try {
                keyBytes = VaultCrypto.decodePairingKey(configManager.getPairingKeyBase64());
                String reqAad = VaultCrypto.buildRequestAad(method, path, expectedServerId, reqTimestamp, reqNonce);
                decryptedJson = VaultCrypto.decryptUtf8(rawBody, keyBytes, reqAad);
            } catch (GeneralSecurityException gse) {
                writePlainResponse(out, 401, "Authentication Failed");
                return;
            }

            // Route dispatch
            JSONObject responseObj;
            int statusCode = 200;
            try {
                if ("POST".equals(method) && VaultProtocol.PATH_HEALTH.equals(path)) {
                    responseObj = processor.handleHealth();
                } else if ("POST".equals(method) && VaultProtocol.PATH_NOTIFICATIONS.equals(path)) {
                    VaultPayloads.NotificationEvent event = VaultPayloads.NotificationEvent.fromJsonString(decryptedJson);
                    responseObj = processor.handleNotification(event, route);
                    notifyProcessed(route);
                } else if ("POST".equals(method) && VaultProtocol.PATH_TOASTS.equals(path)) {
                    VaultPayloads.ToastEvent event = VaultPayloads.ToastEvent.fromJsonString(decryptedJson);
                    responseObj = processor.handleToast(event, route);
                    notifyProcessed(route);
                } else if ("POST".equals(method) && VaultProtocol.PATH_ICON_CHECK.equals(path)) {
                    responseObj = processor.handleIconCheck(VaultPayloads.IconCheckRequest.fromJsonString(decryptedJson));
                } else if ("PUT".equals(method) && VaultProtocol.PATH_ICON_UPLOAD.equals(path)) {
                    responseObj = processor.handleIconUpload(VaultPayloads.IconUploadRequest.fromJsonString(decryptedJson));
                } else if ("POST".equals(method) && VaultProtocol.PATH_CATALOG.equals(path)) {
                    responseObj = processor.handleCatalogSync(VaultPayloads.AppCatalogSync.fromJsonString(decryptedJson), route);
                    notifyProcessed(route);
                } else {
                    writePlainResponse(out, 404, "Not Found");
                    return;
                }
            } catch (Exception ex) {
                Log.w(TAG, "Error handling route " + path, ex);
                statusCode = 400;
                responseObj = new JSONObject();
                try {
                    responseObj.put("error", "Bad payload");
                } catch (Exception ignored) {}
            }

            try {
                String resAad = VaultCrypto.buildResponseAad(path, expectedServerId, reqTimestamp, reqNonce, statusCode);
                byte[] encryptedResponse = VaultCrypto.encryptUtf8(responseObj.toString(), keyBytes, resAad);
                writeEncryptedResponse(out, statusCode, encryptedResponse);
            } catch (GeneralSecurityException gse) {
                writePlainResponse(out, 500, "Internal Error");
            }
        } catch (IOException ignored) {
        }
    }

    private void notifyProcessed(String route) {
        if (statusListener != null) {
            try {
                statusListener.onEventProcessed(route);
            } catch (Exception ignored) {}
        }
    }

    private boolean registerNonce(String nonce, long nowMs) {
        if (seenNonces.size() > MAX_NONCE_CACHE_SIZE) {
            long cutoff = nowMs - VaultProtocol.REPLAY_WINDOW_MS;
            Iterator<Map.Entry<String, Long>> it = seenNonces.entrySet().iterator();
            while (it.hasNext()) {
                if (it.next().getValue() < cutoff) {
                    it.remove();
                }
            }
        }
        return seenNonces.putIfAbsent(nonce, nowMs) == null;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(128);
        int b;
        int count = 0;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') {
                baos.write(b);
                if (++count > MAX_HEADER_LINE_BYTES) {
                    throw new IOException("Header line too long");
                }
            }
        }
        if (b == -1 && baos.size() == 0) return null;
        return baos.toString(StandardCharsets.UTF_8.name());
    }

    private static byte[] readExact(InputStream in, int length) throws IOException {
        if (length == 0) return new byte[0];
        byte[] buf = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(buf, offset, length - offset);
            if (read < 0) return null;
            offset += read;
        }
        return buf;
    }

    private static void writeEncryptedResponse(OutputStream out, int statusCode, byte[] body) throws IOException {
        String reason = reasonPhrase(statusCode);
        String header = "HTTP/1.1 " + statusCode + " " + reason + "\r\n"
                + "Content-Type: " + VaultProtocol.CONTENT_TYPE_ENCRYPTED + "\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static void writePlainResponse(OutputStream out, int statusCode, String message) throws IOException {
        byte[] body = (message != null ? message : "").getBytes(StandardCharsets.UTF_8);
        String header = "HTTP/1.1 " + statusCode + " " + reasonPhrase(statusCode) + "\r\n"
                + "Content-Type: text/plain; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(header.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static String reasonPhrase(int code) {
        switch (code) {
            case 200: return "OK";
            case 400: return "Bad Request";
            case 401: return "Unauthorized";
            case 403: return "Forbidden";
            case 404: return "Not Found";
            case 409: return "Conflict";
            case 413: return "Payload Too Large";
            default: return "Internal Server Error";
        }
    }

    private static void closeQuietly(Socket socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {}
        }
    }
}
