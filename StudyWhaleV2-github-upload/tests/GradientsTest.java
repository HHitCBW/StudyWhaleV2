package com.whale.studyhelper;

/** 渐变皮肤单测：验证固定深色文字在 8 组渐变两端均达 WCAG AA（≥4.5:1）。 */
public class GradientsTest {
    static int passed = 0, failed = 0;

    static void check(String name, boolean cond, String detail) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL " + name + " -> " + detail); }
    }

    static double lum(int argb) {
        double[] c = new double[3];
        c[0] = ((argb >> 16) & 0xFF) / 255.0;
        c[1] = ((argb >> 8) & 0xFF) / 255.0;
        c[2] = (argb & 0xFF) / 255.0;
        for (int i = 0; i < 3; i++)
            c[i] = c[i] <= 0.03928 ? c[i] / 12.92 : Math.pow((c[i] + 0.055) / 1.055, 2.4);
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }

    static double contrast(int fg, int bg) {
        double a = lum(fg), b = lum(bg);
        return (Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05);
    }

    static String hex(int c) { return String.format("#%06X", c & 0xFFFFFF); }

    public static void main(String[] args) {
        check("gradient count == 8", Gradients.ALL.length == 8, "got " + Gradients.ALL.length);
        check("byId none -> null", Gradients.byId("none") == null, "should be null");
        check("byId unknown -> null", Gradients.byId("zzz") == null, "should be null");
        check("byId g1 works", Gradients.byId("g1") == Gradients.ALL[0], "mismatch");
        check("unique ids", unique(), "dup id");

        for (Gradients.Gradient g : Gradients.ALL) {
            check(g.id + " has name", g.name != null && !g.name.isEmpty(), "empty");
            double a = contrast(Gradients.ON_GRADIENT, g.start);
            double b = contrast(Gradients.ON_GRADIENT, g.end);
            double worst = Math.min(a, b);
            check(g.id + " " + g.name + " text contrast >= 4.5", worst >= 4.5,
                    String.format("ON_GRADIENT on %s=%.2f %s=%.2f (worst %.2f)",
                            hex(g.start), a, hex(g.end), b, worst));
            // 渐变两端不能是同一个色（否则不叫渐变）
            check(g.id + " has two distinct stops", g.start != g.end, "same color");
        }
        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    static boolean unique() {
        for (int i = 0; i < Gradients.ALL.length; i++)
            for (int j = i + 1; j < Gradients.ALL.length; j++)
                if (Gradients.ALL[i].id.equals(Gradients.ALL[j].id)) return false;
        return true;
    }
}
