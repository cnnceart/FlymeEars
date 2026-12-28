package io.github.cnnceart.flymeears.host.hooks;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.host.HostCommandMapper;
import io.github.cnnceart.flymeears.host.HostSymbol;
import io.github.cnnceart.flymeears.host.MeizuHostProfile;
import io.github.cnnceart.flymeears.host.MeizuHostSession;
import io.github.cnnceart.flymeears.host.PlatformCodecs;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Page/scan hooks for the verified Meizu host; all state comes from the Broker session. */
public final class MeizuPageHooks {
    private static final String TAG = "FlymeEars";
    private static final String ON_CREATE = "onCreate";
    /** Short delay to let the native scan ViewModel finish its lazy initialization. */
    private static final long SCAN_INJECT_DELAY_MS = 300L;
    private static final int ROW_TAG = 0x0f1e0011;
    private static final int INDICATOR_TAG = 0x0f1e0012;
    private static final String LDAC_TITLE = "LDAC";
    private static final String LDAC_DESC = "高解析无线音频，需耳机与手机同时支持";

    private static volatile WeakReference<Activity> CURRENT_CFG_ACTIVITY =
            new WeakReference<Activity>(null);
    private static boolean installed;
    private static ClassLoader installedLoader;

    private MeizuPageHooks() { }

    private interface Step {
        void run() throws Exception;
    }

    private static void step(String name, Step body) {
        try {
            body.run();
        } catch (Throwable error) {
            Log.e(TAG, "page hooks: 安装失败: " + name, error);
        }
    }

    public static synchronized void install(XposedModule module, ClassLoader loader,
                                            MeizuHostSession session) {
        if (module == null || loader == null || session == null) return;
        MeizuHostProfile profile = session.profile();
        if (profile == null || !profile.supported()) {
            Log.w(TAG, "page hooks: 不支持的宿主配置，跳过安装");
            return;
        }
        if (installed && installedLoader == loader) {
            Log.i(TAG, "page hooks: 已安装，跳过重复安装");
            return;
        }
        installed = true;
        installedLoader = loader;
        CURRENT_CFG_ACTIVITY = new WeakReference<Activity>(null);
        Log.i(TAG, "page hooks: 安装页面/扫描 Hook profile=" + profile.profileId());
        step("cfg-activity-context", () -> installCfgActivityContext(module, loader, profile));
        step("battery-row", () -> installBatteryRow(module, loader, profile));
        step("battery-unit", () -> installBatteryUnit(module, loader, profile));
        step("high-quality-page", () -> installHighQualityPage(module, loader, profile));
        step("dual-connect-page", () -> installDualConnectPage(module, loader, profile));
        step("dual-connect-request", () -> installRequestMultipleConnection(module, loader, profile));
        step("scan-page", () -> installScanPage(module, loader, profile));
        step("scan-connect", () -> installConnectToDevice(module, loader, profile));
        step("list-reconnectable", () -> installListReconnectable(module, loader, profile, session));
        Log.i(TAG, "page hooks: 安装完成");
    }

