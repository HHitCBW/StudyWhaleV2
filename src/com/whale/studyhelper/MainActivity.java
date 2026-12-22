package com.whale.studyhelper;

import android.annotation.SuppressLint;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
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
import android.text.InputType;
import android.text.InputFilter;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.KeyEvent;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    // 主题色在 applyTheme() 里按浅色/深色初始化；对比度均按 WCAG AA（4.5:1）校过
    private int BG, SURFACE, STROKE, NAVY, INK, MUTED, HINT, BLUE, ON_PRIMARY;
    private int SOFT_BG, SOFT_STROKE, SOFT_TEXT, INPUT_BG, INPUT_STROKE, LOG_TEXT, RIPPLE;
    private boolean darkMode;
    private Themes.Theme currentTheme;
    private Gradients.Gradient currentGradient;

    private static final String LOGIN_URL = "https://passport2.chaoxing.com/login?fid=&refer=https%3A%2F%2Fi.chaoxing.com";
    private static final String COURSE_BASE_URL = "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/interaction?moocDomain=https://mooc1-1.chaoxing.com/mooc-ans";
    /** 统一在 GitHub Issues 反馈 */
    private static final String ISSUES_URL = "https://github.com/HHitCBW/StudyWhaleV2/issues";
    /** 本次更新公告（约 30 字），主界面公告条与「关于我们」共用同一份文案 */
    private static final String UPDATE_NOTE = "v2.12.3：全现代离线 WebUI、8 套大厂与经典皮肤、摸鱼日历与近 7 天仪表盘。";

    private static final class Course {
        String title = "";
        String teacher = "";
        String courseId = "";
        String clazzId = "";
        String cpi = "";
        String entryHref = "";

        String key() { return courseId + "|" + clazzId; }
    }

    private static final class Chapter {
        String id = "";
        String title = "";
        String href = "";
        boolean finished = false;
        boolean unlock = false;
    }

    private TextView tvStatus, tvLoginStatus, tvCourseHint, tvChapterHint;
    private TextView tvDevice;
    private TextView tvLoginHint;
    private ProgressBar pbVideo, pbCourses, pbChapters;
    private RadioGroup courseGroup;
    private Button btnStart, btnFetchCourses;
    private WebView loginWebView;

    private final List<Course> courses = new ArrayList<Course>();
    private Course selectedCourse = null;
    private List<Chapter> chapters = new ArrayList<Chapter>();
    private Chapter startChapter = null;
    private Course pendingChapterCourse = null;
    private boolean loggedIn = false;
    private boolean fetchingCourses = false;
    private boolean loggedInEventNeeded = false;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Runnable uiTick;
    private String chapterRequestCourseKey = "";
    private String chapterEntryHref = "";
    private String chapterEnc = "";
    /** chapterEnc 是从 knowledge/cards 为哪个章节取到的；为空表示来源是页面 HTML 的通用值 */
    private String chapterEncFor = "";
    /** 正在进行的 enc 请求标识；切课/重读章节后旧回调自动作废 */
    private String encReqToken = "";
    /** true = 取到 enc 后直接启动后台刷课（用户在缺 enc 时点了开始） */
    private boolean autoStartAfterEnc = false;
    private int encSeq = 0;
    private String chapterSummaryText = "";
    private DeviceProfile deviceProfile;
    private Dialog disclaimerDialog;
    private Dialog feedbackDialog;
    private boolean awaitingEntryForEnc = false;
    /** 完整性校验失败后置位：所有生命周期回调直接短路，不再初始化任何界面/WebView。 */
    private boolean blocked = false;
    /** LoginBridge 一次性令牌（configureLoginWebView 时生成）。 */
    private String loginBridgeToken = "";
    private String entryEncCourseKey = "";

    // ---- 侧栏（渐入渐出的图标轨 + 多页面）----
    private static final int PAGE_HOME = 0, PAGE_FISH = 1, PAGE_DASH = 2;
    private int currentPage = PAGE_HOME;
    private FrameLayout pageContainer;
    private View homePageView;
    private View fishPageView, dashPageView;
    private final java.util.List<RailIconView> railItems = new java.util.ArrayList<RailIconView>();
    private Dialog drawerDialog;
    private View drawerPanel;
    private FishLog fishLogCache;
    private int fishCalYear, fishCalMonth; // month 0-based
    private LinearLayout fishCalGrid;
    private TextView fishCalTitle, fishTotalText, fishOpenText;
    private LinearLayout fishWeekChart;
    private ModernUiShell modernShell;
    private LinearLayout loginOverlay;
    private FrameLayout loginOverlaySlot;
    private ViewGroup loginOriginalParent;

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
            @Override
            public void run() {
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
        buildUi();
        // 记录今天打开过（摸鱼日历）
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

    // ---------------------------------------------------------------- 启动免责声明弹窗

    private int currentVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) return (int) pi.getLongVersionCode();
            return pi.versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    private void maybeShowDisclaimer() {
        if (disclaimerDialog != null && disclaimerDialog.isShowing()) return;
        final int version = currentVersionCode();
        if (version != 0) {
            int ack = Prefs.sp(this).getInt(Prefs.K_DISCLAIMER_VERSION, -1);
            if (ack == version) return;
        }
        showDisclaimer(version);
    }

    private void showDisclaimer(final int version) {
        // 不用系统默认 AlertDialog：自绘一个和主界面同一套卡片/按钮 token 的模态弹窗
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
        ack.setPadding(0, 0, 0, 0);
        ackRow.addView(ack, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams ackLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ackLp.bottomMargin = dp(16);
        card.addView(ackRow, ackLp);

        final Button ok = button("我知道了（5s）", true);
        setEnabledVisual(ok, false);
        card.addView(ok, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(root);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                disclaimerDialog = null;
            }
        });
        final boolean[] ready = {false};
        final Runnable persist = new Runnable() {
            @Override
            public void run() {
                if (ack.isChecked() && version != 0) {
                    Prefs.sp(MainActivity.this).edit()
                            .putInt(Prefs.K_DISCLAIMER_VERSION, version).apply();
                }
            }
        };
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!ready[0]) return;
                persist.run();
                dialog.dismiss();
            }
        });
        dialog.setOnKeyListener(new DialogInterface.OnKeyListener() {
            @Override
            public boolean onKey(DialogInterface d, int keyCode, KeyEvent event) {
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    // 五秒内不可关闭；五秒后返回键也按同一套持久化逻辑关闭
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
            @Override
            public void onTick(long millisUntilFinished) {
                if (!dialog.isShowing()) {
                    cancel();
                    return;
                }
                if (!ready[0]) {
                    int sec = (int) Math.ceil(millisUntilFinished / 1000.0);
                    if (sec < 1) sec = 1;
                    ok.setText("我知道了（" + sec + "s）");
                }
            }

            @Override
            public void onFinish() {
                if (!dialog.isShowing()) return;
                ready[0] = true;
                setEnabledVisual(ok, true);
                ok.setText("我知道了");
            }
        }.start();
    }

    // ---------------------------------------------------------------- 反馈 BUG

    private String versionName() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            return pi.versionName == null ? "" : pi.versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    private String buildFeedbackBody() {
        StringBuilder sb = new StringBuilder();
        sb.append("问题描述：\n（请写清楚 BUG 现象、复现步骤和大概发生时间；有截图可一起附上）\n\n");
        sb.append("---------------- 以下为 App 自动附带的诊断信息 ----------------\n");
        sb.append("App 版本：").append(versionName()).append(" (").append(currentVersionCode()).append(")\n");
        sb.append("设备与规则：").append(deviceProfile.describe).append('\n');
        sb.append("保活提示：").append(deviceProfile.keepAliveHint).append('\n');
        sb.append("AI 模式：自带 API Key（Key 已隐藏）").append('\n');
        sb.append("后台状态：").append(StudyState.summaryFull().replace('\n', ' ')).append('\n');
        sb.append("最近日志（最多 25 条）：\n");
        List<String> logs = StudyState.logs();
        int from = Math.max(0, logs.size() - 25);
        for (int i = from; i < logs.size(); i++) sb.append(logs.get(i)).append('\n');
        return sb.toString();
    }

    private void copyToClipboard(String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                toast("系统剪贴板不可用");
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            toast("已复制：" + label);
        } catch (Throwable t) {
            toast("复制失败");
        }
    }

    private void openFeedbackIssues() {
        String body = buildFeedbackBody();
        copyToClipboard("BUG 诊断信息", body);
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(ISSUES_URL));
        try {
            startActivity(i);
            toast("诊断信息已复制到剪贴板，正在打开 GitHub Issues");
        } catch (Throwable t) {
            toast("诊断信息已复制到剪贴板，请手动前往 GitHub Issues 提交");
        }
    }

    private ScrollView pageFeedback() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("反馈 BUG", out);
        LinearLayout root = out[0];
        LinearLayout card = card(root);
        TextView desc = text("遇到问题请在 GitHub 仓库的 Issues 中统一反馈，不经过任何第三方服务器；点「前往 GitHub Issues」会自动把版本、机型与最近日志复制到剪贴板，发帖时直接粘贴即可（不含 API Key）。", 14, MUTED);
        desc.setLineSpacing(0, 1.35f);
        desc.setPadding(0, 0, 0, dp(14));
        card.addView(desc);

        LinearLayout urlRow = new LinearLayout(this);
        urlRow.setOrientation(LinearLayout.HORIZONTAL);
        urlRow.setGravity(Gravity.CENTER_VERTICAL);
        urlRow.setBackground(round(INPUT_BG, 14, INPUT_STROKE));
        urlRow.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView urlTv = text(ISSUES_URL, 14, NAVY);
        urlTv.setTypeface(Typeface.DEFAULT_BOLD);
        urlTv.setTextIsSelectable(true);
        urlRow.addView(urlTv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams urlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        urlLp.bottomMargin = dp(10);
        card.addView(urlRow, urlLp);

        TextView attachHint = text("将附带：v" + versionName() + " · " + deviceProfile.manufacturer + " "
                + deviceProfile.model + " · WebView "
                + (deviceProfile.webviewMajor > 0 ? deviceProfile.webviewMajor : "?")
                + " · 最近 25 条日志", 13, MUTED);
        attachHint.setLineSpacing(0, 1.25f);
        attachHint.setPadding(0, 0, 0, dp(14));
        card.addView(attachHint);

        Button btnIssues = button("前往 GitHub Issues 反馈", true);
        card.addView(btnIssues, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button btnCopyUrl = button("复制 Issues 地址", false);
        Button btnCopyDiag = button("复制诊断信息", false);
        row.addView(btnCopyUrl, weightParams());
        row.addView(btnCopyDiag, weightParams());
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(10);
        card.addView(row, rowLp);

        btnIssues.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openFeedbackIssues(); }
        });
        btnCopyUrl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copyToClipboard("Issues 地址", ISSUES_URL); }
        });
        btnCopyDiag.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copyToClipboard("BUG 诊断信息", buildFeedbackBody()); }
        });
        return scroll;
    }

    /** 按用户选择的主题 + 当前深浅模式装载语义色；每套配色对比度均 ≥ 4.5:1（见 ThemesTest）。 */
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
        currentTheme = Themes.byId(Prefs.themeId(this));
        currentGradient = Gradients.byId(Prefs.gradientId(this));
        Themes.Palette p = currentTheme.of(darkMode);
        BG = p.bg; SURFACE = p.surface; STROKE = p.stroke; NAVY = p.navy;
        INK = p.ink; MUTED = p.muted; HINT = p.hint;
        BLUE = p.accent; ON_PRIMARY = p.onPrimary;
        SOFT_BG = p.softBg; SOFT_STROKE = p.softStroke; SOFT_TEXT = p.softText;
        INPUT_BG = p.inputBg; INPUT_STROKE = p.inputStroke;
        LOG_TEXT = p.logText; RIPPLE = p.ripple;
        try {
            getWindow().setStatusBarColor(darkMode ? p.bg : p.navy);
            getWindow().setNavigationBarColor(darkMode ? p.bg : p.surface);
        } catch (Throwable ignored) {}
    }

    // ---------------------------------------------------------------- UI

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        homePageView = scroll; // 包装进侧栏外壳时复用
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(30));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        // 顶栏：标题按整屏宽度居中（不参与三横线的布局），三横线叠在左上角
        FrameLayout header = new FrameLayout(this);
        boolean hasGrad = currentGradient != null;
        if (hasGrad) {
            // 渐变只落这一处，作为整个界面唯一的主视觉（其余保持安静）
            header.setBackground(UiMotion.linearGradient(
                    currentGradient.start, currentGradient.end, dp(20)));
            header.setPadding(dp(16), dp(14), dp(16), dp(14));
        }
        int headerTextColor = hasGrad ? Gradients.ON_GRADIENT : NAVY;
        int headerSubColor = hasGrad ? Gradients.ON_GRADIENT : MUTED;

        // 标题与副标题：以整屏宽度居中
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView title = text("网课小鲸鱼", 34, headerTextColor); // 页面大标题（iOS Large Title 34pt 映射）
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        titleCol.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView sub = text("扫码登录 · 选课 · 后台自动刷课", 14, headerSubColor);
        sub.setPadding(0, dp(4), 0, 0);
        sub.setGravity(Gravity.CENTER_HORIZONTAL);
        titleCol.addView(sub, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        header.addView(titleCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.TOP));

        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(14);
        root.addView(header, headerLp);

        // 更新公告条：强调色底、可点开「关于我们」看详情
        LinearLayout notice = new LinearLayout(this);
        notice.setOrientation(LinearLayout.HORIZONTAL);
        notice.setGravity(Gravity.CENTER_VERTICAL);
        notice.setBackground(round(SOFT_BG, 14, SOFT_STROKE));
        notice.setPadding(dp(14), dp(11), dp(14), dp(11));
        notice.setClickable(true);
        TextView noticeText = text(UPDATE_NOTE, 14, SOFT_TEXT);
        noticeText.setLineSpacing(0, 1.3f);
        notice.addView(noticeText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        notice.setContentDescription("更新公告，" + UPDATE_NOTE + "点按查看详情");
        LinearLayout.LayoutParams noticeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        noticeLp.bottomMargin = dp(12);
        root.addView(notice, noticeLp);
        notice.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettingsPage(SET_ABOUT);
            }
        });

        // 状态卡
        LinearLayout statusCard = card(root);
        statusCard.addView(cardTitle("后台状态"));
        tvStatus = text("", 16, INK);
        tvStatus.setLineSpacing(0, 1.3f);
        statusCard.addView(tvStatus);
        pbVideo = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pbVideo.setMax(100);
        pbVideo.setProgressTintList(ColorStateList.valueOf(BLUE));
        pbVideo.setVisibility(View.GONE);
        pbVideo.setContentDescription("视频观看进度");
        LinearLayout.LayoutParams videoLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        videoLp.topMargin = dp(10);
        statusCard.addView(pbVideo, videoLp);
        tvDevice = text("已按 " + deviceProfile.family + " 适配（WebView "
                + (deviceProfile.webviewMajor > 0 ? deviceProfile.webviewMajor : "?") + "）", 12, MUTED);
        tvDevice.setPadding(0, dp(8), 0, 0);
        statusCard.addView(tvDevice);
        // 开始 / 停止合成一个按钮，放在后台状态里，运行状态变了就动态切换
        btnStart = button("开始刷课", true);
        LinearLayout.LayoutParams startLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        startLp.topMargin = dp(10);
        statusCard.addView(btnStart, startLp);
        btnStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (StudyState.serviceRunning) {
                    stopStudy();
                } else {
                    startStudy();
                }
            }
        });
        setStartEnabled(false);

        // 扫码登录
        LinearLayout loginCard = card(root);
        loginCard.addView(cardTitle("扫码登录"));
        tvLoginHint = text("用学习通 App 的「扫一扫」扫描下方二维码并确认登录；登录成功后会自动读取你的课程。登录页支持双指缩放。", 14, MUTED);
        tvLoginHint.setLineSpacing(0, 1.25f);
        tvLoginHint.setPadding(0, 0, 0, dp(8));
        loginCard.addView(tvLoginHint);
        tvLoginStatus = text("正在加载学习通登录页…", 14, BLUE);
        tvLoginStatus.setPadding(0, 0, 0, dp(8));
        loginCard.addView(tvLoginStatus);
        loginWebView = new WebView(this);
        loginWebView.setContentDescription("学习通登录页面，包含二维码");
        configureLoginWebView();
        LinearLayout.LayoutParams wvLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(420));
        loginCard.addView(loginWebView, wvLp);
        LinearLayout loginRow = new LinearLayout(this);
        loginRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnRefreshLogin = button("刷新登录页", false);
        Button btnLogout = button("退出 / 重新登录", false);
        loginRow.addView(btnRefreshLogin, weightParams());
        loginRow.addView(btnLogout, weightParams());
        loginCard.addView(loginRow);
        btnRefreshLogin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadLoginPage();
            }
        });
        btnLogout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmLogout();
            }
        });

        // 选课
        LinearLayout courseCard = card(root);
        courseCard.addView(cardTitle("选择课程"));
        LinearLayout courseStatusRow = new LinearLayout(this);
        courseStatusRow.setOrientation(LinearLayout.HORIZONTAL);
        courseStatusRow.setGravity(Gravity.CENTER_VERTICAL);
        pbCourses = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        pbCourses.setIndeterminateTintList(ColorStateList.valueOf(BLUE));
        pbCourses.setVisibility(View.GONE);
        pbCourses.setContentDescription("正在读取课程列表");
        LinearLayout.LayoutParams pbCourseLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        pbCourseLp.setMargins(0, 0, dp(8), 0);
        courseStatusRow.addView(pbCourses, pbCourseLp);
        tvCourseHint = text("登录成功后会自动读取课程列表。", 14, MUTED);
        tvCourseHint.setLineSpacing(0, 1.25f);
        courseStatusRow.addView(tvCourseHint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams courseRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        courseRowLp.bottomMargin = dp(8);
        courseCard.addView(courseStatusRow, courseRowLp);
        btnFetchCourses = button("重新读取课程", false);
        LinearLayout.LayoutParams fetchLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fetchLp.bottomMargin = dp(8);
        courseCard.addView(btnFetchCourses, fetchLp);
        btnFetchCourses.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!loggedIn) {
                    toast("请先扫码登录学习通");
                    return;
                }
                ensureCourseOriginAndFetch();
            }
        });
        courseGroup = new RadioGroup(this);
        courseGroup.setOrientation(RadioGroup.VERTICAL);
        courseGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                View v = group.findViewById(checkedId);
                if (v == null || !(v.getTag() instanceof Integer)) return;
                int idx = (Integer) v.getTag();
                if (idx < 0 || idx >= courses.size()) return;
                selectedCourse = courses.get(idx);
                chapters = new ArrayList<Chapter>();
                startChapter = null;
                setStartEnabled(false);
                fetchChapters(selectedCourse);
            }
        });
        courseCard.addView(courseGroup);
        LinearLayout chapterRow = new LinearLayout(this);
        chapterRow.setOrientation(LinearLayout.HORIZONTAL);
        chapterRow.setGravity(Gravity.CENTER_VERTICAL);
        pbChapters = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        pbChapters.setIndeterminateTintList(ColorStateList.valueOf(BLUE));
        pbChapters.setVisibility(View.GONE);
        pbChapters.setContentDescription("正在读取章节列表");
        LinearLayout.LayoutParams pbChapterLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        pbChapterLp.setMargins(0, 0, dp(8), 0);
        chapterRow.addView(pbChapters, pbChapterLp);
        tvChapterHint = text("选择课程后，这里会显示章节数与起始章节。", 14, MUTED);
        tvChapterHint.setLineSpacing(0, 1.25f);
        chapterRow.addView(tvChapterHint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams chapterRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chapterRowLp.topMargin = dp(8);
        chapterRowLp.bottomMargin = dp(8);
        courseCard.addView(chapterRow, chapterRowLp);
        // 只在顶栏做一次揭幕式进场；其余卡片保持安静（尊重系统「减少动画」设置）
        UiMotion.heroIn(header);

        // 把主页装进侧栏外壳（左侧图标轨 + 页面容器）
        wrapInShell();
    }

    // ---------------------------------------------------------------- 页面容器（图标轨按需呼出）

    /** 主页全宽装进页面容器；图标轨不再常驻，改由顶栏菜单键按需渐入呼出。 */
    /** 触摸点是否落在登录 WebView 上（避开它，让网页能正常滑动/缩放）。 */
    private boolean touchOnLoginWebView(View container, float x, float y) {
        if (loginWebView == null || !loginWebView.isShown()) return false;
        try {
            int[] w = new int[2], c = new int[2];
            loginWebView.getLocationInWindow(w);
            container.getLocationInWindow(c);
            float left = w[0] - c[0], top = w[1] - c[1];
            return x >= left && x <= left + loginWebView.getWidth()
                    && y >= top && y <= top + loginWebView.getHeight();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 设置页右滑返回的豁免区：拖动 SeekBar、编辑输入框、点 WebView 时不抢触摸。 */
    private boolean touchOnSwipeExempt(View root, float rawX, float rawY) {
        if (root == null) return false;
        if (root instanceof SeekBar || root instanceof EditText || root instanceof android.webkit.WebView) {
            android.graphics.Rect r = new android.graphics.Rect();
            if (root.getVisibility() == View.VISIBLE && root.getGlobalVisibleRect(r)
                    && r.contains((int) rawX, (int) rawY)) {
                return true;
            }
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (touchOnSwipeExempt(g.getChildAt(i), rawX, rawY)) return true;
            }
        }
        return false;
    }

    private void wrapInShell() {
        // 手势：
        //  · 从屏幕左边缘向右滑 → 主页面呼出抽屉；设置页内则返回上一级
        //  · 在摸鱼日历 / 仪表盘上左右滑 → 右滑回上一页，左滑去下一页
        pageContainer = new FrameLayout(this) {
            private float downX, downY;
            private boolean edgeSwipe, pageSwipe;
            private boolean swipeExempt;

            @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getX();
                        downY = ev.getY();
                        edgeSwipe = false;
                        pageSwipe = false;
                        swipeExempt = touchOnSwipeExempt(this, ev.getRawX(), ev.getRawY());
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getX() - downX;
                        float dy = ev.getY() - downY;
                        float ax = Math.abs(dx), ay = Math.abs(dy);
                        // 设置总页与各设置子页：任意位置向右滑都返回上一级（SeekBar / 输入框上除外）
                        if (currentSettings >= 0 && !swipeExempt && dx > dp(20) && dx > ay * 1.5f) {
                            edgeSwipe = true;
                            return true;
                        }
                        if (dx > dp(16) && downX <= dp(28) && ax > ay * 1.5f) {
                            edgeSwipe = true;
                            return true;
                        }
                        // 主页：任意位置向右滑都能拉出侧栏（落在登录 WebView 上时不抢触摸）
                        if (currentSettings < 0 && currentPage == PAGE_HOME
                                && dx > dp(20) && dx > ay * 1.5f
                                && !touchOnLoginWebView(this, ev.getX(), ev.getY())) {
                            edgeSwipe = true;
                            return true;
                        }
                        if (currentSettings < 0 && (currentPage == PAGE_FISH || currentPage == PAGE_DASH)
                                && ax > dp(24) && ax > ay * 1.5f) {
                            pageSwipe = true;
                            return true;
                        }
                        break;
                    default:
                        break;
                }
                return false;
            }

            @Override public boolean onTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        return true;
                    case MotionEvent.ACTION_UP:
                        float dx = ev.getX() - downX;
                        if (edgeSwipe) {
                            if (dx > dp(48)) {
                                if (currentSettings >= 0) backFromSettings();
                                else showDrawer();
                            }
                        } else if (pageSwipe) {
                            if (dx > dp(60)) {
                                showDrawer();
                            } else if (dx < -dp(60)) {
                                if (currentPage == PAGE_FISH) showPage(PAGE_DASH);
                            }
                        }
                        edgeSwipe = false;
                        pageSwipe = false;
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        edgeSwipe = false;
                        pageSwipe = false;
                        return true;
                    default:
                        return super.onTouchEvent(ev);
                }
            }
        };
        pageContainer.setBackgroundColor(BG);
        if (homePageView.getParent() != null) {
            ((ViewGroup) homePageView.getParent()).removeView(homePageView);
        }
        pageContainer.addView(homePageView, matchParent());

        // 左侧常驻图标轨：直接切页，不再依赖三横线/抽屉
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.HORIZONTAL);
        shell.setBackgroundColor(BG);
        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setBackgroundColor(darkMode ? 0xFF111318 : 0xFFEDEDF2);
        rail.setPadding(dp(4), dp(12), dp(4), dp(12));
        shell.addView(rail, new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.MATCH_PARENT));
        shell.addView(pageContainer, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        String[] railLabels = {"主页", "摸鱼", "仪表", "设置"};
        int[] railKinds = {RailIconView.KIND_HOME, RailIconView.KIND_FISH,
                RailIconView.KIND_DASH, RailIconView.KIND_SETTINGS};
        railItems.clear();
        for (int i = 0; i < railLabels.length; i++) {
            final int idx = i;
            RailIconView icon = new RailIconView(this, railKinds[i], railLabels[i]);
            icon.setMinimumHeight(dp(56));
            icon.setClickable(true);
            icon.setContentDescription(railLabels[i]);
            icon.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (idx == 3) {
                        openSettingsPage(SET_HOME);
                    } else {
                        showPage(idx);
                    }
                    updateRailSelection();
                }
            });
            railItems.add(icon);
            rail.addView(icon, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        FrameLayout rootHost = new FrameLayout(this);
        // 底层保留隐藏的工作宿主（维持 loginWebView 与后台刷课引擎），不再暴露任何经典 UI 入口
        shell.setVisibility(View.INVISIBLE);
        rootHost.addView(shell, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        modernShell = new ModernUiShell(this, new ModernUiShell.Listener() {
            @Override public void onAction(String action, String arg) {
                handleModernAction(action, arg);
            }
        });
        rootHost.addView(modernShell.view(), new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 独立扫码登录浮层（仅在点击「扫码登录」时展示学习通官方登录页，登录成功自动收起）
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
        loginOverlaySlot = new FrameLayout(this);
        loginOverlay.addView(loginOverlaySlot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        rootHost.addView(loginOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        setContentView(rootHost);
        updateRailSelection();
        fishCalYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
        fishCalMonth = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH);
        syncModernShell();
    }

    private void openLoginOverlay() {
        if (loginOverlay == null || loginOverlaySlot == null || loginWebView == null) return;
        if (loginWebView.getParent() instanceof ViewGroup && loginWebView.getParent() != loginOverlaySlot) {
            loginOriginalParent = (ViewGroup) loginWebView.getParent();
            loginOriginalParent.removeView(loginWebView);
            loginOverlaySlot.addView(loginWebView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        loginOverlay.setBackgroundColor(BG);
        loginOverlay.setVisibility(View.VISIBLE);
        loginWebView.setVisibility(View.VISIBLE);
        if (!loggedIn) loadLoginPage();
    }

    private void closeLoginOverlay() {
        if (loginOverlay == null || loginOverlay.getVisibility() != View.VISIBLE) return;
        loginOverlay.setVisibility(View.GONE);
        if (loginWebView != null && loginWebView.getParent() == loginOverlaySlot && loginOriginalParent != null) {
            loginOverlaySlot.removeView(loginWebView);
            loginOriginalParent.addView(loginWebView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(420)));
        }
        syncModernShell();
    }

    private void handleModernAction(String action, String arg) {
        if ("openLogin".equals(action)) {
            if (loggedIn) {
                toast("已登录学习通，如需换号请在设置里退出登录");
            } else {
                openLoginOverlay();
            }
        } else if ("fetchCourses".equals(action)) {
            if (!loggedIn) {
                openLoginOverlay();
                return;
            }
            if (btnFetchCourses != null) btnFetchCourses.performClick();
            toast("正在同步最新课程…");
            syncModernShell();
        } else if ("selectCourse".equals(action)) {
            try {
                int idx = Integer.parseInt(arg);
                if (idx >= 0 && idx < courses.size()) {
                    selectedCourse = courses.get(idx);
                    chapters = new ArrayList<Chapter>();
                    startChapter = null;
                    setStartEnabled(false);
                    fetchChapters(selectedCourse);
                    toast("已选：" + selectedCourse.title);
                    syncModernShell();
                }
            } catch (Throwable ignored) {}
        } else if ("toggleStudy".equals(action)) {
            if (btnStart != null && btnStart.isEnabled()) {
                btnStart.performClick();
            } else if (!loggedIn) {
                toast("请先扫码登录学习通");
                openLoginOverlay();
            } else {
                toast("请先在下方选择一门课程并等待章节读取完成");
            }
            syncModernShell();
        } else if ("setTheme".equals(action) && arg != null && !arg.isEmpty()) {
            Prefs.saveThemeId(this, arg);
            applyTheme();
            syncModernShell();
        } else if ("setDark".equals(action) && arg != null && !arg.isEmpty()) {
            Prefs.saveDarkModePref(this, arg);
            applyTheme();
            syncModernShell();
        } else if ("setBool".equals(action)) {
            try {
                org.json.JSONObject j = new org.json.JSONObject(arg);
                String k = j.optString("key");
                boolean v = j.optBoolean("value");
                if ("autoQuiz".equals(k)) Prefs.sp(this).edit().putBoolean(Prefs.K_AUTO_QUIZ, v).apply();
                else if ("autoSubmit".equals(k)) Prefs.sp(this).edit().putBoolean(Prefs.K_AUTO_SUBMIT, v).apply();
                else if ("autoJump".equals(k)) Prefs.sp(this).edit().putBoolean(Prefs.K_AUTO_JUMP, v).apply();
                else if ("haptics".equals(k)) Prefs.saveHaptics(this, v);
                StudyWebService.applyLive(this);
                syncModernShell();
            } catch (Throwable ignored) {}
        } else if ("setInt".equals(action)) {
            try {
                org.json.JSONObject j = new org.json.JSONObject(arg);
                String k = j.optString("key");
                int v = j.optInt("value");
                if ("threshold".equals(k)) {
                    Prefs.sp(this).edit().putInt(Prefs.K_THRESHOLD, Math.max(0, Math.min(100, v))).apply();
                } else if ("speed".equals(k)) {
                    Prefs.sp(this).edit().putInt(Prefs.K_SPEED, Math.max(100, Math.min(200, v))).apply();
                }
                StudyWebService.applyLive(this);
                syncModernShell();
            } catch (Throwable ignored) {}
        } else if ("saveUserName".equals(action)) {
            Prefs.saveUserName(this, arg);
            toast("称呼已保存");
            syncModernShell();
        } else if ("saveApi".equals(action)) {
            try {
                org.json.JSONObject j = new org.json.JSONObject(arg);
                String base = j.optString("base", "").trim();
                String model = j.optString("model", "").trim();
                String key = j.optString("key", "").trim();
                if (!base.isEmpty()) {
                    java.net.URI u = new java.net.URI(base);
                    if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) {
                        toast("安全限制：API 接口地址必须为有效的 https:// 地址");
                        return;
                    }
                    Prefs.sp(this).edit().putString(Prefs.K_API_BASE, base).apply();
                }
                if (!model.isEmpty()) Prefs.sp(this).edit().putString(Prefs.K_API_MODEL, model).apply();
                if (!key.isEmpty()) {
                    boolean ok = Prefs.saveApiKey(this, key);
                    toast(ok ? "AI 答题源与加密 Key 已保存" : "Key 加密保存失败");
                } else {
                    toast("AI 接口地址与模型已保存");
                }
                StudyWebService.applyLive(this);
                syncModernShell();
            } catch (Throwable t) {
                toast("API 接口地址格式无效，请填写完整的 https:// 地址");
            }
        } else if ("clearApiKey".equals(action)) {
            Prefs.saveApiKey(this, "");
            StudyWebService.applyLive(this);
            toast("已清除保存的 API Key");
            syncModernShell();
        } else if ("openOverlay".equals(action)) {
            openOverlaySettings();
        } else if ("openBattery".equals(action)) {
            requestIgnoreBattery();
        } else if ("logout".equals(action)) {
            confirmLogout();
        } else if ("feedback".equals(action)) {
            openFeedbackIssues();
        } else if ("copyLogs".equals(action)) {
            java.util.List<String> logList = StudyState.logs();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < logList.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(logList.get(i));
            }
            copyToClipboard("运行日志", sb.length() == 0 ? "暂无运行日志" : sb.toString());
        }
    }

    private void syncModernShell() {
        if (modernShell == null) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("theme", Prefs.themeId(this));
            o.put("dark", darkMode);
            o.put("running", StudyState.serviceRunning);
            o.put("loggedIn", loggedIn);
            String courseTxt = selectedCourse != null
                    ? (selectedCourse.title + (chapterSummaryText.isEmpty() ? "" : " · " + chapterSummaryText))
                    : (loggedIn ? "已登录 · 请在下方选择课程" : "尚未登录 · 请点击「扫码登录」");
            o.put("course", courseTxt);
            o.put("chapterHint", tvChapterHint != null && tvChapterHint.getText() != null ? tvChapterHint.getText().toString() : "");
            o.put("courseTitle", StudyState.courseTitle != null && !StudyState.courseTitle.isEmpty()
                    ? StudyState.courseTitle : (selectedCourse != null ? selectedCourse.title : ""));
            o.put("chapterTitle", StudyState.chapterTitle != null ? StudyState.chapterTitle : "");

            org.json.JSONArray cArr = new org.json.JSONArray();
            int selIdx = -1;
            for (int i = 0; i < courses.size(); i++) {
                Course c = courses.get(i);
                org.json.JSONObject co = new org.json.JSONObject();
                co.put("title", c.title);
                co.put("teacher", c.teacher);
                cArr.put(co);
                if (selectedCourse != null && selectedCourse.key().equals(c.key())) selIdx = i;
            }
            o.put("courses", cArr);
            o.put("selectedCourseIdx", selIdx);

            int pct = 0;
            if (StudyState.serviceRunning && StudyState.videoDur > 0) {
                pct = StudyState.videoPercent >= 0 ? StudyState.videoPercent
                        : (int) Math.round(StudyState.videoCur * 100.0 / StudyState.videoDur);
            }
            o.put("progress", Math.max(0, Math.min(100, pct)));
            o.put("speed", Prefs.speedPercent(this));
            o.put("version", versionName());
            o.put("device", StudyState.deviceLine != null ? StudyState.deviceLine : "Android");

            java.util.List<String> logList = StudyState.logs();
            StringBuilder logSb = new StringBuilder();
            int startIdx = Math.max(0, logList.size() - 20);
            for (int i = startIdx; i < logList.size(); i++) {
                if (logSb.length() > 0) logSb.append('\n');
                logSb.append(logList.get(i));
            }
            o.put("logs", logSb.length() == 0 ? "暂无运行日志" : logSb.toString());

            long nowMs = System.currentTimeMillis();
            FishLog fl = Prefs.fishLog(this);
            o.put("openDays", fl.openedDays());
            o.put("totalMin", fl.totalMinutes());
            o.put("todayMin", fl.minutesOf(nowMs));
            int[] wk = fl.lastNDaysMinutes(nowMs, 7);
            org.json.JSONArray wArr = new org.json.JSONArray();
            for (int v : wk) wArr.put(v);
            o.put("weekMin", wArr);

            java.util.Calendar cal = java.util.Calendar.getInstance();
            int yr = cal.get(java.util.Calendar.YEAR);
            int mo = cal.get(java.util.Calendar.MONTH);
            int todayDay = cal.get(java.util.Calendar.DAY_OF_MONTH);
            FishLog.MonthLayout ml = FishLog.monthLayout(yr, mo);
            o.put("monthDays", ml.daysInMonth);
            o.put("monthFirstWeekday", ml.firstWeekday);
            o.put("monthToday", todayDay);
            org.json.JSONArray opArr = new org.json.JSONArray();
            org.json.JSONArray watchArr = new org.json.JSONArray();
            java.util.Calendar iter = java.util.Calendar.getInstance();
            iter.set(yr, mo, 1, 12, 0, 0);
            iter.set(java.util.Calendar.MILLISECOND, 0);
            for (int d = 1; d <= ml.daysInMonth; d++) {
                iter.set(java.util.Calendar.DAY_OF_MONTH, d);
                long dMs = iter.getTimeInMillis();
                if (fl.openedOn(dMs)) opArr.put(d);
                if (fl.watchedOn(dMs)) watchArr.put(d);
            }
            o.put("monthOpened", opArr);
            o.put("monthWatched", watchArr);

            // 全部设置项状态同步
            o.put("userName", Prefs.userName(this));
            o.put("userCode", Prefs.userCode(this));
            o.put("overlayOk", Settings.canDrawOverlays(this));
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            o.put("batteryOk", pm != null && pm.isIgnoringBatteryOptimizations(getPackageName()));
            o.put("autoQuiz", Prefs.autoQuiz(this));
            o.put("autoSubmit", Prefs.autoSubmit(this));
            o.put("autoJump", Prefs.autoJump(this));
            o.put("haptics", Prefs.hapticsEnabled(this));
            o.put("threshold", Prefs.threshold(this));
            o.put("apiBase", Prefs.apiBase(this));
            o.put("apiModel", Prefs.apiModel(this));
            o.put("hasApiKey", !Prefs.apiKey(this).isEmpty());

            modernShell.sync(o);
        } catch (Throwable ignored) {}
    }

    /** 图标轨选中态：前三项对应页面，第四项「设置」在设置页时高亮。 */
    private void updateRailSelection() {
        for (int i = 0; i < railItems.size(); i++) {
            RailIconView icon = railItems.get(i);
            boolean sel = (i == 3) ? currentSettings >= 0 : (currentSettings < 0 && i == currentPage);
            icon.setAppearance(sel, sel ? BLUE : MUTED);
            icon.setBackground(round(sel ? (darkMode ? 0xFF243049 : 0xFFE4EBFA) : 0, 12, 0));
        }
    }

    /** 切换页面（主页 / 摸鱼日历 / 仪表盘）。 */
    private void showPage(int page) {
        currentPage = page;
        currentSettings = -1;
        View target;
        if (page == PAGE_FISH) {
            if (fishPageView == null) fishPageView = buildFishPage();
            refreshFishPage();
            target = fishPageView;
        } else if (page == PAGE_DASH) {
            if (dashPageView == null) dashPageView = buildDashPage();
            refreshDashPage();
            target = dashPageView;
        } else {
            target = homePageView;
        }
        swapPage(target);
        updateRailSelection();
    }

    private int pageSwapToken = 0;

    /** 带过渡的换页：旧页渐出后移除，新页渐入（淡入 + 轻微上移）。连点时只保留最后一次。 */
    private void swapPage(final View next) {
        if (next == null || pageContainer == null) return;
        final int token = ++pageSwapToken;
        final View old = pageContainer.getChildCount() > 0 ? pageContainer.getChildAt(0) : null;
        if (old == next) {
            old.animate().cancel();
            old.setAlpha(1f);
            old.setTranslationY(0f);
            return;
        }
        if (old == null || UiMotion.pageOutMs(this) == 0) {
            pageContainer.removeAllViews();
            if (next.getParent() instanceof ViewGroup) {
                ((ViewGroup) next.getParent()).removeView(next);
            }
            pageContainer.addView(next, matchParent());
            UiMotion.pageIn(next);
            return;
        }
        UiMotion.pageOut(old, new Runnable() {
            @Override public void run() {
                if (token != pageSwapToken) return;
                pageContainer.removeAllViews();
                old.setAlpha(1f);
                old.setTranslationY(0f);
                if (next.getParent() instanceof ViewGroup) {
                    ((ViewGroup) next.getParent()).removeView(next);
                }
                pageContainer.addView(next, matchParent());
                UiMotion.pageIn(next);
            }
        });
    }

    private FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    /** Claude 式左侧抽屉：大标题、图标+文字导航、左下角头像（点开设置）、右下角主按钮。 */
    private void showDrawer() {
        if (drawerDialog != null && drawerDialog.isShowing()) return;
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        final View[] panelRef = new View[1];
        // 手势：在抽屉上向左拖动，面板跟手位移；松手过阈值或快速甩动就收起，否则回弹
        FrameLayout dim = new FrameLayout(this) {
            private float downX, downY, downTime;

            @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = ev.getRawX();
                        downY = ev.getRawY();
                        downTime = ev.getEventTime();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downX;
                        float dy = ev.getRawY() - downY;
                        if (dx < -dp(10) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                            if (panelRef[0] != null) panelRef[0].animate().cancel();
                            return true;
                        }
                        break;
                    default:
                        break;
                }
                return false;
            }

            @Override public boolean onTouchEvent(MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downX;
                        if (panelRef[0] != null) {
                            float w = Math.max(panelRef[0].getWidth(), dp(200));
                            float move = Math.max(-w, Math.min(0f, dx));
                            panelRef[0].setTranslationX(move);
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        float dxUp = ev.getRawX() - downX;
                        float dt = Math.max(1f, ev.getEventTime() - downTime);
                        float vx = dxUp / dt; // px / ms，负值 = 向左
                        if (Math.abs(dxUp) < dp(8)) {
                            performClick();
                            return true;
                        }
                        float w = panelRef[0] == null ? dp(240) : Math.max(panelRef[0].getWidth(), dp(200));
                        if (dxUp < -w * 0.28f || vx < -0.5f) {
                            closeDrawer(dialog, panelRef[0]);
                        } else if (panelRef[0] != null) {
                            panelRef[0].animate().translationX(0f).setDuration(180).start();
                        }
                        return true;
                    default:
                        return super.onTouchEvent(ev);
                }
            }
        };
        dim.setBackgroundColor(0x33000000);
        dim.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeDrawer(dialog, panelRef[0]); }
        });

        LinearLayout panel = new LinearLayout(this);
        panelRef[0] = panel;
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(roundRight(SURFACE, 24));
        panel.setPadding(dp(18), dp(22), dp(14), dp(14));
        panel.setClickable(true);
        drawerPanel = panel;

        TextView title = text("网课小鲸鱼", 26, INK);
        title.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        title.setPadding(dp(6), dp(4), dp(6), dp(18));
        panel.addView(title);

        // 导航：图标 + 文字（Claude 同款竖排列表）
        String[] navLabels = {"主页", "摸鱼日历", "仪表盘"};
        int[] navKinds = {RailIconView.KIND_HOME, RailIconView.KIND_FISH, RailIconView.KIND_DASH};
        for (int i = 0; i < navLabels.length; i++) {
            final int idx = i;
            boolean sel = i == currentPage;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(30));
            row.setPadding(dp(8), 0, dp(8), 0);
            row.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                    new ColorDrawable(sel ? SOFT_BG : Color.TRANSPARENT), null));
            row.setContentDescription(navLabels[i] + (sel ? "，当前页面" : ""));
            RailIconView icon = new RailIconView(this, navKinds[i], "");
            icon.setAppearance(sel, sel ? BLUE : INK);
            row.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(26)));
            TextView lab = text(navLabels[i], 15, sel ? BLUE : INK);
            if (sel) lab.setTypeface(Typeface.DEFAULT_BOLD);
            lab.setPadding(dp(14), 0, 0, 0);
            row.addView(lab, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    showPage(idx);
                    closeDrawer(dialog, panelRef[0]);
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            panel.addView(row, rlp);
        }

        // 分隔线 + 中间留白（可滚动，避免小窗挤在一起）
        View line = new View(this);
        line.setBackgroundColor(STROKE);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lineLp.topMargin = dp(12);
        panel.addView(line, lineLp);
        ScrollView filler = new ScrollView(this);
        panel.addView(filler, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 底部：左下角头像（点开设置）+ 右下角胶囊主按钮
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(4), dp(10), dp(4), dp(2));

        ImageView avatar = new ImageView(this);
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatar.setImageBitmap(avatarBitmap(dp(40)));
        avatar.setContentDescription("头像，点击进入设置");
        avatar.setClickable(true);
        avatar.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                round(0, 24, 0), null));
        avatar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                closeDrawer(dialog, panelRef[0]);
                openSettingsPage(SET_HOME);
            }
        });
        bottom.addView(avatar, new LinearLayout.LayoutParams(dp(40), dp(40)));

        View spacer = new View(this);
        bottom.addView(spacer, new LinearLayout.LayoutParams(0, dp(1), 1f));

        panel.addView(bottom, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Claude 式：面板占屏宽减去右侧一条空隙，透出刚才的页面；右侧两角圆角
        int sw = getResources().getDisplayMetrics().widthPixels;
        int panelW = Math.max(dp(200), sw - dp(48));
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(panelW, ViewGroup.LayoutParams.MATCH_PARENT);
        plp.gravity = Gravity.START | Gravity.TOP;
        dim.addView(panel, plp);
        dialog.setContentView(dim);
        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            win.setGravity(Gravity.START);
        }
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface d) {
                if (drawerDialog == dialog) drawerDialog = null;
                if (drawerPanel == panelRef[0]) drawerPanel = null;
            }
        });
        dialog.show();
        drawerDialog = dialog;
        UiMotion.drawerIn(panel);
    }

    /** 当前头像位图（圆形）；没有自定义头像时用主题色 + 鲸字默认头像。 */
    private Bitmap avatarBitmap(int sizePx) {
        Bitmap b = AvatarStore.load(this);
        if (b != null) {
            Bitmap c = AvatarStore.circle(b, sizePx);
            if (c != null) return c;
        }
        return AvatarStore.defaultAvatar(sizePx, BLUE, ON_PRIMARY, "鲸");
    }

    /** 抽屉关闭：播淡出再 dismiss。 */
    private void closeDrawer(final Dialog dialog, View panel) {
        UiMotion.drawerOut(panel, new Runnable() {
            @Override public void run() {
                try { dialog.dismiss(); } catch (Throwable ignored) {}
                if (drawerDialog == dialog) drawerDialog = null;
            }
        });
    }

    // ---------------------------------------------------------------- 摸鱼日历

    /** 子页面顶栏：大标题（可选副标题）+ 右侧菜单键，保证每个页面都能呼出图标轨。 */
    /** 子页面顶栏：与主页一致——标题/副标题强制整屏居中，三横线叠在左上角。 */
    private FrameLayout pageHeader(String title, String subtitle) {
        FrameLayout header = new FrameLayout(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView h = text(title, 34, NAVY);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setGravity(Gravity.CENTER_HORIZONTAL);
        col.addView(h, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(subtitle, 14, MUTED);
            sub.setPadding(0, dp(4), 0, 0);
            sub.setGravity(Gravity.CENTER_HORIZONTAL);
            col.addView(sub, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        header.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL | Gravity.TOP));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        header.setLayoutParams(lp);
        return header;
    }

    private ScrollView buildFishPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(30));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(pageHeader("摸鱼日历", "大肥鱼替你看过的日子"));

        // 累计卡
        LinearLayout statCard = card(root);
        statCard.addView(cardTitle("累计"));
        fishTotalText = text("", 20, NAVY);
        fishTotalText.setTypeface(Typeface.DEFAULT_BOLD);
        statCard.addView(fishTotalText);
        fishOpenText = text("", 14, MUTED);
        fishOpenText.setPadding(0, dp(6), 0, 0);
        statCard.addView(fishOpenText);

        // 月历卡
        LinearLayout calCard = card(root);
        LinearLayout calHead = new LinearLayout(this);
        calHead.setOrientation(LinearLayout.HORIZONTAL);
        calHead.setGravity(Gravity.CENTER_VERTICAL);
        fishCalTitle = text("", 16, NAVY);
        fishCalTitle.setTypeface(Typeface.DEFAULT_BOLD);
        calHead.addView(fishCalTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView prev = monthNav("<", "上个月");
        TextView next = monthNav(">", "下个月");
        calHead.addView(prev, new LinearLayout.LayoutParams(dp(48), dp(48)));
        calHead.addView(next, new LinearLayout.LayoutParams(dp(48), dp(48)));
        calCard.addView(calHead);
        TextView week = text("日 一 二 三 四 五 六", 13, MUTED);
        week.setPadding(0, dp(10), 0, dp(6));
        calCard.addView(week);
        fishCalGrid = new LinearLayout(this);
        fishCalGrid.setOrientation(LinearLayout.VERTICAL);
        calCard.addView(fishCalGrid);
        prev.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shiftMonth(-1); }
        });
        next.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { shiftMonth(1); }
        });

        // 近七天柱状图卡
        LinearLayout weekCard = card(root);
        weekCard.addView(cardTitle("最近七天"));
        fishWeekChart = new LinearLayout(this);
        fishWeekChart.setOrientation(LinearLayout.HORIZONTAL);
        fishWeekChart.setGravity(Gravity.BOTTOM);
        weekCard.addView(fishWeekChart);
        return scroll;
    }

    /** 月份切换：朴素的纯文本 < 和 >，48dp 热区，无按钮底色。 */
    private TextView monthNav(String glyph, String desc) {
        TextView tv = text(glyph, 22, MUTED);
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(dp(48));
        tv.setMinHeight(dp(48));
        tv.setClickable(true);
        tv.setContentDescription(desc);
        tv.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                new ColorDrawable(Color.TRANSPARENT), null));
        UiMotion.pressBounce(tv);
        return tv;
    }

    private void shiftMonth(int delta) {
        fishCalMonth += delta;
        while (fishCalMonth < 0) { fishCalMonth += 12; fishCalYear--; }
        while (fishCalMonth > 11) { fishCalMonth -= 12; fishCalYear++; }
        refreshFishPage();
    }

    private void refreshFishPage() {
        fishLogCache = Prefs.fishLog(this);
        long hours = fishLogCache.totalMinutes() / 60;
        long mins = fishLogCache.totalMinutes() % 60;
        fishTotalText.setText("大肥鱼替你看了 " + hours + " 小时 " + mins + " 分");
        fishOpenText.setText("打开过 " + fishLogCache.openedDays() + " 天");
        fishCalTitle.setText(fishCalYear + " 年 " + (fishCalMonth + 1) + " 月");
        renderCalendar();
        renderWeekChart();
    }

    private void renderCalendar() {
        if (fishCalGrid == null) return;
        fishCalGrid.removeAllViews();
        FishLog.MonthLayout ml = FishLog.monthLayout(fishCalYear, fishCalMonth);
        java.util.Calendar today = java.util.Calendar.getInstance();
        boolean isThisMonth = today.get(java.util.Calendar.YEAR) == fishCalYear
                && today.get(java.util.Calendar.MONTH) == fishCalMonth;
        int todayDay = today.get(java.util.Calendar.DAY_OF_MONTH);
        int cell = 0;
        int total = ml.firstWeekday + ml.daysInMonth;
        int rows = (total + 6) / 7;
        for (int r = 0; r < rows; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 7; c++) {
                int day = cell - ml.firstWeekday + 1;
                View box = makeDayCell(day, ml, isThisMonth, todayDay);
                row.addView(box, new LinearLayout.LayoutParams(0, dp(54), 1f));
                cell++;
            }
            fishCalGrid.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private View makeDayCell(int day, FishLog.MonthLayout ml, boolean isThisMonth, int todayDay) {
        LinearLayout cellL = new LinearLayout(this);
        cellL.setOrientation(LinearLayout.VERTICAL);
        cellL.setGravity(Gravity.CENTER);
        cellL.setPadding(0, dp(4), 0, dp(4));
        cellL.setBackground(round(0, 8, 0));
        if (day < 1 || day > ml.daysInMonth) {
            cellL.addView(placeholder(dp(28)));
            return cellL;
        }
        int mins = fishLogCache.minutesOn(fishCalYear, fishCalMonth, day);
        boolean opened = fishLogCache.openedOn(fishCalYear, fishCalMonth, day);
        boolean isToday = isThisMonth && day == todayDay;
        int bg = isToday ? BLUE : (mins > 0 ? (darkMode ? 0xFF1E3A2C : 0xFFDFF3E4) : 0);
        cellL.setBackground(round(bg, 8, 0));
        TextView d = text(String.valueOf(day), 14,
                isToday ? ON_PRIMARY : (opened ? INK : MUTED));
        d.setGravity(Gravity.CENTER);
        cellL.addView(d);
        TextView m = text(mins > 0 ? (mins + "′") : "·", 11,
                isToday ? ON_PRIMARY : (mins > 0 ? BLUE : MUTED));
        m.setGravity(Gravity.CENTER);
        cellL.addView(m);
        cellL.setContentDescription("第 " + day + " 日，看课 " + mins + " 分钟");
        return cellL;
    }

    private View placeholder(int size) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return v;
    }

    private void renderWeekChart() {
        if (fishWeekChart == null || fishLogCache == null) return;
        fishWeekChart.removeAllViews();
        int[] mins = fishLogCache.lastNDaysMinutes(System.currentTimeMillis(), 7);
        int max = 1;
        for (int m : mins) if (m > max) max = m;
        String[] dayLabels = {"六天前", "五天前", "四天前", "三天前", "前天", "昨天", "今天"};
        for (int i = 0; i < mins.length; i++) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
            col.setContentDescription(dayLabels[i] + " 看课 " + mins[i] + " 分钟");
            View bar = new View(this);
            int h = dp(8) + (int) (dp(96) * mins[i] / max);
            bar.setLayoutParams(new LinearLayout.LayoutParams(dp(20), h));
            bar.setBackground(round(i == 6 ? BLUE : (darkMode ? 0xFF3A4A66 : 0xFFB9CCFF), 4, 0));
            col.addView(bar);
            TextView lb = text(dayLabels[i], 10, MUTED);
            lb.setPadding(0, dp(2), 0, 0);
            col.addView(lb);
            fishWeekChart.addView(col, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
    }

    // ---------------------------------------------------------------- 仪表盘

    private ScrollView buildDashPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(30));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(pageHeader("仪表盘", null));
        LinearLayout stat = card(root);
        stat.addView(cardTitle("刷课"));
        dashRows = stat;
        LinearLayout api = card(root);
        api.addView(cardTitle("API 调用"));
        TextView apiNote = text("尚未统计：AI 答题未接入用量上报，启用后这里会显示调用次数与成功/失败。", 14, MUTED);
        apiNote.setLineSpacing(0, 1.3f);
        api.addView(apiNote);
        return scroll;
    }

    private LinearLayout dashRows;

    private void refreshDashPage() {
        if (dashRows == null) return;
        // 只重建数据行，保留标题
        while (dashRows.getChildCount() > 1) dashRows.removeViewAt(dashRows.getChildCount() - 1);
        FishLog fl = Prefs.fishLog(this);
        addDashRow("累计看课", (fl.totalMinutes() / 60) + " 小时 " + (fl.totalMinutes() % 60) + " 分");
        addDashRow("打开天数", fl.openedDays() + " 天");
        addDashRow("后台服务", StudyState.serviceRunning ? "运行中" : "已停止");
        if (!StudyState.courseTitle.isEmpty()) addDashRow("当前课程", StudyState.courseTitle);
        if (!StudyState.chapterTitle.isEmpty()) addDashRow("当前章节", StudyState.chapterTitle);
    }

    private void addDashRow(String label, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(8), 0, dp(8));
        TextView l = text(label, 14, MUTED);
        row.addView(l, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView v = text(value, 15, INK);
        v.setGravity(Gravity.END);
        row.addView(v, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dashRows.addView(row);
    }

    private LinearLayout dialogCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(24), dp(24), dp(24), dp(24));
        card.setBackground(round(SURFACE, 26, STROKE));
        card.setElevation(dp(18));
        return card;
    }

    private TextView dialogTitle(String s) {
        TextView title = text(s, 20, NAVY);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setPadding(0, 0, 0, dp(12));
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        return title;
    }

    private FrameLayout dialogRoot(LinearLayout card) {
        FrameLayout root = new FrameLayout(this);
        root.setPadding(dp(20), dp(20), dp(20), dp(20));
        int cardW = Math.min(dp(380), getResources().getDisplayMetrics().widthPixels - dp(40));
        root.addView(card, new FrameLayout.LayoutParams(
                Math.max(dp(240), cardW), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return root;
    }

    private void showCardDialog(final Dialog dialog, FrameLayout root) {
        dialog.setContentView(root);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);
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
        dialog.show();
        UiMotion.popIn(root.getChildAt(0));
    }

    private String permissionStatusText() {
        boolean overlay = Settings.canDrawOverlays(this);
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean battery = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        return "悬浮窗权限：" + (overlay ? "已开启" : "未开启（后台保活必需）")
                + "\n电池优化：" + (battery ? "已忽略" : "未忽略");
    }

    // ---------------------------------------------------------------- 设置独立页面（非弹窗）

    private static final int SET_HOME = 0, SET_PERMISSION = 1, SET_THRESHOLD = 2, SET_SPEED = 3, SET_THEME = 4,
            SET_GRADIENT = 5, SET_API = 6, SET_FEEDBACK = 7, SET_LOGS = 8, SET_ABOUT = 9;
    private int currentSettings = -1;
    private int settingsReturnPage = PAGE_HOME;
    private static final int REQ_PICK_AVATAR = 4301;

    /** 设置页通用外框：返回键 + 标题 + 菜单键 + 可滚动内容。 */
    private ScrollView settingsScroll(String title, LinearLayout[] rootOut) {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(30));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = monthNav("<", "返回");
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { backFromSettings(); }
        });
        head.addView(back, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView h = text(title, 26, NAVY);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setPadding(dp(4), 0, 0, 0);
        head.addView(h, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headLp.bottomMargin = dp(10);
        root.addView(head, headLp);
        rootOut[0] = root;
        return scroll;
    }

    private ScrollView pagePermission() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("保活权限", out);
        LinearLayout root = out[0];
        LinearLayout card = card(root);
        TextView desc = text("后台刷课需要以下权限，否则切后台或锁屏后可能被系统杀死：", 14, INK);
        desc.setLineSpacing(0, 1.3f);
        desc.setPadding(0, 0, 0, dp(10));
        card.addView(desc);
        TextView status = text(permissionStatusText(), 14, INK);
        status.setLineSpacing(0, 1.3f);
        status.setPadding(0, 0, 0, dp(6));
        card.addView(status);
        TextView hint = text(deviceProfile.keepAliveHint, 14, MUTED);
        hint.setLineSpacing(0, 1.25f);
        hint.setPadding(0, 0, 0, dp(14));
        card.addView(hint);
        Button btnOverlay = button("开启悬浮窗权限", true);
        card.addView(btnOverlay, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        btnOverlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openOverlaySettings(); }
        });
        Button btnBattery = button("忽略电池优化", false);
        LinearLayout.LayoutParams batteryLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        batteryLp.topMargin = dp(8);
        card.addView(btnBattery, batteryLp);
        btnBattery.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { requestIgnoreBattery(); }
        });
        return scroll;
    }

    private ScrollView pageThreshold() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("答题与门槛", out);
        LinearLayout root = out[0];
        LinearLayout card = card(root);
        final TextView tvTh = text("提交门槛：预估正确率 ≥ " + Prefs.threshold(this) + "%", 20, NAVY);
        tvTh.setTypeface(Typeface.DEFAULT_BOLD);
        tvTh.setPadding(0, 0, 0, dp(4));
        card.addView(tvTh);
        final SeekBar seek = new SeekBar(this);
        seek.setMax(100);
        seek.setProgress(Prefs.threshold(this));
        seek.setMinHeight(dp(48));
        seek.setContentDescription("提交门槛，预估正确率不低于 " + Prefs.threshold(this) + "%");
        seek.setProgressTintList(ColorStateList.valueOf(BLUE));
        seek.setThumbTintList(ColorStateList.valueOf(BLUE));
        card.addView(seek, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView thHint = text("门槛实时写入后台脚本：预估正确率 = 各题置信度之和 ÷ 题目总数；低于门槛或有题置信度为 0 时不提交。", 14, MUTED);
        thHint.setLineSpacing(0, 1.25f);
        thHint.setPadding(0, 0, 0, dp(10));
        card.addView(thHint);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tvTh.setText("提交门槛：预估正确率 ≥ " + progress + "%");
                seekBar.setContentDescription("提交门槛，预估正确率不低于 " + progress + "%");
                if (fromUser) {
                    Prefs.sp(MainActivity.this).edit().putInt(Prefs.K_THRESHOLD, progress).apply();
                    StudyWebService.applyLive(MainActivity.this);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                Prefs.sp(MainActivity.this).edit().putInt(Prefs.K_THRESHOLD, seekBar.getProgress()).apply();
                StudyWebService.applyLive(MainActivity.this);
            }
        });
        final CheckBox cbQuiz = check("自动答题（章节测验 / 弹题）");
        cbQuiz.setChecked(Prefs.autoQuiz(this));
        cbQuiz.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                Prefs.sp(MainActivity.this).edit().putBoolean(Prefs.K_AUTO_QUIZ, isChecked).apply();
                StudyWebService.applyLive(MainActivity.this);
            }
        });
        final CheckBox cbSubmit = check("达到门槛后自动提交");
        cbSubmit.setChecked(Prefs.autoSubmit(this));
        cbSubmit.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                Prefs.sp(MainActivity.this).edit().putBoolean(Prefs.K_AUTO_SUBMIT, isChecked).apply();
                StudyWebService.applyLive(MainActivity.this);
            }
        });
        final CheckBox cbJump = check("本节完成后自动切下一节 / 下一章");
        cbJump.setChecked(Prefs.autoJump(this));
        cbJump.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                Prefs.sp(MainActivity.this).edit().putBoolean(Prefs.K_AUTO_JUMP, isChecked).apply();
                StudyWebService.applyLive(MainActivity.this);
            }
        });
        card.addView(cbQuiz);
        card.addView(cbSubmit);
        card.addView(cbJump);
        return scroll;
    }

    private ScrollView pageSpeed() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("倍速", out);
        LinearLayout root = out[0];
        LinearLayout card = card(root);
        TextView hint = text("选择视频播放倍速。默认 1.5×；出现异常时可改回 1× 原速。", 14, MUTED);
        hint.setLineSpacing(0, 1.25f);
        hint.setPadding(0, 0, 0, dp(8));
        card.addView(hint);
        final RadioGroup rg = new RadioGroup(this);
        rg.setOrientation(RadioGroup.VERTICAL);
        String[] texts = {"1× 原速", "1.5×", "2×"};
        int[] vals = {100, 150, 200};
        int current = Prefs.speedPercent(this);
        for (int i = 0; i < texts.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(texts[i]);
            rb.setTextSize(16);
            rb.setTextColor(INK);
            rb.setTag(vals[i]);
            rb.setMinHeight(dp(48));
            rb.setPadding(dp(2), dp(6), dp(12), dp(6));
            rb.setButtonTintList(ColorStateList.valueOf(BLUE));
            if (vals[i] == current) rb.setChecked(true);
            rg.addView(rb);
        }
        rg.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(RadioGroup group, int checkedId) {
                View v = group.findViewById(checkedId);
                if (v != null && v.getTag() instanceof Integer) {
                    Prefs.sp(MainActivity.this).edit().putInt(Prefs.K_SPEED, (Integer) v.getTag()).apply();
                    StudyWebService.applyLive(MainActivity.this);
                }
            }
        });
        card.addView(rg);
        return scroll;
    }

    private ScrollView pageApiSource() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("答题源", out);
        LinearLayout root = out[0];
        LinearLayout card = card(root);
        TextView hint = text("章节测验/弹题由 AI 作答并返回置信度。当前只开放自带 API Key（OpenAI 兼容接口）。", 14, MUTED);
        hint.setLineSpacing(0, 1.25f);
        hint.setPadding(0, 0, 0, dp(8));
        card.addView(hint);
        RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(RadioGroup.VERTICAL);
        RadioButton rbByok = new RadioButton(this);
        rbByok.setText("自己的 API Key");
        rbByok.setTextSize(16);
        rbByok.setTextColor(INK);
        rbByok.setChecked(true);
        rbByok.setMinHeight(dp(48));
        rbByok.setPadding(dp(2), dp(6), dp(12), dp(6));
        rbByok.setButtonTintList(ColorStateList.valueOf(BLUE));
        modes.addView(rbByok);
        RadioButton rbManagedClosed = new RadioButton(this);
        rbManagedClosed.setText("托管额度（付费）（暂未开放）");
        rbManagedClosed.setTextSize(16);
        rbManagedClosed.setTextColor(MUTED);
        rbManagedClosed.setMinHeight(dp(48));
        rbManagedClosed.setPadding(dp(2), dp(6), dp(12), dp(6));
        rbManagedClosed.setButtonTintList(ColorStateList.valueOf(BLUE));
        rbManagedClosed.setEnabled(false);
        rbManagedClosed.setAlpha(0.45f);
        modes.addView(rbManagedClosed);
        card.addView(modes);
        final EditText etBase = edit("接口地址，如 https://api.deepseek.com/v1", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText etModel = edit("模型名，如 deepseek-flash", InputType.TYPE_CLASS_TEXT);
        final EditText etKey = edit("API Key", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etBase.setText(Prefs.apiBase(this));
        etModel.setText(Prefs.apiModel(this));
        etKey.setText(Prefs.apiKey(this));
        card.addView(etBase);
        card.addView(etModel);
        card.addView(etKey);
        Button save = button("保存答题源", true);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        saveLp.topMargin = dp(6);
        card.addView(save, saveLp);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.sp(MainActivity.this).edit()
                        .putString(Prefs.K_API_BASE, etBase.getText().toString().trim())
                        .putString(Prefs.K_API_MODEL, etModel.getText().toString().trim())
                        .apply();
                boolean keySaved = Prefs.saveApiKey(MainActivity.this, etKey.getText().toString());
                StudyWebService.applyLive(MainActivity.this);
                toast(keySaved ? "答题源已保存" : "API Key 安全存储不可用，未保存");
            }
        });
        return scroll;
    }

    private ScrollView pageLogs() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("运行日志", out);
        LinearLayout root = out[0];
        LinearLayout card = card(root);
        List<String> logs = StudyState.logs();
        int from = Math.max(0, logs.size() - 60);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < logs.size(); i++) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(logs.get(i));
        }
        TextView logView = text(sb.length() == 0 ? "暂无日志" : sb.toString(), 12, LOG_TEXT);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setLineSpacing(0, 1.25f);
        logView.setTextIsSelectable(true);
        card.addView(logView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private ScrollView pageGradient() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("渐变皮肤", out);
        LinearLayout root = out[0];
        LinearLayout card = card(root);
        TextView hintText = text("渐变只用在顶栏这一处，界面其余保持安静。文字会自动用深色保证清晰。", 14, MUTED);
        hintText.setLineSpacing(0, 1.3f);
        hintText.setPadding(0, 0, 0, dp(10));
        card.addView(hintText);
        final String chosen = Prefs.gradientId(this);
        addGradientRow(card, "不使用（纯色主题）", Gradients.NONE_ID, 0, 0, Gradients.NONE_ID.equals(chosen));
        for (int i = 0; i < Gradients.ALL.length; i++) {
            final Gradients.Gradient g = Gradients.ALL[i];
            addGradientRow(card, g.name, g.id, g.start, g.end, g.id.equals(chosen));
        }
        return scroll;
    }

    private void addGradientRow(LinearLayout card, String label, final String id,
                                int start, int end, boolean isCurrent) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                new ColorDrawable(Color.TRANSPARENT), null));
        View band = new View(this);
        if (start != 0) {
            band.setBackground(UiMotion.linearGradient(start, end, dp(8)));
        } else {
            band.setBackground(round(SURFACE, 8, STROKE));
        }
        row.addView(band, new LinearLayout.LayoutParams(dp(64), dp(30)));
        TextView tv = text(label + (isCurrent ? "  ✓" : ""), 16, isCurrent ? BLUE : INK);
        tv.setPadding(dp(14), 0, 0, 0);
        if (isCurrent) tv.setTypeface(Typeface.DEFAULT_BOLD);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setContentDescription("渐变 " + label + (isCurrent ? "，当前使用" : ""));
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (isCurrent) return;
                Prefs.saveGradientId(MainActivity.this, id);
                recreate();
            }
        });
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private ScrollView pageTheme() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("主题配色", out);
        LinearLayout root = out[0];
        LinearLayout card = card(root);
        TextView hintText = text("选一套配色，界面会立即换成新样式；深浅模式跟随系统。", 14, MUTED);
        hintText.setLineSpacing(0, 1.3f);
        hintText.setPadding(0, 0, 0, dp(10));
        card.addView(hintText);
        final String chosen = Prefs.themeId(this);
        for (int i = 0; i < Themes.ALL.length; i++) {
            final Themes.Theme theme = Themes.ALL[i];
            Themes.Palette prev = theme.of(darkMode);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(52));
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            row.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                    new ColorDrawable(Color.TRANSPARENT), null));
            LinearLayout swatches = new LinearLayout(this);
            swatches.setOrientation(LinearLayout.HORIZONTAL);
            int[] colors = {prev.accent, prev.bg, prev.softBg};
            for (int k = 0; k < colors.length; k++) {
                View sw = new View(this);
                sw.setBackground(round(colors[k], 6, STROKE));
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(dp(22), dp(22));
                if (k > 0) swLp.leftMargin = dp(4);
                swatches.addView(sw, swLp);
            }
            row.addView(swatches);
            TextView label = text(theme.name + (theme.id.equals(chosen) ? "  ✓" : ""), 16,
                    theme.id.equals(chosen) ? BLUE : INK);
            label.setPadding(dp(12), 0, 0, 0);
            if (theme.id.equals(chosen)) label.setTypeface(Typeface.DEFAULT_BOLD);
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setContentDescription("主题 " + theme.name + (theme.id.equals(chosen) ? "，当前使用" : ""));
            final boolean isCurrent = theme.id.equals(chosen);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (isCurrent) return;
                    Prefs.saveThemeId(MainActivity.this, theme.id);
                    recreate();
                }
            });
            card.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return scroll;
    }

    private ScrollView pageAbout() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("关于我们", out);
        LinearLayout root = out[0];

        // 版本与公告板块：当前版本号 + 本次更新公告
        LinearLayout verCard = card(root);
        verCard.addView(cardTitle("版本信息"));
        TextView verLabel = text("当前版本", 13, MUTED);
        verLabel.setPadding(0, dp(2), 0, dp(2));
        verCard.addView(verLabel);
        TextView verValue = text("v" + versionName(), 22, NAVY);
        verValue.setTypeface(Typeface.DEFAULT_BOLD);
        verValue.setPadding(0, 0, 0, dp(10));
        verCard.addView(verValue);
        View sep = new View(this);
        sep.setBackgroundColor(STROKE);
        verCard.addView(sep, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        TextView noteLabel = text("更新公告", 13, MUTED);
        noteLabel.setPadding(0, dp(10), 0, dp(4));
        verCard.addView(noteLabel);
        TextView noteBody = text(UPDATE_NOTE, 16, INK);
        noteBody.setLineSpacing(0, 1.35f);
        verCard.addView(noteBody);

        LinearLayout card = card(root);
        TextView msg = text("网课小鲸鱼（StudyWhaleV2）是一款基于 MIT 协议开源的全离线现代 WebUI 学习辅助工具。应用不含任何第三方中转服务器，AI API Key 仅通过 Android Keystore 加密存储于本机。遇到问题或建议请统一在 GitHub Issues 中反馈。", 16, INK);
        msg.setLineSpacing(0, 1.45f);
        msg.setPadding(0, 0, 0, dp(18));
        msg.setTextIsSelectable(true);
        card.addView(msg);
        Button go = button("前往 GitHub Issues", true);
        card.addView(go, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openFeedbackIssues();
            }
        });
        return scroll;
    }

    /** 设置总页：头像设置 + 所有设置入口（每一项仍打开自己的独立页面）。 */
    private ScrollView pageSettings() {
        LinearLayout[] out = new LinearLayout[1];
        ScrollView scroll = settingsScroll("设置", out);
        LinearLayout root = out[0];

        // 头像卡：预览 + 更换 + 恢复默认
        LinearLayout avatarCard = card(root);
        LinearLayout avatarRow = new LinearLayout(this);
        avatarRow.setOrientation(LinearLayout.HORIZONTAL);
        avatarRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView preview = new ImageView(this);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setImageBitmap(avatarBitmap(dp(56)));
        preview.setContentDescription("当前头像");
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        pLp.rightMargin = dp(14);
        avatarRow.addView(preview, pLp);
        LinearLayout avCol = new LinearLayout(this);
        avCol.setOrientation(LinearLayout.VERTICAL);
        // 用户编码 + 改名入口
        LinearLayout nameRow = new LinearLayout(this);
        nameRow.setOrientation(LinearLayout.HORIZONTAL);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        // 改过名就显示用户自己填的名字；没改过才显示默认的「大肥鱼」
        // 后面跟一个空格 + #编码：编码字号是名字的一半、颜色更浅，与名字同一基线
        final String curName = Prefs.userName(this);
        String shownName = curName.isEmpty() ? "大肥鱼" : curName;
        String codePart = " #" + Prefs.userCode(this);
        String titleText = shownName + codePart;
        SpannableString titleSpan = new SpannableString(titleText);
        int codeStart = shownName.length();
        titleSpan.setSpan(new RelativeSizeSpan(0.5f), codeStart, titleText.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        titleSpan.setSpan(new ForegroundColorSpan(MUTED), codeStart, titleText.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        TextView avTitle = text("", 16, NAVY);
        avTitle.setTypeface(Typeface.DEFAULT_BOLD);
        avTitle.setText(titleSpan);
        nameRow.addView(avTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView rename = text("改名", 14, BLUE);
        rename.setTypeface(Typeface.DEFAULT_BOLD);
        rename.setPadding(dp(8), dp(2), dp(2), dp(2));
        rename.setClickable(true);
        rename.setContentDescription("修改用户名称");
        rename.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                new ColorDrawable(Color.TRANSPARENT), null));
        rename.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showRenameDialog(); }
        });
        nameRow.addView(rename);
        avCol.addView(nameRow);
        TextView avSub = text("如果我们有机会引入Ai Chat，它会按照你填写的名字称呼你", 13, MUTED);
        avSub.setLineSpacing(0, 1.25f);
        avSub.setPadding(0, dp(4), 0, 0);
        avCol.addView(avSub);
        avatarRow.addView(avCol, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        avatarCard.addView(avatarRow);

        LinearLayout avBtns = new LinearLayout(this);
        avBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button change = button("更换头像", true);
        Button reset = button("恢复默认", false);
        avBtns.addView(change, weightParams());
        avBtns.addView(reset, weightParams());
        LinearLayout.LayoutParams avbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        avbLp.topMargin = dp(12);
        avatarCard.addView(avBtns, avbLp);
        change.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickAvatar(); }
        });
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                AvatarStore.clear(MainActivity.this);
                openSettingsPage(SET_HOME);
            }
        });

        LinearLayout listCard = card(root);
        addSettingsRow(listCard, "保活权限", new Runnable() { @Override public void run() { openSettingsPage(SET_PERMISSION); } });
        addSettingsRow(listCard, "答题与门槛", new Runnable() { @Override public void run() { openSettingsPage(SET_THRESHOLD); } });
        addSettingsRow(listCard, "倍速", new Runnable() { @Override public void run() { openSettingsPage(SET_SPEED); } });
        addSettingsRow(listCard, "主题配色", new Runnable() { @Override public void run() { openSettingsPage(SET_THEME); } });
        addSettingsRow(listCard, "渐变皮肤", new Runnable() { @Override public void run() { openSettingsPage(SET_GRADIENT); } });
        addSettingsRow(listCard, "答题源", new Runnable() { @Override public void run() { openSettingsPage(SET_API); } });
        addSettingsRow(listCard, "反馈 BUG", new Runnable() { @Override public void run() { openSettingsPage(SET_FEEDBACK); } });
        addSettingsRow(listCard, "运行日志", new Runnable() { @Override public void run() { openSettingsPage(SET_LOGS); } });
        addSettingsRow(listCard, "关于我们", new Runnable() { @Override public void run() { openSettingsPage(SET_ABOUT); } });
        final CheckBox haptics = new CheckBox(this);
        haptics.setText("轻触反馈");
        haptics.setTextSize(16);
        haptics.setTextColor(INK);
        haptics.setButtonTintList(ColorStateList.valueOf(BLUE));
        haptics.setMinHeight(dp(48));
        haptics.setChecked(Prefs.hapticsEnabled(this));
        haptics.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                Prefs.saveHaptics(MainActivity.this, on);
                if (on) Haptics.tap(MainActivity.this);
            }
        });
        listCard.addView(haptics, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private void addSettingsRow(LinearLayout panel, String label, final Runnable action) {
        TextView row = text(label, 16, INK);
        row.setMinHeight(dp(48));
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(4), 0, dp(4), 0);
        row.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                new ColorDrawable(Color.TRANSPARENT), null));
        row.setClickable(true);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { action.run(); }
        });
        panel.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    /** 改名：弹出输入框，保存后 AI Chat 按这个名字称呼用户。 */
    private void showRenameDialog() {
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout card = dialogCard();

        TextView title = text("改名", 20, NAVY);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER_HORIZONTAL);
        title.setPadding(0, 0, 0, dp(4));
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        card.addView(title);

        TextView hint = text("填写想让 AI 称呼你的名字", 14, MUTED);
        hint.setGravity(Gravity.CENTER_HORIZONTAL);
        hint.setLineSpacing(0, 1.25f);
        hint.setPadding(0, 0, 0, dp(14));
        card.addView(hint);

        final EditText input = edit("填写想让 AI 称呼你的名字", InputType.TYPE_CLASS_TEXT);
        input.setText(Prefs.userName(this));
        input.setSelection(input.getText().length());
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        input.setHint("比如：小鲸鱼");
        input.setTextSize(17);
        input.setMinHeight(dp(52));
        input.setGravity(Gravity.CENTER);
        input.setBackground(round(INPUT_BG, 14, INPUT_STROKE));
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button cancel = button("取消", false);
        Button save = button("保存", true);
        row.addView(cancel, weightParams());
        row.addView(save, weightParams());
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(12);
        card.addView(row, rowLp);

        final Runnable doSave = new Runnable() {
            @Override public void run() {
                Prefs.saveUserName(MainActivity.this, input.getText().toString());
                toast("已保存");
                try { dialog.dismiss(); } catch (Throwable ignored) {}
                if (currentSettings == SET_HOME) openSettingsPage(SET_HOME);
            }
        };
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dialog.dismiss(); }
        });
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doSave.run(); }
        });
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    doSave.run();
                    return true;
                }
                return false;
            }
        });
        showCardDialog(dialog, dialogRoot(card));
        input.requestFocus();
        Window win = dialog.getWindow();
        if (win != null) {
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
    }

    /** 打开系统相册选头像。 */
    private void pickAvatar() {
        try {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(i, "选择头像"), REQ_PICK_AVATAR);
        } catch (Throwable t) {
            toast("无法打开相册");
        }
    }

    /** 打开一个设置独立页面（整页替换 pageContainer，不弹 Dialog）。 */
    private void openSettingsPage(int kind) {
        if (currentSettings < 0) settingsReturnPage = currentPage;
        currentSettings = kind;
        ScrollView page;
        switch (kind) {
            case SET_HOME: page = pageSettings(); break;
            case SET_PERMISSION: page = pagePermission(); break;
            case SET_THRESHOLD: page = pageThreshold(); break;
            case SET_SPEED: page = pageSpeed(); break;
            case SET_THEME: page = pageTheme(); break;
            case SET_GRADIENT: page = pageGradient(); break;
            case SET_API: page = pageApiSource(); break;
            case SET_FEEDBACK: page = pageFeedback(); break;
            case SET_LOGS: page = pageLogs(); break;
            case SET_ABOUT: page = pageAbout(); break;
            default: page = null; break;
        }
        if (page != null) swapPage(page);
        updateRailSelection();
    }

    /** 设置内返回：子页回设置总页，设置总页再返回原来的主页面。 */
    private void backFromSettings() {
        if (currentSettings > SET_HOME) {
            openSettingsPage(SET_HOME);
        } else {
            showPage(settingsReturnPage);
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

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

    /** 只把右侧两角做成圆角（Claude 式左侧抽屉面板）。 */
    private GradientDrawable roundRight(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        float r = dp(radiusDp);
        g.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        return g;
    }

    private LinearLayout card(LinearLayout root) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(18), dp(18), dp(18), dp(18));
        c.setBackground(round(SURFACE, 20, STROKE));
        c.setElevation(darkMode ? 0f : dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        root.addView(c, lp);
        return c;
    }

    private TextView cardTitle(String s) {
        TextView tv = text(s, 18, NAVY);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(-0.02f);
        tv.setPadding(0, 0, 0, dp(10));
        return tv;
    }

    private CheckBox check(String s) {
        CheckBox cb = new CheckBox(this);
        cb.setText(s);
        cb.setTextSize(16);
        cb.setTextColor(INK);
        cb.setMinHeight(dp(48));
        cb.setPadding(0, dp(6), 0, dp(6));
        cb.setButtonTintList(ColorStateList.valueOf(BLUE));
        return cb;
    }

    private EditText edit(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setSingleLine(true);
        et.setInputType(inputType);
        et.setTextSize(16);
        et.setTextColor(INK);
        et.setHintTextColor(HINT);
        et.setBackground(round(INPUT_BG, 14, INPUT_STROKE));
        et.setMinHeight(dp(48));
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        et.setLayoutParams(lp);
        return et;
    }

    private Button button(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setLetterSpacing(0.01f);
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
        // 主操作按钮松手回弹（果冻感）+ 轻触反馈；次级按钮保持普通缓出
        UiMotion.pressBounce(b, primary, primary);
        return b;
    }

    private LinearLayout.LayoutParams weightParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(4), 0, dp(4), dp(8));
        return lp;
    }

    private void setEnabledVisual(Button b, boolean enabled) {
        if (b == null) return;
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.38f);
    }

    /** 开始按钮的可用性闸门（选好课程/章节后才放开）；运行中一律可点停止。 */
    private boolean startGateEnabled = false;
    private boolean startShownAsStop = false;

    private void setStartEnabled(boolean enabled) {
        startGateEnabled = enabled;
        applyStartStopVisual();
    }

    /** 每秒刷新：后台服务运行状态变化时切换按钮文案与样式。 */
    private void refreshStartStopButton() {
        if (btnStart == null) return;
        if (StudyState.serviceRunning != startShownAsStop) applyStartStopVisual();
    }

    /** 一个按钮两种状态：运行中=「停止刷课」（次级样式），停止时=「开始刷课」（主按钮）。 */
    private void applyStartStopVisual() {
        if (btnStart == null) return;
        boolean running = StudyState.serviceRunning;
        startShownAsStop = running;
        btnStart.setText(running ? "停止刷课" : "开始刷课");
        boolean enabled = running || startGateEnabled;
        btnStart.setEnabled(enabled);
        btnStart.setAlpha(enabled ? 1f : 0.38f);
        if (running) {
            btnStart.setTextColor(SOFT_TEXT);
            btnStart.setBackground(new RippleDrawable(ColorStateList.valueOf(RIPPLE),
                    round(SOFT_BG, 14, SOFT_STROKE), round(0xFFFFFFFF, 14, 0)));
        } else {
            btnStart.setTextColor(ON_PRIMARY);
            btnStart.setBackground(new RippleDrawable(ColorStateList.valueOf(darkMode ? 0x5506122B : 0x40FFFFFF),
                    round(BLUE, 14, 0), round(0xFFFFFFFF, 14, 0)));
        }
    }

    private void confirmLogout() {
        new AlertDialog.Builder(this)
                .setTitle("退出并重新登录？")
                .setMessage("会停止后台刷课，并清除本机保存的学习通登录态。")
                .setNegativeButton("取消", null)
                .setPositiveButton("退出登录", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        resetLogin();
                    }
                })
                .show();
    }

    // ---------------------------------------------------------------- 登录 WebView

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void configureLoginWebView() {
        loginWebView.setBackgroundColor(Color.WHITE);
        WebSettings ws = loginWebView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        ws.setGeolocationEnabled(false);
        ws.setSaveFormData(false);
        ws.setSafeBrowsingEnabled(true);
        WebView.setWebContentsDebuggingEnabled(false);
        ws.setUserAgentString(StudyWebService.DESKTOP_UA);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setAllowFileAccess(false);
        ws.setJavaScriptCanOpenWindowsAutomatically(false);
        ws.setSupportMultipleWindows(false);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(loginWebView, true);
        loginBridgeToken = NetGuard.newToken();
        loginWebView.addJavascriptInterface(new LoginBridge(), "AndroidBridge");
        loginWebView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (url == null) return;
                if (isLoginUrl(url) && loggedIn) {
                    loggedIn = false;
                    loginWebView.setVisibility(View.VISIBLE);
                    tvLoginHint.setVisibility(View.VISIBLE);
                    tvLoginStatus.setText("登录状态已失效，请重新扫码登录");
                    StudyState.needLogin = true;
                    StudyState.log("学习通登录已失效，请重新扫码");
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
                if (url == null) return;
                if (isLoginUrl(url)) {
                    if (!loggedIn) {
                        loginWebView.setVisibility(View.VISIBLE);
                        tvLoginHint.setVisibility(View.VISIBLE);
                        tvLoginStatus.setText("请用学习通 App 扫一扫下方二维码登录");
                    }
                    return;
                }
                if (!url.contains("chaoxing.com")) return;
                if (!hasSessionCookie()) return;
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
                        Course c = pendingChapterCourse;
                        pendingChapterCourse = null;
                        runFetchChapters(c);
                    } else if (!fetchingCourses) {
                        runFetchCourses();
                    }
                }
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return true;
                return !NetGuard.isTrustedWebUrl(request.getUrl().toString());
            }

            @Override
            public void onReceivedSslError(WebView view, android.webkit.SslErrorHandler handler,
                                           android.net.http.SslError error) {
                // 证书异常一律拒绝，不提供"继续访问"的入口
                if (handler != null) handler.cancel();
            }
        });
        loginWebView.setWebChromeClient(new WebChromeClient());
    }

    /**
     * JS 桥：所有方法都要求本次注入的一次性令牌，并在 UI 线程复核当前页面必须是学习通 https 页面。
     * 旧的无令牌方法（onCourses/onChapters/onEncResult）已删除，注入页面之外的脚本无法调用。
     */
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

        @JavascriptInterface
        public void onCoursesRaw(final String token, final String json) {
            verifyThen(token, new Runnable() {
                @Override public void run() { handleCourses(json); }
            });
        }

        @JavascriptInterface
        public void onChaptersRaw(final String token, final String json) {
            verifyThen(token, new Runnable() {
                @Override public void run() { handleChapters(json); }
            });
        }

        @JavascriptInterface
        public void onEncResultRaw(final String token, final String json) {
            verifyThen(token, new Runnable() {
                @Override public void run() { handleEncResult(json); }
            });
        }
    }

    /** 把桥调用包进闭包：令牌只在闭包内可见，页面自己的脚本读不到。 */
    private String wrapLoginBridgeJs(String body) {
        StringBuilder sb = new StringBuilder();
        sb.append("(function(){var __t=").append(JSONObject.quote(loginBridgeToken));
        sb.append(";var __wb=function(k,j){try{if(k==='onCourses')AndroidBridge.onCoursesRaw(__t,j);")
                .append("else if(k==='onChapters')AndroidBridge.onChaptersRaw(__t,j);}catch(e){}};");
        sb.append(body).append("\n})();");
        return sb.toString();
    }

    private boolean isLoginUrl(String url) {
        if (url == null) return false;
        return url.contains("passport2.chaoxing.com") || url.contains("passport.chaoxing.com")
                || url.contains("sso.chaoxing.com") || url.contains("/login?fid=");
    }

    private boolean hasSessionCookie() {
        String[] probes = {
                "https://mooc2-ans.chaoxing.com",
                "https://i.chaoxing.com",
                "https://passport2.chaoxing.com"
        };
        CookieManager cm = CookieManager.getInstance();
        for (String p : probes) {
            try {
                String c = cm.getCookie(p);
                if (c != null && (c.contains("_uid=") || c.contains("UID=") || c.contains("uf="))) return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    private static String safePath(String url) {
        try {
            Uri u = Uri.parse(url);
            String q = u.getQuery();
            return (u.getHost() == null ? "" : u.getHost()) + (u.getPath() == null ? "" : u.getPath())
                    + (q != null && !q.isEmpty() ? "?" + (q.length() > 80 ? q.substring(0, 80) + "…" : q) : "");
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 章节列表页没带 enc 时，加载课程入口页，在页面里找 studentstudy 链接和 enc 参数。
     * 结果通过 LoginBridge.onEncResult 回到 handleEncResult()。
     */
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
            @Override
            public void run() {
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
            @Override
            public void run() {
                if (awaitingEntryForEnc && selectedCourse != null && selectedCourse.key().equals(key)) {
                    awaitingEntryForEnc = false;
                    StudyState.log("课程入口页提取 enc 超时");
                    if (startChapter != null) setStartEnabled(true);
                    if (!chapterSummaryText.isEmpty()) tvChapterHint.setText(chapterSummaryText + " · 未获取到 enc");
                }
            }
        }, 12000);
    }

    private void handleEncResult(String json) {
        try {
            JSONObject o = new JSONObject(json);
            if (selectedCourse == null || !selectedCourse.key().equals(entryEncCourseKey)) return;
            if (o.has("error")) {
                StudyState.log("课程入口页提取 enc 异常：" + o.optString("error", ""));
            } else {
                String enc = o.optString("enc", "").trim();
                String entry = o.optString("entry", "").trim();
                if (!enc.isEmpty()) {
                    chapterEnc = enc;
                    chapterEncFor = "";
                }
                if (!entry.isEmpty() && entry.contains("enc=")) {
                    chapterEntryHref = entry;
                    if (chapterEnc.isEmpty()) {
                        String e2 = Uri.parse(entry).getQueryParameter("enc");
                        if (e2 != null) {
                            chapterEnc = e2;
                            chapterEncFor = "";
                        }
                    }
                } else if (!entry.isEmpty() && (chapterEntryHref == null || chapterEntryHref.isEmpty())) {
                    chapterEntryHref = entry;
                }
                boolean ok = !chapterEnc.isEmpty()
                        || CardsEnc.hasEnc(chapterEntryHref);
                StudyState.log("课程入口页提取 enc：" + (ok ? "已获取" : "未获取")
                        + " | links=" + o.optInt("links", 0)
                        + " | title=" + o.optString("title", "")
                        + " | url=" + safePath(o.optString("url", "")));
                if (selectedCourse != null && startChapter != null) {
                    setStartEnabled(true);
                    if (!chapterSummaryText.isEmpty()) tvChapterHint.setText(chapterSummaryText + (ok ? "" : " · 未获取到 enc"));
                }
            }
        } catch (Throwable t) {
            StudyState.log("课程入口页提取 enc 解析失败：" + t.getClass().getSimpleName());
        }
    }

    private void startLoginFlow() {
        if (hasSessionCookie()) {
            loggedIn = true;
            loginWebView.setVisibility(View.GONE);
            tvLoginHint.setVisibility(View.GONE);
            tvLoginStatus.setText("检测到本机已保存的学习通登录态，正在读取课程…");
            StudyState.needLogin = false;
            loadCourseBase();
        } else {
            loadLoginPage();
        }
    }

    private void loadLoginPage() {
        loggedIn = false;
        loginWebView.setVisibility(View.VISIBLE);
        tvLoginHint.setVisibility(View.VISIBLE);
        tvLoginStatus.setText("正在加载学习通登录页…");
        loginWebView.loadUrl(LOGIN_URL);
    }

    private void onLoggedIn() {
        if (loggedIn) return;
        loggedIn = true;
        StudyState.needLogin = false;
        StudyState.lastError = "";
        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
        tvLoginStatus.setText("已登录学习通，正在读取课程列表…");
        loginWebView.setVisibility(View.GONE);
        tvLoginHint.setVisibility(View.GONE);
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
            tvCourseHint.setText("正在重新连接学习通，马上读取课程…");
            loadCourseBase();
        } else {
            runFetchCourses();
        }
    }

    private void resetLogin() {
        try {
            startService(new Intent(this, StudyWebService.class).setAction(StudyWebService.ACTION_STOP));
        } catch (Throwable ignored) {}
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
        awaitingEntryForEnc = false;
        chapterEntryHref = "";
        chapterEnc = "";
        chapterEncFor = "";
        encReqToken = "";
        autoStartAfterEnc = false;
        courseGroup.removeAllViews();
        tvCourseHint.setText("已退出登录，请重新扫码。");
        tvChapterHint.setText("选择课程后，这里会显示章节数与起始章节。");
        setStartEnabled(false);
        if (pbCourses != null) pbCourses.setVisibility(View.GONE);
        if (pbChapters != null) pbChapters.setVisibility(View.GONE);
        StudyState.needLogin = false;
        StudyState.courseTitle = "";
        StudyState.chapterTitle = "";
        loadLoginPage();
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

    // ---------------------------------------------------------------- 课程 / 章节

    private void runFetchCourses() {
        fetchingCourses = true;
        pbCourses.setVisibility(View.VISIBLE);
        setEnabledVisual(btnFetchCourses, false);
        tvCourseHint.setText("正在读取课程列表…");
        String js = readAsset("fetch_courses.js").replace("AndroidBridge.onCourses(", "__wb('onCourses',");
        loginWebView.evaluateJavascript(wrapLoginBridgeJs(js), null);
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (fetchingCourses) {
                    fetchingCourses = false;
                    pbCourses.setVisibility(View.GONE);
                    setEnabledVisual(btnFetchCourses, true);
                    tvCourseHint.setText("读取课程超时，请点「重新读取课程」再试");
                    tvLoginStatus.setText("已登录 · 课程读取超时");
                }
            }
        }, 25000);
    }

    private void handleCourses(String json) {
        fetchingCourses = false;
        pbCourses.setVisibility(View.GONE);
        setEnabledVisual(btnFetchCourses, true);
        if (json == null) return;
        try {
            String t = json.trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                if (o.has("error")) {
                    String em = o.optString("error");
                    tvCourseHint.setText("读取课程失败：" + em);
                    tvLoginStatus.setText("已登录 · 课程读取失败");
                    return;
                }
            }
            JSONArray arr = new JSONArray(t);
            List<Course> list = new ArrayList<Course>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Course c = new Course();
                c.title = o.optString("title", "").trim();
                c.teacher = o.optString("teacher", "").trim();
                c.courseId = o.optString("courseId", "").trim();
                c.clazzId = o.optString("clazzId", "").trim();
                c.cpi = o.optString("cpi", "").trim();
                c.entryHref = o.optString("href", "").trim();
                if (!c.courseId.isEmpty() && !c.clazzId.isEmpty()) list.add(c);
            }
            if (list.isEmpty()) {
                courses.clear();
                courseGroup.removeAllViews();
                selectedCourse = null;
                chapters.clear();
                startChapter = null;
                setStartEnabled(false);
                tvCourseHint.setText("没有读到课程：可能账号没有课程、登录已失效，或页面结构有变化。可点「退出 / 重新登录」后再试。");
                tvLoginStatus.setText("已登录 · 未读到课程");
                return;
            }
            courses.clear();
            courses.addAll(list);
            populateCourses();
            tvLoginStatus.setText("已登录 · 已读到 " + courses.size() + " 门课程");
            StudyState.log("读取到 " + courses.size() + " 门课程");
        } catch (Exception e) {
            tvCourseHint.setText("课程列表解析失败：" + e.getClass().getSimpleName());
            tvLoginStatus.setText("已登录 · 课程解析失败");
        }
    }

    private void populateCourses() {
        courseGroup.removeAllViews();
        selectedCourse = null;
        chapters.clear();
        startChapter = null;
        chapterSummaryText = "";
        awaitingEntryForEnc = false;
        chapterEntryHref = "";
        chapterEnc = "";
        chapterEncFor = "";
        encReqToken = "";
        autoStartAfterEnc = false;
        setStartEnabled(false);
        tvChapterHint.setText("选择课程后，这里会显示章节数与起始章节。");
        for (int i = 0; i < courses.size(); i++) {
            Course c = courses.get(i);
            RadioButton rb = new RadioButton(this);
            rb.setId(View.generateViewId());
            String label = c.title;
            if (!c.teacher.isEmpty()) label += "\n" + c.teacher;
            rb.setText(label);
            rb.setTextSize(16);
            rb.setTextColor(INK);
            rb.setLineSpacing(0, 1.2f);
            rb.setMinHeight(dp(48));
            rb.setPadding(dp(2), dp(8), dp(2), dp(8));
            rb.setButtonTintList(ColorStateList.valueOf(BLUE));
            rb.setTag(Integer.valueOf(i));
            courseGroup.addView(rb, new RadioGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        tvCourseHint.setText("共 " + courses.size() + " 门课程，点选要刷的那一门。");
    }

    private void fetchChapters(Course c) {
        if (c == null) return;
        pbChapters.setVisibility(View.VISIBLE);
        String u = loginWebView.getUrl();
        if (u == null || !u.contains("mooc2-ans.chaoxing.com")) {
            pendingChapterCourse = c;
            tvChapterHint.setText("正在重新连接学习通，马上读取章节…");
            loadCourseBase();
            return;
        }
        runFetchChapters(c);
    }

    private void runFetchChapters(Course c) {
        if (c == null) return;
        chapterRequestCourseKey = c.key();
        chapterEntryHref = "";
        chapterEnc = "";
        chapterEncFor = "";
        encReqToken = "";
        autoStartAfterEnc = false;
        chapterSummaryText = "";
        awaitingEntryForEnc = false;
        chapters = new ArrayList<Chapter>();
        startChapter = null;
        setStartEnabled(false);
        pbChapters.setVisibility(View.VISIBLE);
        tvChapterHint.setText("正在读取《" + c.title + "》的章节…");
        String js = readAsset("fetch_chapters.js").replace("AndroidBridge.onChapters(", "__wb('onChapters',");
        js = js.replace("__COURSEID__", jsEscape(c.courseId))
                .replace("__CLAZZID__", jsEscape(c.clazzId))
                .replace("__CPI__", jsEscape(c.cpi));
        loginWebView.evaluateJavascript(wrapLoginBridgeJs(js), null);
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (selectedCourse != null && startChapter == null && chapters.isEmpty()
                        && tvChapterHint.getText().toString().contains("正在读取")) {
                    pbChapters.setVisibility(View.GONE);
                    tvChapterHint.setText("读取章节超时，请重新点选课程或重试");
                }
            }
        }, 25000);
    }

    private static String jsEscape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "").replace("\r", "");
    }

    private void handleChapters(String json) {
        if (selectedCourse == null) return;
        if (!selectedCourse.key().equals(chapterRequestCourseKey)) return;
        pbChapters.setVisibility(View.GONE);
        if (json == null) return;
        try {
            JSONObject root = new JSONObject(json.trim());
            if (root.has("error")) {
                tvChapterHint.setText("读取章节失败：" + root.optString("error"));
                return;
            }
            chapterEntryHref = root.optString("entry_href", "").trim();
            chapterEnc = root.optString("enc", "").trim();
            chapterEncFor = "";
            JSONArray arr = root.optJSONArray("points");
            List<Chapter> list = new ArrayList<Chapter>();
            int finished = 0;
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    Chapter ch = new Chapter();
                    ch.id = o.optString("id", "").trim();
                    ch.title = o.optString("title", "").trim();
                    ch.href = o.optString("href", "").trim();
                    ch.finished = o.optBoolean("finished", false);
                    ch.unlock = o.optBoolean("unlock", false);
                    if (ch.id.isEmpty()) continue;
                    if (ch.finished) finished++;
                    list.add(ch);
                }
            }
            chapters = list;
            startChapter = null;
            for (Chapter ch : chapters) {
                if (!ch.finished && !ch.unlock) {
                    startChapter = ch;
                    break;
                }
            }
            chapterSummaryText = "";
            if (chapters.isEmpty()) {
                tvChapterHint.setText("没有读到章节：可能登录已失效或页面结构有变化。");
                setStartEnabled(false);
            } else if (startChapter != null) {
                chapterSummaryText = "共 " + chapters.size() + " 节 · 已完成 " + finished
                        + " 节 · 将从《" + (startChapter.title.isEmpty() ? startChapter.id : startChapter.title)
                        + "》开始";
                tvChapterHint.setText(chapterSummaryText);
                StudyState.log("读取章节完成：共 " + chapters.size() + " 节，已完成 " + finished + " 节");
                boolean hasEnc = !chapterEnc.isEmpty()
                        || CardsEnc.hasEnc(chapterEntryHref)
                        || CardsEnc.hasEnc(startChapter.href);
                if (hasEnc) {
                    setStartEnabled(true);
                    StudyState.log("章节入口 enc：已获取");
                } else {
                    // 章节列表 HTML 里已经没有 enc 了：改从 knowledge/cards 页面内联的
                    // var _from = 'xxx_<enc>' 取（这是 2026 版真正下发 enc 的地方）。
                    setStartEnabled(false);
                    tvChapterHint.setText(chapterSummaryText + " · 正在获取学习凭据 enc…");
                    StudyState.log("章节入口 enc：未获取，改从 knowledge/cards 补取（章节 " + startChapter.id + "）");
                    fetchEncFromCards(selectedCourse, startChapter.id, false);
                }
            } else if (finished >= chapters.size()) {
                tvChapterHint.setText("共 " + chapters.size() + " 节，全部已完成 ✓");
                setStartEnabled(false);
            } else {
                tvChapterHint.setText("共 " + chapters.size() + " 节，已完成 " + finished
                        + " 节，但未完成的章节处于锁定状态，暂无可开始的章节");
                setStartEnabled(false);
            }
        } catch (Exception e) {
            pbChapters.setVisibility(View.GONE);
            tvChapterHint.setText("章节解析失败：" + e.getClass().getSimpleName());
        }
    }

    // ---------------------------------------------------------------- 后台刷课

    /**
     * 2026 版学习通：studentstudy 必须带 enc，否则只回「温馨提示：enc 校验失败」。
     * enc 在 knowledge/cards 页面内联的 var _from = 'xxx_<enc>' 里，用 WebView 的
     * 登录 Cookie 原生请求后解析；取不到再回退旧的课程入口页抓链接。
     */
    private void fetchEncFromCards(final Course c, final String chapterId, final boolean autoStart) {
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
        final String ua = StudyWebService.DESKTOP_UA;
        StudyState.log("正在获取章节 enc：GET knowledge/cards（chapterId=" + chapterId
                + "，登录 Cookie " + (cookieHeader.isEmpty() ? "缺失" : "已带上") + "）");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final CardsEnc.FetchResult r = CardsEnc.fetch(c.courseId, c.clazzId, chapterId, c.cpi,
                        cookieHeader, ua);
                final String enc = r.ok ? CardsEnc.extractEnc(r.body) : "";
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (!token.equals(encReqToken)) return;
                        if (selectedCourse == null || !selectedCourse.key().equals(c.key())) return;
                        if (startChapter == null || !chapterId.equals(startChapter.id)) return;
                        if (!enc.isEmpty()) {
                            chapterEnc = enc;
                            chapterEncFor = chapterId;
                            StudyState.log("章节 enc：已获取（knowledge/cards，HTTP " + r.status
                                    + "，长度 " + enc.length() + "）");
                            if (autoStartAfterEnc) {
                                autoStartAfterEnc = false;
                                startStudy();
                            } else {
                                setStartEnabled(true);
                                if (!chapterSummaryText.isEmpty()) tvChapterHint.setText(chapterSummaryText);
                            }
                            return;
                        }
                        StudyState.log("knowledge/cards 未取到 enc：" + r.describeFailure());
                        boolean wasAutoStart = autoStartAfterEnc;
                        autoStartAfterEnc = false;
                        if (!wasAutoStart && selectedCourse.entryHref != null && !selectedCourse.entryHref.isEmpty()) {
                            // 兜底：旧办法，从课程入口页 HTML 里找带 enc 的章节链接
                            awaitingEntryForEnc = true;
                            entryEncCourseKey = selectedCourse.key();
                            setStartEnabled(false);
                            tvChapterHint.setText(chapterSummaryText + " · 正在从课程入口页获取学习凭据…");
                            StudyState.log("改用课程入口页提取 enc：" + safePath(selectedCourse.entryHref));
                            if (NetGuard.isTrustedWebUrl(selectedCourse.entryHref)) {
                                loginWebView.loadUrl(selectedCourse.entryHref);
                            } else {
                                awaitingEntryForEnc = false;
                                StudyState.log("课程入口链接不在可信学习通域名内，已忽略");
                                setStartEnabled(true);
                            }
                        } else {
                            setStartEnabled(true);
                            if (!chapterSummaryText.isEmpty()) {
                                tvChapterHint.setText(chapterSummaryText + (wasAutoStart
                                        ? " · 获取 enc 失败，点开始重试"
                                        : " · 暂未取到 enc，点开始会重试"));
                            }
                        }
                    }
                });
            }
        }, "whale-enc").start();
    }

    private void startStudy() {
        if (selectedCourse == null) {
            toast("请先选择一门课程");
            return;
        }
        if (startChapter == null) {
            toast("当前没有可开始的章节");
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("后台刷课需要「悬浮窗权限」，请先开启");
            openOverlaySettings();
            return;
        }
        if (!hasSessionCookie()) {
            toast("学习通登录已失效，请重新扫码");
            loadLoginPage();
            return;
        }
        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
        String chapterTitle = startChapter.title.isEmpty() ? startChapter.id : startChapter.title;
        String url = buildStudyUrl(selectedCourse, startChapter);
        if (!CardsEnc.hasEnc(url)) {
            // 选课时没取到（或旧链接里没有）enc：点开始先补取，成功回调里自动继续启动
            setStartEnabled(false);
            if (!chapterSummaryText.isEmpty()) tvChapterHint.setText(chapterSummaryText + " · 正在获取学习凭据 enc…");
            StudyState.log("学习入口缺少 enc，先向 knowledge/cards 补取再启动…");
            fetchEncFromCards(selectedCourse, startChapter.id, true);
            return;
        }
        boolean fromCards = chapterEncFor != null && chapterEncFor.equals(startChapter.id);
        StudyState.log("学习入口 enc：有（" + (fromCards ? "knowledge/cards" : "链接自带") + "）");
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
        toast("后台刷课已启动，可把本 App 切到后台或锁屏");
    }

    private String buildStudyUrl(Course c, Chapter ch) {
        String url = "";
        String id = ch.id == null ? "" : ch.id;
        boolean forThisChapter = chapterEnc != null && !chapterEnc.isEmpty()
                && chapterEncFor != null && chapterEncFor.equals(id);
        if (forThisChapter) {
            // 与 knowledge/cards 同源取到的 enc 配套：用已验证的 mooc1 标准章节地址，
            // 不再沿用章节列表里的旧模板（它可能没有 enc，或带的是别的章节的 enc）。
            return "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=" + Uri.encode(id)
                    + "&courseId=" + Uri.encode(c.courseId)
                    + "&clazzid=" + Uri.encode(c.clazzId)
                    + "&cpi=" + Uri.encode(c.cpi)
                    + "&enc=" + Uri.encode(chapterEnc)
                    + "&mooc2=1";
        }
        if (ch.href != null && !ch.href.isEmpty() && ch.href.contains("studentstudy")) {
            url = ch.href;
            url = url.replaceAll("([?&]chapterId=)\\d+", "$1" + id);
        } else if (chapterEntryHref != null && !chapterEntryHref.isEmpty()) {
            url = chapterEntryHref;
            if (url.contains("chapterId=")) {
                url = url.replaceAll("([?&]chapterId=)\\d+", "$1" + id);
            } else if (url.contains("knowledgeid=")) {
                url = url.replaceAll("([?&]knowledgeid=)\\d+", "$1" + id);
            } else {
                url += (url.contains("?") ? "&" : "?") + "chapterId=" + Uri.encode(id);
            }
        }
        if (url.isEmpty()) {
            url = "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId="
                    + Uri.encode(id) + "&courseId=" + Uri.encode(c.courseId)
                    + "&clazzid=" + Uri.encode(c.clazzId)
                    + "&cpi=" + Uri.encode(c.cpi);
        }
        if (chapterEnc != null && !chapterEnc.isEmpty()) {
            if (!CardsEnc.hasEnc(url)) url = CardsEnc.setEnc(url, chapterEnc);
        }
        if (!url.contains("mooc2=1")) {
            url += (url.contains("?") ? "&" : "?") + "mooc2=1";
        }
        if (url.startsWith("http://")) url = "https://" + url.substring(7);
        return url;
    }

    private void stopStudy() {
        try {
            startService(new Intent(this, StudyWebService.class).setAction(StudyWebService.ACTION_STOP));
        } catch (Throwable ignored) {}
        StudyState.log("已请求停止后台刷课");
        toast("已停止后台刷课");
    }

    // ---------------------------------------------------------------- 设置 / 权限

    private void openOverlaySettings() {
        if (Settings.canDrawOverlays(this)) {
            toast("悬浮窗权限已开启");
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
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
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception ignored) {
                toast("请手动在电池设置里允许本应用后台运行");
            }
        }
    }

    private void refreshUi() {
        refreshStartStopButton();
        UiMotion.textPulse(tvStatus, StudyState.summaryFull());
        if (pbVideo != null) {
            if (StudyState.serviceRunning && StudyState.videoDur > 0) {
                int pct = StudyState.videoPercent >= 0 ? StudyState.videoPercent
                        : (int) Math.round(StudyState.videoCur * 100.0 / StudyState.videoDur);
                pct = Math.max(0, Math.min(100, pct));
                pbVideo.setVisibility(View.VISIBLE);
                UiMotion.progressTo(pbVideo, pct);
                pbVideo.setContentDescription("视频观看进度 " + pct + "%");
            } else {
                pbVideo.setVisibility(View.GONE);
            }
        }
        if (StudyState.needLogin && !loggedIn && !isLoginUrl(loginWebView.getUrl())) {
            StudyState.needLogin = false;
            loadLoginPage();
        }
        syncModernShell();
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (blocked) return;
        maybeShowDisclaimer();
        refreshUi();
        if (currentPage == PAGE_FISH) refreshFishPage();
        if (currentPage == PAGE_DASH) refreshDashPage();
        ui.removeCallbacks(uiTick);
        ui.post(uiTick);
    }

    @Override
    protected void onPause() {
        if (blocked) { super.onPause(); return; }
        ui.removeCallbacks(uiTick);
        super.onPause();
    }

    /** 返回键：抽屉开着先关抽屉；在摸鱼日历/仪表盘先回主页；主页再按才退出。 */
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
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_AVATAR && resultCode == RESULT_OK && data != null && data.getData() != null) {
            boolean ok = AvatarStore.saveFromUri(this, data.getData());
            toast(ok ? "头像已更新" : "头像设置失败");
            if (ok && currentSettings == SET_HOME) openSettingsPage(SET_HOME);
        }
    }

    @Override
    protected void onDestroy() {
        if (blocked) { super.onDestroy(); return; }
        ui.removeCallbacksAndMessages(null);
        if (modernShell != null) modernShell.destroy();
        super.onDestroy();
    }
}
