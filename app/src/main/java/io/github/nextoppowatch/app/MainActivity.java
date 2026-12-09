package io.github.nextoppowatch.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.nextoppowatch.backend.DeviceCompatibility;
import io.github.nextoppowatch.backend.RuntimeEnvironment;
import io.github.nextoppowatch.protocol.ReleaseAsset;
import io.github.nextoppowatch.protocol.RuntimeStatus;
import io.github.oww211.watchfacemanager.WatchfacePanel;

import static io.github.nextoppowatch.app.WatchStyle.*;

public final class MainActivity extends Activity {
    private static final String TAPROOT = "io.github.oww211.taproot";
    private static final String LAUNCHER = "com.heytap.wearable.launcher";
    private static final int REQ_STORAGE = 401;
    private static final String[] TABS = {"启动", "桌面", "调优", "表盘", "资源"};
    private static final String PREFS = "runtime";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Runnable poll = () -> refresh(false);
    private final Runnable desktopPoll = () -> readDesktop(null, true);
    private final Runnable[] pages = new Runnable[TABS.length];
    private final Button[] tabButtons = new Button[TABS.length];
    private final ScrollView[] scrolls = new ScrollView[TABS.length];
    private final int[] pendingScrolls = new int[TABS.length];
    private final String[] tuneDestinations = {"display", "wireless", "notifications", "background", "trim", "charging", "settings", "diagnostics"};
    private final String[] cachedTuneSummaries = new String[8];
    private final Runnable downloadObserver = () -> {
        if (this.tab == 4 && pages[4] != null) pages[4].run();
    };
    private Runnable updatePage = () -> {};
    private Runnable applyTuneSummaries = () -> {};
    private Runnable deferredTabTask;
    private RuntimeEnvironment environment;
    private ReleaseDownloads downloads;
    private RuntimeStatus status;
    private JSONObject desktopStatus;
    private String desktopError = "";
    private boolean desktopReading;
    private long desktopRequestedAt;
    private boolean startupCheckedThisSession;
    private boolean desktopCheckedThisSession;
    private boolean cachedHasSu;
    private boolean hasSuChecked;
    private boolean checkedPrefLoaded;
    private boolean checkedPrefValue;
    private long cachedLauncherVersion = -2;
    private String cachedHomeLabel = "";
    private boolean desktopMetaLoaded;
    private boolean cachedTapRootInstalled;
    private boolean cachedVectorInstalled;
    private boolean resourcesMetaLoaded;
    private WatchPager pager;
    private WatchfacePanel watchfaces;
    private HorizontalScrollView tabs;
    private CollapsingTabs collapsingTabs;
    private LinearLayout content;
    private int tab;
    private int styledTab = -1;
    private boolean visible;
    private boolean busy;
    private boolean startingVector;
    private boolean deployingVector;
    private boolean waitingForTapRoot;
    private float crownDistance;
    private String message = "";
    private String runtimeError = "";
    private String deployMessage = "";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        environment = new RuntimeEnvironment(this);
        downloads = ReleaseDownloads.get(this);
        if (state != null) {
            tab = state.getInt("tab");
            waitingForTapRoot = state.getBoolean("waitingForTapRoot");
        }
        if (state == null && "watchfaces".equals(getIntent().getStringExtra("page"))) tab = 3;
        render(state);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if ("watchfaces".equals(intent.getStringExtra("page"))) pager.select(3);
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        downloads.attach(downloadObserver);
        loadFastMetadataAsync(tab, true, true);
    }

    @Override protected void onPause() {
        visible = false;
        downloads.detach(downloadObserver);
        cancelDeferredTabTask();
        handler.removeCallbacks(poll);
        handler.removeCallbacks(desktopPoll);
        collapsingTabs.stop();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("tab", tab);
        out.putBoolean("tabs_collapsed", collapsingTabs.isCollapsed());
        out.putBoolean("waitingForTapRoot", waitingForTapRoot);
        for (int i = 0; i < scrolls.length; i++) {
            out.putInt("scroll_" + i, Math.max(scrolls[i].getScrollY(), pendingScrolls[i]));
        }
        watchfaces.saveState(out);
        super.onSaveInstanceState(out);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        worker.shutdownNow();
        ioExecutor.shutdownNow();
        watchfaces.close();
        super.onDestroy();
    }

    private void cancelDeferredTabTask() {
        if (deferredTabTask != null) {
            handler.removeCallbacks(deferredTabTask);
            deferredTabTask = null;
        }
    }

    private void scheduleTabAutoRefresh(long delayMs) {
        cancelDeferredTabTask();
        final int targetTab = tab;
        deferredTabTask = () -> {
            deferredTabTask = null;
            if (!visible || isDestroyed() || tab != targetTab) return;
            if (targetTab == 0) {
                boolean shouldCheck = waitingForTapRoot || isActivationRunning()
                        || (!startupCheckedThisSession && checkedPrefValue && status == null);
                if (shouldCheck) {
                    waitingForTapRoot = false;
                    startupCheckedThisSession = true;
                    refresh(false);
                }
            } else if (targetTab == 1) {
                if (desktopSwitchRunning() || (!desktopCheckedThisSession && cachedHasSu && desktopStatus == null)) {
                    desktopCheckedThisSession = true;
                    readDesktop(null, false);
                }
            } else if (targetTab == 3) {
                watchfaces.refreshWhenSelected();
            } else if (targetTab == 4) {
                downloads.checkExisting();
            }
        };
        handler.postDelayed(deferredTabTask, delayMs);
    }

    private void loadFastMetadataAsync(int targetTab, boolean includeSuAndPrefs, boolean scheduleAutoRefresh) {
        if (ioExecutor.isShutdown()) return;
        ioExecutor.execute(() -> {
            boolean su = includeSuAndPrefs ? environment.hasSu() : cachedHasSu;
            boolean checked = checkedPrefValue;
            boolean checkedLoaded = checkedPrefLoaded;
            if (includeSuAndPrefs && !checkedLoaded) {
                checked = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("checked", false);
                checkedLoaded = true;
            }
            long launcherVersion = cachedLauncherVersion;
            String homeLabel = cachedHomeLabel;
            boolean loadedDesktop = false;
            if (targetTab == 1) {
                launcherVersion = packageVersion(LAUNCHER);
                Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
                ResolveInfo found = getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
                homeLabel = found == null ? "暂不可读" : found.loadLabel(getPackageManager()).toString();
                loadedDesktop = true;
            }
            String[] summaries = null;
            if (targetTab == 2 || includeSuAndPrefs) {
                summaries = new String[tuneDestinations.length];
                for (int i = 0; i < tuneDestinations.length; i++) {
                    summaries[i] = io.github.oww211.betteroppowatch.MainActivity.pageSummary(this, tuneDestinations[i]);
                }
            }
            boolean tapRootInstalled = cachedTapRootInstalled;
            boolean vectorInstalled = cachedVectorInstalled;
            boolean loadedResources = false;
            if (targetTab == 4) {
                tapRootInstalled = packageVersion(TAPROOT) >= 0;
                vectorInstalled = packageVersion("org.matrix.vector.manager") >= 0;
                loadedResources = true;
            }

            final boolean finalSu = su;
            final boolean finalChecked = checked;
            final boolean finalCheckedLoaded = checkedLoaded;
            final long finalLauncherVersion = launcherVersion;
            final String finalHomeLabel = homeLabel;
            final boolean finalLoadedDesktop = loadedDesktop;
            final String[] finalSummaries = summaries;
            final boolean finalTapRoot = tapRootInstalled;
            final boolean finalVector = vectorInstalled;
            final boolean finalLoadedResources = loadedResources;

            handler.post(() -> {
                if (isDestroyed()) return;
                boolean suChanged = !hasSuChecked || cachedHasSu != finalSu;
                boolean suBecameAvailable = finalSu && (!hasSuChecked || !cachedHasSu);
                if (includeSuAndPrefs) {
                    cachedHasSu = finalSu;
                    hasSuChecked = true;
                    checkedPrefValue = finalChecked;
                    checkedPrefLoaded = finalCheckedLoaded;
                }
                if (suBecameAvailable) {
                    desktopCheckedThisSession = false;
                    if (watchfaces != null) watchfaces.invalidateCache();
                }
                if (finalLoadedDesktop) {
                    cachedLauncherVersion = finalLauncherVersion;
                    cachedHomeLabel = finalHomeLabel;
                    desktopMetaLoaded = true;
                }
                if (finalSummaries != null) {
                    System.arraycopy(finalSummaries, 0, cachedTuneSummaries, 0, finalSummaries.length);
                    applyTuneSummaries.run();
                }
                if (finalLoadedResources) {
                    cachedTapRootInstalled = finalTapRoot;
                    cachedVectorInstalled = finalVector;
                    resourcesMetaLoaded = true;
                }
                if (suChanged && watchfaces != null) {
                    watchfaces.refreshEmptyHint();
                }
                if (visible) {
                    updateViews();
                    if (scheduleAutoRefresh) scheduleTabAutoRefresh(120L);
                }
            });
        });
    }

    private void render(Bundle savedState) {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BACKGROUND);
        int inset = WatchStyle.pageInset(this);
        setContentView(root);

        int tabHeight = dp(44);
        int topPadding = dp(6);
        int bottomPadding = dp(8);
        int expandedHeight = topPadding + tabHeight + bottomPadding;
        FrameLayout topBar = new FrameLayout(this);
        topBar.setBackgroundColor(BACKGROUND);
        tabs = new HorizontalScrollView(this);
        tabs.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(this);
        tabs.addView(bar);
        FrameLayout.LayoutParams tabLayout = new FrameLayout.LayoutParams(-1, tabHeight, Gravity.TOP);
        tabLayout.setMargins(inset, topPadding, inset, bottomPadding);
        topBar.addView(tabs, tabLayout);
        View topBarBorder = new View(this);
        topBarBorder.setBackgroundColor(0xff1e1e1e);
        topBar.addView(topBarBorder, new FrameLayout.LayoutParams(-1, Math.max(1, dp(1)), Gravity.BOTTOM));
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            Button pill = button(TABS[i], i == tab, () -> pager.select(index));
            pill.setSelected(i == tab);
            tabButtons[i] = pill;
            pill.setTextSize(12);
            pill.setMinimumWidth(dp(52));
            pill.setMinWidth(dp(52));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, tabHeight);
            if (i < TABS.length - 1) params.rightMargin = dp(4);
            bar.addView(pill, params);
        }
        styledTab = tab;

        pager = new WatchPager(this, tab, dp(10), this::selectPage);
        root.addView(pager, new FrameLayout.LayoutParams(-1, -1));
        for (int i = 0; i < TABS.length; i++) {
            final int pageIndex = i;
            ScrollView scroll = new ScrollView(this);
            scrolls[i] = scroll;
            scroll.setFillViewport(true);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setClipToPadding(false);
            scroll.setPadding(0, expandedHeight, 0, 0);
            scroll.setOnScrollChangeListener((v, sx, sy, oldX, oldY) -> {
                if (sy == 0 && tab == pageIndex && collapsingTabs != null) collapsingTabs.reveal();
            });
            content = column();
            content.setPadding(inset, dp(4), inset, dp(20));
            scroll.addView(content);
            switch (i) {
                case 1: desktopPage(); break;
                case 2: tweaksPage(); break;
                case 3:
                    watchfaces = new WatchfacePanel(this, scroll, content,
                            () -> cachedHasSu,
                            () -> isActivationRunning() || desktopSwitchRunning() || deployingVector,
                            savedState);
                    updatePage = () -> {};
                    break;
                case 4: resourcesPage(); break;
                default: startupPage();
            }
            pages[i] = updatePage;
            pager.addPage(scroll);
            if (savedState != null && i != 3) {
                pendingScrolls[i] = savedState.getInt("scroll_" + i);
            }
        }
        root.addView(topBar, new FrameLayout.LayoutParams(-1, expandedHeight, Gravity.TOP));
        collapsingTabs = new CollapsingTabs(topBar, () -> scrolls[tab], expandedHeight,
                savedState != null && savedState.getBoolean("tabs_collapsed"));
        pager.observeTouch(collapsingTabs::observeTouch);
        selectPage(tab);
        updateViews();
    }

    private void selectPage(int index) {
        if (index != tab && scrolls[index].getScrollY() == 0) collapsingTabs.reveal();
        tab = index;
        crownDistance = 0;
        if (styledTab != index) {
            if (styledTab >= 0 && styledTab < tabButtons.length) {
                Button previous = tabButtons[styledTab];
                previous.setSelected(false);
                WatchStyle.styleButton(previous, SURFACE, TEXT);
            }
            Button next = tabButtons[index];
            next.setSelected(true);
            WatchStyle.styleButton(next, ACCENT, ACCENT_TEXT);
            styledTab = index;
        }
        Button selected = tabButtons[index];
        tabs.post(() -> {
            if (tab == index) tabs.smoothScrollTo(selected.getLeft() - (tabs.getWidth() - selected.getWidth()) / 2, 0);
        });
        if (pendingScrolls[index] > 0) {
            int offset = pendingScrolls[index];
            pendingScrolls[index] = 0;
            scrolls[index].post(() -> scrolls[index].scrollTo(0, offset));
        }
        updateViews();
        if (visible) {
            loadFastMetadataAsync(index, false, false);
            scheduleTabAutoRefresh(200L);
        }
    }

    private void updateViews() {
        if (pages[tab] != null) pages[tab].run();
    }

    private void startupPage() {
        title("Next\nOPPO Watch");
        LinearLayout rootCard = new LinearLayout(this);
        rootCard.setGravity(Gravity.CENTER_VERTICAL);
        rootCard.setPadding(dp(10), dp(10), dp(10), dp(10));
        rootCard.setMinimumHeight(dp(66));
        ImageView shield = new ImageView(this);
        shield.setImageResource(R.drawable.ic_root_shield);
        shield.setScaleType(ImageView.ScaleType.CENTER);
        shield.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams shieldPosition = new LinearLayout.LayoutParams(dp(30), dp(32));
        shieldPosition.rightMargin = dp(8);
        rootCard.addView(shield, shieldPosition);
        LinearLayout rootLabels = column();
        rootLabels.addView(text("Root", 11, MUTED));
        TextView rootValue = statusValue();
        rootLabels.addView(rootValue);
        rootCard.addView(rootLabels, new LinearLayout.LayoutParams(0, -2, 1));

        LinearLayout version = column();
        version.setGravity(Gravity.END);
        version.addView(text("MagiskSU", 10, MUTED));
        TextView versionValue = text("", 12, TEXT);
        versionValue.setTypeface(Typeface.MONOSPACE);
        version.addView(versionValue);
        rootCard.addView(version);
        add(rootCard);

        LinearLayout row = new LinearLayout(this);
        RuntimeTile zygisk = new RuntimeTile("Zygisk");
        RuntimeTile vector = new RuntimeTile("Vector");
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -1, 1f);
        first.rightMargin = dp(GAP);
        row.addView(zygisk.container, first);
        row.addView(vector.container, new LinearLayout.LayoutParams(0, -1, 1f));
        add(row);

        TextView notice = paragraph("", WARNING);
        Button tapRoot = action("打开 TapRoot", true, this::openTapRoot);
        Button activate = action("激活 Zygisk + Vector", true, this::confirmActivation);
        LinearLayout controls = new LinearLayout(this);
        Button refresh = button("读取状态", false, () -> refresh(true));
        Button log = button("查看日志", false, this::showActivationLog);
        refresh.setTextSize(12);
        log.setTextSize(12);
        LinearLayout.LayoutParams readPosition = new LinearLayout.LayoutParams(0, -2, 1f);
        readPosition.rightMargin = dp(GAP);
        controls.addView(refresh, readPosition);
        controls.addView(log, new LinearLayout.LayoutParams(0, -2, 1f));
        add(controls);

        updatePage = () -> {
            boolean supported = DeviceCompatibility.isSupported();
            boolean rootReady = status != null;
            boolean hasSu = cachedHasSu;
            String job = rootReady ? status.job() : "";
            boolean running = startingVector || "running".equals(job);
            boolean failed = "failed".equals(job) || "interrupted".equals(job);
            int rootFill = rootReady ? ACTIVE : SURFACE;
            if (!Integer.valueOf(rootFill).equals(rootCard.getTag())) {
                rootCard.setBackground(background(rootFill));
                rootCard.setTag(rootFill);
                shield.setColorFilter(rootReady ? ACCENT : MUTED);
                shield.setBackground(WatchStyle.fill(this, rootReady ? 0xff2a5039 : RAISED, 8));
            }
            updateText(rootValue, rootReady ? "已授权" : !supported ? "设备不支持" : !hasSuChecked ? "检测中" : hasSu ? "待核对" : "待激活");
            String magisk = rootReady ? status.magiskVersion() : "";
            showView(version, !magisk.isEmpty());
            updateText(versionValue, "30700".equals(magisk) ? "30.7" : magisk);
            zygisk.update(rootReady && status.zygiskLoaded(), "已加载", "未加载", rootReady, running, failed);
            vector.update(rootReady && status.vectorRunning(), "运行中", "未启动", rootReady, running, failed);

            String detail = runtimeNotice(job, supported);
            updateText(notice, detail);
            showView(notice, !detail.isEmpty());
            showView(tapRoot, status == null);
            tapRoot.setEnabled(supported && !busy);
            showView(activate, rootReady && status.canActivate());
            activate.setEnabled(!busy && !deployingVector && !desktopSwitchRunning() && !watchfaces.isBusy());
            showView(log, !runtimeError.isEmpty() || (rootReady && !"idle".equals(job)));
            log.setEnabled(!busy);
            updateText(refresh, busy ? "读取中…" : "读取状态");
            refresh.setEnabled(supported && !busy);
        };
    }

    private String runtimeNotice(String job, boolean supported) {
        if (!message.isEmpty()) return message;
        if (!supported) return "适配 OWW211 · A.142";
        if (status == null) return "";
        if ("running".equals(job)) return "正在激活，等待安卓框架恢复…";
        if (status.ready()) return "";
        if ("retryable".equals(job)) return "上次检查未完成，可以重新激活。";
        if ("failed".equals(job) || "interrupted".equals(job)) return "激活未完成，可查看日志。";
        if (!status.installed()) return "本机未部署 Vector，可在「资源」页下载并部署。";
        if (!status.scriptMatches()) return "激活脚本版本与预期不同。";
        return status.prepared() ? "等待安卓框架恢复…" : "";
    }

    private TextView statusValue() {
        TextView value = text("", 16, TEXT);
        value.setTypeface(null, Typeface.BOLD);
        value.setPadding(0, dp(2), 0, 0);
        return value;
    }

    private final class RuntimeTile {
        final LinearLayout container = column();
        final View dot = new View(MainActivity.this);
        final TextView value = statusValue();

        RuntimeTile(String label) {
            container.setBackground(background(SURFACE));
            container.setPadding(dp(10), dp(8), dp(10), dp(10));
            container.setMinimumHeight(dp(58));
            LinearLayout top = new LinearLayout(MainActivity.this);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(text(label, 11, MUTED), new LinearLayout.LayoutParams(0, -2, 1));
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            top.addView(dot, new LinearLayout.LayoutParams(dp(6), dp(6)));
            container.addView(top);
            container.addView(value);
        }

        void update(boolean active, String activeText, String inactiveText, boolean known,
                boolean running, boolean failed) {
            int color = active ? ACCENT : running || failed ? WARNING : MUTED;
            if (!Integer.valueOf(color).equals(dot.getTag())) {
                dot.setBackground(WatchStyle.fill(MainActivity.this, color, 3));
                dot.setTag(color);
            }
            updateText(value, active ? activeText : running ? "激活中" : known ? inactiveText : "待读取");
        }
    }

    private void desktopPage() {
        Card desktop = card("", "");
        desktop.container.setFocusable(true);
        desktop.container.setBackground(WatchStyle.touch(this, SURFACE, CARD_RADIUS));
        desktop.container.setOnClickListener(view -> openHomeSettings());
        Card details = card("桌面状态", "");
        Button watch3 = action("切到 Watch 3 Pro", true, () -> confirmDesktop("3"));
        watch3.setTag(Boolean.TRUE);
        Button watch4 = action("切到 Watch 4 Pro", true, () -> confirmDesktop("4"));
        watch4.setTag(Boolean.TRUE);
        Button recover = action("恢复上次切换", true, () -> confirmDesktop("recover"));
        Button reread = action("刷新状态", false, () -> readDesktop(null, true));
        Card filesCard = card("安装包 · /sdcard/Launcher/", "Watch3Pro-A142.apk\nWatch4Pro-A291.apk");
        updatePage = () -> {
            long version = cachedLauncherVersion;
            String label = !desktopMetaLoaded ? "读取中…"
                    : version == 20002 ? "Watch 4 Pro"
                    : version == 30000 ? "Watch 3 Pro"
                    : version >= 0 ? "桌面 v" + version : "未找到 OPPO 桌面";
            String currentHome = !desktopMetaLoaded ? "默认桌面：读取中…" : "默认桌面：" + cachedHomeLabel + " · 点此切换";
            desktop.update(label + (version >= 0 ? "  ›" : ""), currentHome);
            desktop.container.setEnabled(!desktopSwitchRunning());

            JSONObject state = desktopStatus;
            boolean pending = state != null && state.optBoolean("pending");
            boolean working = desktopSwitchRunning();
            boolean ready = state != null && state.has("db") && !working && !pending && !desktopReading;
            String db = state == null ? "" : state.optString("db");
            String apk = state == null ? "" : state.optString("apk");
            String bridge = state == null ? "" : state.optString("bridge");
            boolean mismatch = state != null && !db.isEmpty() && !apk.isEmpty() && !db.equals(apk);
            String heading = mismatch ? "版本与数据不匹配" : "桌面状态";
            String detail = state == null || !state.has("db") ? "" : "桌面数据："
                    + ("3".equals(db) ? "Watch 3 Pro" : "4".equals(db) ? "Watch 4 Pro" : "无法识别")
                    + "\n4 Pro 桥接：" + desktopBridge(bridge);
            if (mismatch) detail += "\n程序与数据不一致可能导致黑屏，请点下方对应版本修复";
            String result = state == null ? "" : state.optString("message");
            if (!desktopError.isEmpty()) result = desktopError;
            else if (result.isEmpty() && desktopReading) result = "读取中…";
            if (!result.isEmpty()) detail += (detail.isEmpty() ? "" : "\n") + result;
            details.update(heading, detail.isEmpty() ? "激活 Root 后可读取桌面数据与切换" : detail);

            if (state != null && state.has("file3") && state.has("file4")) {
                filesCard.update("安装包 · /sdcard/Launcher/",
                        "Watch3Pro-A142.apk · " + (state.optBoolean("file3") ? "就绪" : "缺失")
                        + "\nWatch4Pro-A291.apk · " + (state.optBoolean("file4") ? "就绪" : "缺失"));
            }

            boolean files = state != null && state.optBoolean("file3") && state.optBoolean("file4");
            showView(watch3, !pending);
            showView(watch4, !pending);
            showView(recover, pending);

            boolean matched3 = !mismatch && "3".equals(apk) && "3".equals(db);
            boolean matched4 = !mismatch && "4".equals(apk) && "4".equals(db);
            updateText(watch3, mismatch ? "修复 Watch 3 Pro" : matched3 ? "当前：Watch 3 Pro" : "切到 Watch 3 Pro");
            updateText(watch4, mismatch ? "修复 Watch 4 Pro" : matched4 ? "当前：Watch 4 Pro" : "切到 Watch 4 Pro");
            setPrimaryButton(watch3, !matched3);
            setPrimaryButton(watch4, !matched4);

            boolean canSwitch = ready && files && !db.isEmpty() && !apk.isEmpty()
                    && !deployingVector && !watchfaces.isBusy();
            watch3.setEnabled(canSwitch && !matched3);
            watch4.setEnabled(canSwitch && !matched4);
            recover.setEnabled(!working && !desktopReading);
            reread.setEnabled(!desktopReading && !working);
        };
    }

    private void setPrimaryButton(Button button, boolean primary) {
        if (Boolean.valueOf(primary).equals(button.getTag())) return;
        button.setTag(primary);
        WatchStyle.styleButton(button, primary ? ACCENT : SURFACE, primary ? ACCENT_TEXT : TEXT);
    }

    private static String desktopBridge(String state) {
        switch (state) {
            case "enabled": return "已启用";
            case "disabled": return "切到 4 Pro 时自动启用";
            case "inactive": return "需先激活 Zygisk + Vector";
            case "missing": return "缺少 0.1.5+ 桌面桥接";
            case "scope": return "请在 Vector 仅勾选 OPPO 桌面";
            case "conflict": return "请在 Vector 关闭多余桥接";
            default: return "待读取";
        }
    }

    private boolean desktopSwitchRunning() {
        return desktopRequestedAt != 0 || (desktopStatus != null && desktopStatus.optBoolean("running"));
    }

    private void confirmDesktop(String target) {
        if (watchfaces.isBusy()) return;
        boolean mismatch = desktopStatus != null
                && !desktopStatus.optString("db").isEmpty()
                && !desktopStatus.optString("apk").isEmpty()
                && !desktopStatus.optString("db").equals(desktopStatus.optString("apk"));
        String label = "3".equals(target) ? (mismatch ? "修复 Watch 3 Pro" : "切到 Watch 3 Pro")
                : (mismatch ? "修复 Watch 4 Pro" : "切到 Watch 4 Pro");
        String detail = "切换前会自动备份数据，期间会短暂切到 SquareLauncher。";
        if ("4".equals(target)) detail += "\n手表重启后需重新激活 Zygisk + Vector。";
        if ("recover".equals(target)) {
            label = "恢复上次切换";
            detail = "将按备份恢复切换前的桌面与数据。恢复到 4 Pro 需先激活 Zygisk + Vector。";
        }
        new AlertDialog.Builder(this).setTitle(label).setMessage(detail).setNegativeButton("取消", null)
                .setPositiveButton("继续", (d, which) -> readDesktop(target, true)).show();
    }

    private void readDesktop(String request, boolean force) {
        if (!visible || desktopReading || worker.isShutdown()) return;
        if (request != null && watchfaces.isBusy()) return;
        handler.removeCallbacks(desktopPoll);
        if (!cachedHasSu && hasSuChecked) {
            desktopStatus = null;
            desktopRequestedAt = 0;
            desktopError = "请先在 TapRoot 中激活 Root";
            updateViews();
            return;
        }
        if (request == null && !force && desktopStatus != null && !desktopSwitchRunning()) {
            return;
        }
        desktopCheckedThisSession = true;
        boolean wasRunning = desktopSwitchRunning();
        desktopReading = true;
        desktopError = "";
        if (request != null) desktopRequestedAt = SystemClock.elapsedRealtime();
        updateViews();
        worker.execute(() -> {
            JSONObject found = null;
            String error = "";
            boolean suPresent = environment.hasSu();
            try {
                if (!suPresent) {
                    error = "请先在 TapRoot 中激活 Root";
                } else if (request == null) {
                    found = environment.readDesktop();
                } else {
                    environment.switchDesktop(request);
                }
            } catch (Exception failure) {
                error = failure.getMessage() == null ? "桌面状态读取失败" : failure.getMessage();
            }
            if (found != null) {
                io.github.oww211.betteroppowatch.MainActivity.markRootVerified(this);
            }
            JSONObject result = found;
            String msg = error;
            boolean finalSu = suPresent;
            handler.post(() -> {
                if (isDestroyed()) return;
                cachedHasSu = finalSu;
                hasSuChecked = true;
                desktopReading = false;
                desktopError = msg;
                if (result != null) {
                    desktopStatus = result;
                }
                if (!msg.isEmpty() || (result != null && (result.optBoolean("running")
                        || SystemClock.elapsedRealtime() - desktopRequestedAt > 3500))) {
                    desktopRequestedAt = 0;
                }
                if (!msg.isEmpty() && result == null && request == null) desktopStatus = null;
                boolean stillRunning = desktopSwitchRunning();
                if ((wasRunning || request != null) && !stillRunning) {
                    watchfaces.invalidateCache();
                    loadFastMetadataAsync(1, false, false);
                }
                if (visible) {
                    updateViews();
                    if (stillRunning) handler.postDelayed(desktopPoll, 1250);
                }
            });
        });
    }

    private void openHomeSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_HOME_SETTINGS));
        } catch (ActivityNotFoundException missing) {
            open(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS));
        } catch (SecurityException failure) {
            new AlertDialog.Builder(this).setMessage("系统暂时无法打开桌面设置。")
                    .setPositiveButton("确定", null).show();
        }
    }

    private void tweaksPage() {
        String[] names = {"显示宽度", "无线调试", "通知解锁", "后台保护", "后台精简", "充电界面", "设置入口", "运行诊断"};
        Card[] shortcuts = new Card[names.length];
        for (int i = 0; i < shortcuts.length; i++) {
            String destination = tuneDestinations[i];
            Card shortcut = card(names[i] + "  ›", "");
            shortcut.container.setBackground(WatchStyle.touch(this, SURFACE, CARD_RADIUS));
            shortcut.container.setFocusable(true);
            shortcut.container.setOnClickListener(view -> {
                if (!isActivationRunning() && !desktopSwitchRunning() && !deployingVector) {
                    open(new Intent(this, io.github.oww211.betteroppowatch.MainActivity.class)
                            .putExtra("page", destination));
                }
            });
            shortcuts[i] = shortcut;
        }
        applyTuneSummaries = () -> {
            for (int i = 0; i < shortcuts.length; i++) {
                String summary = cachedTuneSummaries[i];
                if (summary != null) updateText(shortcuts[i].body, summary);
            }
        };
        updatePage = () -> {
            applyTuneSummaries.run();
            boolean available = !isActivationRunning() && !desktopSwitchRunning() && !deployingVector;
            for (Card shortcut : shortcuts) shortcut.container.setEnabled(available);
        };
    }

    private boolean isActivationRunning() {
        return startingVector || (status != null && "running".equals(status.job()));
    }

    private void resourcesPage() {
        Runnable magisk = downloadCard(ReleaseAsset.MAGISK);
        Runnable vector = downloadCard(ReleaseAsset.VECTOR);
        Button scanLocal = action("扫描 /sdcard/Download", false, this::scanLocalResources);
        Card deployCard = card("Vector 运行时", "");
        Button deployButton = action("部署 Vector 运行时", true, this::confirmVectorDeploy);
        deployButton.setTag(Boolean.TRUE);
        Card components = card("本机组件", "");
        updatePage = () -> {
            magisk.run();
            vector.run();
            boolean scanning = downloads.status(ReleaseAsset.MAGISK).state == ReleaseDownloads.State.CHECKING
                    || downloads.status(ReleaseAsset.VECTOR).state == ReleaseDownloads.State.CHECKING;
            updateText(scanLocal, scanning ? "扫描校验中…" : "扫描 /sdcard/Download");
            scanLocal.setEnabled(!scanning && !deployingVector);
            boolean magiskReady = downloads.status(ReleaseAsset.MAGISK).state == ReleaseDownloads.State.READY;
            boolean vectorReady = downloads.status(ReleaseAsset.VECTOR).state == ReleaseDownloads.State.READY;
            boolean deployed = status != null && status.installed() && status.scriptMatches();
            boolean supported = DeviceCompatibility.isSupported();
            String detail;
            if (deployingVector) {
                detail = "正在校验解包并写入 /data/adb/oww-vector…";
            } else if (!deployMessage.isEmpty()) {
                detail = deployMessage;
            } else if (!supported) {
                detail = "适配 OWW211 · A.142";
            } else if (deployed) {
                detail = "已部署 · 可在「启动」页激活 Zygisk + Vector";
            } else if (magiskReady && vectorReady) {
                detail = cachedHasSu ? "安装包已就绪，可部署到手表" : "安装包已就绪，请先在 TapRoot 激活 Root";
            } else {
                detail = "下载上方两项，或放入 /sdcard/Download/ 后点扫描";
            }
            updateText(deployCard.body, detail);
            updateText(deployButton, deployingVector ? "部署中…"
                    : deployed ? "重新部署 Vector" : "部署 Vector 运行时");
            setPrimaryButton(deployButton, !deployed && magiskReady && vectorReady);
            deployButton.setEnabled(supported && magiskReady && vectorReady && !deployingVector
                    && !busy && !desktopSwitchRunning() && !watchfaces.isBusy());
            updateText(components.body, "TapRoot · " + (!resourcesMetaLoaded ? "检测中" : cachedTapRootInstalled ? "已安装" : "待安装")
                    + "\nVector 管理器 · " + (!resourcesMetaLoaded ? "检测中" : cachedVectorInstalled ? "已安装" : "待安装"));
        };
    }

    private void scanLocalResources() {
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        downloads.scanLocal();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                Toast.makeText(this, "未授予存储权限，仅扫描应用下载目录", Toast.LENGTH_SHORT).show();
            }
            downloads.scanLocal();
        }
    }

    private void confirmVectorDeploy() {
        if (deployingVector || busy || desktopSwitchRunning() || watchfaces.isBusy()) return;
        new AlertDialog.Builder(this)
                .setTitle("部署 Vector 运行时")
                .setMessage("将从已校验的 Magisk 30.7 与 Vector 2.2 提取 stub.apk、内置 activate.sh 与 ARMv7 模块到 /data/adb/oww-vector 和 /data/adb/oww-modules，并按需安装官方完整版 Magisk 30.7 与 Vector 管理器。磁盘 /data/adb/modules 保持为空。")
                .setNegativeButton("取消", null)
                .setPositiveButton("部署", (d, which) -> deployVectorRuntime())
                .show();
    }

    private void deployVectorRuntime() {
        if (deployingVector || busy || !DeviceCompatibility.isSupported() || worker.isShutdown()) return;
        deployingVector = true;
        deployMessage = "";
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateViews();
        worker.execute(() -> {
            String result = "";
            String error = "";
            boolean suPresent = environment.hasSu();
            try {
                if (!suPresent) {
                    error = "请先在 TapRoot 中激活 Root";
                } else {
                    result = environment.deployVector(
                            downloads.file(ReleaseAsset.MAGISK),
                            downloads.file(ReleaseAsset.VECTOR));
                }
            } catch (Exception failure) {
                error = failure.getMessage() == null ? "Vector 部署失败" : failure.getMessage();
            }
            if (!result.isEmpty()) {
                io.github.oww211.betteroppowatch.MainActivity.markRootVerified(this);
            }
            String finalResult = result;
            String finalError = error;
            boolean finalSu = suPresent;
            handler.post(() -> {
                if (isDestroyed()) return;
                cachedHasSu = finalSu;
                hasSuChecked = true;
                deployingVector = false;
                if (!isActivationRunning()) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                deployMessage = finalError.isEmpty() ? finalResult : finalError;
                if (finalError.isEmpty()) {
                    status = null;
                    startupCheckedThisSession = false;
                    loadFastMetadataAsync(4, true, false);
                }
                if (visible) updateViews();
            });
        });
    }

    private Runnable downloadCard(ReleaseAsset asset) {
        Card resource = card(asset.title, "");
        Button control = action("从 GitHub 下载", false, () -> {
            if (downloads.status(asset).state == ReleaseDownloads.State.READY) {
                new AlertDialog.Builder(this).setTitle(asset.fileName)
                        .setMessage(downloads.file(asset).getAbsolutePath())
                        .setPositiveButton("确定", null).show();
            } else {
                downloads.fetch(asset);
            }
        });
        return () -> {
            ReleaseDownloads.Status download = downloads.status(asset);
            String detail;
            String label = "从 GitHub 下载";
            boolean enabled = true;
            switch (download.state) {
                case CHECKING:
                    detail = "正在校验本地文件";
                    enabled = false;
                    break;
                case QUEUED:
                    detail = "等待下载";
                    enabled = false;
                    break;
                case DOWNLOADING:
                    detail = "正在下载 " + download.percent + "%";
                    enabled = false;
                    break;
                case READY:
                    detail = download.detail.isEmpty() ? "已就绪 · SHA-256 通过" : download.detail;
                    label = "查看文件位置";
                    break;
                case FAILED:
                    detail = download.detail;
                    label = "重试下载";
                    break;
                default:
                    detail = asset.fileName;
            }
            updateText(resource.body, detail);
            updateText(control, label);
            control.setEnabled(enabled);
        };
    }

    private long packageVersion(String name) {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(name, 0);
            return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        } catch (PackageManager.NameNotFoundException ignored) {
            return -1;
        }
    }

    private void openTapRoot() {
        Intent intent = getPackageManager().getLaunchIntentForPackage(TAPROOT);
        if (intent != null) {
            waitingForTapRoot = true;
            open(intent);
        } else {
            message = "手表上未找到 TapRoot。";
            updateViews();
        }
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException error) {
            new AlertDialog.Builder(this).setMessage("该入口暂时无法打开。")
                    .setPositiveButton("确定", null).show();
        }
    }

    private void confirmActivation() {
        if (desktopSwitchRunning() || watchfaces.isBusy()) return;
        new AlertDialog.Builder(this)
                .setTitle("重新启动安卓框架")
                .setMessage("启动已安装的 Zygisk 和 Vector。界面会短暂关闭，之后重新打开 NextOPPO Watch 可查看状态。")
                .setNegativeButton("取消", null)
                .setPositiveButton("激活", (dialog, which) -> refresh(true, true))
                .show();
    }

    private void showActivationLog() {
        if (busy) return;
        busy = true;
        updateViews();
        String previousFailure = runtimeError;
        worker.execute(() -> {
            String log = "";
            String readError = "";
            try {
                log = environment.readLog();
            } catch (Exception failure) {
                readError = failure.getMessage();
            }
            String result = log.isEmpty() ? previousFailure : log;
            String detail = result.isEmpty() ? readError : "";
            handler.post(() -> {
                if (isDestroyed()) return;
                busy = false;
                if (!visible) return;
                updateViews();
                showLog(result, detail);
            });
        });
    }

    private void showLog(String log, String detail) {
        ScrollView logScroll = new ScrollView(this);
        Dialog dialog = new Dialog(this, R.style.WatchTheme) {
            @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
                return scrollWithCrown(logScroll, event) || super.dispatchGenericMotionEvent(event);
            }
        };
        LinearLayout page = column();
        int inset = WatchStyle.pageInset(this);
        page.setPadding(inset, dp(7), inset, dp(10));
        page.setBackgroundColor(BACKGROUND);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        Button back = button("‹ 返回", false, dialog::dismiss);
        back.setTextSize(12);
        header.addView(back);
        TextView heading = text("运行日志", 16, TEXT);
        heading.setTypeface(null, Typeface.BOLD);
        heading.setPadding(dp(8), 0, 0, 0);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(header);

        TextView output = text(log.isEmpty() ? (detail == null || detail.isEmpty() ? "暂无运行日志" : detail) : log, 12, TEXT);
        output.setTextIsSelectable(!log.isEmpty());
        output.setTypeface(Typeface.MONOSPACE);
        output.setPadding(dp(10), dp(8), dp(10), dp(8));
        logScroll.setBackground(background(SURFACE));
        logScroll.addView(output);
        LinearLayout.LayoutParams logPosition = new LinearLayout.LayoutParams(-1, 0, 1);
        logPosition.setMargins(0, dp(GAP), 0, dp(GAP));
        page.addView(logScroll, logPosition);
        Button copy = button("复制日志", true, () -> {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            clipboard.setPrimaryClip(ClipData.newPlainText("NextOPPO Watch 运行日志", log));
            Toast.makeText(this, "日志已复制", Toast.LENGTH_SHORT).show();
        });
        copy.setEnabled(!log.isEmpty());
        page.addView(copy, new LinearLayout.LayoutParams(-1, -2));
        dialog.setContentView(page);
        dialog.setOnDismissListener(ended -> {
            if (isActivationRunning() && visible) {
                handler.removeCallbacks(poll);
                handler.post(poll);
            }
        });
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setLayout(-1, -1);
    }

    private void refresh(boolean requested) { refresh(requested, false); }

    private void refresh(boolean requested, boolean activate) {
        if (busy || !visible || !DeviceCompatibility.isSupported() || worker.isShutdown()) return;
        handler.removeCallbacks(poll);
        if (!requested && !activate && hasSuChecked && !cachedHasSu) {
            status = null;
            runtimeError = "";
            message = "";
            updateViews();
            return;
        }
        busy = true;
        startingVector = activate;
        if (requested) {
            message = "";
            runtimeError = "";
        }
        if (activate) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        updateViews();
        worker.execute(() -> {
            RuntimeStatus found = null;
            String error = "";
            boolean suPresent = environment.hasSu();
            try {
                if (!suPresent) {
                    error = requested ? "在 TapRoot 激活后再读取状态。" : "";
                } else {
                    if (activate) environment.activate();
                    found = environment.read();
                }
            } catch (Exception failure) {
                error = failure.getMessage() == null ? "运行环境读取失败" : failure.getMessage();
            }
            if (found != null) {
                io.github.oww211.betteroppowatch.MainActivity.markRootVerified(this);
            }
            RuntimeStatus result = found;
            String detail = error;
            boolean finalSu = suPresent;
            handler.post(() -> finishRead(result, detail, activate, finalSu));
        });
    }

    private void finishRead(RuntimeStatus result, String error, boolean activationRequested, boolean suPresent) {
        if (isDestroyed()) return;
        cachedHasSu = suPresent;
        hasSuChecked = true;
        busy = false;
        startingVector = false;
        status = result;
        runtimeError = suPresent ? error : "";
        message = !suPresent ? error : error.isEmpty() ? "" : "状态读取未完成，可查看日志。";
        boolean running = result != null && "running".equals(result.job());
        if (!running) getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (result != null) {
            checkedPrefValue = true;
            checkedPrefLoaded = true;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("checked", true).apply();
        }
        if (activationRequested && result == null) {
            message = "等待安卓框架恢复后再读取状态。";
        }
        if (watchfaces != null) watchfaces.refreshEmptyHint();
        if (visible) {
            updateViews();
            if (running) handler.postDelayed(poll, 2500);
        }
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
        ScrollView scroll = pager == null ? null : (ScrollView) pager.selectedPage();
        if (scroll != null && event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
                && event.getAction() == MotionEvent.ACTION_SCROLL) {
            collapsingTabs.scrollBy(crownScrollDelta(event));
        }
        boolean handled = scrollWithCrown(scroll, event);
        if (scroll != null && scroll.getScrollY() == 0) collapsingTabs.reveal();
        return handled || super.dispatchGenericMotionEvent(event);
    }

    private boolean scrollWithCrown(ScrollView scroll, MotionEvent event) {
        if (scroll != null && event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
                && event.getAction() == MotionEvent.ACTION_SCROLL) {
            int before = scroll.getScrollY();
            scroll.scrollBy(0, Math.round(crownScrollDelta(event)));
            crownDistance += scroll.getScrollY() - before;
            if (Math.abs(crownDistance) >= dp(28)) {
                crownDistance %= dp(28);
                scroll.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            return true;
        }
        return false;
    }

    private float crownScrollDelta(MotionEvent event) {
        return -event.getAxisValue(MotionEvent.AXIS_SCROLL)
                * ViewConfiguration.get(this).getScaledVerticalScrollFactor();
    }

    private void title(String name) {
        TextView header = text(name, 21, TEXT);
        header.setTypeface(null, Typeface.BOLD);
        header.setLineSpacing(0f, 0.96f);
        header.setPadding(dp(3), 0, 0, dp(9));
        content.addView(header);
    }

    private TextView paragraph(String body, int color) {
        TextView note = text(body, 13, color);
        note.setPadding(dp(4), dp(4), dp(4), dp(7));
        content.addView(note);
        return note;
    }

    private Card card(String heading, String body) {
        LinearLayout card = column();
        card.setBackground(background(SURFACE));
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        TextView label = text(heading, 15, TEXT);
        label.setTypeface(null, Typeface.BOLD);
        card.addView(label);
        TextView description = text(body, 13, MUTED);
        description.setPadding(0, dp(4), 0, 0);
        card.addView(description);
        add(card);
        return new Card(card, label, description);
    }

    private static void updateText(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private static void showView(View view, boolean visible) {
        int visibility = visible ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != visibility) view.setVisibility(visibility);
    }

    private static final class Card {
        final LinearLayout container;
        final TextView heading;
        final TextView body;

        Card(LinearLayout container, TextView heading, TextView body) {
            this.container = container;
            this.heading = heading;
            this.body = body;
        }

        void update(String title, String text) {
            updateText(heading, title);
            updateText(body, text);
        }
    }

    private Button action(String label, boolean primary, Runnable click) {
        Button button = button(label, primary, click);
        add(button);
        return button;
    }

    private void add(View view) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(GAP);
        content.addView(view, params);
    }

    private Button button(String label, boolean primary, Runnable click) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(label);
        button.setTextSize(14);
        button.setMinimumHeight(dp(44));
        button.setMinHeight(dp(44));
        button.setPadding(dp(8), dp(5), dp(8), dp(5));
        WatchStyle.styleButton(button, primary ? ACCENT : SURFACE, primary ? ACCENT_TEXT : TEXT);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(color);
        view.setTextSize(size);
        return view;
    }

    private LinearLayout column() {
        LinearLayout parent = new LinearLayout(this);
        parent.setOrientation(LinearLayout.VERTICAL);
        return parent;
    }

    private GradientDrawable background(int color) {
        return WatchStyle.fill(this, color, CARD_RADIUS);
    }

    private int dp(int value) {
        return WatchStyle.dp(this, value);
    }
}
