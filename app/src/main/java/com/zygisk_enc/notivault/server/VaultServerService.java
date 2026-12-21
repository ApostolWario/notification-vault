package com.zygisk_enc.notivault.server;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import com.zygisk_enc.notivault.MainActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.shared.TailnetAddressUtil;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.io.IOException;

/**
 * Foreground service hosting the NotiVault encrypted HTTP receiver on LAN + Tailnet
 * and advertising its presence on local Wi-Fi networks via mDNS ({@link NsdManager}).
 */
public class VaultServerService extends Service {

    private static final String TAG = "VaultServerService";
    private static final String CHANNEL_ID = "notivault_server_channel";
    private static final int NOTIFICATION_ID = 4201;

    public static final String ACTION_START = "com.zygisk_enc.notivault.server.START";
    public static final String ACTION_STOP = "com.zygisk_enc.notivault.server.STOP";
    public static final String ACTION_REFRESH = "com.zygisk_enc.notivault.server.REFRESH";
    public static final String BROADCAST_STATE_CHANGED = "com.zygisk_enc.notivault.server.STATE_CHANGED";

    private static volatile boolean running = false;
    private static volatile int activePort = -1;

    private ServerConfigManager configManager;
    private VaultHttpServer httpServer;
    private NsdManager nsdManager;
    private NsdManager.RegistrationListener nsdRegistrationListener;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;

    public static boolean isRunning() {
        return running;
    }

    public static int getActivePort() {
        return activePort;
    }

    public static void startServer(@NonNull Context context) {
        Intent intent = new Intent(context.getApplicationContext(), VaultServerService.class);
        intent.setAction(ACTION_START);
        ContextCompat.startForegroundService(context.getApplicationContext(), intent);
    }

    public static void stopServer(@NonNull Context context) {
        Intent intent = new Intent(context.getApplicationContext(), VaultServerService.class);
        intent.setAction(ACTION_STOP);
        context.getApplicationContext().startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        configManager = new ServerConfigManager(this);
        createNotificationChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            shutdownServer();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        startForeground(NOTIFICATION_ID, buildStatusNotification());

        if (ACTION_REFRESH.equals(action) && httpServer != null && httpServer.isRunning()) {
            int desiredPort = configManager.getPort();
            if (httpServer.getBoundPort() != desiredPort) {
                restartHttpAndMdns(desiredPort);
            } else {
                updateNotification();
                broadcastStateChanged();
            }
            return START_STICKY;
        }

        if (httpServer == null || !httpServer.isRunning()) {
            restartHttpAndMdns(configManager.getPort());
            registerNetworkCallback();
        } else {
            updateNotification();
        }
        return START_STICKY;
    }

