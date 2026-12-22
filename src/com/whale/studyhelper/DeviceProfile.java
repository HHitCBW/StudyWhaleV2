package com.whale.studyhelper;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.util.DisplayMetrics;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 机型 / WebView 引擎探测 → 自适应规则集。
 *
 * 说明：学习通网页的 DOM 结构主要由「学习通页面版本 + WebView 内核代际」决定，
 * 与手机品牌没有强绑定。因此这里做两层：
 *   1) 内核代际（WebView 主版本 / Android 版本）→ 真正会改脚本里的等待时长、轮询间隔、
 *      备选按钮文案、备选选择器（legacy / balanced / modern）；
 *   2) 厂商家族（Xiaomi/Huawei/Honor/OPPO/vivo/Samsung…）→ 记入画像与保活提示，
 *      不伪造不存在的选择器。
 * 生成的 rulesJson 在注入脚本前写进 window.__cxRules，脚本里的 R()/ruleNum()/ruleList()
 * 会实时读取这些规则，等价于“按机型自动改表达式”。
 */
public final class DeviceProfile {
    public final String manufacturer;
    public final String brand;
    public final String model;
    public final String androidRelease;
    public final int sdk;
    public final String webviewPackage;
    public final String webviewVersion;
    public final int webviewMajor;
    public final String family;
    public final String engineProfile;
    public final double waitScale;
    public final int pollMs;
    public final String keepAliveHint;
    public final String describe;
    public final String rulesJson;

    private DeviceProfile(String manufacturer, String brand, String model, String androidRelease,
                          int sdk, String webviewPackage, String webviewVersion, int webviewMajor,
                          String family, String engineProfile, double waitScale, int pollMs,
                          String keepAliveHint, String describe, String rulesJson) {
        this.manufacturer = manufacturer;
        this.brand = brand;
        this.model = model;
        this.androidRelease = androidRelease;
        this.sdk = sdk;
        this.webviewPackage = webviewPackage;
        this.webviewVersion = webviewVersion;
        this.webviewMajor = webviewMajor;
        this.family = family;
        this.engineProfile = engineProfile;
        this.waitScale = waitScale;
        this.pollMs = pollMs;
        this.keepAliveHint = keepAliveHint;
        this.describe = describe;
        this.rulesJson = rulesJson;
    }

