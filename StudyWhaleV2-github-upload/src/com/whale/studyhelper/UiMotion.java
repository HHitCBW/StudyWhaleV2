package com.whale.studyhelper;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.graphics.drawable.GradientDrawable;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.Interpolator;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.WeakHashMap;

/**
 * 轻量界面动效：把「高级感网页动效」翻译成安卓原生 View 动画，不引入任何第三方库。
 *
 * 设计原则（对齐那条视频里"叫出动效名字 + 定死时长和缓动"的路子，去掉 AI 味的默认弹跳）：
 * - 卡片进场 = fadeSlideUp（淡入 + 上移），交错 stagger，用 Decelerate 缓出，不回弹；
 * - 按压反馈 = pressBounce，轻微缩小 + Overshoot 回弹，只给可点的控件；
 * - 进度条 = progressTo，ObjectAnimator 补间，不用系统 setProgress 的跳变；
 * - 状态文字 = textPulse，内容变化时极轻的透明度呼吸，避免每秒 setText 闪烁；
 * - 对话框 = popIn，从 0.94 放大到 1 + 淡入，短促克制；
 * - 菜单 = slideDownIn，从上方滑入 + 淡入。
 *
 * 关键：尊重系统无障碍「动画缩放」（ANIMATOR_DURATION_SCALE）。
 * 用户关掉动画时全部退化为瞬时设置，不做任何补间——这是原生该有的礼貌，
 * 也是动画不会拖慢低端机的保险丝。纯 Java，可在 JVM 单测里验证时长/位移计算。
 */
final class UiMotion {
    private UiMotion() {}

    /** 各动效的时长（毫秒），集中在此，便于统一调校与单测。 */
    static final long DUR_CARD_IN = 360L;
    static final long DUR_PRESS = 140L;
    static final long DUR_PROGRESS = 420L;
    static final long DUR_TEXT = 260L;
    static final long DUR_POP = 220L;
    static final long DUR_MENU = 200L;
    static final long DUR_PAGE_OUT = 150L;
    static final long DUR_PAGE_IN = 240L;
    static final long STAGGER = 70L;
    static final float CARD_SHIFT_DP = 14f;
    static final float MENU_SHIFT_DP = 12f;
    static final float PAGE_SHIFT_DP = 10f;
    static final float PRESS_SCALE = 0.965f;
    static final float POP_FROM = 0.94f;

    // 懒加载：JVM 单测只验证纯计算，不应触发 android.view.animation 桩类的静态初始化
    private static Interpolator easeOut() { return new DecelerateInterpolator(1.6f); }

    private static final WeakHashMap<View, Animator> RUNNING = new WeakHashMap<View, Animator>();
    private static final WeakHashMap<TextView, String> LAST_TEXT = new WeakHashMap<TextView, String>();

