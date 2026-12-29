package com.whale.studyhelper;

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 后台刷课服务：用 1% 透明的悬浮 WebView 跑学习通网页 + 内嵌刷课脚本。
 * 只要进程活着、WebView 可见（1% 透明也算可见），页面 JS 定时器与视频播放就不会被后台节流。
 */
public class StudyWebService extends Service {
    public static final String CHANNEL_ID = "study_web_guard";
    public static final int NOTIFICATION_ID = 20361;
    public static final String ALERT_CHANNEL_ID = "study_web_alert";
    public static final int ALERT_NOTIFICATION_ID = 20362;

    public static final String ACTION_START = "com.whale.studyhelper.action.START_STUDY";
    public static final String ACTION_STOP = "com.whale.studyhelper.action.STOP_STUDY";
    public static final String ACTION_TOGGLE_PAUSE = "com.whale.studyhelper.action.TOGGLE_PAUSE";
    public static final String ACTION_RESUME_AFTER_CAPTCHA = "com.whale.studyhelper.action.RESUME_AFTER_CAPTCHA";
    public static final String ACTION_START_PLAN = "com.whale.studyhelper.action.START_PLAN";
    public static final String ACTION_PLAN_UPDATED = "com.whale.studyhelper.action.PLAN_UPDATED";

    public static final String EXTRA_URL = "url";
    public static final String EXTRA_COURSE = "course";
    public static final String EXTRA_CHAPTER = "chapter";
    public static final String EXTRA_OPEN_LOGIN = "open_login";
    public static final String EXTRA_CAPTCHA_ALERT = "captcha_alert";

    public static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36";

    private static final String STUDENTCOURSE_COOKIE_URL =
            "https://mooc2-ans.chaoxing.com/mooc2-ans/mycourse/studentcourse";
    private static final String K_STUDY_PLAN_MODE = "study_plan_mode";
    private static final long ALERT_COOLDOWN_MS = 15_000L;
    private static final long[] UNLOCK_BACKOFF_MS = new long[]{3000L, 6000L, 12000L};
    private static final long[] PAGE_ERROR_BACKOFF_MS = new long[]{4000L, 8000L, 16000L};
    private static final int MAX_RENDER_CRASH_RECOVERIES = 3;

    private static volatile StudyWebService INSTANCE;

    private Handler mainHandler;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private WindowManager windowManager;
    private WebView webView;
    private String userScript = "";
    private String lastNotificationText = "";
    private long lastNotifyAt = 0;
    private long startedAt = 0;
    private boolean stoppedByUser = false;
    private boolean needLoginHandled = false;
    private volatile boolean destroyed = false;
    private Runnable ticker;
    private DeviceProfile deviceProfile;
    private String lastDiagUrl = "";
    private long fishSecAccum = 0;      // 本次会话未落盘的看课秒数
    private long lastFishSaveMs = 0;    // 上次落盘时间（wall clock）

    /** 每次注入脚本随机生成的桥令牌；页面脚本拿不到，旧令牌立即失效。 */
    private volatile String bridgeToken = "";
    private volatile long activeEpoch = 0L;
    private final GmXhrSession xhrSession = new GmXhrSession();
    private final AtomicLong configVersion = new AtomicLong(1L);
    private boolean blocked = false;

    /** 高优告警通知去重锁与状态。 */
    private final Object alertLock = new Object();
    private String lastAlertSignature = "";
    private long lastAlertAt = 0L;

    /** 挂机安全护栏与卡死看门狗状态。 */
    private volatile GuardPolicy.Decision currentGuardDecision = GuardPolicy.Decision.RUN;
    private final Watchdog watchdog = new Watchdog();
    private boolean softReloadInProgress = false;
    private String lastStartedPageKey = "";

    /** 无 Wi-Fi 拦截时的延迟启动/恢复状态（仅主线程读写）。 */
    private boolean deferredStartPlan = false;
    private boolean deferredOpenCurrentChapter = false;
    private boolean deferredUnlockRefresh = false;
    private boolean deferredPageRetry = false;
    private String deferredUrl = "";
    private String deferredCourse = "";
    private String deferredChapter = "";

    /** 主框架页面加载失败重试与 WebView 渲染进程崩溃恢复状态（仅主线程读写）。 */
    private boolean mainFrameLoadFailed = false;
    private int pageErrorRetryCount = 0;
    private Runnable pendingPageRetryRunnable = null;
    private int renderCrashRecoverCount = 0;
    private Runnable pendingWebViewRecreateRunnable = null;

    /** 原生学习计划调度器与后台单线程执行器。 */
    private ExecutorService planExecutor;
    private ExecutorService storageExecutor;
    private final AtomicReference<HttpURLConnection> activePlanConn = new AtomicReference<HttpURLConnection>();
    private QuizCacheStore quizCacheStore;
    private ReviewQueueStore reviewQueueStore;
    private final AtomicLong planGeneration = new AtomicLong(0L);
    private boolean planModeActive = false;
    private StudyPlanManager activePlan = new StudyPlanManager();
    private PlanRunReport activeRunReport = null;
    private StudyPlanManager.CourseSelection activeSelection = null;
    private List<ChaoxingModels.Chapter> currentCourseCatalog = new ArrayList<ChaoxingModels.Chapter>();
    private List<ChaoxingModels.Chapter> currentTargets = new ArrayList<ChaoxingModels.Chapter>();
    private int currentChapterIndex = -1;
    private String currentCourseEntryHref = "";
    private String currentCourseFallbackEnc = "";
    private long lastFinishedEpoch = -1L;
    private String lastFinishedChapterId = "";
    private Runnable pendingUnlockRunnable = null;
    private int unlockRetryCount = 0;
    private String unlockLastFinishedId = "";

    /** 统一轮换 JS 桥令牌与请求代际，并异步取消旧代际在途 XHR。 */
    private long rotateBridgeSession() {
        bridgeToken = NetGuard.newToken();
        long ep = xhrSession.advanceEpoch();
        activeEpoch = ep;
        return ep;
    }

    /** 通知正在运行的后台服务重新读取学习计划；服务未运行时安全无操作。 */
    public static void notifyPlanUpdated(Context c) {
        final StudyWebService s = INSTANCE;
        if (s == null || s.destroyed) return;
        final Handler mh = s.mainHandler;
        if (mh == null) return;
        mh.post(new Runnable() {
            @Override
            public void run() {
                s.handlePlanUpdated();
            }
        });
    }

