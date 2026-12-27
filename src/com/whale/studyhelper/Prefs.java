package com.whale.studyhelper;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/** 与 v1 共用 prefs 文件名和键，升级安装后保留门槛、AI 地址/Key/模型。 */
public final class Prefs {
    public static final String NAME = "study_whale_prefs";
    public static final String K_AUTO_QUIZ = "auto_quiz";
    public static final String K_AUTO_SUBMIT = "auto_submit";
    public static final String K_AUTO_JUMP = "auto_jump";
    public static final String K_THRESHOLD = "threshold";
    public static final String K_API_BASE = "api_base";
    /** 旧版明文存储键：只用于升级时迁移，迁移后立即删除。 */
    public static final String K_API_KEY = "api_key";
    /** Keystore AES-GCM 加密后的 API Key。 */
    public static final String K_API_KEY_ENC = "api_key_enc";
    /** 注入页面的配置里代替真实 Key 的占位符：真实 Key 只在原生 gmXhr 桥里替换。 */
    public static final String AI_KEY_PLACEHOLDER = "__native__";
    public static final String K_API_MODEL = "api_model";
    public static final String K_SPEED = "speed_percent";
    public static final String K_STUDY_URL = "study_url";
    public static final String K_STUDY_COURSE = "study_course";
    public static final String K_STUDY_CHAPTER = "study_chapter";
    /** 用户勾选「下次更新前不再提醒」时记录的 versionCode。 */
    public static final String K_DISCLAIMER_VERSION = "disclaimer_ack_version";
    /** 主题配色 id（见 Themes.ALL），默认 ocean 鲸鱼蓝。 */
    public static final String K_THEME = "theme_id";
    /** 渐变皮肤 id（见 Gradients.ALL），默认 none 不启用。 */
    public static final String K_GRADIENT = "gradient_id";
    public static final String K_HAPTICS = "haptics_enabled";
    /** 用户编码（6 位，首次读取时生成后固定）与用户想被称呼的名字。 */
    public static final String K_USER_CODE = "user_code";
    public static final String K_USER_NAME = "user_name";
    /** 手动深浅模式覆盖：auto / dark / light */
    public static final String K_DARK_MODE = "dark_mode_pref";
    /** 欢迎页“首次启动可在设置页改名”的底部小字提示是否已展示过。 */
    public static final String K_WELCOME_HINT_SHOWN = "welcome_hint_shown";

    private Prefs() {}

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean autoQuiz(Context c) {
        return sp(c).getBoolean(K_AUTO_QUIZ, true);
    }

    public static boolean autoSubmit(Context c) {
        return sp(c).getBoolean(K_AUTO_SUBMIT, true);
    }

    public static boolean autoJump(Context c) {
        return sp(c).getBoolean(K_AUTO_JUMP, true);
    }

    public static int threshold(Context c) {
        return Math.max(0, Math.min(100, sp(c).getInt(K_THRESHOLD, 80)));
    }

    public static int speedPercent(Context c) {
        int v = sp(c).getInt(K_SPEED, 150);
        return Math.max(100, Math.min(200, v));
    }

    public static String themeId(Context c) {
        String v = sp(c).getString(K_THEME, Themes.DEFAULT_ID);
        return v == null || v.trim().isEmpty() ? Themes.DEFAULT_ID : v.trim();
    }

    public static void saveThemeId(Context c, String id) {
        sp(c).edit().putString(K_THEME, id).apply();
    }

    public static String gradientId(Context c) {
        String v = sp(c).getString(K_GRADIENT, Gradients.NONE_ID);
        return v == null ? Gradients.NONE_ID : v.trim();
    }

    public static void saveGradientId(Context c, String id) {
        sp(c).edit().putString(K_GRADIENT, id == null ? Gradients.NONE_ID : id).apply();
    }

    public static boolean hapticsEnabled(Context c) {
        return sp(c).getBoolean(K_HAPTICS, true);
    }

    public static void saveHaptics(Context c, boolean on) {
        sp(c).edit().putBoolean(K_HAPTICS, on).apply();
    }

    /** 用户编码：首次读取时生成并保存（6 位，去掉易混字符），之后保持不变。 */
    public static String userCode(Context c) {
        String v = sp(c).getString(K_USER_CODE, "");
        if (v == null || v.isEmpty()) {
            String chars = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
            java.util.Random r = new java.util.Random();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(chars.charAt(r.nextInt(chars.length())));
            v = sb.toString();
            sp(c).edit().putString(K_USER_CODE, v).apply();
        }
        return v;
    }

    public static String userName(Context c) {
        String v = sp(c).getString(K_USER_NAME, "");
        return v == null ? "" : v.trim();
    }

    public static void saveUserName(Context c, String name) {
        String trimmed = name == null ? "" : name.trim();
        SharedPreferences.Editor ed = sp(c).edit().putString(K_USER_NAME, trimmed);
        if (!trimmed.isEmpty()) ed.putBoolean(K_WELCOME_HINT_SHOWN, true);
        ed.apply();
    }

