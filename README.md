# 网课小鲸鱼 StudyWhaleV2

> 安卓端学习通自动化学习辅助工具（MIT 开源）—— **纯离线现代 WebUI + 零第三方库依赖 + 整包仅 ~680 KB**。

App 内嵌官方扫码登录 → 自动读取课程与章节 → 后台保活 WebView 自动播放与可选 AI 辅助答题。无需安装学习通客户端，不连接任何第三方作者服务器，所有登录态与加密后的 API Key 均仅保存在用户本机。

---

## 核心特性

- **全离线现代 WebUI（`ModernUiShell`）**：前台界面打包为单文件零外部依赖的 `assets/modern_ui.html`，通过受限本地 WebView 渲染（`loadDataWithBaseURL` + 192 位随机闭包令牌校验 + 禁外网请求 + 禁 `file://` / `content://`），兼具现代卡片交互与极小体积。
- **底部悬浮毛玻璃四栏导航**：
  - **主页**：实时播放进度、扫码登录浮层、课程选择列表、一键开始/停止后台刷课；
  - **摸鱼**：按真实星期（日 ~ 六）对齐的月度摸鱼日历，严格区分「已刷课 / 打开过 / 无记录」，统计今日与累计时长；
  - **仪表盘**：近 7 天自动看课分钟柱状图、后台服务状态与实时运行日志；
  - **皮肤**：基于 [DESIGN.md](./DESIGN.md) 规范提供 **8 套主题 × 浅/深双模式（共 16 组色板）**，包含 **克劳德暖纸（Claude）**、**Linear 极光**、**Vercel 极简** 及 5 套经典主题，全部通过 WCAG AA（≥ 4.5:1）对比度自动化单测校验。
- **后台防冻结刷课引擎（`StudyWebService`）**：
  - 支持静音倍速播放（1.0x ~ 2.0x）、自动跳转下一节、文档/图片任务点处理及 `knowledge/cards` 动态 `enc` 校验参数提取（`CardsEnc`）；
  - 修改倍速、答题开关、正确率门槛或 API 配置均可**实时热推送**至运行中的后台脚本，无需重启任务；
  - 常驻通知栏实时展示课程章节与视频进度，支持一键停止。
- **自带 Key 的本地 AI 辅助答题（可选）**：
  - 支持任意 OpenAI 兼容 HTTPS 接口（默认预设 `https://api.deepseek.com/v1` + `deepseek-flash`）；不配置 Key 时仅自动观看视频，不答题、不提交；
  - 支持**预估正确率门槛**：AI 对每道题输出置信度，整卷平均置信度低于设定门槛或含主观题时自动跳过提交。

---

## 安全性与权限透明说明

### 1. 为什么需要 `SYSTEM_ALERT_WINDOW`（悬浮窗 / 显示在其他应用上层）权限？
本应用**不会**在屏幕上绘制任何悬浮广告、悬浮球或遮挡界面。申请该权限的唯一技术用途是在 `StudyWebService` 中挂载一个 **`alpha = 0.01f`、不可聚焦（`FLAG_NOT_FOCUSABLE`）、不可触摸（`FLAG_NOT_TOUCHABLE`）** 的隐藏 WebView 窗口，以防止国产 Android ROM 在应用切入后台或息屏后直接冻结未附着窗口的 WebView 视频渲染与 JS 定时器。

