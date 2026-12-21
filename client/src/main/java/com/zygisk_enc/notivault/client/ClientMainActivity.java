package com.zygisk_enc.notivault.client;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.appcompat.app.AppCompatActivity;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;
import com.zygisk_enc.notivault.client.capture.ClientToastListenerService;
import com.zygisk_enc.notivault.client.outbox.OutboxDatabase;
import com.zygisk_enc.notivault.client.sync.ClientSyncEngine;
import com.zygisk_enc.notivault.client.transport.LanDiscoveryManager;
import com.zygisk_enc.notivault.shared.PairingConfig;
import com.zygisk_enc.notivault.shared.VaultProtocol;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Main Material 3 Glass UI screen for NotiVault Client, matching the visual design language
 * of NotiVault Server and providing direct camera QR code pairing.
 */
public class ClientMainActivity extends AppCompatActivity {

    private static final int TAB_STATUS = 0;
    private static final int TAB_PAIR = 1;
    private static final int TAB_SETTINGS = 2;

    private ClientConfigManager configManager;
    private final ExecutorService uiBgExecutor = Executors.newSingleThreadExecutor();
    private int currentTab = TAB_STATUS;

    private MaterialToolbar toolbar;
    private TextView tvToolbarRoutePill;
    private ImageView ivToolbarRouteDot;

    private View pageStatus;
    private View pagePair;
    private View pageSettings;
    private LinearLayout bottomNavCard;

    private View navTabStatus;
    private View navTabPair;
    private View navTabSettings;
    private ImageView ivNavStatus;
    private ImageView ivNavPair;
    private ImageView ivNavSettings;
    private TextView tvNavStatus;
    private TextView tvNavPair;
    private TextView tvNavSettings;

    private TextView tvRouteStatus;
    private TextView tvLanDiscovery;
    private TextView tvQueueStats;
    private TextView tvLastSync;
    private TextView tvLastError;
    private TextView tvNotifPermStatus;
    private TextView tvToastPermStatus;
    private TextView tvPairedServerInfo;

    private MaterialSwitch switchCaptureEnabled;
    private MaterialSwitch switchToastsEnabled;
    private MaterialSwitch switchMediaEnabled;
    private MaterialSwitch switchMediaWifiOnly;
    private MaterialSwitch switchPitchBlack;
    private ChipGroup chipGroupTheme;

    private TextInputEditText etPairingCode;
    private TextInputEditText etTailnetHost;
    private TextInputEditText etLanHost;
    private TextInputEditText etPort;
    private TextInputEditText etDeviceName;

    private final ActivityResultLauncher<ScanOptions> qrScanLauncher = registerForActivityResult(
            new ScanContract(),
            result -> {
                if (result != null && result.getContents() != null && !result.getContents().trim().isEmpty()) {
                    applyPairingCodeText(result.getContents().trim());
                }
            }
    );

