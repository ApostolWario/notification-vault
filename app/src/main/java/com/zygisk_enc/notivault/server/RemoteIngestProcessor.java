package com.zygisk_enc.notivault.server;

import android.content.Context;
import android.util.Log;
import androidx.annotation.NonNull;
import com.zygisk_enc.notivault.database.AppDatabase;
import com.zygisk_enc.notivault.database.AppRuleEntity;
import com.zygisk_enc.notivault.database.NotificationEntity;
import com.zygisk_enc.notivault.database.ToastEntity;
import com.zygisk_enc.notivault.shared.VaultPayloads;
import com.zygisk_enc.notivault.util.AppIconLoader;
import com.zygisk_enc.notivault.util.AppRuleDecision;
import com.zygisk_enc.notivault.util.AutoDeleteDialogHelper;
import com.zygisk_enc.notivault.util.EncryptionHelper;
import com.zygisk_enc.notivault.util.InstalledAppsRepository;
import com.zygisk_enc.notivault.util.MetadataHelper;
import com.zygisk_enc.notivault.util.PreferenceUtil;
import com.zygisk_enc.notivault.widget.WidgetHelper;
import java.io.File;
import java.io.FileInputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Processes authenticated payloads received from remote Client devices, applying all
 * server-side App Rules, deduplication, photo session coalescing, local encryption,
 * Room insertion, icon persistence, and catalog synchronization.
 */
public final class RemoteIngestProcessor {

    private static final String TAG = "RemoteIngestProcessor";
    private static final long AUTO_DELETE_INTERVAL_MS = 24 * 60 * 60 * 1000L;

