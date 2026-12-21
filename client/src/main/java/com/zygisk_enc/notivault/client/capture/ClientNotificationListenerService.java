package com.zygisk_enc.notivault.client.capture;

import android.app.Notification;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import com.zygisk_enc.notivault.client.ClientConfigManager;
import com.zygisk_enc.notivault.client.outbox.OutboxDatabase;
import com.zygisk_enc.notivault.client.outbox.OutboxEventEntity;
import com.zygisk_enc.notivault.client.sync.ClientIconHelper;
import com.zygisk_enc.notivault.client.sync.ClientSyncEngine;
import com.zygisk_enc.notivault.shared.VaultPayloads;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Captures notifications on the Client device, persists them into the local Outbox
 * (including JPEG image attachments), and dispatches immediate delivery to the Server.
 */
public class ClientNotificationListenerService extends NotificationListenerService {

    private static final String[] EXCLUDED_PACKAGES = {
            "com.cuaima.client",
            "com.cuaima.server",
            "com.zygisk_enc.notivault.client",
            "com.zygisk_enc.notivault",
            "android"
    };
    private static final int JPEG_QUALITY = 88;
    private static final int MAX_IMAGE_DIM_PX = 1600;

    private ExecutorService captureExecutor;
    private ClientConfigManager configManager;

