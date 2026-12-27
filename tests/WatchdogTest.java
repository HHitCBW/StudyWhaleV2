package com.whale.studyhelper;

/** Watchdog 状态机纯 JVM 单元测试（不依赖 Android 运行时桩）。 */
public class WatchdogTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    public static void main(String[] args) {
        // 1. 常量与初始状态
        check("STALL_THRESHOLD_SEC == 90", Watchdog.STALL_THRESHOLD_SEC == 90);
        check("MAX_SOFT_RELOADS == 2", Watchdog.MAX_SOFT_RELOADS == 2);
        check("QUIZ_GRACE_MS == 60_000L", Watchdog.QUIZ_GRACE_MS == 60_000L);

        Watchdog wd = new Watchdog();
        check("init state", wd.stalledSec() == 0 && wd.reloadAttempts() == 0 && !wd.alertFired());

        // 2. 正常推进时清零
        long t = 100_000L;
        check("first tick initializes cur",
                wd.tick(true, false, false, 10, 300, t, 0L) == Watchdog.Action.NONE
                        && wd.stalledSec() == 0);
        for (int i = 0; i < 40; i++) {
            t += 1000L;
            check("stall tick " + (i + 1),
                    wd.tick(true, false, false, 10, 300, t, 0L) == Watchdog.Action.NONE);
        }
        check("stalledSec == 40", wd.stalledSec() == 40);
        t += 1000L;
        check("progress resets stalledSec",
                wd.tick(true, false, false, 11, 300, t, 0L) == Watchdog.Action.NONE
                        && wd.stalledSec() == 0 && wd.reloadAttempts() == 0 && !wd.alertFired());

        // 3. 完整升级链：90s SOFT_RELOAD #1 -> 90s SOFT_RELOAD #2 -> 90s ALERT_STALLED -> 锁存 NONE
        for (int i = 1; i <= 89; i++) {
            t += 1000L;
            Watchdog.Action a = wd.tick(true, false, false, 11, 300, t, 0L);
            if (a != Watchdog.Action.NONE) {
                check("pre-reload1 tick " + i + " should be NONE", false);
                break;
            }
        }
        check("before reload #1 stalledSec == 89", wd.stalledSec() == 89 && wd.reloadAttempts() == 0);
        t += 1000L;
        check("90th tick -> SOFT_RELOAD #1",
                wd.tick(true, false, false, 11, 300, t, 0L) == Watchdog.Action.SOFT_RELOAD
                        && wd.stalledSec() == 0 && wd.reloadAttempts() == 1 && !wd.alertFired());

        for (int i = 1; i <= 89; i++) {
            t += 1000L;
            Watchdog.Action a = wd.tick(true, false, false, 11, 300, t, 0L);
            if (a != Watchdog.Action.NONE) {
                check("pre-reload2 tick " + i + " should be NONE", false);
                break;
            }
        }
        check("before reload #2 stalledSec == 89", wd.stalledSec() == 89 && wd.reloadAttempts() == 1);
        t += 1000L;
        check("180th tick -> SOFT_RELOAD #2",
                wd.tick(true, false, false, 11, 300, t, 0L) == Watchdog.Action.SOFT_RELOAD
                        && wd.stalledSec() == 0 && wd.reloadAttempts() == 2 && !wd.alertFired());

        for (int i = 1; i <= 89; i++) {
            t += 1000L;
            Watchdog.Action a = wd.tick(true, false, false, 11, 300, t, 0L);
            if (a != Watchdog.Action.NONE) {
                check("pre-alert tick " + i + " should be NONE", false);
                break;
            }
        }
        check("before alert stalledSec == 89", wd.stalledSec() == 89 && wd.reloadAttempts() == 2 && !wd.alertFired());
        t += 1000L;
        check("270th tick -> ALERT_STALLED",
                wd.tick(true, false, false, 11, 300, t, 0L) == Watchdog.Action.ALERT_STALLED
                        && wd.reloadAttempts() == 2 && wd.alertFired());

