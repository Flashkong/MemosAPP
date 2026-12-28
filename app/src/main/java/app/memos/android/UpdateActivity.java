package app.memos.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;

public class UpdateActivity extends Activity {
    static final String EXTRA_PALETTE = "app.memos.android.extra.PALETTE";

    private View root;
    private View header;
    private View headerDivider;
    private View scrollView;
    private View actionContainer;
    private View statusCard;
    private View notesCard;
    private ImageButton backButton;
    private TextView titleView;
    private TextView recheckButton;
    private TextView currentVersionView;
    private TextView statusTitleView;
    private TextView statusDetailView;
    private ProgressBar downloadProgress;
    private TextView downloadPercentView;
    private TextView notesLabelView;
    private TextView notesBodyView;
    private TextView actionButton;

    private ThemePalette palette;
    private UpdateManager manager;
    private UpdateManager.DownloadListener downloadListener;
    private UpdateRelease displayRelease;
    private boolean hasUpdate;
    private boolean checking;
    private String lastError;
    private boolean awaitingInstallPermission;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureEdgeToEdgeWindow();
        setContentView(R.layout.activity_update);
        root = findViewById(R.id.update_root);
        header = findViewById(R.id.update_header);
        headerDivider = findViewById(R.id.update_header_divider);
        scrollView = findViewById(R.id.update_scroll);
        actionContainer = findViewById(R.id.update_action_container);
        statusCard = findViewById(R.id.update_status_card);
        notesCard = findViewById(R.id.update_notes_card);
        backButton = findViewById(R.id.update_back_button);
        titleView = findViewById(R.id.update_title);
        recheckButton = findViewById(R.id.update_recheck_button);
        currentVersionView = findViewById(R.id.update_current_version);
        statusTitleView = findViewById(R.id.update_status_title);
        statusDetailView = findViewById(R.id.update_status_detail);
        downloadProgress = findViewById(R.id.update_download_progress);
        downloadPercentView = findViewById(R.id.update_download_percent);
        notesLabelView = findViewById(R.id.update_notes_label);
        notesBodyView = findViewById(R.id.update_notes_body);
        actionButton = findViewById(R.id.update_action_button);

        setupInsets();
        resolvePalette();
        applyPalette();

        manager = UpdateManager.get(this);
        downloadListener = new UpdateManager.DownloadListener() {
            @Override
            public void onProgress(long bytesDownloaded, long totalBytes) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                renderAll();
            }

