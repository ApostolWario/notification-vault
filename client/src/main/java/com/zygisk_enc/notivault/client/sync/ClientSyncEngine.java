package com.zygisk_enc.notivault.client.sync;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.work.BackoffPolicy;
import androidx.work.Constraints;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import com.zygisk_enc.notivault.client.ClientConfigManager;
import com.zygisk_enc.notivault.client.outbox.OutboxDao;
import com.zygisk_enc.notivault.client.outbox.OutboxDatabase;
import com.zygisk_enc.notivault.client.outbox.OutboxEventEntity;
import com.zygisk_enc.notivault.client.transport.TransportRouter;
import com.zygisk_enc.notivault.shared.VaultPayloads;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Reliable FIFO outbox drainer with LAN-first / Tailnet-fallback routing,
 * Wi-Fi-only media deferral, deduplicated icon uploads, and app catalog sync.
 */
public final class ClientSyncEngine {

    private static final String TAG = "ClientSyncEngine";
    private static final String UNIQUE_WORK_NAME = "notivault_client_outbox_sync";
    private static final int BATCH_SIZE = 20;
    private static final int MAX_RETRIES_BEFORE_CAP = 8;

    public static final String BROADCAST_SYNC_UPDATED = "com.zygisk_enc.notivault.client.SYNC_UPDATED";

    public interface HealthCallback {
        void onResult(boolean ok, String serverName, String route, String errorMessage);
    }

    public interface CatalogCallback {
        void onResult(boolean ok, int count, String route, String errorMessage);
    }

    private static volatile ClientSyncEngine instance;

