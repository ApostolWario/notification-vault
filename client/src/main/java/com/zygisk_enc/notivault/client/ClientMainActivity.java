package com.zygisk_enc.notivault.client;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.client.capture.ClientToastListenerService;
import com.zygisk_enc.notivault.client.outbox.OutboxDatabase;
import com.zygisk_enc.notivault.client.sync.ClientSyncEngine;
import com.zygisk_enc.notivault.client.transport.LanDiscoveryManager;
import com.zygisk_enc.notivault.shared.PairingConfig;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Main configuration and status screen for the NotiVault Client app.
 */
public class ClientMainActivity extends AppCompatActivity {

    private ClientConfigManager configManager;
    private final ExecutorService uiBgExecutor = Executors.newSingleThreadExecutor();

    private TextView tvRouteStatus;
    private TextView tvLanDiscovery;
    private TextView tvQueueStats;
    private TextView tvLastSync;
    private TextView tvLastError;
    private TextView tvNotifPermStatus;
    private TextView tvToastPermStatus;

    private MaterialSwitch switchCaptureEnabled;
    private MaterialSwitch switchToastsEnabled;
    private MaterialSwitch switchMediaEnabled;
    private MaterialSwitch switchMediaWifiOnly;

    private TextInputEditText etPairingCode;
    private TextInputEditText etTailnetHost;
    private TextInputEditText etLanHost;
    private TextInputEditText etPort;
    private TextInputEditText etDeviceName;