    private final BroadcastReceiver syncReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            refreshStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        configManager = new ClientConfigManager(this);
        applyGlassTheme();
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_client_main);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }

        bindViews();
        setupInsetsAndBottomDock();
        populateFormFields();
        setupListeners();

        // Start on Pair tab automatically if not paired yet; otherwise Status tab
        selectTab(configManager.isPaired() ? TAB_STATUS : TAB_PAIR, false);
    }

    private void applyGlassTheme() {
        boolean isNight = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (configManager.isPitchBlack() && isNight) {
            setTheme(R.style.Theme_NotiVault_Black);
            return;
        }
        String color = configManager.getThemeColor();
        switch (color) {
            case "purple":
                setTheme(R.style.Theme_NotiVault_Purple);
                break;
            case "blue":
                setTheme(R.style.Theme_NotiVault_Blue);
                break;
            case "green":
                setTheme(R.style.Theme_NotiVault_Green);
                break;
            case "orange":
                setTheme(R.style.Theme_NotiVault_Orange);
                break;
            case "grey":
            default:
                setTheme(R.style.Theme_NotiVault_Grey);
                break;
        }
    }

    private void bindViews() {
        toolbar = findViewById(R.id.toolbar_client);
        tvToolbarRoutePill = findViewById(R.id.tv_toolbar_route_pill);
        ivToolbarRouteDot = findViewById(R.id.iv_toolbar_route_dot);

        pageStatus = findViewById(R.id.page_status);
        pagePair = findViewById(R.id.page_pair);
        pageSettings = findViewById(R.id.page_settings);
        bottomNavCard = findViewById(R.id.bottom_navigation_card);

        navTabStatus = findViewById(R.id.nav_tab_status);
        navTabPair = findViewById(R.id.nav_tab_pair);
        navTabSettings = findViewById(R.id.nav_tab_settings);
        ivNavStatus = findViewById(R.id.iv_nav_status);
        ivNavPair = findViewById(R.id.iv_nav_pair);
        ivNavSettings = findViewById(R.id.iv_nav_settings);
        tvNavStatus = findViewById(R.id.tv_nav_status);
        tvNavPair = findViewById(R.id.tv_nav_pair);
        tvNavSettings = findViewById(R.id.tv_nav_settings);

        tvRouteStatus = findViewById(R.id.tv_route_status);
        tvLanDiscovery = findViewById(R.id.tv_lan_discovery);
        tvQueueStats = findViewById(R.id.tv_queue_stats);
        tvLastSync = findViewById(R.id.tv_last_sync);
        tvLastError = findViewById(R.id.tv_last_error);
        tvNotifPermStatus = findViewById(R.id.tv_notif_perm_status);
        tvToastPermStatus = findViewById(R.id.tv_toast_perm_status);
        tvPairedServerInfo = findViewById(R.id.tv_paired_server_info);

        switchCaptureEnabled = findViewById(R.id.switch_capture_enabled);
        switchToastsEnabled = findViewById(R.id.switch_toasts_enabled);
        switchMediaEnabled = findViewById(R.id.switch_media_enabled);
        switchMediaWifiOnly = findViewById(R.id.switch_media_wifi_only);
        switchPitchBlack = findViewById(R.id.switch_pitch_black);
        chipGroupTheme = findViewById(R.id.chip_group_theme);

        etPairingCode = findViewById(R.id.et_pairing_code);
        etTailnetHost = findViewById(R.id.et_tailnet_host);
        etLanHost = findViewById(R.id.et_lan_host);
        etPort = findViewById(R.id.et_port);
        etDeviceName = findViewById(R.id.et_device_name);
    }

    private void setupInsetsAndBottomDock() {
        View root = findViewById(android.R.id.content);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            boolean imeVisible = insets.isVisible(WindowInsetsCompat.Type.ime());
            if (bottomNavCard != null) {
                bottomNavCard.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
                int bottomInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
                CoordinatorLayout.LayoutParams lp = (CoordinatorLayout.LayoutParams) bottomNavCard.getLayoutParams();
                lp.bottomMargin = Math.max(bottomInset, Math.round(12 * getResources().getDisplayMetrics().density));
                bottomNavCard.setLayoutParams(lp);
            }
            return insets;
        });

        navTabStatus.setOnClickListener(v -> selectTab(TAB_STATUS, true));
        navTabPair.setOnClickListener(v -> selectTab(TAB_PAIR, true));
        navTabSettings.setOnClickListener(v -> selectTab(TAB_SETTINGS, true));
    }

    private void selectTab(int tab, boolean haptic) {
        currentTab = tab;
        if (haptic && bottomNavCard != null) {
            bottomNavCard.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        }

        pageStatus.setVisibility(tab == TAB_STATUS ? View.VISIBLE : View.GONE);
        pagePair.setVisibility(tab == TAB_PAIR ? View.VISIBLE : View.GONE);
        pageSettings.setVisibility(tab == TAB_SETTINGS ? View.VISIBLE : View.GONE);

        int activeColor = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorPrimary, Color.WHITE);
        int inactiveColor = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);

        styleTabItem(navTabStatus, ivNavStatus, tvNavStatus, tab == TAB_STATUS, activeColor, inactiveColor);
        styleTabItem(navTabPair, ivNavPair, tvNavPair, tab == TAB_PAIR, activeColor, inactiveColor);
        styleTabItem(navTabSettings, ivNavSettings, tvNavSettings, tab == TAB_SETTINGS, activeColor, inactiveColor);

        if (toolbar != null) {
            if (tab == TAB_PAIR) {
                toolbar.setTitle(R.string.client_tab_pair);
            } else if (tab == TAB_SETTINGS) {
                toolbar.setTitle(R.string.client_tab_settings);
            } else {
                toolbar.setTitle(R.string.client_tab_status);
            }
        }
    }

    private void styleTabItem(View tabContainer, ImageView icon, TextView label,
                              boolean selected, int activeColor, int inactiveColor) {
        tabContainer.setBackgroundResource(selected ? R.drawable.bg_glass_pill_tonal : 0);
        icon.setColorFilter(selected ? activeColor : inactiveColor);
        label.setTextColor(selected ? activeColor : inactiveColor);
    }

    private void setupListeners() {
        MaterialButton btnTest = findViewById(R.id.btn_test_connection);
        MaterialButton btnSyncNow = findViewById(R.id.btn_sync_now);
        MaterialButton btnSyncCatalog = findViewById(R.id.btn_sync_catalog);
        MaterialButton btnGrantNotif = findViewById(R.id.btn_grant_notif_perm);
        MaterialButton btnGrantToast = findViewById(R.id.btn_grant_toast_perm);
        MaterialButton btnScanQr = findViewById(R.id.btn_scan_qr);
        MaterialButton btnApplyPairing = findViewById(R.id.btn_apply_pairing);
        MaterialButton btnSaveConfig = findViewById(R.id.btn_save_config);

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
        switchPitchBlack.setOnCheckedChangeListener((b, checked) -> {
            if (b.isPressed()) {
                configManager.setPitchBlack(checked);
                recreate();
            }
        });

        chipGroupTheme.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            String selected = "grey";
            if (id == R.id.chip_theme_purple) selected = "purple";
            else if (id == R.id.chip_theme_blue) selected = "blue";
            else if (id == R.id.chip_theme_green) selected = "green";
            else if (id == R.id.chip_theme_orange) selected = "orange";

            if (!selected.equals(configManager.getThemeColor())) {
                configManager.setThemeColor(selected);
                recreate();
            }
        });

        btnGrantNotif.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        btnGrantToast.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));

        btnScanQr.setOnClickListener(v -> launchQrScanner());
        btnApplyPairing.setOnClickListener(v -> {
            String code = etPairingCode.getText() != null ? etPairingCode.getText().toString().trim() : "";
            applyPairingCodeText(code);
        });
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

    private void launchQrScanner() {
        ScanOptions options = new ScanOptions();
        options.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
        options.setPrompt(getString(R.string.client_qr_scan_prompt));
        options.setBeepEnabled(false);
        options.setOrientationLocked(true);
        options.setCaptureActivity(ClientQrCaptureActivity.class);
        qrScanLauncher.launch(options);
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
        switchPitchBlack.setChecked(configManager.isPitchBlack());

        String theme = configManager.getThemeColor();
        if ("purple".equals(theme)) chipGroupTheme.check(R.id.chip_theme_purple);
        else if ("blue".equals(theme)) chipGroupTheme.check(R.id.chip_theme_blue);
        else if ("green".equals(theme)) chipGroupTheme.check(R.id.chip_theme_green);
        else if ("orange".equals(theme)) chipGroupTheme.check(R.id.chip_theme_orange);
        else chipGroupTheme.check(R.id.chip_theme_grey);

        etTailnetHost.setText(configManager.getTailnetHost());
        etLanHost.setText(configManager.getLanHostHint());
        etPort.setText(String.valueOf(configManager.getPort()));
        etDeviceName.setText(configManager.getDeviceName());
    }

    private void applyPairingCodeText(String code) {
        try {
            PairingConfig parsed = PairingConfig.fromPairingCode(code);
            configManager.applyPairingConfig(parsed);
            if (etPairingCode != null) etPairingCode.setText("");
            populateFormFields();
            LanDiscoveryManager.getInstance(this).restartDiscovery();
            Toast.makeText(this, getString(R.string.client_toast_paired, parsed.serverName), Toast.LENGTH_LONG).show();
            selectTab(TAB_STATUS, true);

            ClientSyncEngine engine = ClientSyncEngine.getInstance(this);
            engine.testConnection((ok, serverName, route, err) -> runOnUiThread(() -> {
                if (ok) {
                    Toast.makeText(this, getString(R.string.client_toast_test_ok, serverName, route), Toast.LENGTH_SHORT).show();
                }
                refreshStatus();
            }));
            engine.syncInstalledAppCatalog(null);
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
            tvToolbarRoutePill.setText(R.string.client_pill_unpaired);
            tvPairedServerInfo.setVisibility(View.GONE);
        } else {
            tvPairedServerInfo.setVisibility(View.VISIBLE);
            tvPairedServerInfo.setText(getString(R.string.client_paired_server_format, configManager.getServerName()));
            String route = configManager.getLastRoute();
            if (VaultProtocol.ROUTE_LAN.equals(route)) {
                tvRouteStatus.setText(R.string.client_route_lan);
                tvToolbarRoutePill.setText(R.string.client_pill_lan);
            } else if (VaultProtocol.ROUTE_TAILNET.equals(route)) {
                tvRouteStatus.setText(R.string.client_route_tailnet);
                tvToolbarRoutePill.setText(R.string.client_pill_tailnet);
            } else {
                tvRouteStatus.setText(R.string.client_route_offline);
                tvToolbarRoutePill.setText(R.string.client_pill_offline);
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
