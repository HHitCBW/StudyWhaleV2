package com.whale.studyhelper;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 现代 WebUI 桥接协调器：独立负责状态快照序列化（Native -> Web）与前端动作分发（Web -> Native），
 * 使 MainActivity 无需关心 JSON 协议细节。
 */
final class ModernUiBridge {
    private static final int MAX_CACHE_PREVIEW = 50;
    static final int DEFAULT_REVIEW_PAGE_SIZE = 30;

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

        // 两级学习计划
        StudyPlanManager getStudyPlan();
        List<ChaoxingModels.Chapter> getCachedChapters(String courseKey);
        boolean isCourseExpanded(String courseKey);
        boolean isCourseLoading(String courseKey);
        void onToggleCourseSelect(String courseKey);
        void onExpandCourse(String courseKey);
        void onToggleChapterSelect(String courseKey, String chapterId);
        void onSelectAllPendingChapters(String courseKey);
        void onClearCourseChapters(String courseKey);
        void onMoveCourseOrder(String courseKey, int delta);
        void onToggleSequentialUnlock(String courseKey, boolean enabled);
        void onRestartPlanFromTop();
        void onRetryFailedCourses();
        void onDismissRunReport();

        // AI 探测与更新检查
        void onTestAi(String slot, String base, String model, String key);
        void onCheckUpdate();
        void onStartInAppUpdate(String apkUrl, String expectedSha256);
        void onCancelInAppUpdate();
        void onOpenExternalUrl(String url);

        // 题库缓存、待复核队列与安全告警
        ReviewQueueStore.QueryResult getReviewQueryResult();
        String getReviewQuery();
        String getReviewTypeFilter();
        int getReviewLimit();
        void onSetReviewFilter(String query, String typeFilter, int limit);
        List<QuizCacheStore.Entry> getQuizCacheEntries(String query);
        int getQuizCacheCount();
        int getQuizCacheTotalHits();
        String getQuizCacheQuery();
        void onSearchQuizCache(String query);
        void onExportQuizCache();
        void onImportQuizCache();
        void onDeleteQuizCache(String fp);
        void onClearQuizCache();
        void onEditQuizCache(String fp, String answerText);
        void onCommitReviewToCache(String reviewId, String answerText);
        void onSaveReviewNote(String reviewId, String noteText);
        void onResolveReview(String id);
        void onClearReview();
        void onDismissCaptchaAlert();
        void onOpenCaptchaOverlay();

