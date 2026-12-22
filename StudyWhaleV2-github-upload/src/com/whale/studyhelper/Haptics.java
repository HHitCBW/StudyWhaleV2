package com.whale.studyhelper;

import android.content.Context;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;

/**
 * 轻触觉反馈：配合按钮确认这类离散事件，短促、可关闭。
 * 对应 Apple HIG 的 Impact/Selection feedback 语义，但 Android Vibrator 无 sharpness 控制，
 * 这里只用 one-shot 近似（工程值，非 Apple 数值）。
 */
final class Haptics {
    private static final long TAP_MS = 12L;   // 轻触
    private static final int TAP_AMP = 90;    // 中低强度

    private Haptics() {}

    static void tap(Context c) {
        if (c == null || !Prefs.hapticsEnabled(c)) return;
        try {
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null || !v.hasVibrator()) return;
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(TAP_MS, TAP_AMP));
            } else {
                v.vibrate(TAP_MS);
            }
        } catch (Throwable ignored) {}
    }
}
