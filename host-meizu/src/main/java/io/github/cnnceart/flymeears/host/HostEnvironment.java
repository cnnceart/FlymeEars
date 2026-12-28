package io.github.cnnceart.flymeears.host;

import android.content.Context;
import android.content.pm.PackageInfo;

/** Resolves the host profile from the running package, never from a hardcoded fallback. */
public final class HostEnvironment {
    private HostEnvironment() { }

    public static MeizuHostProfile profile(Context hostContext) {
        String packageName = hostContext.getPackageName();
        String versionName = "";
        try {
            PackageInfo info = hostContext.getPackageManager()
                    .getPackageInfo(packageName, 0);
            if (info.versionName != null) versionName = info.versionName;
        } catch (Throwable ignored) {
            // Unknown version resolves to an unsupported profile below.
        }
        return MeizuHostProfile.resolve(packageName, versionName);
    }
}
