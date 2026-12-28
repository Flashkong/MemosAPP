package app.memos.android;

import android.content.Context;
import android.content.SharedPreferences;

/** Persists the last Memos theme palette for native sheets and the update page. */
final class ThemeStore {
    private static final String PREFS_NAME = "memos_theme";
    private static final String KEY_SNAPSHOT = "snapshot_json";

    private ThemeStore() {
    }

    static void save(Context context, ThemePalette palette) {
        if (context == null || palette == null) {
            return;
        }
        prefs(context).edit().putString(KEY_SNAPSHOT, ThemePalette.toJson(palette)).apply();
    }

    static ThemePalette load(Context context) {
        if (context == null) {
            return null;
        }
        String json = prefs(context).getString(KEY_SNAPSHOT, null);
        if (json == null || json.trim().isEmpty()) {
            return null;
        }
        return ThemePalette.fromSnapshot(json);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}