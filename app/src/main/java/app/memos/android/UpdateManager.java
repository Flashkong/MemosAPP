package app.memos.android;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class UpdateManager {
    static final int IDLE = 0;
    static final int DOWNLOADING = 1;
    static final int DOWNLOADED = 2;
    static final int FAILED = 3;

    interface CheckCallback {
        void onResult(UpdateRelease release, boolean hasUpdate, String error);
    }

    interface DownloadListener {
        void onProgress(long bytesDownloaded, long totalBytes);

        void onDownloaded(File apkFile, DownloadState state);

        void onFailed(String error, DownloadState state);
    }

    static final class DownloadState {
        final int status;
        final long bytesDownloaded;
        final long totalBytes;
        final String error;
        final File file;
        final String tag;

        DownloadState(int status, long bytesDownloaded, long totalBytes, String error, File file, String tag) {
            this.status = status;
            this.bytesDownloaded = bytesDownloaded;
            this.totalBytes = totalBytes;
            this.error = error;
            this.file = file;
            this.tag = tag;
        }

        static DownloadState idle() {
            return new DownloadState(IDLE, 0L, -1L, null, null, null);
        }
    }

    private static final String TAG = "UpdateManager";
    static final String ACTION_CLEANUP_CHECK = "app.memos.android.action.CLEANUP_CHECK";
    static final String EXTRA_CLEANUP_DEADLINE = "app.memos.android.extra.CLEANUP_DEADLINE";
    private static final long CLEANUP_FIRST_DELAY_MS = 6_000L;
    private static final long CLEANUP_RETRY_INTERVAL_MS = 8_000L;
    private static final long CLEANUP_MAX_DURATION_MS = 5 * 60_000L;
    private static final int CLEANUP_ALARM_REQUEST_CODE = 4201;
    private static final String LATEST_RELEASE_URL =
            "https://api.github.com/repos/Flashkong/MemosAPP/releases/latest";
    private static final long CACHE_MAX_AGE_MS = 5 * 60 * 1000L;
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;

    private static final Object FILE_LOCK = new Object();
    private static final Object CHECK_LOCK = new Object();
    private static volatile UpdateManager instance;

    private final Context appContext;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<CheckCallback> checkCallbacks = new ArrayList<>();
    private final List<DownloadListener> downloadListeners = new ArrayList<>();
    private boolean checkInFlight;
    private volatile UpdateRelease cachedRelease;
    private DownloadState downloadState = DownloadState.idle();

    private UpdateManager(Context context) {
        appContext = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        cachedRelease = UpdateStore.loadRelease(appContext);
        executor.execute(this::cleanupStale);
    }

    static UpdateManager get(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("context == null");
        }
        UpdateManager local = instance;
        if (local == null) {
            synchronized (UpdateManager.class) {
                local = instance;
                if (local == null) {
                    Context app = context.getApplicationContext();
                    local = new UpdateManager(app != null ? app : context);
                    instance = local;
                }
            }
        }
        return local;
    }

    UpdateRelease getCachedRelease() {
        return cachedRelease;
    }

    boolean hasUpdate() {
        UpdateRelease release = cachedRelease;
        return release != null
                && UpdateVersion.compare(getCurrentVersionName(appContext), release.versionName) < 0;
    }

    static boolean hasUpdate(Context context) {
        return context != null && get(context).hasUpdate();
    }

    static String getCurrentVersionName(Context context) {
        try {
            PackageManager packageManager = context.getPackageManager();
            PackageInfo info = packageManager.getPackageInfo(context.getPackageName(), 0);
            if (info != null && info.versionName != null && !info.versionName.trim().isEmpty()) {
                return info.versionName;
            }
        } catch (Exception ignored) {
            // Fall through to the safe default.
        }
        return "0.0.0";
    }

    void checkForUpdates(boolean force, CheckCallback callback) {
        UpdateRelease cached = cachedRelease;
        long now = System.currentTimeMillis();
        if (!force && cached != null && now - UpdateStore.getLastCheckAt(appContext) < CACHE_MAX_AGE_MS) {
            boolean has = hasUpdate();
            if (callback != null) {
                mainHandler.post(() -> callback.onResult(cached, has, null));
            }
            return;
        }
        synchronized (CHECK_LOCK) {
            if (callback != null) {
                checkCallbacks.add(callback);
            }
            if (checkInFlight) {
                return;
            }
            checkInFlight = true;
        }
        executor.execute(this::runCheck);
    }

    private void runCheck() {
        UpdateRelease release = null;
        String error = null;
        try {
            String json = fetchLatestReleaseJson();
            UpdateRelease parsed = UpdateRelease.fromJson(json);
            if (parsed == null) {
                error = "更新信息解析失败";
            } else {
                release = parsed;
                cachedRelease = parsed;
                UpdateStore.saveRelease(appContext, parsed);
                UpdateStore.saveLastCheckAt(appContext, System.currentTimeMillis());
                cleanupStale();
            }
        } catch (HttpStatusException e) {
            error = checkErrorMessage(e);
        } catch (Exception e) {
            Log.w(TAG, "Update check failed", e);
            error = "网络连接失败，请检查网络后重试";
        }

        List<CheckCallback> callbacks;
        synchronized (CHECK_LOCK) {
            checkInFlight = false;
            callbacks = new ArrayList<>(checkCallbacks);
            checkCallbacks.clear();
        }
        if (error != null) {
            release = cachedRelease;
        }
        final UpdateRelease resultRelease = release;
        final boolean resultHasUpdate = hasUpdate();
        final String resultError = error;
        mainHandler.post(() -> {
            for (CheckCallback callback : callbacks) {
                callback.onResult(resultRelease, resultHasUpdate, resultError);
            }
        });
    }

    private String fetchLatestReleaseJson() throws IOException {
        HttpURLConnection connection = openConnection(LATEST_RELEASE_URL, true, 10000, 20000);
        try {
            int code = connection.getResponseCode();
            if (code != 200) {
                throw new HttpStatusException(code);
            }
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                int total = 0;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > MAX_RESPONSE_BYTES) {
                        throw new IOException("Release response too large");
                    }
                    output.write(buffer, 0, read);
                }
                return output.toString("UTF-8");
            }
        } finally {
            connection.disconnect();
        }
    }

    private HttpURLConnection openConnection(String urlString, boolean api, int connectTimeout, int readTimeout)
            throws IOException {
        String currentUrl = urlString;
        for (int hop = 0; hop <= 5; hop++) {
            URL url = new URL(currentUrl);
            String protocol = url.getProtocol();
            if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
                throw new IOException("Unsupported protocol");
            }
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setRequestMethod("GET");
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", "MemosAndroid/" + getCurrentVersionName(appContext));
            connection.setRequestProperty("Accept", api ? "application/vnd.github+json" : "application/octet-stream");
            int code = connection.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = connection.getHeaderField("Location");
                connection.disconnect();
                if (location == null || location.trim().isEmpty()) {
                    throw new IOException("Redirect without location");
                }
                currentUrl = new URL(url, location).toString();
                continue;
            }
            return connection;
        }
        throw new IOException("Too many redirects");
    }

    private String checkErrorMessage(HttpStatusException e) {
        if (e.statusCode == 403 || e.statusCode == 429) {
            return "检查更新过于频繁，请稍后重试";
        }
        if (e.statusCode == 404) {
            return "暂时没有可用版本";
        }
        return "检查更新失败（HTTP " + e.statusCode + "）";
    }

    DownloadState getDownloadState() {
        synchronized (FILE_LOCK) {
            if (downloadState.status == IDLE && cachedRelease != null) {
                File apk = apkFileFor(cachedRelease);
                if (apk.isFile() && apk.length() > 0) {
                    downloadState = new DownloadState(DOWNLOADED, apk.length(),
                            cachedRelease.apkSize > 0 ? cachedRelease.apkSize : apk.length(),
                            null, apk, cachedRelease.tagName);
                }
            }
            return downloadState;
        }
    }

    File getDownloadedApkFile() {
        DownloadState state = getDownloadState();
        if (state.status == DOWNLOADED && state.file != null && state.file.isFile()) {
            return state.file;
        }
        return null;
    }

    void addDownloadListener(DownloadListener listener) {
        if (listener == null) {
            return;
        }
        synchronized (FILE_LOCK) {
            if (downloadState.status == DOWNLOADING && !downloadListeners.contains(listener)) {
                downloadListeners.add(listener);
            }
        }
    }

    void removeDownloadListener(DownloadListener listener) {
        if (listener == null) {
            return;
        }
        synchronized (FILE_LOCK) {
            downloadListeners.remove(listener);
        }
    }

    void startDownload(UpdateRelease release, DownloadListener callback) {
        if (release == null) {
            DownloadState failed = new DownloadState(FAILED, 0L, -1L, "更新信息无效", null, null);
            synchronized (FILE_LOCK) {
                downloadState = failed;
            }
            if (callback != null) {
                mainHandler.post(() -> callback.onFailed(failed.error, failed));
            }
            return;
        }

        File targetApk = apkFileFor(release);
        File partFile = new File(targetApk.getParentFile(), targetApk.getName() + ".part");
        File verifyFile = verificationFileFor(targetApk);
        boolean startWorker = false;
        DownloadState initialProgress = null;

        synchronized (FILE_LOCK) {
            if (downloadState.status == DOWNLOADING) {
                if (callback != null) {
                    if (!downloadListeners.contains(callback)) {
                        downloadListeners.add(callback);
                    }
                    DownloadState current = downloadState;
                    mainHandler.post(() -> callback.onProgress(current.bytesDownloaded, current.totalBytes));
                }
                return;
            }
            if (targetApk.isFile() && targetApk.length() > 0) {
                DownloadState ready = new DownloadState(DOWNLOADED, targetApk.length(),
                        release.apkSize > 0 ? release.apkSize : targetApk.length(),
                        null, targetApk, release.tagName);
                downloadState = ready;
                cachedRelease = release;
                UpdateStore.saveRelease(appContext, release);
                if (callback != null) {
                    mainHandler.post(() -> callback.onDownloaded(targetApk, ready));
                }
                return;
            }
            if (!isHttpUrl(release.apkUrl)) {
                DownloadState failed = new DownloadState(FAILED, 0L, -1L, "下载地址无效", null, release.tagName);
                downloadState = failed;
                if (callback != null) {
                    mainHandler.post(() -> callback.onFailed(failed.error, failed));
                }
                return;
            }
            if (partFile.exists()) {
                partFile.delete();
            }
            if (verifyFile.exists()) {
                verifyFile.delete();
            }
            cachedRelease = release;
            UpdateStore.saveRelease(appContext, release);
            long total = release.apkSize > 0 ? release.apkSize : -1L;
            downloadState = new DownloadState(DOWNLOADING, 0L, total, null, null, release.tagName);
            downloadListeners.clear();
            if (callback != null) {
                downloadListeners.add(callback);
            }
            initialProgress = downloadState;
            startWorker = true;
        }

        if (startWorker) {
            DownloadState progressState = initialProgress;
            if (callback != null && progressState != null) {
                mainHandler.post(() -> callback.onProgress(0L, progressState.totalBytes));
            }
            executor.execute(() -> runDownload(release, targetApk, partFile));
        }
    }

    private void runDownload(UpdateRelease release, File apkFile, File partFile) {
        long expectedSize = release.apkSize;
        long total = expectedSize > 0 ? expectedSize : -1L;
        long bytes = 0L;
        File verifyFile = verificationFileFor(apkFile);
        HttpURLConnection connection = null;
        try {
            connection = openConnection(release.apkUrl, false, 15000, 30000);
            int code = connection.getResponseCode();
            if (code != 200) {
                throw new HttpStatusException(code);
            }
            long contentLength = connection.getContentLengthLong();
            if (total <= 0 && contentLength > 0) {
                total = contentLength;
            }
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(partFile)) {
                byte[] buffer = new byte[16 * 1024];
                int read;
                long lastNotify = 0L;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                    bytes += read;
                    if (expectedSize > 0 && bytes > expectedSize) {
                        throw new DownloadValidationException("安装包大小校验失败");
                    }
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastNotify >= 200L) {
                        lastNotify = now;
                        postProgress(bytes, total);
                    }
                }
                output.flush();
            }
            postProgress(bytes, total);

            if (expectedSize > 0 && partFile.length() != expectedSize) {
                throw new DownloadValidationException("安装包大小校验失败");
            }
            if (verifyFile.exists()) {
                verifyFile.delete();
            }
            if (!partFile.renameTo(verifyFile)) {
                throw new DownloadValidationException("安装包校验失败");
            }
            verifyDigest(verifyFile, release.apkDigest);
            verifyApk(verifyFile, release);

            boolean moved;
            synchronized (FILE_LOCK) {
                if (apkFile.exists()) {
                    apkFile.delete();
                }
                moved = verifyFile.renameTo(apkFile);
                if (!moved) {
                    try {
                        Files.move(verifyFile.toPath(), apkFile.toPath(),
                                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                        moved = apkFile.isFile();
                    } catch (Exception ignored) {
                        moved = false;
                    }
                }
            }
            if (!moved) {
                throw new DownloadValidationException("保存安装包失败");
            }
            long finalTotal = expectedSize > 0 ? expectedSize : apkFile.length();
            DownloadState done = new DownloadState(DOWNLOADED, apkFile.length(), finalTotal,
                    null, apkFile, release.tagName);
            finishDownload(done, null);
        } catch (Exception e) {
            partFile.delete();
            verifyFile.delete();
            String message = downloadErrorMessage(e);
            Log.w(TAG, "Update download failed: " + release.tagName, e);
            DownloadState failed = new DownloadState(FAILED, bytes, total, message, null, release.tagName);
            finishDownload(failed, message);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void verifyDigest(File file, String digest) throws DownloadValidationException {
        if (digest == null) {
            return;
        }
        String trimmed = digest.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("sha256:")) {
            return;
        }
        String expected = lower.substring("sha256:".length()).trim();
        if (expected.isEmpty()) {
            throw new DownloadValidationException("安装包校验失败");
        }
        MessageDigest messageDigest;
        try {
            messageDigest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new DownloadValidationException("安装包校验失败");
        }
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                messageDigest.update(buffer, 0, read);
            }
        } catch (IOException e) {
            throw new DownloadValidationException("安装包校验失败");
        }
        byte[] hash = messageDigest.digest();
        StringBuilder hex = new StringBuilder(hash.length * 2);
        for (byte b : hash) {
            hex.append(String.format(Locale.ROOT, "%02x", b));
        }
        if (!hex.toString().equals(expected)) {
            throw new DownloadValidationException("安装包校验失败");
        }
    }

    private void verifyApk(File file, UpdateRelease release) throws DownloadValidationException {
        PackageInfo info;
        try {
            info = appContext.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
        } catch (Exception e) {
            info = null;
        }
        if (info == null || info.packageName == null || !info.packageName.equals(appContext.getPackageName())) {
            throw new DownloadValidationException("安装包校验失败");
        }
        String apkVersion = info.versionName == null ? "" : info.versionName.trim();
        if (apkVersion.isEmpty() || UpdateVersion.compare(apkVersion, release.versionName) != 0) {
            throw new DownloadValidationException("安装包版本不匹配");
        }
    }

    private void postProgress(long bytes, long total) {
        List<DownloadListener> listeners;
        synchronized (FILE_LOCK) {
            if (downloadState.status != DOWNLOADING) {
                return;
            }
            DownloadState current = downloadState;
            downloadState = new DownloadState(DOWNLOADING, bytes, total, null, null, current.tag);
            listeners = new ArrayList<>(downloadListeners);
        }
        mainHandler.post(() -> {
            for (DownloadListener listener : listeners) {
                listener.onProgress(bytes, total);
            }
        });
    }

    private void finishDownload(DownloadState state, String error) {
        List<DownloadListener> listeners;
        synchronized (FILE_LOCK) {
            downloadState = state;
            listeners = new ArrayList<>(downloadListeners);
            downloadListeners.clear();
        }
        mainHandler.post(() -> {
            for (DownloadListener listener : listeners) {
                if (error == null) {
                    listener.onDownloaded(state.file, state);
                } else {
                    listener.onFailed(error, state);
                }
            }
        });
    }

    private String downloadErrorMessage(Exception e) {
        if (e instanceof DownloadValidationException) {
            return e.getMessage() != null ? e.getMessage() : "安装包校验失败";
        }
        if (e instanceof HttpStatusException) {
            return "下载失败（HTTP " + ((HttpStatusException) e).statusCode + "）";
        }
        if (e instanceof IOException) {
            return "网络连接失败，请检查网络后重试";
        }
        return "下载失败，请稍后重试";
    }

    void deleteDownloadedApk() {
        synchronized (FILE_LOCK) {
            if (downloadState.status == DOWNLOADING) {
                return;
            }
            File target = downloadState.file;
            if (target == null && cachedRelease != null) {
                target = apkFileFor(cachedRelease);
            }
            if (target != null && target.isFile()) {
                target.delete();
            }
            if (cachedRelease != null) {
                File part = new File(updatesDir(), apkFileName(cachedRelease) + ".part");
                if (part.isFile()) {
                    part.delete();
                }
            }
            downloadState = DownloadState.idle();
        }
    }

    void cleanupIfInstalled(Context context) {
        if (context == null) {
            return;
        }
        UpdateRelease release = cachedRelease != null ? cachedRelease : UpdateStore.loadRelease(context);
        if (release == null) {
            return;
        }
        if (UpdateVersion.isInstalled(getCurrentVersionName(context), release.versionName)) {
            cleanupAllUpdateFiles(context);
        }
    }

    private void cleanupStale() {
        synchronized (FILE_LOCK) {
            if (downloadState.status == DOWNLOADING) {
                return;
            }
            File dir = new File(appContext.getFilesDir(), "updates");
            File[] files = dir.listFiles();
            if (files == null) {
                return;
            }
            UpdateRelease current = cachedRelease;
            String keepName = current == null ? null : apkFileName(current);
            boolean removedCurrentStateFile = false;
            for (File file : files) {
                if (!file.isFile()) {
                    continue;
                }
                if (keepName != null && file.getName().equals(keepName)) {
                    continue;
                }
                if (downloadState.file != null
                        && file.getAbsolutePath().equals(downloadState.file.getAbsolutePath())) {
                    removedCurrentStateFile = true;
                }
                file.delete();
            }
            if (removedCurrentStateFile) {
                downloadState = DownloadState.idle();
            }
        }
    }

    void schedulePostInstallCleanup(Context context) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        long deadline = SystemClock.elapsedRealtime() + CLEANUP_MAX_DURATION_MS;
        scheduleCleanupCheck(app, deadline, CLEANUP_FIRST_DELAY_MS);
    }

    static void handleCleanupCheck(Context context, Intent intent) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        UpdateRelease release = UpdateStore.loadRelease(app);
        if (release == null) {
            return;
        }
        if (UpdateVersion.isInstalled(getCurrentVersionName(app), release.versionName)) {
            cleanupAllUpdateFiles(app);
            return;
        }
        File dir = new File(app.getFilesDir(), "updates");
        File[] files = dir.listFiles();
        boolean hasPendingFile = false;
        if (files != null) {
            for (File file : files) {
                if (file.isFile()) {
                    hasPendingFile = true;
                    break;
                }
            }
        }
        if (!hasPendingFile) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long deadline = intent != null ? intent.getLongExtra(EXTRA_CLEANUP_DEADLINE, 0L) : 0L;
        if (deadline <= 0L) {
            deadline = now + CLEANUP_MAX_DURATION_MS;
        }
        if (now >= deadline) {
            return;
        }
        long delay = Math.min(CLEANUP_RETRY_INTERVAL_MS, deadline - now);
        scheduleCleanupCheck(app, deadline, delay);
    }

    private static void scheduleCleanupCheck(Context context, long deadline, long delayMs) {
        try {
            AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (alarmManager == null) {
                return;
            }
            Intent intent = new Intent(context, UpdateCleanupReceiver.class);
            intent.setAction(ACTION_CLEANUP_CHECK);
            intent.putExtra(EXTRA_CLEANUP_DEADLINE, deadline);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(
                    context, CLEANUP_ALARM_REQUEST_CODE, intent, flags);
            if (pending == null) {
                return;
            }
            alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + Math.max(0L, delayMs),
                    pending);
        } catch (RuntimeException e) {
            Log.w(TAG, "Unable to schedule post-install cleanup", e);
        }
    }

    static void cleanupAllUpdateFiles(Context context) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        File dir = new File(app.getFilesDir(), "updates");
        synchronized (FILE_LOCK) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.isFile()) {
                        file.delete();
                    }
                }
            }
            UpdateManager manager = instance;
            if (manager != null && manager.downloadState.status != DOWNLOADING) {
                manager.downloadState = DownloadState.idle();
            }
        }
    }

    private File updatesDir() {
        File dir = new File(appContext.getFilesDir(), "updates");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private File apkFileFor(UpdateRelease release) {
        return new File(updatesDir(), apkFileName(release));
    }

    private String apkFileName(UpdateRelease release) {
        return "Memos-" + sanitizeTag(release.tagName) + ".apk";
    }

    private static File verificationFileFor(File apkFile) {
        String name = apkFile.getName();
        String base = name.endsWith(".apk") ? name.substring(0, name.length() - 4) : name;
        return new File(apkFile.getParentFile(), base + ".verify.apk");
    }

    private static String sanitizeTag(String tag) {
        if (tag == null || tag.trim().isEmpty()) {
            return "update";
        }
        return tag.trim().replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static boolean isHttpUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    private static final class HttpStatusException extends IOException {
        final int statusCode;

        HttpStatusException(int statusCode) {
            super("HTTP " + statusCode);
            this.statusCode = statusCode;
        }
    }

    private static final class DownloadValidationException extends IOException {
        DownloadValidationException(String message) {
            super(message);
        }
    }
}