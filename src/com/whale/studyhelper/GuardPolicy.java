package com.whale.studyhelper;

/**
 * 挂机安全护栏纯 Java 决策状态机（仅 Wi-Fi / 低电量自动暂停 / 墙钟定时停止）。
 */
final class GuardPolicy {
    enum Decision {
        RUN,
        PAUSE_NO_WIFI,
        PAUSE_LOW_BATTERY,
        PAUSE_OUTSIDE_WINDOW,
        STOP_TIMER_EXPIRED
    }

    static final class Config {
        boolean wifiOnly;
        int minBatteryPct;
        int timerMinutes;
        boolean quietWindowEnabled;
        int quietStartMin;
        int quietEndMin;

        Config() {}

        Config(boolean wifiOnly, int minBatteryPct, int timerMinutes) {
            this(wifiOnly, minBatteryPct, timerMinutes, false, 23 * 60, 7 * 60);
        }

        Config(boolean wifiOnly, int minBatteryPct, int timerMinutes,
               boolean quietWindowEnabled, int quietStartMin, int quietEndMin) {
            this.wifiOnly = wifiOnly;
            this.minBatteryPct = minBatteryPct;
            this.timerMinutes = timerMinutes;
            this.quietWindowEnabled = quietWindowEnabled;
            this.quietStartMin = clampMinute(quietStartMin);
            this.quietEndMin = clampMinute(quietEndMin);
        }
    }

    static final class Snapshot {
        boolean onWifi;
        int batteryPct;
        boolean isCharging;
        long elapsedSeconds;
        /** 当前本地时间在一天中的分钟数（0..1439），-1 表示未知。 */
        int minuteOfDay = -1;

        Snapshot() {}

        Snapshot(boolean onWifi, int batteryPct, boolean isCharging, long elapsedSeconds) {
            this(onWifi, batteryPct, isCharging, elapsedSeconds, -1);
        }

        Snapshot(boolean onWifi, int batteryPct, boolean isCharging, long elapsedSeconds, int minuteOfDay) {
            this.onWifi = onWifi;
            this.batteryPct = batteryPct;
            this.isCharging = isCharging;
            this.elapsedSeconds = elapsedSeconds;
            this.minuteOfDay = minuteOfDay;
        }
    }

    private GuardPolicy() {}

    static int clampMinute(int m) {
        if (m < 0) return 0;
        if (m >= 1440) return 1439;
        return m;
    }

    /** 判断 minuteOfDay 是否落在允许运行的静默时间窗内（支持跨午夜如 23:00..07:00）。 */
    static boolean isInsideWindow(int minuteOfDay, int startMin, int endMin) {
        if (minuteOfDay < 0 || minuteOfDay >= 1440) return true;
        int s = clampMinute(startMin);
        int e = clampMinute(endMin);
        if (s == e) return true;
        if (s < e) {
            return minuteOfDay >= s && minuteOfDay < e;
        }
        // 跨午夜区间：[start, 1440) U [0, end)
        return minuteOfDay >= s || minuteOfDay < e;
    }

    static String formatMinute(int min) {
        int m = clampMinute(min);
        int h = m / 60;
        int mm = m % 60;
        return (h < 10 ? "0" : "") + h + ":" + (mm < 10 ? "0" : "") + mm;
    }

    /**
     * 按优先级评估当前护栏决策：
     * 1. STOP_TIMER_EXPIRED（墙钟定时即使在暂停期间也会到期）
     * 2. PAUSE_NO_WIFI
     * 3. PAUSE_OUTSIDE_WINDOW（未在静默允许时间窗内）
     * 4. PAUSE_LOW_BATTERY（充电时豁免；电量 &lt; 0 表示未知不误暂停）
     * 5. RUN
     */
    static Decision evaluate(Config cfg, Snapshot snap) {
        if (cfg == null) return Decision.RUN;
        boolean onWifi = snap != null && snap.onWifi;
        int batteryPct = snap == null ? -1 : snap.batteryPct;
        boolean isCharging = snap != null && snap.isCharging;
        long elapsedSeconds = snap == null ? 0L : snap.elapsedSeconds;
        int minuteOfDay = snap == null ? -1 : snap.minuteOfDay;

        if (cfg.timerMinutes > 0 && elapsedSeconds >= cfg.timerMinutes * 60L) {
            return Decision.STOP_TIMER_EXPIRED;
        }
        if (cfg.wifiOnly && !onWifi) {
            return Decision.PAUSE_NO_WIFI;
        }
        if (cfg.quietWindowEnabled && minuteOfDay >= 0
                && !isInsideWindow(minuteOfDay, cfg.quietStartMin, cfg.quietEndMin)) {
            return Decision.PAUSE_OUTSIDE_WINDOW;
        }
        if (cfg.minBatteryPct > 0 && !isCharging && batteryPct >= 0 && batteryPct <= cfg.minBatteryPct) {
            return Decision.PAUSE_LOW_BATTERY;
        }
        return Decision.RUN;
    }

    /** 仅在因“仅 Wi-Fi 护栏”触发暂停时阻断原生网络请求，避免偷跑移动流量。 */
    static boolean shouldBlockNetwork(Decision d) {
        return d == Decision.PAUSE_NO_WIFI;
    }

    /** 返回剩余定时秒数；未启用定时（timerMinutes &lt;= 0）返回 -1。 */
    static long remainingSeconds(Config cfg, long elapsedSeconds) {
        if (cfg == null || cfg.timerMinutes <= 0) return -1L;
        return Math.max(0L, cfg.timerMinutes * 60L - Math.max(0L, elapsedSeconds));
    }

    /** 返回用于前台通知/状态提示的中文原因文案；RUN 返回空串。 */
    static String pauseReasonText(Decision d) {
        if (d == null) return "";
        switch (d) {
            case PAUSE_NO_WIFI:
                return "等待 Wi-Fi 连接（已启用仅 Wi-Fi 护栏）";
            case PAUSE_OUTSIDE_WINDOW:
                return "当前不在静默允许时间窗内，已自动暂停等待";
            case PAUSE_LOW_BATTERY:
                return "电量偏低已暂停（接通电源后自动恢复）";
            case STOP_TIMER_EXPIRED:
                return "定时时长已到";
            case RUN:
            default:
                return "";
        }
    }
}
