package com.whale.studyhelper;

import android.content.Context;

import java.lang.reflect.Method;

/** GuardPolicy 与 Prefs 护栏配置纯 JVM 单元测试（不依赖 Android 运行时桩）。 */
public class GuardPolicyTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    public static void main(String[] args) throws Exception {
        // 1. 全禁用时放行
        GuardPolicy.Config off = new GuardPolicy.Config(false, 0, 0);
        GuardPolicy.Snapshot harsh = new GuardPolicy.Snapshot(false, 1, false, 99999L);
        check("all guards disabled -> RUN",
                GuardPolicy.evaluate(off, harsh) == GuardPolicy.Decision.RUN);

        // 2. 优先级矩阵：定时到期 > 无 Wi-Fi > 低电量 > RUN
        GuardPolicy.Config allOn = new GuardPolicy.Config(true, 20, 30);
        GuardPolicy.Snapshot allTriggered = new GuardPolicy.Snapshot(false, 10, false, 1800L);
        check("priority: timer expired beats no-wifi & low-battery",
                GuardPolicy.evaluate(allOn, allTriggered) == GuardPolicy.Decision.STOP_TIMER_EXPIRED);

        // 3. 定时未到期时：无 Wi-Fi > 低电量
        GuardPolicy.Snapshot noWifiAndLowBat = new GuardPolicy.Snapshot(false, 10, false, 1799L);
        check("priority: no-wifi beats low-battery",
                GuardPolicy.evaluate(allOn, noWifiAndLowBat) == GuardPolicy.Decision.PAUSE_NO_WIFI);

        // 4. Wi-Fi 正常且未超时，仅低电量触发
        GuardPolicy.Snapshot lowBatOnly = new GuardPolicy.Snapshot(true, 20, false, 600L);
        check("low-battery boundary (== minBatteryPct) -> PAUSE_LOW_BATTERY",
                GuardPolicy.evaluate(allOn, lowBatOnly) == GuardPolicy.Decision.PAUSE_LOW_BATTERY);

        GuardPolicy.Snapshot aboveBat = new GuardPolicy.Snapshot(true, 21, false, 600L);
        check("battery above threshold -> RUN",
                GuardPolicy.evaluate(allOn, aboveBat) == GuardPolicy.Decision.RUN);

        GuardPolicy.Snapshot zeroBat = new GuardPolicy.Snapshot(true, 0, false, 600L);
        check("battery 0% -> PAUSE_LOW_BATTERY",
                GuardPolicy.evaluate(allOn, zeroBat) == GuardPolicy.Decision.PAUSE_LOW_BATTERY);

        // 5. 充电豁免低电量暂停（即使 5% 也放行）
        GuardPolicy.Snapshot charging5Pct = new GuardPolicy.Snapshot(true, 5, true, 600L);
        check("charging exempts low-battery pause at 5%",
                GuardPolicy.evaluate(allOn, charging5Pct) == GuardPolicy.Decision.RUN);

        // 6. 未知电量 -1 不误暂停
        GuardPolicy.Snapshot unknownBat = new GuardPolicy.Snapshot(true, -1, false, 600L);
        check("unknown battery (-1) -> RUN",
                GuardPolicy.evaluate(allOn, unknownBat) == GuardPolicy.Decision.RUN);

        // 7. 挂起期间墙钟定时照常到期（仅在低电量或无 Wi-Fi 暂停中同样触发 STOP_TIMER_EXPIRED）
        GuardPolicy.Config timerAndBat = new GuardPolicy.Config(false, 30, 1);
        GuardPolicy.Snapshot pausedWhileTimerExpired = new GuardPolicy.Snapshot(true, 10, false, 60L);
        check("wall-clock timer expires even while paused",
                GuardPolicy.evaluate(timerAndBat, pausedWhileTimerExpired) == GuardPolicy.Decision.STOP_TIMER_EXPIRED);

        // 8. null 容错
        check("evaluate null config -> RUN",
                GuardPolicy.evaluate(null, harsh) == GuardPolicy.Decision.RUN);
        check("evaluate null snapshot with wifiOnly -> PAUSE_NO_WIFI",
                GuardPolicy.evaluate(new GuardPolicy.Config(true, 0, 0), null) == GuardPolicy.Decision.PAUSE_NO_WIFI);
        check("evaluate null snapshot with allOff -> RUN",
                GuardPolicy.evaluate(off, null) == GuardPolicy.Decision.RUN);

        // 9. shouldBlockNetwork 仅在 PAUSE_NO_WIFI 时返回 true
        check("shouldBlockNetwork(PAUSE_NO_WIFI) -> true",
                GuardPolicy.shouldBlockNetwork(GuardPolicy.Decision.PAUSE_NO_WIFI));
        check("shouldBlockNetwork(PAUSE_LOW_BATTERY) -> false",
                !GuardPolicy.shouldBlockNetwork(GuardPolicy.Decision.PAUSE_LOW_BATTERY));
        check("shouldBlockNetwork(STOP_TIMER_EXPIRED) -> false",
                !GuardPolicy.shouldBlockNetwork(GuardPolicy.Decision.STOP_TIMER_EXPIRED));
        check("shouldBlockNetwork(RUN) -> false",
                !GuardPolicy.shouldBlockNetwork(GuardPolicy.Decision.RUN));
        check("shouldBlockNetwork(null) -> false",
                !GuardPolicy.shouldBlockNetwork(null));

