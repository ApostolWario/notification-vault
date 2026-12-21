package com.zygisk_enc.notivault.client.outbox;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import java.util.List;

@Dao
public interface OutboxDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insert(OutboxEventEntity event);

    @Query("SELECT * FROM outbox_events WHERE nextAttemptAt <= :nowMs " +
           "AND (:allowMedia = 1 OR hasMedia = 0) " +
           "ORDER BY createdAt ASC, id ASC LIMIT :limit")
    List<OutboxEventEntity> getReadyBatch(long nowMs, int allowMedia, int limit);

    @Query("DELETE FROM outbox_events WHERE id = :id")
    void deleteById(long id);

    @Query("UPDATE outbox_events SET retryCount = :retryCount, nextAttemptAt = :nextAttemptAt WHERE id = :id")
    void markRetry(long id, int retryCount, long nextAttemptAt);

    @Query("UPDATE outbox_events SET nextAttemptAt = 0")
    void resetAllBackoffs();

    @Query("SELECT COUNT(*) FROM outbox_events")
    int getPendingCountSync();

    @Query("SELECT * FROM outbox_events ORDER BY createdAt ASC, id ASC LIMIT :limit")
    List<OutboxEventEntity> getOldestBatch(int limit);
}
