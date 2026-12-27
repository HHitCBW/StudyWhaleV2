package com.whale.studyhelper;

import android.content.Context;
import android.os.PowerManager;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.Calendar;
import java.util.List;

/**
 * 现代 WebUI 桥接协调器：独立负责状态快照序列化（Native -> Web）与前端动作分发（Web -> Native），
 * 使 MainActivity 无需关心 JSON 协议细节。
 */
final class ModernUiBridge {
    private ModernUiBridge() {}

    interface Host {
        boolean isLoggedIn();
        List<ChaoxingModels.Course> getCourses();
        ChaoxingModels.Course getSelectedCourse();
        String getChapterSummary();
        String getChapterHint();
        String getVersionName();
        void onOpenLogin();
        void onFetchCourses();
        void onSelectCourse(int idx);
        void onToggleStudy();
        void onThemeChanged();
        void onOpenOverlay();
        void onOpenBattery();
        void onLogout();
        void onFeedback();
        void onCopyText(String label, String text);
        void onToast(String msg);
    }

    static void dispatchAction(Context ctx, Host host, String action, String arg) {
        if (ctx == null || host == null || action == null) return;
        if ("openLogin".equals(action)) {
            host.onOpenLogin();
        } else if ("fetchCourses".equals(action)) {
            host.onFetchCourses();
        } else if ("selectCourse".equals(action)) {
            try {
                host.onSelectCourse(Integer.parseInt(arg));
            } catch (Throwable ignored) {}
        } else if ("toggleStudy".equals(action)) {
            host.onToggleStudy();
        } else if ("setTheme".equals(action) && arg != null && !arg.isEmpty()) {
            Prefs.saveThemeId(ctx, arg);
            host.onThemeChanged();
        } else if ("setDark".equals(action) && arg != null && !arg.isEmpty()) {
            Prefs.saveDarkModePref(ctx, arg);
            host.onThemeChanged();
        } else if ("setBool".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                String k = j.optString("key");
                boolean v = j.optBoolean("value");
                if ("autoQuiz".equals(k)) Prefs.sp(ctx).edit().putBoolean(Prefs.K_AUTO_QUIZ, v).apply();
                else if ("autoSubmit".equals(k)) Prefs.sp(ctx).edit().putBoolean(Prefs.K_AUTO_SUBMIT, v).apply();
                else if ("autoJump".equals(k)) Prefs.sp(ctx).edit().putBoolean(Prefs.K_AUTO_JUMP, v).apply();
                else if ("haptics".equals(k)) Prefs.saveHaptics(ctx, v);
                StudyWebService.applyLive(ctx);
            } catch (Throwable ignored) {}
        } else if ("setInt".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                String k = j.optString("key");
                int v = j.optInt("value");
                if ("threshold".equals(k)) {
                    Prefs.sp(ctx).edit().putInt(Prefs.K_THRESHOLD, Math.max(0, Math.min(100, v))).apply();
                } else if ("speed".equals(k)) {
                    Prefs.sp(ctx).edit().putInt(Prefs.K_SPEED, Math.max(100, Math.min(200, v))).apply();
                }
                StudyWebService.applyLive(ctx);
            } catch (Throwable ignored) {}
        } else if ("saveUserName".equals(action)) {
            Prefs.saveUserName(ctx, arg);
            host.onToast("称呼已保存");
        } else if ("ackWelcomeHint".equals(action)) {
            Prefs.markWelcomeHintShown(ctx);
        } else if ("saveApi".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                String base = j.optString("base", "").trim();
                String model = j.optString("model", "").trim();
                String key = j.optString("key", "").trim();
                if (!base.isEmpty()) {
                    URI u = new URI(base);
                    if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) {
                        host.onToast("安全限制：API 接口地址必须为有效的 https:// 地址");
                        return;
                    }
                    Prefs.sp(ctx).edit().putString(Prefs.K_API_BASE, base).apply();
                }
                if (!model.isEmpty()) Prefs.sp(ctx).edit().putString(Prefs.K_API_MODEL, model).apply();
                if (!key.isEmpty()) {
                    boolean ok = Prefs.saveApiKey(ctx, key);
                    host.onToast(ok ? "AI 答题源与加密 Key 已保存" : "Key 加密保存失败");
                } else {
                    host.onToast("AI 接口地址与模型已保存");
                }
                StudyWebService.applyLive(ctx);
            } catch (Throwable t) {
                host.onToast("API 接口地址格式无效，请填写完整的 https:// 地址");
            }
        } else if ("clearApiKey".equals(action)) {
            Prefs.saveApiKey(ctx, "");
            StudyWebService.applyLive(ctx);
            host.onToast("已清除保存的 API Key");
        } else if ("openOverlay".equals(action)) {
            host.onOpenOverlay();
        } else if ("openBattery".equals(action)) {
            host.onOpenBattery();
        } else if ("logout".equals(action)) {
            host.onLogout();
        } else if ("feedback".equals(action)) {
            host.onFeedback();
        } else if ("copyLogs".equals(action)) {
            List<String> logList = StudyState.logs();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < logList.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(logList.get(i));
            }
            host.onCopyText("运行日志", sb.length() == 0 ? "暂无运行日志" : sb.toString());
        }
    }

    static JSONObject buildStateJson(Context ctx, boolean darkMode, Host host) {
        try {
            JSONObject o = new JSONObject();
            o.put("theme", Prefs.themeId(ctx));
            o.put("dark", darkMode);
            o.put("running", StudyState.serviceRunning);
            o.put("loggedIn", host.isLoggedIn());

            ChaoxingModels.Course sel = host.getSelectedCourse();
            String summary = host.getChapterSummary();
            String courseTxt = sel != null
                    ? (sel.title + (summary.isEmpty() ? "" : " · " + summary))
                    : (host.isLoggedIn() ? "已登录 · 请在下方选择课程" : "尚未登录 · 请点击「扫码登录」");
            o.put("course", courseTxt);
            o.put("chapterHint", host.getChapterHint());
            o.put("courseTitle", StudyState.courseTitle != null && !StudyState.courseTitle.isEmpty()
                    ? StudyState.courseTitle : (sel != null ? sel.title : ""));
            o.put("chapterTitle", StudyState.chapterTitle != null ? StudyState.chapterTitle : "");

            List<ChaoxingModels.Course> courses = host.getCourses();
            JSONArray cArr = new JSONArray();
            int selIdx = -1;
            for (int i = 0; i < courses.size(); i++) {
                ChaoxingModels.Course c = courses.get(i);
                JSONObject co = new JSONObject();
                co.put("title", c.title);
                co.put("teacher", c.teacher);
                cArr.put(co);
                if (sel != null && sel.key().equals(c.key())) selIdx = i;
            }
            o.put("courses", cArr);
            o.put("selectedCourseIdx", selIdx);

            int pct = 0;
            if (StudyState.serviceRunning && StudyState.videoDur > 0) {
                pct = StudyState.videoPercent >= 0 ? StudyState.videoPercent
                        : (int) Math.round(StudyState.videoCur * 100.0 / StudyState.videoDur);
            }
            o.put("progress", Math.max(0, Math.min(100, pct)));
            o.put("speed", Prefs.speedPercent(ctx));
            o.put("version", host.getVersionName());
            o.put("device", StudyState.deviceLine != null ? StudyState.deviceLine : "Android");

            List<String> logList = StudyState.logs();
            StringBuilder logSb = new StringBuilder();
            int startIdx = Math.max(0, logList.size() - 20);
            for (int i = startIdx; i < logList.size(); i++) {
                if (logSb.length() > 0) logSb.append('\n');
                logSb.append(logList.get(i));
            }
            o.put("logs", logSb.length() == 0 ? "暂无运行日志" : logSb.toString());

            long nowMs = System.currentTimeMillis();
            FishLog fl = Prefs.fishLog(ctx);
            o.put("openDays", fl.openedDays());
            o.put("totalMin", fl.totalMinutes());
            o.put("todayMin", fl.minutesOf(nowMs));
            int[] wk = fl.lastNDaysMinutes(nowMs, 7);
            JSONArray wArr = new JSONArray();
            for (int v : wk) wArr.put(v);
            o.put("weekMin", wArr);

            Calendar cal = Calendar.getInstance();
            int yr = cal.get(Calendar.YEAR);
            int mo = cal.get(Calendar.MONTH);
            int todayDay = cal.get(Calendar.DAY_OF_MONTH);
            FishLog.MonthLayout ml = FishLog.monthLayout(yr, mo);
            o.put("monthDays", ml.daysInMonth);
            o.put("monthFirstWeekday", ml.firstWeekday);
            o.put("monthToday", todayDay);
            JSONArray opArr = new JSONArray();
            JSONArray waArr = new JSONArray();
            for (int d = 1; d <= ml.daysInMonth; d++) {
                Calendar dc = Calendar.getInstance();
                dc.set(yr, mo, d, 12, 0, 0);
                long dayMs = dc.getTimeInMillis();
                if (fl.openedOn(dayMs)) opArr.put(d);
                if (fl.watchedOn(dayMs)) waArr.put(d);
            }
            o.put("monthOpened", opArr);
            o.put("monthWatched", waArr);

            o.put("userName", Prefs.userName(ctx));
            o.put("userCode", Prefs.userCode(ctx));
            o.put("firstLaunchHint", !Prefs.welcomeHintShown(ctx) && Prefs.userName(ctx).isEmpty());
            o.put("overlayOk", Settings.canDrawOverlays(ctx));
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            o.put("batteryOk", pm != null && pm.isIgnoringBatteryOptimizations(ctx.getPackageName()));
            o.put("autoQuiz", Prefs.autoQuiz(ctx));
            o.put("autoSubmit", Prefs.autoSubmit(ctx));
            o.put("autoJump", Prefs.autoJump(ctx));
            o.put("haptics", Prefs.hapticsEnabled(ctx));
            o.put("threshold", Prefs.threshold(ctx));
            o.put("apiBase", Prefs.apiBase(ctx));
            o.put("apiModel", Prefs.apiModel(ctx));
            o.put("hasApiKey", !Prefs.apiKey(ctx).isEmpty());
            return o;
        } catch (Throwable t) {
            return null;
        }
    }
}
