package io.github.cnnceart.flymeears.host.hooks;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import io.github.cnnceart.flymeears.host.HostEnvironment;
import io.github.cnnceart.flymeears.host.MeizuHostProfile;
import io.github.cnnceart.flymeears.host.MeizuHostSession;
import io.github.libxposed.api.XposedModule;

/** Host-process entry point for the Meizu data-layer hooks. */
public final class MeizuHostEntry {
    private static final String TAG = "FlymeEars";
    private static volatile MeizuHostSession SESSION;

    private MeizuHostEntry() { }

    /**
     * Resolves the exact host profile first. Unsupported hosts are left untouched and no
     * broker service is bound. For the verified host, starts the session and installs
     * the SDK/data-layer hooks only.
     */
    public static MeizuHostSession start(XposedModule module, ClassLoader loader,
                                         Context hostContext) {
        if (module == null || hostContext == null) {
            Log.w(TAG, "host: 缺少 module 或宿主 context，跳过");
            return null;
        }
        MeizuHostProfile profile;
        try {
            profile = HostEnvironment.profile(hostContext);
        } catch (Throwable error) {
            Log.w(TAG, "host: 解析宿主版本失败，跳过", error);
            return null;
        }
        if (!profile.supported()) {
            Log.i(TAG, "host: 不支持的宿主 " + profile.packageName() + "@" + profile.versionName()
                    + "，不安装 Hook、不绑定服务");
            return null;
        }
        ClassLoader hostLoader = loader != null ? loader : hostContext.getClassLoader();
        MeizuHostSession session;
        try {
            session = MeizuHostSession.start(hostContext);
        } catch (Throwable error) {
            Log.e(TAG, "host: 启动 Broker 会话失败", error);
            return null;
        }
        if (!session.enabled()) {
            Log.w(TAG, "host: Broker 会话未启用 profile=" + profile.profileId());
        }
        SESSION = session;
        if (hostLoader != null) {
            try {
                MeizuSdkHooks.install(module, hostLoader, session);
            } catch (Throwable error) {
                Log.e(TAG, "host: SDK Hook 安装异常", error);
            }
            try {
                MeizuPageHooks.install(module, hostLoader, session);
            } catch (Throwable error) {
                Log.e(TAG, "host: 页面/扫描 Hook 安装异常", error);
            }
            try {
                MeizuDeviceCenterHooks.install(module, hostLoader, session);
            } catch (Throwable error) {
                Log.e(TAG, "host: 设备中心 Hook 安装异常", error);
            }
            try {
                MeizuVisualHooks.install(module, hostLoader, session);
            } catch (Throwable error) {
                Log.e(TAG, "host: 视觉投影 Hook 安装异常", error);
            }
            try {
                MeizuEqHooks.install(module, hostLoader, session);
            } catch (Throwable error) {
                Log.e(TAG, "host: EQ Hook 安装异常", error);
            }
        } else {
            Log.w(TAG, "host: 宿主 ClassLoader 为空，跳过 SDK Hook 安装");
        }
        scheduleVisibilityCheck(hostContext, session);
        Log.i(TAG, "host: 已启动宿主会话 " + profile.profileId());
        return session;
    }

    /**
     * The host can only resolve the module provider when it can see the module package. A plain
     * install leaves the host blind, and the failure used to be silent; say so instead.
     */
    private static void scheduleVisibilityCheck(Context context, MeizuHostSession session) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                if (session.connected()) return;
                Log.e(TAG, "host: 无法连接模块 Broker，请用 adb install -r -g --force-queryable 重装 FlymeEars");
                android.widget.Toast.makeText(context,
                        "FlymeEars 未正确安装，请用 adb install -r -g --force-queryable 重装",
                        android.widget.Toast.LENGTH_LONG).show();
            } catch (Throwable ignored) { }
        }, 8_000L);
    }

    /** Returns the active v2 session in this host process, or null on the legacy path. */
    public static MeizuHostSession currentSession() {
        return SESSION;
    }
}