    /**
     * 系统动画缩放：0 = 用户要求关闭动画；1 = 正常；介于之间按比例缩短。
     * 读不到设置时按正常处理。
     */
    static float scale(Context c) {
        if (c == null) return 1f;
        try {
            float s = Settings.Global.getFloat(c.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            if (s < 0f) s = 0f;
            return s;
        } catch (Throwable t) {
            return 1f;
        }
    }

    /** 按系统缩放换算实际时长；缩放为 0 时返回 0（调用方据此走瞬时分支）。 */
    static long duration(Context c, long base) {
        return applyScale(base, scale(c));
    }

    /** 纯计算：基准时长按动画缩放换算。无 Android 依赖，可在 JVM 单测。 */
    static long applyScale(long base, float s) {
        if (s <= 0f) return 0L;
        return Math.round(base * s);
    }

    // ------------------------------------------------------------------ 卡片交错进场

    /**
     * 顶栏一次性淡入：只动透明度，不做位移飞入（unslop 点名 load 全飞入是 AI 味）。
     * 只动一个元素，对应 frontend-design 的「一个编排好的 reveal 胜过满屏散落动效」。
     */
    static void heroIn(View v) {
        if (v == null) return;
        Context c = v.getContext();
        long d = duration(c, DUR_CARD_IN);
        if (d == 0) return;
        v.setAlpha(0f);
        ObjectAnimator al = ObjectAnimator.ofFloat(v, "alpha", 1f);
        al.setDuration(d);
        al.setInterpolator(easeOut());
        al.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                v.setAlpha(1f);
            }
        });
        al.start();
    }

    /** 让一组卡片依次淡入上移。index 从 0 起，每张比上一张晚 STAGGER 毫秒。 */
    static void cardsIn(ViewGroup parent) {
        if (parent == null) return;
        Context c = parent.getContext();
        long d = duration(c, DUR_CARD_IN);
        if (d == 0) return; // 关闭动画：保持原生默认（已可见），什么都不做
        int n = parent.getChildCount();
        float shift = dp(c, CARD_SHIFT_DP);
        for (int i = 0; i < n; i++) {
            View v = parent.getChildAt(i);
            if (v == null) continue;
            v.setAlpha(0f);
            v.setTranslationY(shift);
            Animator a = ObjectAnimator.ofFloat(v, "alpha", 0f, 1f);
            a.setDuration(d);
            a.setStartDelay(i * duration(c, STAGGER));
            a.setInterpolator(easeOut());
            a.addListener(new ResetY(v, shift));
            cancel(v, v);
            RUNNING.put(v, a);
            a.start();
            // 位移用同一时长与延迟，单独一条属性动画
            ObjectAnimator ty = ObjectAnimator.ofFloat(v, "translationY", shift, 0f);
            ty.setDuration(d);
            ty.setStartDelay(i * duration(c, STAGGER));
            ty.setInterpolator(easeOut());
            ty.start();
        }
    }

    /** 单个列表项进场（课程/章节列表动态 addView 时用）。 */
    static void itemIn(View v, int index) {
        if (v == null) return;
        Context c = v.getContext();
        long d = duration(c, DUR_CARD_IN);
        if (d == 0) return;
        float shift = dp(c, CARD_SHIFT_DP);
        v.setAlpha(0f);
        v.setTranslationY(shift);
        ObjectAnimator a = ObjectAnimator.ofFloat(v, "alpha", 0f, 1f);
        a.setDuration(d);
        a.setStartDelay((long) index * duration(c, STAGGER));
        a.setInterpolator(easeOut());
        a.addListener(new ResetY(v, shift));
        RUNNING.put(v, a);
        a.start();
        ObjectAnimator ty = ObjectAnimator.ofFloat(v, "translationY", shift, 0f);
        ty.setDuration(d);
        ty.setStartDelay((long) index * duration(c, STAGGER));
        ty.setInterpolator(easeOut());
        ty.start();
    }

    /** 动画结束后把位移/透明度归位，杜绝浮点残值导致下次布局错位。 */
    private static final class ResetY extends AnimatorListenerAdapter {
        private final View v;
        private final float shift;
        ResetY(View v, float shift) { this.v = v; this.shift = shift; }
        @Override public void onAnimationEnd(Animator a) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            RUNNING.remove(v);
        }
        @Override public void onAnimationCancel(Animator a) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            RUNNING.remove(v);
        }
    }

    // ------------------------------------------------------------------ 按压回弹

    /**
     * 给可点击控件绑定按压反馈：按下缩到 PRESS_SCALE，抬起缓出回到 1（不回弹）。
     * spring=true 时抬手用阻尼弹簧回弹（果冻感），只给主操作按钮用——回应手指的形变，
     * 不是自发装饰弹跳；其余控件保持缓出。
     * 返回 false 不吞事件，OnClickListener 照常工作；禁用态与关闭动画时直接放行。
     */
    static void pressBounce(final View v, final boolean spring, final boolean haptic) {
        if (v == null) return;
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View view, MotionEvent e) {
                if (!view.isEnabled()) return false;
                long d = duration(view.getContext(), DUR_PRESS);
                if (d == 0) return false;
                int action = e.getAction();
                if (action == MotionEvent.ACTION_DOWN) {
                    cancel(view, view);
                    ObjectAnimator s = ObjectAnimator.ofFloat(view, "scaleX", PRESS_SCALE);
                    s.setDuration(d); s.setInterpolator(easeOut()); s.start();
                    ObjectAnimator sy = ObjectAnimator.ofFloat(view, "scaleY", PRESS_SCALE);
                    sy.setDuration(d); sy.setInterpolator(easeOut()); sy.start();
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (action == MotionEvent.ACTION_UP && haptic) Haptics.tap(view.getContext());
                    android.view.animation.Interpolator release = spring
                            ? new SpringInterpolator() : easeOut();
                    ObjectAnimator s = ObjectAnimator.ofFloat(view, "scaleX", 1f);
                    s.setDuration(d); s.setInterpolator(release); s.start();
                    ObjectAnimator sy = ObjectAnimator.ofFloat(view, "scaleY", 1f);
                    sy.setDuration(d); sy.setInterpolator(release); sy.start();
                }
                return false;
            }
        });
    }

    static void pressBounce(final View v) { pressBounce(v, false, false); }

    // ------------------------------------------------------------------ 进度补间

    /**
     * 平滑推进进度条；progress 变化很小（≤1%）或关闭动画时直接 setProgress。
     * 同一控件上的上一次补间会被取消，避免每秒 tick 叠加抖动。
     */
    static void progressTo(ProgressBar bar, int progress) {
        if (bar == null) return;
        int cur = bar.getProgress();
        int max = bar.getMax();
        int to = Math.max(0, Math.min(progress, max));
        Context c = bar.getContext();
        long d = duration(c, DUR_PROGRESS);
        if (d == 0 || Math.abs(to - cur) <= 1) {
            cancel(bar, bar);
            bar.setProgress(to);
            return;
        }
        cancel(bar, bar);
        ObjectAnimator a = ObjectAnimator.ofInt(bar, "progress", cur, to);
        a.setDuration(d);
        a.setInterpolator(easeOut());
        RUNNING.put(bar, a);
        a.start();
    }

    // ------------------------------------------------------------------ 状态文字呼吸

    /**
     * 只有当文本真的变化时才做一次极轻的透明度呼吸（0.55 → 1）。
     * 每秒 tick 但内容没变时零开销，避免整块文字不停闪。
     */
    static void textPulse(TextView tv, String value) {
        if (tv == null) return;
        String next = value == null ? "" : value;
        String prev = LAST_TEXT.get(tv);
        if (next.equals(prev)) return;
        LAST_TEXT.put(tv, next);
        tv.setText(next);
        long d = duration(tv.getContext(), DUR_TEXT);
        if (d == 0) return;
        cancel(tv, tv);
        ObjectAnimator a = ObjectAnimator.ofFloat(tv, "alpha", 0.55f, 1f);
        a.setDuration(d);
        a.setInterpolator(easeOut());
        a.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator an) { tv.setAlpha(1f); RUNNING.remove(tv); }
            @Override public void onAnimationCancel(Animator an) { tv.setAlpha(1f); RUNNING.remove(tv); }
        });
        RUNNING.put(tv, a);
        a.start();
    }

    // ------------------------------------------------------------------ 对话框 / 菜单

    /** 对话框卡片：从 0.94 放大到 1 + 淡入，短促克制，不弹跳。 */
    static void popIn(View card) {
        if (card == null) return;
        long d = duration(card.getContext(), DUR_POP);
        if (d == 0) return;
        card.setScaleX(POP_FROM);
        card.setScaleY(POP_FROM);
        card.setAlpha(0f);
        ObjectAnimator s = ObjectAnimator.ofFloat(card, "scaleX", 1f);
        ObjectAnimator sy = ObjectAnimator.ofFloat(card, "scaleY", 1f);
        ObjectAnimator al = ObjectAnimator.ofFloat(card, "alpha", 1f);
        s.setDuration(d); sy.setDuration(d); al.setDuration(d);
        s.setInterpolator(easeOut()); sy.setInterpolator(easeOut()); al.setInterpolator(easeOut());
        s.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                card.setScaleX(1f); card.setScaleY(1f); card.setAlpha(1f);
            }
        });
        s.start(); sy.start(); al.start();
    }

    /** 弹出菜单：从上方滑入 + 淡入。 */
    static void slideDownIn(View card) {
        if (card == null) return;
        Context c = card.getContext();
        long d = duration(c, DUR_MENU);
        if (d == 0) return;
        float shift = -dp(c, MENU_SHIFT_DP);
        card.setTranslationY(shift);
        card.setAlpha(0f);
        ObjectAnimator ty = ObjectAnimator.ofFloat(card, "translationY", 0f);
        ObjectAnimator al = ObjectAnimator.ofFloat(card, "alpha", 1f);
        ty.setDuration(d); al.setDuration(d);
        ty.setInterpolator(easeOut()); al.setInterpolator(easeOut());
        ty.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                card.setTranslationY(0f); card.setAlpha(1f);
            }
        });
        ty.start(); al.start();
    }

    /** 抽屉进场：从左侧滑入 + 淡入（渐入），Claude 式侧栏。 */
    static void drawerIn(View panel) {
        if (panel == null) return;
        Context c = panel.getContext();
        long d = duration(c, DUR_MENU + 40L);
        if (d == 0) return;
        float shift = -dp(c, MENU_SHIFT_DP * 3);
        panel.setTranslationX(shift);
        panel.setAlpha(0f);
        ObjectAnimator tx = ObjectAnimator.ofFloat(panel, "translationX", 0f);
        ObjectAnimator al = ObjectAnimator.ofFloat(panel, "alpha", 1f);
        tx.setDuration(d); al.setDuration(d);
        tx.setInterpolator(easeOut()); al.setInterpolator(easeOut());
        tx.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                panel.setTranslationX(0f); panel.setAlpha(1f);
            }
        });
        tx.start(); al.start();
    }

    /** 抽屉退场：淡出后回调（渐出）。关闭动画比进场短 20%。 */
    static void drawerOut(View panel, final Runnable after) {
        if (panel == null) { if (after != null) after.run(); return; }
        Context c = panel.getContext();
        long d = duration(c, Math.round(DUR_MENU * 0.8f));
        if (d == 0) { if (after != null) after.run(); return; }
        ObjectAnimator al = ObjectAnimator.ofFloat(panel, "alpha", 0f);
        float outX = -Math.max(panel.getWidth(), dp(c, 200f));
        ObjectAnimator tx = ObjectAnimator.ofFloat(panel, "translationX",
                panel.getTranslationX(), outX);
        al.setDuration(d);
        al.setInterpolator(easeOut());
        tx.setDuration(d);
        tx.setInterpolator(easeOut());
        al.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) {
                if (after != null) after.run();
            }
        });
        al.start();
        tx.start();
    }

    // ------------------------------------------------------------------ 工具

    private static void cancel(View key, View animView) {
        Animator old = RUNNING.get(key);
        if (old != null) {
            old.cancel();
            RUNNING.remove(key);
        }
    }

    static float dp(Context c, float value) {
        return value * c.getResources().getDisplayMetrics().density;
    }

    // ------------------------------------------------------------------ 页面切换（渐出 → 渐入）

    static long pageOutMs(Context c) {
        return duration(c, DUR_PAGE_OUT);
    }

    static long pageInMs(Context c) {
        return duration(c, DUR_PAGE_IN);
    }

    /** 新页面渐入：透明度和一点上移同时收拢；缩放为 0 时直接落位。 */
    static void pageIn(final View v) {
        if (v == null) return;
        Context c = v.getContext();
        long d = duration(c, DUR_PAGE_IN);
        v.animate().cancel();
        if (d == 0) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            return;
        }
        v.setAlpha(0f);
        v.setTranslationY(dp(c, PAGE_SHIFT_DP));
        v.animate().alpha(1f).translationY(0f).setDuration(d).setInterpolator(easeOut()).start();
    }

    /** 旧页面渐出（淡出 + 轻微上移），结束后回调；可被下一次 pageIn/pageOut 的 animate().cancel() 打断。 */
    static void pageOut(final View v, final Runnable after) {
        if (v == null) {
            if (after != null) after.run();
            return;
        }
        Context c = v.getContext();
        long d = duration(c, DUR_PAGE_OUT);
        v.animate().cancel();
        if (d == 0) {
            if (after != null) after.run();
            return;
        }
        v.animate().alpha(0f).translationY(-dp(c, PAGE_SHIFT_DP))
                .setDuration(d).setInterpolator(easeOut())
                .withEndAction(new Runnable() {
                    @Override public void run() {
                        if (after != null) after.run();
                    }
                }).start();
    }

    /** 线性渐变背景（左上 → 右下），圆角。startColor/endColor 为 0xAARRGGBB，radiusPx 为已换算的像素。 */
    static GradientDrawable linearGradient(int startColor, int endColor, float radiusPx) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{startColor, endColor});
        g.setCornerRadius(radiusPx);
        g.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        return g;
    }
}