        // 锁存后继续卡住只返回 NONE
        boolean latchedOk = true;
        for (int i = 0; i < 15; i++) {
            t += 1000L;
            if (wd.tick(true, false, false, 11, 300, t, 0L) != Watchdog.Action.NONE) {
                latchedOk = false;
            }
        }
        check("latched alert returns NONE", latchedOk && wd.alertFired() && wd.reloadAttempts() == 2);

        // 4. 进度恢复清空 reloadAttempts 与 alertFired
        t += 1000L;
        check("progress after alert resets all",
                wd.tick(true, false, false, 12, 300, t, 0L) == Watchdog.Action.NONE
                        && wd.stalledSec() == 0 && wd.reloadAttempts() == 0 && !wd.alertFired());

        // 5. 护栏暂停 / 未运行冻结 stalledSec 且保留 reloadAttempts
        for (int i = 0; i < 90; i++) {
            t += 1000L;
            wd.tick(true, false, false, 12, 300, t, 0L);
        }
        check("reached 1 reloadAttempt", wd.reloadAttempts() == 1 && wd.stalledSec() == 0);
        for (int i = 0; i < 25; i++) {
            t += 1000L;
            wd.tick(true, false, false, 12, 300, t, 0L);
        }
        check("stalledSec == 25 before guard pause", wd.stalledSec() == 25);

        for (int i = 0; i < 20; i++) {
            t += 1000L;
            check("guardPaused tick -> NONE",
                    wd.tick(true, true, false, 12, 300, t, 0L) == Watchdog.Action.NONE);
        }
        check("guardPaused froze stalledSec & kept reloadAttempts",
                wd.stalledSec() == 25 && wd.reloadAttempts() == 1);

        for (int i = 0; i < 10; i++) {
            t += 1000L;
            check("!running tick -> NONE",
                    wd.tick(false, false, false, 12, 300, t, 0L) == Watchdog.Action.NONE);
        }
        check("!running froze stalledSec & kept reloadAttempts",
                wd.stalledSec() == 25 && wd.reloadAttempts() == 1);

        // 6. 60s 答题宽限期冻结 stalledSec，期满后继续累加
        long quizAt = t;
        check("quiz grace at +1ms freezes stalledSec",
                wd.tick(true, false, false, 12, 300, quizAt + 1L, quizAt) == Watchdog.Action.NONE
                        && wd.stalledSec() == 25);
        check("quiz grace at +59999ms freezes stalledSec",
                wd.tick(true, false, false, 12, 300, quizAt + 59_999L, quizAt) == Watchdog.Action.NONE
                        && wd.stalledSec() == 25);
        check("quiz grace expired at +60000ms resumes",
                wd.tick(true, false, false, 12, 300, quizAt + 60_000L, quizAt) == Watchdog.Action.NONE
                        && wd.stalledSec() == 26);

        // 7. 视频暂停或无时长清零 stalledSec
        check("videoPaused resets stalledSec",
                wd.tick(true, false, true, 12, 300, quizAt + 61_000L, 0L) == Watchdog.Action.NONE
                        && wd.stalledSec() == 0 && wd.reloadAttempts() == 1);
        for (int i = 0; i < 10; i++) {
            wd.tick(true, false, false, 12, 300, quizAt + 62_000L + i * 1000L, 0L);
        }
        check("stalledSec == 10 before videoDur <= 0", wd.stalledSec() == 10);
        check("videoDur <= 0 resets stalledSec",
                wd.tick(true, false, false, 12, 0, quizAt + 80_000L, 0L) == Watchdog.Action.NONE
                        && wd.stalledSec() == 0);

