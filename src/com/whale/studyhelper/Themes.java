package com.whale.studyhelper;

/**
 * 主题配色。每套主题含浅色 / 深色两组语义色，字段与 MainActivity.applyTheme 一一对应。
 *
 * 设计约束：
 * - INK（正文）在 SURFACE 上、MUTED（次级）在 SURFACE 上、SOFT_TEXT 在 SOFT_BG 上，
 *   对比度均 ≥ 4.5:1（WCAG AA），由 tests/ThemesTest.java 用标准公式逐套验证；
 * - 强调色 BLUE 上放 ON_PRIMARY（按钮字）≥ 4.5:1；
 * - 纯数据，无 Android 依赖，可 JVM 单测。
 *
 * 换主题只需在菜单里选一套写进 Prefs，MainActivity 读取后 recreate()。
 */
final class Themes {
    /** 一组完整语义色，顺序与 MainActivity 的字段一致。 */
    static final class Palette {
        final int bg, surface, stroke, navy, ink, muted, hint, accent, onPrimary;
        final int softBg, softStroke, softText, inputBg, inputStroke, logText, ripple;
        Palette(int bg, int surface, int stroke, int navy, int ink, int muted, int hint,
                int accent, int onPrimary, int softBg, int softStroke, int softText,
                int inputBg, int inputStroke, int logText, int ripple) {
            this.bg = bg; this.surface = surface; this.stroke = stroke; this.navy = navy;
            this.ink = ink; this.muted = muted; this.hint = hint; this.accent = accent;
            this.onPrimary = onPrimary; this.softBg = softBg; this.softStroke = softStroke;
            this.softText = softText; this.inputBg = inputBg; this.inputStroke = inputStroke;
            this.logText = logText; this.ripple = ripple;
        }
    }

    static final class Theme {
        final String id;
        final String name;
        final Palette light;
        final Palette dark;
        Theme(String id, String name, Palette light, Palette dark) {
            this.id = id; this.name = name; this.light = light; this.dark = dark;
        }
        Palette of(boolean darkMode) { return darkMode ? dark : light; }
    }

