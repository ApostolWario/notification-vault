package com.zygisk_enc.notivault.shared;

/**
 * Wire protocol constants shared by the NotiVault Client and Server apps.
 */
public final class VaultProtocol {

    private VaultProtocol() {}

    public static final int PROTOCOL_VERSION = 1;
    public static final int DEFAULT_PORT = 8447;

    // mDNS / NSD LAN discovery
    public static final String NSD_SERVICE_TYPE = "_notivault._tcp.";
    public static final String NSD_SERVICE_NAME_PREFIX = "NotiVault-";
    public static final String NSD_TXT_SERVER_ID = "sid";
    public static final String NSD_TXT_PROTOCOL_VERSION = "v";

    // HTTP endpoints
    public static final String PATH_HEALTH = "/v1/health";
    public static final String PATH_NOTIFICATIONS = "/v1/notifications";
    public static final String PATH_TOASTS = "/v1/toasts";
    public static final String PATH_ICON_CHECK = "/v1/icons/check";
    public static final String PATH_ICON_UPLOAD = "/v1/icons/upload";
    public static final String PATH_CATALOG = "/v1/apps/catalog";

    // HTTP headers
    public static final String HEADER_PROTOCOL_VERSION = "X-NV-Version";
    public static final String HEADER_SERVER_ID = "X-NV-Server-Id";
    public static final String HEADER_DEVICE_ID = "X-NV-Device-Id";
    public static final String HEADER_TIMESTAMP = "X-NV-Timestamp";
    public static final String HEADER_NONCE = "X-NV-Nonce";
    public static final String CONTENT_TYPE_ENCRYPTED = "application/octet-stream";

    // Transport and security limits
    public static final int MAX_BODY_BYTES = 12 * 1024 * 1024; // 12 MiB
    public static final long REPLAY_WINDOW_MS = 5 * 60 * 1000L; // +/- 5 minutes
    public static final int LAN_CONNECT_TIMEOUT_MS = 1800;
    public static final int LAN_READ_TIMEOUT_MS = 10_000;
    public static final int TAILNET_CONNECT_TIMEOUT_MS = 4500;
    public static final int TAILNET_READ_TIMEOUT_MS = 15_000;
    public static final int SERVER_SOCKET_READ_TIMEOUT_MS = 15_000;

    // Route labels
    public static final String ROUTE_LAN = "LAN";
    public static final String ROUTE_TAILNET = "TAILNET";
    public static final String ROUTE_OFFLINE = "OFFLINE";
}
