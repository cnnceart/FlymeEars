package io.github.cnnceart.flymeears.host;

import java.io.File;

/**
 * Static platform codec support. LDAC needs the vendor encoder libraries on the device; when they
 * are absent the phone cannot negotiate LDAC, so offering it in the UI would be a fake capability.
 */
public final class PlatformCodecs {
    private static final String[] LDAC_LIBS = {"libldac.so", "libldac_abr.so"};
    private static final String[] LIB_DIRS = {
            "/system/lib64", "/system/lib", "/vendor/lib64", "/vendor/lib", "/product/lib64"};
    private static volatile Boolean ldac;

    private PlatformCodecs() { }

    public static boolean supportsLdac() {
        Boolean cached = ldac;
        if (cached != null) return cached;
        boolean found = false;
        for (String dir : LIB_DIRS) {
            for (String lib : LDAC_LIBS) {
                if (new File(dir, lib).exists()) {
                    found = true;
                    break;
                }
            }
            if (found) break;
        }
        ldac = found;
        return found;
    }
}