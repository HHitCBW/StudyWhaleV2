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
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 精简宿主 Activity：
 * - 负责应用生命周期、完整性校验、免责声明与现代 WebUI 外壳（ModernUiShell）承载；
 * - 维护独立扫码登录浮层（loginWebView）与学习通会话/课程/章节/enc 调度；
 * - 状态序列化与前端动作分发委托给 ModernUiBridge，领域模型与 URL 构造委托给 ChaoxingModels。
 */
public class MainActivity extends Activity implements ModernUiBridge.Host {
    private static final String LOGIN_URL =
            "https://passport2.chaoxing.com/login?fid=&refer=https%3A%2F%2Fi.chaoxing.com";
    private static final String COURSE_BASE_URL =
            "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/interaction?moocDomain=https://mooc1-1.chaoxing.com/mooc-ans";
    private static final String ISSUES_URL = "https://github.com/HHitCBW/StudyWhaleV2/issues";

    private int BG, SURFACE, STROKE, NAVY, INK, BLUE, ON_PRIMARY;
    private int SOFT_BG, SOFT_STROKE, SOFT_TEXT, INPUT_BG, INPUT_STROKE, RIPPLE;
    private boolean darkMode;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable uiTick;
    private DeviceProfile deviceProfile;
    private Dialog disclaimerDialog;
    private boolean blocked = false;

    private ModernUiShell modernShell;
    private LinearLayout loginOverlay;
    private WebView loginWebView;
    private String loginBridgeToken = "";

    private final List<ChaoxingModels.Course> courses = new ArrayList<ChaoxingModels.Course>();
    private ChaoxingModels.Course selectedCourse = null;
    private List<ChaoxingModels.Chapter> chapters = new ArrayList<ChaoxingModels.Chapter>();
    private ChaoxingModels.Chapter startChapter = null;
    private ChaoxingModels.Course pendingChapterCourse = null;

    private boolean loggedIn = false;
    private boolean fetchingCourses = false;
    private boolean startGateEnabled = false;
    private boolean awaitingEntryForEnc = false;
    private boolean autoStartAfterEnc = false;

    private String chapterRequestCourseKey = "";
    private String chapterEntryHref = "";
    private String chapterEnc = "";
    private String chapterEncFor = "";
    private String encReqToken = "";
    private String entryEncCourseKey = "";
    private String chapterSummaryText = "";
    private String chapterHintText = "选择课程后，这里会显示章节数与起始章节。";
    private int encSeq = 0;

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

