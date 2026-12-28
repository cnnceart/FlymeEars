package io.github.cnnceart.flymeears.host.hooks;

import android.util.Log;
import io.github.cnnceart.flymeears.core.DeviceIdentity;
import io.github.cnnceart.flymeears.core.DeviceSnapshot;
import io.github.cnnceart.flymeears.host.HostSymbol;
import io.github.cnnceart.flymeears.host.MeizuHostProfile;
import java.lang.reflect.Constructor;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Process/ClassLoader-local AudioDevice cache keyed by the real Bluetooth MAC address.
 * Every managed device owns exactly one host AudioDevice instance.
 */
final class HostAudioDeviceCache {
    private static final String TAG = "FlymeEars";

    /** Real MAC (upper case) -> host AudioDevice instance. */
    static final ConcurrentHashMap<String, Object> DEVICES =
            new ConcurrentHashMap<String, Object>();

    private static volatile ClassLoader cacheLoader;

    private HostAudioDeviceCache() { }

    static ClassLoader loader() {
        return cacheLoader;
    }

    static synchronized void reset(ClassLoader loader) {
        DEVICES.clear();
        cacheLoader = loader;
    }

    static String key(String address) {
        if (address == null) return null;
        String normalized = address.trim().toUpperCase(Locale.ROOT);
        return normalized.isEmpty() ? null : normalized;
    }

    static Object find(String address) {
        String key = key(address);
        return key == null ? null : DEVICES.get(key);
    }

    static boolean containsDeviceId(String address) {
        String key = key(address);
        return key != null && DEVICES.containsKey(key);
    }

    static boolean isCachedObject(Object candidate) {
        if (candidate == null) return false;
        for (Object cached : DEVICES.values()) {
            if (cached == candidate) return true;
        }
        return false;
    }

    /** Returns the single cached AudioDevice for this snapshot, constructing it on first use. */
    static Object canonical(MeizuHostProfile profile, DeviceSnapshot snapshot) {
        if (profile == null || snapshot == null) return null;
        String key = snapshot.id().address();
        Object existing = DEVICES.get(key);
        if (existing != null) return existing;
        synchronized (DEVICES) {
            existing = DEVICES.get(key);
            if (existing != null) return existing;
            Object created = construct(profile, snapshot);
            if (created != null) DEVICES.put(key, created);
            return created;
        }
    }

    /** Adopts an existing host-created AudioDevice only when this MAC has no cached instance yet. */
    static Object remember(DeviceSnapshot snapshot, Object device) {
        if (snapshot == null || device == null) return device;
        String key = snapshot.id().address();
        Object existing = DEVICES.putIfAbsent(key, device);
        return existing != null ? existing : device;
    }

    private static Object construct(MeizuHostProfile profile, DeviceSnapshot snapshot) {
        ClassLoader loader = cacheLoader;
        if (loader == null) {
            Log.w(TAG, "host hooks: 设备缓存没有 ClassLoader");
            return null;
        }
        try {
            DeviceIdentity identity = snapshot.identity();
            String address = snapshot.id().address();
            String name = identity.displayName();
            String modelId = identity.adapterId();
            if (modelId == null || modelId.isEmpty()) modelId = "flymeears";

            Class<?> deviceClass = Class.forName(
                    profile.require(HostSymbol.DEVICE_CLASS), true, loader);
            Constructor<?> target = null;
            for (Constructor<?> candidate : deviceClass.getConstructors()) {
                Class<?>[] types = candidate.getParameterTypes();
                if (types.length == 11 && types[0] == String.class && types[4] == int.class
                        && types[5].isEnum() && types[6] == boolean.class) {
                    target = candidate;
                    break;
                }
            }
            if (target == null) {
                Log.w(TAG, "host hooks: 未找到 AudioDevice 11 参构造器");
                return null;
            }
            Object transport = HostReflect.enumConstant(target.getParameterTypes()[5], "BREDR");
            return target.newInstance(address, modelId, address, name, 0, transport, true,
                    null, null, null, null);
        } catch (Throwable error) {
            Log.w(TAG, "host hooks: 构造 AudioDevice 失败 " + snapshot.id().address(), error);
            return null;
        }
    }
}
