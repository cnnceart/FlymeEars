package io.github.cnnceart.flymeears.host.hooks;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.host.HostSymbol;
import io.github.cnnceart.flymeears.host.MeizuHostProfile;
import io.github.cnnceart.flymeears.host.MeizuHostSession;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Device center (control center earphone card) v2 push hook.
 * Pushes per-device projected state through RemotePrefServiceImpl.bcmCallback and dedupes by MAC.
 */
public final class MeizuDeviceCenterHooks {
    private static final String TAG = "FlymeEars";
    private static final long REPUSH_DELAY_MS = 600L;

    private static volatile Object IMPL;
    private static volatile Object CAPTURED_SERVICE;
    private static volatile MeizuHostSession REGISTERED_SESSION;
    private static volatile boolean installed;
    private static ClassLoader installedLoader;
    private static final ConcurrentHashMap<String, DevicePushState> STATES =
            new ConcurrentHashMap<>();

    private static final MeizuHostSession.Listener LISTENER = new MeizuHostSession.Listener() {
        @Override public void onSnapshot(DeviceSnapshot snapshot) {
            try {
                onDeviceSnapshot(snapshot);
            } catch (Throwable error) {
                Log.w(TAG, "device center: 处理快照失败", error);
            }
        }

        @Override public void onCommandResult(CommandResult result) { }

        @Override public void onConnectionChanged(boolean connected) {
            try {
                onBrokerConnectionChanged(connected);
            } catch (Throwable error) {
                Log.w(TAG, "device center: 处理 Broker 连接变化失败", error);
            }
        }
    };

    private MeizuDeviceCenterHooks() { }

    private interface Step {
        void run() throws Exception;
    }

    private static void step(String name, Step body) {
        try {
            body.run();
        } catch (Throwable error) {
            Log.e(TAG, "device center: 安装失败: " + name, error);
        }
    }

    public static synchronized void install(XposedModule module, ClassLoader loader,
                                            MeizuHostSession session) {
        if (module == null || loader == null || session == null) return;
        MeizuHostProfile profile = session.profile();
        if (profile == null || !profile.supported()) {
            Log.w(TAG, "device center: 不支持的宿主配置，跳过安装");
            return;
        }
        if (installed && installedLoader == loader) {
            attachListener(session);
            Log.i(TAG, "device center: 已安装，已确保 session 监听");
            return;
        }
        installed = true;
        installedLoader = loader;
        IMPL = null;
        CAPTURED_SERVICE = null;
        STATES.clear();
        attachListener(session);
        Log.i(TAG, "device center: 安装设备中心推送 Hook profile=" + profile.profileId());
        step("remote-pref-service", () -> installServiceHook(module, loader, profile));
        step("remote-pref-register-callback",
                () -> installRegisterCallbackHook(module, loader, profile));
        step("control-card", () -> installControlCard(module, loader, session));
        Log.i(TAG, "device center: 安装完成");
    }

    private static void attachListener(MeizuHostSession session) {
        if (session == null) return;
        MeizuHostSession previous = REGISTERED_SESSION;
        if (previous != null && previous != session) previous.removeListener(LISTENER);
        REGISTERED_SESSION = session;
        session.addListener(LISTENER);
    }

    private static void hookMethod(XposedModule module, Class<?> owner, String methodName,
                                   Class<?>[] parameterTypes, XposedInterface.Hooker hooker)
            throws Exception {
        Method method = HostReflect.declaredMethod(owner, methodName, parameterTypes);
        module.hook(method).intercept(hooker);
    }

    // ------------------------------------------------------------------ service hooks

