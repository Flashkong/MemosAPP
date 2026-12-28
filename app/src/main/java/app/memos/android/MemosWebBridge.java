package app.memos.android;

import android.webkit.JavascriptInterface;

/** Narrow JavaScript bridge exposed only to the configured Memos page. */
public final class MemosWebBridge {
    public interface ThemeListener {
        void onThemeChanged(String color, String appearance);

        default void onThemeSnapshot(String payload) {
        }
    }

    public interface SystemDarkProvider {
        boolean isSystemDark();
    }

    public interface LocationRequestListener {
        void onLocationRequested(String requestId);
    }

    public interface LoadErrorListener {
        void onBackendUnavailable();
    }

    public interface OverlayListener {
        void onPageOverlayChanged(boolean visible);
    }

    private final ThemeListener themeListener;
    private final SystemDarkProvider systemDarkProvider;
    private final LocationRequestListener locationListener;
    private final LoadErrorListener loadErrorListener;
    private final OverlayListener overlayListener;

    public MemosWebBridge(ThemeListener themeListener, SystemDarkProvider systemDarkProvider,
            LocationRequestListener locationListener,
            LoadErrorListener loadErrorListener, OverlayListener overlayListener) {
        this.themeListener = themeListener;
        this.systemDarkProvider = systemDarkProvider;
        this.locationListener = locationListener;
        this.loadErrorListener = loadErrorListener;
        this.overlayListener = overlayListener;
    }

    @JavascriptInterface
    public void onThemeChanged(String color, String appearance) {
        if (color == null) {
            return;
        }
        themeListener.onThemeChanged(color, appearance == null ? "" : appearance);
    }

    @JavascriptInterface
    public void onThemeSnapshot(String payload) {
        if (payload == null || payload.isEmpty() || payload.length() > 8192) {
            return;
        }
        themeListener.onThemeSnapshot(payload);
    }

    @JavascriptInterface
    public boolean isSystemDark() {
        return systemDarkProvider != null && systemDarkProvider.isSystemDark();
    }

    @JavascriptInterface
    public void requestLocation(String requestId) {
        if (requestId == null || requestId.length() == 0 || requestId.length() > 64) {
            return;
        }
        boolean valid = true;
        for (int i = 0; i < requestId.length(); i++) {
            char c = requestId.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9') || c == '_' || c == '-';
            if (!ok) {
                valid = false;
                break;
            }
        }
        if (!valid) {
            return;
        }
        locationListener.onLocationRequested(requestId);
    }

    /**
     * Called by the loopback proxy's styled 502 page. Some WebView builds do not deliver
     * onReceivedHttpError for main-frame responses that render a body, so the error page itself
     * notifies the native layer to raise the in-app retry / change-address overlay.
     */
    @JavascriptInterface
    public void onBackendUnavailable() {
        loadErrorListener.onBackendUnavailable();
    }

    @JavascriptInterface
    public void onPageOverlayChanged(boolean visible) {
        overlayListener.onPageOverlayChanged(visible);
    }
}