    /**
     * The device list only enables its 重新连接 button for rows the host has "discovered" during a
     * scan: the click handler ignores everything while the row flag is false. Injected third-party
     * rows never get a discovery event, so mark the row that the adapter is binding right now —
     * that is the instance the button's click listener captures.
     */
    private static void installListReconnectable(XposedModule module, ClassLoader loader,
                                                 MeizuHostProfile profile, MeizuHostSession session)
            throws Exception {
        Class<?> viewHolder = Class.forName(
                "androidx.recyclerview.widget.RecyclerView$ViewHolder", false, loader);
        Class<?> adapterClass = Class.forName(
                profile.require(HostSymbol.LIST_ADAPTER_CLASS), false, loader);
        Method bind = HostReflect.declaredMethod(adapterClass,
                profile.require(HostSymbol.LIST_ADAPTER_METHOD_BIND), viewHolder, int.class);
        module.hook(bind).intercept(chain -> {
            Object result = chain.proceed();
            try {
                Object adapter = chain.getThisObject();
                Object position = chain.getArg(1);
                Object rows = HostReflect.readOptional(adapter, "d");
                if (rows instanceof List && position instanceof Integer) {
                    List<?> list = (List<?>) rows;
                    int index = (Integer) position;
                    if (index >= 0 && index < list.size()) {
                        Object row = list.get(index);
                        Object device = HostReflect.readOptional(row, "b");
                        Object id = device == null ? null : HostReflect.readOptional(device,
                                profile.require(HostSymbol.DEVICE_FIELD_ID));
                        if (id instanceof String && session.isManaged((String) id)) {
                            HostReflect.write(row, "c", Boolean.TRUE);
                            Log.i(TAG, "page hooks: 列表重连已启用 device=" + id);
                        }
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "page hooks: 启用列表重连失败", error);
            }
            return result;
        });
    }


    private static void hookMethod(XposedModule module, Class<?> owner, String methodName,
                                   Class<?>[] parameterTypes, XposedInterface.Hooker hooker)
            throws Exception {
        Method method = HostReflect.declaredMethod(owner, methodName, parameterTypes);
        module.hook(method).intercept(hooker);
    }

    // ------------------------------------------------------------------ battery charging

    private static void installCfgActivityContext(XposedModule module, ClassLoader loader,
                                                   MeizuHostProfile profile) throws Exception {
        Class<?> cfg = Class.forName(profile.require(HostSymbol.CFG_ACTIVITY_CLASS), false, loader);
        hookMethod(module, cfg, ON_CREATE, new Class<?>[]{Bundle.class}, chain -> {
            // Must record before proceed: the detail page builds its battery rows inside onCreate.
            try {
                if (chain.getThisObject() instanceof Activity) {
                    CURRENT_CFG_ACTIVITY = new WeakReference<Activity>(
                            (Activity) chain.getThisObject());
                }
            } catch (Throwable error) {
                Log.w(TAG, "battery: 记录当前详情页失败", error);
            }
            return chain.proceed();
        });
    }

    private static void installBatteryRow(XposedModule module, ClassLoader loader,
                                          MeizuHostProfile profile) throws Exception {
        Class<?> rowClass = Class.forName(
                profile.require(HostSymbol.BATTERY_ROW_CLASS), false, loader);
        Class<?> cellClass = Class.forName(
                profile.require(HostSymbol.BATTERY_CELL_CLASS), false, loader);
        Constructor<?> constructor = HostReflect.constructor(
                rowClass, cellClass, cellClass, cellClass);
        module.hook(constructor).intercept(chain -> {
            Object result = chain.proceed();
            try {
                applyRowCharging(profile, cellClass, result, chain.getArg(0), chain.getArg(1),
                        chain.getArg(2));
            } catch (Throwable error) {
                Log.w(TAG, "battery: 重建电量行充电态失败", error);
            }
            return result;
        });
    }

    private static void applyRowCharging(MeizuHostProfile profile, Class<?> cellClass, Object row,
                                         Object boxCell, Object leftCell, Object rightCell)
            throws Exception {
        Activity activity = CURRENT_CFG_ACTIVITY.get();
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        String mac = callGetDeviceId(profile, activity);
        MeizuHostSession session = MeizuSdkHooks.session();
        if (!isManaged(session, mac)) return;
        MeizuProjection projection = session.projection(mac);
        if (projection == null) return;
        Object box = rebuildCell(profile, cellClass, boxCell,
                Boolean.TRUE.equals(projection.caseCharging()));
        Object left = rebuildCell(profile, cellClass, leftCell,
                Boolean.TRUE.equals(projection.leftCharging()));
        Object right = rebuildCell(profile, cellClass, rightCell,
                Boolean.TRUE.equals(projection.rightCharging()));
        if (box != null) {
            HostReflect.write(row, profile.require(HostSymbol.BATTERY_ROW_FIELD_BOX), box);
        }
        if (left != null) {
            HostReflect.write(row, profile.require(HostSymbol.BATTERY_ROW_FIELD_LEFT), left);
        }
        if (right != null) {
            HostReflect.write(row, profile.require(HostSymbol.BATTERY_ROW_FIELD_RIGHT), right);
        }
    }

    private static Object rebuildCell(MeizuHostProfile profile, Class<?> cellClass, Object cell,
                                      boolean charging) throws Exception {
        if (cell == null) return null;
        Object titleValue = HostReflect.readOptional(cell,
                profile.require(HostSymbol.BATTERY_CELL_FIELD_TITLE));
        Object levelValue = HostReflect.readOptional(cell,
                profile.require(HostSymbol.BATTERY_CELL_FIELD_LEVEL));
        String title = titleValue instanceof String ? (String) titleValue : "";
        float level = levelValue instanceof Number ? ((Number) levelValue).floatValue() : 0f;
        return HostReflect.constructor(cellClass, String.class, float.class, boolean.class)
                .newInstance(title, level, Boolean.valueOf(charging));
    }

    private static void installBatteryUnit(XposedModule module, ClassLoader loader,
                                           MeizuHostProfile profile) throws Exception {
        Class<?> unitClass = Class.forName(
                profile.require(HostSymbol.BATTERY_UNIT_VIEW_CLASS), false, loader);
        hookMethod(module, unitClass,
                profile.require(HostSymbol.BATTERY_UNIT_METHOD_SET_CHARGING),
                new Class<?>[]{boolean.class}, chain -> {
            try {
                Object unit = chain.getThisObject();
                String mac = viewDeviceId(profile, unit);
                MeizuHostSession session = MeizuSdkHooks.session();
                if (!isManaged(session, mac)) return chain.proceed();
                MeizuProjection projection = session.projection(mac);
                boolean requested = Boolean.TRUE.equals(chain.getArg(0));
                boolean charging = resolveCharging(projection, unit, requested);
                applyUnitCharging(profile, unit, charging);
                return null;
            } catch (Throwable error) {
                Log.w(TAG, "battery: BatteryUnitView.setCharging 修正失败", error);
                return chain.proceed();
            }
        });
    }

    private static String viewDeviceId(MeizuHostProfile profile, Object unit) {
        if (!(unit instanceof View)) return null;
        Context context = ((View) unit).getContext();
        String methodName = profile.require(HostSymbol.PAGE_GET_DEVICE_ID_METHOD);
        for (int depth = 0; depth < 4 && context != null; depth++) {
            try {
                Object value = HostReflect.call(context, methodName);
                if (value instanceof String) return (String) value;
            } catch (Throwable ignored) { }
            if (context instanceof ContextWrapper) {
                Context base = ((ContextWrapper) context).getBaseContext();
                if (base == context) break;
                context = base;
            } else {
                break;
            }
        }
        return null;
    }

    private static boolean resolveCharging(MeizuProjection projection, Object unit,
                                           boolean requested) {
        if (projection == null) return false;
        try {
            if (unit instanceof View) {
                View view = (View) unit;
                int id = view.getId();
                if (id != View.NO_ID) {
                    String entry = view.getResources().getResourceEntryName(id);
                    if (entry != null) {
                        String lower = entry.toLowerCase(Locale.ROOT);
                        if (lower.contains("box")) return Boolean.TRUE.equals(projection.caseCharging());
                        if (lower.contains("left")) return Boolean.TRUE.equals(projection.leftCharging());
                        if (lower.contains("right")) return Boolean.TRUE.equals(projection.rightCharging());
                    }
                }
            }
        } catch (Throwable ignored) { }
        // Unknown unit: never show charging unless the projection explicitly says some unit is charging.
        boolean any = Boolean.TRUE.equals(projection.caseCharging())
                || Boolean.TRUE.equals(projection.leftCharging())
                || Boolean.TRUE.equals(projection.rightCharging());
        return requested && any;
    }

    private static void applyUnitCharging(MeizuHostProfile profile, Object unit, boolean charging) {
        try {
            Object icon = HostReflect.readOptional(unit,
                    profile.require(HostSymbol.BATTERY_UNIT_FIELD_CHARGE_ICON));
            if (icon instanceof View) {
                ((View) icon).setVisibility(charging ? View.VISIBLE : View.GONE);
            }
        } catch (Throwable error) {
            Log.w(TAG, "battery: 更新充电图标失败", error);
        }
        try {
            Object batteryView = HostReflect.readOptional(unit,
                    profile.require(HostSymbol.BATTERY_UNIT_FIELD_BATTERY_VIEW));
            if (batteryView != null) {
                HostReflect.call(batteryView,
                        profile.require(HostSymbol.BATTERY_VIEW_METHOD_SET_CHARGING),
                        Boolean.valueOf(charging));
            }
        } catch (Throwable error) {
            Log.w(TAG, "battery: 更新 BatteryView 充电态失败", error);
        }
    }

    // ------------------------------------------------------------------ high quality page

    private static void installHighQualityPage(XposedModule module, ClassLoader loader,
                                               MeizuHostProfile profile) throws Exception {
        Class<?> page = Class.forName(
                profile.require(HostSymbol.HIGH_QUALITY_PAGE_CLASS), false, loader);
        Class<?> statusClass = Class.forName(
                profile.require(HostSymbol.STATUS_CLASS), false, loader);
        hookMethod(module, page, ON_CREATE, new Class<?>[]{Bundle.class}, chain -> {
            Object result = chain.proceed();
            try {
                Object self = chain.getThisObject();
                if (self instanceof Activity) {
                    Activity activity = (Activity) self;
                    String mac = pageDeviceId(profile, activity,
                            HostSymbol.HIGH_QUALITY_PAGE_DEVICE_FIELD);
                    MeizuHostSession session = MeizuSdkHooks.session();
                    if (isManaged(session, mac)
                            && supports(session, mac, Capability.CODEC_SELECTION)) {
                        if (PlatformCodecs.supportsLdac()) {
                            injectLdacRow(profile, activity);
                            applyCurrentRow(profile, activity);
                        } else {
                            Log.i(TAG, "codec: 本机缺少 LDAC 编码库，不注入 LDAC 行");
                        }
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "codec: 注入 LDAC 行失败", error);
            }
            return result;
        });
        hookMethod(module, page,
                profile.require(HostSymbol.HIGH_QUALITY_PAGE_APPLY_METHOD),
                new Class<?>[]{statusClass}, chain -> {
            Object result = chain.proceed();
            try {
                Object self = chain.getThisObject();
                Object model = chain.getArg(0);
                if (self instanceof Activity && model != null) {
                    Activity activity = (Activity) self;
                    String mac = pageDeviceId(profile, activity,
                            HostSymbol.HIGH_QUALITY_PAGE_DEVICE_FIELD);
                    if (isManaged(MeizuSdkHooks.session(), mac)) {
                        applyRow(profile, activity, model);
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "codec: 刷新 LDAC 勾选失败", error);
            }
            return result;
        });
    }

    private static void injectLdacRow(MeizuHostProfile profile, Activity activity) {
        View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (decor == null) return;
        android.content.res.Resources resources = activity.getResources();
        String pkg = activity.getPackageName();
        Object existing = decor.getTag(ROW_TAG);
        if (existing instanceof View && ((View) existing).getParent() != null) return;
        int layoutId = resources.getIdentifier("cfg_activity_high_quality", "layout", pkg);
        int lhdcId = resources.getIdentifier("lhdc", "id", pkg);
        if (layoutId == 0 || lhdcId == 0) {
            Log.w(TAG, "codec: 找不到高品质页资源");
            return;
        }
        View lhdcRow = activity.findViewById(lhdcId);
        ViewGroup container = lhdcRow != null && lhdcRow.getParent() instanceof ViewGroup
                ? (ViewGroup) lhdcRow.getParent() : null;
        if (container == null) {
            Log.w(TAG, "codec: 找不到高品质页容器");
            return;
        }
        View cloneRoot = activity.getLayoutInflater().inflate(layoutId, null, false);
        View row = cloneRoot.findViewById(lhdcId);
        if (!(row instanceof LinearLayout)) {
            Log.w(TAG, "codec: 克隆 LHDC 行失败");
            return;
        }
        if (row.getParent() instanceof ViewGroup) {
            ((ViewGroup) row.getParent()).removeView(row);
        }
        rebrand(row);
        row.setId(View.generateViewId());
        ImageView indicator = findIndicator(row);
        if (indicator != null) {
            indicator.setId(View.generateViewId());
            row.setTag(INDICATOR_TAG, indicator);
        }
        int lhdcModeId = resources.getIdentifier("lhdc_mode", "id", pkg);
        View lhdcMode = lhdcModeId == 0 ? null : activity.findViewById(lhdcModeId);
        int index = container.indexOfChild(lhdcRow) + 1;
        if (lhdcMode != null && container.indexOfChild(lhdcMode) >= 0
                && index > container.indexOfChild(lhdcMode)) {
            index = container.indexOfChild(lhdcMode);
        }
        container.addView(row, Math.min(index, container.getChildCount()));
        int middle = resources.getIdentifier("immersive_item_bkg_middle", "drawable", pkg);
        int foot = resources.getIdentifier("immersive_item_bkg_foot", "drawable", pkg);
        if (lhdcRow != null && middle != 0) lhdcRow.setBackgroundResource(middle);
        if (foot != 0) row.setBackgroundResource(foot);
        decor.setTag(ROW_TAG, row);
        row.setOnClickListener(view -> {
            try {
                String mac = pageDeviceId(profile, activity,
                        HostSymbol.HIGH_QUALITY_PAGE_DEVICE_FIELD);
                MeizuHostSession session = MeizuSdkHooks.session();
                if (!isManaged(session, mac)) return;
                boolean accepted = session.submit(mac,
                        HostCommandMapper.highQuality(MeizuProjection.QUALITY_LDAC));
                Log.i(TAG, "codec: 选择 LDAC mac=" + mac + " accepted=" + accepted);
            } catch (Throwable error) {
                Log.w(TAG, "codec: 下发 LDAC 失败", error);
            }
        });
        Log.i(TAG, "codec: 已插入 LDAC 行 index=" + container.indexOfChild(row));
    }

    private static void rebrand(View row) {
        if (!(row instanceof ViewGroup) || ((ViewGroup) row).getChildCount() == 0) return;
        ViewGroup group = (ViewGroup) row;
        View first = group.getChildAt(0);
        if (first instanceof ViewGroup) {
            ViewGroup textGroup = (ViewGroup) first;
            if (textGroup.getChildCount() > 0 && textGroup.getChildAt(0) instanceof TextView) {
                ((TextView) textGroup.getChildAt(0)).setText(LDAC_TITLE);
            }
            if (textGroup.getChildCount() > 1 && textGroup.getChildAt(1) instanceof TextView) {
                ((TextView) textGroup.getChildAt(1)).setText(LDAC_DESC);
            }
        }
        if (group.getChildCount() > 1 && group.getChildAt(1) instanceof ImageView) {
            group.getChildAt(1).setVisibility(View.GONE);
        }
    }

    private static ImageView findIndicator(View row) {
        if (row instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) row;
            if (group.getChildCount() > 1 && group.getChildAt(1) instanceof ImageView) {
                return (ImageView) group.getChildAt(1);
            }
        }
        return null;
    }

    private static void applyCurrentRow(MeizuHostProfile profile, Activity activity) {
        try {
            Object device = HostReflect.readOptional(activity,
                    profile.require(HostSymbol.HIGH_QUALITY_PAGE_DEVICE_FIELD));
            if (device == null) return;
            Object model = HostReflect.call(device,
                    profile.require(HostSymbol.DEVICE_METHOD_MODEL));
            if (model != null) applyRow(profile, activity, model);
        } catch (Throwable error) {
            Log.w(TAG, "codec: 读取当前编码状态失败", error);
        }
    }

    /** model.o: 1 AAC / 2 LHDC / 3 LDAC, written by the SDK data-layer projection hook. */
    private static void applyRow(MeizuHostProfile profile, Activity activity, Object model) {
        View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (decor == null || model == null) return;
        Object rowObject = decor.getTag(ROW_TAG);
        if (!(rowObject instanceof View)) return;
        Object value = HostReflect.readOptional(model,
                profile.require(HostSymbol.STATUS_FIELD_HIGH_QUALITY));
        if (!(value instanceof Integer)) return;
        int codec = ((Integer) value).intValue();
        boolean ldac = codec == MeizuProjection.QUALITY_LDAC;
        View row = (View) rowObject;
        Object indicator = row.getTag(INDICATOR_TAG);
        if (indicator instanceof ImageView) {
            ((ImageView) indicator).setVisibility(ldac ? View.VISIBLE : View.GONE);
        }
        if (ldac) {
            View aac = findViewById(activity, "aac_indicator");
            View lhdc = findViewById(activity, "lhdc_indicator");
            View lhdcMode = findViewById(activity, "lhdc_mode");
            if (aac != null) aac.setVisibility(View.GONE);
            if (lhdc != null) lhdc.setVisibility(View.GONE);
            if (lhdcMode != null) lhdcMode.setVisibility(View.GONE);
        }
    }

    private static View findViewById(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }

    // ------------------------------------------------------------------ dual connect page

    private static void installDualConnectPage(XposedModule module, ClassLoader loader,
                                               MeizuHostProfile profile) throws Exception {
        Class<?> page = Class.forName(
                profile.require(HostSymbol.DUAL_CONNECT_PAGE_CLASS), false, loader);
        hookMethod(module, page, ON_CREATE, new Class<?>[]{Bundle.class}, chain -> {
            Object result = chain.proceed();
            try {
                Object self = chain.getThisObject();
                if (self instanceof Activity) {
                    String mac = pageDeviceId(profile, (Activity) self,
                            HostSymbol.DUAL_CONNECT_PAGE_DEVICE_FIELD);
                    submitRefresh("dual", mac);
                }
            } catch (Throwable error) {
                Log.w(TAG, "dual: 请求状态失败", error);
            }
            return result;
        });
    }

    private static void installRequestMultipleConnection(XposedModule module, ClassLoader loader,
                                                         MeizuHostProfile profile)
            throws Exception {
        Class<?> wrapper = Class.forName(
                profile.require(HostSymbol.WRAPPER_CLASS), false, loader);
        hookMethod(module, wrapper,
                profile.require(HostSymbol.WRAPPER_REQUEST_MULTIPLE_CONNECTION_DEVICE),
                new Class<?>[]{String.class}, chain -> {
            MeizuSdkHooks.captureWrapper(chain.getThisObject());
            String deviceId = argString(chain, 0);
            MeizuHostSession session = MeizuSdkHooks.session();
            if (!isManaged(session, deviceId)) return chain.proceed();
            try {
                boolean accepted = session.submit(deviceId, new Command.Refresh());
                Log.i(TAG, "dual: requestMultipleConnectionDevice Refresh -> " + deviceId
                        + " accepted=" + accepted);
            } catch (Throwable error) {
                Log.w(TAG, "dual: Refresh 提交失败 " + deviceId, error);
            }
            return Boolean.TRUE;
        });
    }

    private static void submitRefresh(String label, String mac) {
        MeizuHostSession session = MeizuSdkHooks.session();
        if (!isManaged(session, mac)) return;
        try {
            boolean accepted = session.submit(mac, new Command.Refresh());
            Log.i(TAG, label + ": 已提交 Refresh " + mac + " accepted=" + accepted);
        } catch (Throwable error) {
            Log.w(TAG, label + ": Refresh 提交失败 " + mac, error);
        }
    }

    // ------------------------------------------------------------------ scan page / connect

    private static void installScanPage(XposedModule module, ClassLoader loader,
                                        MeizuHostProfile profile) throws Exception {
        Class<?> scan = Class.forName(
                profile.require(HostSymbol.SCAN_ACTIVITY_CLASS), false, loader);
        hookMethod(module, scan, ON_CREATE, new Class<?>[]{Bundle.class}, chain -> {
            Object result = chain.proceed();
            try {
                Object self = chain.getThisObject();
                if (self instanceof Activity) {
                    Activity activity = (Activity) self;
                    View decor = activity.getWindow() == null
                            ? null : activity.getWindow().getDecorView();
                    if (decor != null) {
                        decor.postDelayed(() -> {
                            try {
                                injectScanDevices(profile, loader, activity);
                            } catch (Throwable error) {
                                Log.w(TAG, "scan: 注入失败", error);
                            }
                        }, SCAN_INJECT_DELAY_MS);
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "scan: 提交注入失败", error);
            }
            return result;
        });
    }

    private static void injectScanDevices(MeizuHostProfile profile, ClassLoader loader,
                                          Activity activity) throws Exception {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        MeizuHostSession session = MeizuSdkHooks.session();
        if (session == null) return;
        List<DeviceSnapshot> snapshots = session.snapshots();
        if (snapshots == null || snapshots.isEmpty()) return;
        Object viewModel = HostReflect.call(activity,
                profile.require(HostSymbol.SCAN_ACTIVITY_VM_METHOD));
        if (viewModel == null) return;
        Object listObject = HostReflect.call(viewModel,
                profile.require(HostSymbol.SCAN_VM_LIST_METHOD));
        if (!(listObject instanceof List<?>)) return;
        @SuppressWarnings("unchecked")
        List<Object> list = (List<Object>) listObject;
        String idField = profile.require(HostSymbol.SCAN_ITEM_FIELD_DEVICE_ID);
        Set<String> seen = new HashSet<>();
        for (Object item : list) {
            if (item == null) continue;
            Object id = HostReflect.readOptional(item, idField);
            String key = HostAudioDeviceCache.key(id == null ? null : String.valueOf(id));
            if (key != null) seen.add(key);
        }
        Constructor<?> itemConstructor = HostReflect.constructor(
                Class.forName(profile.require(HostSymbol.SCAN_ITEM_CLASS), true, loader),
                String.class, String.class, String.class);
        int added = 0;
        for (DeviceSnapshot snapshot : snapshots) {
            if (snapshot == null) continue;
            String address = snapshot.id().address();
            if (!isManaged(session, address)) continue;
            String key = HostAudioDeviceCache.key(address);
            if (key == null || !seen.add(key)) continue;
            String name = snapshot.identity().displayName();
            list.add(itemConstructor.newInstance(name, address, address));
            added++;
            Log.i(TAG, "scan: 已注入真实设备 " + name + " (" + address + ")");
        }
        if (added == 0) return;
        Class<?> eventClass = Class.forName(
                profile.require(HostSymbol.SCAN_EVENT_CLASS), true, loader);
        Object event = HostReflect.constructor(eventClass, List.class).newInstance(list);
        HostReflect.call(viewModel, profile.require(HostSymbol.SCAN_VM_EMIT_METHOD), event);
        Log.i(TAG, "scan: 已发原生发现事件 devices=" + added);
    }

    private static void installConnectToDevice(XposedModule module, ClassLoader loader,
                                               MeizuHostProfile profile) throws Exception {
        Class<?> wrapper = Class.forName(
                profile.require(HostSymbol.WRAPPER_CLASS), false, loader);
        hookMethod(module, wrapper, profile.require(HostSymbol.WRAPPER_CONNECT_TO_DEVICE),
                new Class<?>[]{String.class}, chain -> {
            MeizuSdkHooks.captureWrapper(chain.getThisObject());
            String deviceId = argString(chain, 0);
            MeizuHostSession session = MeizuSdkHooks.session();
            if (!isManaged(session, deviceId)) return chain.proceed();
            try {
                boolean accepted = session.submit(deviceId, new Command.Connect());
                Log.i(TAG, "scan: connectToDevice 提交 " + deviceId + " accepted=" + accepted);
            } catch (Throwable error) {
                Log.w(TAG, "scan: connectToDevice 提交失败 " + deviceId, error);
            }
            // Let the native scan UI wait for the real connection state from the Broker.
            return Boolean.TRUE;
        });
    }

    // ------------------------------------------------------------------ helpers

    private static String pageDeviceId(MeizuHostProfile profile, Activity activity,
                                       HostSymbol deviceField) {
        try {
            Object device = HostReflect.readOptional(activity, profile.require(deviceField));
            if (device != null) {
                Object id = HostReflect.readOptional(device, profile.require(HostSymbol.DEVICE_FIELD_ID));
                if (id != null) return String.valueOf(id);
            }
        } catch (Throwable ignored) { }
        String id = callGetDeviceId(profile, activity);
        if (id != null) return id;
        return null;
    }

    private static String callGetDeviceId(MeizuHostProfile profile, Object target) {
        try {
            Object value = HostReflect.call(target,
                    profile.require(HostSymbol.PAGE_GET_DEVICE_ID_METHOD));
            return value instanceof String ? (String) value : null;
        } catch (Throwable error) {
            return null;
        }
    }

    private static boolean isManaged(MeizuHostSession session, String mac) {
        return MeizuSdkHooks.managed(session, mac);
    }

    private static boolean supports(MeizuHostSession session, String mac,
                                    Capability capability) {
        if (session == null || mac == null) return false;
        try {
            return session.supports(mac, capability);
        } catch (Throwable error) {
            return false;
        }
    }

    private static String argString(XposedInterface.Chain chain, int index) {
        try {
            Object value = chain.getArg(index);
            return value instanceof String ? (String) value : null;
        } catch (Throwable error) {
            return null;
        }
    }
}