    private static void installServiceHook(XposedModule module, ClassLoader loader,
                                           MeizuHostProfile profile) throws Exception {
        Class<?> service = Class.forName(
                profile.require(HostSymbol.REMOTE_PREF_SERVICE_CLASS), false, loader);
        String onCreate = profile.require(HostSymbol.REMOTE_PREF_SERVICE_ON_CREATE);
        String onDestroy = profile.require(HostSymbol.REMOTE_PREF_SERVICE_ON_DESTROY);
        String implField = profile.require(HostSymbol.REMOTE_PREF_SERVICE_IMPL_FIELD);

        hookMethod(module, service, onCreate, new Class<?>[0], chain -> {
            Object result = chain.proceed();
            try {
                Object self = chain.getThisObject();
                Object captured = HostReflect.readOptional(self, implField);
                if (captured != null) {
                    IMPL = captured;
                    CAPTURED_SERVICE = self;
                    STATES.clear();
                    attachListener(MeizuSdkHooks.session());
                    Log.i(TAG, "device center: 已捕获 RemotePrefServiceImpl");
                } else {
                    Log.w(TAG, "device center: onCreate 后未取到 impl");
                }
            } catch (Throwable error) {
                Log.w(TAG, "device center: 捕获 impl 失败", error);
            }
            return result;
        });

        hookMethod(module, service, onDestroy, new Class<?>[0], chain -> {
            Object result = chain.proceed();
            try {
                Object self = chain.getThisObject();
                Object destroyed = HostReflect.readOptional(self, implField);
                Object current = IMPL;
                if ((destroyed != null && destroyed == current) || self == CAPTURED_SERVICE) {
                    IMPL = null;
                    CAPTURED_SERVICE = null;
                    STATES.clear();
                    Log.i(TAG, "device center: 服务销毁，已清空 impl 与推送状态");
                }
            } catch (Throwable error) {
                Log.w(TAG, "device center: 处理服务销毁失败", error);
            }
            return result;
        });
    }

    // ------------------------------------------------------------------ controls card

    private static final String CONTROL_SERVICE_CLASS =
            "com.meizu.earphone.biz.devicecontrol.TWSControlService";
    private static final String CONTROL_MODEL_CLASS = "k5.d";

    /**
     * The device-controls card is built by TWSControlService.b(k5.d, boolean). For managed
     * devices the returned Control is rebuilt with the module artwork and the full display name;
     * every other property is copied from the host's own control.
     */
    private static void installControlCard(XposedModule module, ClassLoader loader,
                                           MeizuHostSession session) throws Exception {
        Class<?> service = Class.forName(CONTROL_SERVICE_CLASS, false, loader);
        Class<?> modelClass = Class.forName(CONTROL_MODEL_CLASS, false, loader);
        Method build = null;
        for (Method candidate : service.getDeclaredMethods()) {
            if (!"b".equals(candidate.getName())) continue;
            Class<?>[] params = candidate.getParameterTypes();
            if (params.length == 2 && params[0] == modelClass && params[1] == boolean.class) {
                candidate.setAccessible(true);
                build = candidate;
                break;
            }
        }
        if (build == null) {
            Log.w(TAG, "card: 未找到 TWSControlService.b(k5.d, boolean)，跳过控件卡片投影");
            return;
        }
        module.hook(build).intercept(chain -> {
            Object result = chain.proceed();
            try {
                Object model = chain.getArg(0);
                Object self = chain.getThisObject();
                String deviceId = model == null ? null
                        : (String) HostReflect.readOptional(model, "a");
                if (deviceId == null || !session.isManaged(deviceId)) return result;
                android.content.Context context = self instanceof android.app.Service
                        ? ((android.app.Service) self).getApplicationContext() : null;
                if (context == null) return result;
                MeizuProjection projection = session.projection(deviceId);
                String fullName = projection == null ? null : projection.name();
                DeviceSnapshot snapshot = session.snapshot(deviceId);
                boolean oppo = snapshot != null
                        && "oppo-enco".equals(snapshot.identity().adapterId());
                android.graphics.Bitmap art = HostArt.load(context,
                        oppo ? "enco_case.png" : "generic_case.png");
                Object rebuilt = rebuildControl(result, fullName, art);
                if (rebuilt != result) {
                    Log.i(TAG, "card: 已重建设备中心控件 device=" + deviceId + " name=" + fullName);
                }
                return rebuilt;
            } catch (Throwable error) {
                Log.w(TAG, "card: 重建控件失败", error);
                return result;
            }
        });
    }

