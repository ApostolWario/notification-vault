package com.zygisk_enc.notivault.server;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.zygisk_enc.notivault.BaseActivity;
import com.zygisk_enc.notivault.R;
import com.zygisk_enc.notivault.shared.PairingConfig;
import com.zygisk_enc.notivault.shared.TailnetAddressUtil;

/**
 * Configuration and pairing screen for the NotiVault Server app.
 */
public class ServerSettingsActivity extends BaseActivity {

    private ServerConfigManager configManager;
    private TextView tvStatusTitle;
    private TextView tvStatusSubtitle;
    private MaterialSwitch switchServerEnabled;
    private MaterialSwitch switchAutoStart;
    private TextView tvLanIp;
    private TextView tvTailnetIp;
    private TextView tvLastSyncInfo;
    private TextInputEditText etTailnetOverride;
    private TextInputEditText etServerPort;
    private ImageView ivPairingQr;
    private TextView tvPairingCode;
    private String lastRenderedQrCode = "";

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshUi();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_server_settings);

        configManager = new ServerConfigManager(this);

        MaterialToolbar toolbar = findViewById(R.id.toolbar_server_settings);
        toolbar.setNavigationOnClickListener(v -> finish());

        tvStatusTitle = findViewById(R.id.tv_server_status_title);
        tvStatusSubtitle = findViewById(R.id.tv_server_status_subtitle);
        switchServerEnabled = findViewById(R.id.switch_server_enabled);
        switchAutoStart = findViewById(R.id.switch_auto_start);
        tvLanIp = findViewById(R.id.tv_lan_ip);
        tvTailnetIp = findViewById(R.id.tv_tailnet_ip);
        tvLastSyncInfo = findViewById(R.id.tv_last_sync_info);
        etTailnetOverride = findViewById(R.id.et_tailnet_override);
        etServerPort = findViewById(R.id.et_server_port);
        ivPairingQr = findViewById(R.id.iv_pairing_qr);
        tvPairingCode = findViewById(R.id.tv_pairing_code);

        MaterialButton btnSaveNetwork = findViewById(R.id.btn_save_network);
        MaterialButton btnCopyPairing = findViewById(R.id.btn_copy_pairing_code);
        MaterialButton btnRegenerateKey = findViewById(R.id.btn_regenerate_key);

        etTailnetOverride.setText(configManager.getTailnetHostOverride());
        etServerPort.setText(String.valueOf(configManager.getPort()));
        switchAutoStart.setChecked(configManager.isAutoStartEnabled());

        switchServerEnabled.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!buttonView.isPressed()) return;
            configManager.setServerEnabled(isChecked);
            if (isChecked) {
                VaultServerService.startServer(this);
            } else {
                VaultServerService.stopServer(this);
            }
            refreshUi();
        });

        switchAutoStart.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!buttonView.isPressed()) return;
            configManager.setAutoStartEnabled(isChecked);
        });

        btnSaveNetwork.setOnClickListener(v -> saveNetworkConfig());
        btnCopyPairing.setOnClickListener(v -> copyPairingCode());
        btnRegenerateKey.setOnClickListener(v -> confirmRegenerateKey());
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(VaultServerService.BROADCAST_STATE_CHANGED);
        ContextCompat.registerReceiver(this, stateReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        refreshUi();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(stateReceiver);
        } catch (Exception ignored) {}
    }

    private void saveNetworkConfig() {
        String portText = etServerPort.getText() != null ? etServerPort.getText().toString().trim() : "";
        int parsedPort;
        try {
            parsedPort = Integer.parseInt(portText);
        } catch (NumberFormatException e) {
            Toast.makeText(this, R.string.server_invalid_port, Toast.LENGTH_SHORT).show();
            return;
        }
        if (parsedPort < 1024 || parsedPort > 65535) {
            Toast.makeText(this, R.string.server_invalid_port, Toast.LENGTH_SHORT).show();
            return;
        }
        String tailnetOverride = etTailnetOverride.getText() != null
                ? etTailnetOverride.getText().toString().trim() : "";
        configManager.setPort(parsedPort);
        configManager.setTailnetHostOverride(tailnetOverride);

        if (VaultServerService.isRunning()) {
            Intent refresh = new Intent(this, VaultServerService.class);
            refresh.setAction(VaultServerService.ACTION_REFRESH);
            ContextCompat.startForegroundService(this, refresh);
        }
        Toast.makeText(this, R.string.server_config_saved, Toast.LENGTH_SHORT).show();
        refreshUi();
    }

    private void copyPairingCode() {
        PairingConfig cfg = configManager.buildCurrentPairingConfig();
        String code = cfg.toPairingCode();
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("NotiVault Pairing Code", code));
            Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmRegenerateKey() {
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.server_rotate_key_title)
                .setMessage(R.string.server_rotate_key_message)
                .setPositiveButton(R.string.server_rotate_key, (d, w) -> {
                    configManager.regeneratePairingKey();
                    refreshUi();
                    Toast.makeText(this, R.string.server_key_rotated, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null);
        BaseActivity.showDialog(this, builder);
    }

    private void refreshUi() {
        boolean running = VaultServerService.isRunning();
        switchServerEnabled.setChecked(running || configManager.isServerEnabled());
        int port = running && VaultServerService.getActivePort() > 0
                ? VaultServerService.getActivePort()
                : configManager.getPort();

        if (running) {
            tvStatusTitle.setText(R.string.server_status_running);
            tvStatusSubtitle.setText(getString(R.string.server_listening_port_only, port));
        } else {
            tvStatusTitle.setText(R.string.server_status_stopped);
            tvStatusSubtitle.setText(R.string.server_status_hint);
        }

        TailnetAddressUtil.LocalAddresses addrs = TailnetAddressUtil.discoverLocalAddresses();
        String lan = addrs.primaryLanIp();
        String tailnet = !configManager.getTailnetHostOverride().isEmpty()
                ? configManager.getTailnetHostOverride()
                : addrs.primaryTailnetIp();

        tvLanIp.setText(getString(R.string.server_lan_ip_format,
                lan.isEmpty() ? getString(R.string.server_not_detected) : (lan + ":" + port)));
        tvTailnetIp.setText(getString(R.string.server_tailnet_ip_format,
                tailnet.isEmpty() ? getString(R.string.server_not_detected) : (tailnet + ":" + port)));

        long total = configManager.getTotalReceivedCount();
        long lastMs = configManager.getLastReceivedAtMs();
        if (lastMs > 0) {
            CharSequence rel = DateUtils.getRelativeTimeSpanString(
                    lastMs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS);
            String client = configManager.getLastClientName();
            String route = configManager.getLastRoute();
            tvLastSyncInfo.setText(getString(
                    R.string.server_last_sync_format,
                    total,
                    client.isEmpty() ? "-" : client,
                    route.isEmpty() ? "-" : route,
                    rel));
        } else {
            tvLastSyncInfo.setText(R.string.server_no_events_yet);
        }

        PairingConfig pairing = configManager.buildCurrentPairingConfig();
        String pairingCode = pairing.toPairingCode();
        tvPairingCode.setText(pairingCode);
        if (ivPairingQr != null && !pairingCode.equals(lastRenderedQrCode)) {
            lastRenderedQrCode = pairingCode;
            int qrPx = Math.round(228 * getResources().getDisplayMetrics().density);
            com.zygisk_enc.notivault.util.AppExecutor.execute(() -> {
                Bitmap qr = QrCodeHelper.generateQrBitmap(pairingCode, Math.max(480, qrPx));
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && ivPairingQr != null && qr != null) {
                        ivPairingQr.setImageBitmap(qr);
                    }
                });
            });
        }
    }
}
