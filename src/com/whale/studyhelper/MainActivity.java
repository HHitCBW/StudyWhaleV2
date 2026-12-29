package com.whale.studyhelper;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * 精简宿主 Activity：
 * - 负责应用生命周期、完整性校验、免责声明与现代 WebUI 外壳（ModernUiShell）承载；
 * - 维护独立扫码登录浮层（loginWebView）、两级课程/章节学习计划、本地题库 SAF 导入导出与异步探测调度；
 * - 状态序列化与前端动作分发委托给 ModernUiBridge，领域模型与原生章节拉取委托给 ChaoxingModels。
 */
public class MainActivity extends Activity implements ModernUiBridge.Host {
    private static final String LOGIN_URL =
            "https://passport2.chaoxing.com/login?fid=&refer=https%3A%2F%2Fi.chaoxing.com";
    private static final String COURSE_BASE_URL =
            "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/interaction?moocDomain=https://mooc1-1.chaoxing.com/mooc-ans";
    private static final String STUDENTCOURSE_COOKIE_URL =
            "https://mooc2-ans.chaoxing.com/mooc2-ans/mycourse/studentcourse";
    private static final String ISSUES_URL = "https://github.com/HHitCBW/StudyWhaleV2/issues";
    private static final int REQ_EXPORT_QUIZ_CACHE = 301;
    private static final int REQ_IMPORT_QUIZ_CACHE = 302;
    private static final int REQ_IMPORT_DOM_RULES = 303;

    private final java.util.concurrent.atomic.AtomicBoolean updateDownloading = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile java.util.concurrent.atomic.AtomicBoolean updateCancelFlag = new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile boolean pendingApkInstall = false;

    private int BG, SURFACE, STROKE, NAVY, INK, BLUE, ON_PRIMARY;
    private int SOFT_BG, SOFT_STROKE, SOFT_TEXT, INPUT_BG, INPUT_STROKE, RIPPLE;
    private boolean darkMode;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable uiTick;
    private DeviceProfile deviceProfile;
    private Dialog disclaimerDialog;
    private boolean blocked = false;
    private volatile boolean destroyed = false;

    private ExecutorService bgExecutor;
    private volatile QuizCacheStore quizCacheStore;
    private volatile ReviewQueueStore reviewQueueStore;
    private String quizCacheQuery = "";

    // 1Hz 主线程快照缓存：基于共享单例版本号实现 O(1) 复用，避免每秒全量排序
    private long cachedReviewVersion = -1L;
    private String cachedReviewFilterKey = "";
    private ReviewQueueStore.QueryResult cachedReviewResult =
            new ReviewQueueStore.QueryResult(0, 0, Collections.<ReviewQueueStore.ReviewItem>emptyList());
    private String reviewQuery = "";
    private String reviewTypeFilter = "all";
    private int reviewLimit = ModernUiBridge.DEFAULT_REVIEW_PAGE_SIZE;
    private boolean lastServiceRunning = false;
    private boolean notifRequestedThisSession = false;
    private long cachedQuizVersion = -1L;
    private String cachedQuizQuery = null;
    private List<QuizCacheStore.Entry> cachedQuizEntries = Collections.emptyList();

    private ModernUiShell modernShell;
    private LinearLayout loginOverlay;
    private WebView loginWebView;
    private String loginBridgeToken = "";

    private final List<ChaoxingModels.Course> courses = new ArrayList<ChaoxingModels.Course>();
    private ChaoxingModels.Course selectedCourse = null;

    // v3 两级课程/章节学习计划与章节展开缓存
    private StudyPlanManager studyPlan = new StudyPlanManager();
    private String lastSyncedPlanJson = "";
    private final Map<String, List<ChaoxingModels.Chapter>> chapterCache =
            new LinkedHashMap<String, List<ChaoxingModels.Chapter>>();
    private final Set<String> expandedCourseKeys = new LinkedHashSet<String>();
    private final Set<String> loadingCourseKeys = new LinkedHashSet<String>();

    private boolean loggedIn = false;
    private boolean fetchingCourses = false;
    private long accountEpoch = 0L;
    private String chapterSummaryText = "";
    private String chapterHintText = "勾选课程直接加入队列，或点「展开」挑选具体章节。";