            @Override
            public void onDownloaded(File apkFile, UpdateManager.DownloadState state) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                renderAll();
            }

            @Override
            public void onFailed(String error, UpdateManager.DownloadState state) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                renderAll();
            }
        };

        backButton.setOnClickListener(view -> finish());
        recheckButton.setOnClickListener(view -> {
            if (!checking && manager.getDownloadState().status != UpdateManager.DOWNLOADING) {
                checkForUpdates(true);
            }
        });
        actionButton.setOnClickListener(view -> onActionClicked());

        currentVersionView.setText(getString(R.string.update_current_version,
                UpdateManager.getCurrentVersionName(this)));
        displayRelease = manager.getCachedRelease();
        hasUpdate = displayRelease != null && manager.hasUpdate();
        manager.cleanupIfInstalled(this);
        renderAll();
        checkForUpdates(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (manager == null) {
            return;
        }
        manager.addDownloadListener(downloadListener);
        manager.cleanupIfInstalled(this);
        hasUpdate = displayRelease != null && manager.hasUpdate();
        if (awaitingInstallPermission) {
            awaitingInstallPermission = false;
            if (getPackageManager().canRequestPackageInstalls()) {
                File apk = manager.getDownloadedApkFile();
                if (apk != null && apk.isFile()) {
                    launchInstaller(apk);
                }
            }
        }
        renderAll();
    }

    @Override
    protected void onPause() {
        if (manager != null) {
            manager.removeDownloadListener(downloadListener);
        }
        super.onPause();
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
                top = bars.top;
                bottom = bars.bottom;
                left = bars.left;
                right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            view.setPadding(left, top, right, bottom);
            return insets;
        });
        root.requestApplyInsets();
    }

    private void resolvePalette() {
        ThemePalette fromExtra = null;
        Intent intent = getIntent();
        if (intent != null) {
            String payload = intent.getStringExtra(EXTRA_PALETTE);
            if (payload != null) {
                fromExtra = ThemePalette.fromSnapshot(payload);
            }
        }
        ThemePalette resolved = fromExtra != null ? fromExtra : ThemeStore.load(this);
        palette = resolved != null ? resolved : ThemePalette.defaultsFor("light");
    }

    private void applyPalette() {
        root.setBackgroundColor(palette.barColor);
        header.setBackgroundColor(palette.canvasColor);
        scrollView.setBackgroundColor(palette.canvasColor);
        actionContainer.setBackgroundColor(palette.canvasColor);
        headerDivider.setBackgroundColor(palette.lineColor);
        titleView.setTextColor(palette.textColor);
        backButton.setColorFilter(palette.textColor);
        recheckButton.setTextColor(palette.primaryColor);
        currentVersionView.setTextColor(palette.secondaryTextColor);
        statusCard.setBackground(ThemeUi.cardBackground(this, palette));
        notesCard.setBackground(ThemeUi.cardBackground(this, palette));
        statusTitleView.setTextColor(palette.textColor);
        statusDetailView.setTextColor(palette.secondaryTextColor);
        notesLabelView.setTextColor(palette.textColor);
        notesBodyView.setTextColor(palette.secondaryTextColor);
        downloadPercentView.setTextColor(palette.secondaryTextColor);
        downloadProgress.setMax(100);
        downloadProgress.setProgressTintList(ColorStateList.valueOf(palette.primaryColor));
        downloadProgress.setProgressBackgroundTintList(ColorStateList.valueOf(palette.lineColor));

        actionButton.setBackground(ThemeUi.buttonBackground(this, palette.primaryColor,
                ThemePalette.pressedColor(palette.primaryColor, palette.onPrimaryColor),
                ThemePalette.disabledColor(palette.primaryColor, palette.surfaceColor),
                14f, 0, 0f));
        actionButton.setTextColor(ThemeUi.buttonTextColors(palette.onPrimaryColor,
                palette.secondaryTextColor));

        Window window = getWindow();
        window.getDecorView().setBackgroundColor(palette.barColor);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        updateSystemBarIcons(ThemeColor.prefersLightIcons(palette.barColor));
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

    private void checkForUpdates(boolean force) {
        if (checking || manager == null) {
            return;
        }
        checking = true;
        lastError = null;
        renderAll();
        manager.checkForUpdates(force, (release, hasUpdateResult, error) -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            checking = false;
            if (error != null) {
                lastError = error;
                if (release != null) {
                    displayRelease = release;
                    hasUpdate = hasUpdateResult;
                }
            } else {
                displayRelease = release;
                hasUpdate = hasUpdateResult;
                lastError = null;
            }
            renderAll();
        });
    }

    private void onActionClicked() {
        UpdateManager.DownloadState state = manager.getDownloadState();
        UpdateRelease release = displayRelease != null ? displayRelease : manager.getCachedRelease();
        boolean stateForDisplay = stateMatches(state, release);
        if (state.status == UpdateManager.DOWNLOADING) {
            if (stateForDisplay) {
                return;
            }
            if (state.tag != null && release != null && !state.tag.equals(release.tagName)) {
                return;
            }
        }
        if (stateForDisplay && state.status == UpdateManager.DOWNLOADED
                && manager.getDownloadedApkFile() != null) {
            promptInstall();
            return;
        }
        if (release != null && hasUpdate && state.status != UpdateManager.DOWNLOADING) {
            manager.startDownload(release, downloadListener);
            renderAll();
            return;
        }
        if (!checking) {
            checkForUpdates(true);
        }
    }

    private void renderAll() {
        if (palette == null || manager == null) {
            return;
        }
        UpdateManager.DownloadState state = manager.getDownloadState();
        boolean stateForDisplay = stateMatches(state, displayRelease);
        boolean downloading = state.status == UpdateManager.DOWNLOADING;
        recheckButton.setEnabled(!checking && !downloading);
        recheckButton.setAlpha((!checking && !downloading) ? 1f : 0.45f);
        renderNotes();

        if (checking && displayRelease == null) {
            setStatusText(getString(R.string.update_checking_title));
            setDetailText(getString(R.string.update_checking_detail));
            hideProgress();
            setAction(R.string.update_checking_button, false);
            return;
        }
        if (stateForDisplay && state.status == UpdateManager.DOWNLOADING) {
            setStatusText(getString(R.string.update_downloading_title));
            setDetailText(displayRelease != null ? buildMeta(displayRelease) : "");
            showDownloading(state);
            return;
        }
        if (stateForDisplay && state.status == UpdateManager.DOWNLOADED
                && manager.getDownloadedApkFile() != null) {
            File apk = manager.getDownloadedApkFile();
            setStatusText(getString(R.string.update_downloaded_title));
            String version = displayRelease != null ? displayRelease.versionName : "";
            long size = apk != null ? apk.length() : 0L;
            setDetailText(getString(R.string.update_downloaded_detail, version,
                    UpdateRelease.formatSize(size)));
            hideProgress();
            setAction(R.string.update_install, true);
            return;
        }
        if (stateForDisplay && state.status == UpdateManager.FAILED) {
            setStatusText(getString(R.string.update_download_failed_title));
            setDetailText(state.error != null ? state.error : "");
            hideProgress();
            setAction(R.string.update_download_failed_retry, hasUpdate);
            return;
        }
        if (displayRelease == null) {
            hideProgress();
            if (lastError != null) {
                setStatusText(getString(R.string.update_check_failed_title));
                setDetailText(lastError);
                setAction(R.string.update_check_retry, true);
            } else {
                setStatusText(getString(R.string.update_title));
                setDetailText("");
                setAction(R.string.update_check, !checking);
            }
            return;
        }
        if (hasUpdate) {
            setStatusText(getString(R.string.update_available_title, displayRelease.versionName));
            String detail = buildMeta(displayRelease);
            if (lastError != null) {
                detail = detail + "\n" + lastError;
            }
            setDetailText(detail);
            hideProgress();
            setAction(R.string.update_download, true);
            return;
        }
        if (lastError != null) {
            setStatusText(getString(R.string.update_check_failed_title));
            setDetailText(lastError + "\n" + getString(R.string.update_up_to_date_detail,
                    UpdateManager.getCurrentVersionName(this)));
            hideProgress();
            setAction(R.string.update_check_retry, true);
            return;
        }
        setStatusText(getString(R.string.update_up_to_date_title));
        setDetailText(getString(R.string.update_up_to_date_detail,
                UpdateManager.getCurrentVersionName(this)));
        hideProgress();
        setAction(R.string.update_check_retry, true);
    }

    private void renderNotes() {
        if (displayRelease == null) {
            notesCard.setVisibility(View.GONE);
            return;
        }
        String notes = ReleaseNotesFormatter.format(displayRelease.body);
        if (notes.trim().isEmpty()) {
            notesCard.setVisibility(View.GONE);
            return;
        }
        notesCard.setVisibility(View.VISIBLE);
        notesLabelView.setText(hasUpdate ? R.string.update_notes_title : R.string.update_notes_latest_title);
        notesBodyView.setText(notes);
    }

    private void showDownloading(UpdateManager.DownloadState state) {
        downloadProgress.setVisibility(View.VISIBLE);
        downloadPercentView.setVisibility(View.VISIBLE);
        long total = state.totalBytes > 0 ? state.totalBytes
                : (displayRelease != null ? displayRelease.apkSize : 0L);
        if (total > 0) {
            downloadProgress.setIndeterminate(false);
            int percent = (int) Math.min(100L, Math.max(0L, state.bytesDownloaded * 100L / total));
            downloadProgress.setProgress(percent);
            downloadPercentView.setText(getString(R.string.update_progress_format, percent,
                    UpdateRelease.formatSize(state.bytesDownloaded), UpdateRelease.formatSize(total)));
        } else {
            downloadProgress.setIndeterminate(true);
            downloadPercentView.setText(getString(R.string.update_progress_unknown,
                    UpdateRelease.formatSize(state.bytesDownloaded)));
        }
        setAction(R.string.update_downloading_button, false);
    }

    private void hideProgress() {
        downloadProgress.setIndeterminate(false);
        downloadProgress.setProgress(0);
        downloadProgress.setVisibility(View.GONE);
        downloadPercentView.setVisibility(View.GONE);
    }

    private void setStatusText(String text) {
        statusTitleView.setText(text);
    }

    private void setDetailText(String text) {
        statusDetailView.setText(text);
        statusDetailView.setVisibility(text == null || text.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void setAction(int textRes, boolean enabled) {
        actionButton.setText(textRes);
        actionButton.setEnabled(enabled);
    }

    private void promptInstall() {
        File apk = manager.getDownloadedApkFile();
        if (apk == null || !apk.isFile()) {
            Toast.makeText(this, R.string.update_install_need_file, Toast.LENGTH_SHORT).show();
            renderAll();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !getPackageManager().canRequestPackageInstalls()) {
            awaitingInstallPermission = true;
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            } catch (Exception e) {
                awaitingInstallPermission = false;
                Toast.makeText(this, R.string.update_install_permission_failed, Toast.LENGTH_SHORT).show();
            }
            return;
        }
        launchInstaller(apk);
    }

    private void launchInstaller(File apkFile) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.setClipData(ClipData.newRawUri("apk", uri));
            startActivity(intent);
            manager.schedulePostInstallCleanup(this);
        } catch (Exception e) {
            Toast.makeText(this, R.string.update_install_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private static boolean stateMatches(UpdateManager.DownloadState state, UpdateRelease release) {
        return state != null && release != null && state.status != UpdateManager.IDLE
                && state.tag != null && state.tag.equals(release.tagName);
    }

    private static String buildMeta(UpdateRelease release) {
        StringBuilder builder = new StringBuilder();
        builder.append("v").append(release.versionName);
        String date = formatDate(release.publishedAt);
        if (!date.isEmpty()) {
            builder.append(" · ").append(date);
        }
        if (release.apkSize > 0) {
            builder.append(" · ").append(UpdateRelease.formatSize(release.apkSize));
        }
        return builder.toString();
    }

    private static String formatDate(String iso) {
        if (iso == null || iso.length() < 10) {
            return "";
        }
        String date = iso.substring(0, 10);
        return date.matches("\\d{4}-\\d{2}-\\d{2}") ? date : "";
    }
}