package com.zygisk_enc.notivault.client.outbox;

import android.content.Context;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

@Database(entities = {OutboxEventEntity.class}, version = 1, exportSchema = false)
public abstract class OutboxDatabase extends RoomDatabase {

    private static volatile OutboxDatabase INSTANCE;

    public abstract OutboxDao outboxDao();

    public static OutboxDatabase getInstance(Context context) {
        if (INSTANCE == null) {
            synchronized (OutboxDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(
                            context.getApplicationContext(),
                            OutboxDatabase.class,
                            "notivault_client_outbox.db"
                    ).build();
                }
            }
        }
        return INSTANCE;
    }
}
