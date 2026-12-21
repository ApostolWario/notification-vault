package com.zygisk_enc.notivault.client.capture;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.zygisk_enc.notivault.client.sync.ClientSyncEngine;
import com.zygisk_enc.notivault.client.transport.LanDiscoveryManager;

/**
 * Restores mDNS LAN discovery and schedules outbox sync after reboot or app upgrade.
 */
public class ClientBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            LanDiscoveryManager.getInstance(context).start();
            ClientSyncEngine.getInstance(context).scheduleBackgroundRetry();
        }
    }
}
