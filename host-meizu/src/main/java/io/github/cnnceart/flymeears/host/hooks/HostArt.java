package io.github.cnnceart.flymeears.host.hooks;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Log;
import io.github.cnnceart.flymeears.host.MeizuBrokerBridge;
import java.io.InputStream;
import java.util.concurrent.ConcurrentHashMap;

/** Loads adapter artwork from the module ArtProvider and caches decoded bitmaps in the host process. */
final class HostArt {
    private static final String TAG = "FlymeEars";
    private static final String AUTHORITY = MeizuBrokerBridge.MODULE_PACKAGE + ".art";
    private static final ConcurrentHashMap<String, Bitmap> CACHE = new ConcurrentHashMap<>();

    private HostArt() { }

    static Bitmap load(Context context, String name) {
        if (context == null || name == null) return null;
        Bitmap cached = CACHE.get(name);
        if (cached != null && !cached.isRecycled()) return cached;
        Uri uri = Uri.parse("content://" + AUTHORITY + "/" + name);
        try (InputStream in = context.getApplicationContext().getContentResolver().openInputStream(uri)) {
            if (in == null) {
                Log.w(TAG, "host art: 无法打开素材 " + name);
                return null;
            }
            Bitmap decoded = BitmapFactory.decodeStream(in);
            if (decoded != null) CACHE.put(name, decoded);
            return decoded;
        } catch (Throwable error) {
            Log.w(TAG, "host art: 解码素材失败 " + name, error);
            return null;
        }
    }
}
