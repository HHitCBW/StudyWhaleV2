package com.whale.studyhelper;

import android.view.animation.Interpolator;

/**
 * 阻尼弹簧插值器：模拟「果冻回弹」——被按下压缩后松手，带一次小幅过冲再收敛到 1。
 *
 * 来自那条「弹性」视频的思路：拉伸开关/果冻按钮的「到位后弹性回弹」。
 * 只用欠阻尼二阶阶跃响应，纯 Java，无第三方库，可 JVM 单测：
 *
 *   y(t) = 1 - e^(-ζωt) · [ cos(ωd·t) + (ζω/ωd)·sin(ωd·t) ]
 *   ωd = ω·√(1-ζ²)
 *
 * 参数取 ζ=0.68（欠阻尼、一次小幅回弹）、ω=14。
 * 它与「无差别装饰弹跳」的区别：只用于直接响应手指按压的回弹（松手那一下），
 * 不用于自发入场/列表错峰——后者仍用缓出（见 UiMotion.easeOut）。
 */
final class SpringInterpolator implements Interpolator {
    private static final double ZETA = 0.68;
    private static final double OMEGA = 14.0;

    SpringInterpolator() {}

    /** 归一化时间 t∈[0,1] 映射到弹簧位移；t=1 时保证精确返回 1。 */
    @Override
    public float getInterpolation(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        double wd = OMEGA * Math.sqrt(1.0 - ZETA * ZETA);
        // 用 [0,1] 映射到约 0..0.55s 的物理时间，保证末端已充分收敛
        double time = t * 0.55;
        double dec = Math.exp(-ZETA * OMEGA * time);
        double val = 1.0 - dec * (Math.cos(wd * time) + (ZETA * OMEGA / wd) * Math.sin(wd * time));
        return (float) val;
    }

    /** 纯计算核心，供 JVM 单测（不依赖 android.view.animation）。 */
    static float sample(float t) {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        double wd = OMEGA * Math.sqrt(1.0 - ZETA * ZETA);
        double time = t * 0.55;
        double dec = Math.exp(-ZETA * OMEGA * time);
        return (float) (1.0 - dec * (Math.cos(wd * time)
                + (ZETA * OMEGA / wd) * Math.sin(wd * time)));
    }
}
