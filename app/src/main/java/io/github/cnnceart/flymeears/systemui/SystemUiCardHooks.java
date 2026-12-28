package io.github.cnnceart.flymeears.systemui;

import android.content.Context;
import android.widget.ImageView;
import android.widget.TextView;
import java.lang.reflect.Method;
import io.github.cnnceart.flymeears.core.DeviceId;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.hook.Artwork;
import io.github.cnnceart.flymeears.host.MeizuBrokerBridge;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.libxposed.api.XposedModule;
import android.util.Log;

/** SystemUI device-center card artwork and charging indicator driven by the v2 Broker bridge. */
public final class SystemUiCardHooks {
    private static final String TAG = "FlymeEars";
    private static final String EARPHONE_PACKAGE = "com.meizu.earphone";
    private static final String OPPO_ADAPTER_ID = "oppo-enco";
    private static final ThreadLocal<Boolean> IN_BATTERY_TEXT = ThreadLocal.withInitial(() -> false);

    private static boolean installed;
    private static ClassLoader installedLoader;

    private SystemUiCardHooks() { }

    public static synchronized void install(XposedModule module, ClassLoader loader) {
        if (module == null || loader == null) return;
        if (installed && installedLoader == loader) return;
        installed = true;
        installedLoader = loader;
        try {
            Method setImageResource = ImageView.class.getDeclaredMethod("setImageResource", int.class);
            module.hook(setImageResource).intercept(chain -> {
                ImageView view = (ImageView) chain.getThisObject();
                if (!isPluginView(view)) return chain.proceed();
                int id = ((Number) chain.getArg(0)).intValue();
                if (isPluginBox(view) || isCardBoxResource(view, id)) {
                    String art = cardArt();
                    if (art != null && Artwork.applyChecked(view, art, 500)) {
                        Log.i(TAG, "card: 设备中心卡片大图已替换 " + art);
                        return null;
                    }
                }
                return chain.proceed();
            });

            Method setText = TextView.class.getDeclaredMethod("setText", CharSequence.class);
            module.hook(setText).intercept(chain -> {
                Object result = chain.proceed();
                if (chain.getThisObject() instanceof TextView && !IN_BATTERY_TEXT.get()) {
                    try {
                        decorateBatteryText((TextView) chain.getThisObject());
                    } catch (Throwable error) {
                        Log.w(TAG, "card: 修正电量文字失败", error);
                    }
                }
                return result;
            });
            Log.i(TAG, "card: 设备中心卡片 Hook 已挂载");
        } catch (Throwable error) {
            Log.e(TAG, "card: 设备中心卡片 Hook 安装失败", error);
        }
    }

    private static String cardArt() {
        MeizuBrokerBridge bridge = currentBridge();
        if (bridge == null) return null;
        DeviceSnapshot snapshot = cardSnapshot(bridge);
        if (snapshot == null) return null;
        boolean oppo = OPPO_ADAPTER_ID.equals(snapshot.identity().adapterId());
        return oppo ? Artwork.CARD : Artwork.GENERIC_CASE;
    }

    private static DeviceSnapshot cardSnapshot(MeizuBrokerBridge bridge) {
        String address = BrokerSystemUiSession.current() != null
                ? BrokerSystemUiSession.current().cardDeviceAddress() : null;
        if (address == null) return null;
        try {
            return bridge.snapshot(DeviceId.bluetooth(address));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static MeizuBrokerBridge currentBridge() {
        BrokerSystemUiSession current = BrokerSystemUiSession.current();
        return current == null ? null : current.bridge();
    }

    private static void decorateBatteryText(TextView view) {
        String side = batterySide(view);
        if (side == null) return;
        MeizuBrokerBridge bridge = currentBridge();
        if (bridge == null) return;
        DeviceSnapshot snapshot = cardSnapshot(bridge);
        if (snapshot == null) return;
        DeviceId id = snapshot.id();
        MeizuProjection projection = bridge.project(id, bridge.optIn(id));
        if (projection == null) return;

        CharSequence current = view.getText();
        String base = current == null ? "" : current.toString().replace("⚡", "");
        Integer projected = sideBattery(projection, side);
        if (base.equals("-1%") || base.equals("--")) {
            base = projected != null && projected >= 0 ? projected + "%" : "--";
        }
        boolean charging = sideCharging(projection, side);
        String next = charging ? base + "⚡" : base;
        String shown = current == null ? "" : current.toString();
        if (!next.equals(shown)) {
            IN_BATTERY_TEXT.set(true);
            try {
                view.setText(next);
            } finally {
                IN_BATTERY_TEXT.set(false);
            }
        }
    }

    private static Integer sideBattery(MeizuProjection projection, String side) {
        switch (side) {
            case "left": return projection.leftBattery();
            case "right": return projection.rightBattery();
            default: return projection.caseBattery();
        }
    }

    private static boolean sideCharging(MeizuProjection projection, String side) {
        Boolean value;
        switch (side) {
            case "left": value = projection.leftCharging(); break;
            case "right": value = projection.rightCharging(); break;
            default: value = projection.caseCharging(); break;
        }
        return value != null && value;
    }

    private static String batterySide(TextView view) {
        Context context = view.getContext();
        if (context == null || !EARPHONE_PACKAGE.equals(context.getPackageName())) return null;
        int id = view.getId();
        for (String name : new String[]{"left_charge_tv", "right_charge_tv", "box_charge_tv"}) {
            if (id == context.getResources().getIdentifier(name, "id", EARPHONE_PACKAGE)) {
                return name.startsWith("left") ? "left" : name.startsWith("right") ? "right" : "box";
            }
        }
        return null;
    }

    private static boolean isPluginView(ImageView view) {
        if (view == null) return false;
        Context context = view.getContext();
        return context != null && EARPHONE_PACKAGE.equals(context.getPackageName());
    }

    private static boolean isCardBoxResource(ImageView view, int id) {
        if (view == null || id == 0) return false;
        try {
            String name = view.getResources().getResourceName(id);
            return name != null && name.contains("dc_earphone_box");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isPluginBox(ImageView view) {
        if (view == null) return false;
        try {
            int id = view.getResources().getIdentifier("iv_plugin_earphone_box", "id", EARPHONE_PACKAGE);
            return id != 0 && view.getId() == id;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