    private final Context appContext;
    private final ClientConfigManager configManager;
    private final TransportRouter router;
    private final ExecutorService syncExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "NotiVault-ClientSync"));
    private final AtomicBoolean draining = new AtomicBoolean(false);

    private ClientSyncEngine(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.configManager = new ClientConfigManager(appContext);
        this.router = new TransportRouter(appContext);
    }

    public static ClientSyncEngine getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (ClientSyncEngine.class) {
                if (instance == null) {
                    instance = new ClientSyncEngine(context);
                }
            }
        }
        return instance;
    }

    public void triggerSyncNow() {
        if (!configManager.isPaired()) return;
        syncExecutor.execute(this::drainOutboxSync);
    }

    public void resetBackoffsAndSyncNow() {
        if (!configManager.isPaired()) return;
        syncExecutor.execute(() -> {
            OutboxDatabase.getInstance(appContext).outboxDao().resetAllBackoffs();
            drainOutboxSync();
        });
    }

    public void scheduleBackgroundRetry() {
        try {
            Constraints constraints = new Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build();
            OneTimeWorkRequest req = new OneTimeWorkRequest.Builder(OutboxSyncWorker.class)
                    .setConstraints(constraints)
                    .setInitialDelay(15, TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build();
            WorkManager.getInstance(appContext)
                    .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.KEEP, req);
        } catch (Exception e) {
            Log.w(TAG, "Failed scheduling OutboxSyncWorker", e);
        }
    }

    /**
     * Synchronously drains ready events from the local outbox. Returns true if queue is completely clear.
     */
    public boolean drainOutboxSync() {
        if (!configManager.isPaired()) {
            return true;
        }
        if (!draining.compareAndSet(false, true)) {
            return false;
        }
        try {
            OutboxDao dao = OutboxDatabase.getInstance(appContext).outboxDao();
            boolean allowMediaNow = !configManager.isMediaWifiOnly() || router.isOnWifi();

            while (true) {
                long now = System.currentTimeMillis();
                List<OutboxEventEntity> batch = dao.getReadyBatch(now, allowMediaNow ? 1 : 0, BATCH_SIZE);
                if (batch == null || batch.isEmpty()) {
                    break;
                }

                for (OutboxEventEntity item : batch) {
                    boolean delivered = deliverSingleEvent(item);
                    if (delivered) {
                        deleteMediaFiles(item.mediaFilePaths);
                        dao.deleteById(item.id);
                    } else {
                        int nextRetry = item.retryCount + 1;
                        long delayMs = computeBackoffMs(nextRetry);
                        dao.markRetry(item.id, nextRetry, System.currentTimeMillis() + delayMs);
                        scheduleBackgroundRetry();
                        broadcastUpdated();
                        return false;
                    }
                }
                broadcastUpdated();
            }

            int remaining = dao.getPendingCountSync();
            if (remaining > 0) {
                scheduleBackgroundRetry();
            }
            broadcastUpdated();
            return remaining == 0;
        } finally {
            draining.set(false);
        }
    }

    private boolean deliverSingleEvent(@NonNull OutboxEventEntity item) {
        try {
            String path;
            String bodyJson = item.payloadJson;

            if (item.eventType == OutboxEventEntity.TYPE_NOTIFICATION) {
                path = VaultProtocol.PATH_NOTIFICATIONS;
                if (item.hasMedia && item.mediaFilePaths != null && !item.mediaFilePaths.isEmpty()) {
                    JSONObject obj = new JSONObject(bodyJson);
                    JSONArray imgs = loadMediaFilesAsBase64(item.mediaFilePaths);
                    if (imgs.length() > 0) {
                        obj.put("imagesBase64", imgs);
                    }
                    bodyJson = obj.toString();
                }
            } else if (item.eventType == OutboxEventEntity.TYPE_TOAST) {
                path = VaultProtocol.PATH_TOASTS;
            } else {
                return true;
            }

            TransportRouter.RouteResponse res = router.send("POST", path, bodyJson);
            configManager.recordSuccess(res.route, true);

            // Best-effort icon sync for the event's app (deduplicated by stamp)
            if (item.packageName != null && !item.packageName.isEmpty()) {
                maybeSyncIcon(item.packageName, item.userId);
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "Delivery failed for event " + item.eventId + ": " + e.getMessage());
            configManager.recordError(e.getMessage());
            return false;
        }
    }

    private void maybeSyncIcon(@NonNull String packageName, int userId) {
        try {
            String stamp = ClientIconHelper.getIconStamp(appContext, packageName, userId);
            if (stamp.isEmpty()) return;
            String cacheKey = ClientIconHelper.makeCacheKey(packageName, userId);
            if (configManager.isIconStampUploaded(cacheKey, stamp)) {
                return;
            }

            VaultPayloads.IconCheckRequest checkReq = new VaultPayloads.IconCheckRequest(packageName, userId, stamp);
            TransportRouter.RouteResponse checkRes = router.send(
                    "POST", VaultProtocol.PATH_ICON_CHECK, checkReq.toJsonString());
            if (checkRes.body.optBoolean("hasIcon", false)) {
                configManager.markIconStampUploaded(cacheKey, stamp);
                return;
            }

            byte[] webpBytes = ClientIconHelper.renderIconWebp(appContext, packageName);
            if (webpBytes == null || webpBytes.length == 0) return;

            String b64 = Base64.getEncoder().encodeToString(webpBytes);
            VaultPayloads.IconUploadRequest uploadReq = new VaultPayloads.IconUploadRequest(packageName, userId, stamp, b64);
            TransportRouter.RouteResponse uploadRes = router.send(
                    "PUT", VaultProtocol.PATH_ICON_UPLOAD, uploadReq.toJsonString());
            if (uploadRes.body.optBoolean("saved", false)) {
                configManager.markIconStampUploaded(cacheKey, stamp);
            }
        } catch (Exception ignored) {
            // Icon sync is best-effort; it will retry on next notification from this app.
        }
    }

    public void testConnection(@NonNull HealthCallback callback) {
        syncExecutor.execute(() -> {
            try {
                TransportRouter.RouteResponse res = router.send("POST", VaultProtocol.PATH_HEALTH, "{}");
                String serverName = res.body.optString("serverName", configManager.getServerName());
                configManager.recordSuccess(res.route, false);
                broadcastUpdated();
                callback.onResult(true, serverName, res.route, null);
            } catch (Exception e) {
                configManager.recordError(e.getMessage());
                broadcastUpdated();
                callback.onResult(false, "", VaultProtocol.ROUTE_OFFLINE, e.getMessage());
            }
        });
    }

    public void syncInstalledAppCatalog(@Nullable CatalogCallback callback) {
        syncExecutor.execute(() -> {
            try {
                PackageManager pm = appContext.getPackageManager();
                String selfPkg = appContext.getPackageName();
                List<PackageInfo> packages = pm.getInstalledPackages(0);
                List<VaultPayloads.CatalogAppItem> items = new ArrayList<>();
                if (packages != null) {
                    for (PackageInfo pkgInfo : packages) {
                        if (pkgInfo == null || pkgInfo.applicationInfo == null) continue;
                        String pkg = pkgInfo.packageName;
                        if (pkg == null || pkg.isEmpty() || pkg.equals(selfPkg)) continue;

                        ApplicationInfo info = pkgInfo.applicationInfo;
                        boolean isSystem = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                                || (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                        String label;
                        try {
                            CharSequence cs = info.loadLabel(pm);
                            label = (cs != null && cs.length() > 0) ? cs.toString() : pkg;
                        } catch (Exception e) {
                            label = pkg;
                        }
                        String stamp = ClientIconHelper.getIconStamp(appContext, pkg, 0);
                        items.add(new VaultPayloads.CatalogAppItem(pkg, label, isSystem, false, 0, stamp));
                    }
                }

                VaultPayloads.AppCatalogSync payload = new VaultPayloads.AppCatalogSync(
                        configManager.getDeviceId(),
                        configManager.getDeviceName(),
                        items
                );
                TransportRouter.RouteResponse res = router.send(
                        "POST", VaultProtocol.PATH_CATALOG, payload.toJsonString());
                configManager.recordSuccess(res.route, false);
                broadcastUpdated();
                if (callback != null) {
                    callback.onResult(true, items.size(), res.route, null);
                }
            } catch (Exception e) {
                configManager.recordError(e.getMessage());
                broadcastUpdated();
                if (callback != null) {
                    callback.onResult(false, 0, VaultProtocol.ROUTE_OFFLINE, e.getMessage());
                }
            }
        });
    }

    private JSONArray loadMediaFilesAsBase64(@NonNull String pipePaths) {
        JSONArray arr = new JSONArray();
        String[] parts = pipePaths.split("\\|");
        for (String p : parts) {
            String trimmed = p.trim();
            if (trimmed.isEmpty()) continue;
            File f = new File(trimmed);
            if (!f.exists() || f.length() <= 0) continue;
            try (FileInputStream fis = new FileInputStream(f);
                 ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) != -1) {
                    baos.write(buf, 0, n);
                }
                arr.put(Base64.getEncoder().encodeToString(baos.toByteArray()));
            } catch (Exception ignored) {}
        }
        return arr;
    }

    private void deleteMediaFiles(@Nullable String pipePaths) {
        if (pipePaths == null || pipePaths.isEmpty()) return;
        String[] parts = pipePaths.split("\\|");
        for (String p : parts) {
            String trimmed = p.trim();
            if (trimmed.isEmpty()) continue;
            try {
                File f = new File(trimmed);
                if (f.exists()) f.delete();
            } catch (Exception ignored) {}
        }
    }

    private static long computeBackoffMs(int retryCount) {
        int exp = Math.min(retryCount, MAX_RETRIES_BEFORE_CAP);
        return Math.min(15 * 60 * 1000L, 5_000L * (1L << Math.min(exp, 7)));
    }

    public void broadcastUpdated() {
        Intent i = new Intent(BROADCAST_SYNC_UPDATED);
        i.setPackage(appContext.getPackageName());
        appContext.sendBroadcast(i);
    }
}
