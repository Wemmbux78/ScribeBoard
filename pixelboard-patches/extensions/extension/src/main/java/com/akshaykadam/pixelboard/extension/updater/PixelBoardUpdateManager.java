/**
 * PixelBoard - Gboard Enhancement Mod
 *
 * Maintained and customized by Akshay Kadam (@Akshayykadam)
 * Repository: https://github.com/Wemmbux78/ScribeBoard
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.updater;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StrictMode;
import android.provider.Settings;
import android.util.Log;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.List;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

import com.akshaykadam.pixelboard.extension.R;
import com.akshaykadam.pixelboard.extension.settings.GboardSettingsText;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages GitHub release update checking, release notes parsing, and APK download/install flows.
 */
public final class PixelBoardUpdateManager {
    private static final String TAG = "PixelBoardUpdate";

    public static final String GITHUB_REPO_API =
            "https://api.github.com/repos/Wemmbux78/ScribeBoard/releases/latest";
    public static final String GITHUB_REPO_RELEASES_WEB =
            "https://github.com/Wemmbux78/ScribeBoard/releases";

    private static final String PREF_NAME = "pixelboard_updates";
    private static final String PREF_KEY_AUTO_CHECK = "auto_check_updates";
    private static final String PREF_KEY_LAST_CHECK_TIME = "last_check_timestamp";
    private static final String PREF_KEY_CACHED_VERSION = "cached_version";
    private static final String PREF_KEY_CACHED_TITLE = "cached_title";
    private static final String PREF_KEY_CACHED_CHANGELOG = "cached_changelog";
    private static final String PREF_KEY_CACHED_APK_URL = "cached_apk_url";
    private static final String PREF_KEY_CACHED_APK_NAME = "cached_apk_name";
    private static final String PREF_KEY_CACHED_APK_SIZE = "cached_apk_size";
    private static final String PREF_KEY_CACHED_HTML_URL = "cached_html_url";
    private static final String PREF_KEY_CACHED_PUBLISHED_AT = "cached_published_at";
    private static final String PREF_KEY_ACTIVE_DOWNLOAD_ID = "active_download_id";
    private static final String PREF_KEY_SKIPPED_VERSION = "skipped_release_version";

    public enum Status {
        IDLE,
        CHECKING,
        UPDATE_AVAILABLE,
        UP_TO_DATE,
        DOWNLOADING,
        DOWNLOAD_COMPLETED,
        ERROR
    }

