package app.memos.android;

import android.content.Context;
import android.content.SharedPreferences;

final class UpdateStore {
    private static final String PREFS = "memos_updates";
    private static final String KEY_RELEASE = "release_json";
    private static final String KEY_LAST_CHECK = "last_check_at";

    private UpdateStore() {
    }

    static void saveRelease(Context context, UpdateRelease release) {
        if (context == null || release == null) {
            return;
        }
        prefs(context).edit().putString(KEY_RELEASE, release.toJson()).apply();
    }

    static UpdateRelease loadRelease(Context context) {
        if (context == null) {
            return null;
        }
        return UpdateRelease.fromJson(prefs(context).getString(KEY_RELEASE, ""));
    }

    static void saveLastCheckAt(Context context, long timestamp) {
        if (context == null) {
            return;
        }
        prefs(context).edit().putLong(KEY_LAST_CHECK, timestamp).apply();
    }

    static long getLastCheckAt(Context context) {
        if (context == null) {
            return 0L;
        }
        return prefs(context).getLong(KEY_LAST_CHECK, 0L);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}