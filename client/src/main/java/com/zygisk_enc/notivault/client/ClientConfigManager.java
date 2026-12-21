package com.zygisk_enc.notivault.client;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import androidx.annotation.NonNull;
import com.zygisk_enc.notivault.shared.PairingConfig;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.util.UUID;

/**
 * Stores pairing credentials, LAN/Tailnet endpoints, capture switches,
 * data-saving preferences, and live sync telemetry for the Client app.
 */
public final class ClientConfigManager {

    private static final String PREFS_NAME = "notivault_client_config";
    private static final String PREFS_ICON_STAMPS = "notivault_client_uploaded_icons";

    private static final String KEY_SERVER_ID = "server_id";
    private static final String KEY_PAIRING_KEY = "pairing_key_b64";
    private static final String KEY_SERVER_PORT = "server_port";
    private static final String KEY_TAILNET_HOST = "tailnet_host";
    private static final String KEY_LAN_HOST_HINT = "lan_host_hint";
    private static final String KEY_SERVER_NAME = "server_name";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_DEVICE_NAME = "device_name";

    private static final String KEY_CAPTURE_ENABLED = "capture_enabled";
    private static final String KEY_TOASTS_ENABLED = "toasts_enabled";
    private static final String KEY_SEND_MEDIA = "send_media";
    private static final String KEY_MEDIA_WIFI_ONLY = "media_wifi_only";

    private static final String KEY_LAST_ROUTE = "last_route";
    private static final String KEY_LAST_SYNC_MS = "last_sync_ms";
    private static final String KEY_LAST_ERROR = "last_error";
    private static final String KEY_SENT_COUNT = "sent_count";
    private static final String KEY_THEME_COLOR = "theme_color";
    private static final String KEY_PITCH_BLACK = "pitch_black";

    private final SharedPreferences prefs;
    private final SharedPreferences iconStampPrefs;

    public ClientConfigManager(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        this.prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.iconStampPrefs = appCtx.getSharedPreferences(PREFS_ICON_STAMPS, Context.MODE_PRIVATE);
        ensureDeviceId();
    }

    private void ensureDeviceId() {
        String id = prefs.getString(KEY_DEVICE_ID, null);
        if (id == null || id.isEmpty()) {
            prefs.edit().putString(KEY_DEVICE_ID, UUID.randomUUID().toString()).apply();
        }
    }

    public void applyPairingConfig(@NonNull PairingConfig config) {
        prefs.edit()
                .putString(KEY_SERVER_ID, config.serverId)
                .putString(KEY_PAIRING_KEY, config.pairingKeyBase64)
                .putInt(KEY_SERVER_PORT, config.port)
                .putString(KEY_TAILNET_HOST, config.tailnetHost)
                .putString(KEY_LAN_HOST_HINT, config.lanHostHint)
                .putString(KEY_SERVER_NAME, config.serverName)
                .putString(KEY_LAST_ERROR, "")
                .apply();
        // Reset uploaded icon cache when pairing with a new server/key
        iconStampPrefs.edit().clear().apply();
    }

    public boolean isPaired() {
        return !getServerId().isEmpty() && !getPairingKeyBase64().isEmpty();
    }

    @NonNull
    public String getServerId() {
        return prefs.getString(KEY_SERVER_ID, "");
    }

    @NonNull
    public String getPairingKeyBase64() {
        return prefs.getString(KEY_PAIRING_KEY, "");
    }

    public int getPort() {
        int port = prefs.getInt(KEY_SERVER_PORT, VaultProtocol.DEFAULT_PORT);
        return (port > 0 && port <= 65535) ? port : VaultProtocol.DEFAULT_PORT;
    }

    public void setPort(int port) {
        if (port > 0 && port <= 65535) {
            prefs.edit().putInt(KEY_SERVER_PORT, port).apply();
        }
    }

    @NonNull
    public String getTailnetHost() {
        return prefs.getString(KEY_TAILNET_HOST, "");
    }

    public void setTailnetHost(String host) {
        prefs.edit().putString(KEY_TAILNET_HOST, host != null ? host.trim() : "").apply();
    }

    @NonNull
    public String getLanHostHint() {
        return prefs.getString(KEY_LAN_HOST_HINT, "");
    }