    public interface UpdateCallback {
        void onUpdateResult(Status status, ReleaseInfo releaseInfo, String message);
    }

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "PixelBoardUpdateChecker");
        thread.setDaemon(true);
        return thread;
    });

    private static void postToMain(Runnable runnable) {
        if (runnable == null) {
            return;
        }
        try {
            Looper mainLooper = Looper.getMainLooper();
            if (mainLooper != null) {
                new Handler(mainLooper).post(runnable);
                return;
            }
        } catch (Throwable ignored) {
        }
        runnable.run();
    }

    private static volatile PixelBoardUpdateManager instance;

    private Status currentStatus = Status.IDLE;
    private ReleaseInfo currentReleaseInfo;
    private String lastErrorMessage = "";
    private BroadcastReceiver downloadReceiver;
    private volatile int downloadProgressPercent = -1;
    private volatile long downloadedBytes = 0L;
    private final CopyOnWriteArraySet<Runnable> stateListeners = new CopyOnWriteArraySet<Runnable>();
    private static volatile String lastAutoPromptedVersion = "";
    private volatile long totalBytes = 0L;

    private PixelBoardUpdateManager() {
    }

    public static PixelBoardUpdateManager getInstance() {
        if (instance == null) {
            synchronized (PixelBoardUpdateManager.class) {
                if (instance == null) {
                    instance = new PixelBoardUpdateManager();
                }
            }
        }
        return instance;
    }

    public Status getCurrentStatus() {
        return currentStatus;
    }

    void setCurrentStatusForTest(Status status) {
        this.currentStatus = status;
    }

    public ReleaseInfo getCurrentReleaseInfo() {
        return currentReleaseInfo;
    }

    public String getLastErrorMessage() {
        return lastErrorMessage;
    }

    private Uri lastDownloadedApkUri;

    public Uri getLastDownloadedApkUri() {
        return lastDownloadedApkUri;
    }

    public void setLastDownloadedApkUri(Uri uri) {
        this.lastDownloadedApkUri = uri;
    }

    public int getDownloadProgressPercent() {
        return downloadProgressPercent;
    }

    public long getDownloadedBytes() {
        return downloadedBytes;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public static SharedPreferences preferences(Context context) {
        if (context == null) {
            return null;
        }
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isAutoCheckEnabled(Context context) {
        SharedPreferences prefs = preferences(context);
        return prefs == null || prefs.getBoolean(PREF_KEY_AUTO_CHECK, true);
    }

    public static void setAutoCheckEnabled(Context context, boolean enabled) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putBoolean(PREF_KEY_AUTO_CHECK, enabled).apply();
        }
    }

    public static String getSkippedVersion(Context context) {
        SharedPreferences prefs = preferences(context);
        if (prefs == null) return "";
        String val = prefs.getString(PREF_KEY_SKIPPED_VERSION, "");
        return val != null ? val : "";
    }

    public static void setSkippedVersion(Context context, String version) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putString(PREF_KEY_SKIPPED_VERSION, ReleaseInfo.cleanVersion(version)).apply();
        }
    }

    public static boolean isVersionSkipped(Context context, String version) {
        String clean = ReleaseInfo.cleanVersion(version);
        return !clean.isEmpty() && clean.equals(getSkippedVersion(context));
    }

    public void addStateListener(Runnable listener) {
        if (listener != null) {
            stateListeners.add(listener);
        }
    }

    public void removeStateListener(Runnable listener) {
        if (listener != null) {
            stateListeners.remove(listener);
        }
    }

    private void notifyStateListeners(Runnable primaryCallback) {
        postToMain(() -> {
            if (primaryCallback != null) {
                try {
                    primaryCallback.run();
                } catch (Throwable ignored) {
                }
            }
            for (Runnable listener : stateListeners) {
                try {
                    listener.run();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static boolean hasAutoPromptedForVersion(String version) {
        String clean = ReleaseInfo.cleanVersion(version);
        return !clean.isEmpty() && clean.equals(lastAutoPromptedVersion);
    }

    public static void markAutoPromptedForVersion(String version) {
        String clean = ReleaseInfo.cleanVersion(version);
        if (!clean.isEmpty()) {
            lastAutoPromptedVersion = clean;
        }
    }

    public boolean isDownloadActiveOrReady() {
        return currentStatus == Status.DOWNLOADING || currentStatus == Status.DOWNLOAD_COMPLETED;
    }

    public static long getLastCheckTime(Context context) {
        SharedPreferences prefs = preferences(context);
        return prefs != null ? prefs.getLong(PREF_KEY_LAST_CHECK_TIME, 0L) : 0L;
    }

    /**
     * Loads the last cached release info from disk so the UI displays instantly without waiting.
     */
    public ReleaseInfo getCachedReleaseInfo(Context context) {
        if (currentReleaseInfo != null) {
            return currentReleaseInfo;
        }
        SharedPreferences prefs = preferences(context);
        if (prefs == null || !prefs.contains(PREF_KEY_CACHED_VERSION)) {
            return null;
        }
        String version = prefs.getString(PREF_KEY_CACHED_VERSION, "");
        if (version.isEmpty()) {
            return null;
        }
        ReleaseInfo cached = new ReleaseInfo(
                version,
                prefs.getString(PREF_KEY_CACHED_TITLE, ""),
                prefs.getString(PREF_KEY_CACHED_CHANGELOG, ""),
                prefs.getString(PREF_KEY_CACHED_PUBLISHED_AT, ""),
                prefs.getString(PREF_KEY_CACHED_HTML_URL, ""),
                prefs.getString(PREF_KEY_CACHED_APK_URL, ""),
                prefs.getString(PREF_KEY_CACHED_APK_NAME, ""),
                prefs.getLong(PREF_KEY_CACHED_APK_SIZE, 0L));
        currentReleaseInfo = cached;
        return cached;
    }

    /**
     * Checks GitHub for the latest release asynchronously.
     */
    public void checkForUpdates(Context context, String installedVersion, UpdateCallback callback) {
        currentStatus = Status.CHECKING;
        lastErrorMessage = "";
        if (callback != null) {
            callback.onUpdateResult(Status.CHECKING, currentReleaseInfo, null);
        }

        EXECUTOR.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(GITHUB_REPO_API);
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setRequestProperty("Accept", "application/vnd.github.v3+json");
                connection.setRequestProperty("User-Agent", "ScribeBoard-Android-App");
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(15000);

                int responseCode = connection.getResponseCode();
                if (responseCode != HttpURLConnection.HTTP_OK) {
                    throw new IllegalStateException("GitHub API returned HTTP " + responseCode);
                }

                InputStream in = connection.getInputStream();
                BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                StringBuilder response = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    response.append(line).append('\n');
                }
                reader.close();

                JSONObject releaseJson = new JSONObject(response.toString());
                String tagName = releaseJson.optString("tag_name", "");
                String name = releaseJson.optString("name", "");
                String body = releaseJson.optString("body", "");
                String publishedAt = releaseJson.optString("published_at", "");
                String htmlUrl = releaseJson.optString("html_url", GITHUB_REPO_RELEASES_WEB);

                String apkDownloadUrl = "";
                String apkFileName = "";
                long apkSizeBytes = 0L;

                JSONArray assets = releaseJson.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.optJSONObject(i);
                        if (asset == null) {
                            continue;
                        }
                        String assetName = asset.optString("name", "");
                        if (assetName.endsWith(".apk")) {
                            apkDownloadUrl = asset.optString("browser_download_url", "");
                            apkFileName = assetName;
                            apkSizeBytes = asset.optLong("size", 0L);
                            break;
                        }
                    }
                }

                ReleaseInfo releaseInfo = new ReleaseInfo(
                        tagName,
                        name,
                        body,
                        publishedAt,
                        htmlUrl,
                        apkDownloadUrl,
                        apkFileName,
                        apkSizeBytes);

                currentReleaseInfo = releaseInfo;
                saveToCache(context, releaseInfo);

                boolean isNewer = releaseInfo.isNewerThan(installedVersion);
                currentStatus = isNewer ? Status.UPDATE_AVAILABLE : Status.UP_TO_DATE;

                postToMain(() -> {
                    if (callback != null) {
                        callback.onUpdateResult(currentStatus, releaseInfo, null);
                    }
                });

            } catch (Throwable throwable) {
                Log.w(TAG, "Update check failed", throwable);
                currentStatus = Status.ERROR;
                lastErrorMessage = throwable.getMessage() != null ? throwable.getMessage() : "Network error";
                postToMain(() -> {
                    if (callback != null) {
                        callback.onUpdateResult(Status.ERROR, currentReleaseInfo, lastErrorMessage);
                    }
                });
            } finally {
                if (connection != null) {
                    try {
                        connection.disconnect();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
    }

    private void saveToCache(Context context, ReleaseInfo releaseInfo) {
        SharedPreferences prefs = preferences(context);
        if (prefs == null || releaseInfo == null) {
            return;
        }
        prefs.edit()
                .putLong(PREF_KEY_LAST_CHECK_TIME, System.currentTimeMillis())
                .putString(PREF_KEY_CACHED_VERSION, releaseInfo.getVersion())
                .putString(PREF_KEY_CACHED_TITLE, releaseInfo.getTitle())
                .putString(PREF_KEY_CACHED_CHANGELOG, releaseInfo.getChangelog())
                .putString(PREF_KEY_CACHED_HTML_URL, releaseInfo.getHtmlUrl())
                .putString(PREF_KEY_CACHED_APK_URL, releaseInfo.getApkDownloadUrl())
                .putString(PREF_KEY_CACHED_APK_NAME, releaseInfo.getApkFileName())
                .putLong(PREF_KEY_CACHED_APK_SIZE, releaseInfo.getApkSizeBytes())
                .putString(PREF_KEY_CACHED_PUBLISHED_AT, releaseInfo.getPublishedAt())
                .apply();
    }

    /**
     * Downloads the release APK using Android DownloadManager and initiates package installation on completion.
     */
    public void downloadAndInstall(Activity activity, ReleaseInfo releaseInfo, Runnable onStateChanged) {
        if (activity == null || releaseInfo == null) {
            return;
        }
        if (!releaseInfo.hasApkAsset()) {
            openReleasePage(activity, releaseInfo.getHtmlUrl());
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !activity.getPackageManager().canRequestPackageInstalls()) {
            if (!activity.isFinishing()) {
                new AlertDialog.Builder(activity)
                        .setTitle("Allow App Updates")
                        .setMessage("To install ScribeBoard updates directly inside the app, enable 'Allow from this source' once in Android Settings, then tap Install again.")
                        .setPositiveButton("Open Settings", (d, w) -> {
                            Intent settingsIntent = new Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            settingsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            activity.startActivity(settingsIntent);
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            }
            return;
        }

        DownloadManager downloadManager = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
        if (downloadManager == null) {
            openReleasePage(activity, releaseInfo.getApkDownloadUrl());
            return;
        }

        try {
            Uri downloadUri = Uri.parse(releaseInfo.getApkDownloadUrl());
            DownloadManager.Request request = new DownloadManager.Request(downloadUri);
            request.setTitle(GboardSettingsText.format(
                    activity, R.string.gboard_patches_update_notif_title, releaseInfo.getVersion()));
            request.setDescription(GboardSettingsText.get(
                    activity, R.string.gboard_patches_update_notif_desc));
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, releaseInfo.getApkFileName());
            request.setMimeType("application/vnd.android.package-archive");

            long downloadId = downloadManager.enqueue(request);

            SharedPreferences prefs = preferences(activity);
            if (prefs != null) {
                prefs.edit().putLong(PREF_KEY_ACTIVE_DOWNLOAD_ID, downloadId).apply();
            }

            currentStatus = Status.DOWNLOADING;
            downloadProgressPercent = 0;
            downloadedBytes = 0L;
            totalBytes = releaseInfo.getApkSizeBytes();
            Toast.makeText(
                    activity,
                    GboardSettingsText.format(
                            activity, R.string.gboard_patches_update_toast_downloading, releaseInfo.getVersion()),
                    Toast.LENGTH_SHORT).show();
            notifyStateListeners(onStateChanged);

            Context appContext = activity.getApplicationContext();
            AtomicBoolean installTriggered = new AtomicBoolean(false);
            registerDownloadReceiver(appContext, downloadId, installTriggered, onStateChanged);
            startProgressPolling(appContext, downloadManager, downloadId, installTriggered, onStateChanged);

        } catch (Throwable throwable) {
            Log.w(TAG, "Failed to enqueue APK download", throwable);
            Toast.makeText(
                    activity,
                    GboardSettingsText.format(
                            activity, R.string.gboard_patches_update_toast_download_failed,
                            throwable.getMessage()),
                    Toast.LENGTH_LONG).show();
            openReleasePage(activity, releaseInfo.getApkDownloadUrl());
        }
    }

    private void registerDownloadReceiver(Context appContext, long targetDownloadId, AtomicBoolean installTriggered, Runnable onStateChanged) {
        if (downloadReceiver != null) {
            try {
                appContext.unregisterReceiver(downloadReceiver);
            } catch (Throwable ignored) {
            }
            downloadReceiver = null;
        }

        downloadReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null || !DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) {
                    return;
                }
                long completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
                if (completedId != targetDownloadId) {
                    return;
                }

                DownloadManager downloadManager = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
                if (downloadManager == null) {
                    return;
                }

                DownloadManager.Query query = new DownloadManager.Query();
                query.setFilterById(targetDownloadId);
                try (Cursor cursor = downloadManager.query(query)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                        int status = cursor.getInt(statusIndex);

                        if (status == DownloadManager.STATUS_SUCCESSFUL) {
                            Uri apkUri = downloadManager.getUriForDownloadedFile(targetDownloadId);
                            currentStatus = Status.DOWNLOAD_COMPLETED;
                            lastDownloadedApkUri = apkUri;
                            notifyStateListeners(onStateChanged);
                            if (apkUri != null && installTriggered.compareAndSet(false, true)) {
                                promptInstallApk(context, apkUri);
                            }
                        } else if (status == DownloadManager.STATUS_FAILED) {
                            currentStatus = Status.ERROR;
                            lastErrorMessage = "Download failed";
                            notifyStateListeners(onStateChanged);
                        }
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "Failed to inspect completed download", t);
                } finally {
                    try {
                        appContext.unregisterReceiver(this);
                    } catch (Throwable ignored) {
                    }
                    downloadReceiver = null;
                }
            }
        };

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(
                    downloadReceiver,
                    new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                    Context.RECEIVER_EXPORTED);
        } else {
            appContext.registerReceiver(
                    downloadReceiver,
                    new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE));
        }
    }

    private void startProgressPolling(
            Context appContext,
            DownloadManager downloadManager,
            long targetDownloadId,
            AtomicBoolean installTriggered,
            Runnable onStateChanged) {
        Looper mainLooper = Looper.getMainLooper();
        if (mainLooper == null || downloadManager == null) {
            return;
        }
        Handler handler = new Handler(mainLooper);
        Runnable poller = new Runnable() {
            @Override
            public void run() {
                if (currentStatus != Status.DOWNLOADING) {
                    return;
                }
                DownloadManager.Query query = new DownloadManager.Query();
                query.setFilterById(targetDownloadId);
                try (Cursor cursor = downloadManager.query(query)) {
                    if (cursor != null && cursor.moveToFirst()) {
                        int bytesIdx = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                        int totalIdx = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
                        int statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);

                        long bytes = bytesIdx >= 0 ? cursor.getLong(bytesIdx) : 0L;
                        long total = totalIdx >= 0 ? cursor.getLong(totalIdx) : 0L;
                        int dmStatus = statusIdx >= 0 ? cursor.getInt(statusIdx) : 0;

                        if (total <= 0L && currentReleaseInfo != null) {
                            total = currentReleaseInfo.getApkSizeBytes();
                        }
                        int pct = total > 0L ? (int) Math.min(100L, (bytes * 100L) / total) : -1;
                        boolean changed = pct != downloadProgressPercent || bytes != downloadedBytes;
                        downloadedBytes = bytes;
                        totalBytes = total;
                        downloadProgressPercent = pct;

                        if (dmStatus == DownloadManager.STATUS_SUCCESSFUL) {
                            downloadProgressPercent = 100;
                            Uri apkUri = downloadManager.getUriForDownloadedFile(targetDownloadId);
                            currentStatus = Status.DOWNLOAD_COMPLETED;
                            lastDownloadedApkUri = apkUri;
                            notifyStateListeners(onStateChanged);
                            if (apkUri != null && installTriggered.compareAndSet(false, true)) {
                                promptInstallApk(appContext, apkUri);
                            }
                            return;
                        } else if (dmStatus == DownloadManager.STATUS_FAILED) {
                            currentStatus = Status.ERROR;
                            lastErrorMessage = "Download failed";
                            notifyStateListeners(onStateChanged);
                            return;
                        }
                        if (changed) {
                            notifyStateListeners(onStateChanged);
                        }
                    }
                } catch (Throwable ignored) {
                }
                if (currentStatus == Status.DOWNLOADING) {
                    handler.postDelayed(this, 500L);
                }
            }
        };
        handler.postDelayed(poller, 500L);
    }

    /**
     * Launches package installer intent for the downloaded APK file URI.
     */
    public static void promptInstallApk(Context context, Uri apkUri) {
        if (context == null || apkUri == null) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.getPackageManager().canRequestPackageInstalls()) {
                if (context instanceof Activity activity && !activity.isFinishing()) {
                    new AlertDialog.Builder(activity)
                            .setTitle(GboardSettingsText.get(
                                    activity, R.string.gboard_patches_update_perm_title))
                            .setMessage(GboardSettingsText.get(
                                    activity, R.string.gboard_patches_update_perm_message))
                            .setPositiveButton(
                                    GboardSettingsText.get(
                                            activity, R.string.gboard_patches_update_perm_settings),
                                    (dialog, which) -> {
                                Intent settingsIntent = new Intent(
                                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                        Uri.parse("package:" + context.getPackageName()));
                                settingsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                context.startActivity(settingsIntent);
                            })
                            .setNegativeButton(
                                    GboardSettingsText.get(
                                            activity, R.string.gboard_patches_dialog_cancel),
                                    null)
                            .show();
                    return;
                }
            }
        }

        try {
            Intent installIntent = new Intent(Intent.ACTION_VIEW);
            installIntent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(installIntent);
        } catch (Throwable throwable) {
            Log.w(TAG, "Failed to trigger APK install intent", throwable);
            Toast.makeText(
                    context,
                    GboardSettingsText.format(
                            context, R.string.gboard_patches_update_toast_installer_error,
                            throwable.getMessage()),
                    Toast.LENGTH_LONG).show();
        }
    }

    public static void openReleasePage(Context context, String url) {
        if (context == null) {
            return;
        }
        String targetUrl = (url != null && !url.isEmpty()) ? url : GITHUB_REPO_RELEASES_WEB;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Throwable throwable) {
            Log.w(TAG, "Failed to open release URL: " + targetUrl, throwable);
        }
    }

    /**
     * Shows a LastWave-style in-app update dialog:
     * - Version badge + changelog
     * - Big centered Install button (downloads APK with live % progress & opens Android Update popup)
     * - Two secondary options below: "Install from GitHub" and "Skip this version"
     */
    public void showLastWaveUpdateDialog(Activity activity, ReleaseInfo releaseInfo,
            String installedVersion, Runnable onDismissCallback) {
        showLastWaveUpdateDialog(activity, releaseInfo, installedVersion, null, onDismissCallback);
    }

    public void showLastWaveUpdateDialog(Activity activity, ReleaseInfo releaseInfo,
            String installedVersion, Runnable onDownloadStarted, Runnable onDismissCallback) {
        if (activity == null || activity.isFinishing() || releaseInfo == null) {
            return;
        }
        // Never show the popup while a download is already running!
        if (currentStatus == Status.DOWNLOADING) {
            if (onDownloadStarted != null) {
                onDownloadStarted.run();
            }
            return;
        }
        markAutoPromptedForVersion(releaseInfo.getVersion());

        float d = activity.getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF14161A);
        int pad = Math.round(20f * d);
        root.setPadding(pad, Math.round(18f * d), pad, Math.round(18f * d));

        TextView badge = new TextView(activity);
        badge.setText("NEW UPDATE AVAILABLE");
        badge.setTextColor(0xFF60A5FA);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(badge);

        TextView title = new TextView(activity);
        title.setText("ScribeBoard v" + releaseInfo.getVersion());
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, Math.round(4f * d), 0, Math.round(4f * d));
        root.addView(title);

        String size = releaseInfo.getFormattedFileSize();
        String metaText = "v" + ReleaseInfo.cleanVersion(installedVersion)
                + "  \u2192  v" + releaseInfo.getVersion()
                + (size.isEmpty() ? "" : ("  \u2022  " + size));
        TextView meta = new TextView(activity);
        meta.setText(metaText);
        meta.setTextColor(0xFF9CA3AF);
        meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        meta.setPadding(0, 0, 0, Math.round(12f * d));
        root.addView(meta);

        List<String> highlights = releaseInfo.getChangelogHighlights();
        if (!highlights.isEmpty()) {
            ScrollView notesScroll = new ScrollView(activity);
            LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Math.round(130f * d));
            scrollLp.bottomMargin = Math.round(16f * d);
            notesScroll.setLayoutParams(scrollLp);

            LinearLayout notesBox = new LinearLayout(activity);
            notesBox.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable boxBg = new GradientDrawable();
            boxBg.setColor(0xFF1D2026);
            boxBg.setCornerRadius(14f * d);
            notesBox.setBackground(boxBg);
            int np = Math.round(12f * d);
            notesBox.setPadding(np, np, np, np);

            for (String item : highlights) {
                TextView line = new TextView(activity);
                line.setText("\u2022 " + item);
                line.setTextColor(0xFFE5E7EB);
                line.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                line.setPadding(0, Math.round(3f * d), 0, Math.round(3f * d));
                notesBox.addView(line);
            }
            notesScroll.addView(notesBox);
            root.addView(notesScroll);
        }

        final TextView installBtn = new TextView(activity);
        installBtn.setText(currentStatus == Status.DOWNLOAD_COMPLETED && lastDownloadedApkUri != null
                ? "Tap to Update" : "Install Update");
        installBtn.setTextColor(Color.WHITE);
        installBtn.setGravity(Gravity.CENTER);
        installBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        installBtn.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable primaryBg = new GradientDrawable();
        primaryBg.setColor(0xFF2563EB);
        primaryBg.setCornerRadius(24f * d);
        installBtn.setBackground(primaryBg);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(50f * d));
        btnLp.bottomMargin = Math.round(12f * d);
        installBtn.setLayoutParams(btnLp);
        root.addView(installBtn);

        LinearLayout secondaryRow = new LinearLayout(activity);
        secondaryRow.setOrientation(LinearLayout.HORIZONTAL);
        secondaryRow.setGravity(Gravity.CENTER);

        TextView githubBtn = new TextView(activity);
        githubBtn.setText("Install from GitHub");
        githubBtn.setTextColor(0xFFD1D5DB);
        githubBtn.setGravity(Gravity.CENTER);
        githubBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        githubBtn.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable secBg1 = new GradientDrawable();
        secBg1.setColor(0xFF22262E);
        secBg1.setCornerRadius(18f * d);
        githubBtn.setBackground(secBg1);
        LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(0, Math.round(42f * d), 1f);
        gLp.rightMargin = Math.round(6f * d);
        githubBtn.setLayoutParams(gLp);
        secondaryRow.addView(githubBtn);

        TextView skipBtn = new TextView(activity);
        skipBtn.setText("Skip this version");
        skipBtn.setTextColor(0xFF9CA3AF);
        skipBtn.setGravity(Gravity.CENTER);
        skipBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        GradientDrawable secBg2 = new GradientDrawable();
        secBg2.setColor(0xFF1C1F26);
        secBg2.setCornerRadius(18f * d);
        skipBtn.setBackground(secBg2);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(0, Math.round(42f * d), 1f);
        sLp.leftMargin = Math.round(6f * d);
        skipBtn.setLayoutParams(sLp);
        secondaryRow.addView(skipBtn);

        root.addView(secondaryRow);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(root)
                .setCancelable(true)
                .create();
        // Accidental taps outside the dialog will NEVER close it (only Back, Skip, GitHub, or Install)
        dialog.setCanceledOnTouchOutside(false);

        installBtn.setOnClickListener(v -> {
            if (currentStatus == Status.DOWNLOADING) {
                dialog.dismiss();
                if (onDownloadStarted != null) onDownloadStarted.run();
                return;
            }
            if (currentStatus == Status.DOWNLOAD_COMPLETED && lastDownloadedApkUri != null) {
                dialog.dismiss();
                promptInstallApk(activity, lastDownloadedApkUri);
                return;
            }
            downloadAndInstall(activity, releaseInfo, null);
            if (currentStatus == Status.DOWNLOADING) {
                // Close popup immediately & hand off cleanly to live-updating upper Updates bar!
                dialog.dismiss();
                if (onDownloadStarted != null) {
                    onDownloadStarted.run();
                }
            }
        });

        githubBtn.setOnClickListener(v -> {
            dialog.dismiss();
            openReleasePage(activity, releaseInfo.getHtmlUrl());
        });

        skipBtn.setOnClickListener(v -> {
            setSkippedVersion(activity, releaseInfo.getVersion());
            Toast.makeText(activity, "Skipped v" + releaseInfo.getVersion(), Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });

        dialog.setOnDismissListener(d2 -> {
            if (onDismissCallback != null) {
                onDismissCallback.run();
            }
        });
        dialog.show();
    }
}
