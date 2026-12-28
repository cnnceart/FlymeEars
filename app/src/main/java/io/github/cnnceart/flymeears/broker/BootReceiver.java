package io.github.cnnceart.flymeears.broker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Starts the broker process at boot so hosts can resolve the provider without a manual launch. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        try {
            BrokerProcess.get(context);
        } catch (Throwable error) {
            Log.w("FlymeEars", "boot: 启动 Broker 失败", error);
        }
    }
}