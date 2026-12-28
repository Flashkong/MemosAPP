package app.memos.android;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.provider.Settings;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.webkit.ScriptHandler;
import androidx.webkit.WebSettingsCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final String TAG = "MemosApp";
    private static final String ACTION_CHANGE_SERVER = "app.memos.android.action.CHANGE_SERVER";
    private static final String JS_REPORT_THEME =
            "window.__memosNativeThemeReport && window.__memosNativeThemeReport();";

    private static final int COLOR_SETUP = 0xFFF7F6F1;
    private static final int COLOR_CANVAS_LIGHT = 0xFFFAFAFA;

    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_LOCATION_PERMISSION = 1002;
    private static final int REQ_AUDIO_PERMISSION = 1003;
    private static final int REQ_STORAGE_PERMISSION = 1004;
    private static final int TOP_BAR_LONG_PRESS_DP = 64;
    private static final int EDGE_SWIPE_START_DP = 32;
    private static final int EDGE_SWIPE_DISTANCE_DP = 28;
    private static final int EDGE_SWIPE_TOP_AREA_DP = 200;
    private static final int GESTURE_EXCLUSION_WIDTH_DP = 32;
    private static final long EDGE_SWIPE_RECENT_MS = 700L;
    private static final int GEAR_ICON_LIGHT_SURFACE = 0xFF3C4740;
    private static final int GEAR_ICON_DARK_SURFACE = 0xFFE8EAE8;
    private static final String FUSED_PROVIDER = "fused";
    private static final String JS_OPEN_MOBILE_SIDEBAR =
            "(function(){try{var el=document.querySelector('[data-mobile-navigation-trigger]');"
                    + "if(el){el.click();return true;}return false;}catch(e){return false;}})();";

    private FrameLayout root;
    private WebView webView;
    private ImageButton settingsButton;
    private ScrollView setupScroll;
    private EditText setupUrlInput;
    private TextView setupConnectButton;
    private TextView setupError;
    private ProgressBar setupProgress;
    private View errorOverlay;
    private TextView errorDetail;

    private ExecutorService executor;
    private Handler mainHandler;
    private String themeScript = "";
    private ScriptHandler themeScriptHandler;

    private String currentBaseUrl;
    private String browserBaseUrl;
    private LocalMemosProxy proxy;
    private int currentSurfaceColor = COLOR_SETUP;
    private ThemePalette currentPalette;
    private volatile boolean systemDark;
    private boolean setupMode = true;
    private boolean connectInFlight = false;
    private boolean hintPendingOnLoad = false;

    private ValueCallback<Uri[]> pendingFileCallback;
    private final List<PendingGeolocation> pendingGeolocations = new ArrayList<>();
    private boolean geoPermissionRequestInFlight = false;
    private PermissionRequest pendingAudioRequest;

    private LocationManager locationManager;
    private final List<PendingJsLocation> pendingJsLocations = new ArrayList<>();
    private final Map<String, ActiveJsLocationRequest> activeJsLocationRequests = new HashMap<>();

    private String pendingDownloadUrl;
    private String pendingDownloadUserAgent;
    private String pendingDownloadContentDisposition;
    private String pendingDownloadMimeType;

    private Dialog settingsDialog;
    private Dialog clearDataDialog;
    private View settingsSheetView;
    private View confirmSheetView;
    private TextView updateButtonView;
    private View updateDotView;

    private int topInsetPx;
    private float topBarTouchDownX;
    private float topBarTouchDownY;
    private boolean topBarLongPressPending;
    private boolean topBarLongPressFired;
    private Runnable topBarLongPressRunnable;
    private boolean edgeSwipeCandidate;
    private boolean edgeSwipeConsumed;
    private boolean pageOverlayVisible;
    private float edgeSwipeStartX;
    private float edgeSwipeStartY;
    private long leftEdgeTouchDownAt;
    private long sidebarOpenedFromEdgeAt;
    private final Rect gestureExclusionRect = new Rect();

    private static final class PendingGeolocation {
        final String origin;
        final GeolocationPermissions.Callback callback;

        PendingGeolocation(String origin, GeolocationPermissions.Callback callback) {
            this.origin = origin;
            this.callback = callback;
        }
    }

    private static final class PendingJsLocation {
        final String requestId;

        PendingJsLocation(String requestId) {
            this.requestId = requestId;
        }
    }

    private final class ActiveJsLocationRequest {
        final String requestId;
        LocationListener listener;
        Runnable timeout;
        boolean done;

        ActiveJsLocationRequest(String requestId) {
            this.requestId = requestId;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureEdgeToEdgeWindow();

        setContentView(R.layout.activity_main);
        root = findViewById(R.id.root);
        webView = findViewById(R.id.web_view);
        settingsButton = findViewById(R.id.settings_button);
        setupScroll = findViewById(R.id.setup_scroll);
        setupUrlInput = findViewById(R.id.setup_url_input);
        setupConnectButton = findViewById(R.id.setup_connect_button);
        setupError = findViewById(R.id.setup_error);
        setupProgress = findViewById(R.id.setup_progress);
        errorOverlay = findViewById(R.id.error_overlay);
        errorDetail = findViewById(R.id.error_detail);

        executor = Executors.newSingleThreadExecutor();
        mainHandler = new Handler(Looper.getMainLooper());
        systemDark = isSystemDarkMode();
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        themeScript = readAsset("theme-bridge.js") + "\n;\n"
                + readAsset("geolocation-bridge.js") + "\n;\n" + readAsset("overlay-bridge.js") + "\n;\n"
                + readAsset("video-preload-guard.js");

        setupInsets();
        root.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> updateSystemGestureExclusion());
        bindViews();
        setupWebView();
        applySurfaceColor(COLOR_SETUP, false);

        String savedUrl = ServerStore.getUrl(this);
        if (savedUrl != null) {
            showWebMode(savedUrl, true);
        } else {
            showSetup();
        }
        handleChangeServerIntent(getIntent());
        UpdateManager updateManager = UpdateManager.get(this);
        updateManager.cleanupIfInstalled(this);
        updateManager.checkForUpdates(true, (release, hasUpdate, error) -> refreshUpdateButtonState());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleChangeServerIntent(intent);
    }

    private void handleChangeServerIntent(Intent intent) {
        if (intent != null && ACTION_CHANGE_SERVER.equals(intent.getAction()) && currentBaseUrl != null) {
            showSettingsDialog();
        }
    }

    private void configureEdgeToEdgeWindow() {
        Window window = getWindow();
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        if (Build.VERSION.SDK_INT >= 28) {
            window.setNavigationBarDividerColor(Color.TRANSPARENT);
        }
    }

    private void setupInsets() {
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            int top;
            int bottom;
            int left;
            int right;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                top = bars.top;
                left = bars.left;
                right = bars.right;
                bottom = Math.max(bars.bottom, ime.bottom);
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            topInsetPx = top;
            view.setPadding(left, top, right, bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    private void bindViews() {
        setupConnectButton.setOnClickListener(view -> attemptConnectFromSetup());
        setupUrlInput.setOnFocusChangeListener((view, hasFocus) -> {
            if (hasFocus) {
                revealSetupButton();
            }
        });
        setupUrlInput.setOnEditorActionListener((view, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || enter) {
                attemptConnectFromSetup();
                return true;
            }
            return false;
        });

        findViewById(R.id.error_retry_button).setOnClickListener(view -> {
            hideErrorOverlay();
            if (webView != null && currentBaseUrl != null) {
                webView.reload();
            }
        });
        findViewById(R.id.error_change_button).setOnClickListener(view -> showSettingsDialog());
        settingsButton.setOnClickListener(view -> showSettingsDialog());
    }

    private void updateSystemGestureExclusion() {
        if (Build.VERSION.SDK_INT < 29 || root == null) {
            return;
        }
        if (setupMode || root.getWidth() <= 0 || root.getHeight() <= 0) {
            root.setSystemGestureExclusionRects(Collections.emptyList());
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        int width = Math.min(root.getWidth(), Math.round(GESTURE_EXCLUSION_WIDTH_DP * density));
        int height = edgeSwipeTopLimitPx();
        gestureExclusionRect.set(0, 0, width, height);
        root.setSystemGestureExclusionRects(Collections.singletonList(new Rect(gestureExclusionRect)));
    }

    private int edgeSwipeTopLimitPx() {
        float density = getResources().getDisplayMetrics().density;
        int topAreaHeight = Math.round(EDGE_SWIPE_TOP_AREA_DP * density);
        if (root == null || root.getHeight() <= 0) {
            return topInsetPx + topAreaHeight;
        }
        return Math.min(root.getHeight(), topAreaHeight);
    }

    private boolean isEdgeSwipeStart(float x, float y) {
        float density = getResources().getDisplayMetrics().density;
        return x >= root.getPaddingLeft()
                && x <= root.getPaddingLeft() + EDGE_SWIPE_START_DP * density
                && y >= topInsetPx
                && y <= edgeSwipeTopLimitPx();
    }

    private void setupWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setGeolocationEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setSupportMultipleWindows(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        webView.setSaveEnabled(false);
        if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
            WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false);
        }

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, false);

        WebView.setWebContentsDebuggingEnabled(
                (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0);

        MemosWebBridge.ThemeListener themeListener = new MemosWebBridge.ThemeListener() {
            @Override
            public void onThemeChanged(String color, String appearance) {
                onThemeReportedFromJs(color, appearance);
            }

            @Override
            public void onThemeSnapshot(String payload) {
                onThemeSnapshotFromJs(payload);
            }
        };
        webView.addJavascriptInterface(new MemosWebBridge(themeListener, () -> systemDark,
                this::onJsLocationRequested, this::onBackendUnavailableFromJs,
                this::onPageOverlayReportedFromJs), "MemosAndroid");
        webView.setWebViewClient(new MemosWebViewClient());
        webView.setWebChromeClient(new MemosWebChromeClient());
        webView.setDownloadListener(this::onDownloadStart);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setBackgroundColor(COLOR_CANVAS_LIGHT);

        if (!themeScript.isEmpty() && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            themeScriptHandler = WebViewCompat.addDocumentStartJavaScript(
                    webView, themeScript, Collections.singleton("*"));
        }
    }

    private String readAsset(String name) {
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(getAssets().open(name), StandardCharsets.UTF_8))) {
            char[] buffer = new char[4096];
            int read;
            while ((read = reader.read(buffer)) != -1) {
                builder.append(buffer, 0, read);
            }
        } catch (IOException e) {
            Log.w(TAG, "Unable to read asset " + name, e);
        }
        return builder.toString();
    }

    private void onJsLocationRequested(String requestId) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || webView == null) {
                return;
            }
            if (!hasLocationPermission()) {
                pendingJsLocations.add(new PendingJsLocation(requestId));
                if (!geoPermissionRequestInFlight) {
                    geoPermissionRequestInFlight = true;
                    requestPermissions(new String[]{
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                    }, REQ_LOCATION_PERMISSION);
                }
                return;
            }
            startJsLocationRequest(requestId);
        });
    }

    private void startJsLocationRequest(String requestId) {
        if (activeJsLocationRequests.containsKey(requestId)) {
            return;
        }
        Location recent = bestRecentLastKnownLocation();
        if (recent != null) {
            deliverJsLocationSuccess(requestId, recent);
            return;
        }
        if (locationManager == null || !isDeviceLocationEnabled()) {
            deliverJsLocationError(requestId, 2, "Location services are disabled");
            return;
        }
        final ActiveJsLocationRequest state = new ActiveJsLocationRequest(requestId);
        state.listener = new LocationListener() {
            @Override
            public void onLocationChanged(Location location) {
                if (location != null) {
                    finishJsLocationSuccess(state, location);
                }
            }

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {
            }

            @Override
            public void onProviderEnabled(String provider) {
            }

            @Override
            public void onProviderDisabled(String provider) {
            }
        };
        state.timeout = () -> {
            if (state.done) {
                return;
            }
            state.done = true;
            removeJsLocationUpdates(state);
            activeJsLocationRequests.remove(requestId);
            deliverJsLocationError(requestId, 3, "Timeout expired");
        };
        activeJsLocationRequests.put(requestId, state);

        int registered = 0;
        String[] providers = new String[]{
                FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER
        };
        for (String provider : providers) {
            try {
                if (FUSED_PROVIDER.equals(provider) || locationManager.isProviderEnabled(provider)) {
                    locationManager.requestLocationUpdates(provider, 0L, 0f, state.listener, Looper.getMainLooper());
                    registered++;
                }
            } catch (SecurityException | IllegalArgumentException e) {
                Log.w(TAG, "Location updates unavailable for " + provider, e);
            }
        }
        if (registered == 0) {
            state.done = true;
            activeJsLocationRequests.remove(requestId);
            deliverJsLocationError(requestId, 2, "Position unavailable");
            return;
        }
        mainHandler.postDelayed(state.timeout, 9000L);
        Location quick = bestRecentLastKnownLocation();
        if (quick != null) {
            finishJsLocationSuccess(state, quick);
        }
    }

    private void finishJsLocationSuccess(ActiveJsLocationRequest state, Location location) {
        if (state.done) {
            return;
        }
        state.done = true;
        removeJsLocationUpdates(state);
        activeJsLocationRequests.remove(state.requestId);
        deliverJsLocationSuccess(state.requestId, location);
    }

    private void removeJsLocationUpdates(ActiveJsLocationRequest state) {
        if (state.timeout != null) {
            mainHandler.removeCallbacks(state.timeout);
        }
        if (locationManager != null && state.listener != null) {
            try {
                locationManager.removeUpdates(state.listener);
            } catch (RuntimeException e) {
                Log.w(TAG, "Unable to remove location updates", e);
            }
        }
    }

    private Location bestRecentLastKnownLocation() {
        if (locationManager == null || !hasLocationPermission()) {
            return null;
        }
        long now = System.currentTimeMillis();
        long maxAgeMs = 10 * 60 * 1000L;
        Location best = null;
        String[] providers = new String[]{
                FUSED_PROVIDER, LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER
        };
        for (String provider : providers) {
            try {
                Location location = locationManager.getLastKnownLocation(provider);
                if (location == null) {
                    continue;
                }
                long age = now - location.getTime();
                if (age < -60_000L || age > maxAgeMs) {
                    continue;
                }
                if (best == null || location.getTime() > best.getTime()) {
                    best = location;
                }
            } catch (SecurityException | IllegalArgumentException e) {
                Log.w(TAG, "Last known location unavailable for " + provider, e);
            }
        }
        return best;
    }

    private boolean isDeviceLocationEnabled() {
        if (locationManager == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            return locationManager.isLocationEnabled();
        }
        try {
            return Settings.Secure.getInt(getContentResolver(), Settings.Secure.LOCATION_MODE) != 0;
        } catch (Settings.SettingNotFoundException e) {
            return locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    || locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        }
    }

    private void deliverJsLocationSuccess(String requestId, Location location) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("ok", true);
            payload.put("latitude", location.getLatitude());
            payload.put("longitude", location.getLongitude());
            payload.put("accuracy", location.hasAccuracy() ? (double) location.getAccuracy() : 0d);
            payload.put("altitude", location.hasAltitude() ? location.getAltitude() : JSONObject.NULL);
            payload.put("timestamp", location.getTime());
        } catch (JSONException e) {
            Log.w(TAG, "Unable to encode location", e);
            deliverJsLocationError(requestId, 2, "Position unavailable");
            return;
        }
        evaluateJsLocationCallback(requestId, payload);
    }

    private void deliverJsLocationError(String requestId, int code, String message) {
        JSONObject payload = new JSONObject();
        try {
            payload.put("ok", false);
            payload.put("code", code);
            payload.put("message", message == null ? "Position unavailable" : message);
        } catch (JSONException e) {
            return;
        }
        evaluateJsLocationCallback(requestId, payload);
    }

    private void evaluateJsLocationCallback(String requestId, JSONObject payload) {
        if (webView == null) {
            return;
        }
        String script = "window.__memosNativeLocation && window.__memosNativeLocation("
                + JSONObject.quote(requestId) + "," + payload.toString() + ");";
        webView.evaluateJavascript(script, null);
    }

    private void applySurfaceColor(int color, boolean updateIcons) {
        currentSurfaceColor = color;
        root.setBackgroundColor(color);
        if (webView != null) {
            webView.setBackgroundColor(color);
        }
        if (settingsButton != null) {
            settingsButton.setColorFilter(ThemeColor.prefersLightIcons(color)
                    ? GEAR_ICON_DARK_SURFACE : GEAR_ICON_LIGHT_SURFACE);
        }
        Window window = getWindow();
        window.getDecorView().setBackgroundColor(color);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (updateIcons) {
            updateSystemBarIcons(ThemeColor.prefersLightIcons(color));
        }
    }

    private void updateSystemBarIcons(boolean lightIcons) {
        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller == null) {
                root.post(() -> {
                    WindowInsetsController posted = getWindow().getInsetsController();
                    if (posted != null) {
                        applyInsetsControllerAppearance(posted, lightIcons);
                    }
                });
                return;
            }
            applyInsetsControllerAppearance(controller, lightIcons);
        } else {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            flags |= View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            if (!lightIcons) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    private void applyInsetsControllerAppearance(WindowInsetsController controller, boolean lightIcons) {
        int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        controller.setSystemBarsAppearance(lightIcons ? 0 : mask, mask);
    }

    private void onThemeSnapshotFromJs(String payload) {
        final ThemePalette palette = ThemePalette.fromSnapshot(payload);
        if (palette == null) {
            return;
        }
        runOnUiThread(() -> {
            currentPalette = palette;
            ThemeStore.save(MainActivity.this, palette);
            if (setupMode || webView == null || errorOverlay.getVisibility() == View.VISIBLE) {
                return;
            }
            if (settingsDialog != null && settingsDialog.isShowing() && settingsSheetView != null) {
                ThemeUi.applySettingsSheet(settingsSheetView, palette);
            }
            if (clearDataDialog != null && clearDataDialog.isShowing() && confirmSheetView != null) {
                ThemeUi.applyConfirmDialog(confirmSheetView, palette);
            }
            if (palette.barColor != currentSurfaceColor) {
                applySurfaceColor(palette.barColor, true);
            }
        });
    }

    private ThemePalette resolveCurrentPalette() {
        if (currentPalette != null) {
            return currentPalette;
        }
        ThemePalette stored = ThemeStore.load(this);
        if (stored != null) {
            return stored;
        }
        return ThemePalette.defaultsFor("light");
    }

    private void openUpdatePage() {
        ThemePalette palette = resolveCurrentPalette();
        Intent intent = new Intent(this, UpdateActivity.class);
        intent.putExtra(UpdateActivity.EXTRA_PALETTE, ThemePalette.toJson(palette));
        if (settingsDialog != null && settingsDialog.isShowing()) {
            settingsDialog.dismiss();
        }
        startActivity(intent);
    }

    private void refreshUpdateButtonState() {
        if (updateButtonView == null) {
            return;
        }
        boolean hasUpdate = UpdateManager.hasUpdate(this);
        updateButtonView.setText(hasUpdate ? R.string.settings_has_update : R.string.settings_check_update);
        if (updateDotView != null) {
            updateDotView.setVisibility(hasUpdate ? View.VISIBLE : View.GONE);
        }
    }

    private void configureBottomSheet(Dialog dialog, boolean adjustResize) {
        Window dialogWindow = dialog.getWindow();
        if (dialogWindow == null) {
            return;
        }
        dialogWindow.setWindowAnimations(R.style.SettingsSheetAnimation);
        dialogWindow.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        dialogWindow.setGravity(Gravity.BOTTOM);
        dialogWindow.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        WindowManager.LayoutParams attributes = dialogWindow.getAttributes();
        attributes.width = ViewGroup.LayoutParams.MATCH_PARENT;
        attributes.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        attributes.dimAmount = 0.45f;
        dialogWindow.setAttributes(attributes);
        if (adjustResize) {
            dialogWindow.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        }
    }

    private void onThemeReportedFromJs(String color, String appearance) {
        runOnUiThread(() -> {
            if (setupMode || webView == null || errorOverlay.getVisibility() == View.VISIBLE) {
                return;
            }
            Integer parsed = ThemeColor.parse(color);
            if (parsed == null) {
                return;
            }
            if (parsed != currentSurfaceColor) {
                applySurfaceColor(parsed, true);
            }
        });
    }

    private void onPageOverlayReportedFromJs(boolean visible) {
        runOnUiThread(() -> {
            if (setupMode || webView == null) {
                return;
            }
            pageOverlayVisible = visible;
            updateSettingsButtonVisibility();
        });
    }

    private void updateSettingsButtonVisibility() {
        if (settingsButton == null) {
            return;
        }
        boolean visible = !setupMode && currentBaseUrl != null && webView != null
                && webView.getVisibility() == View.VISIBLE && !pageOverlayVisible;
        settingsButton.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void showSetup() {
        setupMode = true;
        stopProxy();
        currentBaseUrl = null;
        pageOverlayVisible = false;
        setupScroll.setVisibility(View.VISIBLE);
        webView.setVisibility(View.GONE);
        updateSettingsButtonVisibility();
        errorOverlay.setVisibility(View.GONE);
        applySurfaceColor(COLOR_SETUP, true);
        updateSystemGestureExclusion();
        root.requestApplyInsets();
    }

    private void attemptConnectFromSetup() {
        if (connectInFlight) {
            return;
        }
        String normalized;
        try {
            normalized = UrlNormalizer.normalize(setupUrlInput.getText().toString());
        } catch (IllegalArgumentException e) {
            showSetupError(e.getMessage());
            return;
        }

        hideKeyboard(setupUrlInput);
        setSetupLoading(true);
        setupError.setVisibility(View.GONE);

        final String target = normalized;
        executor.execute(() -> {
            ConnectionProbe.Result result = ConnectionProbe.check(target);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                setSetupLoading(false);
                if (result.ok) {
                    ServerStore.saveUrl(MainActivity.this, target);
                    showWebMode(target, true);
                } else {
                    showSetupError(result.message);
                }
            });
        });
    }

    private void setSetupLoading(boolean loading) {
        connectInFlight = loading;
        setupConnectButton.setEnabled(!loading);
        setupConnectButton.setText(loading ? R.string.setup_connecting : R.string.setup_connect);
        setupProgress.setVisibility(loading ? View.VISIBLE : View.GONE);
        setupUrlInput.setEnabled(!loading);
    }

    private void showSetupError(String message) {
        setupError.setText(TextUtils.isEmpty(message) ? getString(R.string.error_detail_default) : message);
        setupError.setVisibility(View.VISIBLE);
        revealSetupButton();
    }

    private void revealSetupButton() {
        if (setupConnectButton == null) {
            return;
        }
        setupConnectButton.postDelayed(() -> {
            if (!setupMode || setupConnectButton == null || isFinishing()) {
                return;
            }
            setupConnectButton.requestRectangleOnScreen(new Rect(
                    0, 0, setupConnectButton.getWidth(), setupConnectButton.getHeight()), true);
        }, 320);
    }

    private void showWebMode(String baseUrl, boolean announceHint) {
        setupMode = false;
        currentBaseUrl = baseUrl;
        pageOverlayVisible = false;
        setupScroll.setVisibility(View.GONE);
        webView.setVisibility(View.VISIBLE);
        updateSettingsButtonVisibility();
        hideErrorOverlay();
        hideKeyboard(setupUrlInput);
        hintPendingOnLoad = announceHint && !ServerStore.hasShownHint(this);
        applySurfaceColor(COLOR_CANVAS_LIGHT, true);
        updateSystemGestureExclusion();
        prepareBrowserOriginFor(baseUrl);
        webView.loadUrl(currentBrowserUrl());
        root.requestApplyInsets();
    }

    /**
     * Plain-HTTP LAN servers are not secure origins in Chromium, so geolocation and microphone
     * APIs (getUserMedia / MediaRecorder) are unavailable there. Route HTTP traffic through a
     * loopback listener so the WebView always works from the secure 127.0.0.1 origin. HTTPS
     * servers are already secure and are loaded directly.
     */
    private void prepareBrowserOriginFor(String targetUrl) {
        stopProxy();
        if (targetUrl != null && targetUrl.toLowerCase(Locale.ROOT).startsWith("http://")) {
            LocalMemosProxy newProxy = null;
            try {
                newProxy = new LocalMemosProxy(targetUrl, ServerStore.getProxyPort(this),
                        mediaCacheDirectory());
                newProxy.setOnSetCookieListener(this::flushWebViewCookiesSoon);
                newProxy.start();
                proxy = newProxy;
                browserBaseUrl = newProxy.getBrowserBaseUrl();
                ServerStore.saveProxyPort(this, newProxy.getPort());
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Unable to start loopback proxy, loading server directly", e);
                if (newProxy != null) {
                    newProxy.stop();
                }
                proxy = null;
                browserBaseUrl = null;
            }
        } else {
            browserBaseUrl = null;
        }
    }

    private void stopProxy() {
        if (proxy != null) {
            proxy.stop();
            proxy = null;
        }
        browserBaseUrl = null;
    }

    private File mediaCacheDirectory() {
        return new File(getCacheDir(), "media_cache");
    }

    private void clearMediaDiskCache() {
        new MediaDiskCache(mediaCacheDirectory()).clear();
    }

    private void flushWebViewCookiesSoon() {
        if (mainHandler == null) {
            return;
        }
        mainHandler.postDelayed(() -> CookieManager.getInstance().flush(), 250L);
    }

    private String currentBrowserUrl() {
        if (browserBaseUrl != null) {
            return browserBaseUrl;
        }
        return currentBaseUrl;
    }

    private void showSettingsDialog() {
        if (settingsDialog != null && settingsDialog.isShowing()) {
            return;
        }
        if (currentBaseUrl == null) {
            showSetup();
            return;
        }

        View content = LayoutInflater.from(this).inflate(R.layout.dialog_server_settings, null);
        final EditText urlInput = content.findViewById(R.id.settings_url_input);
        final TextView errorText = content.findViewById(R.id.settings_error);
        final TextView saveButton = content.findViewById(R.id.settings_save_button);
        final ProgressBar progress = content.findViewById(R.id.settings_progress);
        final TextView reloadButton = content.findViewById(R.id.settings_reload_button);
        final TextView cacheButton = content.findViewById(R.id.settings_cache_button);
        final TextView clearButton = content.findViewById(R.id.settings_clear_button);
        final TextView cancelButton = content.findViewById(R.id.settings_cancel_button);
        final TextView updateButton = content.findViewById(R.id.settings_update_button);

        updateButtonView = updateButton;
        updateDotView = content.findViewById(R.id.settings_update_dot);
        settingsSheetView = content;

        urlInput.setText(currentBaseUrl);
        urlInput.setSelection(urlInput.length());
        ThemeUi.applySettingsSheet(content, resolveCurrentPalette());
        refreshUpdateButtonState();
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        configureBottomSheet(dialog, true);

        final boolean[] busy = new boolean[] {false};

        Runnable saveAction = () -> {
            if (busy[0]) {
                return;
            }
            String normalized;
            try {
                normalized = UrlNormalizer.normalize(urlInput.getText().toString());
            } catch (IllegalArgumentException e) {
                errorText.setText(e.getMessage());
                errorText.setVisibility(View.VISIBLE);
                return;
            }
            errorText.setVisibility(View.GONE);
            hideKeyboard(urlInput);

            if (normalized.equals(currentBaseUrl)) {
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
                hideErrorOverlay();
                webView.reload();
                return;
            }

            busy[0] = true;
            setSettingsBusy(true, saveButton, progress, urlInput, reloadButton, cacheButton, clearButton);
            final String target = normalized;
            executor.execute(() -> {
                ConnectionProbe.Result result = ConnectionProbe.check(target);
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    busy[0] = false;
                    if (settingsDialog != dialog || !dialog.isShowing()) {
                        return;
                    }
                    setSettingsBusy(false, saveButton, progress, urlInput, reloadButton, cacheButton, clearButton);
                    if (!result.ok) {
                        errorText.setText(result.message);
                        errorText.setVisibility(View.VISIBLE);
                        return;
                    }
                    ServerStore.saveUrl(MainActivity.this, target);
                    dialog.dismiss();
                    switchToServer(target);
                });
            });
        };

        saveButton.setOnClickListener(view -> saveAction.run());
        urlInput.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                saveAction.run();
                return true;
            }
            return false;
        });

        reloadButton.setOnClickListener(view -> {
            if (busy[0]) {
                return;
            }
            dialog.dismiss();
            hideErrorOverlay();
            if (webView != null && currentBaseUrl != null) {
                webView.reload();
            }
        });

        cacheButton.setOnClickListener(view -> {
            if (busy[0]) {
                return;
            }
            if (webView != null) {
                webView.clearCache(true);
            }
            clearMediaDiskCache();
            Toast.makeText(MainActivity.this, R.string.toast_cache_cleared, Toast.LENGTH_SHORT).show();
        });

        clearButton.setOnClickListener(view -> {
            if (busy[0]) {
                return;
            }
            showClearDataConfirm(dialog);
        });

        updateButton.setOnClickListener(view -> {
            if (busy[0]) {
                return;
            }
            openUpdatePage();
        });

        cancelButton.setOnClickListener(view -> dialog.dismiss());

        dialog.setOnDismissListener(ignored -> {
            if (settingsDialog == dialog) {
                settingsDialog = null;
                settingsSheetView = null;
                updateButtonView = null;
                updateDotView = null;
            }
        });

        settingsDialog = dialog;
        dialog.show();
    }

    private void showClearDataConfirm(Dialog settingsDialog) {
        if (clearDataDialog != null && clearDataDialog.isShowing()) {
            return;
        }
        View content = LayoutInflater.from(this).inflate(R.layout.dialog_confirm, null);
        confirmSheetView = content;
        ThemeUi.applyConfirmDialog(content, resolveCurrentPalette());
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(true);
        configureBottomSheet(dialog, false);

        TextView cancel = content.findViewById(R.id.confirm_cancel_button);
        TextView confirm = content.findViewById(R.id.confirm_ok_button);
        cancel.setOnClickListener(view -> dialog.dismiss());
        confirm.setOnClickListener(view -> {
            dialog.dismiss();
            if (settingsDialog != null && settingsDialog.isShowing()) {
                settingsDialog.dismiss();
            }
            hideErrorOverlay();
            clearWebData(() -> {
                if (isFinishing() || isDestroyed() || currentBaseUrl == null) {
                    return;
                }
                webView.loadUrl(currentBrowserUrl());
                Toast.makeText(MainActivity.this, R.string.toast_data_cleared, Toast.LENGTH_SHORT).show();
            });
        });
        dialog.setOnDismissListener(ignored -> {
            if (clearDataDialog == dialog) {
                clearDataDialog = null;
                confirmSheetView = null;
            }
        });
        clearDataDialog = dialog;
        dialog.show();
    }

    private void setSettingsBusy(boolean busy, TextView saveButton, ProgressBar progress,
            EditText input, TextView reloadButton, TextView cacheButton, TextView clearButton) {
        saveButton.setEnabled(!busy);
        saveButton.setText(busy ? R.string.setup_connecting : R.string.settings_save);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        input.setEnabled(!busy);
        reloadButton.setEnabled(!busy);
        cacheButton.setEnabled(!busy);
        clearButton.setEnabled(!busy);
    }

    private void switchToServer(String normalizedUrl) {
        stopProxy();
        clearWebData(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            showWebMode(normalizedUrl, false);
            Toast.makeText(this, R.string.toast_cleared_for_new_server, Toast.LENGTH_SHORT).show();
        });
    }

    private void clearWebData(Runnable onDone) {
        if (webView != null) {
            webView.stopLoading();
            webView.loadUrl("about:blank");
            webView.clearCache(true);
            clearMediaDiskCache();
            webView.clearHistory();
            webView.clearFormData();
        }
        WebStorage.getInstance().deleteAllData();
        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.removeAllCookies(cleared -> {
            cookieManager.flush();
            if (onDone != null) {
                mainHandler.post(onDone);
            }
        });
    }

    private void hideErrorOverlay() {
        if (errorOverlay != null) {
            errorOverlay.setVisibility(View.GONE);
        }
    }

    private void onBackendUnavailableFromJs() {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || setupMode || webView == null) {
                return;
            }
            Log.i(TAG, "Proxy reported backend unavailable");
            showLoadError(getString(R.string.error_detail_proxy));
        });
    }

    private void showLoadError(String detail) {
        if (setupMode) {
            return;
        }
        errorDetail.setText(TextUtils.isEmpty(detail) ? getString(R.string.error_detail_default) : detail);
        errorOverlay.setVisibility(View.VISIBLE);
    }

    private void injectThemeScript() {
        if (webView != null && !themeScript.isEmpty() && errorOverlay.getVisibility() != View.VISIBLE) {
            webView.evaluateJavascript(themeScript, null);
        }
    }

    private boolean isSameOrigin(Uri uri) {
        return currentBaseUrl != null && uri != null && sameOrigin(Uri.parse(currentBaseUrl), uri);
    }

    private boolean isBrowserOrigin(Uri uri) {
        return browserBaseUrl != null && uri != null && sameOrigin(Uri.parse(browserBaseUrl), uri);
    }

    private static boolean sameOrigin(Uri base, Uri uri) {
        return equalsIgnoreCase(base.getScheme(), uri.getScheme())
                && equalsIgnoreCase(base.getHost(), uri.getHost())
                && effectivePort(base) == effectivePort(uri);
    }

    private static boolean equalsIgnoreCase(String left, String right) {
        return left == null ? right == null : left.equalsIgnoreCase(right);
    }

    private static int effectivePort(Uri uri) {
        int port = uri.getPort();
        if (port != -1) {
            return port;
        }
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private boolean handleUrl(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (scheme.equals("http") || scheme.equals("https")) {
            if (isBrowserOrigin(uri)) {
                return false;
            }
            if (proxy != null && browserBaseUrl != null && isSameOrigin(uri)) {
                // Absolute links generated with the real server address must stay inside the
                // loopback origin, otherwise the proxied login cookies are not sent.
                webView.loadUrl(mapTargetUrlToBrowser(uri).toString());
                return true;
            }
            openExternal(uri);
            return true;
        }
        if (scheme.equals("about")) {
            return false;
        }
        if (scheme.equals("javascript") || scheme.equals("blob") || scheme.equals("data")
                || scheme.equals("file") || scheme.equals("content")) {
            return true;
        }
        openExternal(uri);
        return true;
    }

    private Uri mapTargetUrlToBrowser(Uri uri) {
        Uri browser = Uri.parse(browserBaseUrl);
        Uri.Builder builder = new Uri.Builder()
                .scheme(browser.getScheme())
                .encodedAuthority(browser.getEncodedAuthority());
        String path = uri.getEncodedPath();
        builder.encodedPath(path == null || path.isEmpty() ? "/" : path);
        if (uri.getEncodedQuery() != null) {
            builder.encodedQuery(uri.getEncodedQuery());
        }
        if (uri.getEncodedFragment() != null) {
            builder.encodedFragment(uri.getEncodedFragment());
        }
        return builder.build();
    }

    private void openExternal(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            intent.addCategory(Intent.CATEGORY_BROWSABLE);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(TAG, "No external activity for " + uri);
        }
    }

    private boolean hasLocationPermission() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasAudioPermission() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void handleGeolocationPrompt(String origin, GeolocationPermissions.Callback callback) {
        if (hasLocationPermission()) {
            callback.invoke(origin, true, false);
            return;
        }
        pendingGeolocations.add(new PendingGeolocation(origin, callback));
        if (!geoPermissionRequestInFlight) {
            geoPermissionRequestInFlight = true;
            requestPermissions(new String[] {
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
            }, REQ_LOCATION_PERMISSION);
        }
    }

    private void handleAudioPermissionRequest(PermissionRequest request) {
        String[] requested = request.getResources();
        boolean wantsAudio = false;
        if (requested != null) {
            for (String resource : requested) {
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) {
                    wantsAudio = true;
                    break;
                }
            }
        }
        if (!wantsAudio) {
            request.deny();
            return;
        }
        if (hasAudioPermission()) {
            request.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            return;
        }
        if (pendingAudioRequest != null) {
            pendingAudioRequest.deny();
        }
        pendingAudioRequest = request;
        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_AUDIO_PERMISSION);
    }

    private void launchFileChooser(ValueCallback<Uri[]> callback, WebChromeClient.FileChooserParams params) {
        if (pendingFileCallback != null) {
            pendingFileCallback.onReceiveValue(null);
            pendingFileCallback = null;
        }
        pendingFileCallback = callback;

        String[] acceptTypes = params != null ? params.getAcceptTypes() : null;
        FileChooserMime.Plan plan = FileChooserMime.plan(acceptTypes);
        boolean multiple = params != null
                && params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE;

        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(plan.baseMime);
        if (plan.extraMimes.length > 0) {
            intent.putExtra(Intent.EXTRA_MIME_TYPES, plan.extraMimes);
        }
        if (multiple) {
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }

        try {
            startActivityForResult(intent, REQ_FILE_CHOOSER);
        } catch (ActivityNotFoundException first) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.addCategory(Intent.CATEGORY_OPENABLE);
            fallback.setType(plan.baseMime);
            if (plan.extraMimes.length > 0) {
                fallback.putExtra(Intent.EXTRA_MIME_TYPES, plan.extraMimes);
            }
            if (multiple) {
                fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }
            try {
                startActivityForResult(Intent.createChooser(fallback, null), REQ_FILE_CHOOSER);
            } catch (ActivityNotFoundException second) {
                pendingFileCallback = null;
                callback.onReceiveValue(null);
                Toast.makeText(this, R.string.toast_file_picker_unavailable, Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FILE_CHOOSER) {
            return;
        }
        ValueCallback<Uri[]> callback = pendingFileCallback;
        pendingFileCallback = null;
        if (callback == null) {
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            callback.onReceiveValue(null);
            return;
        }
        Uri[] result = extractChooserUris(data);
        Log.i(TAG, "file chooser result: code=" + resultCode
                + " dataUri=" + (data.getData() != null)
                + " clipCount=" + (data.getClipData() != null ? data.getClipData().getItemCount() : 0)
                + " extracted=" + (result != null ? result.length : 0));
        callback.onReceiveValue(result);
    }

    /**
     * Collects every URI a document picker may return: single data, multi-select ClipData, or
     * EXTRA_STREAM lists used by some OEM pickers.
     */
    static Uri[] extractChooserUris(Intent data) {
        if (data == null) {
            return null;
        }
        LinkedHashSet<Uri> uris = new LinkedHashSet<>();
        Uri single = data.getData();
        if (single != null) {
            uris.add(single);
        }
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                ClipData.Item item = clip.getItemAt(i);
                Uri uri = item != null ? item.getUri() : null;
                if (uri != null) {
                    uris.add(uri);
                }
            }
        }
        if (data.hasExtra(Intent.EXTRA_STREAM)) {
            ArrayList<Uri> streams = data.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (streams != null) {
                for (Uri uri : streams) {
                    if (uri != null) {
                        uris.add(uri);
                    }
                }
            } else {
                Uri stream = data.getParcelableExtra(Intent.EXTRA_STREAM);
                if (stream != null) {
                    uris.add(stream);
                }
            }
        }
        return uris.isEmpty() ? null : uris.toArray(new Uri[0]);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION_PERMISSION) {
            geoPermissionRequestInFlight = false;
            boolean granted = hasLocationPermission();
            List<PendingGeolocation> pending = new ArrayList<>(pendingGeolocations);
            pendingGeolocations.clear();
            for (PendingGeolocation item : pending) {
                item.callback.invoke(item.origin, granted, false);
            }
            List<PendingJsLocation> pendingJs = new ArrayList<>(pendingJsLocations);
            pendingJsLocations.clear();
            for (PendingJsLocation item : pendingJs) {
                if (granted) {
                    startJsLocationRequest(item.requestId);
                } else {
                    deliverJsLocationError(item.requestId, 1, "User denied Geolocation");
                }
            }
            if (!granted) {
                Toast.makeText(this, R.string.toast_location_denied, Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_AUDIO_PERMISSION) {
            PermissionRequest request = pendingAudioRequest;
            pendingAudioRequest = null;
            if (request != null) {
                if (hasAudioPermission()) {
                    request.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                } else {
                    request.deny();
                    Toast.makeText(this, R.string.toast_audio_denied, Toast.LENGTH_SHORT).show();
                }
            }
        } else if (requestCode == REQ_STORAGE_PERMISSION) {
            if (Build.VERSION.SDK_INT < 29
                    && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    == PackageManager.PERMISSION_GRANTED) {
                if (pendingDownloadUrl != null) {
                    startDownload(pendingDownloadUrl, pendingDownloadUserAgent,
                            pendingDownloadContentDisposition, pendingDownloadMimeType);
                }
            } else {
                Toast.makeText(this, R.string.toast_download_permission_denied, Toast.LENGTH_SHORT).show();
            }
            clearPendingDownload();
        }
    }

    private void onDownloadStart(String url, String userAgent, String contentDisposition,
            String mimetype, long contentLength) {
        if (url == null || !(url.startsWith("http://") || url.startsWith("https://"))) {
            Toast.makeText(this, R.string.toast_download_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingDownloadUrl = url;
            pendingDownloadUserAgent = userAgent;
            pendingDownloadContentDisposition = contentDisposition;
            pendingDownloadMimeType = mimetype;
            requestPermissions(new String[] {Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_STORAGE_PERMISSION);
            return;
        }
        startDownload(url, userAgent, contentDisposition, mimetype);
    }

    private void startDownload(String url, String userAgent, String contentDisposition, String mimetype) {
        try {
            String fileName = URLUtil.guessFileName(url, contentDisposition, mimetype);
            fileName = fileName.replace('/', '_').replace('\\', '_').trim();
            if (fileName.isEmpty() || fileName.equals(".") || fileName.equals("..")) {
                fileName = "memos-download";
            }
            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null && !cookies.isEmpty()) {
                request.addRequestHeader("Cookie", cookies);
            }
            if (userAgent != null && !userAgent.isEmpty()) {
                request.addRequestHeader("User-Agent", userAgent);
            }
            if (mimetype != null && !mimetype.isEmpty()) {
                request.setMimeType(mimetype);
            }
            request.setTitle(fileName);
            request.setDescription("Memos 附件下载");
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);

            DownloadManager manager = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (manager == null) {
                Toast.makeText(this, R.string.toast_download_failed, Toast.LENGTH_SHORT).show();
                return;
            }
            manager.enqueue(request);
            Toast.makeText(this, getString(R.string.toast_download_started, fileName), Toast.LENGTH_SHORT).show();
        } catch (RuntimeException e) {
            Log.w(TAG, "Unable to enqueue download", e);
            Toast.makeText(this, R.string.toast_download_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void clearPendingDownload() {
        pendingDownloadUrl = null;
        pendingDownloadUserAgent = null;
        pendingDownloadContentDisposition = null;
        pendingDownloadMimeType = null;
    }

    private void hideKeyboard(View view) {
        if (view == null) {
            return;
        }
        InputMethodManager manager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    private boolean isSystemDarkMode() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private void syncSystemDarkToJs() {
        if (webView == null) {
            return;
        }
        webView.evaluateJavascript("window.__memosNativeUpdateSystemDark && window.__memosNativeUpdateSystemDark("
                + (systemDark ? "true" : "false") + ");", null);
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        systemDark = (newConfig.uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        if (root != null) {
            root.requestApplyInsets();
        }
        if (webView != null && !setupMode) {
            syncSystemDarkToJs();
            webView.evaluateJavascript(JS_REPORT_THEME, null);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        systemDark = isSystemDarkMode();
        UpdateManager updateManager = UpdateManager.get(this);
        updateManager.cleanupIfInstalled(this);
        refreshUpdateButtonState();
        if (webView != null) {
            webView.onResume();
            if (!setupMode && currentBaseUrl != null) {
                syncSystemDarkToJs();
                webView.evaluateJavascript(JS_REPORT_THEME, null);
            }
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            webView.onPause();
        }
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (setupMode || currentBaseUrl == null || webView == null || ev == null) {
            return super.dispatchTouchEvent(ev);
        }
        int action = ev.getActionMasked();
        float density = getResources().getDisplayMetrics().density;
        if (action == MotionEvent.ACTION_DOWN) {
            cancelTopBarLongPress();
            topBarLongPressFired = false;
            edgeSwipeCandidate = false;
            edgeSwipeConsumed = false;
            float x = ev.getRawX();
            float y = ev.getRawY();
            boolean blocked = (errorOverlay != null && errorOverlay.getVisibility() == View.VISIBLE)
                    || (settingsDialog != null && settingsDialog.isShowing())
                    || (clearDataDialog != null && clearDataDialog.isShowing());
            if (!blocked && isEdgeSwipeStart(x, y)) {
                edgeSwipeCandidate = true;
                edgeSwipeStartX = x;
                edgeSwipeStartY = y;
                leftEdgeTouchDownAt = SystemClock.uptimeMillis();
            }
            if (Log.isLoggable(TAG, Log.DEBUG)) {
                Log.d(TAG, "touch down x=" + x + " y=" + y
                        + " edgeCandidate=" + edgeSwipeCandidate);
            }
            float bandBottom = topInsetPx + TOP_BAR_LONG_PRESS_DP * density;
            if (!blocked && y >= topInsetPx && y <= bandBottom) {
                topBarTouchDownX = x;
                topBarTouchDownY = y;
                topBarLongPressPending = true;
                topBarLongPressRunnable = () -> {
                    if (!topBarLongPressPending || setupMode || currentBaseUrl == null) {
                        return;
                    }
                    topBarLongPressPending = false;
                    topBarLongPressFired = true;
                    root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    showSettingsDialog();
                };
                mainHandler.postDelayed(topBarLongPressRunnable, ViewConfiguration.getLongPressTimeout());
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            if (edgeSwipeConsumed) {
                return true;
            }
            if (topBarLongPressPending) {
                int slop = ViewConfiguration.get(this).getScaledTouchSlop();
                if (Math.abs(ev.getRawX() - topBarTouchDownX) > slop
                        || Math.abs(ev.getRawY() - topBarTouchDownY) > slop) {
                    cancelTopBarLongPress();
                }
            }
            if (edgeSwipeCandidate) {
                float dx = ev.getRawX() - edgeSwipeStartX;
                float dy = ev.getRawY() - edgeSwipeStartY;
                float slop = ViewConfiguration.get(this).getScaledTouchSlop();
                if (dx >= EDGE_SWIPE_DISTANCE_DP * density && dx > Math.abs(dy) * 1.5f) {
                    edgeSwipeCandidate = false;
                    edgeSwipeConsumed = true;
                    cancelTopBarLongPress();
                    sidebarOpenedFromEdgeAt = SystemClock.uptimeMillis();
                    if (Log.isLoggable(TAG, Log.DEBUG)) {
                        Log.d(TAG, "edge swipe recognized dx=" + dx + " dy=" + dy);
                    }
                    cancelChildTouch(ev);
                    openMemosSidebarFromJs();
                    return true;
                }
                if (Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx)) {
                    edgeSwipeCandidate = false;
                } else if (dx < -slop) {
                    edgeSwipeCandidate = false;
                }
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean consumed = edgeSwipeConsumed;
            if (action == MotionEvent.ACTION_UP) {
                leftEdgeTouchDownAt = 0L;
            }
            edgeSwipeCandidate = false;
            edgeSwipeConsumed = false;
            boolean fired = topBarLongPressFired;
            cancelTopBarLongPress();
            topBarLongPressFired = false;
            if (consumed) {
                return true;
            }
            if (fired && action == MotionEvent.ACTION_UP) {
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private void cancelChildTouch(MotionEvent source) {
        MotionEvent cancel = MotionEvent.obtain(source);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    private void openMemosSidebarFromJs() {
        if (webView != null && !setupMode) {
            webView.evaluateJavascript(JS_OPEN_MOBILE_SIDEBAR, null);
        }
    }

    private void cancelTopBarLongPress() {
        topBarLongPressPending = false;
        if (topBarLongPressRunnable != null) {
            mainHandler.removeCallbacks(topBarLongPressRunnable);
            topBarLongPressRunnable = null;
        }
    }

    @Override
    public void onBackPressed() {
        long now = SystemClock.uptimeMillis();
        if (!setupMode && webView != null) {
            if (now - sidebarOpenedFromEdgeAt <= EDGE_SWIPE_RECENT_MS) {
                sidebarOpenedFromEdgeAt = 0L;
                leftEdgeTouchDownAt = 0L;
                return;
            }
            if (now - leftEdgeTouchDownAt <= EDGE_SWIPE_RECENT_MS) {
                leftEdgeTouchDownAt = 0L;
                sidebarOpenedFromEdgeAt = 0L;
                if (Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "edge back gesture opens sidebar");
                }
                openMemosSidebarFromJs();
                return;
            }
        }
        if (!setupMode && webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (pendingFileCallback != null) {
            pendingFileCallback.onReceiveValue(null);
            pendingFileCallback = null;
        }
        for (PendingGeolocation item : pendingGeolocations) {
            item.callback.invoke(item.origin, false, false);
        }
        pendingGeolocations.clear();
        pendingJsLocations.clear();
        for (ActiveJsLocationRequest state : new ArrayList<>(activeJsLocationRequests.values())) {
            state.done = true;
            removeJsLocationUpdates(state);
        }
        activeJsLocationRequests.clear();
        if (pendingAudioRequest != null) {
            pendingAudioRequest.deny();
            pendingAudioRequest = null;
        }
        if (themeScriptHandler != null) {
            themeScriptHandler.remove();
            themeScriptHandler = null;
        }
        if (settingsDialog != null && settingsDialog.isShowing()) {
            settingsDialog.dismiss();
        }
        if (clearDataDialog != null && clearDataDialog.isShowing()) {
            clearDataDialog.dismiss();
        }
        if (executor != null) {
            executor.shutdownNow();
        }
        stopProxy();
        if (webView != null) {
            webView.stopLoading();
            webView.removeJavascriptInterface("MemosAndroid");
            if (webView.getParent() instanceof ViewGroup) {
                ((ViewGroup) webView.getParent()).removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private final class MemosWebViewClient extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return handleUrl(request.getUrl());
        }

        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return handleUrl(Uri.parse(url));
        }

        @Override
        public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            pageOverlayVisible = false;
            updateSettingsButtonVisibility();
            hideErrorOverlay();
        }

        @Override
        public void onPageCommitVisible(WebView view, String url) {
            super.onPageCommitVisible(view, url);
            // Do not hide the error overlay here: a proxy 502 response still commits its
            // (otherwise unstyled) error body right after onReceivedHttpError.
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            CookieManager.getInstance().flush();
            injectThemeScript();
            if (hintPendingOnLoad) {
                hintPendingOnLoad = false;
                if (!ServerStore.hasShownHint(MainActivity.this)) {
                    ServerStore.markHintShown(MainActivity.this);
                    Toast.makeText(MainActivity.this, R.string.toast_change_server_hint, Toast.LENGTH_LONG).show();
                }
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            super.onReceivedError(view, request, error);
            if (request != null && request.isForMainFrame()) {
                showLoadError(describeWebError(error != null ? error.getErrorCode() : 0));
            }
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request, android.webkit.WebResourceResponse errorResponse) {
            super.onReceivedHttpError(view, request, errorResponse);
            if (request != null && request.isForMainFrame() && errorResponse != null
                    && errorResponse.getStatusCode() >= 500) {
                int status = errorResponse.getStatusCode();
                Log.i(TAG, "Main frame HTTP error " + status);
                if (status == 502 || status == 504) {
                    showLoadError(getString(R.string.error_detail_proxy));
                } else {
                    showLoadError(getString(R.string.error_detail_http, status));
                }
            }
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, android.net.http.SslError error) {
            handler.cancel();
            showLoadError(getString(R.string.error_detail_ssl));
        }
    }

    private String describeWebError(int errorCode) {
        switch (errorCode) {
            case WebViewClient.ERROR_HOST_LOOKUP:
                return "找不到服务器，请检查服务器地址";
            case WebViewClient.ERROR_CONNECT:
                return "无法连接到服务器，请检查服务器地址和网络";
            case WebViewClient.ERROR_TIMEOUT:
                return "连接超时，请检查网络后重试";
            case WebViewClient.ERROR_UNSUPPORTED_SCHEME:
                return "不支持的地址格式";
            case WebViewClient.ERROR_FAILED_SSL_HANDSHAKE:
                return getString(R.string.error_detail_ssl);
            default:
                return "页面加载失败，请稍后重试";
        }
    }

    private final class MemosWebChromeClient extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> filePathCallback,
                FileChooserParams fileChooserParams) {
            launchFileChooser(filePathCallback, fileChooserParams);
            return true;
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
            handleGeolocationPrompt(origin, callback);
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            runOnUiThread(() -> handleAudioPermissionRequest(request));
        }

        @Override
        public void onPermissionRequestCanceled(PermissionRequest request) {
            if (pendingAudioRequest == request) {
                pendingAudioRequest = null;
            }
        }
    }
}