    public static DeviceProfile detect(Context c) {
        String manufacturer = safe(Build.MANUFACTURER);
        String brand = safe(Build.BRAND);
        String model = safe(Build.MODEL);
        String release = safe(Build.VERSION.RELEASE);
        int sdk = Build.VERSION.SDK_INT;

        String all = (manufacturer + " " + brand + " " + model).toLowerCase(Locale.ROOT);
        String family = "generic";
        String hint = "在系统电池设置里允许本应用后台运行";
        if (all.contains("xiaomi") || all.contains("redmi") || all.contains("poco")) {
            family = "xiaomi";
            hint = "MIUI/HyperOS：请允许自启动，并把省电策略设为「无限制」";
        } else if (all.contains("huawei")) {
            family = "huawei";
            hint = "HarmonyOS/EMUI：请在应用启动管理里关闭自动管理并允许后台活动";
        } else if (all.contains("honor")) {
            family = "honor";
            hint = "MagicOS：请允许自启动、关联启动和后台活动";
        } else if (all.contains("oppo") || all.contains("oneplus") || all.contains("realme")) {
            family = "oppo";
            hint = "ColorOS/realme UI：请在电池设置里允许后台运行并允许自启动";
        } else if (all.contains("vivo") || all.contains("iqoo")) {
            family = "vivo";
            hint = "OriginOS：请在电池/后台耗电管理里选择「允许后台高耗电」";
        } else if (all.contains("samsung")) {
            family = "samsung";
            hint = "One UI：请在电池设置里把本应用移出「休眠的应用」";
        } else if (all.contains("meizu")) {
            family = "meizu";
            hint = "Flyme：请在手机管家后台管理里允许后台运行";
        }

        String wvPkg = "";
        String wvVer = "";
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                PackageInfo pi = WebView.getCurrentWebViewPackage();
                if (pi != null) {
                    wvPkg = pi.packageName == null ? "" : pi.packageName;
                    wvVer = pi.versionName == null ? "" : pi.versionName;
                }
            }
        } catch (Throwable ignored) {}
        int major = 0;
        try {
            Matcher m = Pattern.compile("(\\d+)").matcher(wvVer);
            if (m.find()) major = Integer.parseInt(m.group(1));
        } catch (Throwable ignored) {}

        String engine;
        double waitScale;
        int pollMs;
        if (major > 0 && major < 90) {
            engine = "legacy";
            waitScale = 1.35;
            pollMs = 3500;
        } else if (major == 0) {
            engine = "balanced";
            waitScale = 1.15;
            pollMs = 2800;
        } else {
            engine = "modern";
            waitScale = 1.0;
            pollMs = 2500;
        }

        int wDp = 0, hDp = 0;
        try {
            DisplayMetrics dm = c.getResources().getDisplayMetrics();
            wDp = Math.round(dm.widthPixels / dm.density);
            hDp = Math.round(dm.heightPixels / dm.density);
        } catch (Throwable ignored) {}

        String label = family + "/" + engine + "/wv" + (major > 0 ? String.valueOf(major) : "?");
        String desc = manufacturer + " " + model + " · Android " + release + " (SDK " + sdk + ")"
                + " · WebView " + (wvVer.isEmpty() ? "未知" : wvVer)
                + " · " + wDp + "×" + hDp + "dp → 规则 " + label;

        String rulesJson = buildRules(family, engine, major, waitScale, pollMs, hint);
        return new DeviceProfile(manufacturer, brand, model, release, sdk, wvPkg, wvVer,
                major, family, engine, waitScale, pollMs, hint, desc, rulesJson);
    }

    private static String buildRules(String family, String engine, int major,
                                     double waitScale, int pollMs, String hint) {
        try {
            JSONObject r = new JSONObject();
            r.put("profile", family + "/" + engine + "/wv" + (major > 0 ? major : "?"));
            r.put("deviceFamily", family);
            r.put("engineProfile", engine);
            r.put("webviewMajor", major);
            r.put("waitScale", waitScale);
            r.put("pollMs", pollMs);
            r.put("keepAliveHint", hint);

            // 下面是脚本直接 querySelector / querySelectorAll / getElementById 的表达式
            r.put("chapterFrameSelector", "#iframe, iframe#iframe");
            r.put("jobIconSelector", ".ans-job-icon");
            r.put("nextChapterSelector", ".nextChapter");
            r.put("videoPlayerSelector", "#video_html5_api");
            r.put("audioPlayerSelector", "#audio_html5_api");
            r.put("videoPlayerId", "video_html5_api");
            r.put("audioPlayerId", "audio_html5_api");

            JSONArray extraBtn = new JSONArray();
            extraBtn.put("继续观看");
            extraBtn.put("开始学习");
            extraBtn.put("继续播放");
            extraBtn.put("知道了");
            extraBtn.put("好的");
            if ("legacy".equals(engine)) {
                extraBtn.put("点击继续");
                extraBtn.put("继续学习");
            }
            r.put("extraButtonTexts", extraBtn);

            JSONArray extraSubmit = new JSONArray();
            extraSubmit.put("提交答案");
            extraSubmit.put("完成答题");
            extraSubmit.put("立即交卷");
            if ("legacy".equals(engine)) extraSubmit.put("交卷");
            r.put("extraSubmitTexts", extraSubmit);

            JSONArray extraNext = new JSONArray();
            extraNext.put("下一章");
            extraNext.put("下一节 >");
            extraNext.put("下一节>");
            if ("legacy".equals(engine)) extraNext.put("下一节 ");
            r.put("extraNextTexts", extraNext);

            JSONArray extraQuiz = new JSONArray();
            extraQuiz.put(".el-dialog .TiMu");
            extraQuiz.put(".ans-videoquiz");
            if ("legacy".equals(engine)) extraQuiz.put("#popup .TiMu");
            r.put("extraQuizSelectors", extraQuiz);
            return r.toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    private static String safe(String s) {
        return s == null ? "unknown" : s.trim();
    }
}