    private static final ExecutorService MAINTENANCE_EXECUTOR =
            Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "NotiVault-ServerMaintenance");
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });

    private final Context appContext;
    private final ServerConfigManager configManager;
    private final Object ingestLock = new Object();
    private volatile boolean autoDeleteRunning = false;

    public RemoteIngestProcessor(@NonNull Context context, @NonNull ServerConfigManager configManager) {
        this.appContext = context.getApplicationContext();
        this.configManager = configManager;
    }

    @NonNull
    public JSONObject handleHealth() throws JSONException {
        return new JSONObject(VaultPayloads.buildHealthResponseJson(
                configManager.getServerId(),
                configManager.getServerName(),
                PreferenceUtil.isCaptureEnabled(appContext)
        ));
    }

    @NonNull
    public JSONObject handleNotification(@NonNull VaultPayloads.NotificationEvent event, @NonNull String route) throws JSONException {
        if (event.packageName.isEmpty()) {
            return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, false, false, true));
        }

        // Server-side pause toggle ("Capture Enabled" acts as accepting incoming events)
        if (!PreferenceUtil.isCaptureEnabled(appContext)) {
            return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, false, false, true));
        }

        synchronized (ingestLock) {
            AppDatabase db = AppDatabase.getInstance(appContext);

            // 1. Idempotency check by remoteEventId
            if (!event.eventId.isEmpty()
                    && db.notificationDao().countByRemoteEventIdSync(event.eventId) > 0) {
                return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, true, true, false));
            }

            // 2. Evaluate App Capture Rules strictly on the Server
            AppRuleEntity rule = db.appRuleDao().getRuleSync(event.packageName);
            if (rule != null) {
                String content = (event.title + " " + event.text + " "
                        + (event.bigText != null ? event.bigText : "")).trim();
                AppRuleDecision.RuleMetadata ruleMeta = null;
                if (!rule.blockAll && rule.isRuleEnabled
                        && AppRuleDecision.hasMetadataFilters(rule.blockKeywords, rule.allowKeywords)) {
                    ruleMeta = MetadataHelper.parseForRule(event.metadataJson, event.userId);
                }
                if (AppRuleDecision.shouldSkip(rule.blockAll, rule.isRuleEnabled,
                        rule.blockKeywords, rule.allowKeywords, content, ruleMeta)) {
                    configManager.recordEventReceived(event.deviceName, route);
                    return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, false, false, true));
                }
            }

            // 3. Decode incoming JPEG attachments if media capture is enabled on Server
            boolean captureMediaForApp = PreferenceUtil.isMediaCaptureEnabledForApp(appContext, event.packageName);
            List<byte[]> incomingPlainByteList = new ArrayList<>();
            if (captureMediaForApp && !event.imagesBase64.isEmpty()) {
                for (String b64 : event.imagesBase64) {
                    try {
                        byte[] decoded = Base64.getDecoder().decode(b64);
                        if (decoded.length > 0) {
                            incomingPlainByteList.add(decoded);
                        }
                    } catch (IllegalArgumentException ignored) {}
                }
            }

            // 4. Deduplication & 15s photo session coalescing (same semantics as local NotiVaultService)
            NotificationEntity lastNotif = db.notificationDao()
                    .getLastNotificationForPackage(event.packageName, event.userId);
            boolean pkgMatches = lastNotif != null
                    && event.packageName.equals(lastNotif.packageName)
                    && lastNotif.userId == event.userId;

            List<byte[]> newImagesToSave = new ArrayList<>();
            for (byte[] b : incomingPlainByteList) {
                if (lastNotif != null && pkgMatches && lastNotif.imagePath != null
                        && isDuplicateImage(b, lastNotif.imagePath)) {
                    continue;
                }
                newImagesToSave.add(b);
            }

            boolean isDuplicate = false;
            boolean isPhotoSessionCoalesced = false;
            boolean isIncomingImage = !incomingPlainByteList.isEmpty();
            boolean lastIsImage = lastNotif != null && pkgMatches
                    && lastNotif.imagePath != null && !lastNotif.imagePath.isEmpty();
            boolean isMediaEvent = isIncomingImage
                    || isPhotoMessageText(event.text)
                    || isPhotoMessageText(event.bigText);

            if (lastNotif != null && pkgMatches) {
                String lastTitle = EncryptionHelper.decrypt(lastNotif.title);
                String lastText = EncryptionHelper.decrypt(lastNotif.text);
                boolean titleMatches = event.title.equals(lastTitle != null ? lastTitle : "");
                boolean textMatches = event.text.equals(lastText != null ? lastText : "");
                boolean photoTimeMatches = Math.abs(event.timestamp - lastNotif.timestamp) <= 15 * 1000L;
                boolean lastIsPhotoPlaceholder = (lastNotif.imagePath == null || lastNotif.imagePath.isEmpty())
                        && isPhotoMessageText(lastText);

                if (captureMediaForApp && (lastIsImage || lastIsPhotoPlaceholder)
                        && titleMatches && photoTimeMatches && (isIncomingImage || isMediaEvent)) {
                    String updatedImagePath = lastNotif.imagePath;
                    for (byte[] newBytes : newImagesToSave) {
                        String savedPath = saveEncryptedBytesToFile(newBytes, event.packageName);
                        if (savedPath != null) {
                            if (updatedImagePath == null || updatedImagePath.isEmpty()) {
                                updatedImagePath = savedPath;
                            } else if (!updatedImagePath.contains(savedPath)) {
                                updatedImagePath = updatedImagePath + "|" + savedPath;
                            }
                        }
                    }
                    int newCount = (updatedImagePath != null && !updatedImagePath.isEmpty())
                            ? updatedImagePath.split("\\|").length : 1;

                    String displayText;
                    if (event.bigText != null && !isGenericPhotoText(event.bigText)) {
                        displayText = event.bigText;
                    } else if (!isGenericPhotoText(event.text)) {
                        displayText = event.text;
                    } else {
                        displayText = (newCount > 1 ? "📷 " + newCount + " photos" : "📷 Photo");
                    }

                    db.notificationDao().updatePhotoSession(
                            lastNotif.id, displayText, displayText, event.timestamp, updatedImagePath, newCount);
                    isPhotoSessionCoalesced = true;
                } else if (!isIncomingImage && !lastIsImage && !isMediaEvent && titleMatches && textMatches) {
                    if (Math.abs(event.timestamp - lastNotif.timestamp) <= 1500L) {
                        configManager.recordEventReceived(event.deviceName, route);
                        return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, true, true, false));
                    }
                    if (PreferenceUtil.isDuplicateStackingEnabledForApp(appContext, event.packageName)) {
                        isDuplicate = true;
                        db.notificationDao().updateDuplicate(
                                lastNotif.id, lastNotif.duplicateCount + 1, event.timestamp);
                    }
                }
            }

            if (!isDuplicate && !isPhotoSessionCoalesced) {
                String resolvedAppName = !event.appName.isEmpty() ? event.appName : event.packageName;
                NotificationEntity entity = new NotificationEntity(
                        event.packageName,
                        resolvedAppName,
                        event.title,
                        event.text,
                        event.bigText,
                        event.timestamp
                );
                entity.userId = event.userId;
                entity.remoteEventId = event.eventId.isEmpty() ? null : event.eventId;
                entity.sourceDeviceId = event.deviceId.isEmpty() ? null : event.deviceId;
                entity.sourceDeviceName = event.deviceName.isEmpty() ? null : event.deviceName;
                if (PreferenceUtil.isExtendedMetadataEnabled(appContext) && event.metadataJson != null) {
                    entity.metadata = event.metadataJson;
                }

                if (!newImagesToSave.isEmpty()) {
                    StringBuilder imagePathsBuilder = new StringBuilder();
                    for (byte[] b : newImagesToSave) {
                        String savedPath = saveEncryptedBytesToFile(b, event.packageName);
                        if (savedPath != null) {
                            if (imagePathsBuilder.length() > 0) imagePathsBuilder.append("|");
                            imagePathsBuilder.append(savedPath);
                        }
                    }
                    if (imagePathsBuilder.length() > 0) {
                        entity.imagePath = imagePathsBuilder.toString();
                        int photoCount = entity.imagePath.split("\\|").length;
                        if (photoCount > 1) {
                            entity.duplicateCount = photoCount;
                        }
                        if (isGenericPhotoText(event.text)
                                && (event.bigText == null || isGenericPhotoText(event.bigText))) {
                            String caption = (photoCount > 1 ? "📷 " + photoCount + " photos" : "📷 Photo");
                            entity.text = caption;
                            entity.bigText = caption;
                        }
                    }
                }
                db.notificationDao().insert(entity);
            }

            configManager.recordEventReceived(event.deviceName, route);
            maybeRunAutoDelete(db);
            WidgetHelper.requestWidgetUpdate(appContext);
            return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, true, isDuplicate || isPhotoSessionCoalesced, false));
        }
    }

    @NonNull
    public JSONObject handleToast(@NonNull VaultPayloads.ToastEvent event, @NonNull String route) throws JSONException {
        if (event.packageName.isEmpty() || event.text.isEmpty()) {
            return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, false, false, true));
        }
        if (!PreferenceUtil.isCaptureEnabled(appContext)) {
            return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, false, false, true));
        }

        synchronized (ingestLock) {
            AppDatabase db = AppDatabase.getInstance(appContext);
            if (!event.eventId.isEmpty()
                    && db.toastDao().countByRemoteEventIdSync(event.eventId) > 0) {
                return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, true, true, false));
            }

            AppRuleEntity rule = db.appRuleDao().getRuleSync(event.packageName);
            if (rule != null && AppRuleDecision.shouldSkip(
                    rule.blockAll, rule.isRuleEnabled, rule.blockKeywords, rule.allowKeywords, event.text)) {
                configManager.recordEventReceived(event.deviceName, route);
                return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, false, false, true));
            }

            ToastEntity lastToast = db.toastDao().getLastToastForPackageSync(event.packageName);
            boolean pkgMatches = lastToast != null && event.packageName.equals(lastToast.packageName);
            boolean isDuplicate = false;

            if (lastToast != null && pkgMatches) {
                String lastDecrypted = EncryptionHelper.decrypt(lastToast.text);
                if (event.text.equals(lastDecrypted)) {
                    if (Math.abs(event.timestamp - lastToast.timestamp) <= 1500L) {
                        configManager.recordEventReceived(event.deviceName, route);
                        return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, true, true, false));
                    }
                    if (PreferenceUtil.isDuplicateStackingEnabledForApp(appContext, event.packageName)) {
                        isDuplicate = true;
                        int newCount = Math.max(1, lastToast.duplicateCount) + 1;
                        db.toastDao().updateDuplicate(lastToast.id, newCount, event.timestamp);
                    }
                }
            }

            if (!isDuplicate) {
                String resolvedName = !event.appName.isEmpty() ? event.appName : event.packageName;
                ToastEntity toast = new ToastEntity(event.packageName, resolvedName, event.text, event.timestamp);
                toast.userId = event.userId;
                toast.duplicateCount = 1;
                toast.remoteEventId = event.eventId.isEmpty() ? null : event.eventId;
                toast.sourceDeviceId = event.deviceId.isEmpty() ? null : event.deviceId;
                toast.sourceDeviceName = event.deviceName.isEmpty() ? null : event.deviceName;
                db.toastDao().insert(toast);
            }

            configManager.recordEventReceived(event.deviceName, route);
            WidgetHelper.requestWidgetUpdate(appContext);
            return new JSONObject(VaultPayloads.buildAckResponseJson(event.eventId, true, isDuplicate, false));
        }
    }

    @NonNull
    public JSONObject handleIconCheck(@NonNull VaultPayloads.IconCheckRequest req) throws JSONException {
        boolean hasIcon = AppIconLoader.getInstance(appContext)
                .hasCachedIcon(req.packageName, req.userId, req.iconStamp);
        JSONObject res = new JSONObject();
        res.put("hasIcon", hasIcon);
        return res;
    }

    @NonNull
    public JSONObject handleIconUpload(@NonNull VaultPayloads.IconUploadRequest req) throws JSONException {
        boolean saved = false;
        if (!req.packageName.isEmpty() && !req.webpBase64.isEmpty()) {
            try {
                byte[] bytes = Base64.getDecoder().decode(req.webpBase64);
                saved = AppIconLoader.getInstance(appContext)
                        .saveRemoteIcon(req.packageName, req.userId, req.iconStamp, bytes);
            } catch (IllegalArgumentException ignored) {}
        }
        JSONObject res = new JSONObject();
        res.put("saved", saved);
        return res;
    }

    @NonNull
    public JSONObject handleCatalogSync(@NonNull VaultPayloads.AppCatalogSync sync, @NonNull String route) throws JSONException {
        InstalledAppsRepository.getInstance(appContext).saveRemoteCatalog(sync.apps);
        configManager.recordEventReceived(sync.deviceName, route);
        JSONObject res = new JSONObject();
        res.put("syncedCount", sync.apps.size());
        return res;
    }

    private void maybeRunAutoDelete(AppDatabase db) {
        long lastDelete = PreferenceUtil.getLastAutoDeleteTime(appContext);
        long now = System.currentTimeMillis();
        if (now - lastDelete >= AUTO_DELETE_INTERVAL_MS && !autoDeleteRunning) {
            autoDeleteRunning = true;
            MAINTENANCE_EXECUTOR.execute(() -> {
                try {
                    AutoDeleteDialogHelper.executeAutoDelete(appContext, db);
                } catch (Exception e) {
                    Log.w(TAG, "Auto-delete failed", e);
                } finally {
                    autoDeleteRunning = false;
                }
            });
        }
    }

    private String saveEncryptedBytesToFile(byte[] plainBytes, String packageName) {
        if (plainBytes == null || plainBytes.length == 0) return null;
        try {
            String safePkg = packageName.replaceAll("[^a-zA-Z0-9._-]", "_");
            String filename = "img_" + safePkg + "_" + System.currentTimeMillis() + "_" + System.nanoTime() + ".jpg";
            File file = new File(appContext.getFilesDir(), filename);
            if (EncryptionHelper.encryptFile(plainBytes, file)) {
                return file.getAbsolutePath();
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed saving encrypted attachment", e);
        }
        return null;
    }

    private static boolean isGenericPhotoText(String text) {
        if (text == null || text.trim().isEmpty()) return true;
        String t = text.trim().toLowerCase(Locale.ROOT);
        return t.equals("📷 photo") || t.equals("photo") || t.equals("📷 photos")
                || t.equals("photos") || t.equals("📷 image") || t.equals("image")
                || t.equals("📷 sticker") || t.equals("sticker") || t.equals("📷 video")
                || t.equals("video") || t.matches(".*\\d+\\s*(new\\s*)?(photos?|images?|videos?).*")
                || t.matches("📷\\s*\\d+\\s*(photos?|images?|videos?).*")
                || t.matches(".*\\d+\\s*new\\s*messages?.*");
    }

    private static boolean isPhotoMessageText(String text) {
        if (text == null) return false;
        String t = text.trim().toLowerCase(Locale.ROOT);
        return t.startsWith("📷") || t.contains("photo") || t.contains("photos")
                || t.contains("image") || t.contains("images") || t.contains("sticker")
                || t.contains("stickers") || t.contains("gif") || t.contains("media")
                || t.contains("picture") || t.contains("video");
    }

    private static String computeSha256(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            char[] hex = "0123456789abcdef".toCharArray();
            char[] out = new char[digest.length * 2];
            for (int i = 0; i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                out[i * 2] = hex[v >>> 4];
                out[i * 2 + 1] = hex[v & 0x0F];
            }
            return new String(out);
        } catch (Exception e) {
            return null;
        }
    }

    private static long readEncryptedPlaintextLength(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            int ivLength = fis.read();
            if (ivLength < 0) return -1L;
            return file.length() - 1L - ivLength - 16L;
        } catch (Exception e) {
            return -1L;
        }
    }

    private boolean isDuplicateImage(byte[] incomingBytes, String existingImagePaths) {
        if (incomingBytes == null || existingImagePaths == null || existingImagePaths.isEmpty()) return false;
        try {
            String incomingHash = computeSha256(incomingBytes);
            if (incomingHash == null) return false;

            String[] paths = existingImagePaths.split("\\|");
            for (String p : paths) {
                if (p == null || p.trim().isEmpty()) continue;
                File file = new File(p.trim());
                if (!file.exists()) continue;
                if (readEncryptedPlaintextLength(file) != incomingBytes.length) continue;
                byte[] decryptedBytes = EncryptionHelper.decryptFile(file);
                if (decryptedBytes == null || decryptedBytes.length != incomingBytes.length) continue;
                if (incomingHash.equals(computeSha256(decryptedBytes))) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }
}