    static final Theme[] ALL = new Theme[]{
            // 1. 鲸鱼蓝（原默认）—— 保留经典
            new Theme("ocean", "鲸鱼蓝",
                    new Palette(0xFFF2F4F8, 0xFFFFFFFF, 0xFFDDE3EC, 0xFF0B2A5B, 0xFF1E2A3B,
                            0xFF5B6B82, 0xFF5A6B82, 0xFF2563EB, 0xFFFFFFFF,
                            0xFFEAF1FF, 0xFFC7D8FA, 0xFF1B438C, 0xFFF7F9FC, 0xFFD5DEEB,
                            0xFF475569, 0x332563EB),
                    new Palette(0xFF0B1220, 0xFF151F31, 0xFF25324A, 0xFFE6EDF7, 0xFFE6EDF7,
                            0xFF9AA8BD, 0xFF8FA0B8, 0xFF7DA2FF, 0xFF06122B,
                            0xFF1B2B4A, 0xFF2D4166, 0xFFB9CCFF, 0xFF101A2B, 0xFF2A3A55,
                            0xFFB6C2D6, 0x407DA2FF)),
            // 2. 青竹 —— 沉静的墨绿松石
            new Theme("jade", "青竹",
                    new Palette(0xFFF1F6F4, 0xFFFFFFFF, 0xFFD7E6E0, 0xFF0C3B33, 0xFF162B26,
                            0xFF4F635D, 0xFF4E625C, 0xFF0F766E, 0xFFFFFFFF,
                            0xFFE3F2ED, 0xFFBFDCCF, 0xFF0B5249, 0xFFF5F9F7, 0xFFD0E2DB,
                            0xFF43564F, 0x330F766E),
                    new Palette(0xFF0A1512, 0xFF12211D, 0xFF22332D, 0xFFE2F1EA, 0xFFE6F0EA,
                            0xFF9DB3AA, 0xFF93AA9F, 0xFF66C7B5, 0xFF04201A,
                            0xFF173029, 0xFF28453A, 0xFFB6E4D4, 0xFF0E1D18, 0xFF26382F,
                            0xFFAFC3B9, 0x4066C7B5)),
            // 3. 暖橘 —— 明亮温暖
            new Theme("amber", "暖橘",
                    new Palette(0xFFFBF6F1, 0xFFFFFFFF, 0xFFEADFD3, 0xFF5A2E0B, 0xFF33251B,
                            0xFF6E5A48, 0xFF6B5846, 0xFFB45309, 0xFFFFFFFF,
                            0xFFFCEBD8, 0xFFF0D3AC, 0xFF7A3D06, 0xFFFFFAF5, 0xFFEAD9C8,
                            0xFF5E4B3B, 0x33B45309),
                    new Palette(0xFF17110B, 0xFF241A11, 0xFF3A2C1E, 0xFFF6E9D8, 0xFFF2E8DB,
                            0xFFBFA98F, 0xFFB5A087, 0xFFE5A65B, 0xFF2A1503,
                            0xFF33240F, 0xFF4C3620, 0xFFF1CD98, 0xFF1C140D, 0xFF3A2B1C,
                            0xFFD4C0A6, 0x40E5A65B)),
            // 4. 紫藤 —— 优雅冷静
            new Theme("violet", "紫藤",
                    new Palette(0xFFF6F3FA, 0xFFFFFFFF, 0xFFE2DAEE, 0xFF33195E, 0xFF251B33,
                            0xFF635A73, 0xFF61586F, 0xFF6D28D9, 0xFFFFFFFF,
                            0xFFEFE7FB, 0xFFD6C4F0, 0xFF4C1D95, 0xFFFAF7FD, 0xFFE3D9EF,
                            0xFF534962, 0x336D28D9),
                    new Palette(0xFF100C17, 0xFF1B1526, 0xFF2E2540, 0xFFEDE5F7, 0xFFEDE7F4,
                            0xFFAC9DBF, 0xFFA294B6, 0xFFB69AE8, 0xFF180B2E,
                            0xFF271B3C, 0xFF3B2C57, 0xFFDCCBF3, 0xFF140F1D, 0xFF30263F,
                            0xFFC3B4D4, 0x40B69AE8)),
            // 5. 石墨 —— 高对比中性灰（几乎无彩，适合夜间）
            new Theme("graphite", "石墨",
                    new Palette(0xFFF2F3F5, 0xFFFFFFFF, 0xFFDCDFE4, 0xFF1A1D23, 0xFF181B21,
                            0xFF58606D, 0xFF575F6C, 0xFF334155, 0xFFFFFFFF,
                            0xFFE8EAEE, 0xFFCFD4DC, 0xFF1F2937, 0xFFF7F8FA, 0xFFD8DCE3,
                            0xFF4B5563, 0x33334155),
                    new Palette(0xFF0B0D11, 0xFF16191F, 0xFF2A2E37, 0xFFE8EAF0, 0xFFE9ECF2,
                            0xFF9BA3B0, 0xFF929AA8, 0xFFA9B6CC, 0xFF0B1018,
                            0xFF1D222B, 0xFF333A47, 0xFFD5DCE8, 0xFF101319, 0xFF2C323D,
                            0xFFB7C0CD, 0x40A9B6CC)),
            // 6. 克劳德暖纸（DESIGN.md 精选）—— Anthropic Claude 暖羊皮纸 + 陶土橙
            new Theme("claude", "克劳德暖纸",
                    new Palette(0xFFFAF9F5, 0xFFFFFFFF, 0xFFE8E5DC, 0xFF1F1E1C, 0xFF262522,
                            0xFF64615A, 0xFF636059, 0xFFB85434, 0xFFFFFFFF,
                            0xFFF6ECE7, 0xFFE9D2C8, 0xFF8C3B21, 0xFFFDFCF9, 0xFFE2DFD5,
                            0xFF57544E, 0x33B85434),
                    new Palette(0xFF141413, 0xFF1E1D1B, 0xFF32302C, 0xFFF3F1EA, 0xFFECEAE2,
                            0xFFA8A49A, 0xFF9E9A90, 0xFFE89272, 0xFF230E06,
                            0xFF2B221E, 0xFF45342D, 0xFFF5BFA9, 0xFF181715, 0xFF35332E,
                            0xFFBEB9AE, 0x40E89272)),
            // 7. Linear 极光（DESIGN.md 精选）—— 曜石黑 + 靛蓝微光
            new Theme("linear", "Linear 极光",
                    new Palette(0xFFF7F8FA, 0xFFFFFFFF, 0xFFE2E5EC, 0xFF13151B, 0xFF1C1F26,
                            0xFF5A6070, 0xFF596070, 0xFF4F5BD5, 0xFFFFFFFF,
                            0xFFEEF0FD, 0xFFD3D8FA, 0xFF3640A8, 0xFFFAFBFD, 0xFFDCDEE8,
                            0xFF4C5262, 0x334F5BD5),
                    new Palette(0xFF08090A, 0xFF121316, 0xFF242730, 0xFFF4F5F8, 0xFFEAECEF,
                            0xFF9BA1B0, 0xFF949AA9, 0xFF8A96FF, 0xFF0A0D29,
                            0xFF191C2B, 0xFF2C314D, 0xFFC5CCFF, 0xFF0D0E12, 0xFF262A36,
                            0xFFB4BAC8, 0x408A96FF)),
            // 8. Vercel 极简（DESIGN.md 精选）—— 极致黑白高对比
            new Theme("vercel", "Vercel 极简",
                    new Palette(0xFFFAFAFA, 0xFFFFFFFF, 0xFFE5E5E5, 0xFF000000, 0xFF171717,
                            0xFF666666, 0xFF666666, 0xFF111111, 0xFFFFFFFF,
                            0xFFF2F2F2, 0xFFDADADA, 0xFF171717, 0xFFFAFAFA, 0xFFDCDCDC,
                            0xFF525252, 0x26000000),
                    new Palette(0xFF000000, 0xFF111111, 0xFF262626, 0xFFFFFFFF, 0xFFEDEDED,
                            0xFFA1A1A1, 0xFF9B9B9B, 0xFFEDEDED, 0xFF000000,
                            0xFF1C1C1C, 0xFF333333, 0xFFEDEDED, 0xFF0A0A0A, 0xFF2B2B2B,
                            0xFFB8B8B8, 0x33FFFFFF))
    };

    static final String DEFAULT_ID = "claude";

    static Theme byId(String id) {
        if (id != null) {
            for (int i = 0; i < ALL.length; i++) if (ALL[i].id.equals(id)) return ALL[i];
        }
        return ALL[0];
    }

    private Themes() {}
}
