package io.github.nextoppowatch.app;

import android.content.Context;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.EnumMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.nextoppowatch.activator.ActivationState;
import io.github.nextoppowatch.protocol.ReleaseAsset;
import io.github.nextoppowatch.protocol.ReleaseDownload;

final class ReleaseDownloads {
    enum State { IDLE, CHECKING, QUEUED, DOWNLOADING, READY, FAILED }

    static final class Status {
        final State state;
        final int percent;
        final String detail;

        Status(State state, int percent, String detail) {
            this.state = state;
            this.percent = percent;
            this.detail = detail;
        }
    }

    private static ReleaseDownloads instance;
    private final Context appContext;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final EnumMap<ReleaseAsset, Status> statuses = new EnumMap<>(ReleaseAsset.class);
    private final EnumMap<ReleaseAsset, File> resolvedFiles = new EnumMap<>(ReleaseAsset.class);
    private final File directory;
    private final File[] searchDirs;
    private Runnable listener;
    private boolean checked;

    static ReleaseDownloads get(Context context) {
        if (instance == null) instance = new ReleaseDownloads(context.getApplicationContext());
        return instance;
    }

    @SuppressWarnings("deprecation")
    private ReleaseDownloads(Context context) {
        this.appContext = context.getApplicationContext();
        File external = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        directory = external == null ? new File(context.getFilesDir(), "downloads") : external;
        File publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        searchDirs = new File[] {
                directory,
                new File(publicDownloads, "NextOppoWatch"),
                publicDownloads
        };
        for (ReleaseAsset asset : ReleaseAsset.values()) set(asset, State.IDLE, 0, "");
    }

    void attach(Runnable observer) { listener = observer; }

    void detach(Runnable observer) {
        if (listener == observer) listener = null;
    }

    Status status(ReleaseAsset asset) { return statuses.get(asset); }

    File file(ReleaseAsset asset) {
        File resolved = resolvedFiles.get(asset);
        return resolved != null ? resolved : new File(directory, asset.fileName);
    }

    void checkExisting() {
        if (checked) return;
        checked = true;
        scanLocal();
    }

    void scanLocal() {
        for (ReleaseAsset asset : ReleaseAsset.values()) {
            State current = status(asset).state;
            if (current == State.CHECKING || current == State.QUEUED || current == State.DOWNLOADING) continue;
            set(asset, State.CHECKING, 0, "");
            executor.execute(() -> {
                File matched = ReleaseDownload.findVerified(asset, searchDirs);
                if (matched != null && asset == ReleaseAsset.MAGISK) {
                    try {
                        ActivationState.ensureMagiskCacheFromApk(appContext, matched);
                    } catch (IOException ignored) { }
                }
                handler.post(() -> {
                    if (matched != null) {
                        resolvedFiles.put(asset, matched);
                        File parent = matched.getParentFile();
                        String note = directory.equals(parent)
                                ? "已下载 · SHA-256 通过"
                                : "本地已就绪 · SHA-256 通过";
                        set(asset, State.READY, 100, note);
                    } else {
                        resolvedFiles.remove(asset);
                        set(asset, State.IDLE, 0, "");
                    }
                });
            });
        }
    }

    void fetch(ReleaseAsset asset) {
        State current = status(asset).state;
        if (current == State.CHECKING || current == State.QUEUED || current == State.DOWNLOADING) return;
        set(asset, State.QUEUED, 0, "");
        executor.execute(() -> {
            post(asset, State.DOWNLOADING, 0, "");
            try {
                ReleaseDownload.fetch(asset, directory,
                        percent -> post(asset, State.DOWNLOADING, percent, ""));
                File saved = new File(directory, asset.fileName);
                if (asset == ReleaseAsset.MAGISK) {
                    try {
                        ActivationState.ensureMagiskCacheFromApk(appContext, saved);
                    } catch (IOException ignored) { }
                }
                handler.post(() -> {
                    resolvedFiles.put(asset, saved);
                    set(asset, State.READY, 100, "已下载 · SHA-256 通过");
                });
            } catch (IOException failure) {
                post(asset, State.FAILED, 0, describe(failure));
            }
        });
    }

    private static String describe(IOException failure) {
        if (failure instanceof UnknownHostException) return "手表无法访问 GitHub，可放到 /sdcard/Download 后点扫描";
        if (failure instanceof SocketTimeoutException) return "连接 GitHub 超时，可放到 /sdcard/Download 后点扫描";
        String detail = failure.getMessage();
        if (detail != null && (detail.startsWith("GitHub") || detail.startsWith("文件")
                || detail.startsWith("SHA-256") || detail.startsWith("下载"))) return detail;
        return "下载未完成，可检查网络或放到 /sdcard/Download 后扫描";
    }

    private void post(ReleaseAsset asset, State state, int percent, String detail) {
        handler.post(() -> set(asset, state, percent, detail));
    }

    private void set(ReleaseAsset asset, State state, int percent, String detail) {
        statuses.put(asset, new Status(state, percent, detail));
        if (listener != null) listener.run();
    }
}
