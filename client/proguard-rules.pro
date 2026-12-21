-dontobfuscate

# Room database, entities & DAOs
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keep class com.zygisk_enc.notivault.client.outbox.** { *; }

# WorkManager workers instantiated via reflection
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Capture services, receivers & shared protocol classes
-keep class com.zygisk_enc.notivault.client.capture.** { *; }
-keep class com.zygisk_enc.notivault.shared.** { *; }

# ZXing QR scanner reflection classes
-keep class com.journeyapps.barcodescanner.** { *; }
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**
