package io.github.cnnceart.flymeears.host.hooks;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.Codec;
import io.github.cnnceart.flymeears.core.Command;
import io.github.cnnceart.flymeears.core.CommandResult;
import io.github.cnnceart.flymeears.core.CommandStatus;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.host.HostCommandMapper;
import io.github.cnnceart.flymeears.host.HostSymbol;
import io.github.cnnceart.flymeears.host.MeizuHostProfile;
import io.github.cnnceart.flymeears.host.MeizuHostSession;
import io.github.cnnceart.flymeears.host.MeizuProjection;
import io.github.cnnceart.flymeears.host.PlatformCodecs;
import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Installs Meizu SDK wrapper/list/capability hooks and pushes per-device projections to host callbacks. */
public final class MeizuSdkHooks {
    private static final String TAG = "FlymeEars";
    /** Host AudioDevice connection state values (h5 store / e6 list VM). */
    private static final int CONNECTION_STATE_DISCONNECTED = 0;
    private static final int CONNECTION_STATE_CONNECTED = 2;
    /** Wrapper handleConnectedStateChanged(deviceId, state) host states. */
    private static final int HOST_CONNECTION_DISCONNECTED = 0;
    private static final int HOST_CONNECTION_CONNECTED = 2;
    /** AudioFunctionStatusModel.sourceCodecType == 1 gates the low-latency row in CfgBaseViewModel. */
    private static final int LOW_LATENCY_SUPPORTED = 1;

    private static volatile MeizuHostSession SESSION;
    private static volatile MeizuHostProfile PROFILE;
    private static volatile Object WRAPPER;
    private static volatile boolean installed;
    private static final ConcurrentHashMap<String, DevicePushState> PUSH_STATES =
            new ConcurrentHashMap<>();
    private static final Object RESYNC_LOCK = new Object();
    private static volatile boolean resyncScheduled;

    private static final MeizuHostSession.Listener LISTENER = new MeizuHostSession.Listener() {
        @Override public void onSnapshot(DeviceSnapshot snapshot) {
            try {
                handleSnapshot(snapshot);
            } catch (Throwable error) {
                Log.w(TAG, "push: 处理快照失败", error);
            }
        }

        @Override public void onCommandResult(CommandResult result) {
            try {
                if (result != null && result.terminal() && result.status() != CommandStatus.CONFIRMED) {
                    Log.i(TAG, "push: 命令结果 " + result.kind() + " -> " + result.status()
                            + " " + result.message());
                    if (result.kind() == Command.Kind.DISCONNECT) {
                        toast("断开未生效，请在系统蓝牙设置中断开");
                    } else if (result.kind() == Command.Kind.CONNECT) {
                        toast("连接未生效，请在系统蓝牙设置中连接");
                    }
                }
            } catch (Throwable ignored) { }
        }

        @Override public void onConnectionChanged(boolean connected) {
            try {
                handleBrokerConnection(connected);
            } catch (Throwable error) {
                Log.w(TAG, "push: 处理连接变化失败", error);
            }
        }
    };

    private MeizuSdkHooks() { }

