package io.github.cnnceart.flymeears.host.hooks;

import android.app.Activity;
import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Resources;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.lang.ref.WeakReference;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.host.CardNameRewriter;
import io.github.cnnceart.flymeears.host.HostSymbol;
import io.github.cnnceart.flymeears.host.MeizuHostProfile;
import io.github.cnnceart.flymeears.host.MeizuHostSession;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.libxposed.api.XposedModule;

/**
 * Visual projection hooks in the earphone host process: detail hero art, scan row icons,
 * native popup artwork/charging/close behavior, and the device-center name rewrite.
 * All decisions come from {@link MeizuHostSession}; unmanaged devices stay untouched.
 */
public final class MeizuVisualHooks {
    private static final String TAG = "FlymeEars";
    private static final String EARPHONE_PACKAGE = "com.meizu.earphone";
    private static final String OPPO_ADAPTER_ID = "oppo-enco";
    private static final int HERO_TAG = 0x0f1e0004;
    private static final int HERO_ART_NAME_TAG = 0x0f1e0005;

    private static volatile MeizuHostSession session;
    private static final ConcurrentHashMap<String, WeakReference<Activity>> POPUP_BY_MAC =
            new ConcurrentHashMap<>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static boolean installed;
    private static ClassLoader installedLoader;

    private MeizuVisualHooks() { }

    private interface Step { void run() throws Exception; }

    public static synchronized void install(XposedModule module, ClassLoader loader,
                                             MeizuHostSession hostSession) {
        if (module == null || loader == null || hostSession == null) return;
        MeizuHostProfile profile = hostSession.profile();
        if (profile == null || !profile.supported()) return;
        if (installed && installedLoader == loader) return;
        installed = true;
        installedLoader = loader;
        session = hostSession;

        step("hero-art", () -> installHeroArt(module, loader, profile));
        step("scan-icon", () -> installScanIcon(module, loader, profile));
        step("popup-visual", () -> installPopup(module, loader, profile));
        step("card-name", () -> installCardName(module, loader, profile));
        installPopupLifecycle(session);
        Log.i(TAG, "visual hooks: 安装完成 profile=" + profile.profileId());
    }

    private static void step(String name, Step body) {
        try {
            body.run();
        } catch (Throwable error) {
            Log.w(TAG, "visual hooks: 跳过 " + name + ": " + error.getMessage());
        }
    }

    // ------------------------------------------------------------------ detail hero

    private static void installHeroArt(XposedModule module, ClassLoader loader,
                                       MeizuHostProfile profile) throws Exception {
        Class<?> viewHolder = Class.forName(
                "androidx.recyclerview.widget.RecyclerView$ViewHolder", false, loader);
        Class<?> cfgAdapter = Class.forName(profile.require(HostSymbol.CFG_ADAPTER_CLASS), false, loader);
        Method bind = HostReflect.declaredMethod(cfgAdapter, "onBindViewHolder", viewHolder, int.class);
        module.hook(bind).intercept(chain -> {
            Object result = chain.proceed();
            try {
                coverHero(chain.getThisObject(), chain.getArg(0), session);
            } catch (Throwable error) {
                Log.w(TAG, "visual: 详情页配图失败", error);
            }
            return result;
        });
    }

