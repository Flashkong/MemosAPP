package app.memos.android;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Persists only the normalized server URL and a one-time hint flag.
 * Memos usernames, passwords and tokens are intentionally never stored here.
 */
public final class ServerStore {
    private static final String PREFS_NAME = "memos_settings";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String KEY_HINT_SHOWN = "change_server_hint_shown";
    private static final String KEY_PROXY_PORT = "proxy_port";

    private ServerStore() {
    }

    public static String getUrl(Context context) {
        String stored = prefs(context).getString(KEY_SERVER_URL, null);
        if (stored == null || stored.trim().isEmpty()) {
            return null;
        }
        try {
            return UrlNormalizer.normalize(stored);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static void saveUrl(Context context, String normalizedUrl) {
        prefs(context).edit().putString(KEY_SERVER_URL, normalizedUrl).apply();
    }

    public static boolean hasShownHint(Context context) {
        return prefs(context).getBoolean(KEY_HINT_SHOWN, false);
    }

    public static void markHintShown(Context context) {
        prefs(context).edit().putBoolean(KEY_HINT_SHOWN, true).apply();
    }

    /**
     * Remembers the loopback proxy port so the WebView origin stays stable across app restarts
     * and the manually entered Memos login survives instead of being tied to a random port.
     */
    public static int getProxyPort(Context context) {
        return prefs(context).getInt(KEY_PROXY_PORT, 0);
    }

    public static void saveProxyPort(Context context, int port) {
        prefs(context).edit().putInt(KEY_PROXY_PORT, port).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }
}