package com.zygisk_enc.notivault.client;

import android.app.Application;
import androidx.annotation.Nullable;
import com.zygisk_enc.notivault.client.sync.ClientSyncEngine;
import com.zygisk_enc.notivault.client.transport.LanDiscoveryManager;

public class ClientApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        LanDiscoveryManager discovery = LanDiscoveryManager.getInstance(this);
        discovery.setListener(new LanDiscoveryManager.Listener() {
            @Override
            public void onLanServerUpdated(@Nullable LanDiscoveryManager.DiscoveredServer server) {
                ClientSyncEngine engine = ClientSyncEngine.getInstance(ClientApp.this);
                engine.broadcastUpdated();
                if (server != null) {
                    // Server became reachable on LAN -> immediately flush queued text & Wi-Fi-only media!
                    engine.resetBackoffsAndSyncNow();
                }
            }

            @Override
            public void onWifiAvailable() {
                ClientSyncEngine.getInstance(ClientApp.this).resetBackoffsAndSyncNow();
            }
        });
        discovery.start();
    }
}