    private final BroadcastReceiver syncReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_client_main);

        configManager = new ClientConfigManager(this);

        tvRouteStatus = findViewById(R.id.tv_route_status);
        tvLanDiscovery = findViewById(R.id.tv_lan_discovery);
        tvQueueStats = findViewById(R.id.tv_queue_stats);
        tvLastSync = findViewById(R.id.tv_last_sync);
        tvLastError = findViewById(R.id.tv_last_error);
        tvNotifPermStatus = findViewById(R.id.tv_notif_perm_status);
        tvToastPermStatus = findViewById(R.id.tv_toast_perm_status);

        switchCaptureEnabled = findViewById(R.id.switch_capture_enabled);
        switchToastsEnabled = findViewById(R.id.switch_toasts_enabled);
        switchMediaEnabled = findViewById(R.id.switch_media_enabled);
        switchMediaWifiOnly = findViewById(R.id.switch_media_wifi_only);

        etPairingCode = findViewById(R.id.et_pairing_code);
        etTailnetHost = findViewById(R.id.et_tailnet_host);
        etLanHost = findViewById(R.id.et_lan_host);
        etPort = findViewById(R.id.et_port);
        etDeviceName = findViewById(R.id.et_device_name);

        MaterialButton btnTest = findViewById(R.id.btn_test_connection);
        MaterialButton btnSyncNow = findViewById(R.id.btn_sync_now);
        MaterialButton btnSyncCatalog = findViewById(R.id.btn_sync_catalog);
        MaterialButton btnGrantNotif = findViewById(R.id.btn_grant_notif_perm);
        MaterialButton btnGrantToast = findViewById(R.id.btn_grant_toast_perm);
        MaterialButton btnApplyPairing = findViewById(R.id.btn_apply_pairing);
        MaterialButton btnSaveConfig = findViewById(R.id.btn_save_config);

        populateFormFields();

        switchCaptureEnabled.setOnCheckedChangeListener((b, checked) -> {
            if (b.isPressed()) configManager.setCaptureEnabled(checked);
        });
        switchToastsEnabled.setOnCheckedChangeListener((b, checked) -> {
            if (b.isPressed()) configManager.setToastsEnabled(checked);
        });
        switchMediaEnabled.setOnCheckedChangeListener((b, checked) -> {
            if (b.isPressed()) {
                configManager.setSendMediaEnabled(checked);
                switchMediaWifiOnly.setEnabled(checked);
            }
        });
        switchMediaWifiOnly.setOnCheckedChangeListener((b, checked) -> {
            if (b.isPressed()) {
                configManager.setMediaWifiOnly(checked);
                if (!checked) {
                    ClientSyncEngine.getInstance(this).resetBackoffsAndSyncNow();
                }
            }
        });

        btnGrantNotif.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        btnGrantToast.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        btnApplyPairing.setOnClickListener(v -> applyPairingCode());
        btnSaveConfig.setOnClickListener(v -> saveManualConfig());

        btnTest.setOnClickListener(v -> {
            btnTest.setEnabled(false);
            ClientSyncEngine.getInstance(this).testConnection((ok, serverName, route, err) -> runOnUiThread(() -> {
                btnTest.setEnabled(true);
                if (ok) {
                    Toast.makeText(this, getString(R.string.client_toast_test_ok, serverName, route), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, getString(R.string.client_toast_test_fail, err != null ? err : ""), Toast.LENGTH_LONG).show();
                }
                refreshStatus();
            }));
        });

        btnSyncNow.setOnClickListener(v -> {
            ClientSyncEngine.getInstance(this).resetBackoffsAndSyncNow();
            Toast.makeText(this, R.string.client_toast_sync_triggered, Toast.LENGTH_SHORT).show();
        });

        btnSyncCatalog.setOnClickListener(v -> {
            btnSyncCatalog.setEnabled(false);
            ClientSyncEngine.getInstance(this).syncInstalledAppCatalog((ok, count, route, err) -> runOnUiThread(() -> {
                btnSyncCatalog.setEnabled(true);
                if (ok) {
                    Toast.makeText(this, getString(R.string.client_toast_catalog_ok, count, route), Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(this, getString(R.string.client_toast_catalog_fail, err != null ? err : ""), Toast.LENGTH_LONG).show();
                }
                refreshStatus();
            }));
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(ClientSyncEngine.BROADCAST_SYNC_UPDATED);
        ContextCompat.registerReceiver(this, syncReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        LanDiscoveryManager.getInstance(this).restartDiscovery();
        refreshStatus();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(syncReceiver);
        } catch (Exception ignored) {}
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        uiBgExecutor.shutdown();
    }

    private void populateFormFields() {
        switchCaptureEnabled.setChecked(configManager.isCaptureEnabled());
        switchToastsEnabled.setChecked(configManager.isToastsEnabled());
        switchMediaEnabled.setChecked(configManager.isSendMediaEnabled());
        switchMediaWifiOnly.setChecked(configManager.isMediaWifiOnly());
        switchMediaWifiOnly.setEnabled(configManager.isSendMediaEnabled());

        etTailnetHost.setText(configManager.getTailnetHost());
        etLanHost.setText(configManager.getLanHostHint());
        etPort.setText(String.valueOf(configManager.getPort()));
        etDeviceName.setText(configManager.getDeviceName());
    }

    private void applyPairingCode() {
        String code = etPairingCode.getText() != null ? etPairingCode.getText().toString().trim() : "";
        try {
            PairingConfig parsed = PairingConfig.fromPairingCode(code);
            configManager.applyPairingConfig(parsed);
            etPairingCode.setText("");
            populateFormFields();
            LanDiscoveryManager.getInstance(this).restartDiscovery();
            Toast.makeText(this, getString(R.string.client_toast_paired, parsed.serverName), Toast.LENGTH_LONG).show();
            ClientSyncEngine.getInstance(this).syncInstalledAppCatalog(null);
            refreshStatus();
        } catch (IllegalArgumentException e) {
            Toast.makeText(this, getString(R.string.client_toast_invalid_code, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    private void saveManualConfig() {
        String tailnet = etTailnetHost.getText() != null ? etTailnetHost.getText().toString().trim() : "";
        String lan = etLanHost.getText() != null ? etLanHost.getText().toString().trim() : "";
        String portStr = etPort.getText() != null ? etPort.getText().toString().trim() : "";
        String devName = etDeviceName.getText() != null ? etDeviceName.getText().toString().trim() : "";

        configManager.setTailnetHost(tailnet);
        configManager.setLanHostHint(lan);
        if (!devName.isEmpty()) configManager.setDeviceName(devName);
        try {
            int port = Integer.parseInt(portStr);
            if (port >= 1024 && port <= 65535) {
                configManager.setPort(port);
            }
        } catch (NumberFormatException ignored) {}

        Toast.makeText(this, R.string.client_toast_saved, Toast.LENGTH_SHORT).show();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean notifGranted = isNotificationListenerEnabled();
        boolean toastGranted = isAccessibilityEnabled();
        tvNotifPermStatus.setText(notifGranted ? R.string.client_perm_notif_granted : R.string.client_perm_notif_missing);
        tvToastPermStatus.setText(toastGranted ? R.string.client_perm_toast_granted : R.string.client_perm_toast_missing);

        if (!configManager.isPaired()) {
            tvRouteStatus.setText(R.string.client_route_unpaired);
        } else {
            String route = configManager.getLastRoute();
            if (VaultProtocol.ROUTE_LAN.equals(route)) {
                tvRouteStatus.setText(R.string.client_route_lan);
            } else if (VaultProtocol.ROUTE_TAILNET.equals(route)) {
                tvRouteStatus.setText(R.string.client_route_tailnet);
            } else {
                tvRouteStatus.setText(R.string.client_route_offline);
            }
        }

        LanDiscoveryManager.DiscoveredServer lan = LanDiscoveryManager.getInstance(this).getDiscoveredServer();
        if (lan != null) {
            tvLanDiscovery.setText(getString(R.string.client_lan_discovered_format, lan.host + ":" + lan.port));
        } else {
            tvLanDiscovery.setText(R.string.client_lan_not_discovered);
        }

        long lastSyncMs = configManager.getLastSyncMs();
        if (lastSyncMs > 0) {
            CharSequence rel = DateUtils.getRelativeTimeSpanString(
                    lastSyncMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
            tvLastSync.setText(getString(R.string.client_last_sync_format, rel));
        } else {
            tvLastSync.setText(R.string.client_last_sync_never);
        }

        String err = configManager.getLastError();
        if (!err.isEmpty()) {
            tvLastError.setVisibility(View.VISIBLE);
            tvLastError.setText(getString(R.string.client_last_error_format, err));
        } else {
            tvLastError.setVisibility(View.GONE);
        }

        uiBgExecutor.execute(() -> {
            int pending = OutboxDatabase.getInstance(this).outboxDao().getPendingCountSync();
            long sent = configManager.getSentCount();
            runOnUiThread(() -> tvQueueStats.setText(getString(R.string.client_queue_format, pending, sent)));
        });
    }

    private boolean isNotificationListenerEnabled() {
        String pkgName = getPackageName();
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(flat)) return false;
        for (String name : flat.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(name);
            if (cn != null && TextUtils.equals(pkgName, cn.getPackageName())) {
                return true;
            }
        }
        return false;
    }

    private boolean isAccessibilityEnabled() {
        String expectedPkg = getPackageName();
        String expectedClass = ClientToastListenerService.class.getName();
        String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabled)) return false;
        TextUtils.SimpleStringSplitter splitter = new TextUtils.SimpleStringSplitter(':');
        splitter.setString(enabled);
        while (splitter.hasNext()) {
            ComponentName cn = ComponentName.unflattenFromString(splitter.next());
            if (cn != null && expectedPkg.equals(cn.getPackageName())
                    && expectedClass.equals(cn.getClassName())) {
                return true;
            }
        }
        return false;
    }
}