    private static Object rebuildControl(Object original, String fullName,
                                         android.graphics.Bitmap art) {
        if (original == null) return null;
        try {
            Class<?> controlClass = Class.forName("android.service.controls.Control");
            if (!controlClass.isInstance(original)) return original;
            String controlId = (String) controlClass.getMethod("getControlId").invoke(original);
            Object appIntent = null;
            try {
                appIntent = controlClass.getMethod("getAppIntent").invoke(original);
            } catch (Throwable ignored) { }
            if (!(appIntent instanceof android.app.PendingIntent)) return original;
            Object template = controlClass.getMethod("getControlTemplate").invoke(original);
            CharSequence title = (CharSequence) controlClass.getMethod("getTitle").invoke(original);
            CharSequence subtitle = (CharSequence) controlClass.getMethod("getSubtitle").invoke(original);
            int deviceType = (Integer) controlClass.getMethod("getDeviceType").invoke(original);
            int status = (Integer) controlClass.getMethod("getStatus").invoke(original);
            CharSequence statusText = (CharSequence) controlClass.getMethod("getStatusText").invoke(original);

            Object builder;
            if (template != null) {
                Class<?> stateful = Class.forName("android.service.controls.Control$StatefulBuilder");
                builder = stateful.getConstructor(String.class, android.app.PendingIntent.class)
                        .newInstance(controlId, appIntent);
                Class<?> templateClass = Class.forName(
                        "android.service.controls.templates.ControlTemplate");
                stateful.getMethod("setControlTemplate", templateClass).invoke(builder, template);
            } else {
                Class<?> stateless = Class.forName("android.service.controls.Control$StatelessBuilder");
                builder = stateless.getConstructor(String.class, android.app.PendingIntent.class)
                        .newInstance(controlId, appIntent);
            }
            setIfPresent(builder, "setTitle", new Class<?>[]{CharSequence.class},
                    fullName != null && !fullName.isEmpty() ? fullName : title);
            if (subtitle != null) {
                setIfPresent(builder, "setSubtitle", new Class<?>[]{CharSequence.class}, subtitle);
            }
            if (art != null) {
                Object icon = android.graphics.drawable.Icon.createWithBitmap(art);
                setIfPresent(builder, "setIcon",
                        new Class<?>[]{Class.forName("android.graphics.drawable.Icon")}, icon);
            }
            setIfPresent(builder, "setDeviceType", new Class<?>[]{int.class}, deviceType);
            setIfPresent(builder, "setStatus", new Class<?>[]{int.class}, status);
            if (statusText != null) {
                setIfPresent(builder, "setStatusText", new Class<?>[]{CharSequence.class}, statusText);
            }
            return builder.getClass().getMethod("build").invoke(builder);
        } catch (Throwable error) {
            Log.w(TAG, "card: Control 重建异常", error);
            return original;
        }
    }

