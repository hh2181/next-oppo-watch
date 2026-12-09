package io.github.oww211.watchfacemanager;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import org.json.JSONArray;
import org.json.JSONObject;

import io.github.nextoppowatch.app.WatchStyle;

import static io.github.nextoppowatch.app.WatchStyle.*;

/** Watchface management inside the main pager. */
public final class WatchfacePanel {
    private static final int CARD = SURFACE;
    private static final int CARD_ACTIVE = ACTIVE;
    private static final int CARD_WARN = CAUTION;
    private static final int BTN_SEC = RAISED;
    private static final int BTN_DANGER = DANGER_SURFACE;
    private static final int DANGER_TEXT = DANGER;
    private static final int WARN_TEXT = WARNING;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Activity host;
    private final BooleanSupplier rootReady;
    private final BooleanSupplier busyElsewhere;
    private final ScrollView pageScroll;
    private final float verticalScrollFactorPx;

    private LinearLayout rootList;
    private TextView summaryView;
    private TextView activeName;
    private TextView noticeView;
    private final Button[] sections = new Button[4];

    private int currentTab;
    private int styledTab = -1;
    private boolean busy = false;
    private JSONObject lastInspect;
    private boolean inspectedThisSession;
    private JSONArray lastScannedFiles;
    private String lastNoticeText = "";
    private boolean lastNoticeError = false;
    private int savedScroll;
    private float crownRemainderPx = 0f;
    private int crownHapticAccumPx = 0;
    public WatchfacePanel(Activity host, ScrollView pageScroll, LinearLayout page,
            BooleanSupplier rootReady, BooleanSupplier busyElsewhere, Bundle savedInstanceState) {
        this.host = host;
        this.pageScroll = pageScroll;
        this.rootReady = rootReady;
        this.busyElsewhere = busyElsewhere;
        float factor = ViewConfiguration.get(host).getScaledVerticalScrollFactor();
        verticalScrollFactorPx = factor > 0 ? factor : dp(64);
        if (savedInstanceState != null) {
            currentTab = savedInstanceState.getInt("watchface_section");
            savedScroll = savedInstanceState.getInt("watchface_scroll");
        }
        buildShellUi(page);
    }

    public void refreshWhenSelected() {
        if (busy || !rootReady.getAsBoolean() || busyElsewhere.getAsBoolean()) {
            if (lastInspect == null) renderContent();
            return;
        }
        if (inspectedThisSession) {
            return;
        }
        refreshInspect();
    }

    public void invalidateCache() {
        inspectedThisSession = false;
    }

    public void refreshEmptyHint() {
        if (lastInspect == null && !busy) {
            renderContent();
        }
    }

    public void saveState(Bundle out) {
        out.putInt("watchface_section", currentTab);
        out.putInt("watchface_scroll", Math.max(pageScroll.getScrollY(), savedScroll));
    }

    public boolean isBusy() { return busy; }

    public void close() { executor.shutdown(); }