### 2. 多层安全加固设计
| 层面 | 安全措施 | 相关源码 |
| --- | --- | --- |
| **API Key 零明文落盘与零前端暴露** | 用户填写的 API Key 使用 Android Keystore 硬件级不可导出密钥（`AES-256-GCM`）加密存储在 `SharedPreferences`；注入 WebView 的配置仅含占位符 `__native__`，仅当原生 `gmXhrRaw` 请求目标与用户配置的 HTTPS AI 接口严格同源时，才在 Java 内存中完成请求头替换。 | `SecretStore.java`、`Prefs.java`、`StudyWebService.java` |
| **JS 桥一次性令牌与 SSRF 防护** | 所有 `@JavascriptInterface` 方法均强制校验 `SecureRandom` 生成的 192 位一次性随机令牌（常量时间比较）；`gmXhrRaw` 使用独立 `HttpURLConnection`（不携带 WebView Cookie、过滤危险请求头、禁自动重定向、拒绝明文 HTTP 及 `localhost` / 内网 / 云元数据 IP）。 | `NetGuard.java`、`ModernUiShell.java`、`StudyWebService.java` |
| **网络与备份隔离** | 全局 `usesCleartextTraffic="false"`，网络安全配置仅信任系统根证书（拒绝用户自签 CA 抓包）；关闭 `allowBackup` 并在 `data_extraction_rules.xml` 中排除云备份与设备迁移。 | `AndroidManifest.xml`、`res/xml/` |
| **构建期签名证书自动绑定** | `build.ps1` 在构建期从签名 `keystore` 自动提取证书 DER 的 SHA-256 生成 `BuildCert.java`，运行时由 `IntegrityGuard` 校验签名一致性与非 `debuggable` 状态，防止 Release 安装包被第三方篡改重签分发；同时开源自编译与 CI 构建也能自动绑定各自证书，开箱即用。 | `build.ps1`、`IntegrityGuard.java` |

> **安全边界声明**：客户端 R8 混淆与签名自检旨在提高第三方恶意改包分发门槛；在已获取 Root 权限或挂载运行时 Hook 框架（如 Frida）的设备上，设备所有者始终拥有最高控制权。因此本应用坚持**不在客户端内置任何开发者私有密钥或后端凭证**。

---

## 安装与使用指南

