package com.whale.studyhelper;

/** 主题配色单测：用 WCAG 标准公式验证各语义色对比度，并校验主题数据完整。 */
public class ThemesTest {
    static int passed = 0, failed = 0;

    static void check(String name, boolean cond, String detail) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL " + name + " -> " + detail); }
    }

    /** 相对亮度（sRGB，WCAG 2.1）。 */
    static double lum(int argb) {
        double[] c = new double[3];
        c[0] = ((argb >> 16) & 0xFF) / 255.0;
        c[1] = ((argb >> 8) & 0xFF) / 255.0;
        c[2] = (argb & 0xFF) / 255.0;
        for (int i = 0; i < 3; i++) {
            c[i] = c[i] <= 0.03928 ? c[i] / 12.92 : Math.pow((c[i] + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }

    /** 对比度，返回 1.0~21.0。 */
    static double contrast(int fg, int bg) {
        double a = lum(fg), b = lum(bg);
        double hi = Math.max(a, b), lo = Math.min(a, b);
        return (hi + 0.05) / (lo + 0.05);
    }

    static void requireAA(String label, int fg, int bg, double min) {
        double r = contrast(fg, bg);
        check(label, r >= min, String.format("%s vs %s = %.2f:1 (need %.2f)",
                hex(fg), hex(bg), r, min));
    }

    static String hex(int c) { return String.format("#%06X", c & 0xFFFFFF); }

    public static void main(String[] args) {
        check("theme count == 8", Themes.ALL.length == 8, "got " + Themes.ALL.length);
        check("default byId(claude)", Themes.byId("claude").id.equals("claude"), "mismatch");
        check("ocean still present", Themes.byId("ocean") == Themes.ALL[0], "mismatch");
        check("linear present", Themes.byId("linear").id.equals("linear"), "mismatch");
        check("vercel present", Themes.byId("vercel").id.equals("vercel"), "mismatch");
        check("unknown id falls back", Themes.byId("nope") == Themes.ALL[0], "mismatch");
        check("null id falls back", Themes.byId(null) == Themes.ALL[0], "mismatch");
        check("unique ids", uniqueIds(), "duplicate id");

        for (Themes.Theme t : Themes.ALL) {
            check(t.id + " has name", t.name != null && !t.name.isEmpty(), "empty name");
            check(t.id + " light/dark present", t.light != null && t.dark != null, "null palette");

            // 浅色组
            Themes.Palette p = t.light;
            requireAA(t.id + "-L ink/surface", p.ink, p.surface, 4.5);
            requireAA(t.id + "-L muted/surface", p.muted, p.surface, 4.5);
            requireAA(t.id + "-L navy/surface", p.navy, p.surface, 4.5);
            requireAA(t.id + "-L softText/softBg", p.softText, p.softBg, 4.5);
            requireAA(t.id + "-L onPrimary/accent", p.onPrimary, p.accent, 4.5);
            requireAA(t.id + "-L hint/inputBg", p.hint, p.inputBg, 4.5);
            requireAA(t.id + "-L logText/surface", p.logText, p.surface, 4.5);

            // 深色组
            p = t.dark;
            requireAA(t.id + "-D ink/surface", p.ink, p.surface, 4.5);
            requireAA(t.id + "-D muted/surface", p.muted, p.surface, 4.5);
            requireAA(t.id + "-D navy/surface", p.navy, p.surface, 4.5);
            requireAA(t.id + "-D softText/softBg", p.softText, p.softBg, 4.5);
            requireAA(t.id + "-D onPrimary/accent", p.onPrimary, p.accent, 4.5);
            requireAA(t.id + "-D hint/inputBg", p.hint, p.inputBg, 4.5);
            requireAA(t.id + "-D logText/surface", p.logText, p.surface, 4.5);
        }
        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }

    static boolean uniqueIds() {
        for (int i = 0; i < Themes.ALL.length; i++)
            for (int j = i + 1; j < Themes.ALL.length; j++)
                if (Themes.ALL[i].id.equals(Themes.ALL[j].id)) return false;
        return true;
    }
}
