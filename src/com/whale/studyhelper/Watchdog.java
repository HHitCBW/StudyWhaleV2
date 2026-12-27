package com.whale.studyhelper;

/**
 * 挂机播放卡死看门狗纯 Java 状态机。
 * 每秒 tick 一次：连续卡顿 90 秒触发软重载（最多 2 次），第 3 个 90 秒触发告警并锁存，
 * 直到播放进度推进或切页/重置后恢复。
 */
final class Watchdog {
    static final int STALL_THRESHOLD_SEC = 90;
    static final int MAX_SOFT_RELOADS = 2;
    static final long QUIZ_GRACE_MS = 60_000L;

    enum Action {
        NONE,
        SOFT_RELOAD,
        ALERT_STALLED
    }

    private int lastVideoCur = -1;
    private int stalledSec = 0;
    private int reloadAttempts = 0;
    private boolean alertFired = false;
    private boolean awaitingProgressAfterReload = false;

    /**
     * 推进 1 秒状态机并返回应执行的恢复动作。
     * 护栏暂停或未运行时冻结计数与重试次数；视频暂停或无时长时清零当前卡顿秒数；
     * 答题宽限期内（60s）冻结卡顿秒数。
     */
    Action tick(
            boolean running,
            boolean guardPaused,
            boolean videoPaused,
            int videoCur,
            int videoDur,
            long nowMs,
            long lastQuizActivityMs) {
        if (!running || guardPaused) {
            return Action.NONE;
        }
        if (videoDur <= 0 || videoPaused) {
            stalledSec = 0;
            return Action.NONE;
        }
        if (lastQuizActivityMs > 0
                && nowMs >= lastQuizActivityMs
                && (nowMs - lastQuizActivityMs) < QUIZ_GRACE_MS) {
            return Action.NONE;
        }
        if (lastVideoCur < 0) {
            lastVideoCur = videoCur;
            stalledSec = 0;
            return Action.NONE;
        }
        if (videoCur != lastVideoCur) {
            boolean advanced = videoCur > lastVideoCur;
            lastVideoCur = videoCur;
            stalledSec = 0;
            if (!awaitingProgressAfterReload || advanced) {
                reloadAttempts = 0;
                alertFired = false;
                awaitingProgressAfterReload = false;
            }
            return Action.NONE;
        }

        stalledSec++;
        if (stalledSec >= STALL_THRESHOLD_SEC) {
            if (reloadAttempts < MAX_SOFT_RELOADS) {
                reloadAttempts++;
                stalledSec = 0;
                awaitingProgressAfterReload = true;
                return Action.SOFT_RELOAD;
            }
            if (!alertFired) {
                alertFired = true;
                return Action.ALERT_STALLED;
            }
        }
        return Action.NONE;
    }

    /** 软重载当前页时重置进度基线但保留 reloadAttempts，防止重载回 0 秒后误清重试计数。 */
    void onSoftReload() {
        lastVideoCur = -1;
        stalledSec = 0;
        awaitingProgressAfterReload = true;
    }

    /** 切换页面时清零卡顿与重试状态，避免跨页同秒数误判。 */
    void onPageChanged() {
        reset();
    }

    /** 完全复位看门狗状态。 */
    void reset() {
        lastVideoCur = -1;
        stalledSec = 0;
        reloadAttempts = 0;
        alertFired = false;
        awaitingProgressAfterReload = false;
    }

    int stalledSec() {
        return stalledSec;
    }

    int reloadAttempts() {
        return reloadAttempts;
    }

    boolean alertFired() {
        return alertFired;
    }
}
