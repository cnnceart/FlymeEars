package io.github.cnnceart.flymeears.host.hooks;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import io.github.cnnceart.flymeears.core.Attribute;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.CommandStatus;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.core.Observation;
import io.github.cnnceart.flymeears.host.EqCurveProjection;
import io.github.cnnceart.flymeears.host.HostSymbol;
import io.github.cnnceart.flymeears.host.MeizuBrokerBridge;
import io.github.cnnceart.flymeears.host.MeizuHostProfile;
import io.github.cnnceart.flymeears.host.MeizuHostSession;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.libxposed.api.XposedModule;

/**
 * EQ projection for managed third-party earphones:
 * - getEQMode returns the fresh canonical preset observation;
 * - custom EQ entry opens the native 10-band CfgEQActivity when CUSTOM_EQ is opted in;
 * - getEqConfigs returns only fresh readback curves; setEqConfigs never claims confirmation
 *   and never fakes the native Reset success Toast.
 */
public final class MeizuEqHooks {
    private static final String TAG = "FlymeEars";
    private static final long DEBOUNCE_MS = 350L;
    private static final String RESET_SUCCESS_TEXT = "EQ重置成功";
    private static final String RESET_FAIL_TEXT = "EQ重置失败";
    /** o5.c case of CfgActivity.showSoundEffectEqModeDialog (100.12.23). */
    private static final int EQ_MODE_DIALOG_CASE = 1;
    /** Index of the 自定义 item in that dialog (l5.c labels: eq1/eq2/eq3/user). */
    private static final int EQ_MODE_CUSTOM_ITEM = 3;

