package com.zygisk_enc.notivault.client.capture;

import android.accessibilityservice.AccessibilityService;
import android.content.pm.PackageManager;
import android.view.accessibility.AccessibilityEvent;
import com.zygisk_enc.notivault.client.ClientConfigManager;
import com.zygisk_enc.notivault.client.outbox.OutboxDatabase;
import com.zygisk_enc.notivault.client.outbox.OutboxEventEntity;
import com.zygisk_enc.notivault.client.sync.ClientSyncEngine;
import com.zygisk_enc.notivault.shared.VaultPayloads;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Captures on-screen Android Toast messages on the Client device and queues them for
 * delivery to the NotiVault Server.
 */
public class ClientToastListenerService extends AccessibilityService {

    private ExecutorService executor;
    private ClientConfigManager configManager;

    @Override
    public void onCreate() {
        super.onCreate();
        executor = Executors.newSingleThreadExecutor(r -> new Thread(r, "NotiVault-ClientToast"));
        configManager = new ClientConfigManager(this);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (!configManager.isCaptureEnabled()
                || !configManager.isToastsEnabled()
                || !configManager.isPaired()) {
            return;
        }

        if (event.getEventType() != AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
            return;
        }
        CharSequence className = event.getClassName();
        if (className == null) return;
        String cls = className.toString();
        if (!cls.contains("android.widget.Toast")) return;

        String packageName = event.getPackageName() != null ? event.getPackageName().toString() : "unknown";
        if (getPackageName().equals(packageName)) return;

        if (event.getText() == null || event.getText().isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (CharSequence cs : event.getText()) {
            if (cs != null) sb.append(cs).append(' ');
        }
        String toastText = sb.toString().trim();
        if (toastText.isEmpty()) return;

        final long now = System.currentTimeMillis();
        ExecutorService exec = executor;
        if (exec == null || exec.isShutdown()) return;
        exec.execute(() -> {
            try {
                String eventId = UUID.randomUUID().toString();
                String appName = resolveAppName(packageName);
                VaultPayloads.ToastEvent payload = new VaultPayloads.ToastEvent(
                        eventId,
                        configManager.getDeviceId(),
                        configManager.getDeviceName(),
                        packageName,
                        appName,
                        toastText,
                        now,
                        0
                );
                OutboxEventEntity outbox = new OutboxEventEntity(
                        eventId,
                        OutboxEventEntity.TYPE_TOAST,
                        payload.toJsonString(),
                        null,
                        false,
                        packageName,
                        0,
                        now
                );
                OutboxDatabase.getInstance(this).outboxDao().insert(outbox);
                ClientSyncEngine.getInstance(this).broadcastUpdated();
                ClientSyncEngine.getInstance(this).triggerSyncNow();
            } catch (Exception ignored) {}
        });
    }

    private String resolveAppName(String packageName) {
        try {
            PackageManager pm = getPackageManager();
            CharSequence label = pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0));
            return (label != null && label.length() > 0) ? label.toString() : packageName;
        } catch (Exception e) {
            return packageName;
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executor != null) executor.shutdown();
    }
}