    public static void applyLive(Context c) {
        final StudyWebService s = INSTANCE;
        if (s == null || s.mainHandler == null) return;
        final Context app = c.getApplicationContext();
        s.mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (s.webView == null) return;
                try {
                    String cfg = Prefs.scriptConfigJson(app, StudyState.currentCourseKey);
                    JSONObject o = new JSONObject(cfg);
                    JSONObject patch = new JSONObject();
                    patch.put("minAccuracy", o.optDouble("minAccuracy", 0.8));
                    patch.put("aiEnabled", o.optBoolean("aiEnabled", false));
                    patch.put("aiKey", o.optString("aiKey", ""));
                    patch.put("aiUrl", o.optString("aiUrl", ""));
                    patch.put("aiModel", o.optString("aiModel", ""));
                    patch.put("visionEnabled", o.optBoolean("visionEnabled", false));
                    patch.put("autoWork", o.optBoolean("autoWork", true));
                    patch.put("autoSubmit", o.optBoolean("autoSubmit", true));
                    patch.put("autoJump", o.optBoolean("autoJump", true));
                    patch.put("speed", o.optDouble("speed", 1.5));
                    patch.put("quizCacheEnabled", o.optBoolean("quizCacheEnabled", true));
                    if (o.has("domRules")) patch.put("domRules", o.optJSONObject("domRules"));
                    patch.put("configVersion", s.configVersion.incrementAndGet());
                    String js = "(function(){try{localStorage.setItem('cxConfig'," + JSONObject.quote(cfg)
                            + ");if(window.__cxApplyConfig){window.__cxApplyConfig(" + patch.toString()
                            + ");}}catch(e){}})();";
                    s.webView.evaluateJavascript(js, null);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!IntegrityGuard.verify(this)) {
            blocked = true;
            stopSelf();
            return;
        }
        destroyed = false;
        INSTANCE = this;
        mainHandler = new Handler(Looper.getMainLooper());
        startedAt = SystemClock.elapsedRealtime();
        planExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "whale-plan-runner");
                t.setDaemon(true);
                return t;
            }
        });
        storageExecutor = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "whale-storage-io");
                t.setDaemon(true);
                return t;
            }
        });
        createChannel();
        loadUserScript();
        deviceProfile = DeviceProfile.detect(this);
        StudyState.deviceLine = deviceProfile.family + "/" + deviceProfile.engineProfile
                + "/wv" + (deviceProfile.webviewMajor > 0 ? deviceProfile.webviewMajor : "?");
        StudyState.serviceRunning = true;
        ticker = new Runnable() {
            @Override
            public void run() {
                if (destroyed) return;
                if (!evaluateGuardTick()) return;
                tickWatchdog();
                tickFishLog();
                updateNotification(false);
                if (!destroyed && mainHandler != null) mainHandler.postDelayed(this, 1000L);
            }
        };
    }

    /** 播放中每秒累加看课时长（护栏、手动暂停或安全验证暂停期间不计入），每 60 秒落盘一次。 */
    private void tickFishLog() {
        boolean pausedByGuard = !StudyState.guardPauseReason.isEmpty() || StudyState.captchaAlert || StudyState.userPaused;
        if (StudyState.serviceRunning && !pausedByGuard
                && StudyState.videoDur > 0 && !StudyState.videoPaused) {
            fishSecAccum++;
        }
        long now = System.currentTimeMillis();
        if (fishSecAccum > 0 && now - lastFishSaveMs >= 60000L) {
            flushFishLog(now);
        }
    }

    private void flushFishLog(long now) {
        if (fishSecAccum <= 0) return;
        try {
            FishLog fl = Prefs.fishLog(this);
            fl.markOpened(now);
            fl.addWatchSeconds(now, fishSecAccum);
            Prefs.saveFishLog(this, fl);
            fishSecAccum = 0;
            lastFishSaveMs = now;
        } catch (Throwable ignored) {}
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (blocked) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stoppedByUser = true;
            StudyState.userPaused = false;
            StudyTileService.requestRefresh(this);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE_PAUSE.equals(action)) {
            if (webView != null && StudyState.serviceRunning) {
                StudyState.userPaused = !StudyState.userPaused;
                if (StudyState.userPaused) {
                    StudyState.log("已手动暂停后台刷课");
                    sendGuardPauseToJs(true, "手动暂停");
                } else {
                    StudyState.log("已手动恢复后台刷课");
                    if (StudyState.guardPauseReason.isEmpty() && !StudyState.captchaAlert) {
                        sendGuardPauseToJs(false, "");
                    }
                }
                updateNotification(true);
                StudyTileService.requestRefresh(this);
                return START_STICKY;
            }
            startForeground(NOTIFICATION_ID, buildNotification());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_RESUME_AFTER_CAPTCHA.equals(action)) {
            StudyState.captchaAlert = false;
            StudyState.captchaDetail = "";
            StudyState.userPaused = false;
            if (webView != null && StudyState.serviceRunning) {
                StudyState.log("应用内安全验证完成，正在重载并恢复后台学习");
                if (!StudyState.currentUrl.isEmpty() && !GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                    startStudyUrl(StudyState.currentUrl, StudyState.courseTitle, StudyState.chapterTitle, true);
                } else if (StudyState.guardPauseReason.isEmpty()) {
                    sendGuardPauseToJs(false, "");
                }
                updateNotification(true);
                StudyTileService.requestRefresh(this);
                return START_STICKY;
            }
            startForeground(NOTIFICATION_ID, buildNotification());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PLAN_UPDATED.equals(action)) {
            if (webView != null) {
                handlePlanUpdated();
                return START_STICKY;
            }
            startForeground(NOTIFICATION_ID, buildNotification());
            stopSelf();
            return START_NOT_STICKY;
        }

        startForeground(NOTIFICATION_ID, buildNotification());
        lastNotificationText = StudyState.notificationText();
        lastNotifyAt = SystemClock.uptimeMillis();
        StudyState.serviceRunning = true;
        acquireLocks();
        if (webView == null) {
            if (!ensureWebView()) {
                updateNotification(true);
                stopSelf();
                return START_NOT_STICKY;
            }
        }

        if (ACTION_START_PLAN.equals(action)) {
            resetSessionTransients();
            clearDeferredUrl();
            StudyPlanManager initPlan = Prefs.studyPlan(this);
            activeRunReport = new PlanRunReport(System.currentTimeMillis(), initPlan.size());
            Prefs.saveLastRunReport(this, activeRunReport);
            if (!evaluateGuardTick()) {
                return START_NOT_STICKY;
            }
            startPlanFromCurrent();
        } else if (intent != null && intent.hasExtra(EXTRA_URL)) {
            resetSessionTransients();
            stopPlanModeInternal();
            String url = intent.getStringExtra(EXTRA_URL);
            String course = intent.getStringExtra(EXTRA_COURSE);
            String chapter = intent.getStringExtra(EXTRA_CHAPTER);
            if (!evaluateGuardTick()) {
                return START_NOT_STICKY;
            }
            openOrDeferSingleUrl(url, course, chapter);
        } else if (StudyState.currentUrl.isEmpty() && !deferredStartPlan && deferredUrl.isEmpty()) {
            if (!evaluateGuardTick()) {
                return START_NOT_STICKY;
            }
            boolean wasPlanMode = Prefs.sp(this).getBoolean(K_STUDY_PLAN_MODE, false);
            if (wasPlanMode && !Prefs.studyPlan(this).isEmpty()) {
                startPlanFromCurrent();
            } else {
                String saved = Prefs.sp(this).getString(Prefs.K_STUDY_URL, "");
                if (!saved.isEmpty()) {
                    openOrDeferSingleUrl(saved,
                            Prefs.sp(this).getString(Prefs.K_STUDY_COURSE, ""),
                            Prefs.sp(this).getString(Prefs.K_STUDY_CHAPTER, ""));
                } else if (!Prefs.studyPlan(this).isEmpty()) {
                    startPlanFromCurrent();
                }
            }
        }

        updateNotification(true);
        mainHandler.removeCallbacks(ticker);
        mainHandler.postDelayed(ticker, 1000L);
        return START_STICKY;
    }

    private void resetSessionTransients() {
        startedAt = SystemClock.elapsedRealtime();
        needLoginHandled = false;
        StudyState.needLogin = false;
        StudyState.captchaAlert = false;
        StudyState.captchaDetail = "";
        StudyState.lastError = "";
        StudyState.lastQuizActivityAt = 0L;
        StudyState.guardPauseReason = "";
        watchdog.reset();
        softReloadInProgress = false;
        mainFrameLoadFailed = false;
        pageErrorRetryCount = 0;
        renderCrashRecoverCount = 0;
        cancelPendingPageRetry();
    }

    private void stopPlanModeInternal() {
        planModeActive = false;
        Prefs.sp(this).edit().putBoolean(K_STUDY_PLAN_MODE, false).apply();
        planGeneration.incrementAndGet();
        abortActivePlanConnection();
        cancelPendingUnlockRefresh();
        cancelPendingPageRetry();
        pageErrorRetryCount = 0;
        deferredStartPlan = false;
        deferredOpenCurrentChapter = false;
        activeSelection = null;
        currentCourseCatalog = new ArrayList<ChaoxingModels.Chapter>();
        currentTargets = new ArrayList<ChaoxingModels.Chapter>();
        currentChapterIndex = -1;
        currentCourseEntryHref = "";
        currentCourseFallbackEnc = "";
        StudyState.queueProgress = "";
        StudyState.currentCourseKey = "";
        StudyState.currentChapterId = "";
    }

    private void clearDeferredUrl() {
        deferredUrl = "";
        deferredCourse = "";
        deferredChapter = "";
    }

    private void openOrDeferSingleUrl(String url, String course, String chapter) {
        if (url == null || url.isEmpty()) return;
        if (!NetGuard.isTrustedWebUrl(url)) {
            StudyState.lastError = "章节链接不在可信学习通域名内，已拒绝打开";
            StudyState.log(StudyState.lastError);
            return;
        }
        if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
            deferredUrl = url;
            deferredCourse = course == null ? "" : course;
            deferredChapter = chapter == null ? "" : chapter;
            StudyState.courseTitle = deferredCourse;
            StudyState.chapterTitle = deferredChapter;
            StudyState.status = StudyState.guardPauseReason;
            StudyState.log("当前未连接 Wi-Fi，已暂停加载章节，连接 Wi-Fi 后自动开始");
            return;
        }
        clearDeferredUrl();
        startStudyUrl(url, course, chapter, false);
    }

    // ---------------------------------------------------------------- 护栏与看门狗

    private GuardPolicy.Snapshot captureGuardSnapshot() {
        boolean onWifi = false;
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                Network active = cm.getActiveNetwork();
                if (active != null) {
                    NetworkCapabilities caps = cm.getNetworkCapabilities(active);
                    if (caps != null) {
                        onWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
                    }
                }
            }
        } catch (Throwable ignored) {}

        int batteryPct = -1;
        boolean isCharging = false;
        try {
            Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                if (level >= 0 && scale > 0) {
                    batteryPct = Math.max(0, Math.min(100, (int) Math.round(level * 100.0 / scale)));
                }
                int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                int plugged = bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                isCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL
                        || plugged > 0);
            }
        } catch (Throwable ignored) {}

        long elapsedSec = Math.max(0L, (SystemClock.elapsedRealtime() - startedAt) / 1000L);
        java.util.Calendar nowCal = java.util.Calendar.getInstance();
        int minuteOfDay = nowCal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + nowCal.get(java.util.Calendar.MINUTE);
        return new GuardPolicy.Snapshot(onWifi, batteryPct, isCharging, elapsedSec, minuteOfDay);
    }

    /**
     * 评估挂机安全护栏。返回 false 表示服务已触发定时停止，调用方应中止后续本轮操作。
     */
    private boolean evaluateGuardTick() {
        if (destroyed) return false;
        GuardPolicy.Config cfg = Prefs.guardConfig(this);
        GuardPolicy.Snapshot snap = captureGuardSnapshot();
        GuardPolicy.Decision dec = GuardPolicy.evaluate(cfg, snap);
        StudyState.timerRemainingSec = GuardPolicy.remainingSeconds(cfg, snap.elapsedSeconds);

        GuardPolicy.Decision prev = currentGuardDecision;
        currentGuardDecision = dec;

        if (dec == GuardPolicy.Decision.STOP_TIMER_EXPIRED) {
            StudyState.guardPauseReason = GuardPolicy.pauseReasonText(dec);
            StudyState.status = "定时刷课已结束";
            StudyState.log("定时刷课已结束，已达设定挂机时长，后台服务自动停止");
            postAlertNotification("定时刷课已结束",
                    "已达设定挂机时长，后台服务已自动停止", false, false);
            flushFishLog(System.currentTimeMillis());
            stoppedByUser = true;
            stopSelf();
            return false;
        }

        if (dec == GuardPolicy.Decision.PAUSE_NO_WIFI
                || dec == GuardPolicy.Decision.PAUSE_LOW_BATTERY
                || dec == GuardPolicy.Decision.PAUSE_OUTSIDE_WINDOW) {
            String reason = GuardPolicy.pauseReasonText(dec);
            StudyState.guardPauseReason = reason;
            if (prev != dec) {
                StudyState.log("护栏已暂停播放：" + reason);
                sendGuardPauseToJs(true, reason);
                updateNotification(true);
                StudyTileService.requestRefresh(this);
            }
            return true;
        }

        // GuardPolicy.Decision.RUN
        StudyState.guardPauseReason = "";
        boolean transitionedToRun = (prev != GuardPolicy.Decision.RUN);
        if (transitionedToRun) {
            StudyState.log("护栏条件已恢复，继续后台学习");
            if (!StudyState.captchaAlert && !StudyState.userPaused) {
                sendGuardPauseToJs(false, "");
            }
            StudyTileService.requestRefresh(this);
        }
        // 无论是否刚发生状态切换，只要当前处于 RUN 且不阻断网络，即排空所有挂起的延迟任务，避免 Wi-Fi 抖动竞态
        boolean drained = drainDeferredIfReady();
        if (transitionedToRun || drained) {
            updateNotification(true);
        }
        return true;
    }

    private boolean drainDeferredIfReady() {
        if (destroyed || currentGuardDecision != GuardPolicy.Decision.RUN
                || GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
            return false;
        }
        if (deferredStartPlan) {
            deferredStartPlan = false;
            startPlanFromCurrent();
            return true;
        }
        if (!deferredUrl.isEmpty()) {
            String u = deferredUrl;
            String c = deferredCourse;
            String ch = deferredChapter;
            clearDeferredUrl();
            startStudyUrl(u, c, ch, false);
            return true;
        }
        if (deferredOpenCurrentChapter) {
            deferredOpenCurrentChapter = false;
            if (currentChapterIndex < 0 && !currentTargets.isEmpty()) {
                currentChapterIndex = 0;
            }
            openTargetChapterAt(currentChapterIndex, planGeneration.get());
            return true;
        }
        if (deferredUnlockRefresh) {
            deferredUnlockRefresh = false;
            executeUnlockRefresh(planGeneration.get());
            return true;
        }
        if (deferredPageRetry) {
            deferredPageRetry = false;
            if (!StudyState.currentUrl.isEmpty()) {
                startStudyUrl(StudyState.currentUrl, StudyState.courseTitle, StudyState.chapterTitle, true);
                return true;
            }
        }
        return false;
    }

    private void sendGuardPauseToJs(boolean paused, String reason) {
        if (webView == null) return;
        try {
            String js = "(function(){try{if(window.__cxGuardPause){window.__cxGuardPause("
                    + paused + "," + JSONObject.quote(reason == null ? "" : reason)
                    + ");}}catch(e){}})();";
            webView.evaluateJavascript(js, null);
        } catch (Throwable ignored) {}
    }

    private void tickWatchdog() {
        boolean pausedByGuardOrCaptcha = !StudyState.guardPauseReason.isEmpty() || StudyState.captchaAlert || StudyState.userPaused;
        Watchdog.Action action = watchdog.tick(
                StudyState.serviceRunning,
                pausedByGuardOrCaptcha,
                StudyState.videoPaused,
                StudyState.videoCur,
                StudyState.videoDur,
                System.currentTimeMillis(),
                StudyState.lastQuizActivityAt);
        if (action == Watchdog.Action.SOFT_RELOAD) {
            int attempt = watchdog.reloadAttempts();
            StudyState.log("播放停滞超过 90 秒，自动重载当前章节（第 " + attempt + " 次）");
            if (!StudyState.currentUrl.isEmpty() && !GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                startStudyUrl(StudyState.currentUrl, StudyState.courseTitle, StudyState.chapterTitle, true);
            }
        } else if (action == Watchdog.Action.ALERT_STALLED) {
            StudyState.log("后台刷课疑似卡死：自动重载 2 次后视频仍未推进");
            postAlertNotification("后台刷课疑似卡死",
                    "自动重载 2 次后视频仍未推进，请检查网络或章节状态", false, false);
        }
    }

    // ---------------------------------------------------------------- 原生计划调度器

    private static ChaoxingModels.Course toCourse(StudyPlanManager.CourseSelection sel) {
        ChaoxingModels.Course c = new ChaoxingModels.Course();
        if (sel == null) return c;
        c.title = sel.title == null ? "" : sel.title;
        c.teacher = sel.teacher == null ? "" : sel.teacher;
        c.courseId = sel.courseId == null ? "" : sel.courseId;
        c.clazzId = sel.clazzId == null ? "" : sel.clazzId;
        c.cpi = sel.cpi == null ? "" : sel.cpi;
        c.entryHref = sel.entryHref == null ? "" : sel.entryHref;
        return c;
    }

    private void updateQueueProgress(StudyPlanManager plan) {
        if (plan == null || plan.size() <= 1) {
            StudyState.queueProgress = "";
            return;
        }
        int pos = Math.min(plan.size(), Math.max(1, plan.currentIndex() + 1));
        StudyState.queueProgress = "第 " + pos + "/" + plan.size() + " 门";
    }

    private String readChaoxingCookie(String primaryUrl) {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.flush();
            if (primaryUrl != null && !primaryUrl.isEmpty()) {
                String c = cm.getCookie(primaryUrl);
                if (c != null && !c.trim().isEmpty()) return c;
            }
            String c = cm.getCookie("https://mooc1.chaoxing.com/");
            if (c != null && !c.trim().isEmpty()) return c;
            c = cm.getCookie("https://chaoxing.com/");
            return c == null ? "" : c;
        } catch (Throwable ignored) {
            return "";
        }
    }

    private void startPlanFromCurrent() {
        if (destroyed) return;
        cancelPendingUnlockRefresh();
        deferredStartPlan = false;
        deferredOpenCurrentChapter = false;
        planModeActive = true;

        activePlan = Prefs.studyPlan(this);
        if (activePlan.isEmpty()) {
            Prefs.sp(this).edit().putBoolean(K_STUDY_PLAN_MODE, false).apply();
            StudyState.queueProgress = "";
            StudyState.currentCourseKey = "";
            StudyState.currentChapterId = "";
            StudyState.status = "学习计划为空";
            StudyState.log("学习计划为空，已停止后台服务");
            stoppedByUser = true;
            stopSelf();
            return;
        }
        Prefs.sp(this).edit().putBoolean(K_STUDY_PLAN_MODE, true).apply();
        if (activePlan.current() == null) {
            activePlan.resetCursor();
            Prefs.saveStudyPlan(this, activePlan);
        }
        updateQueueProgress(activePlan);

        final StudyPlanManager.CourseSelection sel = activePlan.current();
        if (sel == null) {
            stoppedByUser = true;
            stopSelf();
            return;
        }
        activeSelection = sel;
        currentCourseCatalog = new ArrayList<ChaoxingModels.Chapter>();
        currentTargets = new ArrayList<ChaoxingModels.Chapter>();
        currentChapterIndex = -1;
        currentCourseEntryHref = sel.entryHref == null ? "" : sel.entryHref;
        currentCourseFallbackEnc = "";
        lastFinishedEpoch = -1L;
        lastFinishedChapterId = "";

        StudyState.currentCourseKey = sel.courseKey;
        StudyState.currentChapterId = "";
        StudyState.courseTitle = sel.title;
        StudyState.chapterTitle = "";

        if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
            deferredStartPlan = true;
            StudyState.status = StudyState.guardPauseReason;
            StudyState.log("当前未连接 Wi-Fi，计划已挂起等待 Wi-Fi：" + sel.title);
            updateNotification(true);
            return;
        }

        StudyState.status = "正在读取课程目录…";
        StudyState.log("开始计划课程：" + sel.title
                + (StudyState.queueProgress.isEmpty() ? "" : "（" + StudyState.queueProgress + "）"));
        updateNotification(true);

        final long gen = planGeneration.incrementAndGet();
        final ChaoxingModels.Course course = toCourse(sel);
        final String cookie = readChaoxingCookie(STUDENTCOURSE_COOKIE_URL);
        final ExecutorService exec = planExecutor;
        if (exec == null || exec.isShutdown()) return;

        try {
            exec.execute(new Runnable() {
                @Override
                public void run() {
                    if (destroyed || gen != planGeneration.get()) return;
                    if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                        postToMain(new Runnable() {
                            @Override
                            public void run() {
                                if (destroyed || gen != planGeneration.get()) return;
                                if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                                    deferredStartPlan = true;
                                    StudyState.status = StudyState.guardPauseReason;
                                } else {
                                    startPlanFromCurrent();
                                }
                            }
                        });
                        return;
                    }
                    final ChaoxingModels.ChapterParseResult res =
                            ChaoxingModels.fetchChaptersNative(course, cookie, DESKTOP_UA, activePlanConn);
                    postToMain(new Runnable() {
                        @Override
                        public void run() {
                            onCourseChaptersLoaded(gen, sel, res);
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    private PlanRunReport ensureRunReport() {
        if (activeRunReport == null) {
            PlanRunReport saved = Prefs.lastRunReport(this);
            if (!saved.isEmpty() && saved.finishedAt() == 0L) {
                activeRunReport = saved;
            } else {
                activeRunReport = new PlanRunReport(System.currentTimeMillis(), activePlan.size());
            }
        }
        return activeRunReport;
    }

    private void onCourseChaptersLoaded(long gen, StudyPlanManager.CourseSelection sel,
                                        ChaoxingModels.ChapterParseResult res) {
        if (destroyed || gen != planGeneration.get()) return;
        if (res == null) {
            StudyState.lastError = "读取课程目录异常（返回为空）";
            StudyState.log(StudyState.lastError + "，跳过当前课程");
            PlanRunReport r = ensureRunReport();
            r.recordCourseCatalogFailed(sel.courseKey, sel.title, "目录返回为空", System.currentTimeMillis());
            Prefs.saveLastRunReport(this, r);
            advanceToNextCourseOrFinish();
            return;
        }
        if ("need_login".equals(res.error)) {
            handleNeedLogin();
            return;
        }
        if (res.error != null && !res.error.isEmpty()) {
            if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                deferredStartPlan = true;
                StudyState.status = StudyState.guardPauseReason;
                return;
            }
            StudyState.lastError = "读取目录失败：" + res.error;
            StudyState.log(StudyState.lastError + "，切换下一门课程");
            PlanRunReport r = ensureRunReport();
            r.recordCourseCatalogFailed(sel.courseKey, sel.title, res.error, System.currentTimeMillis());
            Prefs.saveLastRunReport(this, r);
            advanceToNextCourseOrFinish();
            return;
        }
        if (res.entryHref != null && !res.entryHref.isEmpty()) {
            currentCourseEntryHref = res.entryHref;
        }
        if (res.enc != null && !res.enc.isEmpty()) {
            currentCourseFallbackEnc = res.enc;
        }
        currentCourseCatalog = new ArrayList<ChaoxingModels.Chapter>(res.chapters);
        List<ChaoxingModels.Chapter> targets = ChaoxingModels.resolveTargetChapters(
                res.chapters, sel.selectionMode, sel.selectedChapterIdSet());
        if (StudyPlanManager.MODE_CUSTOM.equals(sel.selectionMode)) {
            Set<String> doneIds = sel.completedChapterIdSet();
            if (!doneIds.isEmpty()) {
                List<ChaoxingModels.Chapter> remaining = new ArrayList<ChaoxingModels.Chapter>(targets.size());
                for (ChaoxingModels.Chapter ch : targets) {
                    if (ch != null && !doneIds.contains(ch.id)) {
                        remaining.add(ch);
                    }
                }
                targets = remaining;
            }
        }
        if (targets.isEmpty()) {
            StudyState.log("课程「" + sel.title + "」当前无待学章节，自动切换下一门");
            advanceToNextCourseOrFinish();
            return;
        }
        currentTargets = targets;
        currentChapterIndex = 0;
        openTargetChapterAt(0, gen);
    }

    private void openTargetChapterAt(final int idx, final long expectedGen) {
        if (destroyed || expectedGen != planGeneration.get()) return;
        if (activeSelection == null || idx < 0 || idx >= currentTargets.size()) {
            advanceToNextCourseOrFinish();
            return;
        }
        if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
            deferredOpenCurrentChapter = true;
            StudyState.status = StudyState.guardPauseReason;
            return;
        }
        deferredOpenCurrentChapter = false;

        final StudyPlanManager.CourseSelection sel = activeSelection;
        final ChaoxingModels.Chapter ch = currentTargets.get(idx);
        final ChaoxingModels.Course course = toCourse(sel);
        final String fallbackEntryHref = currentCourseEntryHref;
        final String fallbackEnc = currentCourseFallbackEnc;

        StudyState.currentCourseKey = sel.courseKey;
        StudyState.currentChapterId = ch.id == null ? "" : ch.id;
        StudyState.courseTitle = sel.title;
        StudyState.chapterTitle = ch.title == null ? "" : ch.title;
        StudyState.status = "正在获取章节学习凭据…";
        updateNotification(true);

        final String cookie = readChaoxingCookie(CardsEnc.CARDS_ENDPOINT);
        final ExecutorService exec = planExecutor;
        if (exec == null || exec.isShutdown()) return;

        try {
            exec.execute(new Runnable() {
                @Override
                public void run() {
                    if (destroyed || expectedGen != planGeneration.get()) return;
                    if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                        postToMain(new Runnable() {
                            @Override
                            public void run() {
                                if (destroyed || expectedGen != planGeneration.get()) return;
                                if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                                    deferredOpenCurrentChapter = true;
                                    StudyState.status = StudyState.guardPauseReason;
                                } else {
                                    int targetIdx = currentChapterIndex;
                                    if (targetIdx < 0 && !currentTargets.isEmpty()) {
                                        targetIdx = 0;
                                        currentChapterIndex = 0;
                                    }
                                    openTargetChapterAt(targetIdx, expectedGen);
                                }
                            }
                        });
                        return;
                    }
                    final CardsEnc.FetchResult r = CardsEnc.fetch(
                            course.courseId, course.clazzId, ch.id, course.cpi, cookie, DESKTOP_UA, activePlanConn);
                    final boolean cardsNeedLogin = CardsEnc.looksLikeLogin(r.finalUrl, r.body);
                    final String freshEnc = r.ok ? CardsEnc.extractEnc(r.body) : "";
                    final String studyUrl = !freshEnc.isEmpty()
                            ? ChaoxingModels.buildStudyUrl(course, ch, freshEnc, ch.id, fallbackEntryHref)
                            : ChaoxingModels.buildStudyUrl(course, ch, fallbackEnc, "", fallbackEntryHref);
                    postToMain(new Runnable() {
                        @Override
                        public void run() {
                            if (destroyed || expectedGen != planGeneration.get()) return;
                            if (cardsNeedLogin && freshEnc.isEmpty()) {
                                handleNeedLogin();
                                return;
                            }
                            if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                                deferredOpenCurrentChapter = true;
                                StudyState.status = StudyState.guardPauseReason;
                                return;
                            }
                            if (freshEnc.isEmpty()) {
                                StudyState.log("未从 knowledge/cards 取到 enc，已使用目录入口凭据回退");
                            }
                            if (studyUrl == null || studyUrl.isEmpty() || !NetGuard.isTrustedWebUrl(studyUrl)) {
                                StudyState.log("章节地址无效或不受信任，跳过章节：" + ch.title);
                                PlanRunReport r = ensureRunReport();
                                r.recordChapterFailed(sel.courseKey, sel.title, ch.id, ch.title,
                                        "章节地址无效或不受信任", System.currentTimeMillis());
                                Prefs.saveLastRunReport(StudyWebService.this, r);
                                advanceChapterOrCourseAfterFinish(ch.id);
                                return;
                            }
                            startStudyUrl(studyUrl, sel.title, ch.title, false);
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    private void handleChapterFinished(long cbEpoch, String chapterId, String reason) {
        if (destroyed || cbEpoch <= 0L || cbEpoch != activeEpoch || cbEpoch == lastFinishedEpoch) {
            return;
        }
        lastFinishedEpoch = cbEpoch;
        String effectiveId = !chapterId.isEmpty() ? chapterId : StudyState.currentChapterId;
        lastFinishedChapterId = effectiveId;

        if (!planModeActive || activeSelection == null) {
            StudyState.log("当前章节已完成" + (reason.isEmpty() ? "" : "（" + reason + "）"));
            return;
        }
        String chName = StudyState.chapterTitle.isEmpty() ? effectiveId : StudyState.chapterTitle;
        StudyState.log("章节已完成：" + chName + (reason.isEmpty() ? "" : "（" + reason + "）"));
        PlanRunReport r = ensureRunReport();
        r.recordChapterConfirmed(activeSelection.courseKey, activeSelection.title, effectiveId, chName,
                System.currentTimeMillis());
        Prefs.saveLastRunReport(this, r);
        if (!effectiveId.isEmpty() && activePlan.markChapterCompleted(activeSelection.courseKey, effectiveId)) {
            Prefs.saveStudyPlan(this, activePlan);
        }
        advanceChapterOrCourseAfterFinish(effectiveId);
    }

    private void advanceChapterOrCourseAfterFinish(String finishedChapterId) {
        if (destroyed || !planModeActive || activeSelection == null) return;
        if (currentChapterIndex + 1 < currentTargets.size()) {
            currentChapterIndex++;
            openTargetChapterAt(currentChapterIndex, planGeneration.get());
            return;
        }
        if (activeSelection.sequentialUnlock) {
            startSequentialUnlockRefresh(finishedChapterId);
            return;
        }
        advanceToNextCourseOrFinish();
    }

    private void startSequentialUnlockRefresh(String finishedChapterId) {
        cancelPendingUnlockRefresh();
        unlockRetryCount = 0;
        unlockLastFinishedId = finishedChapterId == null ? "" : finishedChapterId;
        scheduleUnlockRefreshStep(planGeneration.get());
    }

    private void scheduleUnlockRefreshStep(final long gen) {
        if (destroyed || gen != planGeneration.get() || activeSelection == null) return;
        if (unlockRetryCount >= UNLOCK_BACKOFF_MS.length) {
            StudyState.log("闯关受阻：重试 3 次后下一节仍未解锁，跳过本课");
            PlanRunReport r = ensureRunReport();
            r.recordCourseUnlockBlocked(activeSelection.courseKey, activeSelection.title,
                    "重试 3 次后下一节仍未解锁", System.currentTimeMillis());
            Prefs.saveLastRunReport(this, r);
            postAlertNotification("闯关受阻：下一节尚未解锁",
                    "可能存在未提交测验或教师定时开放，已跳过本课", false, false);
            advanceToNextCourseOrFinish();
            return;
        }
        long delayMs = UNLOCK_BACKOFF_MS[unlockRetryCount];
        int attemptNo = unlockRetryCount + 1;
        StudyState.status = "等待下一节解锁（第 " + attemptNo + "/3 次刷新）…";
        StudyState.log("闯关模式：" + (delayMs / 1000L) + " 秒后刷新目录检查新解锁章节（第 "
                + attemptNo + "/3 次）");
        updateNotification(true);

        pendingUnlockRunnable = new Runnable() {
            @Override
            public void run() {
                pendingUnlockRunnable = null;
                executeUnlockRefresh(gen);
            }
        };
        if (mainHandler != null) {
            mainHandler.postDelayed(pendingUnlockRunnable, delayMs);
        }
    }

    private boolean abortUnlockIfSequentialDisabled() {
        if (activeSelection == null) return true;
        StudyPlanManager latest = Prefs.studyPlan(this);
        StudyPlanManager.CourseSelection latestSel = latest.get(activeSelection.courseKey);
        if (latestSel == null) {
            cancelPendingUnlockRefresh();
            activePlan = latest;
            if (activePlan.isEmpty()) {
                handlePlanUpdated();
                return true;
            }
            StudyState.log("当前课程已从学习计划移除，立即切换下一门有效课程");
            if (activePlan.current() == null) {
                activePlan.resetCursor();
                Prefs.saveStudyPlan(this, activePlan);
            }
            startPlanFromCurrent();
            return true;
        }
        if (!latestSel.sequentialUnlock) {
            cancelPendingUnlockRefresh();
            activePlan = latest;
            List<StudyPlanManager.CourseSelection> all = activePlan.items();
            for (int i = 0; i < all.size(); i++) {
                if (activeSelection.courseKey.equals(all.get(i).courseKey)) {
                    activePlan.setCurrentIndex(i);
                    break;
                }
            }
            activeSelection = latestSel;
            StudyState.log("本课已关闭闯关模式，结束解锁等待并切换下一门课程");
            advanceToNextCourseOrFinish();
            return true;
        }
        return false;
    }

    private void executeUnlockRefresh(final long gen) {
        if (destroyed || gen != planGeneration.get() || activeSelection == null) return;
        if (abortUnlockIfSequentialDisabled()) return;
        if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
            deferredUnlockRefresh = true;
            StudyState.status = StudyState.guardPauseReason;
            return;
        }
        deferredUnlockRefresh = false;
        unlockRetryCount++;

        final StudyPlanManager.CourseSelection sel = activeSelection;
        final ChaoxingModels.Course course = toCourse(sel);
        final String justFinished = unlockLastFinishedId;
        final String cookie = readChaoxingCookie(STUDENTCOURSE_COOKIE_URL);
        final ExecutorService exec = planExecutor;
        if (exec == null || exec.isShutdown()) return;

        try {
            exec.execute(new Runnable() {
                @Override
                public void run() {
                    if (destroyed || gen != planGeneration.get()) return;
                    if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                        postToMain(new Runnable() {
                            @Override
                            public void run() {
                                if (destroyed || gen != planGeneration.get()) return;
                                unlockRetryCount = Math.max(0, unlockRetryCount - 1);
                                if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                                    deferredUnlockRefresh = true;
                                    StudyState.status = StudyState.guardPauseReason;
                                } else {
                                    executeUnlockRefresh(gen);
                                }
                            }
                        });
                        return;
                    }
                    final ChaoxingModels.ChapterParseResult res =
                            ChaoxingModels.fetchChaptersNative(course, cookie, DESKTOP_UA, activePlanConn);
                    postToMain(new Runnable() {
                        @Override
                        public void run() {
                            onUnlockRefreshResult(gen, sel, justFinished, res);
                        }
                    });
                }
            });
        } catch (Throwable ignored) {}
    }

    private void onUnlockRefreshResult(long gen, StudyPlanManager.CourseSelection sel,
                                       String justFinished, ChaoxingModels.ChapterParseResult res) {
        if (destroyed || gen != planGeneration.get() || activeSelection == null) return;
        if (abortUnlockIfSequentialDisabled()) return;
        if (res != null && "need_login".equals(res.error)) {
            handleNeedLogin();
            return;
        }
        if (res == null || (res.error != null && !res.error.isEmpty())) {
            if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                unlockRetryCount = Math.max(0, unlockRetryCount - 1);
                deferredUnlockRefresh = true;
                StudyState.status = StudyState.guardPauseReason;
                return;
            }
            StudyState.log("闯关刷新目录失败：" + (res == null ? "空响应" : res.error));
            scheduleUnlockRefreshStep(gen);
            return;
        }
        if (res.entryHref != null && !res.entryHref.isEmpty()) {
            currentCourseEntryHref = res.entryHref;
        }
        if (res.enc != null && !res.enc.isEmpty()) {
            currentCourseFallbackEnc = res.enc;
        }
        currentCourseCatalog = new ArrayList<ChaoxingModels.Chapter>(res.chapters);

        StudyPlanManager.UnlockOutcome out =
                StudyPlanManager.evaluateUnlockRefresh(res.chapters, justFinished);
        if (out.state == StudyPlanManager.UnlockState.NEXT_CHAPTER && out.nextChapter != null) {
            cancelPendingUnlockRefresh();
            currentTargets.add(out.nextChapter);
            currentChapterIndex = currentTargets.size() - 1;
            StudyState.log("闯关解锁成功，进入下一节：" + out.nextChapter.title);
            openTargetChapterAt(currentChapterIndex, gen);
        } else if (out.state == StudyPlanManager.UnlockState.ALL_FINISHED) {
            cancelPendingUnlockRefresh();
            StudyState.log("课程「" + sel.title + "」全部章节已学完");
            advanceToNextCourseOrFinish();
        } else {
            scheduleUnlockRefreshStep(gen);
        }
    }

    private void cancelPendingUnlockRefresh() {
        if (mainHandler != null && pendingUnlockRunnable != null) {
            mainHandler.removeCallbacks(pendingUnlockRunnable);
        }
        pendingUnlockRunnable = null;
        deferredUnlockRefresh = false;
        unlockRetryCount = 0;
    }

    private void advanceToNextCourseOrFinish() {
        if (destroyed) return;
        cancelPendingUnlockRefresh();
        StudyPlanManager.CourseSelection next = activePlan.advanceNext();
        Prefs.saveStudyPlan(this, activePlan);
        if (next != null) {
            startPlanFromCurrent();
            return;
        }
        flushFishLog(System.currentTimeMillis());
        PlanRunReport report = ensureRunReport();
        report.markFinished(System.currentTimeMillis());
        Prefs.saveLastRunReport(this, report);

        activePlan.resetAllProgress();
        Prefs.saveStudyPlan(this, activePlan);
        StudyState.queueProgress = "";
        StudyState.currentCourseKey = "";
        StudyState.currentChapterId = "";
        String finalTitle = report.summaryTitle();
        String finalMsg = report.summaryMessage();
        StudyState.status = finalTitle;
        StudyState.log(finalTitle + "：" + finalMsg + "，后台服务已自动停止");
        postAlertNotification(finalTitle, finalMsg, false, false);
        stoppedByUser = true;
        stopSelf();
    }

    private void handlePlanUpdated() {
        if (destroyed) return;
        StudyPlanManager latest = Prefs.studyPlan(this);
        if (!planModeActive) {
            StudyState.queueProgress = "";
            updateNotification(true);
            return;
        }
        if (latest.isEmpty()) {
            planGeneration.incrementAndGet();
            cancelPendingUnlockRefresh();
            activePlan = latest;
            activeSelection = null;
            currentTargets = new ArrayList<ChaoxingModels.Chapter>();
            currentCourseCatalog = new ArrayList<ChaoxingModels.Chapter>();
            currentChapterIndex = -1;
            StudyState.queueProgress = "";
            StudyState.currentCourseKey = "";
            StudyState.currentChapterId = "";
            StudyState.status = "学习计划已清空";
            StudyState.log("学习计划已清空，后台服务自动停止");
            stoppedByUser = true;
            stopSelf();
            return;
        }

        String runningCourseKey = StudyState.currentCourseKey == null ? "" : StudyState.currentCourseKey;
        StudyPlanManager.CourseSelection updatedSel =
                runningCourseKey.isEmpty() ? null : latest.get(runningCourseKey);
        activePlan = latest;
        if (updatedSel == null) {
            StudyState.log("当前课程已从学习计划移除，立即切换下一门有效课程");
            if (activePlan.current() == null) {
                activePlan.resetCursor();
                Prefs.saveStudyPlan(this, activePlan);
            }
            startPlanFromCurrent();
            return;
        }

        // 确保计划游标与正在执行的课程索引保持同步，并刷新队列进度
        List<StudyPlanManager.CourseSelection> all = activePlan.items();
        for (int i = 0; i < all.size(); i++) {
            if (runningCourseKey.equals(all.get(i).courseKey)) {
                if (activePlan.currentIndex() != i) {
                    activePlan.setCurrentIndex(i);
                    Prefs.saveStudyPlan(this, activePlan);
                }
                break;
            }
        }
        activeSelection = updatedSel;
        updateQueueProgress(activePlan);
        updateNotification(true);

        if ((pendingUnlockRunnable != null || deferredUnlockRefresh) && !updatedSel.sequentialUnlock) {
            cancelPendingUnlockRefresh();
            StudyState.log("本课已关闭闯关模式，结束解锁等待并切换下一门课程");
            advanceToNextCourseOrFinish();
            return;
        }

        // 若目录已缓存，立即按最新选择刷新目标章节列表；若当前章节在 CUSTOM 模式下被取消勾选则立刻跳转
        String runningChapterId = StudyState.currentChapterId == null ? "" : StudyState.currentChapterId;
        boolean uncheckedInCustom = StudyPlanManager.MODE_CUSTOM.equals(updatedSel.selectionMode)
                && !runningChapterId.isEmpty()
                && !updatedSel.selectedChapterIdSet().contains(runningChapterId);

        if (!currentCourseCatalog.isEmpty()) {
            List<ChaoxingModels.Chapter> newTargets = ChaoxingModels.resolveTargetChapters(
                    currentCourseCatalog, updatedSel.selectionMode, updatedSel.selectedChapterIdSet());
            if (!uncheckedInCustom) {
                int newIdx = indexOfChapter(newTargets, runningChapterId);
                currentTargets = newTargets;
                if (newIdx >= 0) {
                    currentChapterIndex = newIdx;
                } else if (deferredOpenCurrentChapter && !newTargets.isEmpty()) {
                    currentChapterIndex = 0;
                } else {
                    currentChapterIndex = -1; // 若为 -1 且已在播放，本章播完后将从 newTargets[0] 继续
                }
                return;
            }
            StudyState.log("当前章节已从计划取消勾选，立即切换下一目标章节");
            cancelPendingUnlockRefresh();
            long gen = planGeneration.incrementAndGet();
            if (!newTargets.isEmpty()) {
                currentTargets = newTargets;
                currentChapterIndex = 0;
                openTargetChapterAt(0, gen);
            } else {
                advanceToNextCourseOrFinish();
            }
        } else if (uncheckedInCustom) {
            StudyState.log("当前章节已从计划取消勾选，重新载入当前课程目标");
            startPlanFromCurrent();
        }
    }

    private static int indexOfChapter(List<ChaoxingModels.Chapter> list, String chapterId) {
        if (list == null || chapterId == null || chapterId.isEmpty()) return -1;
        for (int i = 0; i < list.size(); i++) {
            ChaoxingModels.Chapter ch = list.get(i);
            if (ch != null && chapterId.equals(ch.id)) return i;
        }
        return -1;
    }

    private void handleCaptchaDetected(long cbEpoch, String detail) {
        if (destroyed || cbEpoch <= 0L || cbEpoch != activeEpoch) return;
        StudyState.captchaAlert = true;
        StudyState.captchaDetail = detail == null ? "" : detail;
        StudyState.status = "检测到安全验证，已暂停";
        StudyState.log("检测到安全验证 / 滑块"
                + (StudyState.captchaDetail.isEmpty() ? "" : "：" + StudyState.captchaDetail));
        sendGuardPauseToJs(true, "captcha");
        postAlertNotification("检测到安全验证 / 滑块",
                "已暂停后台播放，请返回 App 查看或前往学习通完成验证", false, true);
        updateNotification(true);
    }

    private void cancelPendingPageRetry() {
        if (mainHandler != null && pendingPageRetryRunnable != null) {
            mainHandler.removeCallbacks(pendingPageRetryRunnable);
        }
        pendingPageRetryRunnable = null;
        deferredPageRetry = false;
    }

    private void abortActivePlanConnection() {
        final HttpURLConnection conn = activePlanConn.getAndSet(null);
        if (conn == null) return;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }, "whale-plan-abort");
        t.setDaemon(true);
        t.start();
    }

    private void handleMainFrameLoadFailure(String reason) {
        if (destroyed) return;
        mainFrameLoadFailed = true;
        StudyState.lastError = reason == null ? "页面加载失败" : reason;
        StudyState.log(StudyState.lastError);

        if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
            deferredPageRetry = true;
            StudyState.status = StudyState.guardPauseReason;
            updateNotification(true);
            return;
        }
        if (pendingPageRetryRunnable != null) {
            return;
        }
        if (pageErrorRetryCount < PAGE_ERROR_BACKOFF_MS.length && !StudyState.currentUrl.isEmpty()) {
            long delayMs = PAGE_ERROR_BACKOFF_MS[pageErrorRetryCount];
            pageErrorRetryCount++;
            final int attemptNo = pageErrorRetryCount;
            final String retryUrl = StudyState.currentUrl;
            final String retryCourse = StudyState.courseTitle;
            final String retryChapter = StudyState.chapterTitle;
            StudyState.status = "页面加载失败，" + (delayMs / 1000L) + " 秒后重试（第 "
                    + attemptNo + "/" + PAGE_ERROR_BACKOFF_MS.length + " 次）…";
            StudyState.log("页面加载异常，" + (delayMs / 1000L) + " 秒后自动重载（第 "
                    + attemptNo + "/" + PAGE_ERROR_BACKOFF_MS.length + " 次）");
            updateNotification(true);
            pendingPageRetryRunnable = new Runnable() {
                @Override
                public void run() {
                    pendingPageRetryRunnable = null;
                    if (destroyed || !retryUrl.equals(StudyState.currentUrl)) return;
                    if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                        pageErrorRetryCount = Math.max(0, pageErrorRetryCount - 1);
                        deferredPageRetry = true;
                        StudyState.status = StudyState.guardPauseReason;
                        updateNotification(true);
                        return;
                    }
                    startStudyUrl(retryUrl, retryCourse, retryChapter, true);
                }
            };
            if (mainHandler != null) {
                mainHandler.postDelayed(pendingPageRetryRunnable, delayMs);
            }
            return;
        }

        // 连续多次加载失败：告警；计划模式下自动跳过当前章节继续后续任务，避免队列永久卡死
        postAlertNotification("章节页面连续加载失败",
                StudyState.lastError + (planModeActive ? "，已自动跳过当前章节继续后续计划" : "，请检查网络连接"),
                false, false);
        if (planModeActive && activeSelection != null) {
            pageErrorRetryCount = 0;
            StudyState.log("连续 " + PAGE_ERROR_BACKOFF_MS.length + " 次页面加载失败，跳过当前章节继续后续计划");
            PlanRunReport r = ensureRunReport();
            r.recordChapterFailed(activeSelection.courseKey, activeSelection.title,
                    StudyState.currentChapterId, StudyState.chapterTitle,
                    StudyState.lastError, System.currentTimeMillis());
            Prefs.saveLastRunReport(this, r);
            advanceChapterOrCourseAfterFinish(StudyState.currentChapterId);
        } else {
            StudyState.status = "页面加载失败，请检查网络";
            updateNotification(true);
        }
    }

    private boolean handleRenderProcessGone(WebView crashedView, RenderProcessGoneDetail detail) {
        boolean didCrash = detail != null && detail.didCrash();
        String kind = didCrash ? "渲染进程崩溃" : "渲染进程被系统回收";
        StudyState.lastError = "后台 WebView " + kind;
        StudyState.log(StudyState.lastError + "，正在安全重建…");

        rotateBridgeSession();
        cancelPendingPageRetry();
        if (mainHandler != null && pendingWebViewRecreateRunnable != null) {
            mainHandler.removeCallbacks(pendingWebViewRecreateRunnable);
            pendingWebViewRecreateRunnable = null;
        }

        WebView dying = crashedView != null ? crashedView : webView;
        if (dying == webView) {
            webView = null;
        }
        if (dying != null) {
            if (windowManager != null) {
                try { windowManager.removeViewImmediate(dying); } catch (Throwable ignored) {}
            }
            try { dying.destroy(); } catch (Throwable ignored) {}
        }

        if (destroyed) return true;
        renderCrashRecoverCount++;
        if (renderCrashRecoverCount > MAX_RENDER_CRASH_RECOVERIES) {
            StudyState.status = "WebView 连续崩溃，服务已停止";
            StudyState.log("WebView 连续崩溃超过 " + MAX_RENDER_CRASH_RECOVERIES + " 次，停止服务防止死循环");
            postAlertNotification("后台 WebView 连续崩溃",
                    "请重新打开 App 启动刷课或检查系统 WebView 状态", false, false);
            stoppedByUser = true;
            stopSelf();
            return true;
        }

        StudyState.status = "WebView " + kind + "，正在自动恢复（第 "
                + renderCrashRecoverCount + "/" + MAX_RENDER_CRASH_RECOVERIES + " 次）…";
        updateNotification(true);
        pendingWebViewRecreateRunnable = new Runnable() {
            @Override
            public void run() {
                pendingWebViewRecreateRunnable = null;
                if (destroyed) return;
                if (!ensureWebView()) {
                    StudyState.log("WebView 重建失败，停止后台服务");
                    postAlertNotification("后台 WebView 重建失败", StudyState.lastError, false, false);
                    stoppedByUser = true;
                    stopSelf();
                    return;
                }
                if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                    deferredPageRetry = !StudyState.currentUrl.isEmpty();
                    StudyState.status = StudyState.guardPauseReason;
                    updateNotification(true);
                    return;
                }
                if (!StudyState.currentUrl.isEmpty()) {
                    startStudyUrl(StudyState.currentUrl, StudyState.courseTitle, StudyState.chapterTitle, true);
                } else if (planModeActive) {
                    startPlanFromCurrent();
                }
            }
        };
        if (mainHandler != null) {
            mainHandler.postDelayed(pendingWebViewRecreateRunnable, 1500L);
        }
        return true;
    }

    private void postToMain(Runnable r) {
        final Handler mh = mainHandler;
        if (mh != null && !destroyed) {
            mh.post(r);
        }
    }

    // ---------------------------------------------------------------- 脚本与 WebView

    private void loadUserScript() {
        try (InputStream is = getAssets().open("userscript.js");
             BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            userScript = sb.toString();
        } catch (Throwable t) {
            StudyState.lastError = "内置脚本读取失败：" + t.getClass().getSimpleName();
            StudyState.log(StudyState.lastError);
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private boolean ensureWebView() {
        if (!Settings.canDrawOverlays(this)) {
            StudyState.lastError = "缺少悬浮窗权限，无法后台保活。请回 App 开启「悬浮窗权限」";
            StudyState.log(StudyState.lastError);
            return false;
        }
        try {
            windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
            if (windowManager == null) throw new IllegalStateException("no window manager");
            final WebView w = new WebView(this);
            w.setBackgroundColor(Color.TRANSPARENT);
            WebSettings ws = w.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setDatabaseEnabled(true);
            ws.setMediaPlaybackRequiresUserGesture(false);
            ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            ws.setAllowContentAccess(false);
            ws.setAllowFileAccessFromFileURLs(false);
            ws.setAllowUniversalAccessFromFileURLs(false);
            ws.setSaveFormData(false);
            ws.setSafeBrowsingEnabled(true);
            ws.setJavaScriptCanOpenWindowsAutomatically(false);
            WebView.setWebContentsDebuggingEnabled(false);
            ws.setUserAgentString(DESKTOP_UA);
            ws.setUseWideViewPort(true);
            ws.setLoadWithOverviewMode(true);
            ws.setSupportZoom(false);
            ws.setBuiltInZoomControls(false);
            ws.setAllowFileAccess(false);
            ws.setSupportMultipleWindows(false);
            ws.setCacheMode(WebSettings.LOAD_DEFAULT);
            CookieManager cm = CookieManager.getInstance();
            cm.setAcceptCookie(true);
            cm.setAcceptThirdPartyCookies(w, true);
            cm.flush();
            w.addJavascriptInterface(new StudyBridge(), "AndroidBridge");
            w.setWebViewClient(new WebViewClient() {
                @Override
                public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    super.onPageStarted(view, url, favicon);
                    mainFrameLoadFailed = false;
                    // 页面开始导航立即作废旧页令牌并取消旧页在途 XHR（防切页加载期串台）
                    rotateBridgeSession();
                    String pageKey = stripFragment(url);
                    if (!softReloadInProgress && !pageKey.isEmpty() && !pageKey.equals(lastStartedPageKey)) {
                        watchdog.onPageChanged();
                    }
                    if (!pageKey.isEmpty()) {
                        lastStartedPageKey = pageKey;
                    }
                    if (url != null) StudyState.currentUrl = url;
                    if (isLoginUrl(url)) handleNeedLogin();
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    super.onPageFinished(view, url);
                    softReloadInProgress = false;
                    try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                    if (url == null || mainFrameLoadFailed) return;
                    pageErrorRetryCount = 0;
                    renderCrashRecoverCount = 0;
                    cancelPendingPageRetry();
                    if (isLoginUrl(url)) {
                        handleNeedLogin();
                        return;
                    }
                    if (url.contains("chaoxing.com")) injectStudy(view, url);
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    if (request == null || request.getUrl() == null) return true;
                    // 后台 WebView 只在学习通 https 页面内导航，其余（含 http / 外站 / 自定义 scheme）一律拦下
                    return !NetGuard.isTrustedWebUrl(request.getUrl().toString());
                }

                @Override
                public void onReceivedSslError(WebView view, android.webkit.SslErrorHandler handler,
                                               android.net.http.SslError error) {
                    if (handler != null) handler.cancel();
                }

                @Override
                public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                    super.onReceivedError(view, request, error);
                    if (request != null && request.isForMainFrame()) {
                        CharSequence desc = error == null ? null : error.getDescription();
                        handleMainFrameLoadFailure("页面加载失败：" + (desc == null ? "未知网络错误" : desc));
                    }
                }

                @Override
                public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                                WebResourceResponse errorResponse) {
                    super.onReceivedHttpError(view, request, errorResponse);
                    if (request != null && request.isForMainFrame() && errorResponse != null) {
                        int code = errorResponse.getStatusCode();
                        if (code >= 500 || code == 408 || code == 429) {
                            handleMainFrameLoadFailure("页面返回 HTTP " + code);
                        }
                    }
                }

                @Override
                public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                    return handleRenderProcessGone(view, detail);
                }
            });
            w.setWebChromeClient(new WebChromeClient());
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    dp(320), dp(480),
                    Build.VERSION.SDK_INT >= 26
                            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = 0;
            lp.y = 0;
            lp.alpha = 0.01f;
            windowManager.addView(w, lp);
            webView = w;
            w.onResume();
            w.resumeTimers();
            return true;
        } catch (Throwable t) {
            StudyState.lastError = "后台 WebView 创建失败：" + t.getClass().getSimpleName();
            StudyState.log(StudyState.lastError);
            return false;
        }
    }

    private static String stripFragment(String url) {
        if (url == null) return "";
        int idx = url.indexOf('#');
        return idx >= 0 ? url.substring(0, idx) : url;
    }

    private boolean isLoginUrl(String url) {
        if (url == null) return false;
        return url.contains("passport2.chaoxing.com") || url.contains("passport.chaoxing.com")
                || url.contains("sso.chaoxing.com") || url.contains("/login?fid=");
    }

    private void handleNeedLogin() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            postToMain(new Runnable() {
                @Override
                public void run() {
                    handleNeedLogin();
                }
            });
            return;
        }
        if (needLoginHandled || destroyed) return;
        needLoginHandled = true;
        planGeneration.incrementAndGet();
        abortActivePlanConnection();
        cancelPendingUnlockRefresh();
        cancelPendingPageRetry();
        StudyState.needLogin = true;
        StudyState.lastError = "学习通登录已失效，请回 App 重新扫码登录";
        StudyState.status = "登录已失效";
        StudyState.log(StudyState.lastError);
        postAlertNotification("学习通登录已失效", "请点击返回 App 重新扫码登录", true, false);
        updateNotification(true);
        if (mainHandler != null) {
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    stopSelf();
                }
            }, 1200);
        }
    }

    private void injectStudy(WebView view, String url) {
        if (userScript == null || userScript.isEmpty()) loadUserScript();
        if (userScript.isEmpty()) return;
        StudyState.scriptInjectedAt = System.currentTimeMillis();
        StudyState.currentUrl = url;
        String cfgLiteral = "{}";
        try { cfgLiteral = JSONObject.quote(Prefs.scriptConfigJson(this, StudyState.currentCourseKey)); } catch (Throwable ignored) {}
        String mergedRulesJson = deviceProfile == null ? "{}" : deviceProfile.rulesJson;
        String customDomRules = Prefs.domRulesJson(this);
        if (!customDomRules.isEmpty()) {
            try {
                JSONObject merged = new JSONObject(mergedRulesJson);
                JSONObject patchRules = new JSONObject(customDomRules);
                Iterator<String> it = patchRules.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    String v = patchRules.optString(k, "");
                    if (!v.isEmpty()) merged.put(k, v);
                }
                mergedRulesJson = merged.toString();
            } catch (Throwable ignored) {}
        }
        final long ep = rotateBridgeSession();
        if (ep <= 0L) return;
        final long cfgVer = configVersion.get();
        String prelude = "(function(){var __wt='" + bridgeToken + "';var __ep=" + ep + ";"
                + "try{localStorage.setItem('cxMigV105','1');"
                + "localStorage.setItem('cxConfig'," + cfgLiteral + ");}catch(e){}"
                + "window.__cxConfigVersion=" + cfgVer + ";"
                + "window.__cxPlanMode=" + (planModeActive ? "true" : "false") + ";"
                + "window.__cxRules=" + mergedRulesJson + ";"
                + "window.__cxBridge={status:function(s){try{AndroidBridge.studyStatusRaw(__wt,String(s));}catch(e){}},"
                + "log:function(m,l){try{AndroidBridge.studyLogRaw(__wt,String(m),String(l));}catch(e){}},"
                + "progress:function(c,d,p){try{AndroidBridge.studyProgressRaw(__wt,c|0,d|0,!!p);}catch(e){}},"
                + "chapterFinished:function(cid,r){try{AndroidBridge.chapterFinishedRaw(__wt,String(cid||''),String(r||''));}catch(e){}},"
                + "captchaDetected:function(d){try{AndroidBridge.captchaDetectedRaw(__wt,String(d||''));}catch(e){}},"
                + "quizActivity:function(){try{AndroidBridge.quizActivityRaw(__wt);}catch(e){}},"
                + "cacheLookup:function(fp,cb){var run=function(done){var id='';try{id='c'+__ep+'_'+(++cseq);"
                + "window.__quizCachePending[id]=done;"
                + "AndroidBridge.quizCacheLookupRaw(__wt,__ep,id,String(fp||''));}"
                + "catch(e){if(id&&window.__quizCachePending){delete window.__quizCachePending[id];}"
                + "try{done(null);}catch(_){}}};"
                + "if(typeof cb==='function'){run(cb);return;}"
                + "return new Promise(function(resolve){run(resolve);});},"
                + "cachePut:function(entry){try{AndroidBridge.quizCachePutRaw(__wt,"
                + "typeof entry==='string'?entry:JSON.stringify(entry||{}));}catch(e){}},"
                + "recordReview:function(item){try{AndroidBridge.recordReviewRaw(__wt,"
                + "typeof item==='string'?item:JSON.stringify(item||{}));}catch(e){}}};"
                // 二次注入覆盖 __gmPending / __quizCachePending 前，先排空旧代际残留回调，避免旧协程 Promise 永不 settle
                + "try{var __oldP=window.__gmPending;if(__oldP&&typeof __oldP==='object'){"
                + "Object.keys(__oldP).forEach(function(k){var o=__oldP[k];delete __oldP[k];"
                + "try{if(o&&o.onerror)o.onerror({error:'epoch_replaced'});}catch(_){}});}}catch(_){}"
                + "try{var __oldC=window.__quizCachePending;if(__oldC&&typeof __oldC==='object'){"
                + "Object.keys(__oldC).forEach(function(k){var fn=__oldC[k];delete __oldC[k];"
                + "try{if(typeof fn==='function')fn(null);}catch(_){}});}}catch(_){}"
                + "var seq=0;var cseq=0;window.__gmEpoch=__ep;window.__gmPending={};window.__quizCachePending={};"
                + "window.__quizCacheDone=function(ep,id,hitJson){if(ep!==window.__gmEpoch)return;"
                + "var fn=window.__quizCachePending[id];if(!fn)return;"
                + "delete window.__quizCachePending[id];var parsed=null;"
                + "try{if(hitJson)parsed=JSON.parse(hitJson);}catch(_){parsed=null;}"
                + "try{fn(parsed);}catch(_){}};"
                + "window.GM_xmlhttpRequest=function(opts){try{var id='e'+__ep+'_'+(++seq);window.__gmPending[id]=opts||{};"
                + "var hdrs=JSON.stringify((opts&&opts.headers)||{});"
                + "AndroidBridge.gmXhrRaw(__wt,__ep,id,(opts&&opts.method)||'GET',(opts&&opts.url)||'',"
                + "opts&&opts.data!=null?String(opts.data):'',hdrs,(opts&&opts.timeout)||20000);"
                + "}catch(e){try{if(opts&&opts.onerror)opts.onerror({error:String(e)});}catch(_){}}};"
                + "window.__gmXhrDone=function(ep,id,ok,status,text,err){if(ep!==window.__gmEpoch)return;"
                + "var o=window.__gmPending[id];if(!o)return;"
                + "delete window.__gmPending[id];try{if(ok){if(o.onload)o.onload({status:status,responseText:text||''});}"
                + "else{if(o.onerror)o.onerror({error:err||'network'});}}catch(e){}};"
                + "})();\n";
        // 内置脚本对原生桥的调用改走闭包里的 __cxBridge（调用时携带令牌）
        String script = userScript.replace("AndroidBridge.studyStatus(", "__cxBridge.status(")
                .replace("AndroidBridge.studyLog(", "__cxBridge.log(")
                .replace("AndroidBridge.studyProgress(", "__cxBridge.progress(");
        view.evaluateJavascript(prelude + script, null);
        // 若当前处于护栏暂停或安全验证暂停状态，新注入页面立即同步暂停指令
        if (StudyState.captchaAlert) {
            sendGuardPauseToJs(true, "captcha");
        } else if (!StudyState.guardPauseReason.isEmpty()) {
            sendGuardPauseToJs(true, StudyState.guardPauseReason);
        }
        if (!url.equals(lastDiagUrl)) {
            lastDiagUrl = url;
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (webView == null || destroyed) return;
                    String probe = "(function(){try{var fs=Array.from(document.querySelectorAll('iframe')).map(function(f){"
                            + "return (f.id||'?')+'@'+String(f.src||f.getAttribute('data')||'').slice(0,60)});"
                            + "var body=document.body?String(document.body.innerText||'').replace(/\\s+/g,' ').slice(0,50):'';"
                            + "AndroidBridge.studyDiagRaw('" + bridgeToken + "','页面'+location.pathname+' | '+String(document.title||'').slice(0,24)"
                            + "+' | iframe='+fs.length+' '+fs.slice(0,2).join(' ; ')+' | '+body);"
                            + "}catch(e){AndroidBridge.studyDiagRaw('" + bridgeToken + "','页面诊断异常 '+e.message);}})();";
                    webView.evaluateJavascript(probe, null);
                }
            }, 8000);
        }
    }

    private void startStudyUrl(String url, String course, String chapter) {
        startStudyUrl(url, course, chapter, false);
    }

    private void startStudyUrl(String url, String course, String chapter, boolean isSoftReload) {
        if (url == null || url.isEmpty()) return;
        if (!NetGuard.isTrustedWebUrl(url)) {
            StudyState.lastError = "章节链接不在可信学习通域名内，已拒绝打开";
            StudyState.log(StudyState.lastError);
            return;
        }
        if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
            StudyState.status = StudyState.guardPauseReason;
            return;
        }
        needLoginHandled = false;
        StudyState.needLogin = false;
        StudyState.lastError = "";
        StudyState.courseTitle = course == null ? "" : course;
        StudyState.chapterTitle = chapter == null ? "" : chapter;
        StudyState.status = isSoftReload ? "正在自动重载当前章节…" : "正在打开章节页面…";
        StudyState.videoCur = 0;
        StudyState.videoDur = 0;
        StudyState.videoPercent = -1;
        StudyState.videoPaused = true;
        StudyState.currentUrl = url;
        StudyState.scriptInjectedAt = 0;
        if (!isSoftReload) {
            softReloadInProgress = false;
            mainFrameLoadFailed = false;
            pageErrorRetryCount = 0;
            cancelPendingPageRetry();
            watchdog.onPageChanged();
            StudyState.captchaAlert = false;
            StudyState.captchaDetail = "";
        }
        Prefs.sp(this).edit()
                .putString(Prefs.K_STUDY_URL, url)
                .putString(Prefs.K_STUDY_COURSE, StudyState.courseTitle)
                .putString(Prefs.K_STUDY_CHAPTER, StudyState.chapterTitle)
                .apply();
        if (webView != null) {
            rotateBridgeSession();
            webView.stopLoading();
            if (isSoftReload) {
                softReloadInProgress = true;
                watchdog.onSoftReload();
            }
            webView.loadUrl(url);
        } else if (isSoftReload) {
            watchdog.onSoftReload();
        }
        if (!isSoftReload) {
            StudyState.log("开始后台学习：" + StudyState.courseTitle
                    + (StudyState.chapterTitle.isEmpty() ? "" : " · " + StudyState.chapterTitle));
        }
    }

    // ---------------------------------------------------------------- 通知

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.channel_desc));
        ch.setShowBadge(false);
        ch.enableLights(false);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);

        NotificationChannel alertCh = new NotificationChannel(ALERT_CHANNEL_ID,
                "刷课异常与完成提醒", NotificationManager.IMPORTANCE_HIGH);
        alertCh.setDescription("登录失效、安全验证、卡死、定时结束与刷课完成提醒");
        alertCh.setShowBadge(true);
        alertCh.enableLights(true);
        alertCh.enableVibration(true);
        nm.createNotificationChannel(alertCh);
    }

    private void postAlertNotification(String title, String body, boolean openLogin, boolean captchaFlag) {
        String safeTitle = title == null ? "" : title;
        String safeBody = body == null ? "" : body;
        String sig = safeTitle + "|" + safeBody + "|" + openLogin + "|" + captchaFlag;
        long now = SystemClock.elapsedRealtime();
        synchronized (alertLock) {
            if (sig.equals(lastAlertSignature) && now - lastAlertAt < ALERT_COOLDOWN_MS) {
                return;
            }
            lastAlertSignature = sig;
            lastAlertAt = now;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        try {
            Intent open = new Intent(this, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            if (openLogin) open.putExtra(EXTRA_OPEN_LOGIN, true);
            if (captchaFlag) open.putExtra(EXTRA_CAPTCHA_ALERT, true);
            PendingIntent pi = PendingIntent.getActivity(this, 101, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(this, ALERT_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_stat_whale)
                    .setContentTitle(safeTitle)
                    .setContentText(safeBody)
                    .setStyle(new Notification.BigTextStyle().bigText(safeBody))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setVisibility(Notification.VISIBILITY_PUBLIC)
                    .build();
            nm.notify(ALERT_NOTIFICATION_ID, n);
        } catch (Throwable ignored) {}
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (StudyState.needLogin) open.putExtra(EXTRA_OPEN_LOGIN, true);
        if (StudyState.captchaAlert) open.putExtra(EXTRA_CAPTCHA_ALERT, true);
        PendingIntent contentPi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, StudyWebService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent togglePause = new Intent(this, StudyWebService.class);
        togglePause.setAction(ACTION_TOGGLE_PAUSE);
        PendingIntent pausePi = PendingIntent.getService(this, 3, togglePause,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title;
        if (StudyState.needLogin) {
            title = "学习通登录已失效";
        } else if (StudyState.captchaAlert) {
            title = "检测到安全验证（已暂停）";
        } else if (!StudyState.guardPauseReason.isEmpty()) {
            title = "后台刷课已暂停";
        } else if (StudyState.userPaused) {
            title = "后台刷课已手动暂停";
        } else if (!StudyState.queueProgress.isEmpty()) {
            title = "小鲸鱼后台刷课中 · " + StudyState.queueProgress;
        } else {
            title = "小鲸鱼后台刷课中";
        }
        String text = StudyState.notificationText();
        String big = StudyState.summaryFull() + "\n\n已运行 "
                + ((SystemClock.elapsedRealtime() - startedAt) / 60000L) + " 分钟";
        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_whale)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(big))
                .setContentIntent(contentPi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(0, StudyState.userPaused ? "继续刷课" : "暂停刷课", pausePi)
                .addAction(0, "停止刷课", stopPi);
        return b.build();
    }

    private void updateNotification(boolean force) {
        String text = StudyState.notificationText();
        long now = SystemClock.uptimeMillis();
        if (!force && text.equals(lastNotificationText) && now - lastNotifyAt < 10000) return;
        lastNotificationText = text;
        lastNotifyAt = now;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try { nm.notify(NOTIFICATION_ID, buildNotification()); } catch (Throwable ignored) {}
        }
    }

    // ---------------------------------------------------------------- 锁 / 重启

    private void acquireLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StudyWhale::webGuard");
                wakeLock.setReferenceCounted(false);
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        } catch (Throwable ignored) {}
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null && wifiLock == null) {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "StudyWhale::wifi");
                wifiLock.setReferenceCounted(false);
            }
            if (wifiLock != null && !wifiLock.isHeld()) wifiLock.acquire();
        } catch (Throwable ignored) {}
    }

    private void releaseLocks() {
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Throwable ignored) {}
        try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); } catch (Throwable ignored) {}
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        try {
            Intent restart = new Intent(this, StudyWebService.class);
            PendingIntent pi = PendingIntent.getForegroundService(this, 99, restart,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME,
                        SystemClock.elapsedRealtime() + 3000, pi);
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        if (blocked) {
            StudyState.serviceRunning = false;
            INSTANCE = null;
            super.onDestroy();
            return;
        }
        planGeneration.incrementAndGet();
        abortActivePlanConnection();
        cancelPendingUnlockRefresh();
        cancelPendingPageRetry();
        if (mainHandler != null && pendingWebViewRecreateRunnable != null) {
            mainHandler.removeCallbacks(pendingWebViewRecreateRunnable);
            pendingWebViewRecreateRunnable = null;
        }
        if (planExecutor != null) {
            try { planExecutor.shutdownNow(); } catch (Throwable ignored) {}
            planExecutor = null;
        }
        if (storageExecutor != null) {
            try { storageExecutor.shutdown(); } catch (Throwable ignored) {}
            storageExecutor = null;
        }
        StudyState.serviceRunning = false;
        StudyState.guardPauseReason = "";
        StudyState.timerRemainingSec = -1L;
        StudyState.queueProgress = "";
        StudyState.currentCourseKey = "";
        StudyState.currentChapterId = "";
        StudyState.lastQuizActivityAt = 0L;
        if (stoppedByUser) {
            StudyState.captchaAlert = false;
            StudyState.captchaDetail = "";
        }
        INSTANCE = null;
        bridgeToken = "";
        activeEpoch = -1L;
        xhrSession.shutdown();
        if (mainHandler != null) mainHandler.removeCallbacksAndMessages(null);
        releaseLocks();
        flushFishLog(System.currentTimeMillis()); // 补写不到 60 秒的尾数
        if (webView != null) {
            WebView dying = webView;
            webView = null;
            if (windowManager != null) {
                try { windowManager.removeViewImmediate(dying); } catch (Throwable ignored) {}
            }
            try {
                dying.stopLoading();
                dying.onPause();
                dying.destroy();
            } catch (Throwable ignored) {}
        }
        if (stoppedByUser || StudyState.needLogin) {
            Prefs.sp(this).edit().remove(Prefs.K_STUDY_URL)
                    .remove(Prefs.K_STUDY_COURSE).remove(Prefs.K_STUDY_CHAPTER)
                    .remove(K_STUDY_PLAN_MODE).apply();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // ---------------------------------------------------------------- JS 桥

    private static final class XhrOutcome {
        boolean gotResponse = false;
        int code = 0;
        String text = "";
        String err = "";
        String errTag = "网络异常";
    }

    private synchronized QuizCacheStore getQuizCacheStore() {
        if (quizCacheStore == null) {
            quizCacheStore = QuizCacheStore.shared(this);
        }
        return quizCacheStore;
    }

    private synchronized ReviewQueueStore getReviewQueueStore() {
        if (reviewQueueStore == null) {
            reviewQueueStore = ReviewQueueStore.shared(this);
        }
        return reviewQueueStore;
    }

    private void postQuizCacheDone(final long reqEpoch, final String id, final String hitJson) {
        final String safeJson = hitJson == null ? "" : hitJson;
        final Handler mh = mainHandler;
        if (mh == null || destroyed) return;
        mh.post(new Runnable() {
            @Override
            public void run() {
                if (webView == null || destroyed || reqEpoch != activeEpoch || !xhrSession.isCurrent(reqEpoch)) {
                    return;
                }
                try {
                    String js = "window.__quizCacheDone(" + reqEpoch + "," + JSONObject.quote(id)
                            + "," + JSONObject.quote(safeJson) + ");";
                    webView.evaluateJavascript(js, null);
                } catch (Throwable ignored) {}
            }
        });
    }

    private static List<String> toStringList(List<Object> raw) {
        List<String> out = new ArrayList<String>();
        if (raw == null) return out;
        for (Object o : raw) {
            if (o instanceof String) {
                out.add((String) o);
            } else if (o instanceof Number || o instanceof Boolean) {
                out.add(String.valueOf(o));
            }
        }
        return out;
    }

    private void postGmXhrDone(final long reqEpoch, final String id, final boolean ok,
                               final int code, final String text, final String err) {
        final String ftext = text == null ? "" : (text.length() > 3000000 ? text.substring(0, 3000000) : text);
        final String ferr = err == null ? "" : err;
        final Handler mh = mainHandler;
        if (mh == null || destroyed) return;
        mh.post(new Runnable() {
            @Override
            public void run() {
                if (webView == null || destroyed || !xhrSession.isCurrent(reqEpoch)) return;
                try {
                    String js = "window.__gmXhrDone(" + reqEpoch + "," + JSONObject.quote(id)
                            + "," + ok + "," + code
                            + "," + JSONObject.quote(ftext)
                            + "," + JSONObject.quote(ferr) + ");";
                    webView.evaluateJavascript(js, null);
                } catch (Throwable ignored) {}
            }
        });
    }

    private static Map<String, String> parseSafeHeaders(String headersJson) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        try {
            JSONObject h = new JSONObject(headersJson == null || headersJson.isEmpty() ? "{}" : headersJson);
            Iterator<String> it = h.keys();
            int count = 0;
            while (it.hasNext()) {
                String k = it.next();
                if (++count > 24) break;
                if (k == null || !k.matches("[A-Za-z0-9-]{1,40}")) continue;
                String lower = k.toLowerCase(Locale.ROOT);
                if (lower.equals("cookie") || lower.equals("host") || lower.equals("connection")
                        || lower.equals("content-length") || lower.equals("transfer-encoding")
                        || lower.equals("upgrade") || lower.equals("proxy-authorization")
                        || lower.equals("proxy-connection") || lower.equals("te")
                        || lower.equals("trailer")) continue;
                String v = h.optString(k);
                if (v == null || v.length() > 4096) continue;
                out.put(k, v);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static XhrOutcome executeSingleXhr(GmXhrSession.CallHandle handle, String method,
                                               String targetUrl, String body,
                                               Map<String, String> safeHeaders, int timeout,
                                               boolean aiTarget, String aiKey, boolean forceAuthOverride) {
        XhrOutcome out = new XhrOutcome();
        HttpURLConnection conn = null;
        try {
            if (handle.isCancelled()) return out;
            if (!NetGuard.isAllowedBridgeUrl(targetUrl)) {
                throw new IllegalArgumentException("blocked url (https public hosts only)");
            }
            String m = method == null ? "GET" : method.toUpperCase(Locale.ROOT);
            if (!("GET".equals(m) || "POST".equals(m) || "HEAD".equals(m))) {
                throw new IllegalArgumentException("method not allowed");
            }
            URL u = new URL(targetUrl);
            conn = (HttpURLConnection) u.openConnection();
            if (!handle.bindConnection(conn)) return out;
            // 不自动跟随重定向：避免跳到非 https/内网地址，也避免把 Authorization 带到别的主机
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(Math.min(Math.max(timeout, 3000), 15000));
            conn.setReadTimeout(Math.min(Math.max(timeout, 5000), 30000));
            conn.setRequestMethod(m);
            conn.setRequestProperty("User-Agent", DESKTOP_UA);

            for (Map.Entry<String, String> entry : safeHeaders.entrySet()) {
                String k = entry.getKey();
                String v = entry.getValue();
                String lower = k.toLowerCase(Locale.ROOT);
                if ("authorization".equals(lower)) {
                    if (forceAuthOverride) {
                        continue;
                    }
                    if (aiTarget && v.equals("Bearer " + Prefs.AI_KEY_PLACEHOLDER)) {
                        if (aiKey == null || aiKey.isEmpty()) continue;
                        v = "Bearer " + aiKey;
                    }
                }
                conn.setRequestProperty(k, v);
            }
            if (forceAuthOverride && aiKey != null && !aiKey.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + aiKey);
            }

            if (handle.isCancelled()) return out;
            if (body != null && !body.isEmpty() && !"GET".equals(m) && !"HEAD".equals(m)) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                if (bytes.length > 2 * 1024 * 1024) {
                    throw new IllegalArgumentException("request body too large");
                }
                conn.setDoOutput(true);
                OutputStream os = conn.getOutputStream();
                os.write(bytes);
                os.flush();
                os.close();
            }
            if (handle.isCancelled()) return out;
            out.code = conn.getResponseCode();
            InputStream is = out.code >= 200 && out.code < 400
                    ? conn.getInputStream() : conn.getErrorStream();
            out.text = readAll(is);
            out.gotResponse = true;
        } catch (Throwable t) {
            if (handle.isCancelled()) return out;
            out.errTag = t.getClass().getSimpleName();
            out.err = out.errTag + ": " + t.getMessage();
        } finally {
            handle.clearAbortAction();
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
        return out;
    }

    private class StudyBridge {
        private boolean ok(String token) {
            return NetGuard.tokenOk(bridgeToken, token);
        }

        @JavascriptInterface
        public void studyLogRaw(String token, String msg, String level) {
            if (ok(token)) StudyState.log(msg, level);
        }

        @JavascriptInterface
        public void studyDiagRaw(String token, String msg) {
            if (ok(token)) StudyState.log("页面诊断：" + msg, "diag");
        }

        @JavascriptInterface
        public void studyStatusRaw(String token, String status) {
            if (ok(token) && status != null) StudyState.status = status;
        }

        @JavascriptInterface
        public void studyProgressRaw(String token, int cur, int dur, boolean paused) {
            if (!ok(token)) return;
            StudyState.videoCur = Math.max(0, cur);
            StudyState.videoDur = Math.max(0, dur);
            StudyState.videoPaused = paused;
            if (dur > 0) {
                StudyState.videoPercent = (int) Math.max(0, Math.min(100,
                        Math.round(cur * 100.0 / dur)));
            } else {
                StudyState.videoPercent = -1;
            }
        }

        @JavascriptInterface
        public void chapterFinishedRaw(String token, String chapterId, String reason) {
            if (!ok(token)) return;
            final long ep = activeEpoch;
            final String cid = chapterId == null ? "" : chapterId.trim();
            final String rsn = reason == null ? "" : reason.trim();
            postToMain(new Runnable() {
                @Override
                public void run() {
                    handleChapterFinished(ep, cid, rsn);
                }
            });
        }

        @JavascriptInterface
        public void captchaDetectedRaw(String token, String detail) {
            if (!ok(token)) return;
            final long ep = activeEpoch;
            final String det = detail == null ? "" : detail.trim();
            postToMain(new Runnable() {
                @Override
                public void run() {
                    handleCaptchaDetected(ep, det);
                }
            });
        }

        @JavascriptInterface
        public void quizActivityRaw(String token) {
            if (!ok(token)) return;
            StudyState.lastQuizActivityAt = System.currentTimeMillis();
        }

        @JavascriptInterface
        public void quizCacheLookupRaw(final String token, final long reqEpoch, final String id, final String fp) {
            if (!ok(token) || reqEpoch <= 0L || reqEpoch != activeEpoch || !xhrSession.isCurrent(reqEpoch)) {
                return;
            }
            if (id == null || id.isEmpty()) return;
            final String safeFp = fp == null ? "" : fp.trim();
            if (safeFp.isEmpty()) {
                postQuizCacheDone(reqEpoch, id, "");
                return;
            }
            final ExecutorService exec = storageExecutor;
            if (exec == null || exec.isShutdown()) {
                postQuizCacheDone(reqEpoch, id, "");
                return;
            }
            try {
                exec.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed || reqEpoch != activeEpoch || !xhrSession.isCurrent(reqEpoch)) return;
                        String hitJson = "";
                        try {
                            QuizCacheStore.Entry hit = getQuizCacheStore().lookup(safeFp);
                            if (hit != null) {
                                hitJson = hit.toJson();
                            }
                        } catch (Throwable ignored) {}
                        postQuizCacheDone(reqEpoch, id, hitJson);
                    }
                });
            } catch (Throwable ignored) {
                postQuizCacheDone(reqEpoch, id, "");
            }
        }

        @JavascriptInterface
        public void quizCachePutRaw(final String token, final String entryJson) {
            if (!ok(token) || entryJson == null || entryJson.trim().isEmpty()) return;
            final ExecutorService exec = storageExecutor;
            if (exec == null || exec.isShutdown()) return;
            try {
                exec.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed) return;
                        try {
                            Map<String, Object> m = MiniJson.parseObject(entryJson);
                            QuizCacheStore.Entry entry = new QuizCacheStore.Entry();
                            entry.fp = MiniJson.asString(m, "fp", "");
                            entry.type = MiniJson.asString(m, "type", "");
                            entry.stem = MiniJson.asString(m, "stem", "");
                            entry.options = toStringList(MiniJson.asList(m, "options"));
                            entry.answer = toStringList(MiniJson.asList(m, "answer"));
                            entry.confidence = MiniJson.asDouble(m, "confidence", 0.0);
                            entry.updatedAt = MiniJson.asLong(m, "updatedAt", 0L);
                            entry.lastUsedAt = MiniJson.asLong(m, "lastUsedAt", 0L);
                            getQuizCacheStore().putNormalized(entry);
                        } catch (Throwable ignored) {}
                    }
                });
            } catch (Throwable ignored) {}
        }

        @JavascriptInterface
        public void recordReviewRaw(final String token, final String itemJson) {
            if (!ok(token) || itemJson == null || itemJson.trim().isEmpty()) return;
            final String fallbackCourse = StudyState.courseTitle == null ? "" : StudyState.courseTitle;
            final String fallbackChapter = StudyState.chapterTitle == null ? "" : StudyState.chapterTitle;
            final ExecutorService exec = storageExecutor;
            if (exec == null || exec.isShutdown()) return;
            try {
                exec.execute(new Runnable() {
                    @Override
                    public void run() {
                        if (destroyed) return;
                        try {
                            Map<String, Object> m = MiniJson.parseObject(itemJson);
                            ReviewQueueStore.ReviewItem item = new ReviewQueueStore.ReviewItem();
                            item.id = MiniJson.asString(m, "id", "");
                            item.fp = MiniJson.asString(m, "fp", "");
                            String ct = MiniJson.asString(m, "courseTitle", "").trim();
                            item.courseTitle = ct.isEmpty() ? fallbackCourse : ct;
                            String ch = MiniJson.asString(m, "chapterTitle", "").trim();
                            item.chapterTitle = ch.isEmpty() ? fallbackChapter : ch;
                            item.type = MiniJson.asString(m, "type", "");
                            item.stem = MiniJson.asString(m, "stem", "");
                            item.options = toStringList(MiniJson.asList(m, "options"));
                            item.aiAnswer = MiniJson.asString(m, "aiAnswer", "");
                            item.confidence = MiniJson.asDouble(m, "confidence", 0.0);
                            item.reason = MiniJson.asString(m, "reason", "");
                            item.createdAt = MiniJson.asLong(m, "createdAt", 0L);
                            getReviewQueueStore().addOrUpdate(item);
                        } catch (Throwable ignored) {}
                    }
                });
            } catch (Throwable ignored) {}
        }

        @JavascriptInterface
        public void gmXhrRaw(final String token, final long reqEpoch, final String id, final String method,
                             final String url, final String data, final String headersJson, final int timeout) {
            if (!ok(token) || reqEpoch <= 0L || reqEpoch != activeEpoch || !xhrSession.isCurrent(reqEpoch)) return;
            if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                postGmXhrDone(reqEpoch, id, false, 0, "", "paused_no_wifi");
                return;
            }
            final Context ctx = StudyWebService.this;
            xhrSession.submit(reqEpoch, id, new GmXhrSession.RequestRunner() {
                @Override
                public void run(GmXhrSession.CallHandle handle) {
                    if (handle.isCancelled() || !xhrSession.isCurrent(reqEpoch)) return;
                    if (GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                        postGmXhrDone(reqEpoch, id, false, 0, "", "paused_no_wifi");
                        return;
                    }
                    Map<String, String> safeHeaders = parseSafeHeaders(headersJson);
                    boolean aiTarget = false;
                    try { aiTarget = NetGuard.isSameAiOrigin(url, Prefs.apiBase(ctx)); } catch (Throwable ignored) {}
                    String primaryKey = aiTarget ? Prefs.apiKey(ctx) : null;
                    String attemptedBackupKey = null;
                    String attemptedVisionKey = null;

                    String reqUrl = url;
                    String reqData = data;
                    String reqKey = primaryKey;
                    boolean routedToVision = false;

                    if (aiTarget && AiRouter.hasVisionContent(data)) {
                        if (Prefs.hasValidVisionAi(ctx)) {
                            String vUrl = Prefs.apiVisionUrl(ctx);
                            String vModel = Prefs.apiVisionModel(ctx);
                            String vKey = Prefs.apiVisionKey(ctx);
                            if (!vUrl.isEmpty() && !vKey.isEmpty() && NetGuard.isAllowedBridgeUrl(vUrl)) {
                                reqUrl = vUrl;
                                reqData = AiRouter.rewriteRequestBody(data, vUrl, vModel);
                                reqKey = vKey;
                                attemptedVisionKey = vKey;
                                routedToVision = true;
                                StudyState.log("检测到图片题，已自动路由至视觉模型：" + vModel);
                            } else {
                                reqData = AiRouter.downgradeVisionToText(data);
                            }
                        } else {
                            reqData = AiRouter.downgradeVisionToText(data);
                        }
                    }

                    XhrOutcome outcome = executeSingleXhr(
                            handle, method, reqUrl, reqData, safeHeaders, timeout, aiTarget, reqKey, routedToVision);
                    if (handle.isCancelled() || !xhrSession.isCurrent(reqEpoch)) return;

                    if (aiTarget
                            && !GuardPolicy.shouldBlockNetwork(currentGuardDecision)
                            && AiRouter.shouldFallback(outcome.code, !outcome.gotResponse, Prefs.hasValidBackupAi(ctx))) {
                        String backupUrl = Prefs.apiBackupUrl(ctx);
                        String backupModel = Prefs.apiBackupModel(ctx);
                        String backupKey = Prefs.apiBackupKey(ctx);
                        if (!backupUrl.isEmpty() && !backupKey.isEmpty()
                                && NetGuard.isAllowedBridgeUrl(backupUrl)) {
                            attemptedBackupKey = backupKey;
                            String reason = outcome.gotResponse ? ("HTTP " + outcome.code) : outcome.errTag;
                            StudyState.log((routedToVision ? "视觉 AI 源" : "主 AI 源") + "异常(" + reason + ")，已自动切换备用源：" + backupModel);
                            String textData = routedToVision ? AiRouter.downgradeVisionToText(data) : data;
                            String backupBody = AiRouter.rewriteRequestBody(textData, backupUrl, backupModel);
                            if (!handle.isCancelled() && !GuardPolicy.shouldBlockNetwork(currentGuardDecision)) {
                                outcome = executeSingleXhr(
                                        handle, method, backupUrl, backupBody, safeHeaders,
                                        timeout, true, backupKey, true);
                            }
                        } else {
                            StudyState.log("备用 AI 源地址未通过安全校验或密钥为空，放弃切换");
                        }
                    }

                    if (handle.isCancelled() || !xhrSession.isCurrent(reqEpoch)) return;
                    String outText = outcome.text;
                    String outErr = outcome.err;
                    if (aiTarget && (!outcome.gotResponse || outcome.code < 200 || outcome.code >= 300)) {
                        outText = AiProbe.redactSecret(outText, primaryKey);
                        outErr = AiProbe.redactSecret(outErr, primaryKey);
                        if (attemptedVisionKey != null && !attemptedVisionKey.isEmpty()) {
                            outText = AiProbe.redactSecret(outText, attemptedVisionKey);
                            outErr = AiProbe.redactSecret(outErr, attemptedVisionKey);
                        }
                        if (attemptedBackupKey != null && !attemptedBackupKey.isEmpty()) {
                            outText = AiProbe.redactSecret(outText, attemptedBackupKey);
                            outErr = AiProbe.redactSecret(outErr, attemptedBackupKey);
                        }
                    }
                    postGmXhrDone(reqEpoch, id, outcome.gotResponse, outcome.code, outText, outErr);
                }
            }, null);
        }
    }

    private static String readAll(InputStream is) throws Exception {
        if (is == null) return "";
        BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[8192];
        int n;
        while ((n = br.read(buf)) > 0) {
            sb.append(buf, 0, n);
            if (sb.length() > 3200000) break;
        }
        br.close();
        return sb.toString();
    }
}
