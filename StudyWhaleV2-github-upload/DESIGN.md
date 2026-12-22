# DESIGN.md — 网课小鲸鱼 (StudyWhaleV2)

> 基于 `awesome-design-md` 规范体系为 Android 原生应用定制的视觉设计系统，融合 **Claude 暖纸白**、**Linear 极光暗夜** 与 **Vercel 极简高对比** 三套现代设计语言，针对中文移动界面排版与 WCAG AA 无障碍对比度校准。

---

## 1. Core Principles（核心设计原则）

1. **克制与呼吸感**：宁可留白，不堆装饰。卡片采用 `18dp` 内边距与 `14dp` 垂直节奏，信息分组一眼可读。
2. **光影克制（Border-First Elevation）**：去掉 Android 原生 `Button` 生硬的 `StateListAnimator` 投影；浅色模式仅使用 `1dp` 细腻描边 + `1dp` 极轻浮层，深色模式完全采用线性边框区分层级（Linear 风格）。
3. **无障碍硬约束**：所有主题的浅色/深色两组语义色，正文/次级字/按钮字/提示字均必须通过 **WCAG 2.1 AA（≥ 4.5:1）**，由 `tests/ThemesTest.java` 在编译前强制校验。
4. **中文排版校准**：标题收敛字号与紧凑字距（`-0.02em`），正文保持舒适可读性，避免大粗字堆砌带来的压迫感。

---

## 2. Design Tokens（设计变量）

### 2.1 精选大厂主题色板（`Themes.java`）

| 主题 ID | 名称 | 灵感来源 | 浅色背景 / 表面 / 强调色 | 深色背景 / 表面 / 强调色 |
| :--- | :--- | :--- | :--- | :--- |
| `claude` | **克劳德暖纸**（默认） | Anthropic Claude | `#FAF9F5` / `#FFFFFF` / `#B85434` | `#141413` / `#1E1D1B` / `#E89272` |
| `linear` | **Linear 极光** | Linear App | `#F7F8FA` / `#FFFFFF` / `#4F5BD5` | `#08090A` / `#121316` / `#8A96FF` |
| `vercel` | **Vercel 极简** | Vercel Geist | `#FAFAFA` / `#FFFFFF` / `#111111` | `#000000` / `#111111` / `#EDEDED` |
| `ocean` | 鲸鱼蓝 | 原版经典 | `#F2F4F8` / `#FFFFFF` / `#2563EB` | `#0B1220` / `#151F31` / `#7DA2FF` |
| `jade` / `amber` / `violet` / `graphite` | 青竹 / 暖橘 / 紫藤 / 石墨 | 原版保留 | 原版语义色完整保留 | 原版语义色完整保留 |

### 2.2 圆角与间距（Spacing & Radius）

- **页面卡片（Card）**：圆角 `20dp`，内边距 `18dp`，卡片底部外边距 `14dp`，边框 `1dp`。
- **操作按钮（Button）**：圆角 `14dp`，最小高度 `48dp`（满足触控热区），水平内边距 `16dp`，移除默认阴影。
- **输入框（EditText）**：圆角 `14dp`，最小高度 `48dp`，内边距 `14dp × 12dp`，`1dp` 细腻描边。
- **侧栏抽屉（Drawer）**：右侧两角圆角，保留 Claude 式留缝预览背景。

### 2.3 排版层级（Typography）

- **页面大标题（Hero Title）**：`34sp` Bold，紧凑字距。
- **卡片标题（Card Title）**：`18sp` Bold，`letterSpacing = -0.02f`，底部留白 `10dp`。
- **正文（Body）**：`15sp–16sp`，高对比 `INK`。
- **按钮文字（Button Label）**：`15sp` Bold，`letterSpacing = 0.01f`，`allCaps = false`。
- **次要说明（Muted / Caption）**：`13sp–14sp`，`MUTED`（对比度 ≥ 4.5:1）。

---

## 3. Component Rules（组件行为规范）

- **主按钮（Primary）**：纯色 `ACCENT` 填充 + `ON_PRIMARY` 文字，保留果冻按压回弹（`UiMotion.pressBounce`）与柔和涟漪，无原生突兀黑阴影。
- **次级按钮（Secondary）**：`SOFT_BG` 填充 + `1dp SOFT_STROKE` 描边 + `SOFT_TEXT` 文字，圆角 `14dp`。
- **禁用态（Disabled）**：透明度统一降至 `0.38f`，视觉语义明确。
