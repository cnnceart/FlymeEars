package io.github.cnnceart.flymeears.ipc;

import android.net.Uri;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Single source of truth for the broker's authority, paths and allowed caller packages. */
public final class BrokerContract {
    public static final String AUTHORITY_SUFFIX = ".broker";
    public static final String EVENTS_PATH = "events";
    public static final String AUDIO_ACTIONS_PATH = "audio-actions";
    public static final List<String> ALLOWED_HOST_PACKAGES = Collections.unmodifiableList(
            Arrays.asList("com.android.systemui", "com.meizu.earphone",
                    "com.meizu.connectivitysettings"));

    private BrokerContract() { }

    public static String authority(String packageName) {
        return packageName + AUTHORITY_SUFFIX;
    }

    public static Uri baseUri(String packageName) {
        return Uri.parse("content://" + authority(packageName));
    }

    public static Uri eventsUri(String packageName) {
        return Uri.parse("content://" + authority(packageName) + "/" + EVENTS_PATH);
    }

    public static Uri audioActionsUri(String packageName) {
        return Uri.parse("content://" + authority(packageName) + "/" + AUDIO_ACTIONS_PATH);
    }

    public static Uri[] visibilityUris(String packageName) {
        return new Uri[]{baseUri(packageName), eventsUri(packageName), audioActionsUri(packageName)};
    }

    public static boolean isAllowedHost(String packageName) {
        return packageName != null && ALLOWED_HOST_PACKAGES.contains(packageName);
    }
}