1. 从本仓库 [Releases](https://github.com/HHitCBW/StudyWhaleV2/releases) 下载最新 `StudyWhale-v*.apk` 并安装（支持 Android 8.0 / API 26 及以上）。
2. 打开应用，阅读首次使用说明后，进入右上角 **设置**：
   - 点击 **悬浮窗权限** → 允许「显示在其他应用上层」（后台防冻结必选）；
   - 点击 **忽略电池优化** → 加入后台运行白名单。
3. 回到 **主页** 点击「扫码登录」，使用学习通 App 扫码完成登录，应用将自动拉取课程列表。
4. 点选目标课程，等待章节与 `enc` 校验就绪后，点击 **开始刷课** 即可切入后台运行。
5. 如需启用 AI 答题，在 **设置 → AI 答题源** 中填入兼容 OpenAI 格式的 HTTPS 接口地址、模型名与 API Key 并保存。

---

## 目录结构

```text
StudyWhaleV2/
├─ AndroidManifest.xml
├─ DESIGN.md                      # UI 设计规范（色板、排版、间距与 WCAG 对比度约束）
├─ build.ps1                      # 无 Gradle 纯原生极速构建脚本（aapt2 + javac + R8 + zipalign + apksigner）
├─ proguard-rules.pro             # R8 压缩与混淆保留规则
├─ assets/
│  ├─ modern_ui.html              # 纯离线现代 WebUI 单页前端
│  ├─ userscript.js               # 内嵌自动化刷课脚本（衍生自 xuexitong-autostudy，MIT）
│  ├─ fetch_courses.js            # 同源课程列表抓取与解析脚本
│  ├─ fetch_chapters.js           # 同源章节状态与 enc 模板提取脚本
│  └─ LICENSE-userscript.txt      # 内嵌脚本原作者 MIT 许可声明
├─ res/                           # 应用图标、通知矢量图、网络安全与备份排除规则
├─ src/com/whale/studyhelper/
│  ├─ MainActivity.java           # 精简宿主 Activity、扫码浮层与学习通会话调度
│  ├─ ModernUiShell.java          # 安全离线现代 WebUI 容器
│  ├─ ModernUiBridge.java         # 现代 WebUI 状态序列化与动作路由协调器
│  ├─ ChaoxingModels.java         # 学习通课程/章节模型、JSON 解析与学习链接构造（纯 Java，可单测）
│  ├─ StudyWebService.java        # 前台保活服务、隐藏 WebView 与安全 gmXhr 桥
│  ├─ NetGuard.java               # 192 位令牌校验、学习通域名白名单与 SSRF 地址过滤
│  ├─ SecretStore.java            # Android Keystore AES-256-GCM 加解密
│  ├─ IntegrityGuard.java         # 运行时签名证书指纹与非调试态校验
│  ├─ CardsEnc.java               # knowledge/cards 章节 enc 提取器
│  ├─ FishLog.java                # 摸鱼日历与近 7 天看课时长统计
│  ├─ Themes.java                 # 8 套主题（浅/深共 16 组语义色板）
│  ├─ DeviceProfile.java          # 厂商 ROM 与 WebView 版本自适应策略
│  ├─ Prefs.java / StudyState.java / Haptics.java / UiMotion.java / ...
└─ tests/                         # 8 套零外部依赖纯 JVM 单元测试（共 425 项断言）
```

---

## 本地构建与单元测试

本项目采用**零 Gradle 纯原生工具链**构建，全量编译 + R8 混淆 + 签名仅需数秒。

### 环境要求
- Windows PowerShell 5.1+（或 PowerShell 7+）
- JDK 17+（需包含 `javac`、`java`、`keytool`）
- Android SDK Platform 34（`platforms;android-34`、`build-tools;34.0.0`，可选 `cmdline-tools;latest` 以启用 R8 混淆）

### 1. 运行全量 JVM 单元测试
```powershell
$plat = Join-Path $env:ANDROID_HOME "platforms\android-34\android.jar"
New-Item -ItemType Directory -Force -Path build\test-classes | Out-Null
$src = @(
  "src\com\whale\studyhelper\CardsEnc.java",
  "src\com\whale\studyhelper\FishLog.java",
  "src\com\whale\studyhelper\Gradients.java",
  "src\com\whale\studyhelper\Haptics.java",
  "src\com\whale\studyhelper\NetGuard.java",
  "src\com\whale\studyhelper\Prefs.java",
  "src\com\whale\studyhelper\SecretStore.java",
  "src\com\whale\studyhelper\SpringInterpolator.java",
  "src\com\whale\studyhelper\Themes.java",
  "src\com\whale\studyhelper\UiMotion.java"
)
$tests = Get-ChildItem tests\*.java | ForEach-Object FullName
javac --release 8 -encoding UTF-8 -classpath $plat -d build\test-classes @src @tests
foreach ($cls in @("CardsEncTest","FishLogTest","GradientsTest","NetGuardTest","SpringInterpolatorTest","ThemesTest","UiMotionTest")) {
  java -cp "build\test-classes;$plat" "com.whale.studyhelper.$cls"
}
```

### 2. 使用私有签名密钥构建 APK
> **切勿将 `keystore.jks` 提交到 Git 仓库！** 请在仓库目录外生成并保管你自己的签名密钥：

```powershell
# 首次构建可先在仓库外生成你自己的签名密钥：
keytool -genkeypair -v -keystore C:\path\to\my-release.jks -alias studywhale-release -keyalg RSA -keysize 2048 -validity 10000

# 配置环境变量并执行构建（build.ps1 会自动绑定你的证书指纹并产出签名 APK）：
$env:ANDROID_HOME = "D:\AndroidSDK" # 替换为你的 Android SDK 路径
$env:STUDYWHALE_KS = "C:\path\to\my-release.jks"
$env:STUDYWHALE_KS_PASS = "你的密钥库口令"
$env:STUDYWHALE_KEY_PASS = "你的密钥口令"
$env:STUDYWHALE_KEY_ALIAS = "studywhale-release"

powershell -ExecutionPolicy Bypass -File .\build.ps1
```
构建产物将输出至 `dist/StudyWhale-v2.12.3.apk`。仓库同时附带 GitHub Actions 工作流（[`.github/workflows/build.yml`](./.github/workflows/build.yml)），每次推送自动执行全部单元测试与构建验证。

---

## 问题反馈

遇到 BUG 或有功能建议，请统一在本仓库的 [GitHub Issues](https://github.com/HHitCBW/StudyWhaleV2/issues) 提交。在 App 内进入「设置 → GitHub Issues 反馈」会自动将 App 版本、机型、WebView 版本与最近 25 条脱敏运行日志复制到剪贴板，方便粘贴排查。

---

## 致谢与开源协议

- 本项目整体基于 [MIT License](./LICENSE) 开源。
- 内嵌学习通自动化脚本衍生自开源项目 `xuexitong-autostudy` / `cx-auto-study`（MIT License，详见 [`assets/LICENSE-userscript.txt`](./assets/LICENSE-userscript.txt)）。
- 仅供个人学习 WebView 自动化与 Android 安全架构研究使用，请勿用于任何违反学校或平台规定的商业用途。