    @Override
    public void onCreate() {
        super.onCreate();
        captureExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "NotiVault-ClientCapture"));
        configManager = new ClientConfigManager(this);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        if (!configManager.isCaptureEnabled() || !configManager.isPaired()) return;

        String packageName = sbn.getPackageName();
        if (isExcluded(packageName)) return;

        Notification notification = sbn.getNotification();
        if (notification == null) return;

        if ((notification.flags & Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }

        Bundle extras = notification.extras;
        if (extras == null) return;

        CharSequence titleCS = extras.getCharSequence(Notification.EXTRA_TITLE);
        if (titleCS == null) titleCS = extras.getCharSequence(Notification.EXTRA_TITLE_BIG);
        CharSequence textCS = extras.getCharSequence(Notification.EXTRA_TEXT);
        CharSequence bigTextCS = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        CharSequence subTextCS = extras.getCharSequence(Notification.EXTRA_SUB_TEXT);
        CharSequence infoTextCS = extras.getCharSequence(Notification.EXTRA_INFO_TEXT);
        CharSequence summaryTextCS = extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT);

        String title = titleCS != null ? titleCS.toString().trim() : "";
        String text = textCS != null ? textCS.toString().trim() : "";
        String bigText = bigTextCS != null ? bigTextCS.toString().trim() : null;

        if (text.isEmpty()) {
            if (subTextCS != null && !subTextCS.toString().trim().isEmpty()) {
                text = subTextCS.toString().trim();
            } else if (infoTextCS != null && !infoTextCS.toString().trim().isEmpty()) {
                text = infoTextCS.toString().trim();
            } else if (summaryTextCS != null && !summaryTextCS.toString().trim().isEmpty()) {
                text = summaryTextCS.toString().trim();
            }
        }

        long messageTime = sbn.getPostTime();

        @SuppressWarnings("deprecation")
        Parcelable[] messages = (Parcelable[]) extras.get("android.messages");
        if (messages != null && messages.length > 0) {
            Parcelable lastMsgParcel = messages[messages.length - 1];
            if (lastMsgParcel instanceof Bundle) {
                Bundle msgBundle = (Bundle) lastMsgParcel;
                CharSequence sender = msgBundle.getCharSequence("sender");
                CharSequence textVal = msgBundle.getCharSequence("text");
                if (textVal == null || textVal.toString().trim().isEmpty()) {
                    String mimeType = msgBundle.getString("type");
                    if (mimeType != null && mimeType.startsWith("image/")) {
                        textVal = "📷 Photo";
                    }
                }
                if (textVal != null && !textVal.toString().trim().isEmpty()) {
                    text = textVal.toString().trim();
                    if (sender != null && !sender.toString().trim().isEmpty()) {
                        bigText = sender.toString().trim() + ": " + text;
                    } else {
                        bigText = text;
                    }
                }
                long msgTime = msgBundle.getLong("time");
                if (msgTime > 0) messageTime = msgTime;
            }
        }

        CharSequence[] lines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null && lines.length > 0 && (messages == null || messages.length == 0)) {
            CharSequence lastLine = lines[lines.length - 1];
            if (lastLine != null && !lastLine.toString().trim().isEmpty()) {
                text = lastLine.toString().trim();
                if (bigText == null || bigText.isEmpty()) {
                    bigText = text;
                }
            }
        }

        List<Uri> imageUris = new ArrayList<>();
        Bitmap mainPicture = null;
        Icon mainPictureIcon = null;

        if (configManager.isSendMediaEnabled()) {
            if (messages != null && messages.length > 0) {
                long latestMsgTime = messageTime;
                for (Parcelable p : messages) {
                    if (p instanceof Bundle) {
                        long t = ((Bundle) p).getLong("time");
                        if (t > latestMsgTime) latestMsgTime = t;
                    }
                }
                for (Parcelable p : messages) {
                    if (p instanceof Bundle) {
                        Bundle msgBundle = (Bundle) p;
                        long msgTime = msgBundle.getLong("time");
                        if (latestMsgTime > 0 && msgTime > 0 && (latestMsgTime - msgTime) > 10_000L) {
                            continue;
                        }
                        String mimeType = msgBundle.getString("type");
                        if (mimeType != null && (mimeType.startsWith("image/") || mimeType.startsWith("sticker/"))) {
                            @SuppressWarnings("deprecation")
                            Uri uri = msgBundle.getParcelable("uri");
                            if (uri != null && !imageUris.contains(uri)) {
                                imageUris.add(uri);
                            }
                        }
                    }
                }
            }
            if (extras.containsKey(Notification.EXTRA_PICTURE)) {
                @SuppressWarnings("deprecation")
                Object picture = extras.get(Notification.EXTRA_PICTURE);
                if (picture instanceof Bitmap) {
                    mainPicture = (Bitmap) picture;
                } else if (picture instanceof Icon) {
                    mainPictureIcon = (Icon) picture;
                }
            }
            if (mainPicture == null && mainPictureIcon == null && extras.containsKey("android.pictureIcon")) {
                @SuppressWarnings("deprecation")
                Object picIcon = extras.get("android.pictureIcon");
                if (picIcon instanceof Icon) {
                    mainPictureIcon = (Icon) picIcon;
                }
            }
        }

        if (TextUtils.isEmpty(title) && TextUtils.isEmpty(text) && TextUtils.isEmpty(bigText)
                && mainPicture == null && mainPictureIcon == null && imageUris.isEmpty()) {
            return;
        }

        final String finalPackageName = packageName;
        final String finalTitle = title;
        final String finalText = text;
        final String finalBigText = bigText;
        final long finalTimestamp = messageTime;
        final int finalUserId = sbn.getUser() != null ? sbn.getUser().hashCode() : 0;
        final List<Uri> finalImageUris = imageUris;
        final Bitmap finalMainPicture = mainPicture;
        final Icon finalMainPictureIcon = mainPictureIcon;

        ExecutorService exec = captureExecutor;
        if (exec == null || exec.isShutdown()) return;

        exec.execute(() -> {
            try {
                String eventId = UUID.randomUUID().toString();
                String appName = resolveAppName(finalPackageName);
                String metadataJson = ClientMetadataExtractor.extractJson(sbn, notification);
                String iconStamp = ClientIconHelper.getIconStamp(this, finalPackageName, finalUserId);

                String mediaFilePaths = extractAndSaveTempMedia(
                        eventId, finalImageUris, finalMainPicture, finalMainPictureIcon);
                boolean hasMedia = mediaFilePaths != null && !mediaFilePaths.isEmpty();

                VaultPayloads.NotificationEvent payload = new VaultPayloads.NotificationEvent(
                        eventId,
                        configManager.getDeviceId(),
                        configManager.getDeviceName(),
                        finalPackageName,
                        appName,
                        finalTitle,
                        finalText,
                        finalBigText,
                        finalTimestamp,
                        finalUserId,
                        metadataJson,
                        Collections.emptyList(),
                        iconStamp
                );

                OutboxEventEntity outbox = new OutboxEventEntity(
                        eventId,
                        OutboxEventEntity.TYPE_NOTIFICATION,
                        payload.toJsonString(),
                        mediaFilePaths,
                        hasMedia,
                        finalPackageName,
                        finalUserId,
                        System.currentTimeMillis()
                );
                OutboxDatabase.getInstance(this).outboxDao().insert(outbox);
                ClientSyncEngine.getInstance(this).broadcastUpdated();
                ClientSyncEngine.getInstance(this).triggerSyncNow();
            } catch (Exception ignored) {}
        });
    }

    private String extractAndSaveTempMedia(String eventId,
                                           List<Uri> uris,
                                           Bitmap mainPicture,
                                           Icon mainPictureIcon) {
        List<byte[]> encodedImages = new ArrayList<>();
        if (uris != null) {
            for (Uri u : uris) {
                Bitmap bmp = decodeBitmapFromUri(u);
                byte[] jpeg = encodeJpeg(bmp);
                if (bmp != null && !bmp.isRecycled()) bmp.recycle();
                if (jpeg != null) encodedImages.add(jpeg);
            }
        }
        if (encodedImages.isEmpty()) {
            boolean decodedFromIcon = (mainPicture == null && mainPictureIcon != null);
            Bitmap resolved = mainPicture != null ? mainPicture : decodeBitmapFromIcon(mainPictureIcon);
            byte[] jpeg = encodeJpeg(resolved);
            if (decodedFromIcon && resolved != null && !resolved.isRecycled()) resolved.recycle();
            if (jpeg != null) encodedImages.add(jpeg);
        }

        if (encodedImages.isEmpty()) return null;

        File mediaDir = new File(getFilesDir(), "outbox_media");
        if (!mediaDir.exists()) mediaDir.mkdirs();

        StringBuilder paths = new StringBuilder();
        for (int i = 0; i < encodedImages.size(); i++) {
            File f = new File(mediaDir, eventId + "_" + i + ".jpg");
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(encodedImages.get(i));
                fos.flush();
                if (paths.length() > 0) paths.append('|');
                paths.append(f.getAbsolutePath());
            } catch (Exception ignored) {}
        }
        return paths.length() > 0 ? paths.toString() : null;
    }

    private Bitmap decodeBitmapFromUri(Uri uri) {
        if (uri == null) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                BitmapFactory.decodeStream(is, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    return is != null ? BitmapFactory.decodeStream(is) : null;
                }
            }
            int sample = 1;
            while ((bounds.outWidth / sample) > MAX_IMAGE_DIM_PX
                    || (bounds.outHeight / sample) > MAX_IMAGE_DIM_PX) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                return is != null ? BitmapFactory.decodeStream(is, null, opts) : null;
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private Bitmap decodeBitmapFromIcon(Icon icon) {
        if (icon == null) return null;
        try {
            Drawable d = icon.loadDrawable(this);
            if (d == null) return null;
            int w = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : 128;
            int h = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : 128;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            d.setBounds(0, 0, c.getWidth(), c.getHeight());
            d.draw(c);
            return bmp;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static byte[] encodeJpeg(Bitmap bmp) {
        if (bmp == null || bmp.isRecycled()) return null;
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            if (bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)) {
                return baos.toByteArray();
            }
        } catch (Exception ignored) {}
        return null;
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

    private boolean isExcluded(String packageName) {
        if (packageName == null || packageName.isEmpty()) return true;
        if (getPackageName().equals(packageName)) return true;
        for (String pkg : EXCLUDED_PACKAGES) {
            if (pkg.equals(packageName)) return true;
        }
        return false;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (captureExecutor != null) captureExecutor.shutdown();
    }
}