    // ---------------------------------------------------------------- 生命周期

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!IntegrityGuard.verify(this)) {
            blocked = true;
            Toast.makeText(this, "应用完整性校验失败，请从可信来源重新安装官方版本", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        destroyed = false;
        bgExecutor = Executors.newFixedThreadPool(2, new ThreadFactory() {
            private int seq = 0;
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "whale-ui-bg-" + (++seq));
                t.setDaemon(true);
                return t;
            }
        });
        studyPlan = Prefs.studyPlan(this);
        lastSyncedPlanJson = Prefs.studyPlanJson(this);

        uiTick = new Runnable() {
            @Override public void run() {
                refreshUi();
                ui.postDelayed(this, 1000);
            }
        };
        applyTheme();
        deviceProfile = DeviceProfile.detect(this);
        StudyState.deviceLine = deviceProfile.family + "/" + deviceProfile.engineProfile
                + "/wv" + (deviceProfile.webviewMajor > 0 ? deviceProfile.webviewMajor : "?");
        StudyState.log("机型自适应：" + deviceProfile.describe);
        Prefs.clearManagedCache(this);
        buildHostUi();
        warmupSharedStoresAsync();

        try {
            FishLog fl = Prefs.fishLog(this);
            fl.markOpened(System.currentTimeMillis());
            Prefs.saveFishLog(this, fl);
        } catch (Throwable ignored) {}

        startLoginFlow();
        handleIncomingIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (blocked) return;
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        boolean openLogin = intent.getBooleanExtra(StudyWebService.EXTRA_OPEN_LOGIN, false);
        boolean captchaAlert = intent.getBooleanExtra(StudyWebService.EXTRA_CAPTCHA_ALERT, false);
        if (openLogin) {
            intent.removeExtra(StudyWebService.EXTRA_OPEN_LOGIN);
            StudyState.needLogin = false;
            openLoginOverlay(true);
        }
        if (captchaAlert) {
            intent.removeExtra(StudyWebService.EXTRA_CAPTCHA_ALERT);
            StudyState.captchaAlert = true;
            syncModernShell();
            if (modernShell != null) {
                modernShell.evalJs("window.__whaleFocusCaptcha && window.__whaleFocusCaptcha();");
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (blocked) return;
        maybeShowDisclaimer();
        refreshUi();
        ui.removeCallbacks(uiTick);
        ui.post(uiTick);
        if (pendingApkInstall) {
            pendingApkInstall = false;
            if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls()) {
                launchApkInstaller();
            }
        }
    }

    @Override
    protected void onPause() {
        if (blocked) { super.onPause(); return; }
        ui.removeCallbacks(uiTick);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (blocked) { super.onBackPressed(); return; }
        if (loginOverlay != null && loginOverlay.getVisibility() == View.VISIBLE) {
            closeLoginOverlay();
            return;
        }
        if (modernShell != null && modernShell.isVisible()) {
            modernShell.handleBack(new Runnable() {
                @Override public void run() { finish(); }
            });
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (blocked) { super.onDestroy(); return; }
        ui.removeCallbacksAndMessages(null);
        if (bgExecutor != null) {
            try { bgExecutor.shutdownNow(); } catch (Throwable ignored) {}
        }
        if (modernShell != null) modernShell.destroy();
        if (loginWebView != null) {
            try {
                loginWebView.stopLoading();
                loginWebView.destroy();
            } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (blocked || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        if (requestCode == REQ_EXPORT_QUIZ_CACHE) {
            handleExportQuizCacheResult(uri);
        } else if (requestCode == REQ_IMPORT_QUIZ_CACHE) {
            handleImportQuizCacheResult(uri);
        } else if (requestCode == REQ_IMPORT_DOM_RULES) {
            handleImportDomRulesResult(uri);
        }
    }

    // ---------------------------------------------------------------- 进程内共享题库与待复核单例预热

    private void warmupSharedStoresAsync() {
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
        try {
            bgExecutor.execute(new Runnable() {
                @Override public void run() {
                    try {
                        quizCacheStore = QuizCacheStore.shared(MainActivity.this);
                        reviewQueueStore = ReviewQueueStore.shared(MainActivity.this);
                    } catch (Throwable ignored) {}
                    if (!destroyed) {
                        ui.post(new Runnable() {
                            @Override public void run() {
                                if (!destroyed) syncModernShell();
                            }
                        });
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    private QuizCacheStore ensureQuizStore() {
        QuizCacheStore s = quizCacheStore;
        if (s == null) {
            s = QuizCacheStore.shared(this);
            quizCacheStore = s;
        }
        return s;
    }

    private ReviewQueueStore ensureReviewStore() {
        ReviewQueueStore s = reviewQueueStore;
        if (s == null) {
            s = ReviewQueueStore.shared(this);
            reviewQueueStore = s;
        }
        return s;
    }

    // ---------------------------------------------------------------- 主题与宿主布局

    private void applyTheme() {
        String prefDark = Prefs.darkModePref(this);
        if ("dark".equals(prefDark)) {
            darkMode = true;
        } else if ("light".equals(prefDark)) {
            darkMode = false;
        } else {
            int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            darkMode = mode == Configuration.UI_MODE_NIGHT_YES;
        }
        Themes.Palette p = Themes.byId(Prefs.themeId(this)).of(darkMode);
        BG = p.bg; SURFACE = p.surface; STROKE = p.stroke; NAVY = p.navy;
        INK = p.ink; BLUE = p.accent; ON_PRIMARY = p.onPrimary;
        SOFT_BG = p.softBg; SOFT_STROKE = p.softStroke; SOFT_TEXT = p.softText;
        INPUT_BG = p.inputBg; INPUT_STROKE = p.inputStroke; RIPPLE = p.ripple;
        try {
            getWindow().setStatusBarColor(darkMode ? p.bg : p.navy);
            getWindow().setNavigationBarColor(darkMode ? p.bg : p.surface);
        } catch (Throwable ignored) {}
    }

    private void buildHostUi() {
        FrameLayout rootHost = new FrameLayout(this);
        rootHost.setBackgroundColor(BG);

        modernShell = new ModernUiShell(this, new ModernUiShell.Listener() {
            @Override public void onAction(String action, String arg) {
                ModernUiBridge.dispatchAction(MainActivity.this, MainActivity.this, action, arg);
                syncModernShell();
            }
        });
        rootHost.addView(modernShell.view(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 独立扫码登录浮层（平时隐藏，点击「扫码登录」时展示，登录成功后自动收起）
        loginOverlay = new LinearLayout(this);
        loginOverlay.setOrientation(LinearLayout.VERTICAL);
        loginOverlay.setBackgroundColor(BG);
        loginOverlay.setVisibility(View.GONE);

        LinearLayout ovBar = new LinearLayout(this);
        ovBar.setOrientation(LinearLayout.HORIZONTAL);
        ovBar.setGravity(Gravity.CENTER_VERTICAL);
        ovBar.setPadding(dp(16), dp(14), dp(16), dp(12));
        ovBar.setBackgroundColor(SURFACE);

        TextView ovTitle = text("扫码登录学习通", 17, NAVY);
        ovTitle.setTypeface(Typeface.DEFAULT_BOLD);
        ovBar.addView(ovTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button ovRefresh = button("刷新", false);
        ovRefresh.setMinHeight(dp(36));
        ovRefresh.setPadding(dp(12), dp(6), dp(12), dp(6));
        ovRefresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadLoginPage(); }
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.rightMargin = dp(8);
        ovBar.addView(ovRefresh, rLp);

        Button ovClose = button("关闭", true);
        ovClose.setMinHeight(dp(36));
        ovClose.setPadding(dp(14), dp(6), dp(14), dp(6));
        ovClose.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeLoginOverlay(); }
        });
        ovBar.addView(ovClose);
        loginOverlay.addView(ovBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        loginWebView = new WebView(this);
        configureLoginWebView();
        loginOverlay.addView(loginWebView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rootHost.addView(loginOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(rootHost);
        syncModernShell();
    }

    private void openLoginOverlay(boolean forceReload) {
        if (loginOverlay == null || loginWebView == null) return;
        loginOverlay.setBackgroundColor(BG);
        loginOverlay.setVisibility(View.VISIBLE);
        if (forceReload || !loggedIn) {
            loadLoginPage();
        }
    }

    private void closeLoginOverlay() {
        if (loginOverlay == null || loginOverlay.getVisibility() != View.VISIBLE) return;
        loginOverlay.setVisibility(View.GONE);
        syncModernShell();
    }

    private void refreshUi() {
        if (StudyState.needLogin && !loggedIn && loginWebView != null
                && !ChaoxingModels.isLoginUrl(loginWebView.getUrl())) {
            StudyState.needLogin = false;
            loadLoginPage();
        }
        // 任务从运行态结束时，让章节缓存失效，重新展开即可看到最新进度
        if (lastServiceRunning && !StudyState.serviceRunning) {
            chapterCache.clear();
            expandedCourseKeys.clear();
        }
        lastServiceRunning = StudyState.serviceRunning;

        // 同步后台服务推进的学习计划游标
        String latestPlanJson = Prefs.studyPlanJson(this);
        if (!latestPlanJson.equals(lastSyncedPlanJson)) {
            studyPlan = StudyPlanManager.fromJson(latestPlanJson);
            lastSyncedPlanJson = latestPlanJson;
        }
        syncModernShell();
    }

    private void syncModernShell() {
        if (modernShell == null || destroyed) return;
        modernShell.sync(ModernUiBridge.buildStateJson(this, darkMode, this));
    }

    // ---------------------------------------------------------------- ModernUiBridge.Host

    @Override public boolean isLoggedIn() { return loggedIn; }
    @Override public List<ChaoxingModels.Course> getCourses() { return courses; }
    @Override public ChaoxingModels.Course getSelectedCourse() { return selectedCourse; }
    @Override public String getChapterSummary() { return chapterSummaryText; }
    @Override public String getChapterHint() { return chapterHintText; }
    @Override public String getVersionName() { return versionName(); }

    @Override public StudyPlanManager getStudyPlan() { return studyPlan; }

    @Override
    public List<ChaoxingModels.Chapter> getCachedChapters(String courseKey) {
        if (courseKey == null || courseKey.isEmpty()) return null;
        return chapterCache.get(courseKey);
    }

    @Override
    public boolean isCourseExpanded(String courseKey) {
        return courseKey != null && expandedCourseKeys.contains(courseKey);
    }

    @Override
    public boolean isCourseLoading(String courseKey) {
        return courseKey != null && loadingCourseKeys.contains(courseKey);
    }

    private ChaoxingModels.Course findCourseByKey(String courseKey) {
        if (courseKey == null || courseKey.isEmpty()) return null;
        for (ChaoxingModels.Course c : courses) {
            if (c != null && courseKey.equals(c.key())) return c;
        }
        return null;
    }

    private void persistPlanAndNotify() {
        Prefs.saveStudyPlan(this, studyPlan);
        lastSyncedPlanJson = Prefs.studyPlanJson(this);
        if (StudyState.serviceRunning) {
            StudyWebService.notifyPlanUpdated(this);
        }
        syncModernShell();
    }

    @Override
    public void onToggleCourseSelect(String courseKey) {
        ChaoxingModels.Course c = findCourseByKey(courseKey);
        if (c == null) return;
        boolean added = studyPlan.toggleCourseSelect(c);
        if (added) {
            selectedCourse = c;
        } else if (selectedCourse != null && courseKey.equals(selectedCourse.key())) {
            selectedCourse = null;
        }
        persistPlanAndNotify();
    }

    private String readChaoxingCookie(String primaryUrl) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            if (primaryUrl != null && !primaryUrl.isEmpty()) {
                String c = cm.getCookie(primaryUrl);
                if (c != null && !c.trim().isEmpty()) return c;
            }
            String[] fallbacks = {
                    "https://mooc2-ans.chaoxing.com/",
                    "https://mooc1.chaoxing.com/",
                    "https://chaoxing.com/"
            };
            for (String u : fallbacks) {
                String c = cm.getCookie(u);
                if (c != null && !c.trim().isEmpty()) return c;
            }
            return "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    @Override
    public void onExpandCourse(final String courseKey) {
        if (courseKey == null || courseKey.isEmpty()) return;
        if (expandedCourseKeys.contains(courseKey)) {
            expandedCourseKeys.remove(courseKey);
            syncModernShell();
            return;
        }
        final ChaoxingModels.Course c = findCourseByKey(courseKey);
        if (c == null) return;
        expandedCourseKeys.add(courseKey);
        if (chapterCache.containsKey(courseKey)) {
            syncModernShell();
            return;
        }
        if (!loggedIn) {
            expandedCourseKeys.remove(courseKey);
            toast("请先扫码登录学习通");
            openLoginOverlay(false);
            return;
        }
        if (loadingCourseKeys.contains(courseKey)) return;
        loadingCourseKeys.add(courseKey);
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) {
            loadingCourseKeys.remove(courseKey);
            syncModernShell();
            return;
        }
        syncModernShell();

        final String cookieHeader = readChaoxingCookie(STUDENTCOURSE_COOKIE_URL);
        final long reqEpoch = accountEpoch;
        try {
            bgExecutor.execute(new Runnable() {
                @Override public void run() {
                    ChaoxingModels.ChapterParseResult fetched;
                    try {
                        fetched = ChaoxingModels.fetchChaptersNative(c, cookieHeader, StudyWebService.DESKTOP_UA);
                    } catch (Throwable t) {
                        fetched = new ChaoxingModels.ChapterParseResult();
                        fetched.error = t.getClass().getSimpleName();
                    }
                    final ChaoxingModels.ChapterParseResult res = fetched;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            loadingCourseKeys.remove(courseKey);
                            if (destroyed || reqEpoch != accountEpoch) return;
                            if ("need_login".equals(res.error)) {
                                expandedCourseKeys.remove(courseKey);
                                loggedIn = false;
                                StudyState.needLogin = true;
                                StudyState.log("读取《" + c.title + "》章节时登录失效，需重新扫码");
                                toast("学习通登录已失效，请重新扫码");
                                openLoginOverlay(true);
                                syncModernShell();
                                return;
                            }
                            if (!res.error.isEmpty()) {
                                StudyState.log("读取《" + c.title + "》章节失败：" + res.error);
                                toast("读取章节失败：" + res.error);
                                syncModernShell();
                                return;
                            }
                            chapterCache.put(courseKey, res.chapters);
                            chapterHintText = "《" + c.title + "》共 " + res.chapters.size()
                                    + " 节，已完成 " + res.finishedCount + " 节";
                            StudyState.log("读取《" + c.title + "》章节完成：共 " + res.chapters.size()
                                    + " 节，已完成 " + res.finishedCount + " 节");
                            syncModernShell();
                        }
                    });
                }
            });
        } catch (Throwable t) {
            loadingCourseKeys.remove(courseKey);
            toast("读取章节失败：" + t.getClass().getSimpleName());
            syncModernShell();
        }
    }

    @Override
    public void onToggleChapterSelect(String courseKey, String chapterId) {
        ChaoxingModels.Course c = findCourseByKey(courseKey);
        if (c == null) return;
        List<ChaoxingModels.Chapter> cached = chapterCache.get(courseKey);
        studyPlan.toggleChapterSelect(c, chapterId, cached);
        if (!studyPlan.isSelected(courseKey) && selectedCourse != null && courseKey.equals(selectedCourse.key())) {
            selectedCourse = null;
        }
        persistPlanAndNotify();
    }

    @Override
    public void onSelectAllPendingChapters(String courseKey) {
        ChaoxingModels.Course c = findCourseByKey(courseKey);
        if (c == null) return;
        studyPlan.selectAllPending(c);
        persistPlanAndNotify();
    }

    @Override
    public void onClearCourseChapters(String courseKey) {
        studyPlan.clearCourse(courseKey);
        if (selectedCourse != null && courseKey != null && courseKey.equals(selectedCourse.key())) {
            selectedCourse = null;
        }
        persistPlanAndNotify();
    }

    @Override
    public void onMoveCourseOrder(String courseKey, int delta) {
        // 未启动的新计划调序时游标保持队首 0；仅在运行中或存在未完续学断点时才跟随原当前课程
        boolean trackCursor = StudyState.serviceRunning || studyPlan.hasStartedProgress();
        if (studyPlan.moveOrder(courseKey, delta, trackCursor)) {
            persistPlanAndNotify();
        }
    }

    @Override
    public void onToggleSequentialUnlock(String courseKey, boolean enabled) {
        ChaoxingModels.Course c = findCourseByKey(courseKey);
        if (c == null) return;
        studyPlan.toggleSequentialUnlock(c, enabled);
        persistPlanAndNotify();
    }

    @Override
    public void onRestartPlanFromTop() {
        if (StudyState.serviceRunning) {
            toast("请先停止当前运行中的刷课任务");
            return;
        }
        if (studyPlan.isEmpty()) {
            toast("请先勾选至少一门课程或章节");
            return;
        }
        studyPlan.resetAllProgress();
        persistPlanAndNotify();
        startStudyPlan();
    }

    @Override
    public void onRetryFailedCourses() {
        if (StudyState.serviceRunning) {
            toast("请先停止当前运行中的刷课任务");
            return;
        }
        PlanRunReport report = Prefs.lastRunReport(this);
        if (report == null || !report.hasIssues()) {
            toast("上次运行没有需要重试的失败课程");
            return;
        }
        List<String> failedKeys = report.failedCourseKeys();
        if (failedKeys.isEmpty()) {
            toast("未找到可重试的失败课程记录");
            return;
        }
        studyPlan.clearAll();
        int added = 0;
        for (String key : failedKeys) {
            ChaoxingModels.Course c = findCourseByKey(key);
            if (c != null && studyPlan.toggleCourseSelect(c)) {
                added++;
            }
        }
        if (added == 0) {
            toast("请先刷新课程列表后再重试失败课程");
            return;
        }
        selectedCourse = null;
        persistPlanAndNotify();
        toast("已将 " + added + " 门失败/受阻课程加入计划，点「开始刷课」重试");
    }

    @Override
    public void onDismissRunReport() {
        Prefs.saveLastRunReport(this, null);
        syncModernShell();
    }

    private void deliverAiTestResult(final String slot, final AiProbe.Result res) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (destroyed || modernShell == null) return;
                modernShell.evalJs("window.__whaleAiTestResult && window.__whaleAiTestResult("
                        + res.toJson(slot) + ");");
            }
        });
    }

    @Override
    public void onTestAi(String slot, String base, String model, String key) {
        final String safeSlot = "backup".equals(slot) ? "backup" : ("vision".equals(slot) ? "vision" : "primary");
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) {
            deliverAiTestResult(safeSlot, new AiProbe.Result(false, 0L, 0, "tls_or_network", "后台任务不可用"));
            return;
        }
        final String reqBase = (base != null && !base.trim().isEmpty())
                ? base.trim()
                : ("backup".equals(safeSlot) ? Prefs.apiBackupBase(this)
                : ("vision".equals(safeSlot) ? Prefs.apiVisionBase(this) : Prefs.apiBase(this)));
        final String reqModel = (model != null && !model.trim().isEmpty())
                ? model.trim()
                : ("backup".equals(safeSlot) ? Prefs.apiBackupModel(this)
                : ("vision".equals(safeSlot) ? Prefs.apiVisionModel(this) : Prefs.apiModel(this)));
        final String reqKey = (key != null && !key.trim().isEmpty())
                ? key.trim()
                : ("backup".equals(safeSlot) ? Prefs.apiBackupKey(this)
                : ("vision".equals(safeSlot) ? Prefs.apiVisionKey(this) : Prefs.apiKey(this)));

        try {
            bgExecutor.execute(new Runnable() {
                @Override public void run() {
                    AiProbe.Result res;
                    try {
                        res = AiProbe.probe(reqBase, reqModel, reqKey, StudyWebService.DESKTOP_UA);
                    } catch (Throwable t) {
                        res = new AiProbe.Result(false, 0L, 0, "tls_or_network",
                                "探测异常（" + t.getClass().getSimpleName() + "）");
                    }
                    deliverAiTestResult(safeSlot, res);
                }
            });
        } catch (Throwable t) {
            deliverAiTestResult(safeSlot, new AiProbe.Result(false, 0L, 0, "tls_or_network",
                    "无法启动探测任务（" + t.getClass().getSimpleName() + "）"));
        }
    }

    private void deliverUpdateResult(final UpdateChecker.UpdateResult res) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (destroyed || modernShell == null) return;
                modernShell.evalJs("window.__whaleUpdateResult && window.__whaleUpdateResult("
                        + res.toJson() + ");");
            }
        });
    }

    @Override
    public void onCheckUpdate() {
        final String curVer = versionName();
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) {
            deliverUpdateResult(new UpdateChecker.UpdateResult(
                    false, false, curVer, "", "", "", UpdateChecker.FALLBACK_RELEASES_URL, "后台任务不可用"));
            return;
        }
        try {
            bgExecutor.execute(new Runnable() {
                @Override public void run() {
                    UpdateChecker.UpdateResult res;
                    try {
                        res = UpdateChecker.fetchLatest(curVer);
                    } catch (Throwable t) {
                        res = new UpdateChecker.UpdateResult(
                                false, false, curVer, "", "", "",
                                UpdateChecker.FALLBACK_RELEASES_URL,
                                "检查更新异常（" + t.getClass().getSimpleName() + "）");
                    }
                    deliverUpdateResult(res);
                }
            });
        } catch (Throwable t) {
            deliverUpdateResult(new UpdateChecker.UpdateResult(
                    false, false, curVer, "", "", "",
                    UpdateChecker.FALLBACK_RELEASES_URL,
                    "无法启动更新检查（" + t.getClass().getSimpleName() + "）"));
        }
    }

    @Override
    public void onOpenExternalUrl(String url) {
        if (!UpdateChecker.isAllowedReleaseUrl(url)) {
            toast("安全限制：仅允许打开官方发布页链接");
            return;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            toast("无法打开外部浏览器，请手动访问 GitHub Releases");
        }
    }

    private void deliverUpdateProgress(final String status, final int progress,
                                       final long downloaded, final long total, final String message) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (destroyed || modernShell == null) return;
                try {
                    JSONObject j = new JSONObject();
                    j.put("status", status);
                    j.put("progress", progress);
                    j.put("downloaded", downloaded);
                    j.put("total", total);
                    j.put("message", message == null ? "" : message);
                    modernShell.evalJs("window.__whaleUpdateProgress && window.__whaleUpdateProgress(" + j.toString() + ");");
                } catch (Throwable ignored) {}
            }
        });
    }

    @Override
    public void onStartInAppUpdate(final String apkUrl, final String expectedSha256) {
        if (!UpdateChecker.isAllowedApkAssetUrl(apkUrl)) {
            deliverUpdateProgress("error", 0, 0, 0, "安装包直链未通过官方白名单校验");
            return;
        }
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) {
            deliverUpdateProgress("error", 0, 0, 0, "后台任务不可用");
            return;
        }
        if (!updateDownloading.compareAndSet(false, true)) {
            toast("正在下载更新包，请稍候…");
            return;
        }
        final java.util.concurrent.atomic.AtomicBoolean cancel = new java.util.concurrent.atomic.AtomicBoolean(false);
        updateCancelFlag = cancel;
        deliverUpdateProgress("downloading", 0, 0, 0, "正在连接官方下载节点…");
        bgExecutor.execute(new Runnable() {
            @Override public void run() {
                try {
                    java.io.File dest = ApkUpdateProvider.apkFile(MainActivity.this);
                    UpdateChecker.DownloadResult r = UpdateChecker.downloadApk(
                            apkUrl, expectedSha256, dest, cancel,
                            new UpdateChecker.DownloadListener() {
                                @Override public void onProgress(int pct, long dl, long tot) {
                                    deliverUpdateProgress("downloading", pct, dl, tot, "");
                                }
                            });
                    if (r.cancelled) {
                        deliverUpdateProgress("cancelled", 0, 0, 0, "已取消下载");
                        return;
                    }
                    if (!r.ok) {
                        deliverUpdateProgress("error", 0, 0, 0, r.error);
                        return;
                    }
                    deliverUpdateProgress("ready", 100, dest.length(), dest.length(), "校验通过，正在拉起系统安装…");
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (!destroyed) requestInstallDownloadedApk();
                        }
                    });
                } finally {
                    updateDownloading.set(false);
                }
            }
        });
    }

    @Override
    public void onCancelInAppUpdate() {
        java.util.concurrent.atomic.AtomicBoolean c = updateCancelFlag;
        if (c != null) c.set(true);
    }

    private void requestInstallDownloadedApk() {
        java.io.File apk = ApkUpdateProvider.apkFile(this);
        if (!apk.isFile()) {
            toast("未找到已下载的安装包，请重试");
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingApkInstall = true;
            toast("请允许「安装未知应用」，返回后将自动开始安装");
            try {
                Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName()));
                startActivity(perm);
            } catch (Throwable t) {
                pendingApkInstall = false;
                toast("无法跳转安装授权页，请在系统设置中手动允许本应用安装未知应用");
            }
            return;
        }
        launchApkInstaller();
    }

    private void launchApkInstaller() {
        java.io.File apk = ApkUpdateProvider.apkFile(this);
        if (!apk.isFile()) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(ApkUpdateProvider.APK_URI, ApkUpdateProvider.APK_MIME);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            toast("无法调起系统安装器：" + t.getClass().getSimpleName());
        }
    }

    @Override
    public ReviewQueueStore.QueryResult getReviewQueryResult() {
        ReviewQueueStore store = reviewQueueStore;
        if (store == null) {
            return new ReviewQueueStore.QueryResult(0, 0, Collections.<ReviewQueueStore.ReviewItem>emptyList());
        }
        long ver = store.version();
        String key = reviewQuery + "\u001f" + reviewTypeFilter + "\u001f" + reviewLimit;
        if (ver != cachedReviewVersion || !key.equals(cachedReviewFilterKey)) {
            cachedReviewResult = store.query(reviewQuery, reviewTypeFilter, reviewLimit);
            cachedReviewVersion = ver;
            cachedReviewFilterKey = key;
        }
        return cachedReviewResult;
    }

    @Override
    public String getReviewQuery() {
        return reviewQuery;
    }

    @Override
    public String getReviewTypeFilter() {
        return reviewTypeFilter;
    }

    @Override
    public int getReviewLimit() {
        return reviewLimit;
    }

    @Override
    public void onSetReviewFilter(String query, String typeFilter, int limit) {
        reviewQuery = query == null ? "" : query.trim();
        String tf = typeFilter == null ? "all" : typeFilter.trim().toLowerCase(java.util.Locale.ROOT);
        if (!"all".equals(tf) && !"objective".equals(tf) && !"subjective".equals(tf)) {
            tf = "all";
        }
        reviewTypeFilter = tf;
        reviewLimit = Math.max(ModernUiBridge.DEFAULT_REVIEW_PAGE_SIZE,
                Math.min(ReviewQueueStore.MAX_ITEMS, limit));
        cachedReviewVersion = -1L;
        syncModernShell();
    }

    @Override
    public List<QuizCacheStore.Entry> getQuizCacheEntries(String query) {
        QuizCacheStore store = quizCacheStore;
        if (store == null) return Collections.emptyList();
        String q = query == null ? "" : query;
        long ver = store.version();
        if (ver != cachedQuizVersion || !q.equals(cachedQuizQuery)) {
            cachedQuizEntries = store.search(q, 50);
            cachedQuizVersion = ver;
            cachedQuizQuery = q;
        }
        return cachedQuizEntries;
    }

    @Override
    public int getQuizCacheCount() {
        QuizCacheStore store = quizCacheStore;
        return store == null ? 0 : store.size();
    }

    @Override
    public int getQuizCacheTotalHits() {
        QuizCacheStore store = quizCacheStore;
        return store == null ? 0 : store.totalHits();
    }

    @Override
    public String getQuizCacheQuery() {
        return quizCacheQuery;
    }

    @Override
    public void onSearchQuizCache(String query) {
        quizCacheQuery = query == null ? "" : query.trim();
        syncModernShell();
    }

    @Override
    public void onExportQuizCache() {
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json");
            i.putExtra(Intent.EXTRA_TITLE, "studywhale-quiz-cache.json");
            startActivityForResult(i, REQ_EXPORT_QUIZ_CACHE);
        } catch (Throwable t) {
            toast("无法启动系统文件导出器");
        }
    }

    @Override
    public void onImportQuizCache() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
            startActivityForResult(i, REQ_IMPORT_QUIZ_CACHE);
        } catch (Throwable t) {
            try {
                Intent fallback = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                fallback.addCategory(Intent.CATEGORY_OPENABLE);
                fallback.setType("application/json");
                startActivityForResult(fallback, REQ_IMPORT_QUIZ_CACHE);
            } catch (Throwable t2) {
                toast("无法启动系统文件选择器");
            }
        }
    }

    private void handleExportQuizCacheResult(final Uri uri) {
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
        try {
            bgExecutor.execute(new Runnable() {
                @Override public void run() {
                    OutputStream os = null;
                    try {
                        QuizCacheStore store = ensureQuizStore();
                        String json = store.exportJson();
                        int count = store.size();
                        os = getContentResolver().openOutputStream(uri, "wt");
                        if (os == null) os = getContentResolver().openOutputStream(uri);
                        if (os == null) throw new IllegalStateException("无法打开目标文件");
                        os.write(json.getBytes(StandardCharsets.UTF_8));
                        os.flush();
                        postToast("本地题库已导出（共 " + count + " 条）");
                    } catch (Throwable t) {
                        postToast("导出失败：" + t.getClass().getSimpleName());
                    } finally {
                        if (os != null) try { os.close(); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable t) {
            toast("导出失败：" + t.getClass().getSimpleName());
        }
    }

    private void handleImportQuizCacheResult(final Uri uri) {
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
        try {
            bgExecutor.execute(new Runnable() {
                @Override public void run() {
                    InputStream in = null;
                    try {
                        in = getContentResolver().openInputStream(uri);
                        if (in == null) {
                            postToast("导入失败：无法读取所选文件");
                            return;
                        }
                        // 在进入完整内存缓冲前严格按 MAX_IMPORT_BYTES + 1 截断，防止大文件 OOM
                        int limit = QuizCacheStore.MAX_IMPORT_BYTES + 1;
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        int total = 0;
                        int n;
                        while ((n = in.read(buf, 0, Math.min(buf.length, limit - total))) > 0) {
                            bos.write(buf, 0, n);
                            total += n;
                            if (total >= limit) break;
                        }
                        if (total > QuizCacheStore.MAX_IMPORT_BYTES) {
                            postToast("导入失败：文件超过 5 MB 大小上限");
                            return;
                        }
                        String raw = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                        final QuizCacheStore.ImportStats st = ensureQuizStore().importJson(raw);
                        ui.post(new Runnable() {
                            @Override public void run() {
                                if (destroyed) return;
                                if (!st.error.isEmpty()) {
                                    toast("导入失败：" + translateImportError(st.error));
                                } else {
                                    toast("导入完成：新增 " + st.imported + " 条，更新 " + st.updated
                                            + " 条，跳过 " + st.skipped + " 条");
                                }
                                syncModernShell();
                            }
                        });
                    } catch (Throwable t) {
                        postToast("导入失败：" + t.getClass().getSimpleName());
                    } finally {
                        if (in != null) try { in.close(); } catch (Throwable ignored) {}
                    }
                }
            });
        } catch (Throwable t) {
            toast("导入失败：" + t.getClass().getSimpleName());
        }
    }

    private static String translateImportError(String code) {
        if ("file_too_large".equals(code)) return "文件超过 5 MB 大小上限";
        if ("invalid_json".equals(code)) return "JSON 格式无效";
        if ("unsupported_schema_version".equals(code)) return "题库版本不兼容";
        if ("invalid_entries".equals(code)) return "题库条目格式无效";
        if ("empty_json".equals(code)) return "文件内容为空";
        return code;
    }

    private void postToast(final String msg) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (!destroyed) toast(msg);
            }
        });
    }

    @Override
    public void onDeleteQuizCache(final String fp) {
        if (fp == null || fp.trim().isEmpty() || destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
        try {
            bgExecutor.execute(new Runnable() {
                @Override public void run() {
                    final boolean ok = ensureQuizStore().delete(fp);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (destroyed) return;
                            if (ok) toast("已删除该条题库缓存");
                            syncModernShell();
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    @Override
    public void onClearQuizCache() {
        new AlertDialog.Builder(this)
                .setTitle("清空本地题库？")
                .setMessage("将清空本机缓存的全部客观题答案（不可撤销，建议先导出备份）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认清空", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
                        try {
                            bgExecutor.execute(new Runnable() {
                                @Override public void run() {
                                    ensureQuizStore().clear();
                                    ui.post(new Runnable() {
                                        @Override public void run() {
                                            if (destroyed) return;
                                            toast("已清空本地题库");
                                            syncModernShell();
                                        }
                                    });
                                }
                            });
                        } catch (Throwable ignored) {}
                    }
                })
                .show();
    }

    @Override
    public void onResolveReview(final String id) {
        if (id == null || id.trim().isEmpty() || destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
        try {
            bgExecutor.execute(new Runnable() {
                @Override public void run() {
                    final boolean ok = ensureReviewStore().resolve(id);
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (destroyed) return;
                            if (ok) toast("已标记为已处理");
                            syncModernShell();
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    @Override
    public void onClearReview() {
        new AlertDialog.Builder(this)
                .setTitle("清空待复核队列？")
                .setMessage("将清空当前全部待复核题目记录。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认清空", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) {
                        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
                        try {
                            bgExecutor.execute(new Runnable() {
                                @Override public void run() {
                                    ensureReviewStore().clear();
                                    ui.post(new Runnable() {
                                        @Override public void run() {
                                            if (destroyed) return;
                                            toast("已清空待复核队列");
                                            syncModernShell();
                                        }
                                    });
                                }
                            });
                        } catch (Throwable ignored) {}
                    }
                })
                .show();
    }

    @Override
    public void onDismissCaptchaAlert() {
        StudyState.captchaAlert = false;
        StudyState.captchaDetail = "";
        syncModernShell();
    }

    @Override
    public void onEditQuizCache(final String fp, final String answerText) {
        if (fp == null || fp.trim().isEmpty() || answerText == null || answerText.trim().isEmpty()) {
            toast("答案不能为空");
            return;
        }
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
        final List<String> answers = splitAnswerLines(answerText);
        bgExecutor.execute(new Runnable() {
            @Override public void run() {
                final boolean ok = ensureQuizStore().updateAnswer(fp, answers);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed) return;
                        toast(ok ? "题库答案已更新 ✓" : "更新失败：条目不存在");
                        syncModernShell();
                    }
                });
            }
        });
    }

    private void deliverReviewCommitResult(final boolean ok, final String kind, final String message) {
        ui.post(new Runnable() {
            @Override public void run() {
                if (destroyed) return;
                toast(message);
                syncModernShell();
                if (modernShell != null) {
                    try {
                        JSONObject j = new JSONObject();
                        j.put("ok", ok);
                        j.put("kind", kind == null ? "" : kind);
                        j.put("message", message == null ? "" : message);
                        modernShell.evalJs("window.__whaleReviewCommitResult && window.__whaleReviewCommitResult("
                                + j.toString() + ");");
                    } catch (Throwable ignored) {}
                }
            }
        });
    }

    @Override
    public void onCommitReviewToCache(final String reviewId, final String answerText) {
        if (reviewId == null || reviewId.trim().isEmpty() || answerText == null || answerText.trim().isEmpty()) {
            deliverReviewCommitResult(false, "cache", "请先填写确认后的正确答案");
            return;
        }
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) {
            deliverReviewCommitResult(false, "cache", "后台任务不可用，请稍后重试");
            return;
        }
        final List<String> answers = splitAnswerLines(answerText);
        if (answers.isEmpty()) {
            deliverReviewCommitResult(false, "cache", "请先填写有效的正确答案");
            return;
        }
        bgExecutor.execute(new Runnable() {
            @Override public void run() {
                ReviewQueueStore rStore = ensureReviewStore();
                ReviewQueueStore.ReviewItem item = rStore.getById(reviewId);
                if (item == null) {
                    deliverReviewCommitResult(false, "cache", "待复核条目不存在或已被移除");
                    return;
                }
                String semType = QuizCacheStore.mapQuestionType(item.type);
                if (!QuizCacheStore.isCacheableType(semType)) {
                    deliverReviewCommitResult(false, "cache",
                            "主观题不写入客观题库，请改用「保存个人笔记」或「仅标记已处理」");
                    return;
                }
                QuizCacheStore.Entry e = new QuizCacheStore.Entry();
                e.fp = item.fp;
                e.type = semType;
                e.stem = item.stem;
                e.options = item.options;
                e.answer = answers;
                e.confidence = 1.0;
                boolean cached = ensureQuizStore().put(e);
                if (!cached) {
                    deliverReviewCommitResult(false, "cache",
                            "写入本地题库失败（请检查答案内容或是否被已有记录拒绝），原条目已保留");
                    return;
                }
                rStore.resolve(reviewId);
                deliverReviewCommitResult(true, "cache", "已保存修订到本地题库并移出待复核 ✓");
            }
        });
    }

    @Override
    public void onSaveReviewNote(final String reviewId, final String noteText) {
        if (reviewId == null || reviewId.trim().isEmpty() || noteText == null || noteText.trim().isEmpty()) {
            deliverReviewCommitResult(false, "note", "请先填写笔记内容");
            return;
        }
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) {
            deliverReviewCommitResult(false, "note", "后台任务不可用，请稍后重试");
            return;
        }
        bgExecutor.execute(new Runnable() {
            @Override public void run() {
                ReviewQueueStore rStore = ensureReviewStore();
                boolean saved = rStore.updateNote(reviewId, noteText);
                if (saved) {
                    deliverReviewCommitResult(true, "note", "已保存为个人笔记（客观题库不变）✓");
                } else {
                    deliverReviewCommitResult(false, "note", "保存笔记失败：条目不存在或内容无效");
                }
            }
        });
    }

    private static List<String> splitAnswerLines(String raw) {
        List<String> out = new ArrayList<String>();
        if (raw == null) return out;
        String[] parts = raw.split("\\r?\\n|\\|\\|");
        for (String p : parts) {
            String t = p.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    @Override
    public void onTogglePauseStudy() {
        if (!StudyState.serviceRunning) {
            toast("后台服务未运行");
            return;
        }
        Intent it = new Intent(this, StudyWebService.class);
        it.setAction(StudyWebService.ACTION_TOGGLE_PAUSE);
        try {
            startService(it);
        } catch (Throwable ignored) {}
        ui.postDelayed(new Runnable() {
            @Override public void run() { if (!destroyed) syncModernShell(); }
        }, 180L);
    }

    @Override
    public void onImportDomRules() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
            startActivityForResult(i, REQ_IMPORT_DOM_RULES);
        } catch (Throwable t) {
            toast("无法启动系统文件选择器");
        }
    }

    private void handleImportDomRulesResult(final Uri uri) {
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
        bgExecutor.execute(new Runnable() {
            @Override public void run() {
                String raw = "";
                try {
                    InputStream is = getContentResolver().openInputStream(uri);
                    if (is != null) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        byte[] buf = new byte[4096];
                        int n;
                        int total = 0;
                        while ((n = is.read(buf)) > 0) {
                            total += n;
                            if (total > DomRuleStore.MAX_JSON_BYTES + 1024) {
                                is.close();
                                ui.post(new Runnable() {
                                    @Override public void run() { if (!destroyed) toast("规则文件超过 64 KB 上限"); }
                                });
                                return;
                            }
                            bos.write(buf, 0, n);
                        }
                        is.close();
                        raw = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                    }
                } catch (Throwable t) {
                    ui.post(new Runnable() {
                        @Override public void run() { if (!destroyed) toast("读取规则文件失败"); }
                    });
                    return;
                }
                final DomRuleStore.ParseResult res = DomRuleStore.parseAndValidate(raw);
                if (res.ok) {
                    Prefs.saveDomRulesJson(MainActivity.this, res.normalizedJson);
                    StudyWebService.applyLive(MainActivity.this);
                }
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (destroyed) return;
                        toast(res.ok ? ("已导入 " + res.ruleCount + " 条 DOM 规则补丁 ✓") : ("规则校验失败：" + res.error));
                        syncModernShell();
                    }
                });
            }
        });
    }

    @Override
    public void onResetDomRules() {
        Prefs.saveDomRulesJson(this, "");
        StudyWebService.applyLive(this);
        toast("已恢复内置默认 DOM 规则");
        syncModernShell();
    }

    @Override
    public void onOpenCaptchaOverlay() {
        final String targetUrl = !StudyState.currentUrl.isEmpty() && NetGuard.isTrustedWebUrl(StudyState.currentUrl)
                ? StudyState.currentUrl
                : "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/interaction";
        final WebView wv = new WebView(this);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setUserAgentString(StudyWebService.DESKTOP_UA);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true);
        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = request != null && request.getUrl() != null ? request.getUrl().toString() : "";
                return !NetGuard.isTrustedWebUrl(u);
            }
        });
        int hPx = Math.round(getResources().getDisplayMetrics().heightPixels * 0.56f);
        wv.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT, hPx));
        wv.loadUrl(targetUrl);

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("应用内安全验证接管")
                .setView(wv)
                .setNeutralButton("刷新页面", null)
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try { wv.destroy(); } catch (Throwable ignored) {}
                    }
                })
                .setPositiveButton("验证完成并续刷", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) {
                        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                        try { wv.destroy(); } catch (Throwable ignored) {}
                        StudyState.captchaAlert = false;
                        StudyState.captchaDetail = "";
                        if (StudyState.serviceRunning) {
                            Intent it = new Intent(MainActivity.this, StudyWebService.class);
                            it.setAction(StudyWebService.ACTION_RESUME_AFTER_CAPTCHA);
                            try { startService(it); } catch (Throwable ignored) {}
                        }
                        toast("验证已完成，正在恢复后台刷课 ✓");
                        syncModernShell();
                    }
                })
                .create();
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                try { wv.destroy(); } catch (Throwable ignored) {}
            }
        });
        dlg.show();
        android.widget.Button refreshBtn = dlg.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (refreshBtn != null) {
            refreshBtn.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View v) {
                    wv.reload();
                }
            });
        }
    }

    @Override
    public void onRefreshDdl() {
        if (!loggedIn) {
            toast("请先扫码登录学习通");
            return;
        }
        if (destroyed || bgExecutor == null || bgExecutor.isShutdown()) return;
        StudyState.ddlStatus = "loading";
        StudyState.ddlError = "";
        syncModernShell();
        bgExecutor.execute(new Runnable() {
            @Override public void run() {
                java.net.HttpURLConnection conn = null;
                try {
                    String url = "https://mooc2-ans.chaoxing.com/mooc2-ans/work/stu/work?status=0";
                    String ck = readChaoxingCookie(url);
                    if (ck == null || ck.trim().isEmpty()) {
                        StudyState.ddlStatus = "error";
                        StudyState.ddlError = "未获取到登录凭据，请重新登录后再试";
                    } else {
                        conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                        conn.setRequestMethod("GET");
                        conn.setConnectTimeout(8000);
                        conn.setReadTimeout(10000);
                        conn.setInstanceFollowRedirects(false);
                        conn.setRequestProperty("User-Agent", StudyWebService.DESKTOP_UA);
                        conn.setRequestProperty("Cookie", ck);
                        int code = conn.getResponseCode();
                        if (code >= 200 && code < 300) {
                            java.io.BufferedReader br = new java.io.BufferedReader(
                                    new java.io.InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
                            StringBuilder sb = new StringBuilder();
                            String line;
                            while ((line = br.readLine()) != null && sb.length() < 300000) sb.append(line).append('\n');
                            br.close();
                            ChaoxingModels.DdlParseResult parsed = ChaoxingModels.parseDdlItems(sb.toString(), 8);
                            org.json.JSONArray arr = new org.json.JSONArray();
                            for (ChaoxingModels.DdlItem it : parsed.items) {
                                org.json.JSONObject jo = new org.json.JSONObject();
                                jo.put("title", it.title);
                                jo.put("status", it.status);
                                jo.put("deadline", it.deadline);
                                arr.put(jo);
                            }
                            StudyState.ddlItemsJson = arr.toString();
                            StudyState.ddlHasMore = parsed.hasMore;
                            StudyState.ddlLastSyncAt = System.currentTimeMillis();
                            StudyState.ddlStatus = "ok";
                            StudyState.ddlError = "";
                        } else {
                            // 同步失败时保留旧列表不清空，并明确标记同步失败
                            StudyState.ddlStatus = "error";
                            StudyState.ddlError = (code == 302 || code == 401 || code == 403)
                                    ? "登录态可能已过期（HTTP " + code + "）"
                                    : "同步失败（HTTP " + code + "）";
                        }
                    }
                } catch (Throwable t) {
                    StudyState.ddlStatus = "error";
                    StudyState.ddlError = "网络异常：" + t.getClass().getSimpleName();
                } finally {
                    if (conn != null) {
                        try { conn.disconnect(); } catch (Throwable ignored) {}
                    }
                }
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (!destroyed) syncModernShell();
                    }
                });
            }
        });
    }

    @Override
    public void onOpenNotifSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Throwable t) {
            toast("无法打开通知设置，请手动前往系统设置开启");
        }
    }

    @Override
    public void onOpenPowerSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS));
        } catch (Throwable t) {
            requestIgnoreBattery();
        }
    }

    @Override
    public void onOpenLogin() {
        if (loggedIn && !StudyState.captchaAlert) {
            toast("已登录学习通，如需换号请在设置里退出登录");
        } else {
            openLoginOverlay(StudyState.captchaAlert);
        }
    }

    @Override
    public void onFetchCourses() {
        if (!loggedIn) {
            openLoginOverlay(false);
            return;
        }
        ensureCourseOriginAndFetch();
        toast("正在同步最新课程…");
    }

    @Override
    public void onSelectCourse(int idx) {
        if (idx < 0 || idx >= courses.size()) return;
        selectedCourse = courses.get(idx);
        if (!studyPlan.isSelected(selectedCourse.key())) {
            studyPlan.toggleCourseSelect(selectedCourse);
            persistPlanAndNotify();
        }
        toast("已选：" + selectedCourse.title);
    }

    @Override
    public void onToggleStudy() {
        if (StudyState.serviceRunning) {
            stopStudy();
            return;
        }
        if (!loggedIn) {
            toast("请先扫码登录学习通");
            openLoginOverlay(false);
            return;
        }
        // 以学习计划为唯一执行依据，绝不从历史 selectedCourse 隐式回填旧课程
        if (studyPlan.isEmpty()) {
            toast("请先在下方勾选至少一门课程或章节");
            return;
        }
        startStudyPlan();
    }

    @Override public void onThemeChanged() { applyTheme(); }
    @Override public void onOpenOverlay() { openOverlaySettings(); }
    @Override public void onOpenBattery() { requestIgnoreBattery(); }
    @Override public void onLogout() { confirmLogout(); }
    @Override public void onFeedback() { openFeedbackIssues(); }
    @Override public void onCopyText(String label, String text) { copyToClipboard(label, text); }
    @Override public void onToast(String msg) { toast(msg); }

    // ---------------------------------------------------------------- 启动免责声明

    private int currentVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return (int) pi.getLongVersionCode();
            return pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    private String versionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    private void maybeShowDisclaimer() {
        if (disclaimerDialog != null && disclaimerDialog.isShowing()) return;
        final int version = currentVersionCode();
        if (version != 0 && Prefs.sp(this).getInt(Prefs.K_DISCLAIMER_VERSION, -1) == version) return;
        showDisclaimer(version);
    }

    private void showDisclaimer(final int version) {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        FrameLayout root = new FrameLayout(this);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(24), dp(24), dp(24), dp(24));
        card.setBackground(round(SURFACE, 26, STROKE));
        card.setElevation(dp(18));
        int cardW = Math.min(dp(360), getResources().getDisplayMetrics().widthPixels - dp(48));
        root.addView(card, new FrameLayout.LayoutParams(
                Math.max(dp(240), cardW), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        TextView title = text("免责声明", 20, NAVY);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        card.addView(title);

        TextView msg = text("本软件仅供学习参考，不对用户保障任何权益，损失自负。如有 BUG 请前往 GitHub 仓库的 Issues 提交反馈。\n\n为保证刷课进程不被系统杀死，请先在设置-后台保活权限内打开所需权限。", 16, INK);
        msg.setLineSpacing(0, 1.45f);
        msg.setPadding(0, dp(14), 0, dp(18));
        msg.setTextIsSelectable(true);
        card.addView(msg);

        LinearLayout ackRow = new LinearLayout(this);
        ackRow.setOrientation(LinearLayout.HORIZONTAL);
        ackRow.setGravity(Gravity.CENTER_VERTICAL);
        ackRow.setBackground(round(INPUT_BG, 14, INPUT_STROKE));
        ackRow.setPadding(dp(6), dp(4), dp(12), dp(4));
        final CheckBox ack = new CheckBox(this);
        ack.setText("下次更新前不再提醒");
        ack.setTextSize(16);
        ack.setTextColor(INK);
        ack.setButtonTintList(ColorStateList.valueOf(BLUE));
        ack.setMinHeight(dp(48));
        ackRow.addView(ack, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams ackLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ackLp.bottomMargin = dp(16);
        card.addView(ackRow, ackLp);

        final Button ok = button("我知道了（5s）", true);
        ok.setEnabled(false);
        ok.setAlpha(0.38f);
        card.addView(ok, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(root);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) { disclaimerDialog = null; }
        });

        final boolean[] ready = {false};
        final Runnable persist = new Runnable() {
            @Override public void run() {
                if (ack.isChecked() && version != 0) {
                    Prefs.sp(MainActivity.this).edit().putInt(Prefs.K_DISCLAIMER_VERSION, version).apply();
                }
            }
        };
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!ready[0]) return;
                persist.run();
                dialog.dismiss();
            }
        });
        dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override public boolean onKey(DialogInterface d, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event != null && event.getAction() == KeyEvent.ACTION_UP && ready[0]) {
                        persist.run();
                        dialog.dismiss();
                    }
                    return true;
                }
                return false;
            }
        });

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = win.getAttributes();
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.CENTER;
            lp.dimAmount = 0.5f;
            win.setAttributes(lp);
        }
        disclaimerDialog = dialog;
        dialog.show();
        UiMotion.popIn(card);

        new CountDownTimer(5000, 200) {
            @Override public void onTick(long ms) {
                if (!dialog.isShowing()) { cancel(); return; }
                if (!ready[0]) {
                    int sec = Math.max(1, (int) Math.ceil(ms / 1000.0));
                    ok.setText("我知道了（" + sec + "s）");
                }
            }
            @Override public void onFinish() {
                if (!dialog.isShowing()) return;
                ready[0] = true;
                ok.setEnabled(true);
                ok.setAlpha(1f);
                ok.setText("我知道了");
            }
        }.start();
    }

    // ---------------------------------------------------------------- 登录 WebView & JS 桥

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void configureLoginWebView() {
        loginWebView.setBackgroundColor(Color.WHITE);
        WebSettings ws = loginWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        ws.setGeolocationEnabled(false);
        ws.setSaveFormData(false);
        ws.setSafeBrowsingEnabled(true);
        ws.setJavaScriptCanOpenWindowsAutomatically(false);
        ws.setSupportMultipleWindows(false);
        WebView.setWebContentsDebuggingEnabled(false);
        ws.setUserAgentString(StudyWebService.DESKTOP_UA);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(loginWebView, true);

        loginBridgeToken = NetGuard.newToken();
        loginWebView.addJavascriptInterface(new LoginBridge(), "AndroidBridge");
        loginWebView.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (url != null && ChaoxingModels.isLoginUrl(url) && loggedIn) {
                    loggedIn = false;
                    StudyState.needLogin = true;
                    StudyState.log("学习通登录已失效，请重新扫码");
                    syncModernShell();
                }
            }

            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                if (url == null || ChaoxingModels.isLoginUrl(url)) return;
                if (!url.contains("chaoxing.com") || !hasSessionCookie()) return;
                if (!loggedIn) {
                    onLoggedIn();
                    return;
                }
                if (url.contains("/mooc2-ans/visit/interaction") && !fetchingCourses) {
                    runFetchCourses();
                }
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                return !NetGuard.isTrustedWebUrl(request.getUrl().toString());
            }

            @Override public void onReceivedSslError(WebView view, android.webkit.SslErrorHandler handler,
                                                     android.net.http.SslError error) {
                if (handler != null) handler.cancel();
            }
        });
        loginWebView.setWebChromeClient(new WebChromeClient());
    }

    private class LoginBridge {
        private void verifyThen(final String token, final Runnable action) {
            if (!NetGuard.tokenOk(loginBridgeToken, token)) return;
            final WebView w = loginWebView;
            ui.post(new Runnable() {
                @Override public void run() {
                    if (blocked || w == null || w != loginWebView) return;
                    if (!NetGuard.isTrustedWebUrl(w.getUrl())) return;
                    action.run();
                }
            });
        }

        @JavascriptInterface public void onCoursesRaw(String token, final String json) {
            verifyThen(token, new Runnable() { @Override public void run() { handleCourses(json); } });
        }
    }

    private String wrapLoginBridgeJs(String body) {
        return "(function(){var __t=" + JSONObject.quote(loginBridgeToken)
                + ";var __wb=function(k,j){try{if(k==='onCourses')AndroidBridge.onCoursesRaw(__t,j);}catch(e){}};"
                + body + "\n})();";
    }

    private boolean hasSessionCookie() {
        String[] probes = {"https://mooc2-ans.chaoxing.com", "https://i.chaoxing.com", "https://passport2.chaoxing.com"};
        CookieManager cm = CookieManager.getInstance();
        for (String p : probes) {
            try {
                String c = cm.getCookie(p);
                if (c != null && (c.contains("_uid=") || c.contains("UID=") || c.contains("uf="))) return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private void startLoginFlow() {
        if (hasSessionCookie()) {
            loggedIn = true;
            StudyState.needLogin = false;
            loadCourseBase();
        } else {
            loadLoginPage();
        }
    }

    private void loadLoginPage() {
        loggedIn = false;
        loginWebView.loadUrl(LOGIN_URL);
        syncModernShell();
    }

    private void onLoggedIn() {
        if (loggedIn) return;
        loggedIn = true;
        StudyState.needLogin = false;
        StudyState.captchaAlert = false;
        StudyState.captchaDetail = "";
        StudyState.lastError = "";
        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
        StudyState.log("学习通扫码登录成功");
        closeLoginOverlay();
        loadCourseBase();
    }

    private void loadCourseBase() {
        fetchingCourses = false;
        loginWebView.loadUrl(COURSE_BASE_URL);
    }

    private void ensureCourseOriginAndFetch() {
        String u = loginWebView.getUrl();
        if (u == null || !u.contains("mooc2-ans.chaoxing.com")) {
            loadCourseBase();
        } else {
            runFetchCourses();
        }
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("退出并重新登录？")
                .setMessage("会停止后台刷课，清除本机学习通登录态与已选课程队列（本地题库与待复核队列将保留）。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出登录", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) { resetLogin(); }
                })
                .show();
    }

    /**
     * 退出登录并彻底清理账号相关状态与课程队列，防止切换账号残留旧 courseId/clazzId/cpi；
     * 保留本地题库（quiz_cache.json）与待复核队列（review_queue.json）。
     */
    private void resetLogin() {
        accountEpoch++;
        try { startService(new Intent(this, StudyWebService.class).setAction(StudyWebService.ACTION_STOP)); } catch (Throwable ignored) {}
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable ignored) {}
        loggedIn = false;
        fetchingCourses = false;
        selectedCourse = null;
        courses.clear();
        StudyState.ddlItemsJson = "[]";
        StudyState.ddlStatus = "idle";
        StudyState.ddlError = "";
        StudyState.ddlLastSyncAt = 0L;
        StudyState.ddlHasMore = false;
        StudyState.userPaused = false;

        // 清除学习计划持久化键与章节展开缓存，但不触碰 quiz_cache.json / review_queue.json
        studyPlan.clearAll();
        Prefs.saveStudyPlanJson(this, "");
        lastSyncedPlanJson = "";
        chapterCache.clear();
        expandedCourseKeys.clear();
        loadingCourseKeys.clear();

        chapterSummaryText = "";
        chapterHintText = "已退出登录，请重新扫码。";
        StudyState.needLogin = false;
        StudyState.courseTitle = "";
        StudyState.chapterTitle = "";
        StudyState.queueProgress = "";
        StudyState.guardPauseReason = "";
        StudyState.timerRemainingSec = -1L;
        StudyState.captchaAlert = false;
        StudyState.captchaDetail = "";
        StudyState.currentCourseKey = "";
        StudyState.currentChapterId = "";
        loadLoginPage();
    }

    // ---------------------------------------------------------------- 课程拉取

    private void runFetchCourses() {
        fetchingCourses = true;
        String js = readAsset("fetch_courses.js").replace("AndroidBridge.onCourses(", "__wb('onCourses',");
        loginWebView.evaluateJavascript(wrapLoginBridgeJs(js), null);
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (fetchingCourses) {
                    fetchingCourses = false;
                    StudyState.log("读取课程超时，请点击刷新重试");
                    syncModernShell();
                }
            }
        }, 25000);
    }

    private void handleCourses(String json) {
        fetchingCourses = false;
        ChaoxingModels.CourseParseResult res = ChaoxingModels.parseCourses(json);
        if (!res.error.isEmpty()) {
            StudyState.log("读取课程失败：" + res.error);
            syncModernShell();
            return;
        }
        courses.clear();
        courses.addAll(res.courses);
        selectedCourse = null;
        // 刷新课程后让旧章节缓存失效，重新展开即可拿到最新完成进度
        chapterCache.clear();
        expandedCourseKeys.clear();
        StudyState.ddlItemsJson = "[]";
        StudyState.ddlStatus = "idle";
        StudyState.ddlError = "";
        StudyState.ddlLastSyncAt = 0L;
        StudyState.ddlHasMore = false;
        chapterSummaryText = "";
        chapterHintText = courses.isEmpty()
                ? "未读到课程，可退出重新登录后重试"
                : "共 " + courses.size() + " 门课程，勾选整门加入队列或点「展开」细选章节。";
        StudyState.log("读取到 " + courses.size() + " 门课程");
        syncModernShell();
        if (!courses.isEmpty()) {
            onRefreshDdl();
        }
    }

    // ---------------------------------------------------------------- 后台刷课启停 / 权限 / 反馈

    private void startStudyPlan() {
        if (studyPlan.isEmpty()) {
            toast("请先勾选至少一门课程");
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("后台刷课需要「悬浮窗权限」，请先开启");
            openOverlaySettings();
            return;
        }
        if (!hasSessionCookie()) {
            toast("学习通登录已失效，请重新扫码");
            openLoginOverlay(true);
            return;
        }
        // 仅在真正启动后台学习时按需请求通知权限（用于进度通知与异常提醒，拒绝也不阻塞运行）
        if (!notifRequestedThisSession && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            notifRequestedThisSession = true;
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1001);
        }
        if (studyPlan.currentIndex() >= studyPlan.size()) {
            studyPlan.resetCursor();
        }
        Prefs.saveStudyPlan(this, studyPlan);
        lastSyncedPlanJson = Prefs.studyPlanJson(this);
        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}

        Intent i = new Intent(this, StudyWebService.class);
        i.setAction(StudyWebService.ACTION_START_PLAN);
        StudyWebService.applyLive(this);
        startForegroundService(i);
        StudyState.needLogin = false;
        StudyState.lastError = "";
        StudyState.captchaAlert = false;
        StudyState.captchaDetail = "";
        StudyState.log("已提交后台刷课计划：共 " + studyPlan.size() + " 门课程");
        toast("后台刷课已启动，可切到后台或锁屏");
        syncModernShell();
    }

    private void stopStudy() {
        try { startService(new Intent(this, StudyWebService.class).setAction(StudyWebService.ACTION_STOP)); } catch (Throwable ignored) {}
        StudyState.log("已请求停止后台刷课");
        toast("已停止后台刷课");
    }

    private void openOverlaySettings() {
        if (Settings.canDrawOverlays(this)) { toast("悬浮窗权限已开启"); return; }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            toast("请在列表里允许「显示在其他应用上层」");
        } catch (Exception e) {
            toast("无法打开悬浮窗设置，请手动到系统设置里授予");
        }
    }

    private void requestIgnoreBattery() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
            toast("已经在电池优化白名单里了");
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (Exception ignored) { toast("请手动在电池设置里允许本应用后台运行"); }
        }
    }

    private void openFeedbackIssues() {
        StringBuilder sb = new StringBuilder();
        sb.append("问题描述：\n（请写清楚 BUG 现象与复现步骤）\n\n");
        sb.append("---------------- App 诊断信息（不含 API Key） ----------------\n");
        sb.append("App 版本：").append(versionName()).append(" (").append(currentVersionCode()).append(")\n");
        sb.append("设备与规则：").append(deviceProfile.describe).append('\n');
        sb.append("后台状态：").append(StudyState.summaryFull().replace('\n', ' ')).append('\n');
        sb.append("最近日志（最多 25 条）：\n");
        List<String> logs = StudyState.logs();
        for (int i = Math.max(0, logs.size() - 25); i < logs.size(); i++) sb.append(logs.get(i)).append('\n');
        copyToClipboard("BUG 诊断信息", sb.toString());
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(ISSUES_URL)));
            toast("诊断信息已复制，正在打开 GitHub Issues");
        } catch (Throwable t) {
            toast("诊断信息已复制，请手动前往 GitHub Issues 提交");
        }
    }

    private void copyToClipboard(String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText(label, text));
                toast("已复制：" + label);
            }
        } catch (Throwable t) {
            toast("复制失败");
        }
    }

    private String readAsset(String name) {
        try (InputStream is = getAssets().open(name);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    // ---------------------------------------------------------------- 极简原生控件工具（仅用于免责声明与扫码浮层顶栏）

    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private TextView text(String s, float sp, int color) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        return tv;
    }

    private GradientDrawable round(int color, int radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) g.setStroke(dp(1), strokeColor);
        return g;
    }

    private Button button(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(48));
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        if (primary) {
            b.setTextColor(ON_PRIMARY);
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(darkMode ? 0x5506122B : 0x40FFFFFF),
                    round(BLUE, 14, 0), round(0xFFFFFFFF, 14, 0)));
        } else {
            b.setTextColor(SOFT_TEXT);
            b.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                    round(SOFT_BG, 14, SOFT_STROKE), round(0xFFFFFFFF, 14, 0)));
        }
        UiMotion.pressBounce(b, primary, primary);
        return b;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