    public void setLanHostHint(String host) {
        prefs.edit().putString(KEY_LAN_HOST_HINT, host != null ? host.trim() : "").apply();
    }

    @NonNull
    public String getServerName() {
        String name = prefs.getString(KEY_SERVER_NAME, "");
        return name.isEmpty() ? "NotiVault Server" : name;
    }

    @NonNull
    public String getDeviceId() {
        ensureDeviceId();
        return prefs.getString(KEY_DEVICE_ID, "");
    }

    @NonNull
    public String getDeviceName() {
        String saved = prefs.getString(KEY_DEVICE_NAME, null);
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        String model = Build.MODEL != null ? Build.MODEL.trim() : "Android Client";
        return model.isEmpty() ? "Android Client" : model;
    }

    public void setDeviceName(String name) {
        if (name != null && !name.trim().isEmpty()) {
            prefs.edit().putString(KEY_DEVICE_NAME, name.trim()).apply();
        }
    }

    public boolean isCaptureEnabled() {
        return prefs.getBoolean(KEY_CAPTURE_ENABLED, true);
    }

    public void setCaptureEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_CAPTURE_ENABLED, enabled).apply();
    }

    public boolean isToastsEnabled() {
        return prefs.getBoolean(KEY_TOASTS_ENABLED, true);
    }

    public void setToastsEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_TOASTS_ENABLED, enabled).apply();
    }

    public boolean isSendMediaEnabled() {
        return prefs.getBoolean(KEY_SEND_MEDIA, true);
    }

    public void setSendMediaEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SEND_MEDIA, enabled).apply();
    }

    public boolean isMediaWifiOnly() {
        return prefs.getBoolean(KEY_MEDIA_WIFI_ONLY, true);
    }

    public void setMediaWifiOnly(boolean wifiOnly) {
        prefs.edit().putBoolean(KEY_MEDIA_WIFI_ONLY, wifiOnly).apply();
    }

    public void recordSuccess(String route, boolean incrementSent) {
        SharedPreferences.Editor editor = prefs.edit()
                .putString(KEY_LAST_ROUTE, route != null ? route : VaultProtocol.ROUTE_OFFLINE)
                .putLong(KEY_LAST_SYNC_MS, System.currentTimeMillis())
                .putString(KEY_LAST_ERROR, "");
        if (incrementSent) {
            editor.putLong(KEY_SENT_COUNT, prefs.getLong(KEY_SENT_COUNT, 0L) + 1L);
        }
        editor.apply();
    }

    public void recordError(String message) {
        prefs.edit()
                .putString(KEY_LAST_ROUTE, VaultProtocol.ROUTE_OFFLINE)
                .putString(KEY_LAST_ERROR, message != null ? message : "Unknown error")
                .apply();
    }

    @NonNull
    public String getLastRoute() {
        return prefs.getString(KEY_LAST_ROUTE, VaultProtocol.ROUTE_OFFLINE);
    }

    public long getLastSyncMs() {
        return prefs.getLong(KEY_LAST_SYNC_MS, 0L);
    }

    @NonNull
    public String getLastError() {
        return prefs.getString(KEY_LAST_ERROR, "");
    }

    public long getSentCount() {
        return prefs.getLong(KEY_SENT_COUNT, 0L);
    }

    public boolean isIconStampUploaded(@NonNull String cacheKey, @NonNull String stamp) {
        if (stamp.isEmpty()) return false;
        return stamp.equals(iconStampPrefs.getString(cacheKey, null));
    }

    public void markIconStampUploaded(@NonNull String cacheKey, @NonNull String stamp) {
        if (!stamp.isEmpty()) {
            iconStampPrefs.edit().putString(cacheKey, stamp).apply();
        }
    }

    @NonNull
    public String getThemeColor() {
        return prefs.getString(KEY_THEME_COLOR, "grey");
    }

    public void setThemeColor(@NonNull String color) {
        prefs.edit().putString(KEY_THEME_COLOR, color).apply();
    }

    public boolean isPitchBlack() {
        return prefs.getBoolean(KEY_PITCH_BLACK, false);
    }

    public void setPitchBlack(boolean enabled) {
        prefs.edit().putBoolean(KEY_PITCH_BLACK, enabled).apply();
    }
}
