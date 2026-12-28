package io.github.cnnceart.flymeears.runtime;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import io.github.cnnceart.flymeears.core.Capability;
import io.github.cnnceart.flymeears.core.DeviceId;
import java.util.EnumSet;
import java.util.Set;

/** SQLite v1, keyed by MAC. It stores only user-owned settings, never connection truth. */
public final class AndroidStateStore implements StateStore {
    private final Helper helper;

    public AndroidStateStore(Context context) {
        this.helper = new Helper(context.getApplicationContext());
    }

    @Override
    public DeviceSettings loadSettings(DeviceId deviceId) {
        try (Cursor cursor = helper.getReadableDatabase().query("device_settings",
                new String[]{"local_alias", "experimental"},
                "device_id = ?", new String[]{deviceId.address()}, null, null, null)) {
            if (!cursor.moveToFirst()) return DeviceSettings.empty();
            String alias = cursor.isNull(0) ? null : cursor.getString(0);
            String encoded = cursor.isNull(1) ? "" : cursor.getString(1);
            Set<Capability> optIn = EnumSet.noneOf(Capability.class);
            if (!encoded.isEmpty()) {
                for (String token : encoded.split(",")) {
                    try { optIn.add(Capability.valueOf(token)); } catch (IllegalArgumentException ignored) { }
                }
            }
            return new DeviceSettings(alias, optIn);
        } catch (Throwable error) {
            return DeviceSettings.empty();
        }
    }

    @Override
    public void saveSettings(DeviceId deviceId, DeviceSettings settings) {
        StringBuilder encoded = new StringBuilder();
        for (Capability capability : settings.experimentalOptIn()) {
            if (encoded.length() > 0) encoded.append(',');
            encoded.append(capability.name());
        }
        ContentValues values = new ContentValues();
        values.put("device_id", deviceId.address());
        values.put("local_alias", settings.localAlias());
        values.put("experimental", encoded.toString());
        helper.getWritableDatabase().insertWithOnConflict("device_settings", null,
                values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    private static final class Helper extends SQLiteOpenHelper {
        Helper(Context context) { super(context, "flymeears_broker.db", null, 1); }
        @Override public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE device_settings ("
                    + "device_id TEXT PRIMARY KEY, local_alias TEXT, experimental TEXT NOT NULL)");
        }
        @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) { }
    }
}
