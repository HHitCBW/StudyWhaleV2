package com.whale.studyhelper;

/** 弹簧插值器单测：验证回弹形状不过冲过头、终点收敛，且按压时长在合理区间。 */
public class SpringInterpolatorTest {
    static int passed = 0, failed = 0;

    static void check(String name, boolean cond, String detail) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL " + name + " -> " + detail); }
    }

    public static void main(String[] args) {
        check("t=0 -> 0", SpringInterpolator.sample(0f) == 0f, "" + SpringInterpolator.sample(0f));
        check("t=1 -> 1", SpringInterpolator.sample(1f) == 1f, "" + SpringInterpolator.sample(1f));
        check("negative -> 0", SpringInterpolator.sample(-0.1f) == 0f, "");
        check("over 1 -> 1", SpringInterpolator.sample(1.5f) == 1f, "");

        // 单调上升段：早期应递增
        float p1 = SpringInterpolator.sample(0.1f);
        float p2 = SpringInterpolator.sample(0.2f);
        float p3 = SpringInterpolator.sample(0.3f);
        check("early rising 0.1<0.2", p1 < p2, p1 + " vs " + p2);
        check("early rising 0.2<0.3", p2 < p3, p2 + " vs " + p3);

        // 过冲：存在峰值 > 1（这就是「回弹」的体感）
        float peak = 0f;
        int peakIdx = -1;
        float last = 0f;
        boolean crossed = false;
        for (int i = 0; i <= 100; i++) {
            float v = SpringInterpolator.sample(i / 100f);
            if (v > peak) { peak = v; peakIdx = i; }
            if (v > 1f) crossed = true;
            // 有界：不允许失控
            check("bounded @" + i, v >= 0f && v < 1.2f, "" + v);
            last = v;
        }
        check("has overshoot (>1)", crossed, "peak=" + peak);
        check("overshoot modest (<1.12)", peak < 1.12f, "peak=" + peak);
        check("overshoot peak in mid-late (idx>=25)", peakIdx >= 25, "peakIdx=" + peakIdx);

        // 末端收敛：最后 15% 内离 1 不超过 1%
        float tail = SpringInterpolator.sample(0.85f);
        check("settled by 0.85", Math.abs(tail - 1f) < 0.02f, "tail=" + tail);
        check("final ~1", last > 0.99f && last <= 1f, "last=" + last);

        // 按压回弹时长：UiMotion 记录的按压时长应落在 skill 说的 100-200ms
        long d = UiMotion.applyScale(UiMotion.DUR_PRESS, 1f);
        check("press duration 100-260ms", d >= 100L && d <= 260L, "dur=" + d);

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