    private static volatile MeizuHostSession session;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "FlymeEars-eq-debounce");
        thread.setDaemon(true);
        return thread;
    });
    private static final ConcurrentHashMap<String, AtomicLong> GENERATIONS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, long[]> RESET_AT = new ConcurrentHashMap<>();
    private static final Set<Toast> SUPPRESSED_TOASTS =
            Collections.newSetFromMap(new ConcurrentHashMap<Toast, Boolean>());

    private static boolean installed;
    private static ClassLoader installedLoader;

    private MeizuEqHooks() { }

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

        step("getEQMode", () -> installGetEqMode(module, loader, profile));
        step("custom-eq-entry", () -> installCustomEqEntry(module, loader, profile));
        step("eq-mode-dialog", () -> installEqModeDialogEntry(module, loader, profile));
        step("eq-configs", () -> installEqConfigs(module, loader, profile));
        step("reset-toast", () -> installResetToastGuard(module));
        step("eq-page-lifecycle", () -> trackEqPages(module, loader, profile));
        installResultListener(hostSession);
        Log.i(TAG, "eq hooks: 安装完成 profile=" + profile.profileId());
    }

    private static void step(String name, Step body) {
        try {
            body.run();
        } catch (Throwable error) {
            Log.w(TAG, "eq hooks: 跳过 " + name + ": " + error.getMessage());
        }
    }

    private static void installGetEqMode(XposedModule module, ClassLoader loader,
                                         MeizuHostProfile profile) throws Exception {
        Class<?> wrapper = Class.forName(profile.require(HostSymbol.WRAPPER_CLASS), false, loader);
        Method method = HostReflect.declaredMethod(wrapper,
                profile.require(HostSymbol.WRAPPER_GET_EQ_MODE), String.class);
        module.hook(method).intercept(chain -> {
            MeizuHostSession hostSession = session;
            String deviceId = chain.getArg(0) instanceof String ? (String) chain.getArg(0) : null;
            if (hostSession != null && MeizuSdkHooks.managed(hostSession, deviceId)) {
                MeizuProjection projection = hostSession.projection(deviceId);
                if (projection != null && projection.hostEqPreset() != null) {
                    return projection.hostEqPreset();
                }
            }
            return chain.proceed();
        });
    }

    private static void installCustomEqEntry(XposedModule module, ClassLoader loader,
                                             MeizuHostProfile profile) throws Exception {
        Class<?> cfgClass = Class.forName(profile.require(HostSymbol.CFG_ACTIVITY_CLASS), false, loader);
        Method handle = HostReflect.declaredMethod(cfgClass,
                profile.require(HostSymbol.HANDLE_CUSTOM_EQ_METHOD), boolean.class);
        module.hook(handle).intercept(chain -> {
            MeizuHostSession hostSession = session;
            Object self = chain.getThisObject();
            if (!(self instanceof Activity) || hostSession == null) return chain.proceed();
            String deviceId = pageDeviceId((Activity) self);
            if (deviceId == null || !hostSession.isManaged(deviceId)) return chain.proceed();

            if (!hostSession.supports(deviceId, Capability.CUSTOM_EQ)) {
                toast("自定义 EQ 是实验能力，请先在 FlymeEars 设置中开启");
                return null;
            }
            openCustomEqPage((Activity) self, deviceId, profile);
            return null;
        });
    }

    /**
     * The verified host builds the sound-effect row with feature SOUND_EFFECT_EQ_MODE, whose
     * dialog maps the 自定义 item straight to setEQMode(3) and never calls
     * handleCustomEQBtnClick. The opt-in gate therefore intercepts that dialog item too.
     */
    private static void installEqModeDialogEntry(XposedModule module, ClassLoader loader,
                                                 MeizuHostProfile profile) throws Exception {
        Class<?> listener = Class.forName(
                profile.require(HostSymbol.DIALOG_CLICK_LISTENER_CLASS), false, loader);
        Method onClick = HostReflect.declaredMethod(listener, "onClick",
                DialogInterface.class, int.class);
        module.hook(onClick).intercept(chain -> {
            try {
                MeizuHostSession hostSession = session;
                Object self = chain.getThisObject();
                if (hostSession == null || self == null) return chain.proceed();
                Object caseValue = HostReflect.readOptional(self,
                        profile.require(HostSymbol.DIALOG_LISTENER_CASE_FIELD));
                Object owner = HostReflect.readOptional(self,
                        profile.require(HostSymbol.DIALOG_LISTENER_OWNER_FIELD));
                Object which = chain.getArg(1);
                if (!(caseValue instanceof Integer)
                        || (Integer) caseValue != EQ_MODE_DIALOG_CASE) return chain.proceed();
                if (!(which instanceof Integer)
                        || (Integer) which != EQ_MODE_CUSTOM_ITEM) return chain.proceed();
                if (!(owner instanceof Activity)) return chain.proceed();
                String deviceId = pageDeviceId((Activity) owner);
                if (deviceId == null || !hostSession.isManaged(deviceId)) return chain.proceed();

                dismissQuietly(chain.getArg(0));
                if (!hostSession.supports(deviceId, Capability.CUSTOM_EQ)) {
                    Log.i(TAG, "eq: 自定义项未授权，已拦截 device=" + deviceId);
                    toast("自定义 EQ 是实验能力，请先在 FlymeEars 设置中开启");
                    return null;
                }
                openCustomEqPage((Activity) owner, deviceId, profile);
                return null;
            } catch (Throwable error) {
                Log.w(TAG, "eq: 对话框拦截异常", error);
                return chain.proceed();
            }
        });
    }

    private static void openCustomEqPage(Activity activity, String deviceId,
                                         MeizuHostProfile profile) {
        MeizuHostSession hostSession = session;
        Intent intent = new Intent();
        intent.setClassName(activity.getPackageName(), profile.require(HostSymbol.EQ_PAGE_CLASS));
        intent.putExtra("deviceId", deviceId);
        MeizuProjection projection = hostSession == null ? null : hostSession.projection(deviceId);
        intent.putExtra("deviceName", projection != null && projection.name() != null
                ? projection.name() : deviceId);
        try {
            activity.startActivity(intent);
            Log.i(TAG, "eq: 已打开自定义 EQ 页面 device=" + deviceId);
        } catch (Throwable error) {
            Log.e(TAG, "eq: 打开自定义 EQ 页面失败", error);
            toast("无法打开自定义 EQ 页面");
        }
    }

    private static void dismissQuietly(Object dialog) {
        if (dialog instanceof DialogInterface) {
            try { ((DialogInterface) dialog).dismiss(); } catch (Throwable ignored) { }
        }
    }

    private static void installEqConfigs(XposedModule module, ClassLoader loader,
                                         MeizuHostProfile profile) throws Exception {
        Class<?> wrapper = Class.forName(profile.require(HostSymbol.WRAPPER_CLASS), false, loader);

        Method getConfigs = HostReflect.declaredMethod(wrapper,
                profile.require(HostSymbol.WRAPPER_GET_EQ_CONFIGS), String.class);
        module.hook(getConfigs).intercept(chain -> {
            MeizuHostSession hostSession = session;
            String deviceId = chain.getArg(0) instanceof String ? (String) chain.getArg(0) : null;
            if (hostSession != null && MeizuSdkHooks.managed(hostSession, deviceId)) {
                return readbackCurve(hostSession, deviceId);
            }
            return chain.proceed();
        });

        Method setConfigs = HostReflect.declaredMethod(wrapper,
                profile.require(HostSymbol.WRAPPER_SET_EQ_CONFIGS), String.class, int[].class);
        module.hook(setConfigs).intercept(chain -> {
            MeizuHostSession hostSession = session;
            String deviceId = chain.getArg(0) instanceof String ? (String) chain.getArg(0) : null;
            if (hostSession == null || !MeizuSdkHooks.managed(hostSession, deviceId)) {
                return chain.proceed();
            }
            if (!hostSession.supports(deviceId, Capability.CUSTOM_EQ)) {
                Log.i(TAG, "eq: CUSTOM_EQ 未授权，拒绝下发 device=" + deviceId);
                return false;
            }
            Object raw = chain.getArg(1);
            if (!(raw instanceof int[])) return false;
            final int[] commandCurve;
            try {
                commandCurve = EqCurveProjection.toCommandBands((int[]) raw);
            } catch (IllegalArgumentException error) {
                return false;
            }
            AtomicLong generation = GENERATIONS.computeIfAbsent(deviceId, k -> new AtomicLong());
            long token = generation.incrementAndGet();
            SCHEDULER.schedule(() -> {
                if (generation.get() != token) return;
                MeizuHostSession current = session;
                if (current == null) return;
                try {
                    boolean delivered = current.submit(deviceId, new Command.SetCustomEq(commandCurve));
                    Log.i(TAG, "eq: 提交自定义曲线 delivered=" + delivered
                            + " curve=" + java.util.Arrays.toString(commandCurve));
                } catch (Throwable error) {
                    Log.w(TAG, "eq: 提交自定义曲线异常", error);
                }
            }, DEBOUNCE_MS, TimeUnit.MILLISECONDS);
            // Deferred until 0x0116 readback confirms via CommandResult; never claim success here.
            return true;
        });
    }

    private static void installResetToastGuard(XposedModule module) throws Exception {
        Method makeText = Toast.class.getDeclaredMethod(
                "makeText", Context.class, CharSequence.class, int.class);
        module.hook(makeText).intercept(chain -> {
            Object result = chain.proceed();
            try {
                Object ctxObj = chain.getArg(0);
                Object textObj = chain.getArg(1);
                if (result instanceof Toast && ctxObj instanceof Context && textObj != null) {
                    String text = textObj.toString();
                    if (RESET_SUCCESS_TEXT.equals(text) || RESET_FAIL_TEXT.equals(text)) {
                        Activity activity = unwrapActivity((Context) ctxObj);
                        String deviceId = activity != null ? pageDeviceId(activity) : null;
                        MeizuHostSession hostSession = session;
                        if (hostSession != null && deviceId != null && hostSession.isManaged(deviceId)) {
                            SUPPRESSED_TOASTS.add((Toast) result);
                            RESET_AT.put(deviceId, new long[]{System.currentTimeMillis()});
                            Log.i(TAG, "eq: 暂缓原生重置提示，等待耳机回读确认");
                        }
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "eq: 重置提示守卫异常", error);
            }
            return result;
        });

        Method show = Toast.class.getDeclaredMethod("show");
        module.hook(show).intercept(chain -> {
            if (chain.getThisObject() instanceof Toast
                    && SUPPRESSED_TOASTS.remove(chain.getThisObject())) {
                return null;
            }
            return chain.proceed();
        });
    }

    private static void installResultListener(MeizuHostSession hostSession) {
        hostSession.addListener(new MeizuHostSession.Listener() {
            @Override
            public void onCommandResult(CommandResult result) {
                if (result == null || result.kind() != Command.Kind.SET_CUSTOM_EQ || !result.terminal()) {
                    return;
                }
                String address = result.deviceId().address();
                boolean confirmed = result.status() == CommandStatus.CONFIRMED;
                long[] resetAt = RESET_AT.remove(address);
                boolean isReset = resetAt != null
                        && System.currentTimeMillis() - resetAt[0] < 15000L;
                Log.i(TAG, "eq: SetCustomEq 终态 status=" + result.status()
                        + " isReset=" + isReset + " msg=" + result.message());
                if (confirmed) {
                    if (isReset) toast("自定义 EQ 已重置（耳机回读已确认）");
                } else {
                    String detail = result.message() != null && !result.message().isEmpty()
                            ? result.message() : result.status().name();
                    toast("自定义 EQ 未生效：" + detail);
                    MAIN.post(() -> restoreOpenEqPage(address));
                }
            }
        });
    }

    private static int[] readbackCurve(MeizuHostSession hostSession, String deviceId) {
        DeviceSnapshot snapshot = hostSession.snapshot(deviceId);
        if (snapshot != null) {
            Observation observation = snapshot.observation(Attribute.CUSTOM_EQ);
            if (observation != null && observation.value() instanceof int[]
                    && observation.isFresh(System.currentTimeMillis(),
                            MeizuBrokerBridge.DEFAULT_TTL_MILLIS)) {
                return EqCurveProjection.fromObservation((int[]) observation.value());
            }
        }
        return new int[EqCurveProjection.PAGE_BANDS];
    }

    private static void restoreOpenEqPage(String address) {
        MeizuHostSession hostSession = session;
        if (hostSession == null) return;
        for (Activity activity : new java.util.ArrayList<>(OPEN_EQ_PAGES)) {
            if (activity.isFinishing() || activity.isDestroyed()) continue;
            if (!address.equalsIgnoreCase(pageDeviceId(activity))) continue;
            Log.i(TAG, "eq: 回读未确认，恢复打开中 EQ 页滑杆 device=" + address);
            applyCurveToActivity(activity, readbackCurve(hostSession, address));
        }
    }

    private static final Set<Activity> OPEN_EQ_PAGES =
            Collections.newSetFromMap(new ConcurrentHashMap<Activity, Boolean>());

    private static void trackEqPages(XposedModule module, ClassLoader loader,
                                     MeizuHostProfile profile) throws Exception {
        Class<?> eqClass = Class.forName(profile.require(HostSymbol.EQ_PAGE_CLASS), false, loader);
        Method onResume = HostReflect.declaredMethod(eqClass, "onResume");
        module.hook(onResume).intercept(chain -> {
            Object result = chain.proceed();
            if (chain.getThisObject() instanceof Activity) {
                OPEN_EQ_PAGES.add((Activity) chain.getThisObject());
            }
            return result;
        });
        Method onDestroy = HostReflect.declaredMethod(eqClass, "onDestroy");
        module.hook(onDestroy).intercept(chain -> {
            Object result = chain.proceed();
            if (chain.getThisObject() instanceof Activity) {
                OPEN_EQ_PAGES.remove(chain.getThisObject());
            }
            return result;
        });
    }

    private static void applyCurveToActivity(Activity activity, int[] curve) {
        try {
            MeizuHostProfile profile = session.profile();
            Object binding = HostReflect.readOptional(activity,
                    profile.require(HostSymbol.EQ_PAGE_BINDING_FIELD));
            Object equalizerView = binding == null ? null
                    : HostReflect.readOptional(binding, profile.require(HostSymbol.EQ_BINDING_VIEW_FIELD));
            if (equalizerView == null) return;
            @SuppressWarnings("unchecked")
            java.util.Map<Integer, Float> map = (java.util.Map<Integer, Float>) HostReflect
                    .methodByArity(activity.getClass(), "j", 1).invoke(activity, curve.clone());
            Method setGains = HostReflect.declaredMethod(equalizerView.getClass(),
                    "setGains", java.util.Map.class);
            setGains.invoke(equalizerView, map);
            try { HostReflect.write(activity, "e", curve.clone()); }
            catch (Throwable ignored) { }
        } catch (Throwable error) {
            Log.w(TAG, "eq: 恢复滑杆曲线失败", error);
        }
    }

    private static void toast(String text) {
        android.app.Application app = appContext();
        if (app == null) return;
        MAIN.post(() -> {
            try {
                // makeText is hooked but only suppresses native Reset strings, so this passes through.
                Toast.makeText(app, text, Toast.LENGTH_SHORT).show();
            }
            catch (Throwable ignored) { }
        });
    }

    private static android.app.Application appContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getDeclaredMethod("currentApplication");
            Object app = m.invoke(null);
            return app instanceof android.app.Application ? (android.app.Application) app : null;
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
