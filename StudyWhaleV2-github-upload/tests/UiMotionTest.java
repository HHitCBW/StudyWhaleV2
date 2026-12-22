package com.whale.studyhelper;

/** UiMotion 纯逻辑单测：不依赖 Android 运行时，验证时长换算与交错延迟计算。 */
public class UiMotionTest {
    static int passed = 0, failed = 0;

    static void eq(String name, long got, long want) {
        if (got == want) { passed++; System.out.println("PASS " + name + " = " + got); }
        else { failed++; System.out.println("FAIL " + name + " want=" + want + " got=" + got); }
    }

    static void check(String name, boolean cond) {
        if (cond) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) {
        // 动画缩放 = 1：原样
        eq("card scale1", UiMotion.applyScale(UiMotion.DUR_CARD_IN, 1f), 360L);
        eq("press scale1", UiMotion.applyScale(UiMotion.DUR_PRESS, 1f), 140L);
        eq("stagger scale1", UiMotion.applyScale(UiMotion.STAGGER, 1f), 70L);

        // 缩放 = 0：用户关闭动画，全部瞬时
        eq("card scale0", UiMotion.applyScale(UiMotion.DUR_CARD_IN, 0f), 0L);
        eq("progress scale0", UiMotion.applyScale(UiMotion.DUR_PROGRESS, 0f), 0L);

        // 缩放 = 0.5：折半
        eq("card scale0.5", UiMotion.applyScale(360L, 0.5f), 180L);
        eq("stagger scale0.5", UiMotion.applyScale(70L, 0.5f), 35L);

        // 负数按 0 处理（防御性）
        eq("negative scale", UiMotion.applyScale(360L, -1f), 0L);

        // 交错延迟：第 i 张 = i * stagger(scale=1)
        for (int i = 0; i < 5; i++) {
            long delay = i * UiMotion.applyScale(UiMotion.STAGGER, 1f);
            check("stagger index " + i + " = " + delay, delay == (long) i * 70L);
        }
        // 交错延迟（半速）
        check("stagger half index4", 4 * UiMotion.applyScale(UiMotion.STAGGER, 0.5f) == 140L);

        // 时长都在合理区间：不拖沓（≤450ms）、不闪现（>0）
        // progress 补间取 420ms：每秒 tick 一次，补间需接近一拍才顺滑
        long[] durs = {UiMotion.DUR_CARD_IN, UiMotion.DUR_PRESS, UiMotion.DUR_PROGRESS,
                UiMotion.DUR_TEXT, UiMotion.DUR_POP, UiMotion.DUR_MENU,
                UiMotion.DUR_PAGE_OUT, UiMotion.DUR_PAGE_IN};
        for (int i = 0; i < durs.length; i++) {
            check("duration #" + i + " sane", durs[i] >= 140L && durs[i] <= 450L);
        }

        // 缩放/位移常量在克制范围：进场位移 8~20dp，按压 0.94~0.98，弹入 0.9~0.97
        check("card shift sane", UiMotion.CARD_SHIFT_DP >= 8f && UiMotion.CARD_SHIFT_DP <= 20f);
        check("menu shift sane", UiMotion.MENU_SHIFT_DP >= 8f && UiMotion.MENU_SHIFT_DP <= 20f);
        check("page shift sane", UiMotion.PAGE_SHIFT_DP >= 4f && UiMotion.PAGE_SHIFT_DP <= 20f);
        eq("page out scale1", UiMotion.applyScale(UiMotion.DUR_PAGE_OUT, 1f), 150L);
        eq("page in scale1", UiMotion.applyScale(UiMotion.DUR_PAGE_IN, 1f), 240L);
        eq("page in scale0", UiMotion.applyScale(UiMotion.DUR_PAGE_IN, 0f), 0L);
        check("press scale sane", UiMotion.PRESS_SCALE >= 0.94f && UiMotion.PRESS_SCALE <= 0.98f);
        check("pop-from sane", UiMotion.POP_FROM >= 0.9f && UiMotion.POP_FROM <= 0.97f);

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
