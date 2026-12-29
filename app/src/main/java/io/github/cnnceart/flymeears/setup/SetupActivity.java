package io.github.cnnceart.flymeears.setup;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import io.github.cnnceart.flymeears.BuildConfig;
import io.github.cnnceart.flymeears.R;
import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.ConnectionState;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.Observation;
import io.github.cnnceart.flymeears.core.Verification;
import io.github.cnnceart.flymeears.host.HostUiSupport;
import io.github.cnnceart.flymeears.host.MeizuBrokerBridge;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.cnnceart.flymeears.ipc.BrokerClient;
import io.github.cnnceart.flymeears.ipc.BrokerContract;

/**
 * User-facing onboarding, permission recovery, activation status and per-device experimental opt-in.
 * Raw protocol diagnostics are rendered only in debug builds (BuildConfig.DEVELOPER_UI).
 */
public final class SetupActivity extends Activity {
    private static final String PERMISSION = Manifest.permission.BLUETOOTH_CONNECT;
    private static final String PREFS = "flymeears_setup";
    private static final String KEY_PERMISSION_REQUESTED = "nearby_permission_requested";
    private static final long HOST_FRESH_MILLIS = 90_000L;
    private static final int REQUEST_NEARBY = 41;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    private BrokerClient brokerClient;
    private TextView permissionStatus;
    private TextView permissionExplain;
    private TextView permissionDeniedMessage;
    private TextView hostStatus;
    private TextView deviceEmpty;
    private TextView developerInfo;
    private Button btnGrant;
    private View cardExperimental;
    private LinearLayout deviceContainer;
    private LinearLayout experimentalContainer;
    private Map<String, Long> lastHostAges = Collections.emptyMap();
    private List<DeviceViewData> lastDevices = Collections.emptyList();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_setup);
        boolean night = (getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        Window window = getWindow();
        window.setDecorFitsSystemWindows(false);
        WindowInsetsController bars = window.getInsetsController();
        if (bars != null) {
            int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            bars.setSystemBarsAppearance(night ? 0 : lightBars, lightBars);
        }
        View root = findViewById(R.id.root);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsets.Type.systemBars());
            view.setPadding(0, systemBars.top, 0, systemBars.bottom);
            return insets;
        });
        root.requestApplyInsets();
        brokerClient = new BrokerClient(this, BrokerContract.authority(BuildConfig.APPLICATION_ID));

        permissionStatus = findViewById(R.id.permissionStatus);
        permissionExplain = findViewById(R.id.permissionExplain);
        permissionDeniedMessage = findViewById(R.id.permissionDeniedMessage);
        hostStatus = findViewById(R.id.hostStatus);
        deviceEmpty = findViewById(R.id.deviceEmpty);
        deviceContainer = findViewById(R.id.deviceContainer);
        experimentalContainer = findViewById(R.id.experimentalContainer);
        cardExperimental = findViewById(R.id.cardExperimental);
        developerInfo = findViewById(R.id.developerInfo);
        btnGrant = findViewById(R.id.btnGrant);
        View cardDeveloper = findViewById(R.id.cardDeveloper);
        Button btnCopy = findViewById(R.id.btnCopyDiagnostics);
        TextView aboutVersion = findViewById(R.id.aboutVersion);

        aboutVersion.setText(getString(R.string.about_template,
                BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE));
        cardDeveloper.setVisibility(BuildConfig.DEVELOPER_UI ? View.VISIBLE : View.GONE);
        btnCopy.setOnClickListener(v -> copyDiagnostics());
        btnGrant.setOnClickListener(v -> onGrantClicked());
        findViewById(R.id.btnBluetooth).setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        findViewById(R.id.btnRefresh).setOnClickListener(v -> refreshAll());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        if (brokerClient != null) brokerClient.disconnect();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_NEARBY) refreshAll();
    }

    private boolean granted() {
        return checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    private void onGrantClicked() {
        if (granted()) return;
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean asked = prefs.getBoolean(KEY_PERMISSION_REQUESTED, false);
        boolean rationale = shouldShowRequestPermissionRationale(PERMISSION);
        if (asked && !rationale) {
            openAppSettings();
            return;
        }
        prefs.edit().putBoolean(KEY_PERMISSION_REQUESTED, true).apply();
        requestPermissions(new String[]{PERMISSION}, REQUEST_NEARBY);
    }

    private void openAppSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }

    private void renderPermission(boolean granted) {
        permissionStatus.setText(granted ? R.string.permission_granted : R.string.permission_denied);
        permissionStatus.setTextColor(getColor(granted ? R.color.status_good : R.color.status_muted));
        if (granted) {
            permissionExplain.setVisibility(View.GONE);
            permissionDeniedMessage.setVisibility(View.GONE);
            btnGrant.setVisibility(View.GONE);
            return;
        }
        permissionExplain.setVisibility(View.VISIBLE);
        btnGrant.setVisibility(View.VISIBLE);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        boolean asked = prefs.getBoolean(KEY_PERMISSION_REQUESTED, false);
        boolean permanentlyDenied = asked && !shouldShowRequestPermissionRationale(PERMISSION);
        btnGrant.setText(permanentlyDenied ? R.string.btn_grant_settings : R.string.btn_grant);
        permissionDeniedMessage.setVisibility(asked ? View.VISIBLE : View.GONE);
    }

    /** Explicit refresh after launch/permission grant; all broker reads remain pure. */
    private void refreshAll() {
        final boolean granted = granted();
        renderPermission(granted);
        deviceEmpty.setText(granted ? R.string.devices_empty : R.string.devices_empty_no_permission);
        worker.execute(() -> {
            if (granted) brokerClient.refreshFacts();
            List<DeviceSnapshot> snapshots = granted
                    ? brokerClient.listSnapshots() : Collections.emptyList();
            Map<String, Long> hostAges = brokerClient.getHostSeenAges();
            List<DeviceViewData> devices = new ArrayList<>();
            long now = System.currentTimeMillis();
            for (DeviceSnapshot snapshot : snapshots) {
                Set<Capability> optIn = brokerClient.getOptIn(snapshot.id());
                MeizuProjection projection = MeizuProjection.project(snapshot, HostUiSupport.full(),
                        optIn, now, MeizuBrokerBridge.DEFAULT_TTL_MILLIS);
                devices.add(new DeviceViewData(snapshot, projection, optIn));
            }
            main.post(() -> renderData(granted, devices, hostAges));
        });
    }

    private void renderData(boolean granted, List<DeviceViewData> devices,
                            Map<String, Long> hostAges) {
        lastHostAges = hostAges;
        lastDevices = devices;
        renderHostStatus(hostAges);
        deviceContainer.removeAllViews();
        experimentalContainer.removeAllViews();
        boolean anyExperimental = false;
        if (granted) {
            for (DeviceViewData device : devices) {
                DeviceSnapshot snapshot = device.snapshot;
                MeizuProjection projection = device.projection;
                String name = deviceName(snapshot, projection);
                String state = deviceState(projection);
                TextView header = new TextView(this);
                header.setText(getString(R.string.device_header_template, name, state));
                header.setTextSize(16);
                header.setTypeface(Typeface.DEFAULT_BOLD);
                header.setPadding(0, dp(14), 0, dp(4));
                deviceContainer.addView(header);

                for (Capability cap : Capability.values()) {
                    if (snapshot.capabilities().verification(cap) != Verification.EXPERIMENTAL) continue;
                    anyExperimental = true;
                    CheckBox box = new CheckBox(this);
                    box.setText(capTitle(cap));
                    box.setTextSize(15);
                    box.setChecked(device.optIn.contains(cap));
                    box.setOnCheckedChangeListener((buttonView, isChecked) ->
                            onCapabilityToggled(snapshot.id(), cap, isChecked));
                    experimentalContainer.addView(box);

                    TextView desc = new TextView(this);
                    desc.setText(capDescription(cap));
                    desc.setTextSize(12);
                    desc.setLineSpacing(0f, 1.15f);
                    desc.setPadding(0, 0, 0, dp(8));
                    desc.setTextColor(getColor(R.color.status_muted));
                    experimentalContainer.addView(desc);
                }
            }
            deviceEmpty.setVisibility(devices.isEmpty() ? View.VISIBLE : View.GONE);
        } else {
            deviceEmpty.setVisibility(View.VISIBLE);
        }
        cardExperimental.setVisibility(anyExperimental ? View.VISIBLE : View.GONE);
        updateDeveloperInfo(granted, hostAges);
    }

    private void renderHostStatus(Map<String, Long> hostAges) {
        if (hostAges.isEmpty()) {
            hostStatus.setText(R.string.host_checking);
            return;
        }
        String system = fresh(hostAges.get(BrokerContract.HOST_SYSTEMUI))
                ? getString(R.string.host_connected) : getString(R.string.host_systemui_missing);
        String earphone = fresh(hostAges.get(BrokerContract.HOST_EARPHONE))
                ? getString(R.string.host_connected) : getString(R.string.host_earphone_missing);
        hostStatus.setText(getString(R.string.host_status_template, system, earphone));
    }

    private static boolean fresh(Long ageMillis) {
        return ageMillis != null && ageMillis >= 0L && ageMillis <= HOST_FRESH_MILLIS;
    }

    private void onCapabilityToggled(DeviceId id, Capability cap, boolean enabled) {
        worker.execute(() -> {
            Set<Capability> next = new HashSet<>(brokerClient.getOptIn(id));
            if (enabled) next.add(cap); else next.remove(cap);
            brokerClient.setOptIn(id, next);
            final String label = capTitle(cap);
            main.post(() -> {
                Toast.makeText(this, getString(R.string.experimental_saved, label),
                        Toast.LENGTH_SHORT).show();
                refreshAll();
            });
        });
    }

    private String deviceName(DeviceSnapshot snapshot, MeizuProjection projection) {
        if (projection != null && projection.name() != null && !projection.name().isEmpty()) {
            return projection.name();
        }
        String display = snapshot.identity().displayName();
        return display == null || display.isEmpty() ? getString(R.string.app_title) : display;
    }

    private String deviceState(MeizuProjection projection) {
        ConnectionState state = projection != null ? projection.connection() : null;
        if (state == ConnectionState.READY || state == ConnectionState.AUDIO_CONNECTED) {
            return getString(R.string.device_state_connected);
        }
        if (state == ConnectionState.PROTOCOL_CONNECTING || state == ConnectionState.RECONNECTING) {
            return getString(R.string.device_state_connecting);
        }
        return getString(R.string.device_state_disconnected);
    }

    private String capTitle(Capability cap) {
        switch (cap) {
            case HIGH_RESOLUTION: return getString(R.string.cap_high_resolution_title);
            case CUSTOM_EQ: return getString(R.string.cap_custom_eq_title);
            case LOW_LATENCY: return getString(R.string.cap_low_latency_title);
            case FIND_EARPHONE: return getString(R.string.cap_find_earphone_title);
            case BATTERY: return getString(R.string.cap_battery_title);
            case CHARGING_STATE: return getString(R.string.cap_charging_title);
            case WEAR_DETECTION: return getString(R.string.cap_wear_title);
            case NOISE_MODES: return getString(R.string.cap_noise_modes_title);
            case NOISE_LEVELS: return getString(R.string.cap_noise_levels_title);
            case CODEC_SELECTION: return getString(R.string.cap_codec_title);
            case EQ_PRESETS: return getString(R.string.cap_eq_presets_title);
            case DUAL_CONNECTION: return getString(R.string.cap_dual_connection_title);
            case RENAME_LOCAL: return getString(R.string.cap_rename_local_title);
            case RENAME_DEVICE: return getString(R.string.cap_rename_device_title);
            default: return getString(R.string.experimental_title);
        }
    }

    private String capDescription(Capability cap) {
        switch (cap) {
            case HIGH_RESOLUTION: return getString(R.string.cap_high_resolution_desc);
            case CUSTOM_EQ: return getString(R.string.cap_custom_eq_desc);
            case LOW_LATENCY: return getString(R.string.cap_low_latency_desc);
            case FIND_EARPHONE: return getString(R.string.cap_find_earphone_desc);
            default: return getString(R.string.cap_generic_desc);
        }
    }

    private void updateDeveloperInfo(boolean granted, Map<String, Long> hostAges) {
        if (!BuildConfig.DEVELOPER_UI) return;
        StringBuilder out = new StringBuilder();
        out.append("version=").append(BuildConfig.VERSION_NAME)
                .append("(").append(BuildConfig.VERSION_CODE).append(")\n");
        out.append("package=").append(BuildConfig.APPLICATION_ID)
                .append(" pid=").append(Process.myPid()).append("\n");
        out.append("granted=").append(granted).append("\n");
        out.append("hosts:\n");
        for (String host : BrokerContract.ALLOWED_HOST_PACKAGES) {
            Long age = hostAges.get(host);
            out.append("  ").append(host).append(" lastSeenMs=").append(age == null ? -1 : age)
                    .append(" fresh=").append(fresh(age)).append("\n");
        }
        for (DeviceViewData device : lastDevices) {
            DeviceSnapshot s = device.snapshot;
            out.append("device ").append(s.id().address())
                    .append(" adapter=").append(s.identity().adapterId())
                    .append(" connection=").append(s.value(Attribute.CONNECTION, ConnectionState.class))
                    .append(" epoch=").append(s.sessionEpoch())
                    .append(" revision=").append(s.revision()).append("\n");
            for (Capability cap : Capability.values()) {
                out.append("  cap ").append(cap.name())
                        .append(" verification=").append(s.capabilities().verification(cap))
                        .append(" optIn=").append(device.optIn.contains(cap)).append("\n");
            }
            for (Map.Entry<Attribute, Observation> entry : s.observations().entrySet()) {
                Observation obs = entry.getValue();
                out.append("  obs ").append(entry.getKey().name())
                        .append("=").append(obs.value())
                        .append(" source=").append(obs.source())
                        .append(" epoch=").append(obs.sessionEpoch()).append("\n");
            }
        }
        developerInfo.setText(out.toString());
    }

    private void copyDiagnostics() {
        if (!BuildConfig.DEVELOPER_UI) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("FlymeEars diagnostics",
                developerInfo.getText().toString()));
        Toast.makeText(this, R.string.diagnostics_copied, Toast.LENGTH_SHORT).show();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private static final class DeviceViewData {
        final DeviceSnapshot snapshot;
        final MeizuProjection projection;
        final Set<Capability> optIn;

        DeviceViewData(DeviceSnapshot snapshot, MeizuProjection projection, Set<Capability> optIn) {
            this.snapshot = snapshot;
            this.projection = projection;
            this.optIn = optIn == null ? Collections.emptySet() : new HashSet<>(optIn);
        }
    }
}