    private void buildShellUi(LinearLayout page) {
        LinearLayout summary = new LinearLayout(host);
        summary.setOrientation(LinearLayout.VERTICAL);
        summary.setPadding(dp(12), dp(10), dp(12), dp(10));
        summary.setBackground(WatchStyle.fill(host, CARD, CARD_RADIUS));
        LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(-1, -2);
        summaryParams.bottomMargin = dp(GAP);
        page.addView(summary, summaryParams);
        summary.addView(makeText("当前表盘", 11.5f, MUTED, false));
        activeName = makeText("待读取", 17f, TEXT, true);
        activeName.setPadding(0, dp(3), 0, 0);
        summary.addView(activeName);
        summaryView = makeText("", 11.5f, MUTED, false);
        summaryView.setPadding(0, dp(4), 0, 0);
        summaryView.setVisibility(View.GONE);
        summary.addView(summaryView);

        Button refreshBtn = makeWideButton("刷新表盘", BTN_SEC, TEXT);
        refreshBtn.setOnClickListener(v -> refreshInspect());
        page.addView(refreshBtn);

        // Notice banner (hidden when empty)
        noticeView = makeText("", 11.5f, TEXT, false);
        noticeView.setPadding(dp(10), dp(7), dp(10), dp(7));
        noticeView.setVisibility(View.GONE);
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noteLp.bottomMargin = dp(6);
        page.addView(noticeView, noteLp);

        // Tab switcher
        LinearLayout tabs = new LinearLayout(host);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.bottomMargin = dp(6);

        String[] labels = {"轮播", "更多", "待加载", "工具"};
        for (int i = 0; i < labels.length; i++) {
            sections[i] = makeTabButton(labels[i], i);
            tabs.addView(sections[i], tabLp(i == labels.length - 1 ? 0 : dp(4)));
        }
        sections[3].setContentDescription("工具，安装与备份");
        page.addView(tabs, tabsLp);

        // Watchface list & section container inside the full-page scroll view
        rootList = new LinearLayout(host);
        rootList.setOrientation(LinearLayout.VERTICAL);
        rootList.setPadding(0, dp(2), 0, dp(8));
        page.addView(rootList, new ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        updateTabStyles();
        renderContent();
    }

    private LinearLayout.LayoutParams tabLp(int rightMarginPx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        lp.rightMargin = rightMarginPx;
        return lp;
    }

    private Button makeTabButton(String label, int tabIdx) {
        Button b = new Button(host);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setPadding(dp(1), 0, dp(1), 0);
        b.setOnClickListener(v -> {
            if (currentTab == tabIdx) return;
            savedScroll = 0;
            currentTab = tabIdx;
            updateTabStyles();
            renderContent();
            pageScroll.scrollTo(0, 0);
        });
        return b;
    }

    private void updateTabStyles() {
        if (styledTab == currentTab) return;
        if (styledTab >= 0 && styledTab < sections.length) {
            sections[styledTab].setSelected(false);
            WatchStyle.styleButton(sections[styledTab], BTN_SEC, TEXT);
        } else {
            for (int i = 0; i < sections.length; i++) {
                if (i == currentTab) continue;
                sections[i].setSelected(false);
                WatchStyle.styleButton(sections[i], BTN_SEC, TEXT);
            }
        }
        sections[currentTab].setSelected(true);
        WatchStyle.styleButton(sections[currentTab], ACCENT, ACCENT_TEXT);
        styledTab = currentTab;
    }

    private void refreshInspect() {
        inspectedThisSession = true;
        runRootOp("inspect", null, 15000L, null, data -> {
            lastInspect = data;
            renderSummaryAndTabs();
            renderContent();
            if (savedScroll > 0) {
                int offset = savedScroll;
                savedScroll = 0;
                pageScroll.post(() -> pageScroll.scrollTo(0, offset));
            }
        });
    }

    private void runMutation(String op, JSONObject req, long timeoutMs) {
        runRootOp(op, req, timeoutMs, "正在应用并重启桌面…", data -> {
            String msg = data != null ? data.optString("message", "操作成功") : "操作成功";
            setNotice(msg, false);
            inspectedThisSession = false;
            refreshInspect();
        });
    }

    private interface ResultHandler {
        void onSuccess(JSONObject data);
    }

    private void runRootOp(
            String op, JSONObject req, long timeoutMs, String progressText, ResultHandler handler) {
        if (!rootReady.getAsBoolean()) {
            setNotice("请先在启动页激活 Root", true);
            return;
        }
        if (busyElsewhere.getAsBoolean()) {
            setNotice("启动或切换桌面中，请稍候", true);
            return;
        }
        if (busy) {
            setNotice("正在执行上一项操作，请稍候…", false);
            return;
        }
        busy = true;
        if (progressText != null && !progressText.isEmpty()) {
            setNotice(progressText, false);
        } else if (lastInspect == null) {
            activeName.setText("读取中…");
        }
        executor.execute(() -> {
            RootClient.Response res = RootClient.call(host, op, req, timeoutMs);
            if (res.ok) {
                io.github.oww211.betteroppowatch.MainActivity.markRootVerified(host);
            }
            host.runOnUiThread(() -> {
                if (host.isDestroyed() || host.isFinishing()) return;
                busy = false;
                if (res.ok) {
                    if (lastNoticeError && "inspect".equals(op)) {
                        setNotice("", false);
                    }
                    handler.onSuccess(res.data);
                } else {
                    setNotice(res.error, true);
                    if (lastInspect == null) {
                        activeName.setText("读取失败");
                        renderContent();
                    }
                }
            });
        });
    }

    private void setNotice(String text, boolean isError) {
        lastNoticeText = text == null ? "" : text;
        lastNoticeError = isError;
        if (lastNoticeText.isEmpty()) {
            noticeView.setVisibility(View.GONE);
            return;
        }
        noticeView.setText(lastNoticeText);
        noticeView.setTextColor(isError ? DANGER_TEXT : ACCENT);
        noticeView.setBackground(WatchStyle.fill(host, isError ? BTN_DANGER : ACTIVE, CARD_RADIUS));
        noticeView.setVisibility(View.VISIBLE);
        if (isError && pageScroll != null) {
            pageScroll.post(() -> pageScroll.smoothScrollTo(0, 0));
        }
    }

    private void renderSummaryAndTabs() {
        if (lastInspect == null) {
            return;
        }
        int mainCount = lastInspect.optInt("carouselCount", 0);
        int maxSlots = lastInspect.optInt("maxActiveSlots", 8);
        int moreCount = lastInspect.optInt("moreCount", 0);
        int trashCount = lastInspect.optInt("trashCount", 0);
        JSONArray unreg = lastInspect.optJSONArray("unregistered");
        int unregCount = unreg == null ? 0 : unreg.length();
        boolean compatOk = lastInspect.optBoolean("compatOk", false);

        activeName.setText(findActiveLabel(lastInspect));
        StringBuilder sb = new StringBuilder();
        sb.append("轮播 ").append(mainCount).append("/").append(maxSlots)
            .append(" · 更多 ").append(moreCount)
            .append(" · 待加载 ").append(unregCount);
        if (trashCount > 0) {
            sb.append("\n异常 ").append(trashCount).append(" · 见「更多」顶部");
        }
        if (!compatOk) {
            sb.append("\n⚠ ").append(lastInspect.optString("compatMessage", "版本不兼容"));
            summaryView.setTextColor(WARN_TEXT);
        } else {
            summaryView.setTextColor(MUTED);
        }
        summaryView.setText(sb.toString());
        summaryView.setVisibility(View.VISIBLE);
    }

    private String findActiveLabel(JSONObject inspect) {
        String activeComp = inspect.optString("activeComponent", "");
        JSONArray arr = inspect.optJSONArray("watchfaces");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject w = arr.optJSONObject(i);
                if (w != null && activeComp.equals(w.optString("component"))) {
                    return w.optString("label", activeComp);
                }
            }
        }
        return activeComp.isEmpty() ? "未设置" : activeComp;
    }

    private void renderContent() {
        rootList.removeAllViews();
        if (lastInspect == null) {
            TextView empty = makeText(
                rootReady.getAsBoolean() ? "点上方「刷新表盘」读取" : "请先在启动页激活 Root",
                12f, MUTED, false);
            empty.setPadding(dp(8), dp(12), dp(8), dp(12));
            rootList.addView(empty);
            return;
        }
        if (currentTab <= 1) {
            renderLoadedTab();
        } else if (currentTab == 2) {
            renderUnregisteredTab();
        } else {
            renderToolsTab();
        }
        if (rootList.getChildCount() > 4 && pageScroll != null) {
            Button topBtn = makeWideButton("↑ 回到顶部", BTN_SEC, MUTED);
            topBtn.setOnClickListener(v -> pageScroll.smoothScrollTo(0, 0));
            rootList.addView(topBtn);
        }
    }

    private void renderLoadedTab() {
        JSONArray arr = lastInspect.optJSONArray("watchfaces");
        if (arr == null || arr.length() == 0) {
            rootList.addView(makeEmptyCard("桌面数据库里暂无表盘记录。"));
            return;
        }
        List<JSONObject> mainList = new ArrayList<>();
        List<JSONObject> moreList = new ArrayList<>();
        List<JSONObject> trashList = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject w = arr.optJSONObject(i);
            if (w == null) {
                continue;
            }
            int pos = w.optInt("position", -2);
            if (pos >= 0) {
                mainList.add(w);
            } else if (pos == -2) {
                moreList.add(w);
            } else {
                trashList.add(w);
            }
        }

        if (currentTab == 1 && !trashList.isEmpty()) {
            rootList.addView(makeSectionHeader("异常条目（建议清理）"));
            for (JSONObject w : trashList) {
                rootList.addView(buildWatchfaceCard(w, -1, trashList.size()));
            }
        }

        List<JSONObject> group = currentTab == 0 ? mainList : moreList;
        if (group.isEmpty()) {
            rootList.addView(makeEmptyCard(currentTab == 0 ? "轮播为空" : "「更多」暂无表盘"));
        }
        for (int i = 0; i < group.size(); i++) {
            rootList.addView(buildWatchfaceCard(group.get(i), currentTab == 0 ? i : -2, group.size()));
        }
    }

    private View buildWatchfaceCard(JSONObject w, int mainIdx, int groupSize) {
        boolean isActive = w.optBoolean("isActive", false);
        boolean installed = w.optBoolean("installed", false);
        boolean isSystem = w.optBoolean("systemApp", false);
        boolean isEngine = w.optBoolean("isEngine", false);
        boolean hasMcu = w.optBoolean("hasMcuAssets", false);
        int pos = w.optInt("position", -2);

        int bg = !installed ? CARD_WARN : (isActive ? CARD_ACTIVE : CARD);
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(WatchStyle.touch(host, bg, CARD_RADIUS));
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(GAP);
        card.setLayoutParams(lp);

        String titlePrefix = pos >= 0 ? ("#" + (pos + 1) + " ") : (pos == -1 ? "[异常] " : "");
        String label = titlePrefix + w.optString("label", w.optString("packageName"));
        TextView titleTv = makeText(label, 13.5f, isActive ? ACCENT : TEXT, true);
        card.addView(titleTv);

        List<String> tags = new ArrayList<>();
        if (isActive) {
            tags.add("当前使用");
        }
        if (isEngine) {
            tags.add("引擎表盘");
        } else if (isSystem) {
            tags.add("系统内置");
        } else {
            tags.add("表盘 APK");
        }
        if (hasMcu) {
            tags.add("MCU");
        }
        if (!installed) {
            tags.add("安装包缺失");
        }
        int compCount = w.optInt("complicationsCount", 0);
        if (compCount > 0) {
            tags.add(compCount + "组件");
        }
        TextView tagTv = makeText(TextUtils.join(" · ", tags), 11f,
            !installed ? WARN_TEXT : (isActive ? TEXT : MUTED), false);
        card.addView(tagTv);

        TextView pkgTv = makeText(w.optString("packageName", ""), 10f, MUTED, false);
        pkgTv.setSingleLine(true);
        pkgTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        card.addView(pkgTv);

        card.setOnClickListener(v -> showLoadedWatchfaceMenu(w, mainIdx, groupSize));
        return card;
    }

    private void showLoadedWatchfaceMenu(JSONObject w, int mainIdx, int groupSize) {
        String label = w.optString("label", w.optString("packageName"));
        String pkg = w.optString("packageName");
        String cls = w.optString("className");
        boolean isActive = w.optBoolean("isActive", false);
        boolean installed = w.optBoolean("installed", false);
        boolean isSystem = w.optBoolean("systemApp", false);
        boolean isEngine = w.optBoolean("isEngine", false);
        int pos = w.optInt("position", -2);

        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        if (installed && !isActive) {
            labels.add("设为当前表盘");
            actions.add(() -> runComponentOp("activate", pkg, cls, 15000L));
        }
        if (pos >= 0 && mainIdx > 0) {
            labels.add("上移");
            actions.add(() -> runMoveSlot(pkg, cls, -1));
        }
        if (pos >= 0 && mainIdx < groupSize - 1) {
            labels.add("下移");
            actions.add(() -> runMoveSlot(pkg, cls, 1));
        }
        if (pos >= 0) {
            labels.add("移入更多（不卸载）");
            actions.add(() -> runComponentOp("move-more", pkg, cls, 15000L));
        } else if (installed) {
            int maxSlots = lastInspect != null ? lastInspect.optInt("maxActiveSlots", 8) : 8;
            labels.add("放回轮播（最多 " + maxSlots + " 个）");
            actions.add(() -> runComponentOp("restore-main", pkg, cls, 15000L));
        }
        if (!isSystem) {
            labels.add(installed
                ? (isEngine ? "删除引擎表盘" : "删除并卸载 APK")
                : "清理残留条目");
            actions.add(() -> confirmUninstall(w));
        }

        if (labels.isEmpty()) {
            showWithCrown(new AlertDialog.Builder(host)
                .setTitle(label)
                .setMessage("系统内置表盘不可卸载。")
                .setPositiveButton("确定", null));
            return;
        }

        showWithCrown(new AlertDialog.Builder(host)
            .setTitle(label)
            .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
            .setNegativeButton("取消", null));
    }

    private void confirmUninstall(JSONObject w) {
        String label = w.optString("label", w.optString("packageName"));
        String pkg = w.optString("packageName");
        String cls = w.optString("className");
        boolean isEngine = w.optBoolean("isEngine", false);
        boolean installed = w.optBoolean("installed", false);

        String msg;
        if (isEngine && installed) {
            msg = "删除「" + label + "」的记录、缓存与引擎文件？删除前会自动备份。";
        } else if (installed) {
            msg = "删除「" + label + "」的记录、缓存与安装包？删除前会自动备份。";
        } else {
            msg = "清理「" + label + "」的残留记录与缓存？清理前会自动备份。";
        }

        showWithCrown(new AlertDialog.Builder(host)
            .setTitle(installed ? "确认删除" : "确认清理")
            .setMessage(msg)
            .setPositiveButton(installed ? "删除" : "清理", (d, which) -> runComponentOp("uninstall", pkg, cls, 25000L))
            .setNegativeButton("取消", null));
    }

    private void renderUnregisteredTab() {
        JSONArray unreg = lastInspect.optJSONArray("unregistered");
        rootList.addView(makeSectionHeader("待加载表盘 APK"));
        if (unreg == null || unreg.length() == 0) {
            rootList.addView(makeEmptyCard(
                "暂无待加载表盘。安装表盘 APK 后，点上方「刷新表盘」即可识别。"));
            Button goScan = makeWideButton("前往扫描表盘包", BTN_SEC, ACCENT);
            goScan.setOnClickListener(v -> {
                currentTab = 3;
                updateTabStyles();
                renderContent();
            });
            rootList.addView(goScan);
            return;
        }

        for (int i = 0; i < unreg.length(); i++) {
            JSONObject u = unreg.optJSONObject(i);
            if (u == null) {
                continue;
            }
            LinearLayout card = new LinearLayout(host);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(WatchStyle.touch(host, CARD, CARD_RADIUS));
            card.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(GAP);
            card.setLayoutParams(lp);

            card.addView(makeText(u.optString("label", u.optString("packageName")),
                13.5f, ACCENT, true));
            String meta = (u.optBoolean("systemApp") ? "系统内置" : "表盘 APK")
                + (u.optBoolean("hasMcuAssets") ? " · MCU" : "");
            card.addView(makeText(meta, 11f, TEXT, false));
            TextView pkgTv = makeText(u.optString("packageName"), 10f, MUTED, false);
            pkgTv.setSingleLine(true);
            pkgTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            card.addView(pkgTv);

            card.setOnClickListener(v -> showRegisterDialog(u));
            rootList.addView(card);
        }
    }

    private void showRegisterDialog(JSONObject u) {
        String label = u.optString("label", u.optString("packageName"));
        String pkg = u.optString("packageName");
        String cls = u.optString("className");
        String[] opts = {"加入轮播", "加入并设为当前"};
        showWithCrown(new AlertDialog.Builder(host)
            .setTitle("加载「" + label + "」")
            .setItems(opts, (d, which) -> {
                try {
                    JSONObject req = new JSONObject();
                    req.put("pkg", pkg);
                    req.put("cls", cls);
                    req.put("activate", which == 1);
                    runMutation("register", req, 20000L);
                } catch (Exception ignored) {
                }
            })
            .setNegativeButton("取消", null));
    }

    private void renderToolsTab() {
        rootList.addView(makeSectionHeader("本地安装"));
        rootList.addView(makeEmptyCard("把表盘 .apk 或引擎表盘 .zip 放到手表存储（如 Download 目录）后点击扫描："));

        Button scanBtn = makeWideButton("扫描表盘包", ACCENT, ACCENT_TEXT);
        scanBtn.setOnClickListener(v -> runScanFiles());
        rootList.addView(scanBtn);

        if (lastScannedFiles != null) {
            if (lastScannedFiles.length() == 0) {
                rootList.addView(makeEmptyCard("未在手表存储（Download、Documents 等目录）找到表盘包。"));
            } else {
                for (int i = 0; i < lastScannedFiles.length(); i++) {
                    JSONObject f = lastScannedFiles.optJSONObject(i);
                    if (f != null) {
                        rootList.addView(buildScannedFileCard(f));
                    }
                }
            }
        }

        rootList.addView(makeSectionHeader("配置备份"));
        Button backupBtn = makeWideButton("立即备份", BTN_SEC, ACCENT);
        backupBtn.setOnClickListener(v -> {
            try {
                JSONObject req = new JSONObject();
                req.put("reason", "manual");
                runRootOp("backup", req, 15000L, "正在备份配置…", data -> {
                    setNotice(data.optString("message", "备份成功"), false);
                    inspectedThisSession = false;
                    refreshInspect();
                });
            } catch (Exception ignored) {
            }
        });
        rootList.addView(backupBtn);

        JSONArray backups = lastInspect.optJSONArray("backups");
        if (backups == null || backups.length() == 0) {
            rootList.addView(makeEmptyCard("暂无备份，修改表盘时会自动备份。"));
        } else {
            for (int i = 0; i < backups.length(); i++) {
                JSONObject b = backups.optJSONObject(i);
                if (b != null) {
                    rootList.addView(buildBackupCard(b));
                }
            }
        }
    }

    private void runScanFiles() {
        runRootOp("scan-files", null, 20000L, "正在扫描存储…", data -> {
            lastScannedFiles = data != null ? data.optJSONArray("files") : new JSONArray();
            int n = lastScannedFiles == null ? 0 : lastScannedFiles.length();
            setNotice("发现 " + n + " 个表盘包", false);
            renderContent();
        });
    }

    private View buildScannedFileCard(JSONObject f) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(WatchStyle.touch(host, CARD, CARD_RADIUS));
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(GAP);
        card.setLayoutParams(lp);

        String kind = "engine_zip".equals(f.optString("kind")) ? "引擎表盘" : "表盘 APK";
        String label = f.optString("label", f.optString("name"));
        card.addView(makeText(label, 13f, TEXT, true));

        StringBuilder sub = new StringBuilder(kind);
        if (f.optBoolean("hasMcuAssets")) {
            sub.append(" · MCU");
        }
        if (f.optBoolean("hasVideos")) {
            sub.append(" · 视频");
        }
        sub.append(" · ").append(f.optString("name"));
        card.addView(makeText(sub.toString(), 11f, MUTED, false));
        card.setOnClickListener(v -> showInstallFileDialog(f));
        return card;
    }

    private void showInstallFileDialog(JSONObject f) {
        String kind = f.optString("kind");
        String path = f.optString("path");
        String label = f.optString("label", f.optString("name"));
        String op = "engine_zip".equals(kind) ? "install-zip" : "install-apk";

        String[] opts = {"安装并加入轮播", "安装并设为当前"};
        showWithCrown(new AlertDialog.Builder(host)
            .setTitle("安装「" + label + "」")
            .setItems(opts, (d, which) -> {
                try {
                    JSONObject req = new JSONObject();
                    req.put("path", path);
                    req.put("activate", which == 1);
                    runMutation(op, req, 35000L);
                } catch (Exception ignored) {
                }
            })
            .setNegativeButton("取消", null));
    }

    private static String backupReasonLabel(String reason) {
        if (reason == null) return "备份";
        switch (reason) {
            case "manual": return "手动备份";
            case "activate": return "换表盘前";
            case "move-more": return "移入更多前";
            case "restore-main": return "放回轮播前";
            case "reorder": return "调整顺序前";
            case "register": return "加载表盘前";
            case "install-zip": return "安装表盘前";
            case "uninstall": return "删除表盘前";
            case "pre-restore": return "回退前备份";
            default: return reason.isEmpty() ? "备份" : reason;
        }
    }

    private static String formatBackupTitle(String name, String timestamp, String reason) {
        String time = timestamp != null && timestamp.length() >= 13 ? timestamp : name;
        String formattedTime = time;
        if (time != null && time.length() >= 13 && time.charAt(8) == '-') {
            formattedTime = time.substring(4, 6) + "-" + time.substring(6, 8)
                + " " + time.substring(9, 11) + ":" + time.substring(11, 13);
        }
        return formattedTime + " · " + backupReasonLabel(reason);
    }

    private View buildBackupCard(JSONObject b) {
        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(WatchStyle.touch(host, CARD, CARD_RADIUS));
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(GAP);
        card.setLayoutParams(lp);

        String name = b.optString("name");
        String reason = b.optString("reason", "");
        String title = formatBackupTitle(name, b.optString("timestamp", ""), reason);
        card.addView(makeText(title, 12.5f, TEXT, true));
        String desktop = b.optString("desktop", "未知桌面");
        if (!b.optBoolean("compatible")) {
            card.addView(makeText(desktop + " · 不兼容", 11f, MUTED, false));
            return card;
        }
        card.addView(makeText(desktop + " · 点此恢复", 11f, MUTED, false));
        card.setOnClickListener(v -> showWithCrown(new AlertDialog.Builder(host)
            .setTitle("恢复配置？")
            .setMessage("恢复到「" + title + "」？不卸载 APK，回退前会自动备份。")
            .setPositiveButton("恢复", (d, which) -> {
                try {
                    JSONObject req = new JSONObject();
                    req.put("name", name);
                    runMutation("restore-backup", req, 20000L);
                } catch (Exception ignored) {
                }
            })
            .setNegativeButton("取消", null)));
        return card;
    }

    private void runComponentOp(String op, String pkg, String cls, long timeoutMs) {
        try {
            JSONObject req = new JSONObject();
            req.put("pkg", pkg);
            req.put("cls", cls);
            runMutation(op, req, timeoutMs);
        } catch (Exception ignored) {
        }
    }

    private void runMoveSlot(String pkg, String cls, int delta) {
        try {
            JSONObject req = new JSONObject();
            req.put("pkg", pkg);
            req.put("cls", cls);
            req.put("delta", delta);
            runMutation("move-slot", req, 15000L);
        } catch (Exception ignored) {
        }
    }

    private TextView makeSectionHeader(String title) {
        TextView tv = makeText(title, 12f, ACCENT, true);
        tv.setPadding(dp(2), dp(6), dp(2), dp(4));
        return tv;
    }

    private View makeEmptyCard(String msg) {
        TextView tv = makeText(msg, 11.5f, MUTED, false);
        tv.setBackground(WatchStyle.fill(host, CARD, CARD_RADIUS));
        tv.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(GAP);
        tv.setLayoutParams(lp);
        return tv;
    }

    private TextView makeText(String text, float sp, int color, boolean bold) {
        TextView tv = new TextView(host);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        if (bold) {
            tv.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return tv;
    }

    private Button makeWideButton(String text, int bg, int fg) {
        Button b = new Button(host);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        WatchStyle.styleButton(b, bg, fg);
        b.setMinHeight(dp(44));
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v, host.getResources().getDisplayMetrics()));
    }

    private float extractCrownScrollAxis(MotionEvent ev) {
        if (ev == null || ev.getActionMasked() != MotionEvent.ACTION_SCROLL) {
            return 0f;
        }
        int src = ev.getSource();
        if ((src & InputDevice.SOURCE_CLASS_POINTER) != 0) {
            return -ev.getAxisValue(MotionEvent.AXIS_VSCROLL);
        }
        if ((src & InputDevice.SOURCE_ROTARY_ENCODER) != 0) {
            return ev.getAxisValue(MotionEvent.AXIS_SCROLL);
        }
        return 0f;
    }

    private int consumeCrownDeltaPx(float axis) {
        float raw = axis * verticalScrollFactorPx + crownRemainderPx;
        int dy = Math.round(raw);
        crownRemainderPx = raw - dy;
        return dy;
    }

    private boolean handleCrownScrollOnScrollView(ScrollView sv, MotionEvent ev) {
        float axis = extractCrownScrollAxis(ev);
        if (axis == 0f) {
            return false;
        }
        int dy = consumeCrownDeltaPx(axis);
        if (dy != 0) {
            int before = sv.getScrollY();
            sv.scrollBy(0, dy);
            recordCrownHaptic(sv, sv.getScrollY() - before);
        }
        return true;
    }

    private void recordCrownHaptic(View feedbackTarget, int movedPx) {
        if (movedPx == 0) {
            crownHapticAccumPx = 0;
            return;
        }
        if ((crownHapticAccumPx > 0 && movedPx < 0) || (crownHapticAccumPx < 0 && movedPx > 0)) {
            crownHapticAccumPx = 0;
        }
        crownHapticAccumPx += movedPx;
        if (Math.abs(crownHapticAccumPx) >= dp(36)) {
            crownHapticAccumPx = 0;
            feedbackTarget.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    private void showWithCrown(AlertDialog.Builder builder) {
        AlertDialog dialog = builder.create();
        dialog.show();
        Window window = dialog.getWindow();
        if (window == null) {
            return;
        }
        Window.Callback orig = window.getCallback();
        if (orig == null) {
            return;
        }
        window.setCallback((Window.Callback) Proxy.newProxyInstance(
            Window.Callback.class.getClassLoader(),
            new Class<?>[] {Window.Callback.class},
            (proxy, method, args) -> {
                if ("dispatchGenericMotionEvent".equals(method.getName())
                        && args != null && args.length == 1
                        && args[0] instanceof MotionEvent
                        && handleDialogCrownScroll(dialog, (MotionEvent) args[0])) {
                    return true;
                }
                try {
                    return method.invoke(orig, args);
                } catch (InvocationTargetException ite) {
                    throw ite.getTargetException();
                }
            }));
    }

    private boolean handleDialogCrownScroll(AlertDialog dialog, MotionEvent ev) {
        float axis = extractCrownScrollAxis(ev);
        if (axis == 0f) {
            return false;
        }
        ListView lv = dialog.getListView();
        if (lv != null) {
            int dy = consumeCrownDeltaPx(axis);
            if (dy != 0) {
                boolean couldScroll = lv.canScrollVertically(dy > 0 ? 1 : -1);
                lv.scrollListBy(dy);
                if (couldScroll) {
                    recordCrownHaptic(lv, dy);
                }
            }
            return true;
        }
        Window w = dialog.getWindow();
        if (w != null) {
            ScrollView sv = findFirstScrollView(w.getDecorView());
            if (sv != null) {
                return handleCrownScrollOnScrollView(sv, ev);
            }
        }
        return false;
    }

    private static ScrollView findFirstScrollView(View v) {
        if (v instanceof ScrollView) {
            return (ScrollView) v;
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                ScrollView hit = findFirstScrollView(vg.getChildAt(i));
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }
}