        // v3.1 新增：暂停/继续、DOM 规则、DDL、保活跳转
        void onTogglePauseStudy();
        void onImportDomRules();
        void onResetDomRules();
        void onRefreshDdl();
        void onOpenNotifSettings();
        void onOpenPowerSettings();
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
        } else if ("toggleCourseSelect".equals(action)) {
            host.onToggleCourseSelect(nonNull(arg));
        } else if ("expandCourse".equals(action)) {
            host.onExpandCourse(nonNull(arg));
        } else if ("toggleChapterSelect".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onToggleChapterSelect(j.optString("courseKey", ""), j.optString("chapterId", ""));
            } catch (Throwable ignored) {}
        } else if ("selectAllPendingChapters".equals(action)) {
            host.onSelectAllPendingChapters(nonNull(arg));
        } else if ("clearCourseChapters".equals(action)) {
            host.onClearCourseChapters(nonNull(arg));
        } else if ("moveCourseOrder".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onMoveCourseOrder(j.optString("courseKey", ""), j.optInt("delta", 0));
            } catch (Throwable ignored) {}
        } else if ("toggleSequentialUnlock".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onToggleSequentialUnlock(j.optString("courseKey", ""), j.optBoolean("enabled", false));
            } catch (Throwable ignored) {}
        } else if ("restartPlanFromTop".equals(action)) {
            host.onRestartPlanFromTop();
        } else if ("retryFailedCourses".equals(action)) {
            host.onRetryFailedCourses();
        } else if ("dismissRunReport".equals(action)) {
            host.onDismissRunReport();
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
                else if ("quizCacheEnabled".equals(k)) Prefs.saveQuizCacheEnabled(ctx, v);
                else if ("backupApiEnabled".equals(k)) Prefs.saveApiBackupEnabled(ctx, v);
                else if ("visionApiEnabled".equals(k)) Prefs.saveApiVisionEnabled(ctx, v);
                else if ("hideFinishedCourses".equals(k)) Prefs.saveHideFinishedCourses(ctx, v);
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
        } else if ("setGuard".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                if (j.has("wifiOnly")) Prefs.saveGuardWifiOnly(ctx, j.optBoolean("wifiOnly", false));
                if (j.has("minBattery")) Prefs.saveGuardMinBattery(ctx, j.optInt("minBattery", 0));
                if (j.has("timerMinutes")) Prefs.saveGuardTimerMinutes(ctx, j.optInt("timerMinutes", 0));
                if (j.has("quietEnabled")) Prefs.saveGuardQuietEnabled(ctx, j.optBoolean("quietEnabled", false));
                if (j.has("quietStart")) Prefs.saveGuardQuietStart(ctx, j.optInt("quietStart", 23 * 60));
                if (j.has("quietEnd")) Prefs.saveGuardQuietEnd(ctx, j.optInt("quietEnd", 7 * 60));
            } catch (Throwable ignored) {}
        } else if ("saveCourseOverride".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                String ck = j.optString("courseKey", "");
                int sp = j.optInt("speed", 0);
                Prefs.saveCourseOverride(ctx, ck, sp, -1);
                StudyWebService.applyLive(ctx);
                host.onToast("课程专属倍速已保存");
            } catch (Throwable ignored) {}
        } else if ("saveVisionApi".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                if (j.has("enabled")) Prefs.saveApiVisionEnabled(ctx, j.optBoolean("enabled", false));
                String base = j.optString("base", "").trim();
                String model = j.optString("model", "").trim();
                String key = j.optString("key", "").trim();
                if (!base.isEmpty()) {
                    URI u = new URI(base);
                    if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) {
                        host.onToast("安全限制：视觉 API 地址必须为有效的 https:// 地址");
                        return;
                    }
                    Prefs.sp(ctx).edit().putString(Prefs.K_API_VISION_BASE, base).apply();
                } else if (j.has("base")) {
                    Prefs.sp(ctx).edit().putString(Prefs.K_API_VISION_BASE, "").apply();
                }
                if (j.has("model")) Prefs.sp(ctx).edit().putString(Prefs.K_API_VISION_MODEL, model).apply();
                if (!key.isEmpty()) {
                    boolean ok = Prefs.saveApiVisionKey(ctx, key);
                    host.onToast(ok ? "视觉模型与加密 Key 已保存" : "视觉 Key 加密保存失败");
                } else {
                    host.onToast("视觉模型配置已保存");
                }
                StudyWebService.applyLive(ctx);
            } catch (Throwable t) {
                host.onToast("视觉 API 地址格式无效，请填写完整的 https:// 地址");
            }
        } else if ("clearVisionApiKey".equals(action)) {
            Prefs.saveApiVisionKey(ctx, "");
            StudyWebService.applyLive(ctx);
            host.onToast("已清除保存的视觉模型 Key");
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
                }
                SharedPreferences.Editor ed = Prefs.sp(ctx).edit();
                boolean resetDefault = false;
                if (!base.isEmpty()) {
                    ed.putString(Prefs.K_API_BASE, base);
                } else if (j.has("base")) {
                    ed.remove(Prefs.K_API_BASE);
                    resetDefault = true;
                }
                if (!model.isEmpty()) {
                    ed.putString(Prefs.K_API_MODEL, model);
                } else if (j.has("model")) {
                    ed.remove(Prefs.K_API_MODEL);
                    resetDefault = true;
                }
                ed.apply();
                if (!key.isEmpty()) {
                    boolean ok = Prefs.saveApiKey(ctx, key);
                    host.onToast(ok ? "AI 答题源与加密 Key 已保存" : "Key 加密保存失败");
                } else if (resetDefault) {
                    host.onToast("留空项已恢复默认预设");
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
        } else if ("saveBackupApi".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                if (j.has("enabled")) {
                    Prefs.saveApiBackupEnabled(ctx, j.optBoolean("enabled", false));
                }
                String base = j.optString("base", "").trim();
                String model = j.optString("model", "").trim();
                String key = j.optString("key", "").trim();
                if (!base.isEmpty()) {
                    URI u = new URI(base);
                    if (!"https".equalsIgnoreCase(u.getScheme()) || u.getHost() == null) {
                        host.onToast("安全限制：备用 API 地址必须为有效的 https:// 地址");
                        return;
                    }
                    Prefs.sp(ctx).edit().putString(Prefs.K_API_BACKUP_BASE, base).apply();
                } else if (j.has("base")) {
                    Prefs.sp(ctx).edit().putString(Prefs.K_API_BACKUP_BASE, "").apply();
                }
                if (j.has("model")) {
                    Prefs.sp(ctx).edit().putString(Prefs.K_API_BACKUP_MODEL, model).apply();
                }
                if (!key.isEmpty()) {
                    boolean ok = Prefs.saveApiBackupKey(ctx, key);
                    host.onToast(ok ? "备用 AI 源与加密 Key 已保存" : "备用 Key 加密保存失败");
                } else {
                    host.onToast("备用 AI 源配置已保存");
                }
                StudyWebService.applyLive(ctx);
            } catch (Throwable t) {
                host.onToast("备用 API 地址格式无效，请填写完整的 https:// 地址");
            }
        } else if ("clearBackupApiKey".equals(action)) {
            Prefs.saveApiBackupKey(ctx, "");
            StudyWebService.applyLive(ctx);
            host.onToast("已清除保存的备用 API Key");
        } else if ("testAi".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onTestAi(
                        j.optString("slot", "primary"),
                        j.optString("base", ""),
                        j.optString("model", ""),
                        j.optString("key", "")
                );
            } catch (Throwable ignored) {}
        } else if ("checkUpdate".equals(action)) {
            host.onCheckUpdate();
        } else if ("startInAppUpdate".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onStartInAppUpdate(j.optString("apkUrl", ""), j.optString("apkSha256", ""));
            } catch (Throwable ignored) {}
        } else if ("cancelInAppUpdate".equals(action)) {
            host.onCancelInAppUpdate();
        } else if ("openExternalUrl".equals(action)) {
            host.onOpenExternalUrl(nonNull(arg));
        } else if ("exportQuizCache".equals(action)) {
            host.onExportQuizCache();
        } else if ("importQuizCache".equals(action)) {
            host.onImportQuizCache();
        } else if ("searchQuizCache".equals(action)) {
            host.onSearchQuizCache(nonNull(arg));
        } else if ("deleteQuizCache".equals(action)) {
            host.onDeleteQuizCache(nonNull(arg));
        } else if ("clearQuizCache".equals(action)) {
            host.onClearQuizCache();
        } else if ("resolveReview".equals(action)) {
            host.onResolveReview(nonNull(arg));
        } else if ("clearReview".equals(action)) {
            host.onClearReview();
        } else if ("dismissCaptchaAlert".equals(action)) {
            host.onDismissCaptchaAlert();
        } else if ("openCaptchaOverlay".equals(action)) {
            host.onOpenCaptchaOverlay();
        } else if ("togglePauseStudy".equals(action)) {
            host.onTogglePauseStudy();
        } else if ("editQuizCache".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onEditQuizCache(j.optString("fp", ""), j.optString("answer", ""));
            } catch (Throwable ignored) {}
        } else if ("commitReviewToCache".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onCommitReviewToCache(j.optString("id", ""), j.optString("answer", ""));
            } catch (Throwable ignored) {}
        } else if ("saveReviewNote".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onSaveReviewNote(j.optString("id", ""), j.optString("note", ""));
            } catch (Throwable ignored) {}
        } else if ("setReviewFilter".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onSetReviewFilter(
                        j.optString("query", ""),
                        j.optString("typeFilter", "all"),
                        j.optInt("limit", DEFAULT_REVIEW_PAGE_SIZE)
                );
            } catch (Throwable ignored) {}
        } else if ("importDomRules".equals(action)) {
            host.onImportDomRules();
        } else if ("resetDomRules".equals(action)) {
            host.onResetDomRules();
        } else if ("refreshDdl".equals(action)) {
            host.onRefreshDdl();
        } else if ("openNotifSettings".equals(action)) {
            host.onOpenNotifSettings();
        } else if ("openPowerSettings".equals(action)) {
            host.onOpenPowerSettings();
        } else if ("copyText".equals(action)) {
            try {
                JSONObject j = new JSONObject(arg);
                host.onCopyText(j.optString("label", "文本"), j.optString("text", ""));
            } catch (Throwable ignored) {}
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

            StudyPlanManager plan = host.getStudyPlan();
            if (plan == null) plan = new StudyPlanManager();
            List<StudyPlanManager.CourseSelection> planItems = plan.items();

            ChaoxingModels.Course sel = host.getSelectedCourse();
            String summary = host.getChapterSummary();
            String courseTxt;
            if (StudyState.serviceRunning && !nonNull(StudyState.courseTitle).isEmpty()) {
                courseTxt = StudyState.courseTitle
                        + (nonNull(StudyState.chapterTitle).isEmpty() ? "" : " · " + StudyState.chapterTitle);
            } else if (!plan.isEmpty()) {
                StudyPlanManager.CourseSelection curPlan = plan.current();
                if (curPlan == null && !planItems.isEmpty()) curPlan = planItems.get(0);
                if (plan.size() > 1) {
                    StringBuilder seq = new StringBuilder();
                    int previewN = Math.min(planItems.size(), 3);
                    for (int pi = 0; pi < previewN; pi++) {
                        if (pi > 0) seq.append(" → ");
                        seq.append(nonNull(planItems.get(pi).title));
                    }
                    if (planItems.size() > previewN) seq.append(" …");
                    if (plan.hasStartedProgress() && curPlan != null) {
                        courseTxt = "待续学 " + plan.size() + " 门 · 下一步：" + nonNull(curPlan.title);
                    } else {
                        courseTxt = "本次 " + plan.size() + " 门：" + seq.toString();
                    }
                } else {
                    courseTxt = (curPlan != null ? curPlan.title : "")
                            + (summary.isEmpty() ? " · 已加入学习计划" : " · " + summary);
                }
            } else {
                courseTxt = host.isLoggedIn() ? "已登录 · 请在下方勾选课程或展开章节" : "尚未登录 · 请点击「扫码登录」";
            }
            o.put("course", courseTxt);
            o.put("chapterHint", nonNull(host.getChapterHint()));
            o.put("courseTitle", !nonNull(StudyState.courseTitle).isEmpty()
                    ? StudyState.courseTitle : "");
            o.put("chapterTitle", nonNull(StudyState.chapterTitle));

            // v3 实时队列、护栏与安全验证状态
            o.put("queueProgress", nonNull(StudyState.queueProgress));
            o.put("guardPauseReason", nonNull(StudyState.guardPauseReason));
            o.put("userPaused", StudyState.userPaused);
            o.put("timerRemainingSec", StudyState.timerRemainingSec);
            o.put("captchaAlert", StudyState.captchaAlert);
            o.put("captchaDetail", nonNull(StudyState.captchaDetail));
            o.put("currentCourseKey", nonNull(StudyState.currentCourseKey));
            o.put("currentChapterId", nonNull(StudyState.currentChapterId));
            o.put("hideFinishedCourses", Prefs.hideFinishedCourses(ctx));
            try {
                o.put("courseOverrides", new JSONObject(Prefs.courseOverridesJson(ctx)));
            } catch (Throwable ignored) {
                o.put("courseOverrides", new JSONObject());
            }
            try {
                o.put("ddlItems", new JSONArray(nonNull(StudyState.ddlItemsJson).isEmpty() ? "[]" : StudyState.ddlItemsJson));
            } catch (Throwable ignored) {
                o.put("ddlItems", new JSONArray());
            }
            o.put("ddlStatus", nonNull(StudyState.ddlStatus));
            o.put("ddlError", nonNull(StudyState.ddlError));
            o.put("ddlLastSyncAt", StudyState.ddlLastSyncAt);
            o.put("ddlHasMore", StudyState.ddlHasMore);

            // 上次学习计划运行结果清单（持久化可追溯）
            PlanRunReport lastReport = Prefs.lastRunReport(ctx);
            if (lastReport != null && !lastReport.isEmpty()) {
                try {
                    o.put("lastRunReport", new JSONObject(lastReport.toJson()));
                } catch (Throwable ignored) {
                    o.put("lastRunReport", JSONObject.NULL);
                }
            } else {
                o.put("lastRunReport", JSONObject.NULL);
            }

            // 学习计划摘要
            JSONObject planSummary = new JSONObject();
            planSummary.put("selectedCourseCount", plan.size());
            planSummary.put("currentIndex", plan.currentIndex());
            planSummary.put("hasResumeProgress", plan.hasStartedProgress());
            StudyPlanManager.CourseSelection curSel = plan.current();
            planSummary.put("currentCourseTitle", curSel != null ? nonNull(curSel.title) : "");
            JSONArray orderTitles = new JSONArray();
            for (StudyPlanManager.CourseSelection item : planItems) {
                if (item != null) orderTitles.put(nonNull(item.title));
            }
            planSummary.put("orderTitles", orderTitles);
            o.put("planSummary", planSummary);

            // 两级课程与章节树
            List<ChaoxingModels.Course> courses = host.getCourses();
            if (courses == null) courses = Collections.emptyList();
            JSONArray cArr = new JSONArray();
            int selIdx = -1;
            for (int i = 0; i < courses.size(); i++) {
                ChaoxingModels.Course c = courses.get(i);
                String key = c.key();
                StudyPlanManager.CourseSelection ps = plan.get(key);
                List<ChaoxingModels.Chapter> cached = host.getCachedChapters(key);
                boolean expanded = host.isCourseExpanded(key);
                boolean loading = host.isCourseLoading(key);
                boolean chaptersLoaded = cached != null;

                int orderIdx = -1;
                for (int pi = 0; pi < planItems.size(); pi++) {
                    if (key.equals(planItems.get(pi).courseKey)) {
                        orderIdx = pi;
                        break;
                    }
                }

                boolean hasLocked = false;
                if (cached != null) {
                    for (ChaoxingModels.Chapter ch : cached) {
                        if (ch != null && ch.unlock) {
                            hasLocked = true;
                            break;
                        }
                    }
                }

                JSONObject co = new JSONObject();
                co.put("title", nonNull(c.title));
                co.put("teacher", nonNull(c.teacher));
                co.put("courseKey", key);
                co.put("selected", ps != null);
                co.put("selectionMode", ps != null ? nonNull(ps.selectionMode) : "");
                co.put("checkState", plan.checkStateFor(key, cached));
                co.put("selectedCount", plan.selectedChapterCountFor(key, cached));
                co.put("pendingCount", StudyPlanManager.pendingChapterCount(cached));
                co.put("isFinishedCourse", StudyPlanManager.isCourseFinishedForFilter(ps != null, cached));
                co.put("orderIndex", orderIdx);
                co.put("sequentialUnlock", plan.isSequentialUnlock(key));
                co.put("hasLockedChapters", hasLocked);
                co.put("expanded", expanded);
                co.put("loadingChapters", loading);
                co.put("chaptersLoaded", chaptersLoaded);

                // 仅在展开时附带章节数组，保持每秒同步的状态 JSON 紧凑
                if (expanded && cached != null) {
                    JSONArray chArr = new JSONArray();
                    Set<String> customIds = (ps != null && StudyPlanManager.MODE_CUSTOM.equals(ps.selectionMode))
                            ? ps.selectedChapterIdSet() : Collections.<String>emptySet();
                    boolean allPending = ps != null && StudyPlanManager.MODE_ALL_PENDING.equals(ps.selectionMode);
                    for (ChaoxingModels.Chapter ch : cached) {
                        if (ch == null) continue;
                        boolean chSelected;
                        if (ch.unlock || ps == null) {
                            chSelected = false;
                        } else if (allPending) {
                            chSelected = !ch.finished;
                        } else {
                            chSelected = customIds.contains(ch.id);
                        }
                        JSONObject cho = new JSONObject();
                        cho.put("id", nonNull(ch.id));
                        cho.put("title", nonNull(ch.title));
                        cho.put("finished", ch.finished);
                        cho.put("unlock", ch.unlock);
                        cho.put("selected", chSelected);
                        chArr.put(cho);
                    }
                    co.put("chapters", chArr);
                }

                cArr.put(co);
                if (sel != null && sel.key().equals(key)) selIdx = i;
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
            o.put("version", nonNull(host.getVersionName()));
            o.put("device", !nonNull(StudyState.deviceLine).isEmpty() ? StudyState.deviceLine : "Android");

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
            o.put("powerSaveOn", pm != null && pm.isPowerSaveMode());
            android.app.NotificationManager nm = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            o.put("notifOk", nm == null || nm.areNotificationsEnabled());
            o.put("autoQuiz", Prefs.autoQuiz(ctx));
            o.put("autoSubmit", Prefs.autoSubmit(ctx));
            o.put("autoJump", Prefs.autoJump(ctx));
            o.put("haptics", Prefs.hapticsEnabled(ctx));
            o.put("threshold", Prefs.threshold(ctx));

            // 主 AI 源、备用 AI 源与视觉多模态源（绝不下发明文 Key）
            o.put("apiBase", Prefs.apiBase(ctx));
            o.put("apiModel", Prefs.apiModel(ctx));
            o.put("hasApiKey", Prefs.hasApiKey(ctx));
            o.put("backupApiEnabled", Prefs.apiBackupEnabled(ctx));
            o.put("backupApiBase", Prefs.apiBackupBase(ctx));
            o.put("backupApiModel", Prefs.apiBackupModel(ctx));
            o.put("hasBackupApiKey", Prefs.hasBackupApiKey(ctx));
            o.put("visionApiEnabled", Prefs.apiVisionEnabled(ctx));
            o.put("visionApiBase", Prefs.apiVisionBase(ctx));
            o.put("visionApiModel", Prefs.apiVisionModel(ctx));
            o.put("hasVisionApiKey", Prefs.hasVisionApiKey(ctx));

            // 挂机护栏、静默时间窗、DOM 规则与本地题库开关
            o.put("guardWifiOnly", Prefs.guardWifiOnly(ctx));
            o.put("guardMinBattery", Prefs.guardMinBattery(ctx));
            o.put("guardTimerMinutes", Prefs.guardTimerMinutes(ctx));
            o.put("guardQuietEnabled", Prefs.guardQuietEnabled(ctx));
            o.put("guardQuietStart", Prefs.guardQuietStart(ctx));
            o.put("guardQuietEnd", Prefs.guardQuietEnd(ctx));
            o.put("domRuleCount", DomRuleStore.countRules(Prefs.domRulesJson(ctx)));
            o.put("quizCacheEnabled", Prefs.quizCacheEnabled(ctx));
            o.put("quizCacheTotalHits", host.getQuizCacheTotalHits());

            // 待复核队列（支持全量检索、题型筛选与分页加载更多）
            ReviewQueueStore.QueryResult qr = host.getReviewQueryResult();
            int totalAll = qr != null ? qr.totalAll : 0;
            int totalMatched = qr != null ? qr.totalMatched : 0;
            List<ReviewQueueStore.ReviewItem> reviewItems = (qr != null && qr.items != null)
                    ? qr.items : Collections.<ReviewQueueStore.ReviewItem>emptyList();
            o.put("reviewCount", totalAll);
            o.put("reviewMatchedCount", totalMatched);
            o.put("reviewQuery", nonNull(host.getReviewQuery()));
            o.put("reviewTypeFilter", nonNull(host.getReviewTypeFilter()));
            o.put("reviewLimit", host.getReviewLimit());
            JSONArray rvArr = new JSONArray();
            for (int i = 0; i < reviewItems.size(); i++) {
                ReviewQueueStore.ReviewItem it = reviewItems.get(i);
                if (it == null) continue;
                String semType = QuizCacheStore.mapQuestionType(it.type);
                boolean cacheable = QuizCacheStore.isCacheableType(semType);
                JSONObject ro = new JSONObject();
                ro.put("id", nonNull(it.id));
                ro.put("fp", nonNull(it.fp));
                ro.put("courseTitle", nonNull(it.courseTitle));
                ro.put("chapterTitle", nonNull(it.chapterTitle));
                ro.put("type", nonNull(it.type));
                ro.put("cacheable", cacheable);
                ro.put("stem", nonNull(it.stem));
                JSONArray optArr = new JSONArray();
                if (it.options != null) {
                    for (String opt : it.options) optArr.put(nonNull(opt));
                }
                ro.put("options", optArr);
                ro.put("aiAnswer", nonNull(it.aiAnswer));
                ro.put("userNote", nonNull(it.userNote));
                ro.put("confidence", it.confidence);
                ro.put("reason", nonNull(it.reason));
                ro.put("createdAt", it.createdAt);
                rvArr.put(ro);
            }
            o.put("reviewItems", rvArr);

            // 本地题库检索结果（前 50 条）
            String cacheQuery = nonNull(host.getQuizCacheQuery());
            List<QuizCacheStore.Entry> cacheEntries = host.getQuizCacheEntries(cacheQuery);
            if (cacheEntries == null) cacheEntries = Collections.emptyList();
            o.put("quizCacheCount", host.getQuizCacheCount());
            o.put("quizCacheQuery", cacheQuery);
            JSONArray qcArr = new JSONArray();
            int qcLimit = Math.min(cacheEntries.size(), MAX_CACHE_PREVIEW);
            for (int i = 0; i < qcLimit; i++) {
                QuizCacheStore.Entry e = cacheEntries.get(i);
                if (e == null) continue;
                JSONObject eo = new JSONObject();
                eo.put("fp", nonNull(e.fp));
                eo.put("type", nonNull(e.type));
                eo.put("stem", nonNull(e.stem));
                JSONArray ansArr = new JSONArray();
                if (e.answer != null) {
                    for (String a : e.answer) ansArr.put(nonNull(a));
                }
                eo.put("answer", ansArr);
                eo.put("confidence", e.confidence);
                eo.put("hits", e.hits);
                eo.put("updatedAt", e.updatedAt);
                qcArr.put(eo);
            }
            o.put("quizCacheEntries", qcArr);

            return o;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String nonNull(String s) {
        return s == null ? "" : s;
    }
}