        try {
            FishLog fl = Prefs.fishLog(this);
            fl.markOpened(System.currentTimeMillis());
            Prefs.saveFishLog(this, fl);
        } catch (Throwable ignored) {}

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1001);
        }
        startLoginFlow();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (blocked) return;
        maybeShowDisclaimer();
        refreshUi();
        ui.removeCallbacks(uiTick);
        ui.post(uiTick);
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
        if (blocked) { super.onDestroy(); return; }
        ui.removeCallbacksAndMessages(null);
        if (modernShell != null) modernShell.destroy();
        if (loginWebView != null) {
            try {
                loginWebView.stopLoading();
                loginWebView.destroy();
            } catch (Throwable ignored) {}
        }
        super.onDestroy();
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

    private void openLoginOverlay() {
        if (loginOverlay == null || loginWebView == null) return;
        loginOverlay.setBackgroundColor(BG);
        loginOverlay.setVisibility(View.VISIBLE);
        if (!loggedIn) loadLoginPage();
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
        syncModernShell();
    }

    private void syncModernShell() {
        if (modernShell == null) return;
        modernShell.sync(ModernUiBridge.buildStateJson(this, darkMode, this));
    }

    // ---------------------------------------------------------------- ModernUiBridge.Host

    @Override public boolean isLoggedIn() { return loggedIn; }
    @Override public List<ChaoxingModels.Course> getCourses() { return courses; }
    @Override public ChaoxingModels.Course getSelectedCourse() { return selectedCourse; }
    @Override public String getChapterSummary() { return chapterSummaryText; }
    @Override public String getChapterHint() { return chapterHintText; }
    @Override public String getVersionName() { return versionName(); }

    @Override
    public void onOpenLogin() {
        if (loggedIn) {
            toast("已登录学习通，如需换号请在设置里退出登录");
        } else {
            openLoginOverlay();
        }
    }

    @Override
    public void onFetchCourses() {
        if (!loggedIn) {
            openLoginOverlay();
            return;
        }
        ensureCourseOriginAndFetch();
        toast("正在同步最新课程…");
    }

    @Override
    public void onSelectCourse(int idx) {
        if (idx < 0 || idx >= courses.size()) return;
        selectedCourse = courses.get(idx);
        chapters = new ArrayList<ChaoxingModels.Chapter>();
        startChapter = null;
        startGateEnabled = false;
        fetchChapters(selectedCourse);
        toast("已选：" + selectedCourse.title);
    }

    @Override
    public void onToggleStudy() {
        if (StudyState.serviceRunning) {
            stopStudy();
        } else if (startGateEnabled && selectedCourse != null && startChapter != null) {
            startStudy();
        } else if (!loggedIn) {
            toast("请先扫码登录学习通");
            openLoginOverlay();
        } else {
            toast("请先在下方选择一门课程并等待章节读取完成");
        }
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
                if (awaitingEntryForEnc && selectedCourse != null && selectedCourse.key().equals(entryEncCourseKey)) {
                    awaitingEntryForEnc = false;
                    extractEncFromPage(url);
                    return;
                }
                if (url.contains("/mooc2-ans/visit/interaction")) {
                    if (pendingChapterCourse != null) {
                        ChaoxingModels.Course c = pendingChapterCourse;
                        pendingChapterCourse = null;
                        runFetchChapters(c);
                    } else if (!fetchingCourses) {
                        runFetchCourses();
                    }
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

        @JavascriptInterface public void onChaptersRaw(String token, final String json) {
            verifyThen(token, new Runnable() { @Override public void run() { handleChapters(json); } });
        }

        @JavascriptInterface public void onEncResultRaw(String token, final String json) {
            verifyThen(token, new Runnable() { @Override public void run() { handleEncResult(json); } });
        }
    }

    private String wrapLoginBridgeJs(String body) {
        return "(function(){var __t=" + JSONObject.quote(loginBridgeToken)
                + ";var __wb=function(k,j){try{if(k==='onCourses')AndroidBridge.onCoursesRaw(__t,j);"
                + "else if(k==='onChapters')AndroidBridge.onChaptersRaw(__t,j);}catch(e){}};"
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
            pendingChapterCourse = null;
            loadCourseBase();
        } else {
            runFetchCourses();
        }
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("退出并重新登录？")
                .setMessage("会停止后台刷课，并清除本机保存的学习通登录态。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出登录", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface dialog, int which) { resetLogin(); }
                })
                .show();
    }

    private void resetLogin() {
        try { startService(new Intent(this, StudyWebService.class).setAction(StudyWebService.ACTION_STOP)); } catch (Throwable ignored) {}
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable ignored) {}
        loggedIn = false;
        fetchingCourses = false;
        pendingChapterCourse = null;
        selectedCourse = null;
        courses.clear();
        chapters.clear();
        startChapter = null;
        chapterSummaryText = "";
        chapterHintText = "已退出登录，请重新扫码。";
        awaitingEntryForEnc = false;
        chapterEntryHref = "";
        chapterEnc = "";
        chapterEncFor = "";
        encReqToken = "";
        autoStartAfterEnc = false;
        startGateEnabled = false;
        StudyState.needLogin = false;
        StudyState.courseTitle = "";
        StudyState.chapterTitle = "";
        loadLoginPage();
    }

    // ---------------------------------------------------------------- 课程 / 章节 / enc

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
        chapters.clear();
        startChapter = null;
        chapterSummaryText = "";
        chapterHintText = courses.isEmpty() ? "未读到课程，可退出重新登录后重试" : "共 " + courses.size() + " 门课程，点选要刷的那一门。";
        startGateEnabled = false;
        StudyState.log("读取到 " + courses.size() + " 门课程");
        syncModernShell();
    }

    private void fetchChapters(ChaoxingModels.Course c) {
        if (c == null) return;
        String u = loginWebView.getUrl();
        if (u == null || !u.contains("mooc2-ans.chaoxing.com")) {
            pendingChapterCourse = c;
            chapterHintText = "正在重新连接学习通，马上读取章节…";
            loadCourseBase();
            return;
        }
        runFetchChapters(c);
    }

    private void runFetchChapters(ChaoxingModels.Course c) {
        chapterRequestCourseKey = c.key();
        chapterEntryHref = "";
        chapterEnc = "";
        chapterEncFor = "";
        encReqToken = "";
        autoStartAfterEnc = false;
        chapterSummaryText = "";
        awaitingEntryForEnc = false;
        chapters = new ArrayList<ChaoxingModels.Chapter>();
        startChapter = null;
        startGateEnabled = false;
        chapterHintText = "正在读取《" + c.title + "》的章节…";
        syncModernShell();

        String js = readAsset("fetch_chapters.js").replace("AndroidBridge.onChapters(", "__wb('onChapters',");
        js = js.replace("__COURSEID__", ChaoxingModels.jsEscape(c.courseId))
                .replace("__CLAZZID__", ChaoxingModels.jsEscape(c.clazzId))
                .replace("__CPI__", ChaoxingModels.jsEscape(c.cpi));
        loginWebView.evaluateJavascript(wrapLoginBridgeJs(js), null);

        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (selectedCourse != null && startChapter == null && chapters.isEmpty()
                        && chapterHintText.contains("正在读取")) {
                    chapterHintText = "读取章节超时，请重新点选课程重试";
                    syncModernShell();
                }
            }
        }, 25000);
    }

    private void handleChapters(String json) {
        if (selectedCourse == null || !selectedCourse.key().equals(chapterRequestCourseKey)) return;
        ChaoxingModels.ChapterParseResult res = ChaoxingModels.parseChapters(json);
        if (!res.error.isEmpty()) {
            chapterHintText = "读取章节失败：" + res.error;
            syncModernShell();
            return;
        }
        chapterEntryHref = res.entryHref;
        chapterEnc = res.enc;
        chapterEncFor = "";
        chapters = res.chapters;
        startChapter = res.startChapter;
        chapterSummaryText = "";

        if (chapters.isEmpty()) {
            chapterHintText = "没有读到章节：可能登录已失效或页面结构有变化。";
            startGateEnabled = false;
        } else if (startChapter != null) {
            chapterSummaryText = "共 " + chapters.size() + " 节 · 已完成 " + res.finishedCount
                    + " 节 · 将从《" + (startChapter.title.isEmpty() ? startChapter.id : startChapter.title) + "》开始";
            chapterHintText = chapterSummaryText;
            StudyState.log("读取章节完成：共 " + chapters.size() + " 节，已完成 " + res.finishedCount + " 节");
            boolean hasEnc = !chapterEnc.isEmpty() || CardsEnc.hasEnc(chapterEntryHref) || CardsEnc.hasEnc(startChapter.href);
            if (hasEnc) {
                startGateEnabled = true;
                StudyState.log("章节入口 enc：已获取");
            } else {
                startGateEnabled = false;
                chapterHintText = chapterSummaryText + " · 正在获取学习凭据 enc…";
                StudyState.log("章节入口 enc：未获取，改从 knowledge/cards 补取（章节 " + startChapter.id + "）");
                fetchEncFromCards(selectedCourse, startChapter.id, false);
            }
        } else if (res.finishedCount >= chapters.size()) {
            chapterHintText = "共 " + chapters.size() + " 节，全部已完成 ✓";
            startGateEnabled = false;
        } else {
            chapterHintText = "共 " + chapters.size() + " 节，已完成 " + res.finishedCount + " 节，其余章节处于锁定状态";
            startGateEnabled = false;
        }
        syncModernShell();
    }

    private void fetchEncFromCards(final ChaoxingModels.Course c, final String chapterId, final boolean autoStart) {
        if (c == null || chapterId == null || chapterId.isEmpty()) return;
        final String token = c.key() + "|" + chapterId + "|" + (++encSeq);
        encReqToken = token;
        if (autoStart) autoStartAfterEnc = true;
        String cookie = "";
        try {
            CookieManager.getInstance().flush();
            String got = CookieManager.getInstance().getCookie(CardsEnc.CARDS_ENDPOINT);
            if (got != null) cookie = got;
        } catch (Throwable ignored) {}
        final String cookieHeader = cookie;
        StudyState.log("正在获取章节 enc：GET knowledge/cards（chapterId=" + chapterId + "）");
        new Thread(new Runnable() {
            @Override public void run() {
                final CardsEnc.FetchResult r = CardsEnc.fetch(c.courseId, c.clazzId, chapterId, c.cpi,
                        cookieHeader, StudyWebService.DESKTOP_UA);
                final String enc = r.ok ? CardsEnc.extractEnc(r.body) : "";
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (!token.equals(encReqToken) || selectedCourse == null
                                || !selectedCourse.key().equals(c.key())
                                || startChapter == null || !chapterId.equals(startChapter.id)) return;
                        if (!enc.isEmpty()) {
                            chapterEnc = enc;
                            chapterEncFor = chapterId;
                            StudyState.log("章节 enc：已获取（knowledge/cards，HTTP " + r.status + "）");
                            if (autoStartAfterEnc) {
                                autoStartAfterEnc = false;
                                startStudy();
                            } else {
                                startGateEnabled = true;
                                chapterHintText = chapterSummaryText;
                                syncModernShell();
                            }
                            return;
                        }
                        StudyState.log("knowledge/cards 未取到 enc：" + r.describeFailure());
                        boolean wasAutoStart = autoStartAfterEnc;
                        autoStartAfterEnc = false;
                        if (!wasAutoStart && selectedCourse.entryHref != null && !selectedCourse.entryHref.isEmpty()
                                && NetGuard.isTrustedWebUrl(selectedCourse.entryHref)) {
                            awaitingEntryForEnc = true;
                            entryEncCourseKey = selectedCourse.key();
                            startGateEnabled = false;
                            chapterHintText = chapterSummaryText + " · 正在从课程入口页获取学习凭据…";
                            loginWebView.loadUrl(selectedCourse.entryHref);
                        } else {
                            startGateEnabled = true;
                            chapterHintText = chapterSummaryText + (wasAutoStart
                                    ? " · 获取 enc 失败，点开始重试"
                                    : " · 暂未取到 enc，点开始会重试");
                        }
                        syncModernShell();
                    }
                });
            }
        }, "whale-enc").start();
    }

    private void extractEncFromPage(final String pageUrl) {
        final String key = selectedCourse == null ? "" : selectedCourse.key();
        if (pageUrl != null && pageUrl.contains("enc=")) {
            try {
                JSONObject o = new JSONObject();
                o.put("url", pageUrl);
                o.put("entry", pageUrl);
                String enc = Uri.parse(pageUrl).getQueryParameter("enc");
                o.put("enc", enc == null ? "" : enc);
                o.put("links", 1);
                handleEncResult(o.toString());
                return;
            } catch (Throwable ignored) {}
        }
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (selectedCourse == null || !selectedCourse.key().equals(key) || loginWebView == null) return;
                String js = "(function(){try{var hrefs=[];document.querySelectorAll('a[href]').forEach(function(a){"
                        + "var h=a.getAttribute('href')||'';if(!/^javascript:/i.test(h)&&/studentstudy|knowledge\\/cards/i.test(h)){"
                        + "try{hrefs.push(new URL(h,location.href).href)}catch(e){}}});"
                        + "var entry='';for(var i=0;i<hrefs.length;i++){if(!entry)entry=hrefs[i];if(/[?&]enc=/.test(hrefs[i])){entry=hrefs[i];break;}}"
                        + "var enc='';var m=/[?&]enc=([^&\"'\\s<>]+)/.exec(location.href);"
                        + "if(!m){var html=document.documentElement?document.documentElement.innerHTML:'';html=String(html).replace(/&amp;/g,'&');"
                        + "m=/[?&]enc=([^&\"'\\s<>]+)/.exec(html);}"
                        + "if(m){try{enc=decodeURIComponent(m[1]);}catch(e){enc=m[1];}}"
                        + "AndroidBridge.onEncResultRaw(" + JSONObject.quote(loginBridgeToken)
                        + ",JSON.stringify({url:location.href,title:document.title,entry:entry,enc:enc,links:hrefs.length}));"
                        + "}catch(e){AndroidBridge.onEncResultRaw(" + JSONObject.quote(loginBridgeToken)
                        + ",JSON.stringify({error:String(e),url:location.href}));}})();";
                loginWebView.evaluateJavascript(js, null);
            }
        }, 2800);
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if (awaitingEntryForEnc && selectedCourse != null && selectedCourse.key().equals(key)) {
                    awaitingEntryForEnc = false;
                    StudyState.log("课程入口页提取 enc 超时");
                    if (startChapter != null) startGateEnabled = true;
                    chapterHintText = chapterSummaryText + " · 未获取到 enc";
                    syncModernShell();
                }
            }
        }, 12000);
    }

    private void handleEncResult(String json) {
        try {
            JSONObject o = new JSONObject(json);
            if (selectedCourse == null || !selectedCourse.key().equals(entryEncCourseKey)) return;
            if (!o.has("error")) {
                String enc = o.optString("enc", "").trim();
                String entry = o.optString("entry", "").trim();
                if (!enc.isEmpty()) { chapterEnc = enc; chapterEncFor = ""; }
                if (!entry.isEmpty() && entry.contains("enc=")) {
                    chapterEntryHref = entry;
                    if (chapterEnc.isEmpty()) {
                        String e2 = Uri.parse(entry).getQueryParameter("enc");
                        if (e2 != null) { chapterEnc = e2; chapterEncFor = ""; }
                    }
                } else if (!entry.isEmpty() && chapterEntryHref.isEmpty()) {
                    chapterEntryHref = entry;
                }
                boolean ok = !chapterEnc.isEmpty() || CardsEnc.hasEnc(chapterEntryHref);
                StudyState.log("课程入口页提取 enc：" + (ok ? "已获取" : "未获取"));
                if (startChapter != null) {
                    startGateEnabled = true;
                    chapterHintText = chapterSummaryText + (ok ? "" : " · 未获取到 enc");
                }
                syncModernShell();
            }
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- 后台刷课启停 / 权限 / 反馈

    private void startStudy() {
        if (selectedCourse == null || startChapter == null) {
            toast("请先选择课程并等待章节就绪");
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("后台刷课需要「悬浮窗权限」，请先开启");
            openOverlaySettings();
            return;
        }
        if (!hasSessionCookie()) {
            toast("学习通登录已失效，请重新扫码");
            openLoginOverlay();
            return;
        }
        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
        String chapterTitle = startChapter.title.isEmpty() ? startChapter.id : startChapter.title;
        String url = ChaoxingModels.buildStudyUrl(selectedCourse, startChapter, chapterEnc, chapterEncFor, chapterEntryHref);
        if (!CardsEnc.hasEnc(url)) {
            startGateEnabled = false;
            chapterHintText = chapterSummaryText + " · 正在获取学习凭据 enc…";
            StudyState.log("学习入口缺少 enc，先向 knowledge/cards 补取再启动…");
            fetchEncFromCards(selectedCourse, startChapter.id, true);
            syncModernShell();
            return;
        }
        Intent i = new Intent(this, StudyWebService.class);
        i.setAction(StudyWebService.ACTION_START);
        i.putExtra(StudyWebService.EXTRA_URL, url);
        i.putExtra(StudyWebService.EXTRA_COURSE, selectedCourse.title);
        i.putExtra(StudyWebService.EXTRA_CHAPTER, chapterTitle);
        StudyWebService.applyLive(this);
        startForegroundService(i);
        StudyState.needLogin = false;
        StudyState.lastError = "";
        StudyState.log("已提交后台刷课：" + selectedCourse.title + " · " + chapterTitle);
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
