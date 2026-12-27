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
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 后台刷课服务：用 1% 透明的悬浮 WebView 跑学习通网页 + 内嵌刷课脚本。
 * 只要进程活着、WebView 可见（1% 透明也算可见），页面 JS 定时器与视频播放就不会被后台节流。
 */
public class StudyWebService extends Service {
    public static final String CHANNEL_ID = "study_web_guard";
    public static final int NOTIFICATION_ID = 20361;
    public static final String ACTION_START = "com.whale.studyhelper.action.START_STUDY";
    public static final String ACTION_STOP = "com.whale.studyhelper.action.STOP_STUDY";
    public static final String EXTRA_URL = "url";
    public static final String EXTRA_COURSE = "course";
    public static final String EXTRA_CHAPTER = "chapter";
    public static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36";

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

    /** 统一轮换 JS 桥令牌与请求代际，并异步取消旧代际在途 XHR。 */
    private long rotateBridgeSession() {
        bridgeToken = NetGuard.newToken();
        long ep = xhrSession.advanceEpoch();
        activeEpoch = ep;
        return ep;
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
                    String cfg = Prefs.scriptConfigJson(app);
                    JSONObject o = new JSONObject(cfg);
                    JSONObject patch = new JSONObject();
                    patch.put("minAccuracy", o.optDouble("minAccuracy", 0.8));
                    patch.put("aiEnabled", o.optBoolean("aiEnabled", false));
                    patch.put("aiKey", o.optString("aiKey", ""));
                    patch.put("aiUrl", o.optString("aiUrl", ""));
                    patch.put("aiModel", o.optString("aiModel", ""));
                    patch.put("autoWork", o.optBoolean("autoWork", true));
                    patch.put("autoSubmit", o.optBoolean("autoSubmit", true));
                    patch.put("autoJump", o.optBoolean("autoJump", true));
                    patch.put("speed", o.optDouble("speed", 1.5));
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
        INSTANCE = this;
        mainHandler = new Handler(Looper.getMainLooper());
        startedAt = SystemClock.elapsedRealtime();
        createChannel();
        loadUserScript();
        deviceProfile = DeviceProfile.detect(this);
        StudyState.deviceLine = deviceProfile.family + "/" + deviceProfile.engineProfile
                + "/wv" + (deviceProfile.webviewMajor > 0 ? deviceProfile.webviewMajor : "?");
        StudyState.serviceRunning = true;
        ticker = new Runnable() {
            @Override
            public void run() {
                updateNotification(false);
                tickFishLog();
                if (mainHandler != null) mainHandler.postDelayed(this, 1000);
            }
        };
    }

    /** 播放中每秒累加看课时长，每 60 秒落盘一次（避免每秒写 SharedPreferences）。 */
    private void tickFishLog() {
        if (StudyState.serviceRunning && StudyState.videoDur > 0 && !StudyState.videoPaused) {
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
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stoppedByUser = true;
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
        if (intent != null && intent.hasExtra(EXTRA_URL)) {
            String url = intent.getStringExtra(EXTRA_URL);
            String course = intent.getStringExtra(EXTRA_COURSE);
            String chapter = intent.getStringExtra(EXTRA_CHAPTER);
            startStudyUrl(url, course, chapter);
        } else if (StudyState.currentUrl.isEmpty()) {
            String saved = Prefs.sp(this).getString(Prefs.K_STUDY_URL, "");
            if (!saved.isEmpty()) {
                startStudyUrl(saved, Prefs.sp(this).getString(Prefs.K_STUDY_COURSE, ""),
                        Prefs.sp(this).getString(Prefs.K_STUDY_CHAPTER, ""));
            }
        }
        mainHandler.removeCallbacks(ticker);
        mainHandler.post(ticker);
        return START_STICKY;
    }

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
                    // 页面开始导航立即作废旧页令牌并取消旧页在途 XHR（防切页加载期串台）
                    rotateBridgeSession();
                    if (url != null) StudyState.currentUrl = url;
                    if (isLoginUrl(url)) handleNeedLogin();
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    super.onPageFinished(view, url);
                    try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                    if (url == null) return;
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
                        StudyState.lastError = "页面加载失败：" + error.getDescription();
                        StudyState.log(StudyState.lastError);
                    }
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

    private boolean isLoginUrl(String url) {
        if (url == null) return false;
        return url.contains("passport2.chaoxing.com") || url.contains("passport.chaoxing.com")
                || url.contains("sso.chaoxing.com") || url.contains("/login?fid=");
    }

