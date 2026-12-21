package com.zygisk_enc.notivault.client.outbox;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * Persistent outbox entry queued for reliable delivery over LAN (preferred) or Tailnet.
 */
@Entity(
    tableName = "outbox_events",
    indices = {
        @Index("nextAttemptAt"),
        @Index("createdAt")
    }
)
public class OutboxEventEntity {

    public static final int TYPE_NOTIFICATION = 1;
    public static final int TYPE_TOAST = 2;

    @PrimaryKey(autoGenerate = true)
    public long id;

    @NonNull
    public String eventId;

    public int eventType;

    @NonNull
    public String payloadJson;

    /** Pipe-separated local JPEG file paths in filesDir/outbox_media/ (or null). */
    public String mediaFilePaths;

    public boolean hasMedia;

    public String packageName;
    public int userId;

    public long createdAt;
    public int retryCount;
    public long nextAttemptAt;

    public OutboxEventEntity(@NonNull String eventId,
                             int eventType,
                             @NonNull String payloadJson,
                             String mediaFilePaths,
                             boolean hasMedia,
                             String packageName,
                             int userId,
                             long createdAt) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.payloadJson = payloadJson;
        this.mediaFilePaths = mediaFilePaths;
        this.hasMedia = hasMedia;
        this.packageName = packageName;
        this.userId = userId;
        this.createdAt = createdAt;
        this.retryCount = 0;
        this.nextAttemptAt = createdAt;
    }
}
