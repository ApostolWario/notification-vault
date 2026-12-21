package com.zygisk_enc.notivault.client.sync;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.pm.PackageInfoCompat;
import java.io.ByteArrayOutputStream;

/**
 * Extracts compact WebP app icons and version stamps on the Client device for syncing to Server.
 */
public final class ClientIconHelper {

    private static final int ICON_SIZE_PX = 96;

    private ClientIconHelper() {}

    @NonNull
    public static String makeCacheKey(@NonNull String packageName, int userId) {
        return userId != 0 ? (packageName + "#" + userId) : packageName;
    }

    @NonNull
    public static String getIconStamp(@NonNull Context context, @NonNull String packageName, int userId) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageInfo(packageName, 0);
            long versionCode = PackageInfoCompat.getLongVersionCode(info);
            return info.lastUpdateTime + ":" + versionCode + ":" + userId;
        } catch (Exception e) {
            return "";
        }
    }

    @Nullable
    public static byte[] renderIconWebp(@NonNull Context context, @NonNull String packageName) {
        try {
            PackageManager pm = context.getPackageManager();
            Drawable drawable = pm.getApplicationIcon(packageName);
            Bitmap bmp = drawableToBitmap(drawable, ICON_SIZE_PX);
            try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
                Bitmap.CompressFormat format;
                int quality;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    format = Bitmap.CompressFormat.WEBP_LOSSY;
                    quality = 85;
                } else {
                    @SuppressWarnings("deprecation")
                    Bitmap.CompressFormat legacy = Bitmap.CompressFormat.WEBP;
                    format = legacy;
                    quality = 85;
                }
                if (bmp.compress(format, quality, baos)) {
                    return baos.toByteArray();
                }
            } finally {
                if (!bmp.isRecycled()) {
                    bmp.recycle();
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    @NonNull
    private static Bitmap drawableToBitmap(@NonNull Drawable drawable, int size) {
        if (drawable instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) drawable).getBitmap();
            if (b != null && !b.isRecycled()) {
                return Bitmap.createScaledBitmap(b, size, size, true);
            }
        }
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
        drawable.draw(canvas);
        return bitmap;
    }
}