    private static void coverHero(Object adapter, Object holder, MeizuHostSession hostSession) {
        if (adapter == null || holder == null || hostSession == null) return;
        Object view = itemView(holder);
        if (!(view instanceof FrameLayout)) return;
        FrameLayout root = (FrameLayout) view;
        Context context = root.getContext();
        int spatialId = context.getResources().getIdentifier("cfg_spatialView", "id", context.getPackageName());
        if (spatialId == 0) return;
        View spatial = root.findViewById(spatialId);
        if (spatial == null) return;

        Activity activity = null;
        Object owner = HostReflect.readOptional(adapter, "c");
        if (owner instanceof Activity) activity = (Activity) owner;
        if (activity == null) activity = unwrapActivity(context);
        String deviceId = activity != null ? pageDeviceId(activity) : null;
        if (deviceId == null || !hostSession.isManaged(deviceId)) return;

        DeviceSnapshot snapshot = hostSession.snapshot(deviceId);
        boolean oppo = snapshot != null && OPPO_ADAPTER_ID.equals(snapshot.identity().adapterId());
        String artName = oppo ? "enco_art.png" : "generic_art.png";

        spatial.setVisibility(View.GONE);
        Object tag = root.getTag(HERO_TAG);
        ImageView image;
        if (tag instanceof ImageView) {
            image = (ImageView) tag;
        } else {
            image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            image.setBackgroundColor(Color.TRANSPARENT);
            int height = Math.round(300 * context.getResources().getDisplayMetrics().density);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, height);
            params.gravity = Gravity.CENTER_HORIZONTAL;
            root.addView(image, params);
            root.setTag(HERO_TAG, image);
        }
        if (!artName.equals(image.getTag(HERO_ART_NAME_TAG))) {
            Bitmap bitmap = HostArt.load(context, artName);
            if (bitmap != null) {
                image.setImageBitmap(bitmap);
                image.setTag(HERO_ART_NAME_TAG, artName);
                Log.i(TAG, "visual: 详情页产品图已按 " + snapshot.identity().adapterId() + " 替换");
            }
        }
    }

    // ------------------------------------------------------------------ scan icon

    private static void installScanIcon(XposedModule module, ClassLoader loader,
                                        MeizuHostProfile profile) throws Exception {
        Class<?> viewHolder = Class.forName(
                "androidx.recyclerview.widget.RecyclerView$ViewHolder", false, loader);
        Class<?> scanAdapter = Class.forName(profile.require(HostSymbol.SCAN_ADAPTER_CLASS), false, loader);
        Method bind = HostReflect.declaredMethod(scanAdapter, "onBindViewHolder", viewHolder, int.class);
        module.hook(bind).intercept(chain -> {
            Object result = chain.proceed();
            try {
                paintScanIcon(chain.getThisObject(), chain.getArg(0), chain.getArg(1), session, profile);
            } catch (Throwable error) {
                Log.w(TAG, "visual: 扫描行图标失败", error);
            }
            return result;
        });
    }

    private static void paintScanIcon(Object adapter, Object holder, Object posArg,
                                      MeizuHostSession hostSession, MeizuHostProfile profile) {
        if (adapter == null || holder == null || hostSession == null) return;
        Object view = itemView(holder);
        if (!(view instanceof ViewGroup)) return;
        ViewGroup root = (ViewGroup) view;
        String mac = scanRowAddress(adapter, posArg, root, hostSession, profile);
        if (mac == null || !hostSession.isManaged(mac)) return;
        DeviceSnapshot snapshot = hostSession.snapshot(mac);
        boolean oppo = snapshot != null && OPPO_ADAPTER_ID.equals(snapshot.identity().adapterId());
        Context context = root.getContext();
        int iconId = context.getResources().getIdentifier("scan_item_device_icon", "id", context.getPackageName());
        if (iconId == 0) return;
        View iconView = root.findViewById(iconId);
        if (!(iconView instanceof ImageView)) return;
        Bitmap bitmap = HostArt.load(context, oppo ? "enco_case.png" : "generic_case.png");
        if (bitmap != null) {
            ((ImageView) iconView).setImageBitmap(bitmap);
        }
    }

    private static String scanRowAddress(Object adapter, Object posArg, ViewGroup root,
                                         MeizuHostSession hostSession, MeizuHostProfile profile) {
        // Prefer adapter position -> l6.j field b (device address) from profile.
        if (posArg instanceof Integer) {
            try {
                Object listObj = HostReflect.readOptional(adapter, "f7091d");
                if (listObj instanceof List) {
                    List<?> list = (List<?>) listObj;
                    int pos = (Integer) posArg;
                    if (pos >= 0 && pos < list.size()) {
                        Object item = list.get(pos);
                        Object idObj = HostReflect.readOptional(item,
                                profile.require(HostSymbol.SCAN_ITEM_FIELD_DEVICE_ID));
                        if (idObj instanceof String) {
                            String candidate = (String) idObj;
                            if (hostSession.isManaged(candidate)) return candidate;
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        // Fallback: match a row TextView to a managed snapshot's display name or address.
        List<String> labels = new ArrayList<>();
        collectTexts(root, labels);
        for (DeviceSnapshot snapshot : hostSession.snapshots()) {
            String address = snapshot.id().address();
            MeizuProjection projection = hostSession.projection(address);
            List<String> names = new ArrayList<>();
            names.add(address);
            if (projection != null && projection.name() != null) names.add(projection.name());
            if (snapshot.identity().displayName() != null) names.add(snapshot.identity().displayName());
            for (String label : labels) {
                String trimmed = label == null ? "" : label.trim();
                for (String name : names) {
                    if (name != null && !name.isEmpty() && trimmed.equalsIgnoreCase(name)) {
                        return address;
                    }
                }
            }
        }
        return null;
    }

    private static void collectTexts(View view, List<String> out) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && text.length() > 0) out.add(text.toString());
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectTexts(group.getChildAt(i), out);
        }
    }

    // ------------------------------------------------------------------ native popup

    private static void installPopup(XposedModule module, ClassLoader loader,
                                     MeizuHostProfile profile) throws Exception {
        Class<?> fragmentClass = Class.forName(
                profile.require(HostSymbol.POPUP_FRAGMENT_CLASS), false, loader);
        Method onViewCreated = HostReflect.declaredMethod(fragmentClass, "onViewCreated",
                View.class, Bundle.class);
        module.hook(onViewCreated).intercept(chain -> {
            Object result = chain.proceed();
            try {
                applyPopup(session, chain.getThisObject(), (View) chain.getArg(0));
            } catch (Throwable error) {
                Log.w(TAG, "popup visual: 修正弹窗失败", error);
            }
            return result;
        });

        Class<?> dialogClass = Class.forName(
                profile.require(HostSymbol.POPUP_ACTIVITY_CLASS), false, loader);
        Method onDestroy = HostReflect.declaredMethod(dialogClass, "onDestroy");
        module.hook(onDestroy).intercept(chain -> {
            Object result = chain.proceed();
            Object self = chain.getThisObject();
            for (Map.Entry<String, WeakReference<Activity>> entry : POPUP_BY_MAC.entrySet()) {
                Activity activity = entry.getValue().get();
                if (activity == null || activity == self) POPUP_BY_MAC.remove(entry.getKey(), entry.getValue());
            }
            return result;
        });
    }

    private static void applyPopup(MeizuHostSession hostSession, Object fragment, View root) {
        if (hostSession == null || fragment == null || root == null) return;
        Object device = HostReflect.readOptional(fragment, "mMzfpDevice");
        if (device == null) return;
        String mac = null;
        try {
            Object bt = device.getClass().getMethod("getBluetoothDevice").invoke(device);
            if (bt instanceof BluetoothDevice) mac = ((BluetoothDevice) bt).getAddress();
        } catch (Throwable ignored) { }
        if (mac == null || !hostSession.isManaged(mac)) return;

        DeviceSnapshot snapshot = hostSession.snapshot(mac);
        boolean oppo = snapshot == null || OPPO_ADAPTER_ID.equals(snapshot.identity().adapterId());
        setImage(root, "iv_tws_box", oppo ? "enco_case.png" : "generic_case.png");
        setImage(root, "iv_tws_left", oppo ? "enco_bud_left.png" : "generic_bud_left.png");
        setImage(root, "iv_tws_right", oppo ? "enco_bud_right.png" : "generic_bud_right.png");

        MeizuProjection projection = hostSession.projection(mac);
        int rawBox = rawBattery(device, "getBoxBattery");
        int rawLeft = rawBattery(device, "getLeftBattery");
        int rawRight = rawBattery(device, "getRightBattery");
        Integer box = projection != null && projection.caseBattery() != null
                ? projection.caseBattery() : decodeBattery(rawBox);
        Integer left = projection != null && projection.leftBattery() != null
                ? projection.leftBattery() : decodeBattery(rawLeft);
        Integer right = projection != null && projection.rightBattery() != null
                ? projection.rightBattery() : decodeBattery(rawRight);
        boolean boxCharging = projection != null && projection.caseCharging() != null
                ? projection.caseCharging() : (rawBox & 0x80) != 0;
        boolean leftCharging = projection != null && projection.leftCharging() != null
                ? projection.leftCharging() : (rawLeft & 0x80) != 0;
        boolean rightCharging = projection != null && projection.rightCharging() != null
                ? projection.rightCharging() : (rawRight & 0x80) != 0;

        applyPart(root, "box_charge_content", "iv_box_icon", "iv_bat_charge", box, boxCharging);
        applyPart(root, "left_charge_content", "iv_left_icon", "iv_left_charge", left, leftCharging);
        applyPart(root, "right_charge_content", "iv_right_icon", "iv_right_charge", right, rightCharging);

        View nameView = findByName(root, "nameTextView");
        if (nameView instanceof TextView && projection != null && projection.name() != null) {
            ((TextView) nameView).setText(projection.name());
        }

        Activity activity = unwrapActivity(root.getContext());
        if (activity != null) POPUP_BY_MAC.put(mac.toUpperCase(Locale.ROOT), new WeakReference<>(activity));
        Log.i(TAG, "popup visual: 已投影弹窗 mac=" + mac + " left=" + left + " right=" + right + " box=" + box);
    }

    private static Integer decodeBattery(int raw) {
        return raw < 0 ? null : (raw & 0x7f);
    }

    private static int rawBattery(Object device, String methodName) {
        try {
            Object value = device.getClass().getMethod(methodName).invoke(device);
            return value instanceof Number ? ((Number) value).intValue() : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static void applyPart(View root, String contentId, String iconId, String chargeId,
                                  Integer level, boolean charging) {
        boolean present = level != null && level >= 0;
        setVisibility(root, contentId, present ? View.VISIBLE : View.INVISIBLE);
        setVisibility(root, iconId, present ? View.VISIBLE : View.INVISIBLE);
        setVisibility(root, chargeId, present && charging ? View.VISIBLE : View.INVISIBLE);
    }

    private static void setVisibility(View root, String idName, int visibility) {
        View target = findByName(root, idName);
        if (target != null) target.setVisibility(visibility);
    }

    private static void setImage(View root, String idName, String artName) {
        View target = findByName(root, idName);
        if (target instanceof ImageView) {
            Bitmap bitmap = HostArt.load(root.getContext(), artName);
            if (bitmap != null) ((ImageView) target).setImageBitmap(bitmap);
        }
    }

    private static View findByName(View root, String idName) {
        if (root == null) return null;
        int id = root.getResources().getIdentifier(idName, "id", EARPHONE_PACKAGE);
        return id == 0 ? null : root.findViewById(id);
    }

    private static void installPopupLifecycle(MeizuHostSession hostSession) {
        hostSession.addListener(new MeizuHostSession.Listener() {
            @Override public void onSnapshot(DeviceSnapshot snapshot) {
                if (snapshot == null) return;
                String key = snapshot.id().address().toUpperCase(Locale.ROOT);
                WeakReference<Activity> ref = POPUP_BY_MAC.get(key);
                if (ref == null) return;
                if (!hostSession.isConnected(snapshot.id().address())) closeTracked(key, ref);
            }

            @Override public void onConnectionChanged(boolean connected) {
                if (!connected) {
                    for (Map.Entry<String, WeakReference<Activity>> entry : POPUP_BY_MAC.entrySet()) {
                        closeTracked(entry.getKey(), entry.getValue());
                    }
                }
            }
        });
    }

    private static void closeTracked(String key, WeakReference<Activity> ref) {
        Activity activity = ref.get();
        POPUP_BY_MAC.remove(key, ref);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        MAIN.post(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed()) {
                Log.i(TAG, "popup visual: 受管设备断开，关闭弹窗 " + key);
                activity.finish();
            }
        });
    }

    // ------------------------------------------------------------------ card full name

    private static void installCardName(XposedModule module, ClassLoader loader,
                                        MeizuHostProfile profile) throws Exception {
        Class<?> spClass = Class.forName(profile.require(HostSymbol.SP_PROVIDER_CLASS), false, loader);
        Method query = HostReflect.declaredMethod(spClass, "query", Uri.class, String[].class,
                String.class, String[].class, String.class);
        module.hook(query).intercept(chain -> {
            Object result = chain.proceed();
            try {
                return rewriteCardCursor(session, result);
            } catch (Throwable error) {
                Log.w(TAG, "card name: 改写失败", error);
                return result;
            }
        });
    }

    private static Object rewriteCardCursor(MeizuHostSession hostSession, Object result) {
        if (hostSession == null || !(result instanceof Cursor)) return result;
        Cursor cursor = (Cursor) result;
        String[] columns = cursor.getColumnNames();
        int valueIndex = cursor.getColumnIndex("value");
        if (valueIndex < 0) return result;

        List<String> fullNames = new ArrayList<>();
        for (DeviceSnapshot snapshot : hostSession.snapshots()) {
            MeizuProjection projection = hostSession.projection(snapshot.id().address());
            if (projection != null && projection.name() != null) fullNames.add(projection.name());
        }
        if (fullNames.isEmpty()) return result;

        boolean changed = false;
        List<Object[]> rows = new ArrayList<>();
        if (cursor.moveToFirst()) {
            do {
                Object[] row = new Object[columns.length];
                for (int i = 0; i < columns.length; i++) {
                    row[i] = cursor.isNull(i) ? null : cursor.getString(i);
                }
                if (row[valueIndex] instanceof String) {
                    String updated = (String) row[valueIndex];
                    for (String full : fullNames) updated = CardNameRewriter.withFullName(updated, full);
                    if (!updated.equals(row[valueIndex])) {
                        row[valueIndex] = updated;
                        changed = true;
                    }
                }
                rows.add(row);
            } while (cursor.moveToNext());
        }
        if (!changed) return result;
        MatrixCursor out = new MatrixCursor(columns);
        for (Object[] row : rows) out.addRow(row);
        cursor.close();
        return out;
    }

    // ------------------------------------------------------------------ helpers

    private static Object itemView(Object holder) {
        try {
            return holder.getClass().getField("itemView").get(holder);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String pageDeviceId(Activity activity) {
        try {
            Method method = HostReflect.methodByArity(activity.getClass(), "getDeviceId", 0);
            Object value = method.invoke(activity);
            return value instanceof String && !((String) value).isEmpty() ? (String) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Activity unwrapActivity(Context context) {
        Context current = context;
        for (int i = 0; i < 8 && current != null; i++) {
            if (current instanceof Activity) return (Activity) current;
            if (!(current instanceof ContextWrapper)) return null;
            current = ((ContextWrapper) current).getBaseContext();
        }
        return null;
    }
}
