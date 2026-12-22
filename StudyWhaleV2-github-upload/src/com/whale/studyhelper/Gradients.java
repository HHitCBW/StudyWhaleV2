package com.whale.studyhelper;

/**
 * 渐变皮肤：8 组浅色马卡龙渐变，来自一组色彩搭配分享。
 * 只用在「顶栏标题区 / 卡片顶部装饰条 / 更新公告条」这类只承载深色文字或纯装饰的位置，
 * 不铺满卡片正文区——次级灰字在部分渐变端点上对比度不足（≤4.1:1）。
 *
 * 渐变区上的文字统一用固定深色 {@link #ON_GRADIENT}，在全部 8 组的两端均 ≥ 4.5:1
 * （tests/GradientsTest.java 逐组验证）。深浅模式都用这个深色，因为渐变本身永远是浅色。
 *
 * 纯数据，无 Android 依赖，可 JVM 单测。
 */
final class Gradients {
    static final class Gradient {
        final String id;
        final String name;
        final int start; // 0xAARRGGBB
        final int end;
        Gradient(String id, String name, int start, int end) {
            this.id = id; this.name = name; this.start = start; this.end = end;
        }
    }

    /** 渐变区文字固定深色：在最深的端点 #D89CA6 上仍有 6.36:1。 */
    static final int ON_GRADIENT = 0xFF1E2A3B;

    /** 表示不使用渐变（保持纯色主题）。 */
    static final String NONE_ID = "none";

    static final Gradient[] ALL = new Gradient[]{
            new Gradient("g1", "奶油紫", 0xFFFFFFD0, 0xFFD2CDFF),
            new Gradient("g2", "藕粉",   0xFFD89CA6, 0xFFFFC5CE),
            new Gradient("g3", "晴空粉", 0xFFDBDDFF, 0xFFFFD0D0),
            new Gradient("g4", "青柠霜", 0xFFDDFFC2, 0xFFEEE1FF),
            new Gradient("g5", "薄荷蓝", 0xFFCFFFBD, 0xFFB9DFFF),
            new Gradient("g6", "暖阳蓝", 0xFFFFFFD0, 0xFFD8EFFF),
            new Gradient("g7", "蜜桃薄荷", 0xFFACFFF1, 0xFFFFDCDC),
            new Gradient("g8", "云橘蓝", 0xFFFFEAE1, 0xFFB6FAFF)
    };

    static Gradient byId(String id) {
        if (id != null) {
            for (int i = 0; i < ALL.length; i++) if (ALL[i].id.equals(id)) return ALL[i];
        }
        return null; // none / 未知 → 不用渐变
    }

    private Gradients() {}
}
