package com.zygisk_enc.notivault.server;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import androidx.annotation.NonNull;
import com.zygisk_enc.notivault.shared.PairingConfig;
import com.zygisk_enc.notivault.shared.TailnetAddressUtil;
import com.zygisk_enc.notivault.shared.VaultCrypto;
import com.zygisk_enc.notivault.shared.VaultProtocol;

/**
 * Manages server identity, E2E pairing key, port, lifecycle flags, and live sync telemetry.
 */
public final class ServerConfigManager {

    private static final String PREFS_NAME = "notivault_server_config";
    private static final String KEY_SERVER_ID = "server_id";
    private static final String KEY_PAIRING_KEY = "pairing_key_b64";
    private static final String KEY_PORT = "server_port";
    private static final String KEY_SERVER_ENABLED = "server_enabled";
    private static final String KEY_AUTO_START = "server_auto_start";
    private static final String KEY_SERVER_NAME = "server_name";
    private static final String KEY_TAILNET_OVERRIDE = "tailnet_host_override";

    private static final String KEY_LAST_CLIENT_NAME = "last_client_name";
    private static final String KEY_LAST_ROUTE = "last_route";
    private static final String KEY_LAST_RECEIVED_MS = "last_received_ms";
    private static final String KEY_TOTAL_RECEIVED = "total_received_count";

    private final SharedPreferences prefs;

    public ServerConfigManager(@NonNull Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        ensureIdentityInitialized();
    }

    private void ensureIdentityInitialized() {
        String id = prefs.getString(KEY_SERVER_ID, null);
        String key = prefs.getString(KEY_PAIRING_KEY, null);
        if (id == null || id.isEmpty() || key == null || key.isEmpty()) {
            SharedPreferences.Editor editor = prefs.edit();
            if (id == null || id.isEmpty()) {
                editor.putString(KEY_SERVER_ID, VaultCrypto.generateServerId());
            }
            if (key == null || key.isEmpty()) {
                editor.putString(KEY_PAIRING_KEY, VaultCrypto.generatePairingKeyBase64());
            }
            editor.apply();
        }
    }

    @NonNull
    public String getServerId() {
        ensureIdentityInitialized();
        return prefs.getString(KEY_SERVER_ID, "");
    }

    @NonNull
    public String getPairingKeyBase64() {
        ensureIdentityInitialized();
        return prefs.getString(KEY_PAIRING_KEY, "");
    }

    @NonNull
    public String regeneratePairingKey() {
        String next = VaultCrypto.generatePairingKeyBase64();
        prefs.edit().putString(KEY_PAIRING_KEY, next).apply();
        return next;
    }

    public int getPort() {
        int port = prefs.getInt(KEY_PORT, VaultProtocol.DEFAULT_PORT);
        return (port >= 1024 && port <= 65535) ? port : VaultProtocol.DEFAULT_PORT;
    }

    public void setPort(int port) {
        if (port >= 1024 && port <= 65535) {
            prefs.edit().putInt(KEY_PORT, port).apply();
        }
    }

    public boolean isServerEnabled() {
        return prefs.getBoolean(KEY_SERVER_ENABLED, true);
    }

    public void setServerEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_SERVER_ENABLED, enabled).apply();
    }

    public boolean isAutoStartEnabled() {
        return prefs.getBoolean(KEY_AUTO_START, true);
    }

    public void setAutoStartEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_AUTO_START, enabled).apply();
    }

    @NonNull
    public String getServerName() {
        String saved = prefs.getString(KEY_SERVER_NAME, null);
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        String model = Build.MODEL != null ? Build.MODEL.trim() : "NotiVault Server";
        return model.isEmpty() ? "NotiVault Server" : model;
    }

    public void setServerName(String name) {
        if (name != null && !name.trim().isEmpty()) {
            prefs.edit().putString(KEY_SERVER_NAME, name.trim()).apply();
        }
    }

    @NonNull
    public String getTailnetHostOverride() {
        return prefs.getString(KEY_TAILNET_OVERRIDE, "");
    }

    public void setTailnetHostOverride(String host) {
        prefs.edit().putString(KEY_TAILNET_OVERRIDE, host != null ? host.trim() : "").apply();
    }

    @NonNull
    public PairingConfig buildCurrentPairingConfig() {
        TailnetAddressUtil.LocalAddresses addrs = TailnetAddressUtil.discoverLocalAddresses();
        String tailnetHost = getTailnetHostOverride();
        if (tailnetHost.isEmpty()) {
            tailnetHost = addrs.primaryTailnetIp();
        }
        String lanHint = addrs.primaryLanIp();
        return new PairingConfig(
                getServerId(),
                getPairingKeyBase64(),
                getPort(),
                tailnetHost,
                lanHint,
                getServerName()
        );
    }

    public void recordEventReceived(String clientName, String route) {
        long count = prefs.getLong(KEY_TOTAL_RECEIVED, 0L) + 1L;
        prefs.edit()
                .putString(KEY_LAST_CLIENT_NAME, clientName != null ? clientName : "")
                .putString(KEY_LAST_ROUTE, route != null ? route : "")
                .putLong(KEY_LAST_RECEIVED_MS, System.currentTimeMillis())
                .putLong(KEY_TOTAL_RECEIVED, count)
                .apply();
    }

    @NonNull
    public String getLastClientName() {
        return prefs.getString(KEY_LAST_CLIENT_NAME, "");
    }

    @NonNull
    public String getLastRoute() {
        return prefs.getString(KEY_LAST_ROUTE, "");
    }

    public long getLastReceivedAtMs() {
        return prefs.getLong(KEY_LAST_RECEIVED_MS, 0L);
    }

    public long getTotalReceivedCount() {
        return prefs.getLong(KEY_TOTAL_RECEIVED, 0L);
    }
}
