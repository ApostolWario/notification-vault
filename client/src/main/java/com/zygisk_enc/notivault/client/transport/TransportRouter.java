package com.zygisk_enc.notivault.client.transport;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import androidx.annotation.NonNull;
import com.zygisk_enc.notivault.client.ClientConfigManager;
import com.zygisk_enc.notivault.shared.VaultCrypto;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.io.IOException;
import java.security.GeneralSecurityException;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Hybrid transport router:
 * <ol>
 *   <li>Prefers local Wi-Fi LAN (mDNS discovered server or manual LAN hint) to avoid mobile data.</li>
 *   <li>Automatically falls back to Tailnet (Tailscale IP / MagicDNS) when not on the same LAN.</li>
 * </ol>
 */
public final class TransportRouter {

    public static final class RouteResponse {
        public final String route;
        public final JSONObject body;

        public RouteResponse(@NonNull String route, @NonNull JSONObject body) {
            this.route = route;
            this.body = body;
        }
    }

    private final Context appContext;
    private final ClientConfigManager configManager;
    private final LanDiscoveryManager lanDiscovery;

    public TransportRouter(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.configManager = new ClientConfigManager(appContext);
        this.lanDiscovery = LanDiscoveryManager.getInstance(appContext);
    }

    /**
     * Returns true when the active device network is Wi-Fi (or Ethernet).
     * Note: When Tailscale VPN is active over Wi-Fi, Android may report both TRANSPORT_VPN
     * and TRANSPORT_WIFI on the underlying/active network, so we inspect all active networks.
     */
    public boolean isOnWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network active = cm.getActiveNetwork();
            if (active != null) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                if (caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                    return true;
                }
            }
            for (Network net : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(net);
                if (caps != null
                        && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    public boolean isLanTargetAvailableOnWifi() {
        if (!isOnWifi()) return false;
        if (lanDiscovery.getDiscoveredServer() != null) return true;
        return !configManager.getLanHostHint().isEmpty();
    }

    @NonNull
    public RouteResponse send(@NonNull String method,
                              @NonNull String path,
                              @NonNull String plaintextJson) throws IOException, GeneralSecurityException, JSONException {
        if (!configManager.isPaired()) {
            throw new IOException("Client is not paired with a Server");
        }
        String serverId = configManager.getServerId();
        String deviceId = configManager.getDeviceId();
        byte[] keyBytes = VaultCrypto.decodePairingKey(configManager.getPairingKeyBase64());
        int defaultPort = configManager.getPort();

        IOException lastError = null;

        // 1. Prefer LAN when connected to Wi-Fi
        if (isOnWifi()) {
            LanDiscoveryManager.DiscoveredServer discovered = lanDiscovery.getDiscoveredServer();
            if (discovered != null) {
                try {
                    JSONObject res = VaultHttpClient.sendEncrypted(
                            discovered.host,
                            discovered.port,
                            method,
                            path,
                            serverId,
                            deviceId,
                            keyBytes,
                            plaintextJson,
                            VaultProtocol.LAN_CONNECT_TIMEOUT_MS,
                            VaultProtocol.LAN_READ_TIMEOUT_MS
                    );
                    return new RouteResponse(VaultProtocol.ROUTE_LAN, res);
                } catch (IOException ioe) {
                    lastError = ioe;
                    // Discovered IP might be stale; clear so mDNS can refresh
                    lanDiscovery.clearDiscoveredServer();
                }
            }

            String lanHint = configManager.getLanHostHint();
            if (!lanHint.isEmpty() && (discovered == null || !lanHint.equals(discovered.host))) {
                try {
                    JSONObject res = VaultHttpClient.sendEncrypted(
                            lanHint,
                            defaultPort,
                            method,
                            path,
                            serverId,
                            deviceId,
                            keyBytes,
                            plaintextJson,
                            VaultProtocol.LAN_CONNECT_TIMEOUT_MS,
                            VaultProtocol.LAN_READ_TIMEOUT_MS
                    );
                    return new RouteResponse(VaultProtocol.ROUTE_LAN, res);
                } catch (IOException ioe) {
                    lastError = ioe;
                }
            }
        }

        // 2. Fallback to Tailnet (Tailscale IP / MagicDNS)
        String tailnetHost = configManager.getTailnetHost();
        if (!tailnetHost.isEmpty()) {
            try {
                JSONObject res = VaultHttpClient.sendEncrypted(
                        tailnetHost,
                        defaultPort,
                        method,
                        path,
                        serverId,
                        deviceId,
                        keyBytes,
                        plaintextJson,
                        VaultProtocol.TAILNET_CONNECT_TIMEOUT_MS,
                        VaultProtocol.TAILNET_READ_TIMEOUT_MS
                );
                return new RouteResponse(VaultProtocol.ROUTE_TAILNET, res);
            } catch (IOException ioe) {
                lastError = ioe;
            }
        }

        if (lastError != null) {
            throw lastError;
        }
        throw new IOException("No reachable LAN or Tailnet server endpoint configured");
    }
}
