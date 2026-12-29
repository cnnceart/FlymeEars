package io.github.cnnceart.flymeears.setup;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import io.github.cnnceart.flymeears.BuildConfig;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.Verification;
import io.github.cnnceart.flymeears.host.HostUiSupport;
import io.github.cnnceart.flymeears.host.MeizuBrokerBridge;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.cnnceart.flymeears.ipc.BrokerClient;

/**
 * Permission onboarding plus per-device experimental capability opt-in.
 * Does not control transports directly: all opt-in changes go through the Broker IPC.
 */
public final class SetupActivity extends Activity {
    private static final String[] PERMISSIONS = {
            Manifest.permission.BLUETOOTH_CONNECT};

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private BrokerClient brokerClient;
    private TextView status;
    private LinearLayout deviceContainer;
    private TextView optInStatus;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        brokerClient = new BrokerClient(this, BuildConfig.APPLICATION_ID + ".broker");

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(28), pad, pad);

        root.addView(text("FlymeEars 设置", 22));
        status = text("", 15);
        status.setPadding(0, dp(12), 0, dp(12));
        root.addView(status);
        root.addView(text("首次使用步骤：\n1. 在本页授予「附近设备」权限\n2. 在 LSPosed 中启用 FlymeEars，并勾选 SystemUI 与魅族耳机\n3. 重启手机", 14));

        Button grant = button("授予附近设备权限");
        grant.setOnClickListener(v -> requestPermissions(PERMISSIONS, 1));
        root.addView(grant);

        Button settings = button("打开系统蓝牙设置");
        settings.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        root.addView(settings);

        TextView section = text("已识别的第三方耳机（实验能力按设备授权）", 17);
        section.setPadding(0, dp(28), 0, dp(8));
        root.addView(section);
        root.addView(text("仅勾选的能力才会对第三方耳机下发；命令仍须耳机回读确认后界面才更新。", 13));

        Button refresh = button("刷新设备与授权状态");
        refresh.setOnClickListener(v -> refreshBrokerAndDevices());
        root.addView(refresh);

        deviceContainer = new LinearLayout(this);
        deviceContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(deviceContainer);

        optInStatus = text("", 13);
        root.addView(optInStatus);

        Button done = button("完成");
        done.setOnClickListener(v -> finish());
        root.addView(done);

        scroll.addView(root);
        setContentView(scroll, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        refreshStatus();
        if (!granted()) requestPermissions(PERMISSIONS, 1);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        refreshBrokerAndDevices();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        if (brokerClient != null) brokerClient.disconnect();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        refreshStatus();
        refreshBrokerAndDevices();
    }

    private boolean granted() {
        for (String permission : PERMISSIONS) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    private void refreshStatus() {
        status.setText(granted()
                ? "附近设备权限已授予。第三方耳机接入由模块进程 Broker 统一管理；支持宿主版本 "
                        + "100.12.23 的魅族耳机 App 与系统弹窗会自动投影。"
                : "需要「附近设备」权限，模块才能建立私有控制通道。未授权时不会显示虚假设备状态。");
    }

    /** Explicit refresh after launch/permission grant; read-only listSnapshots stays pure. */
    private void refreshBrokerAndDevices() {
        worker.execute(() -> {
            brokerClient.refreshFacts();
            final List<DeviceSnapshot> snapshots = brokerClient.listSnapshots();
            main.post(() -> renderDevices(snapshots));
        });
    }

    private void renderDevices(List<DeviceSnapshot> snapshots) {
        deviceContainer.removeAllViews();
        if (snapshots.isEmpty()) {
            deviceContainer.addView(text("尚未识别到第三方耳机。请先在系统蓝牙中连接耳机。", 14));
            return;
        }
        long now = System.currentTimeMillis();
        for (DeviceSnapshot snapshot : snapshots) {
            DeviceId id = snapshot.id();
            MeizuProjection projection = MeizuProjection.project(snapshot, HostUiSupport.full(),
                    java.util.Collections.emptySet(), now, MeizuBrokerBridge.DEFAULT_TTL_MILLIS);
            String shortLabel = projection != null ? projection.name() : id.address();
            String label = shortLabel + "\n适配器: " + snapshot.identity().adapterId()
                    + "   状态: " + (projection != null ? projection.connection().name() : "UNKNOWN");
            TextView header = text(label, 15);
            header.setPadding(0, dp(16), 0, dp(4));
            deviceContainer.addView(header);

            boolean anyExperimental = false;
            for (Capability cap : Capability.values()) {
                if (snapshot.capabilities().verification(cap) != Verification.EXPERIMENTAL) continue;
                anyExperimental = true;
                CheckBox box = new CheckBox(this);
                box.setText(cap.name());
                box.setTextSize(14);
                worker.execute(() -> {
                    Set<Capability> current = brokerClient.getOptIn(id);
                    main.post(() -> box.setChecked(current.contains(cap)));
                });
                box.setOnCheckedChangeListener((buttonView, isChecked) -> {
                    worker.execute(() -> {
                        Set<Capability> next = brokerClient.getOptIn(id);
                        Set<Capability> mutable = new java.util.HashSet<>(next);
                        if (isChecked) mutable.add(cap); else mutable.remove(cap);
                        Set<Capability> saved = brokerClient.setOptIn(id, mutable);
                        main.post(() -> optInStatus.setText("已保存 " + shortLabel + " 的实验授权: " + saved));
                    });
                });
                deviceContainer.addView(box);
            }
            if (!anyExperimental) {
                deviceContainer.addView(text("该适配器没有实验能力项。", 13));
            }
        }
    }

    private TextView text(String value, float size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        return view;
    }

    private Button button(String label) {
        Button button = new Button(this);
        button.setText(label);
        return button;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
