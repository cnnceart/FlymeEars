package io.github.cnnceart.flymeears.broker;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import io.github.cnnceart.flymeears.ipc.BrokerContract;

/**
 * Grants read URI access to the allowlisted hosts. Android's package-visibility rules make a
 * provider automatically visible to a caller that holds a granted URI permission, so ordinary
 * installs no longer need the adb-only force-queryable flag.
 */
final class BrokerVisibility {
    private static final String TAG = "FlymeEars";

    private BrokerVisibility() { }

    static void grantToHosts(Context context) {
        Context app = context.getApplicationContext();
        String modulePackage = app.getPackageName();
        Uri[] uris = BrokerContract.visibilityUris(modulePackage);
        Log.i(TAG, "broker visibility: granting " + uris.length + " URIs to "
                + BrokerContract.ALLOWED_HOST_PACKAGES);
        for (String host : BrokerContract.ALLOWED_HOST_PACKAGES) {
            for (Uri uri : uris) {
                try {
                    app.grantUriPermission(host, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Throwable error) {
                    Log.w(TAG, "broker visibility: 无法授予 " + host + " " + uri, error);
                }
            }
        }
    }
}