    public static boolean welcomeHintShown(Context c) {
        return sp(c).getBoolean(K_WELCOME_HINT_SHOWN, false);
    }

    public static void markWelcomeHintShown(Context c) {
        sp(c).edit().putBoolean(K_WELCOME_HINT_SHOWN, true).apply();
    }

    public static String darkModePref(Context c) {
        String v = sp(c).getString(K_DARK_MODE, "auto");
        return v == null ? "auto" : v.trim();
    }

    public static void saveDarkModePref(Context c, String mode) {
        sp(c).edit().putString(K_DARK_MODE, mode == null ? "auto" : mode).apply();
    }

    /** 摸鱼记录 JSON（每日打开 + 看课秒数）。 */
    public static FishLog fishLog(Context c) {
        String raw = sp(c).getString(FishLog.KEY, "");
        return FishLog.fromJson(raw);
    }

    public static void saveFishLog(Context c, FishLog log) {
        if (log == null) return;
        sp(c).edit().putString(FishLog.KEY, log.toJson()).apply();
    }

    public static String apiBase(Context c) {
        String v = sp(c).getString(K_API_BASE, "https://api.deepseek.com/v1");
        return v == null ? "" : v.trim();
    }

    /** 读取 API Key（解密）；若发现旧版明文则先加密迁移再删除明文。 */
    public static String apiKey(Context c) {
        SharedPreferences p = sp(c);
        String enc = p.getString(K_API_KEY_ENC, "");
        if (enc != null && !enc.isEmpty()) {
            try {
                return SecretStore.decrypt(c, enc).trim();
            } catch (Throwable t) {
                return "";
            }
        }
        String legacy = p.getString(K_API_KEY, "");
        legacy = legacy == null ? "" : legacy.trim();
        if (!legacy.isEmpty()) {
            try {
                String e = SecretStore.encrypt(c, legacy);
                p.edit().putString(K_API_KEY_ENC, e).remove(K_API_KEY).apply();
            } catch (Throwable ignored) { /* 迁移失败：下次再试，不丢 Key */ }
        }
        return legacy;
    }

    /** 保存 API Key（仅密文落盘，明文键立即删除）。空字符串表示清除。 */
    public static boolean saveApiKey(Context c, String key) {
        String k = key == null ? "" : key.trim();
        SharedPreferences p = sp(c);
        if (k.isEmpty()) {
            p.edit().remove(K_API_KEY_ENC).remove(K_API_KEY).apply();
            return true;
        }
        try {
            String e = SecretStore.encrypt(c, k);
            p.edit().putString(K_API_KEY_ENC, e).remove(K_API_KEY).apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static String apiModel(Context c) {
        String v = sp(c).getString(K_API_MODEL, "deepseek-flash");
        if (v == null || v.trim().isEmpty()) {
            return "deepseek-flash";
        }
        return v.trim();
    }

    public static String apiUrl(Context c) {
        String base = apiBase(c);
        if (base.isEmpty()) base = "https://api.deepseek.com/v1";
        return base.endsWith("/chat/completions") ? base : base.replaceAll("/+$", "") + "/chat/completions";
    }

    /** 清掉 2.5.x 托管额度遗留的本机缓存（地址/激活码/额度/模式），只保留自带 API Key 配置。 */
    public static void clearManagedCache(Context c) {
        sp(c).edit()
                .remove("api_mode")
                .remove("managed_url")
                .remove("managed_code")
                .remove("managed_active_code")
                .remove("managed_remaining")
                .remove("managed_expires_at")
                .remove("managed_daily_limit")
                .remove("managed_daily_used")
                .apply();
    }

    /** 内嵌刷课脚本读的 cxConfig JSON（localStorage）。 */
    public static String scriptConfigJson(Context c) {
        try {
            JSONObject o = new JSONObject();
            o.put("speed", speedPercent(c) / 100.0);
            o.put("autoVideo", true);
            o.put("autoAudio", true);
            o.put("autoWork", autoQuiz(c));
            o.put("autoSubmit", autoSubmit(c));
            o.put("autoJump", autoJump(c));
            o.put("answerIntervalMin", 0);
            o.put("answerIntervalMax", 0);
            o.put("submitDelayMin", 0);
            o.put("submitDelayMax", 0);
            o.put("minAccuracy", threshold(c) / 100.0);
            o.put("quizDelayMin", 0);
            o.put("quizDelayMax", 0);
            o.put("dailyLimitMinutes", 0);
            o.put("deliberateErrorRate", 0);
            // 2.6.0 起只保留自带 API Key 模式；托管额度暂未开放
            String key = apiKey(c);
            o.put("aiEnabled", !key.isEmpty());
            // 真实 Key 不下发到 WebView / localStorage：只给占位符，原生 gmXhr 桥对配置的 AI 地址临时替换
            o.put("aiKey", key.isEmpty() ? "" : AI_KEY_PLACEHOLDER);
            o.put("aiUrl", apiUrl(c));
            o.put("aiModel", apiModel(c));
            o.put("useTiku", false);
            o.put("reportUrl", "");
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }
}