    private static void setIfPresent(Object builder, String name, Class<?>[] types, Object value) {
        try {
            Method method = builder.getClass().getMethod(name, types);
            method.invoke(builder, value);
        } catch (Throwable ignored) { }
    }
    private static void installRegisterCallbackHook(XposedModule module, ClassLoader loader,
                                                     MeizuHostProfile profile) throws Exception {
        Class<?> implClass = Class.forName(
                profile.require(HostSymbol.REMOTE_PREF_IMPL_CLASS), false, loader);
        Class<?> callbackInterface = Class.forName(
                profile.require(HostSymbol.CONNECTION_CALLBACK_INTERFACE_CLASS), false, loader);
        hookMethod(module, implClass,
                profile.require(HostSymbol.REMOTE_PREF_IMPL_REGISTER_CALLBACK),
                new Class<?>[]{callbackInterface}, chain -> {
            Object result = chain.proceed();
            try {
                // The plugin registers its callback each time the card opens; force a full
                // re-push shortly afterwards so the card does not stay in its empty/NOT_CONNECTED state.
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    try {
                        forcePushAll();
                    } catch (Throwable error) {
                        Log.w(TAG, "device center: 延迟重推失败", error);
                    }
                }, REPUSH_DELAY_MS);
            } catch (Throwable error) {
                Log.w(TAG, "device center: 安排延迟重推失败", error);
            }
            return result;
        });
    }

    // ------------------------------------------------------------------ push logic

    private static void onDeviceSnapshot(DeviceSnapshot snapshot) {
        MeizuHostSession session = MeizuSdkHooks.session();
        MeizuHostProfile profile = MeizuSdkHooks.profile();
        if (session == null || profile == null || snapshot == null) return;
        String mac = snapshot.id().address();
        if (!MeizuSdkHooks.managed(session, mac)) return;
        if (session.snapshot(mac) == null) return;
        pushDevice(profile, session, mac, snapshot, false);
    }

    private static void forcePushAll() {
        if (IMPL == null) return;
        MeizuHostSession session = MeizuSdkHooks.session();
        MeizuHostProfile profile = MeizuSdkHooks.profile();
        if (session == null || profile == null) return;
        List<DeviceSnapshot> snapshots = session.snapshots();
        if (snapshots == null || snapshots.isEmpty()) return;
        int pushed = 0;
        for (DeviceSnapshot snapshot : snapshots) {
            if (snapshot == null) continue;
            try {
                if (pushDevice(profile, session, snapshot.id().address(), snapshot, true)) {
                    pushed++;
                }
            } catch (Throwable error) {
                Log.w(TAG, "device center: 重推设备失败 " + snapshot.id().address(), error);
            }
        }
        Log.i(TAG, "device center: 强制重推完成 pushed=" + pushed + "/" + snapshots.size());
    }

    private static void onBrokerConnectionChanged(boolean connected) {
        MeizuHostSession session = MeizuSdkHooks.session();
        MeizuHostProfile profile = MeizuSdkHooks.profile();
        if (session == null || profile == null) return;
        if (connected) {
            for (DeviceSnapshot snapshot : session.snapshots()) {
                if (snapshot == null) continue;
                try {
                    onDeviceSnapshot(snapshot);
                } catch (Throwable error) {
                    Log.w(TAG, "device center: 重放快照失败", error);
                }
            }
            return;
        }
        Object impl = IMPL;
        if (impl != null) {
            Object callback = callback(profile, impl);
            if (callback != null) {
                for (Map.Entry<String, DevicePushState> entry
                        : new ArrayList<Map.Entry<String, DevicePushState>>(STATES.entrySet())) {
                    String mac = entry.getKey();
                    DevicePushState state = entry.getValue();
                    boolean wasConnected;
                    synchronized (state) {
                        wasConnected = state.lastPushed && state.lastConnected;
                    }
                    if (!wasConnected) continue;
                    boolean ok = invoke(profile, callback,
                            HostSymbol.REMOTE_PREF_CALLBACK_DISCONNECTED, mac);
                    Log.i(TAG, "device center: Broker 断开 -> " + mac + " pushed=" + ok);
                }
            }
        }
        STATES.clear();
    }

    private static boolean pushDevice(MeizuHostProfile profile, MeizuHostSession session,
                                      String mac, DeviceSnapshot snapshot, boolean force) {
        Object impl = IMPL;
        if (impl == null || session == null || profile == null || snapshot == null) return false;
        if (!MeizuSdkHooks.managed(session, mac)) return false;
        MeizuProjection projection;
        boolean connected;
        try {
            projection = session.projection(mac);
            connected = session.isConnected(mac);
        } catch (Throwable error) {
            Log.w(TAG, "device center: 读取投影失败 " + mac, error);
            return false;
        }
        if (projection == null) return false;
        String signature = signature(projection, connected);
        DevicePushState state = STATES.computeIfAbsent(mac, key -> new DevicePushState());
        synchronized (state) {
            if (!force && signature.equals(state.signature)) return false;
            Object callback = callback(profile, impl);
            if (callback == null) {
                // Missing callback field: keep retryable, never swallow the signature.
                state.signature = null;
                return false;
            }
            boolean ok;
            if (connected) {
                Object device = HostAudioDeviceCache.find(mac);
                if (device == null) device = HostAudioDeviceCache.canonical(profile, snapshot);
                if (device == null) {
                    state.signature = null;
                    return false;
                }
                ok = invoke(profile, callback,
                        HostSymbol.REMOTE_PREF_CALLBACK_CONNECTION_SUCCESS, device);
                if (ok) {
                    Integer mode = projection.hostNoiseMode();
                    if (mode != null) {
                        ok = invoke(profile, callback,
                                HostSymbol.REMOTE_PREF_CALLBACK_NOISE_MODE, mac, mode);
                    }
                }
                if (ok && MeizuSdkHooks.hasWearingValue(projection)) {
                    Object wearing = MeizuSdkHooks.buildWearing(profile, projection);
                    if (wearing == null) {
                        ok = false;
                    } else {
                        ok = invoke(profile, callback,
                                HostSymbol.REMOTE_PREF_CALLBACK_WEARING, mac, wearing);
                    }
                }
            } else {
                ok = invoke(profile, callback,
                        HostSymbol.REMOTE_PREF_CALLBACK_DISCONNECTED, mac);
            }
            if (ok) {
                state.signature = signature;
                state.lastConnected = connected;
                state.lastPushed = true;
                Log.i(TAG, "device center: 推送 " + mac + (connected ? " 已连接" : " 未连接"));
                return true;
            }
            // Any callback failure re-arms the device so the next snapshot/repush retries.
            state.signature = null;
            return false;
        }
    }

    private static Object callback(MeizuHostProfile profile, Object impl) {
        if (impl == null) return null;
        try {
            return HostReflect.readOptional(impl,
                    profile.require(HostSymbol.REMOTE_PREF_IMPL_CALLBACK_FIELD));
        } catch (Throwable error) {
            Log.w(TAG, "device center: 读取 bcmCallback 失败", error);
            return null;
        }
    }

    private static boolean invoke(MeizuHostProfile profile, Object callback,
                                  HostSymbol methodSymbol, Object... args) {
        if (callback == null) return false;
        try {
            String methodName = profile.require(methodSymbol);
            Method method = HostReflect.methodByArity(callback.getClass(), methodName, args.length);
            method.invoke(callback, args);
            return true;
        } catch (Throwable error) {
            Log.w(TAG, "device center: 调用回调 " + methodSymbol + " 失败", error);
            return false;
        }
    }

    private static String signature(MeizuProjection p, boolean connected) {
        return (connected ? "1" : "0")
                + "|n=" + p.name()
                + "|m=" + p.hostNoiseMode()
                + "|l=" + p.hostNoiseLevel()
                + "|b=" + p.caseBattery() + "," + p.leftBattery() + "," + p.rightBattery()
                + "|c=" + p.caseCharging() + "," + p.leftCharging() + "," + p.rightCharging()
                + "|w=" + p.leftWearing() + "," + p.rightWearing() + ","
                + p.leftInCase() + "," + p.rightInCase()
                + "|eq=" + p.hostEqPreset()
                + "|hq=" + p.hostHighQuality()
                + "|lhdc=" + p.hostLhdcMode()
                + "|ll=" + p.hostLowLatency()
                + "|dc=" + p.hostDualConnection()
                + "|dd=" + p.dualDevices();
    }

    private static final class DevicePushState {
        String signature;
        boolean lastConnected;
        boolean lastPushed;
    }
}