    private void handleNeedLogin() {
        if (needLoginHandled) return;
        needLoginHandled = true;
        StudyState.needLogin = true;
        StudyState.lastError = "学习通登录已失效，请回 App 重新扫码登录";
        StudyState.status = "登录已失效";
        StudyState.log(StudyState.lastError);
        updateNotification(true);
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                stopSelf();
            }
        }, 1200);
    }

    private void injectStudy(WebView view, String url) {
        if (userScript == null || userScript.isEmpty()) loadUserScript();
        if (userScript.isEmpty()) return;
        StudyState.scriptInjectedAt = System.currentTimeMillis();
        StudyState.currentUrl = url;
        String cfgLiteral = "{}";
        try { cfgLiteral = JSONObject.quote(Prefs.scriptConfigJson(this)); } catch (Throwable ignored) {}
        final long ep = rotateBridgeSession();
        if (ep <= 0L) return;
        final long cfgVer = configVersion.get();
        String prelude = "(function(){var __wt='" + bridgeToken + "';var __ep=" + ep + ";"
                + "try{localStorage.setItem('cxMigV105','1');"
                + "localStorage.setItem('cxConfig'," + cfgLiteral + ");}catch(e){}"
                + "window.__cxConfigVersion=" + cfgVer + ";"
                + "window.__cxRules=" + (deviceProfile == null ? "{}" : deviceProfile.rulesJson) + ";"
                + "window.__cxBridge={status:function(s){try{AndroidBridge.studyStatusRaw(__wt,String(s));}catch(e){}},"
                + "log:function(m,l){try{AndroidBridge.studyLogRaw(__wt,String(m),String(l));}catch(e){}},"
                + "progress:function(c,d,p){try{AndroidBridge.studyProgressRaw(__wt,c|0,d|0,!!p);}catch(e){}}};"
                // 二次注入覆盖 __gmPending 前，先对旧代际残留请求回调错误，避免旧协程 Promise 永不 settle 锁死状态
                + "try{var __oldP=window.__gmPending;if(__oldP&&typeof __oldP==='object'){"
                + "Object.keys(__oldP).forEach(function(k){var o=__oldP[k];delete __oldP[k];"
                + "try{if(o&&o.onerror)o.onerror({error:'epoch_replaced'});}catch(_){}});}}catch(_){}"
                + "var seq=0;window.__gmEpoch=__ep;window.__gmPending={};"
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
        if (!url.equals(lastDiagUrl)) {
            lastDiagUrl = url;
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (webView == null) return;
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
        if (url == null || url.isEmpty()) return;
        if (!NetGuard.isTrustedWebUrl(url)) {
            StudyState.lastError = "章节链接不在可信学习通域名内，已拒绝打开";
            StudyState.log(StudyState.lastError);
            return;
        }
        needLoginHandled = false;
        StudyState.needLogin = false;
        StudyState.lastError = "";
        StudyState.courseTitle = course == null ? "" : course;
        StudyState.chapterTitle = chapter == null ? "" : chapter;
        StudyState.status = "正在打开章节页面…";
        StudyState.videoCur = 0;
        StudyState.videoDur = 0;
        StudyState.videoPercent = -1;
        StudyState.videoPaused = true;
        StudyState.currentUrl = url;
        StudyState.scriptInjectedAt = 0;
        Prefs.sp(this).edit()
                .putString(Prefs.K_STUDY_URL, url)
                .putString(Prefs.K_STUDY_COURSE, StudyState.courseTitle)
                .putString(Prefs.K_STUDY_CHAPTER, StudyState.chapterTitle)
                .apply();
        if (webView != null) {
            rotateBridgeSession();
            webView.stopLoading();
            webView.loadUrl(url);
        }
        StudyState.log("开始后台学习：" + StudyState.courseTitle
                + (StudyState.chapterTitle.isEmpty() ? "" : " · " + StudyState.chapterTitle));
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
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, StudyWebService.class);
        stop.setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 2, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = StudyState.needLogin ? "学习通登录已失效" : "小鲸鱼后台刷课中";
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
        if (blocked) {
            StudyState.serviceRunning = false;
            INSTANCE = null;
            super.onDestroy();
            return;
        }
        StudyState.serviceRunning = false;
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
                    .remove(Prefs.K_STUDY_COURSE).remove(Prefs.K_STUDY_CHAPTER).apply();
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
        public void gmXhrRaw(final String token, final long reqEpoch, final String id, final String method,
                             final String url, final String data, final String headersJson, final int timeout) {
            if (!ok(token) || reqEpoch <= 0L || reqEpoch != activeEpoch || !xhrSession.isCurrent(reqEpoch)) return;
            final Context ctx = StudyWebService.this;
            xhrSession.submit(reqEpoch, id, new GmXhrSession.RequestRunner() {
                @Override
                public void run(GmXhrSession.CallHandle handle) {
                    HttpURLConnection conn = null;
                    int code = 0;
                    String text = "";
                    String err = "";
                    boolean gotResponse = false;
                    try {
                        if (handle.isCancelled()) return;
                        if (!NetGuard.isAllowedBridgeUrl(url)) {
                            throw new IllegalArgumentException("blocked url (https public hosts only)");
                        }
                        String m = method == null ? "GET" : method.toUpperCase(java.util.Locale.ROOT);
                        if (!("GET".equals(m) || "POST".equals(m) || "HEAD".equals(m))) {
                            throw new IllegalArgumentException("method not allowed");
                        }
                        URL u = new URL(url);
                        conn = (HttpURLConnection) u.openConnection();
                        if (!handle.bindConnection(conn)) return;
                        // 不自动跟随重定向：避免跳到非 https/内网地址，也避免把 Authorization 带到别的主机
                        conn.setInstanceFollowRedirects(false);
                        conn.setConnectTimeout(Math.min(Math.max(timeout, 3000), 15000));
                        conn.setReadTimeout(Math.min(Math.max(timeout, 5000), 30000));
                        conn.setRequestMethod(m);
                        conn.setRequestProperty("User-Agent", DESKTOP_UA);
                        // 只有请求目标是用户配置的 AI 接口地址时，才把占位符换成本机解密出的真实 Key
                        boolean aiTarget = false;
                        try { aiTarget = NetGuard.isSameAiOrigin(url, Prefs.apiBase(ctx)); } catch (Throwable ignored) {}
                        String realKey = null;
                        try {
                            JSONObject h = new JSONObject(headersJson == null || headersJson.isEmpty() ? "{}" : headersJson);
                            Iterator<String> it = h.keys();
                            int count = 0;
                            while (it.hasNext()) {
                                String k = it.next();
                                if (++count > 24) break;
                                if (k == null || !k.matches("[A-Za-z0-9-]{1,40}")) continue;
                                String lower = k.toLowerCase(java.util.Locale.ROOT);
                                if (lower.equals("cookie") || lower.equals("host") || lower.equals("connection")
                                        || lower.equals("content-length") || lower.equals("transfer-encoding")
                                        || lower.equals("upgrade") || lower.equals("proxy-authorization")
                                        || lower.equals("proxy-connection") || lower.equals("te")
                                        || lower.equals("trailer")) continue;
                                String v = h.optString(k);
                                if (v == null || v.length() > 4096) continue;
                                if ("authorization".equals(lower) && aiTarget
                                        && v.equals("Bearer " + Prefs.AI_KEY_PLACEHOLDER)) {
                                    if (realKey == null) realKey = Prefs.apiKey(ctx);
                                    if (realKey == null || realKey.isEmpty()) continue;
                                    v = "Bearer " + realKey;
                                }
                                conn.setRequestProperty(k, v);
                            }
                        } catch (Throwable ignored) {}
                        if (handle.isCancelled()) return;
                        if (data != null && !data.isEmpty() && !"GET".equals(m) && !"HEAD".equals(m)) {
                            byte[] bytes = data.getBytes(StandardCharsets.UTF_8);
                            if (bytes.length > 2 * 1024 * 1024) throw new IllegalArgumentException("request body too large");
                            conn.setDoOutput(true);
                            OutputStream os = conn.getOutputStream();
                            os.write(bytes);
                            os.flush();
                            os.close();
                        }
                        if (handle.isCancelled()) return;
                        code = conn.getResponseCode();
                        InputStream is = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
                        text = readAll(is);
                        gotResponse = true;
                    } catch (Throwable t) {
                        if (handle.isCancelled()) return;
                        err = t.getClass().getSimpleName() + ": " + t.getMessage();
                    } finally {
                        handle.clearAbortAction();
                        if (conn != null) {
                            try { conn.disconnect(); } catch (Throwable ignored) {}
                        }
                    }
                    if (handle.isCancelled() || !xhrSession.isCurrent(reqEpoch)) return;
                    final boolean ok = gotResponse;
                    final int fcode = code;
                    final String ftext = text.length() > 3000000 ? text.substring(0, 3000000) : text;
                    final String ferr = err;
                    final Handler mh = mainHandler;
                    if (mh == null) return;
                    mh.post(new Runnable() {
                        @Override
                        public void run() {
                            if (webView == null || !xhrSession.isCurrent(reqEpoch)) return;
                            try {
                                String js = "window.__gmXhrDone(" + reqEpoch + "," + JSONObject.quote(id)
                                        + "," + ok + "," + fcode
                                        + "," + JSONObject.quote(ftext == null ? "" : ftext)
                                        + "," + JSONObject.quote(ferr == null ? "" : ferr) + ");";
                                webView.evaluateJavascript(js, null);
                            } catch (Throwable ignored) {}
                        }
                    });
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