        // 10. remainingSeconds
        check("remainingSeconds timer disabled -> -1",
                GuardPolicy.remainingSeconds(off, 100L) == -1L);
        check("remainingSeconds null cfg -> -1",
                GuardPolicy.remainingSeconds(null, 100L) == -1L);
        check("remainingSeconds 60m at 0s -> 3600",
                GuardPolicy.remainingSeconds(new GuardPolicy.Config(false, 0, 60), 0L) == 3600L);
        check("remainingSeconds 60m at 100s -> 3500",
                GuardPolicy.remainingSeconds(new GuardPolicy.Config(false, 0, 60), 100L) == 3500L);
        check("remainingSeconds 60m at 3600s -> 0",
                GuardPolicy.remainingSeconds(new GuardPolicy.Config(false, 0, 60), 3600L) == 0L);
        check("remainingSeconds 60m over 4000s -> 0",
                GuardPolicy.remainingSeconds(new GuardPolicy.Config(false, 0, 60), 4000L) == 0L);
        check("remainingSeconds negative elapsed clamped to 0",
                GuardPolicy.remainingSeconds(new GuardPolicy.Config(false, 0, 60), -10L) == 3600L);

        // 11. pauseReasonText 中文文案
        check("pauseReasonText(RUN) empty", "".equals(GuardPolicy.pauseReasonText(GuardPolicy.Decision.RUN)));
        check("pauseReasonText(null) empty", "".equals(GuardPolicy.pauseReasonText(null)));
        check("pauseReasonText(PAUSE_NO_WIFI)",
                "等待 Wi-Fi 连接（已启用仅 Wi-Fi 护栏）".equals(GuardPolicy.pauseReasonText(GuardPolicy.Decision.PAUSE_NO_WIFI)));
        check("pauseReasonText(PAUSE_LOW_BATTERY)",
                "电量偏低已暂停（接通电源后自动恢复）".equals(GuardPolicy.pauseReasonText(GuardPolicy.Decision.PAUSE_LOW_BATTERY)));
        check("pauseReasonText(STOP_TIMER_EXPIRED)",
                "定时时长已到".equals(GuardPolicy.pauseReasonText(GuardPolicy.Decision.STOP_TIMER_EXPIRED)));

        // 11b. 静默允许时间窗（跨午夜 23:00..07:00 与同日 08:00..18:00）
        GuardPolicy.Config nightWin = new GuardPolicy.Config(false, 0, 0, true, 23 * 60, 7 * 60);
        check("quiet window 23:30 inside -> RUN",
                GuardPolicy.evaluate(nightWin, new GuardPolicy.Snapshot(true, 80, false, 10L, 23 * 60 + 30)) == GuardPolicy.Decision.RUN);
        check("quiet window 02:15 inside -> RUN",
                GuardPolicy.evaluate(nightWin, new GuardPolicy.Snapshot(true, 80, false, 10L, 2 * 60 + 15)) == GuardPolicy.Decision.RUN);
        check("quiet window 14:00 outside -> PAUSE_OUTSIDE_WINDOW",
                GuardPolicy.evaluate(nightWin, new GuardPolicy.Snapshot(true, 80, false, 10L, 14 * 60)) == GuardPolicy.Decision.PAUSE_OUTSIDE_WINDOW);
        GuardPolicy.Config dayWin = new GuardPolicy.Config(false, 0, 0, true, 8 * 60, 18 * 60);
        check("day window 10:00 inside -> RUN",
                GuardPolicy.evaluate(dayWin, new GuardPolicy.Snapshot(true, 80, false, 10L, 10 * 60)) == GuardPolicy.Decision.RUN);
        check("day window 20:00 outside -> PAUSE_OUTSIDE_WINDOW",
                GuardPolicy.evaluate(dayWin, new GuardPolicy.Snapshot(true, 80, false, 10L, 20 * 60)) == GuardPolicy.Decision.PAUSE_OUTSIDE_WINDOW);
        check("formatMinute 23:05", "23:05".equals(GuardPolicy.formatMinute(23 * 60 + 5)));

        // 12. Prefs 常量与方法签名检查
        check("Prefs.K_GUARD_WIFI_ONLY", "guard_wifi_only".equals(Prefs.K_GUARD_WIFI_ONLY));
        check("Prefs.K_GUARD_MIN_BATTERY", "guard_min_battery".equals(Prefs.K_GUARD_MIN_BATTERY));
        check("Prefs.K_GUARD_TIMER_MINUTES", "guard_timer_minutes".equals(Prefs.K_GUARD_TIMER_MINUTES));

        Method mWifi = Prefs.class.getMethod("guardWifiOnly", Context.class);
        Method mSaveWifi = Prefs.class.getMethod("saveGuardWifiOnly", Context.class, boolean.class);
        Method mBat = Prefs.class.getMethod("guardMinBattery", Context.class);
        Method mSaveBat = Prefs.class.getMethod("saveGuardMinBattery", Context.class, int.class);
        Method mTimer = Prefs.class.getMethod("guardTimerMinutes", Context.class);
        Method mSaveTimer = Prefs.class.getMethod("saveGuardTimerMinutes", Context.class, int.class);
        Method mCfg = Prefs.class.getMethod("guardConfig", Context.class);
        check("Prefs guard methods signatures",
                mWifi.getReturnType() == boolean.class
                        && mSaveWifi.getReturnType() == void.class
                        && mBat.getReturnType() == int.class
                        && mSaveBat.getReturnType() == void.class
                        && mTimer.getReturnType() == int.class
                        && mSaveTimer.getReturnType() == void.class
                        && mCfg.getReturnType() == GuardPolicy.Config.class);

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
