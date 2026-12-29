package com.whale.studyhelper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 后台刷课服务的全局状态，通知栏与主界面共用。 */
public final class StudyState {
    public static volatile boolean serviceRunning = false;
    public static volatile boolean needLogin = false;
    public static volatile String courseTitle = "";
    public static volatile String chapterTitle = "";
    public static volatile String status = "待命";
    public static volatile String lastLog = "";
    public static volatile String lastError = "";
    public static volatile String currentUrl = "";
    public static volatile String deviceLine = "";
    public static volatile int videoCur = 0;
    public static volatile int videoDur = 0;
    public static volatile int videoPercent = -1;
    public static volatile boolean videoPaused = true;
    public static volatile long lastLogAt = 0;
    public static volatile long scriptInjectedAt = 0;
    public static volatile String queueProgress = "";
    public static volatile String guardPauseReason = "";
    public static volatile long timerRemainingSec = -1L;
    public static volatile boolean captchaAlert = false;
    public static volatile String captchaDetail = "";
    public static volatile long lastQuizActivityAt = 0L;
    public static volatile String currentCourseKey = "";
    public static volatile String currentChapterId = "";
    public static volatile boolean userPaused = false;
    public static volatile String ddlItemsJson = "[]";
    public static volatile String ddlStatus = "idle"; // idle / loading / ok / error
    public static volatile String ddlError = "";
    public static volatile long ddlLastSyncAt = 0L;
    public static volatile boolean ddlHasMore = false;

    private static final int MAX_LOGS = 80;
    private static final List<String> LOGS = Collections.synchronizedList(new ArrayList<String>());

    private StudyState() {}

    public static void log(String msg, String level) {
        if (msg == null || msg.trim().isEmpty()) return;
        String clean = msg.replaceAll("\\s+", " ").trim();
        if (clean.length() > 220) clean = clean.substring(0, 220) + "…";
        String ts = new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date());
        String line = ts + "  " + clean;
        synchronized (LOGS) {
            LOGS.add(line);
            while (LOGS.size() > MAX_LOGS) LOGS.remove(0);
        }
        lastLog = clean;
        lastLogAt = System.currentTimeMillis();
    }

    public static void log(String msg) {
        log(msg, "info");
    }

    public static List<String> logs() {
        synchronized (LOGS) {
            return new ArrayList<String>(LOGS);
        }
    }

    public static String fmtTime(int sec) {
        if (sec < 0) sec = 0;
        int h = sec / 3600;
        int m = (sec % 3600) / 60;
        int s = sec % 60;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    public static String progressShort() {
        if (videoDur > 0) {
            int pct = (int) Math.round(videoCur * 100.0 / videoDur);
            pct = Math.max(0, Math.min(100, pct));
            return "视频 " + pct + "%（" + fmtTime(videoCur) + "/" + fmtTime(videoDur) + "）"
                    + (videoPaused ? " 暂停" : " 播放中");
        }
        if (!status.isEmpty()) return status;
        return "等待页面就绪";
    }

    public static String notificationText() {
        if (needLogin) return "学习通登录已失效，请回 App 重新扫码";
        String qp = queueProgress == null ? "" : queueProgress;
        if (captchaAlert) {
            String det = captchaDetail == null ? "" : captchaDetail.trim();
            if (det.length() > 28) det = det.substring(0, 28) + "…";
            String base = det.isEmpty() ? "检测到安全验证/滑块，已暂停播放" : "检测到安全验证：" + det;
            return qp.isEmpty() ? base : qp + " · " + base;
        }
        String pause = guardPauseReason == null ? "" : guardPauseReason;
        if (!pause.isEmpty()) {
            return qp.isEmpty() ? pause : qp + " · " + pause;
        }
        if (userPaused) {
            return qp.isEmpty() ? "已手动暂停（点通知栏继续）" : qp + " · 已手动暂停";
        }
        String p = progressShort();
        if (!qp.isEmpty()) p = qp + " · " + p;
        String log = lastLog == null ? "" : lastLog;
        if (log.length() > 34) log = log.substring(0, 34) + "…";
        if (!log.isEmpty()) return p + " · " + log;
        return p;
    }

    public static String summaryFull() {
        StringBuilder sb = new StringBuilder();
        sb.append("后台刷课服务：").append(serviceRunning ? "运行中" : "已停止").append('\n');
        sb.append("登录状态：").append(needLogin ? "登录已失效，请重新扫码" : "已登录（学习通会话保存在本机）").append('\n');
        if (!deviceLine.isEmpty()) sb.append("自适应规则：").append(deviceLine).append('\n');
        String qp = queueProgress == null ? "" : queueProgress;
        if (!qp.isEmpty()) sb.append("队列进度：").append(qp).append('\n');
        if (!courseTitle.isEmpty()) sb.append("课程：").append(courseTitle).append('\n');
        if (!chapterTitle.isEmpty()) sb.append("章节：").append(chapterTitle).append('\n');
        if (captchaAlert) {
            String det = captchaDetail == null ? "" : captchaDetail.trim();
            sb.append("安全告警：检测到安全验证/滑块");
            if (!det.isEmpty()) sb.append("（").append(det).append("）");
            sb.append('\n');
        }
        String pause = guardPauseReason == null ? "" : guardPauseReason;
        if (!pause.isEmpty()) sb.append("护栏暂停：").append(pause).append('\n');
        long rem = timerRemainingSec;
        if (rem >= 0L) {
            sb.append("定时剩余：").append(fmtTime((int) Math.min(Integer.MAX_VALUE, rem))).append('\n');
        }
        if (serviceRunning) {
            sb.append("状态：").append(status).append('\n');
            if (videoDur > 0) sb.append("视频：").append(progressShort()).append('\n');
        }
        if (!lastError.isEmpty()) sb.append("错误：").append(lastError).append('\n');
        sb.append("最近动作：").append(lastLog.isEmpty() ? "无" : lastLog);
        return sb.toString();
    }
}
