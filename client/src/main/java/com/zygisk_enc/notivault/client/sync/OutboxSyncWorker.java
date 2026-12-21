package com.zygisk_enc.notivault.client.sync;

import android.content.Context;
import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

/**
 * WorkManager worker that drains pending Outbox events once network connectivity returns.
 */
public class OutboxSyncWorker extends Worker {

    public OutboxSyncWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        boolean cleared = ClientSyncEngine.getInstance(getApplicationContext()).drainOutboxSync();
        return cleared ? Result.success() : Result.retry();
    }
}
