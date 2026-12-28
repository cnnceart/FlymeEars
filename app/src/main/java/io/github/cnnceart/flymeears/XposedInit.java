package io.github.cnnceart.flymeears;

import android.app.Application;
import android.util.Log;
import java.lang.reflect.Method;
import io.github.cnnceart.flymeears.host.hooks.MeizuHostEntry;
import io.github.cnnceart.flymeears.systemui.BrokerSystemUiSession;
import io.github.cnnceart.flymeears.systemui.SystemUiCardHooks;
import io.github.libxposed.api.XposedModule;

/**
 * LSPosed entry. Single architecture path: the module process Broker owns every transport and
 * canonical device state. SystemUI and earphone host processes only project Broker snapshots
 * into native Meizu UI and submit canonical commands back over the ContentProvider IPC.
 */
public final class XposedInit extends XposedModule {

    private static final String TAG = "FlymeEars";
    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";
    private static final String EARPHONE_PACKAGE = "com.meizu.earphone";

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        Log.i(TAG, "FlymeEars 模块已加载（Broker 架构） pid=" + android.os.Process.myPid());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        String packageName = param.getPackageName();
        ClassLoader loader = param.getClassLoader();
        Log.i(TAG, "package ready: " + packageName + " pid=" + android.os.Process.myPid());
        if (SYSTEMUI_PACKAGE.equals(packageName)) {
            installStep("systemui-entry", () -> installSystemUiEntry(loader));
        } else if (EARPHONE_PACKAGE.equals(packageName)) {
            installStep("meizu-host-entry", () -> installEarphoneHostEntry(loader));
        }
    }

    private void installSystemUiEntry(ClassLoader loader) {
        try {
            Class<?> app = Class.forName(
                    "com.android.systemui.SystemUIApplication", false, loader);
            Method onCreate = app.getDeclaredMethod("onCreate");
            hook(onCreate).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    if (chain.getThisObject() instanceof Application) {
                        Application application = (Application) chain.getThisObject();
                        String process = application.getProcessName();
                        if (process == null || !process.contains(":")) {
                            BrokerSystemUiSession.start(application);
                            SystemUiCardHooks.install(this, loader);
                        }
                    }
                } catch (Throwable error) {
                    Log.e(TAG, "SystemUI Broker 入口启动失败", error);
                }
                return result;
            });
        } catch (Throwable error) {
            Log.e(TAG, "SystemUI 入口安装失败", error);
            throw new IllegalStateException(error);
        }
    }

    private void installEarphoneHostEntry(ClassLoader loader) {
        try {
            Class<?> app = Class.forName("android.app.Application", false, loader);
            Method onCreate = app.getDeclaredMethod("onCreate");
            hook(onCreate).intercept(chain -> {
                Object result = chain.proceed();
                try {
                    if (chain.getThisObject() instanceof Application) {
                        MeizuHostEntry.start(this, loader, (Application) chain.getThisObject());
                    }
                } catch (Throwable error) {
                    Log.e(TAG, "魅族耳机宿主入口启动失败", error);
                }
                return result;
            });
        } catch (Throwable error) {
            Log.e(TAG, "魅族耳机宿主入口安装失败", error);
            throw new IllegalStateException(error);
        }
    }

    private void installStep(String what, Runnable action) {
        try {
            action.run();
            Log.i(TAG, "install step ok: " + what);
        } catch (Throwable error) {
            Log.e(TAG, "install step failed: " + what, error);
        }
    }
}
