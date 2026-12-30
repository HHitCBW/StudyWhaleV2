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
    /** 备用 AI 开关、基础地址、模型与 Keystore 加密后的备用 API Key。 */
    public static final String K_API_BACKUP_ENABLED = "api_backup_enabled";
    public static final String K_API_BACKUP_BASE = "api_backup_base";
    public static final String K_API_BACKUP_MODEL = "api_backup_model";
    public static final String K_API_BACKUP_KEY_ENC = "api_backup_key_enc";
    /** 视觉多模态 AI 开关、基础地址、模型与 Keystore 加密后的视觉 API Key（仅图片题路由）。 */
    public static final String K_API_VISION_ENABLED = "api_vision_enabled";
    public static final String K_API_VISION_BASE = "api_vision_base";
    public static final String K_API_VISION_MODEL = "api_vision_model";
    public static final String K_API_VISION_KEY_ENC = "api_vision_key_enc";
    /** 挂机护栏：静默允许时间窗开关及起止分钟数（0..1439）。 */
    public static final String K_GUARD_QUIET_ENABLED = "guard_quiet_enabled";
    public static final String K_GUARD_QUIET_START = "guard_quiet_start";
    public static final String K_GUARD_QUIET_END = "guard_quiet_end";
    /** 课程级策略覆写 JSON（courseKey -> { speed: int(0=默认/100..200), autoSubmit: -1/0/1 }）。 */
    public static final String K_COURSE_OVERRIDES_JSON = "course_overrides_json";
    /** 外置 DOM 选择器规则补丁 JSON（纯字符串选择器映射）。 */
    public static final String K_DOM_RULES_JSON = "dom_rules_json";
    /** 主页课程列表：隐藏已结课/已完成课程。 */
    public static final String K_HIDE_FINISHED_COURSES = "hide_finished_courses";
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
    /** 两级课程/章节学习计划队列 JSON（StudyPlanManager 持久化）。 */
    public static final String K_STUDY_PLAN_JSON = "study_plan_json";
    /** 最近一次学习计划运行结果清单 JSON（PlanRunReport 持久化）。 */
    public static final String K_LAST_RUN_REPORT_JSON = "last_run_report_json";
    /** 挂机护栏：仅在 Wi-Fi 下学习。 */
    public static final String K_GUARD_WIFI_ONLY = "guard_wifi_only";
    /** 挂机护栏：最低电量百分比（0 表示禁用，限制在 0..50）。 */
    public static final String K_GUARD_MIN_BATTERY = "guard_min_battery";
    /** 挂机护栏：定时停止分钟数（0 表示不定时，限制在 0..720）。 */
    public static final String K_GUARD_TIMER_MINUTES = "guard_timer_minutes";
    /** 本地智能题库缓存开关（默认开启）。 */
    public static final String K_QUIZ_CACHE_ENABLED = "quiz_cache_enabled";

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

    /** 读取两级学习计划 JSON 字符串（默认空串）。 */
    public static String studyPlanJson(Context c) {
        String v = sp(c).getString(K_STUDY_PLAN_JSON, "");
        return v == null ? "" : v;
    }

    /** 保存两级学习计划 JSON；空串或 null 时移除键。 */
    public static void saveStudyPlanJson(Context c, String json) {
        if (json == null || json.trim().isEmpty()) {
            sp(c).edit().remove(K_STUDY_PLAN_JSON).apply();
            return;
        }
        sp(c).edit().putString(K_STUDY_PLAN_JSON, json).apply();
    }

    /** 加载并反序列化两级学习计划。 */
    public static StudyPlanManager studyPlan(Context c) {
        return StudyPlanManager.fromJson(studyPlanJson(c));
    }

    /** 序列化并保存两级学习计划；plan 为 null 时移除键。 */
    public static void saveStudyPlan(Context c, StudyPlanManager plan) {
        saveStudyPlanJson(c, plan == null ? "" : plan.toJson());
    }

    /** 读取最近一次计划运行结果清单 JSON（默认空串）。 */
    public static String lastRunReportJson(Context c) {
        String v = sp(c).getString(K_LAST_RUN_REPORT_JSON, "");
        return v == null ? "" : v;
    }

    /** 加载最近一次计划运行结果清单。 */
    public static PlanRunReport lastRunReport(Context c) {
        return PlanRunReport.fromJson(lastRunReportJson(c));
    }

    /** 保存最近一次计划运行结果清单；report 为 null 或空时移除键。 */
    public static void saveLastRunReport(Context c, PlanRunReport report) {
        if (report == null || report.isEmpty()) {
            sp(c).edit().remove(K_LAST_RUN_REPORT_JSON).apply();
            return;
        }
        sp(c).edit().putString(K_LAST_RUN_REPORT_JSON, report.toJson()).apply();
    }

    public static boolean guardWifiOnly(Context c) {
        return sp(c).getBoolean(K_GUARD_WIFI_ONLY, false);
    }

    public static void saveGuardWifiOnly(Context c, boolean on) {
        sp(c).edit().putBoolean(K_GUARD_WIFI_ONLY, on).apply();
    }

    public static int guardMinBattery(Context c) {
        return Math.max(0, Math.min(50, sp(c).getInt(K_GUARD_MIN_BATTERY, 0)));
    }

    public static void saveGuardMinBattery(Context c, int pct) {
        int clamped = Math.max(0, Math.min(50, pct));
        sp(c).edit().putInt(K_GUARD_MIN_BATTERY, clamped).apply();
    }

    public static int guardTimerMinutes(Context c) {
        return Math.max(0, Math.min(720, sp(c).getInt(K_GUARD_TIMER_MINUTES, 0)));
    }

    public static void saveGuardTimerMinutes(Context c, int minutes) {
        int clamped = Math.max(0, Math.min(720, minutes));
        sp(c).edit().putInt(K_GUARD_TIMER_MINUTES, clamped).apply();
    }

    public static boolean guardQuietEnabled(Context c) {
        return sp(c).getBoolean(K_GUARD_QUIET_ENABLED, false);
    }

    public static void saveGuardQuietEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(K_GUARD_QUIET_ENABLED, on).apply();
    }

    public static int guardQuietStart(Context c) {
        return GuardPolicy.clampMinute(sp(c).getInt(K_GUARD_QUIET_START, 23 * 60));
    }

    public static void saveGuardQuietStart(Context c, int min) {
        sp(c).edit().putInt(K_GUARD_QUIET_START, GuardPolicy.clampMinute(min)).apply();
    }

    public static int guardQuietEnd(Context c) {
        return GuardPolicy.clampMinute(sp(c).getInt(K_GUARD_QUIET_END, 7 * 60));
    }

    public static void saveGuardQuietEnd(Context c, int min) {
        sp(c).edit().putInt(K_GUARD_QUIET_END, GuardPolicy.clampMinute(min)).apply();
    }

    public static GuardPolicy.Config guardConfig(Context c) {
        return new GuardPolicy.Config(
                guardWifiOnly(c),
                guardMinBattery(c),
                guardTimerMinutes(c),
                guardQuietEnabled(c),
                guardQuietStart(c),
                guardQuietEnd(c));
    }

    public static boolean hideFinishedCourses(Context c) {
        return sp(c).getBoolean(K_HIDE_FINISHED_COURSES, false);
    }

    public static void saveHideFinishedCourses(Context c, boolean hide) {
        sp(c).edit().putBoolean(K_HIDE_FINISHED_COURSES, hide).apply();
    }

    public static String domRulesJson(Context c) {
        String v = sp(c).getString(K_DOM_RULES_JSON, "");
        return v == null ? "" : v.trim();
    }

    public static void saveDomRulesJson(Context c, String json) {
        if (json == null || json.trim().isEmpty()) {
            sp(c).edit().remove(K_DOM_RULES_JSON).apply();
        } else {
            sp(c).edit().putString(K_DOM_RULES_JSON, json.trim()).apply();
        }
    }

    public static String courseOverridesJson(Context c) {
        String v = sp(c).getString(K_COURSE_OVERRIDES_JSON, "{}");
        return (v == null || v.trim().isEmpty()) ? "{}" : v.trim();
    }

    public static void saveCourseOverride(Context c, String courseKey, int speedPct, int autoSubmitMode) {
        if (courseKey == null || courseKey.trim().isEmpty()) return;
        try {
            JSONObject root = new JSONObject(courseOverridesJson(c));
            // 自动提交统一由设置中的全局开关控制，单课覆写仅保留播放倍速
            if (speedPct < 100 || speedPct > 200) {
                root.remove(courseKey);
            } else {
                JSONObject item = new JSONObject();
                item.put("speed", speedPct);
                root.put(courseKey, item);
            }
            sp(c).edit().putString(K_COURSE_OVERRIDES_JSON, root.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public static JSONObject courseOverrideFor(Context c, String courseKey) {
        if (courseKey == null || courseKey.trim().isEmpty()) return null;
        try {
            JSONObject root = new JSONObject(courseOverridesJson(c));
            return root.optJSONObject(courseKey);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static boolean quizCacheEnabled(Context c) {
        return sp(c).getBoolean(K_QUIZ_CACHE_ENABLED, true);
    }

    public static void saveQuizCacheEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(K_QUIZ_CACHE_ENABLED, on).apply();
    }

    public static String apiBase(Context c) {
        String v = sp(c).getString(K_API_BASE, "https://api.deepseek.com/v1");
        if (v == null || v.trim().isEmpty()) {
            return "https://api.deepseek.com/v1";
        }
        return v.trim();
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
        return AiRouter.buildCompletionsUrl(base);
    }

    public static boolean apiBackupEnabled(Context c) {
        return sp(c).getBoolean(K_API_BACKUP_ENABLED, false);
    }

    public static void saveApiBackupEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(K_API_BACKUP_ENABLED, on).apply();
    }

    public static String apiBackupBase(Context c) {
        String v = sp(c).getString(K_API_BACKUP_BASE, "");
        return v == null ? "" : v.trim();
    }

    public static String apiBackupModel(Context c) {
        String v = sp(c).getString(K_API_BACKUP_MODEL, "");
        return v == null ? "" : v.trim();
    }

    public static String apiBackupUrl(Context c) {
        String base = apiBackupBase(c);
        if (base.isEmpty()) return "";
        return AiRouter.buildCompletionsUrl(base);
    }

    /** 读取备用 AI Key（仅从 Keystore AES-GCM 密文解密，异常或空值返回空串）。 */
    public static String apiBackupKey(Context c) {
        String enc = sp(c).getString(K_API_BACKUP_KEY_ENC, "");
        if (enc == null || enc.isEmpty()) return "";
        try {
            return SecretStore.decrypt(c, enc).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /** 保存备用 AI Key（仅密文落盘；空字符串表示清除）。 */
    public static boolean saveApiBackupKey(Context c, String key) {
        String k = key == null ? "" : key.trim();
        SharedPreferences p = sp(c);
        if (k.isEmpty()) {
            p.edit().remove(K_API_BACKUP_KEY_ENC).apply();
            return true;
        }
        try {
            String e = SecretStore.encrypt(c, k);
            p.edit().putString(K_API_BACKUP_KEY_ENC, e).apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 快速判断主 AI Key 是否已配置（仅查 SharedPreferences 非空，不触发 Keystore 解密 IPC）。 */
    public static boolean hasApiKey(Context c) {
        SharedPreferences p = sp(c);
        String enc = p.getString(K_API_KEY_ENC, "");
        if (enc != null && !enc.trim().isEmpty()) return true;
        String legacy = p.getString(K_API_KEY, "");
        return legacy != null && !legacy.trim().isEmpty();
    }

    /** 快速判断备用 AI Key 是否已配置（仅查 SharedPreferences 密文非空，不触发 Keystore 解密 IPC）。 */
    public static boolean hasBackupApiKey(Context c) {
        String enc = sp(c).getString(K_API_BACKUP_KEY_ENC, "");
        return enc != null && !enc.trim().isEmpty();
    }

    public static boolean hasValidBackupAi(Context c) {
        return apiBackupEnabled(c)
                && apiBackupBase(c).startsWith("https://")
                && !apiBackupModel(c).isEmpty()
                && !apiBackupKey(c).isEmpty();
    }

    public static boolean apiVisionEnabled(Context c) {
        return sp(c).getBoolean(K_API_VISION_ENABLED, false);
    }

    public static void saveApiVisionEnabled(Context c, boolean on) {
        sp(c).edit().putBoolean(K_API_VISION_ENABLED, on).apply();
    }

    public static String apiVisionBase(Context c) {
        String v = sp(c).getString(K_API_VISION_BASE, "");
        return v == null ? "" : v.trim();
    }

    public static String apiVisionModel(Context c) {
        String v = sp(c).getString(K_API_VISION_MODEL, "");
        return v == null ? "" : v.trim();
    }

    public static String apiVisionUrl(Context c) {
        String base = apiVisionBase(c);
        if (base.isEmpty()) return "";
        return AiRouter.buildCompletionsUrl(base);
    }

    public static String apiVisionKey(Context c) {
        String enc = sp(c).getString(K_API_VISION_KEY_ENC, "");
        if (enc == null || enc.isEmpty()) return "";
        try {
            return SecretStore.decrypt(c, enc).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    public static boolean saveApiVisionKey(Context c, String key) {
        String k = key == null ? "" : key.trim();
        SharedPreferences p = sp(c);
        if (k.isEmpty()) {
            p.edit().remove(K_API_VISION_KEY_ENC).apply();
            return true;
        }
        try {
            String e = SecretStore.encrypt(c, k);
            p.edit().putString(K_API_VISION_KEY_ENC, e).apply();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasVisionApiKey(Context c) {
        String enc = sp(c).getString(K_API_VISION_KEY_ENC, "");
        return enc != null && !enc.trim().isEmpty();
    }

    public static boolean hasValidVisionAi(Context c) {
        return apiVisionEnabled(c)
                && apiVisionBase(c).startsWith("https://")
                && !apiVisionModel(c).isEmpty()
                && !apiVisionKey(c).isEmpty();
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
        return scriptConfigJson(c, "");
    }

    /** 支持按 courseKey 应用课程级倍速覆写与外置 DOM 规则补丁的 cxConfig JSON（自动提交统一由全局开关控制）。 */
    public static String scriptConfigJson(Context c, String courseKey) {
        try {
            int effSpeed = speedPercent(c);
            boolean effAutoSubmit = autoSubmit(c);
            JSONObject ov = courseOverrideFor(c, courseKey);
            if (ov != null) {
                int ovSpeed = ov.optInt("speed", 0);
                if (ovSpeed >= 100 && ovSpeed <= 200) effSpeed = ovSpeed;
            }
            JSONObject o = new JSONObject();
            o.put("speed", effSpeed / 100.0);
            o.put("autoVideo", true);
            o.put("autoAudio", true);
            o.put("autoWork", autoQuiz(c));
            o.put("autoSubmit", effAutoSubmit);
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
            o.put("visionEnabled", apiVisionEnabled(c) && hasVisionApiKey(c) && apiVisionBase(c).startsWith("https://") && !apiVisionModel(c).isEmpty());
            o.put("useTiku", false);
            o.put("quizCacheEnabled", quizCacheEnabled(c));
            o.put("reportUrl", "");
            String rulesRaw = domRulesJson(c);
            if (!rulesRaw.isEmpty()) {
                try {
                    o.put("domRules", new JSONObject(rulesRaw));
                } catch (Throwable ignored) {}
            }
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }
}