    private void restartHttpAndMdns(int port) {
        unregisterMdns();
        if (httpServer != null) {
            httpServer.stop();
        }
        RemoteIngestProcessor processor = new RemoteIngestProcessor(this, configManager);
        httpServer = new VaultHttpServer(configManager, processor, route -> {
            updateNotification();
            broadcastStateChanged();
        });
        try {
            httpServer.start(port);
            running = true;
            activePort = httpServer.getBoundPort();
            registerMdns(activePort);
            updateNotification();
            broadcastStateChanged();
        } catch (IOException e) {
            Log.e(TAG, "Failed to start VaultHttpServer on port " + port, e);
            running = false;
            activePort = -1;
            broadcastStateChanged();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private void registerMdns(int port) {
        if (port <= 0) return;
        try {
            nsdManager = (NsdManager) getSystemService(Context.NSD_SERVICE);
            if (nsdManager == null) return;

            String shortId = configManager.getServerId();
            if (shortId.length() > 8) shortId = shortId.substring(0, 8);

            NsdServiceInfo serviceInfo = new NsdServiceInfo();
            serviceInfo.setServiceName(VaultProtocol.NSD_SERVICE_NAME_PREFIX + shortId);
            serviceInfo.setServiceType(VaultProtocol.NSD_SERVICE_TYPE);
            serviceInfo.setPort(port);
            serviceInfo.setAttribute(VaultProtocol.NSD_TXT_SERVER_ID, configManager.getServerId());
            serviceInfo.setAttribute(VaultProtocol.NSD_TXT_PROTOCOL_VERSION,
                    String.valueOf(VaultProtocol.PROTOCOL_VERSION));

            nsdRegistrationListener = new NsdManager.RegistrationListener() {
                @Override
                public void onServiceRegistered(NsdServiceInfo info) {
                    Log.i(TAG, "mDNS registered: " + info.getServiceName() + " on port " + port);
                }

                @Override
                public void onRegistrationFailed(NsdServiceInfo info, int errorCode) {
                    Log.w(TAG, "mDNS registration failed: " + errorCode);
                }

                @Override
                public void onServiceUnregistered(NsdServiceInfo info) {}

                @Override
                public void onUnregistrationFailed(NsdServiceInfo info, int errorCode) {}
            };

            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, nsdRegistrationListener);
        } catch (Exception e) {
            Log.w(TAG, "Unable to register mDNS service", e);
        }
    }

    private void unregisterMdns() {
        if (nsdManager != null && nsdRegistrationListener != null) {
            try {
                nsdManager.unregisterService(nsdRegistrationListener);
            } catch (Exception ignored) {}
        }
        nsdRegistrationListener = null;
    }

    private void registerNetworkCallback() {
        if (networkCallback != null) return;
        try {
            connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (connectivityManager == null) return;
            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    updateNotification();
                    broadcastStateChanged();
                }

                @Override
                public void onLost(@NonNull Network network) {
                    updateNotification();
                    broadcastStateChanged();
                }
            };
            connectivityManager.registerNetworkCallback(new NetworkRequest.Builder().build(), networkCallback);
        } catch (Exception ignored) {}
    }

    private void unregisterNetworkCallback() {
        if (connectivityManager != null && networkCallback != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (Exception ignored) {}
        }
        networkCallback = null;
    }

    private void shutdownServer() {
        unregisterNetworkCallback();
        unregisterMdns();
        if (httpServer != null) {
            httpServer.stop();
            httpServer = null;
        }
        running = false;
        activePort = -1;
        broadcastStateChanged();
    }

    private void broadcastStateChanged() {
        Intent i = new Intent(BROADCAST_STATE_CHANGED);
        i.setPackage(getPackageName());
        sendBroadcast(i);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                NotificationChannel channel = new NotificationChannel(
                        CHANNEL_ID,
                        getString(R.string.server_notif_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                );
                channel.setDescription(getString(R.string.server_notif_channel_desc));
                channel.setShowBadge(false);
                nm.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildStatusNotification() {
        TailnetAddressUtil.LocalAddresses addrs = TailnetAddressUtil.discoverLocalAddresses();
        int port = activePort > 0 ? activePort : configManager.getPort();
        String lan = addrs.primaryLanIp();
        String ts = addrs.primaryTailnetIp();

        StringBuilder subtitle = new StringBuilder();
        if (!lan.isEmpty()) subtitle.append("LAN ").append(lan).append(":").append(port);
        if (!ts.isEmpty()) {
            if (subtitle.length() > 0) subtitle.append(" · ");
            subtitle.append("Tailnet ").append(ts).append(":").append(port);
        }
        if (subtitle.length() == 0) {
            subtitle.append(getString(R.string.server_listening_port_only, port));
        }

        Intent openIntent = new Intent(this, ServerSettingsActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_lock)
                .setContentTitle(getString(R.string.server_notif_title))
                .setContentText(subtitle.toString())
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(pi)
                .build();
    }

    private void updateNotification() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && running) {
                nm.notify(NOTIFICATION_ID, buildStatusNotification());
            }
        } catch (Exception ignored) {}
    }

    @Override
    public void onDestroy() {
        shutdownServer();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