        // 8. onPageChanged 清空状态并重置 lastVideoCur（同秒数不误判为卡顿）
        for (int i = 0; i < 180; i++) {
            wd.tick(true, false, false, 12, 300, quizAt + 90_000L + i * 1000L, 0L);
        }
        for (int i = 0; i < 90; i++) {
            wd.tick(true, false, false, 12, 300, quizAt + 300_000L + i * 1000L, 0L);
        }
        check("alertFired before onPageChanged", wd.alertFired() && wd.reloadAttempts() == 2);
        wd.onPageChanged();
        check("onPageChanged clears counters",
                wd.stalledSec() == 0 && wd.reloadAttempts() == 0 && !wd.alertFired());
        check("first tick on new page with same cur=12 initializes without stalling",
                wd.tick(true, false, false, 12, 300, quizAt + 400_000L, 0L) == Watchdog.Action.NONE
                        && wd.stalledSec() == 0);

        // 9. reset() 完全复位
        wd.tick(true, false, false, 12, 300, quizAt + 401_000L, 0L);
        check("stalledSec == 1 before reset", wd.stalledSec() == 1);
        wd.reset();
        check("reset clears everything",
                wd.stalledSec() == 0 && wd.reloadAttempts() == 0 && !wd.alertFired());

        // 10. 回归：120s 卡死 -> SOFT_RELOAD #1 -> 重载后回 0s 再卡 90s -> SOFT_RELOAD #2 -> 重载后回 0s 再卡 90s -> ALERT_STALLED（绝不死循环）
        Watchdog sr = new Watchdog();
        long st = 500_000L;
        check("sr init at 120s", sr.tick(true, false, false, 120, 300, st, 0L) == Watchdog.Action.NONE);
        Watchdog.Action srAct = Watchdog.Action.NONE;
        for (int i = 1; i <= 90; i++) {
            st += 1000L;
            srAct = sr.tick(true, false, false, 120, 300, st, 0L);
        }
        check("sr stall at 120s -> SOFT_RELOAD #1",
                srAct == Watchdog.Action.SOFT_RELOAD && sr.reloadAttempts() == 1 && !sr.alertFired());

        // 模拟 startStudyUrl(..., true) 重载：调用 onSoftReload()，页面短暂无时长后上报 0s 并卡死
        sr.onSoftReload();
        st += 1000L;
        check("sr loading tick dur=0 keeps reloadAttempts=1",
                sr.tick(true, false, true, 0, 0, st, 0L) == Watchdog.Action.NONE && sr.reloadAttempts() == 1);
        st += 1000L;
        check("sr post-reload first tick cur=0 keeps reloadAttempts=1",
                sr.tick(true, false, false, 0, 300, st, 0L) == Watchdog.Action.NONE
                        && sr.reloadAttempts() == 1 && sr.stalledSec() == 0);
        for (int i = 1; i <= 90; i++) {
            st += 1000L;
            srAct = sr.tick(true, false, false, 0, 300, st, 0L);
        }
        check("sr stall at 0s after reload #1 -> SOFT_RELOAD #2",
                srAct == Watchdog.Action.SOFT_RELOAD && sr.reloadAttempts() == 2 && !sr.alertFired());

        sr.onSoftReload();
        st += 1000L;
        check("sr post-reload #2 first tick cur=0 keeps reloadAttempts=2",
                sr.tick(true, false, false, 0, 300, st, 0L) == Watchdog.Action.NONE
                        && sr.reloadAttempts() == 2 && sr.stalledSec() == 0);
        for (int i = 1; i <= 90; i++) {
            st += 1000L;
            srAct = sr.tick(true, false, false, 0, 300, st, 0L);
        }
        check("sr stall at 0s after reload #2 -> ALERT_STALLED (no infinite loop)",
                srAct == Watchdog.Action.ALERT_STALLED && sr.reloadAttempts() == 2 && sr.alertFired());
        st += 1000L;
        check("sr latched after ALERT_STALLED",
                sr.tick(true, false, false, 0, 300, st, 0L) == Watchdog.Action.NONE && sr.alertFired());
        // 真正向前推进（0 -> 1）后解除告警并清零 reloadAttempts
        st += 1000L;
        check("sr real forward progress 0 -> 1 clears reloadAttempts and alertFired",
                sr.tick(true, false, false, 1, 300, st, 0L) == Watchdog.Action.NONE
                        && sr.reloadAttempts() == 0 && !sr.alertFired() && sr.stalledSec() == 0);

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