    private static void toast(String text) {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method method = at.getDeclaredMethod("currentApplication");
            Object app = method.invoke(null);
            if (app instanceof android.app.Application) {
                android.widget.Toast.makeText((android.app.Application) app, text,
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) { }
    }

    private interface Step {
        void run() throws Exception;
    }

    private static void step(String name, Step body) {
        try {
            body.run();
        } catch (Throwable error) {
            Log.e(TAG, "host hooks: 安装失败: " + name, error);
        }
    }

    public static synchronized void install(XposedModule module, ClassLoader loader,
                                            MeizuHostSession session) {
        if (module == null || loader == null || session == null) return;
        MeizuHostProfile profile = session.profile();
        if (profile == null || !profile.supported()) {
            Log.w(TAG, "host hooks: 不支持的宿主配置，跳过安装");
            return;
        }
        boolean loaderChanged = HostAudioDeviceCache.loader() != loader;
        if (loaderChanged) {
            HostAudioDeviceCache.reset(loader);
            PUSH_STATES.clear();
            WRAPPER = null;
            installed = false;
        }
        MeizuHostSession previous = SESSION;
        if (previous != null && previous != session) previous.removeListener(LISTENER);
        SESSION = session;
        PROFILE = profile;
        session.addListener(LISTENER);
        if (installed) {
            Log.i(TAG, "host hooks: 已安装，更新会话 profile=" + profile.profileId());
            return;
        }
        installed = true;
        Log.i(TAG, "host hooks: 安装宿主 SDK Hook profile=" + profile.profileId());
        step("wrapper", () -> installWrapperHooks(module, loader, profile));
        step("device-store", () -> installStoreHook(module, loader, profile));
        step("device-list-vm", () -> installListVmHook(module, loader, profile));
        step("capability-set", () -> installCapabilityHook(module, loader, profile));
        Log.i(TAG, "host hooks: 安装完成");
    }

    private static void hook(XposedModule module, Class<?> owner, String methodName,
                             Class<?>[] parameterTypes, XposedInterface.Hooker hooker)
            throws Exception {
        Method method = HostReflect.declaredMethod(owner, methodName, parameterTypes);
        module.hook(method).intercept(hooker);
    }

    // ------------------------------------------------------------------ wrapper hooks

    private static void installWrapperHooks(XposedModule module, ClassLoader loader,
                                            MeizuHostProfile profile) {
        final Class<?> wrapperClass;
        final Class<?> deviceClass;
        try {
            wrapperClass = Class.forName(profile.require(HostSymbol.WRAPPER_CLASS), false, loader);
            deviceClass = Class.forName(profile.require(HostSymbol.DEVICE_CLASS), false, loader);
        } catch (Throwable error) {
            Log.e(TAG, "host hooks: 解析 wrapper/device 类失败", error);
            return;
        }

        step("wrapper.isConnected", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_IS_CONNECTED),
                new Class<?>[]{String.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                return Boolean.valueOf(session.isConnected(deviceId));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: isConnected 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));

        step("wrapper.getDeviceAddress", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_GET_ADDRESS),
                new Class<?>[]{String.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                DeviceSnapshot snapshot = session.snapshot(deviceId);
                if (snapshot != null) return snapshot.id().address();
                String key = HostAudioDeviceCache.key(deviceId);
                return key != null ? key : deviceId;
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: getDeviceAddress 失败 " + deviceId, error);
                return null;
            }
        }));

        step("wrapper.getCacheDevice", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_GET_CACHE_DEVICE),
                new Class<?>[]{String.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                Object device = cachedDeviceFor(session, deviceId);
                if (device != null) return device;
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: getCacheDevice 失败 " + deviceId, error);
            }
            return null;
        }));

        step("wrapper.readStatusModel", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_READ_STATUS_MODEL),
                new Class<?>[]{deviceClass}, chain -> {
            captureWrapper(chain.getThisObject());
            Object result = chain.proceed();
            try {
                Object arg = chain.getArg(0);
                if (arg != null && deviceClass.isInstance(arg)) {
                    MeizuHostSession session = SESSION;
                    String id = deviceId(arg);
                    if (managed(session, id)) applyDeviceState(session, arg);
                }
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: readStatusModel 投影失败", error);
            }
            return result;
        }));

        step("wrapper.queryBattery", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_QUERY_BATTERY),
                new Class<?>[]{String.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                MeizuProjection projection = session.projection(deviceId);
                if (projection == null || !projection.supportsBattery()
                        || !hasBatteryValue(projection)) return null;
                return buildBattery(profile, projection, cachedModelBattery(profile, deviceId));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: queryBattery 失败 " + deviceId, error);
                return null;
            }
        }));

        step("wrapper.queryWearingStatus", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_QUERY_WEARING),
                new Class<?>[]{String.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                MeizuProjection projection = session.projection(deviceId);
                if (projection == null || !hasWearingValue(projection)) return null;
                return buildWearing(profile, projection);
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: queryWearingStatus 失败 " + deviceId, error);
                return null;
            }
        }));

        step("wrapper.setAncSwitch", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_ANC_SWITCH),
                new Class<?>[]{String.class, int.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                int mode = ((Number) chain.getArg(1)).intValue();
                return Boolean.valueOf(submitControl(session, deviceId,
                        HostCommandMapper.noiseMode(mode)));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setAncSwitch 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));

        step("wrapper.setAncMode", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_ANC_MODE),
                new Class<?>[]{String.class, int.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                int level = ((Number) chain.getArg(1)).intValue();
                return Boolean.valueOf(submitControl(session, deviceId,
                        HostCommandMapper.noiseLevel(level)));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setAncMode 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));

        step("wrapper.setEQMode", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_EQ_MODE),
                new Class<?>[]{String.class, int.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                int preset = ((Number) chain.getArg(1)).intValue();
                submitControl(session, deviceId, HostCommandMapper.eqPreset(preset));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setEQMode 失败 " + deviceId, error);
            }
            return null;
        }));

        step("wrapper.setHighQualityMode", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_HIGH_QUALITY),
                new Class<?>[]{String.class, int.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                int quality = ((Number) chain.getArg(1)).intValue();
                if (quality == MeizuProjection.QUALITY_LDAC && !PlatformCodecs.supportsLdac()) {
                    Log.i(TAG, "host hooks: 本机缺少 LDAC 编码库，拒绝下发 device=" + deviceId);
                    return null;
                }
                submitControl(session, deviceId, HostCommandMapper.highQuality(quality));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setHighQualityMode 失败 " + deviceId, error);
            }
            return null;
        }));

        step("wrapper.setLhdcAudioMode", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_LHDC_AUDIO_MODE),
                new Class<?>[]{String.class, int.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                int mode = ((Number) chain.getArg(1)).intValue();
                if (!session.supports(deviceId, Capability.HIGH_RESOLUTION)) {
                    // The LHDC mode switch is the Hi-Res switch (17 = LHDC, 18 = LHDC Hi-Res).
                    // Without the opt-in, sending it would renegotiate the codec and drop the
                    // audio link for a capability the device never granted.
                    Log.i(TAG, "host hooks: HIGH_RESOLUTION 未授权，忽略 LHDC 模式切换 device="
                            + deviceId + " mode=" + mode);
                    return null;
                }
                List<Command> commands = HostCommandMapper.lhdcMode(mode);
                for (Command command : commands) submitControl(session, deviceId, command);
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setLhdcAudioMode 失败 " + deviceId, error);
            }
            return null;
        }));

        step("wrapper.setLhdcEnable", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_LHDC_ENABLE),
                new Class<?>[]{String.class, boolean.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                boolean enabled = Boolean.TRUE.equals(chain.getArg(1));
                if (!session.supports(deviceId, Capability.HIGH_RESOLUTION)) {
                    // Hi-Res is experimental and needs an explicit opt-in. Submitting the paired
                    // codec switch anyway would drop and re-establish the audio link for nothing.
                    Log.i(TAG, "host hooks: HIGH_RESOLUTION 未授权，不下发、不重连 device=" + deviceId);
                    return Boolean.FALSE;
                }
                boolean codec = submitControl(session, deviceId, new Command.SetCodec(Codec.LHDC));
                boolean hiRes = submitControl(session, deviceId,
                        new Command.SetHighResolution(enabled));
                return Boolean.valueOf(codec && hiRes);
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setLhdcEnable 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));

        step("wrapper.setLowLatency", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_LOW_LATENCY),
                new Class<?>[]{String.class, boolean.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                boolean enabled = Boolean.TRUE.equals(chain.getArg(1));
                return Boolean.valueOf(submitControl(session, deviceId,
                        new Command.SetLowLatency(enabled)));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setLowLatency 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));

        step("wrapper.setMultipleConnectionEnable", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_MULTIPLE_CONNECTION),
                new Class<?>[]{String.class, boolean.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                boolean enabled = Boolean.TRUE.equals(chain.getArg(1));
                return Boolean.valueOf(submitControl(session, deviceId,
                        new Command.SetDualConnection(enabled)));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setMultipleConnectionEnable 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));

        step("wrapper.setDeviceName", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_SET_DEVICE_NAME),
                new Class<?>[]{String.class, String.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                Object value = chain.getArg(1);
                if (!(value instanceof String) || ((String) value).isEmpty()) {
                    return Boolean.FALSE;
                }
                return Boolean.valueOf(submitControl(session, deviceId,
                        new Command.RenameLocal((String) value)));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: setDeviceName 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));

        step("wrapper.disconnectDevice", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_DISCONNECT),
                new Class<?>[]{String.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                return Boolean.valueOf(submitControl(session, deviceId, new Command.Disconnect()));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: disconnectDevice 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));

        step("wrapper.connectToDevice", () -> hook(module, wrapperClass,
                profile.require(HostSymbol.WRAPPER_CONNECT_TO_DEVICE),
                new Class<?>[]{String.class}, chain -> {
            captureWrapper(chain.getThisObject());
            String deviceId = stringArg(chain, 0);
            MeizuHostSession session = SESSION;
            if (!managed(session, deviceId)) return chain.proceed();
            try {
                return Boolean.valueOf(submitControl(session, deviceId, new Command.Connect()));
            } catch (Throwable error) {
                Log.w(TAG, "host hooks: connectToDevice 失败 " + deviceId, error);
                return Boolean.FALSE;
            }
        }));
    }

    // ------------------------------------------------------------------ device store / list

    private static void installStoreHook(XposedModule module, ClassLoader loader,
                                         MeizuHostProfile profile) throws Exception {
        Class<?> store = Class.forName(profile.require(HostSymbol.STORE_CLASS), false, loader);
        hook(module, store, profile.require(HostSymbol.STORE_METHOD_DEVICES),
                new Class<?>[0], chain -> {
            Object result = chain.proceed();
            try {
                MeizuHostSession session = SESSION;
                if (session != null && result instanceof Set<?>) {
                    injectStoreSet(session, profile, result);
                }
            } catch (Throwable error) {
                Log.w(TAG, "device store: 注入失败", error);
            }
            return result;
        });
    }

    @SuppressWarnings("unchecked")
    private static void injectStoreSet(MeizuHostSession session, MeizuHostProfile profile,
                                       Object setObject) {
        if (!(setObject instanceof Set<?>)) return;
        Set<Object> devices = (Set<Object>) setObject;
        List<DeviceSnapshot> snapshots = session.snapshots();
        Set<String> live = new HashSet<>();
        for (DeviceSnapshot snapshot : snapshots) live.add(snapshot.id().address());

        synchronized (devices) {
            Iterator<Object> iterator = devices.iterator();
            while (iterator.hasNext()) {
                Object existing = iterator.next();
                if (existing == null || !HostAudioDeviceCache.isCachedObject(existing)) continue;
                String key = HostAudioDeviceCache.key(deviceId(existing));
                if (key != null && !live.contains(key)) {
                    try {
                        iterator.remove();
                    } catch (Throwable ignored) { }
                }
            }
        }

        for (DeviceSnapshot snapshot : snapshots) {
            String address = snapshot.id().address();
            if (!managed(session, address)) continue;
            synchronized (devices) {
                if (containsDevice(devices, address)) continue;
            }
            Object device = HostAudioDeviceCache.canonical(profile, snapshot);
            if (device == null) continue;
            try {
                MeizuProjection projection = session.projection(address);
                if (projection != null) {
                    applyProjection(session, profile, device, address, projection);
                }
            } catch (Throwable error) {
                Log.w(TAG, "device store: 写状态模型失败 " + address, error);
            }
            synchronized (devices) {
                if (containsDevice(devices, address)) continue;
                try {
                    devices.add(device);
                    Log.i(TAG, "device store: 已注入 " + address);
                } catch (Throwable error) {
                    Log.w(TAG, "device store: 添加设备失败 " + address, error);
                }
            }
        }
    }

    private static boolean containsDevice(Set<Object> devices, String address) {
        for (Object existing : devices) {
            if (existing == null) continue;
            String key = HostAudioDeviceCache.key(deviceId(existing));
            if (key != null && key.equals(address)) return true;
        }
        return false;
    }

    private static void installListVmHook(XposedModule module, ClassLoader loader,
                                          MeizuHostProfile profile) throws Exception {
        Class<?> viewModel = Class.forName(profile.require(HostSymbol.LIST_VM_CLASS), false, loader);
        Class<?> deviceClass = Class.forName(profile.require(HostSymbol.DEVICE_CLASS), false, loader);
        hook(module, viewModel, profile.require(HostSymbol.LIST_VM_METHOD_REFRESH),
                new Class<?>[0], chain -> {
            Object result = chain.proceed();
            try {
                MeizuHostSession session = SESSION;
                if (session != null) {
                    markListConnections(session, profile, chain.getThisObject(), deviceClass);
                }
            } catch (Throwable error) {
                Log.w(TAG, "device list: 标记连接态失败", error);
            }
            return result;
        });
    }

    private static void markListConnections(MeizuHostSession session, MeizuHostProfile profile,
                                            Object viewModel, Class<?> deviceClass) {
        if (viewModel == null) return;
        List<?> items = findListField(viewModel);
        if (items == null) return;
        String connectionField = profile.require(HostSymbol.DEVICE_FIELD_CONNECTION_STATE);
        for (Object item : new ArrayList<Object>(items)) {
            Object device = findAudioDevice(item, deviceClass);
            if (device == null) continue;
            String id = deviceId(device);
            if (!managed(session, id)) continue;
            try {
                boolean connected = session.isConnected(id);
                HostReflect.write(device, connectionField, Integer.valueOf(connected
                        ? CONNECTION_STATE_CONNECTED : CONNECTION_STATE_DISCONNECTED));
            } catch (Throwable error) {
                Log.w(TAG, "device list: 更新连接态失败 " + id, error);
            }
        }
    }

    private static List<?> findListField(Object target) {
        if (target == null) return null;
        for (Class<?> current = target.getClass(); current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(target);
                    if (value instanceof List<?>) return (List<?>) value;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static Object findAudioDevice(Object item, Class<?> deviceClass) {
        if (item == null) return null;
        if (deviceClass.isInstance(item)) return item;
        for (Class<?> current = item.getClass(); current != null && current != Object.class;
                current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                try {
                    field.setAccessible(true);
                    Object value = field.get(item);
                    if (deviceClass.isInstance(value)) return value;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ capability set

    private static void installCapabilityHook(XposedModule module, ClassLoader loader,
                                              MeizuHostProfile profile) throws Exception {
        Class<?> capabilityOwner = Class.forName(
                profile.require(HostSymbol.CAPABILITY_RESOLVER_CLASS), false, loader);
        Class<?> deviceClass = Class.forName(profile.require(HostSymbol.DEVICE_CLASS), false, loader);
        Class<?> featureEnum = Class.forName(
                profile.require(HostSymbol.FEATURE_ENUM_CLASS), false, loader);
        hook(module, capabilityOwner, profile.require(HostSymbol.CAPABILITY_RESOLVER_METHOD),
                new Class<?>[]{deviceClass}, chain -> {
            Object result = chain.proceed();
            try {
                MeizuHostSession session = SESSION;
                Object device = chain.getArg(0);
                if (session != null && device != null && deviceClass.isInstance(device)
                        && result instanceof Set<?>) {
                    String id = deviceId(device);
                    if (managed(session, id)) {
                        addCapabilities(session, profile, featureEnum, id, result);
                    }
                }
            } catch (Throwable error) {
                Log.w(TAG, "capability: 注入失败", error);
            }
            return result;
        });
    }

    @SuppressWarnings("unchecked")
    private static void addCapabilities(MeizuHostSession session, MeizuHostProfile profile,
                                        Class<?> featureEnum, String deviceId, Object setObject) {
        Set<Object> features = (Set<Object>) setObject;
        if (supports(session, deviceId, Capability.EQ_PRESETS)
                || supports(session, deviceId, Capability.CUSTOM_EQ)) {
            addFeature(features, featureEnum, profile.require(HostSymbol.FEATURE_FIELD_EQ));
        }
        if (supports(session, deviceId, Capability.CODEC_SELECTION)
                || supports(session, deviceId, Capability.HIGH_RESOLUTION)) {
            addFeature(features, featureEnum,
                    profile.require(HostSymbol.FEATURE_FIELD_HIGH_QUALITY));
        }
        if (supports(session, deviceId, Capability.LOW_LATENCY)) {
            addFeature(features, featureEnum,
                    profile.require(HostSymbol.FEATURE_FIELD_LOW_LATENCY));
        }
        if (supports(session, deviceId, Capability.DUAL_CONNECTION)) {
            addFeature(features, featureEnum,
                    profile.require(HostSymbol.FEATURE_FIELD_DUAL_CONNECT));
        }
    }

    private static void addFeature(Set<Object> features, Class<?> featureEnum, String fieldName) {
        try {
            Object feature = HostReflect.field(featureEnum, fieldName).get(null);
            if (feature != null) features.add(feature);
        } catch (Throwable error) {
            Log.w(TAG, "capability: 注入 feature 失败 " + fieldName, error);
        }
    }

    // ------------------------------------------------------------------ state projection / push

    private static void handleSnapshot(DeviceSnapshot snapshot) {
        MeizuHostSession session = SESSION;
        MeizuHostProfile profile = PROFILE;
        if (session == null || profile == null || snapshot == null) return;
        String address = snapshot.id().address();
        if (!managed(session, address) || session.snapshot(address) == null) return;
        Object device = HostAudioDeviceCache.canonical(profile, snapshot);
        if (device == null) return;
        MeizuProjection projection = session.projection(address);
        if (projection == null) return;
        applyProjection(session, profile, device, address, projection);

        boolean connected = session.isConnected(address);
        DevicePushState state = PUSH_STATES.computeIfAbsent(address, key -> new DevicePushState());
        boolean connectionChanged = false;
        synchronized (state) {
            Object wrapper = WRAPPER;
            if (wrapper != null && (!state.connectionPushed || state.pushedConnected != connected)) {
                if (pushConnection(profile, wrapper, address, device, connected)) {
                    state.connectionPushed = true;
                    state.pushedConnected = connected;
                    connectionChanged = true;
                    state.fields.clear();
                }
            }
        }

        Object wrapper = WRAPPER;
        Object sdkCallback = wrapper == null ? null
                : wrapperField(profile, wrapper, HostSymbol.WRAPPER_FIELD_SDK_CALLBACK);
        boolean pushedFields = false;
        if (sdkCallback != null) {
            synchronized (state) {
                pushedFields = pushFields(profile, sdkCallback, address, device, projection, state);
            }
        }
        if (connectionChanged || pushedFields) notifyLiveData(profile, device);
    }

    private static void handleBrokerConnection(boolean connected) {
        MeizuHostSession session = SESSION;
        if (session == null) return;
        if (connected) {
            for (DeviceSnapshot snapshot : session.snapshots()) {
                try {
                    handleSnapshot(snapshot);
                } catch (Throwable error) {
                    Log.w(TAG, "push: 重放快照失败", error);
                }
            }
            return;
        }
        Object wrapper = WRAPPER;
        MeizuHostProfile profile = PROFILE;
        if (wrapper != null && profile != null) {
            for (Map.Entry<String, DevicePushState> entry : new ArrayList<>(PUSH_STATES.entrySet())) {
                String address = entry.getKey();
                DevicePushState state = entry.getValue();
                boolean wasConnected;
                synchronized (state) {
                    wasConnected = state.connectionPushed && state.pushedConnected;
                }
                if (!wasConnected) continue;
                Object device = HostAudioDeviceCache.find(address);
                if (device == null) continue;
                try {
                    if (pushConnection(profile, wrapper, address, device, false)) {
                        notifyLiveData(profile, device);
                    }
                } catch (Throwable error) {
                    Log.w(TAG, "push: 推送断开失败 " + address, error);
                }
            }
        }
        PUSH_STATES.clear();
    }

    private static boolean pushConnection(MeizuHostProfile profile, Object wrapper, String address,
                                          Object device, boolean connected) {
        if (wrapper == null) return false;
        boolean handled = false;
        try {
            Method method = HostReflect.methodByArity(wrapper.getClass(),
                    profile.require(HostSymbol.WRAPPER_HANDLE_CONNECTED_STATE), 2);
            method.invoke(wrapper, address, Integer.valueOf(connected
                    ? HOST_CONNECTION_CONNECTED : HOST_CONNECTION_DISCONNECTED));
            handled = true;
            Log.i(TAG, "push: " + address + " handleConnectedStateChanged -> "
                    + (connected ? "2" : "0"));
        } catch (Throwable error) {
            Log.w(TAG, "push: handleConnectedStateChanged 失败 " + address, error);
        }
        // handleConnectedStateChanged already dispatches deviceConnectionSuccessful /
        // deviceDisconnected through wrapper.callbackHandler; only fall back to a direct
        // callbackHandler push if that wrapper entry could not be invoked.
        if (!handled) {
            try {
                Object handler = wrapperField(profile, wrapper,
                        HostSymbol.WRAPPER_FIELD_CALLBACK_HANDLER);
                if (handler != null) {
                    handled = connected
                            ? invokeCallback(handler, "deviceConnectionSuccessful", device)
                            : invokeCallback(handler, "deviceDisconnected", address);
                }
            } catch (Throwable error) {
                Log.w(TAG, "push: callbackHandler 兜底失败 " + address, error);
            }
        }
        return handled;
    }

    private static boolean pushFields(MeizuHostProfile profile, Object sdkCallback, String address,
                                      Object device, MeizuProjection projection,
                                      DevicePushState state) {
        boolean pushed = false;
        String name = projection.name();
        if (name != null && !name.isEmpty()) {
            pushed |= pushField(state, "name", name, sdkCallback,
                    "onDeviceNameChanged", address, name);
        }
        if (projection.supportsBattery() && hasBatteryValue(projection)) {
            String token = batteryToken(projection);
            if (!token.equals(state.fields.get("battery"))) {
                Object battery = buildBattery(profile, projection, modelBattery(profile, device));
                if (battery != null && invokeCallback(sdkCallback,
                        "onElectricityOfEarphoneChanged", address, battery)) {
                    state.fields.put("battery", token);
                    pushed = true;
                }
            }
        }
        Integer noiseMode = projection.hostNoiseMode();
        if (noiseMode != null) {
            pushed |= pushField(state, "noiseMode", String.valueOf(noiseMode), sdkCallback,
                    "onNoiseControlModeChanged", address, noiseMode);
        }
        Integer noiseLevel = projection.hostNoiseLevel();
        if (noiseLevel != null) {
            pushed |= pushField(state, "noiseLevel", String.valueOf(noiseLevel), sdkCallback,
                    "onNoiseReductionModeChanged", address, noiseLevel);
        }
        Integer eq = projection.hostEqPreset();
        if (eq != null) {
            pushed |= pushField(state, "eq", String.valueOf(eq), sdkCallback,
                    "onEqModeChanged", address, eq);
        }
        Integer highQuality = projection.hostHighQuality();
        if (highQuality != null) {
            pushed |= pushField(state, "highQuality", String.valueOf(highQuality), sdkCallback,
                    "onHighQualityAudioModeChanged", address, highQuality);
        }
        Integer lhdcMode = projection.hostLhdcMode();
        if (lhdcMode != null) {
            pushed |= pushField(state, "lhdcMode", String.valueOf(lhdcMode), sdkCallback,
                    "onLhdcAudioModeChanged", address, lhdcMode);
        }
        Boolean lowLatency = projection.hostLowLatency();
        if (lowLatency != null) {
            pushed |= pushField(state, "lowLatency", String.valueOf(lowLatency), sdkCallback,
                    "onGameModeChanged", address, lowLatency);
        }
        Boolean dualConnection = projection.hostDualConnection();
        if (dualConnection != null) {
            pushed |= pushField(state, "dualConnection", String.valueOf(dualConnection),
                    sdkCallback, "onMultipleConnectionsEnabledChanged", address, dualConnection);
        }
        Map<String, String> dualDevices = projection.dualDevices();
        if (dualDevices != null && !dualDevices.isEmpty()) {
            String token = new LinkedHashMap<String, String>(dualDevices).toString();
            if (!token.equals(state.fields.get("dualDevices"))) {
                if (invokeCallback(sdkCallback, "onMultipleConnectDevicesChanged", address,
                        new LinkedHashMap<String, String>(dualDevices))) {
                    state.fields.put("dualDevices", token);
                    pushed = true;
                }
            }
        }
        if (hasWearingValue(projection)) {
            String token = wearingToken(projection);
            if (!token.equals(state.fields.get("wearing"))) {
                Object wearing = buildWearing(profile, projection);
                if (wearing != null && invokeCallback(sdkCallback,
                        "onEarphoneWearingStatusChanged", address, wearing)) {
                    state.fields.put("wearing", token);
                    pushed = true;
                }
            }
        }
        return pushed;
    }

    private static boolean pushField(DevicePushState state, String key, String token,
                                     Object sdkCallback, String method, Object... args) {
        if (token.equals(state.fields.get(key))) return false;
        if (!invokeCallback(sdkCallback, method, args)) return false;
        state.fields.put(key, token);
        return true;
    }

    private static void applyProjection(MeizuHostSession session, MeizuHostProfile profile,
                                        Object device, String address, MeizuProjection projection) {
        if (device == null || projection == null) return;
        try {
            Object model = HostReflect.call(device, profile.require(HostSymbol.DEVICE_METHOD_MODEL));
            if (model == null) return;
            String name = projection.name();
            if (name != null && !name.isEmpty()) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_NAME), name);
                HostReflect.write(device, profile.require(HostSymbol.DEVICE_FIELD_NAME), name);
            }
            if (projection.supportsBattery() && hasBatteryValue(projection)) {
                Object old = HostReflect.readOptional(model,
                        profile.require(HostSymbol.STATUS_FIELD_BATTERY));
                Object battery = buildBattery(profile, projection, old);
                if (battery != null) {
                    HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_BATTERY), battery);
                }
            }
            Integer noiseMode = projection.hostNoiseMode();
            if (noiseMode != null) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_ANC_SWITCH),
                        noiseMode);
            }
            Integer noiseLevel = projection.hostNoiseLevel();
            if (noiseLevel != null) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_ANC_LEVEL),
                        noiseLevel);
            }
            Integer eq = projection.hostEqPreset();
            if (eq != null) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_EQ), eq);
            }
            Integer highQuality = projection.hostHighQuality();
            if (highQuality != null) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_HIGH_QUALITY),
                        highQuality);
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_LHDC_SWITCH),
                        Boolean.valueOf(highQuality.intValue() == MeizuProjection.QUALITY_LHDC));
            }
            Integer lhdcMode = projection.hostLhdcMode();
            if (lhdcMode != null) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_LHDC_MODE),
                        lhdcMode);
            }
            Boolean lowLatency = projection.hostLowLatency();
            if (lowLatency != null) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_LOW_LATENCY),
                        lowLatency);
            }
            Boolean dualConnection = projection.hostDualConnection();
            if (dualConnection != null) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_DUAL_CONNECT),
                        dualConnection);
            }
            Map<String, String> dualDevices = projection.dualDevices();
            if (dualDevices != null && !dualDevices.isEmpty()) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_DUAL_DEVICES),
                        new LinkedHashMap<String, String>(dualDevices));
            }
            if (session != null && supports(session, address, Capability.LOW_LATENCY)) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_LOW_LATENCY_SUPPORT),
                        Integer.valueOf(LOW_LATENCY_SUPPORTED));
            }
            if (session != null && supports(session, address, Capability.HIGH_RESOLUTION)) {
                HostReflect.write(model, profile.require(HostSymbol.STATUS_FIELD_LHDC_SUPPORT),
                        Boolean.TRUE);
            }
        } catch (Throwable error) {
            Log.w(TAG, "push: 写入状态模型失败 " + address, error);
        }
    }

    private static void applyDeviceState(MeizuHostSession session, Object device) {
        MeizuHostProfile profile = PROFILE;
        if (profile == null || session == null || device == null) return;
        try {
            String id = deviceId(device);
            if (!managed(session, id)) return;
            DeviceSnapshot snapshot = session.snapshot(id);
            if (snapshot == null) return;
            MeizuProjection projection = session.projection(id);
            if (projection == null) return;
            String address = snapshot.id().address();
            Object canonical = HostAudioDeviceCache.remember(snapshot, device);
            applyProjection(session, profile, device, address, projection);
            if (canonical != null && canonical != device) {
                applyProjection(session, profile, canonical, address, projection);
            }
        } catch (Throwable error) {
            Log.w(TAG, "push: 写入设备状态失败", error);
        }
    }

    private static Object cachedDeviceFor(MeizuHostSession session, String deviceId) {
        MeizuHostProfile profile = PROFILE;
        if (session == null || profile == null) return null;
        String key = HostAudioDeviceCache.key(deviceId);
        if (key == null) return null;
        Object device = HostAudioDeviceCache.find(key);
        DeviceSnapshot snapshot = session.snapshot(key);
        if (device == null) {
            if (snapshot == null) return null;
            device = HostAudioDeviceCache.canonical(profile, snapshot);
        }
        if (device != null && snapshot != null) {
            MeizuProjection projection = session.projection(key);
            if (projection != null) {
                applyProjection(session, profile, device, snapshot.id().address(), projection);
            }
        }
        return device;
    }

    private static Object modelBattery(MeizuHostProfile profile, Object device) {
        if (profile == null || device == null) return null;
        try {
            Object model = HostReflect.call(device, profile.require(HostSymbol.DEVICE_METHOD_MODEL));
            return HostReflect.readOptional(model, profile.require(HostSymbol.STATUS_FIELD_BATTERY));
        } catch (Throwable error) {
            return null;
        }
    }

    private static Object cachedModelBattery(MeizuHostProfile profile, String deviceId) {
        return modelBattery(profile, HostAudioDeviceCache.find(deviceId));
    }

    private static Object buildBattery(MeizuHostProfile profile, MeizuProjection projection,
                                       Object oldBattery) {
        try {
            ClassLoader loader = HostAudioDeviceCache.loader();
            if (loader == null) return null;
            Class<?> type = Class.forName(profile.require(HostSymbol.BATTERY_CLASS), true, loader);
            int oldBox = intGetter(oldBattery, "getEarphoneBox");
            int oldLeft = intGetter(oldBattery, "getLeftEarphone");
            int oldRight = intGetter(oldBattery, "getRightEarphone");
            boolean oldBoxCharging = booleanGetter(oldBattery, "isEarphoneBoxCharging");
            boolean oldLeftCharging = booleanGetter(oldBattery, "isLeftEarphoneCharging");
            boolean oldRightCharging = booleanGetter(oldBattery, "isRightEarphoneCharging");
            int box = projection.caseBattery() != null
                    ? projection.caseBattery().intValue() : oldBox;
            int left = projection.leftBattery() != null
                    ? projection.leftBattery().intValue() : oldLeft;
            int right = projection.rightBattery() != null
                    ? projection.rightBattery().intValue() : oldRight;
            boolean boxCharging = projection.caseCharging() != null
                    ? projection.caseCharging().booleanValue() : oldBoxCharging;
            boolean leftCharging = projection.leftCharging() != null
                    ? projection.leftCharging().booleanValue() : oldLeftCharging;
            boolean rightCharging = projection.rightCharging() != null
                    ? projection.rightCharging().booleanValue() : oldRightCharging;
            Constructor<?> constructor = type.getConstructor(int.class, boolean.class, int.class,
                    boolean.class, int.class, boolean.class);
            return constructor.newInstance(box, boxCharging, left, leftCharging, right, rightCharging);
        } catch (Throwable error) {
            Log.w(TAG, "push: 构造 ElectricityOfDevice 失败", error);
            return null;
        }
    }

    static Object buildWearing(MeizuHostProfile profile, MeizuProjection projection) {
        try {
            ClassLoader loader = HostAudioDeviceCache.loader();
            if (loader == null) return null;
            Class<?> type = Class.forName(profile.require(HostSymbol.WEARING_CLASS), true, loader);
            Object value = type.getConstructor(boolean.class, boolean.class, boolean.class,
                    boolean.class).newInstance(
                    Boolean.TRUE.equals(projection.leftInCase()),
                    Boolean.TRUE.equals(projection.leftWearing()),
                    Boolean.TRUE.equals(projection.rightInCase()),
                    Boolean.TRUE.equals(projection.rightWearing()));
            try {
                Method effective = HostReflect.methodByArity(type, "setEffective", 1);
                effective.invoke(value, Boolean.TRUE);
            } catch (Throwable ignored) { }
            return value;
        } catch (Throwable error) {
            Log.w(TAG, "push: 构造 EarphoneWearingStatus 失败", error);
            return null;
        }
    }

    private static int intGetter(Object target, String name) {
        Object value = callQuietly(target, name);
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private static boolean booleanGetter(Object target, String name) {
        return Boolean.TRUE.equals(callQuietly(target, name));
    }

    private static Object callQuietly(Object target, String name) {
        if (target == null) return null;
        try {
            return HostReflect.call(target, name);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean hasBatteryValue(MeizuProjection projection) {
        return projection.leftBattery() != null || projection.rightBattery() != null
                || projection.caseBattery() != null || projection.leftCharging() != null
                || projection.rightCharging() != null || projection.caseCharging() != null;
    }

    static boolean hasWearingValue(MeizuProjection projection) {
        return projection.leftWearing() != null || projection.rightWearing() != null
                || projection.leftInCase() != null || projection.rightInCase() != null;
    }

    private static String batteryToken(MeizuProjection projection) {
        return projection.caseBattery() + "/" + projection.caseCharging() + "/"
                + projection.leftBattery() + "/" + projection.leftCharging() + "/"
                + projection.rightBattery() + "/" + projection.rightCharging();
    }

    private static String wearingToken(MeizuProjection projection) {
        return projection.leftInCase() + "/" + projection.leftWearing() + "/"
                + projection.rightInCase() + "/" + projection.rightWearing();
    }

    private static boolean invokeCallback(Object target, String methodName, Object... args) {
        if (target == null) return false;
        try {
            Method method = HostReflect.methodByArity(target.getClass(), methodName, args.length);
            method.invoke(target, args);
            return true;
        } catch (Throwable error) {
            Log.w(TAG, "push: 回调 " + methodName + " 失败", error);
            return false;
        }
    }

    private static Object wrapperField(MeizuHostProfile profile, Object wrapper, HostSymbol symbol) {
        if (wrapper == null) return null;
        try {
            return HostReflect.read(wrapper, profile.require(symbol));
        } catch (Throwable error) {
            Log.w(TAG, "push: 读取 wrapper 字段失败 " + symbol, error);
            return null;
        }
    }

    private static void notifyLiveData(MeizuHostProfile profile, Object device) {
        if (profile == null || device == null) return;
        try {
            Object liveData = HostReflect.call(device,
                    profile.require(HostSymbol.DEVICE_METHOD_LIVE_DATA));
            if (liveData != null) {
                HostReflect.call(liveData, profile.require(HostSymbol.LIVE_DATA_NOTIFY));
            }
        } catch (Throwable error) {
            Log.w(TAG, "push: LiveData 通知失败", error);
        }
    }

    static void captureWrapper(Object candidate) {
        if (candidate == null) return;
        MeizuHostProfile profile = PROFILE;
        ClassLoader loader = HostAudioDeviceCache.loader();
        if (profile == null || loader == null) return;
        try {
            Class<?> wrapperClass = Class.forName(
                    profile.require(HostSymbol.WRAPPER_CLASS), false, loader);
            if (!wrapperClass.isInstance(candidate)) return;
        } catch (Throwable error) {
            return;
        }
        if (WRAPPER != candidate) {
            WRAPPER = candidate;
            scheduleResync();
        }
    }

    private static void scheduleResync() {
        synchronized (RESYNC_LOCK) {
            if (resyncScheduled) return;
            resyncScheduled = true;
        }
        try {
            new Handler(Looper.getMainLooper()).post(() -> {
                synchronized (RESYNC_LOCK) {
                    resyncScheduled = false;
                }
                MeizuHostSession session = SESSION;
                if (session == null) return;
                for (DeviceSnapshot snapshot : session.snapshots()) {
                    try {
                        handleSnapshot(snapshot);
                    } catch (Throwable error) {
                        Log.w(TAG, "push: 补推快照失败", error);
                    }
                }
            });
        } catch (Throwable error) {
            synchronized (RESYNC_LOCK) {
                resyncScheduled = false;
            }
            Log.w(TAG, "push: 安排补推失败", error);
        }
    }

    static boolean managed(MeizuHostSession session, String deviceId) {
        if (session == null || deviceId == null || deviceId.isEmpty()) return false;
        try {
            return session.isManaged(deviceId);
        } catch (Throwable error) {
            Log.w(TAG, "host hooks: isManaged 失败 " + deviceId, error);
            return false;
        }
    }

    private static boolean supports(MeizuHostSession session, String deviceId,
                                    Capability capability) {
        if (session == null || deviceId == null) return false;
        try {
            return session.supports(deviceId, capability);
        } catch (Throwable error) {
            return false;
        }
    }

    private static boolean submitControl(MeizuHostSession session, String deviceId,
                                         Command command) {
        try {
            boolean accepted = session.submit(deviceId, command);
            if (!accepted) {
                Log.w(TAG, "host hooks: 命令未被接受 " + command.kind() + " -> " + deviceId);
            }
            return accepted;
        } catch (Throwable error) {
            Log.w(TAG, "host hooks: 命令提交失败 " + command.kind() + " -> " + deviceId, error);
            return false;
        }
    }

    static String deviceId(Object device) {
        MeizuHostProfile profile = PROFILE;
        if (profile == null || device == null) return null;
        try {
            Object value = HostReflect.read(device, profile.require(HostSymbol.DEVICE_FIELD_ID));
            return value == null ? null : String.valueOf(value);
        } catch (Throwable error) {
            return null;
        }
    }

    private static String stringArg(XposedInterface.Chain chain, int index) {
        try {
            Object value = chain.getArg(index);
            return value instanceof String ? (String) value : null;
        } catch (Throwable error) {
            return null;
        }
    }

    static MeizuHostSession session() {
        return SESSION;
    }

    static MeizuHostProfile profile() {
        return PROFILE;
    }

    private static final class DevicePushState {
        boolean connectionPushed;
        boolean pushedConnected;
        final Map<String, String> fields = new HashMap<>();
    }
}
