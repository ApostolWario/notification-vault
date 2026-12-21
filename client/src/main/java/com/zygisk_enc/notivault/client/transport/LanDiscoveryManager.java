package com.zygisk_enc.notivault.client.transport;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.zygisk_enc.notivault.client.ClientConfigManager;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Discovers the paired NotiVault Server on the local Wi-Fi network via mDNS ({@link NsdManager})
 * and refreshes discovery automatically whenever Wi-Fi connectivity changes.
 */
public final class LanDiscoveryManager {

    private static final String TAG = "LanDiscoveryManager";

    public static final class DiscoveredServer {
        public final String host;
        public final int port;
        public final String serverId;
        public final long discoveredAtMs;

        public DiscoveredServer(@NonNull String host, int port, @NonNull String serverId, long discoveredAtMs) {
            this.host = host;
            this.port = port;
            this.serverId = serverId;
            this.discoveredAtMs = discoveredAtMs;
        }
    }

    public interface Listener {
        void onLanServerUpdated(@Nullable DiscoveredServer server);
        void onWifiAvailable();
    }

    private static volatile LanDiscoveryManager instance;

    private final Context appContext;
    private final ClientConfigManager configManager;
    private final AtomicBoolean discovering = new AtomicBoolean(false);
    private final Object lock = new Object();

    private volatile DiscoveredServer discoveredServer;
    private volatile Listener listener;

    private NsdManager nsdManager;
    private NsdManager.DiscoveryListener discoveryListener;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback wifiCallback;

    private LanDiscoveryManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.configManager = new ClientConfigManager(appContext);
    }

    public static LanDiscoveryManager getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (LanDiscoveryManager.class) {
                if (instance == null) {
                    instance = new LanDiscoveryManager(context);
                }
            }
        }
        return instance;
    }

    public void setListener(@Nullable Listener listener) {
        this.listener = listener;
    }

    @Nullable
    public DiscoveredServer getDiscoveredServer() {
        DiscoveredServer current = discoveredServer;
        if (current == null) return null;
        String pairedId = configManager.getServerId();
        if (pairedId.isEmpty() || !pairedId.equals(current.serverId)) {
            return null;
        }
        return current;
    }

    public void clearDiscoveredServer() {
        discoveredServer = null;
        notifyUpdated(null);
    }

    public void start() {
        registerWifiCallback();
        restartDiscovery();
    }

    public void restartDiscovery() {
        stopDiscoveryOnly();
        if (!configManager.isPaired()) {
            return;
        }
        try {
            nsdManager = (NsdManager) appContext.getSystemService(Context.NSD_SERVICE);
            if (nsdManager == null) return;

            discoveryListener = new NsdManager.DiscoveryListener() {
                @Override
                public void onDiscoveryStarted(String regType) {
                    discovering.set(true);
                }

                @Override
                public void onServiceFound(NsdServiceInfo serviceInfo) {
                    if (serviceInfo == null) return;
                    String type = serviceInfo.getServiceType();
                    if (type == null || !type.contains("_notivault")) return;
                    resolveService(serviceInfo);
                }

                @Override
                public void onServiceLost(NsdServiceInfo serviceInfo) {
                    DiscoveredServer cur = discoveredServer;
                    if (cur != null && serviceInfo != null
                            && serviceInfo.getServiceName() != null
                            && serviceInfo.getServiceName().startsWith(VaultProtocol.NSD_SERVICE_NAME_PREFIX)) {
                        discoveredServer = null;
                        notifyUpdated(null);
                    }
                }

                @Override
                public void onDiscoveryStopped(String serviceType) {
                    discovering.set(false);
                }

                @Override
                public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                    discovering.set(false);
                    Log.w(TAG, "mDNS start discovery failed: " + errorCode);
                }

                @Override
                public void onStopDiscoveryFailed(String serviceType, int errorCode) {
                    discovering.set(false);
                }
            };

            nsdManager.discoverServices(
                    VaultProtocol.NSD_SERVICE_TYPE,
                    NsdManager.PROTOCOL_DNS_SD,
                    discoveryListener);
        } catch (Exception e) {
            Log.w(TAG, "Failed to start mDNS discovery", e);
        }
    }

    @SuppressWarnings("deprecation")
    private void resolveService(@NonNull NsdServiceInfo serviceInfo) {
        NsdManager mgr = nsdManager;
        if (mgr == null) return;
        try {
            mgr.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo info, int errorCode) {
                    Log.w(TAG, "mDNS resolve failed: " + errorCode);
                }

                @Override
                public void onServiceResolved(NsdServiceInfo resolved) {
                    if (resolved == null) return;
                    InetAddress host = resolved.getHost();
                    int port = resolved.getPort();
                    if (host == null || port <= 0) return;

                    // Prefer IPv4 host string
                    if (!(host instanceof Inet4Address)) {
                        String hostStr = host.getHostAddress();
                        if (hostStr == null || hostStr.isEmpty()) return;
                    }

                    String expectedServerId = configManager.getServerId();
                    if (expectedServerId.isEmpty()) return;

                    Map<String, byte[]> attrs = resolved.getAttributes();
                    String advertisedSid = null;
                    if (attrs != null) {
                        byte[] sidBytes = attrs.get(VaultProtocol.NSD_TXT_SERVER_ID);
                        if (sidBytes != null) {
                            advertisedSid = new String(sidBytes, StandardCharsets.UTF_8).trim();
                        }
                    }

                    if (!expectedServerId.equals(advertisedSid)) {
                        return;
                    }

                    String ip = host.getHostAddress();
                    if (ip == null || ip.isEmpty()) return;

                    DiscoveredServer found = new DiscoveredServer(ip, port, advertisedSid, System.currentTimeMillis());
                    discoveredServer = found;
                    Log.i(TAG, "Discovered paired NotiVault Server on LAN: " + ip + ":" + port);
                    notifyUpdated(found);
                }
            });
        } catch (Exception ignored) {}
    }

    private void registerWifiCallback() {
        synchronized (lock) {
            if (wifiCallback != null) return;
            try {
                connectivityManager = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (connectivityManager == null) return;

                NetworkRequest request = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .build();

                wifiCallback = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(@NonNull Network network) {
                        restartDiscovery();
                        Listener l = listener;
                        if (l != null) {
                            l.onWifiAvailable();
                        }
                    }

                    @Override
                    public void onLost(@NonNull Network network) {
                        discoveredServer = null;
                        notifyUpdated(null);
                    }
                };
                connectivityManager.registerNetworkCallback(request, wifiCallback);
            } catch (Exception ignored) {}
        }
    }

    private void stopDiscoveryOnly() {
        NsdManager mgr = nsdManager;
        NsdManager.DiscoveryListener l = discoveryListener;
        discoveryListener = null;
        if (mgr != null && l != null && discovering.getAndSet(false)) {
            try {
                mgr.stopServiceDiscovery(l);
            } catch (Exception ignored) {}
        }
    }

    private void notifyUpdated(@Nullable DiscoveredServer server) {
        Listener l = listener;
        if (l != null) {
            try {
                l.onLanServerUpdated(server);
            } catch (Exception ignored) {}
        }
    }
}
