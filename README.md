# 网课小鲸鱼 StudyWhaleV2 (`v3.1.2`)

> 安卓端学习通自动化学习辅助工具（MIT 开源）—— **纯离线现代 WebUI + 零第三方库依赖 + 整包仅 ~200 KB**。

App 内嵌学习通官方扫码登录 → 自动读取课程与二级章节树 → 后台保活 WebView 自动播放与可选双源 AI 辅助答题。不连接任何第三方作者服务器，所有登录态与加密后的 API Key 均仅保存在用户本机。登录阶段需使用学习通 App 扫码（建议用另一台设备的学习通 App 扫码，或保存/截屏二维码后用本机学习通 App 扫一扫完成授权）。

---

## 核心特性（v3.0.0）

- **全离线现代 WebUI（`ModernUiShell`）**：前台界面打包为单文件零外部依赖的 `assets/modern_ui.html`，通过受限本地 WebView 渲染（`loadDataWithBaseURL` + 192 位随机闭包令牌校验 + 禁外网请求 + 禁 `file://` / `content://`），兼具现代卡片交互与极小体积。
- **底部悬浮毛玻璃四栏导航**：
  - **主页**：实时播放进度、扫码登录浮层、两级课程/章节树多选与队列管理、一键开始/停止后台刷课；
  - **摸鱼**：按真实星期（日 ~ 六）对齐的月度摸鱼日历，严格区分「已刷课 / 打开过 / 无记录」，统计今日与累计时长；
  - **仪表盘**：近 7 天自动看课分钟柱状图、后台服务状态、实时运行日志，以及 **待复核错题队列** 与 **本地智能题库缓存** 管理标签页；
  - **皮肤**：基于 [DESIGN.md](./DESIGN.md) 规范提供 **8 套主题 × 浅/深双模式（共 16 组色板）**，包含 **克劳德暖纸（Claude）**、**Linear 极光**、**Vercel 极简** 及 5 套经典主题，全部通过 WCAG AA（≥ 4.5:1）对比度自动化单测校验。
- **两级课程/章节树多选与顺序解锁模式（`StudyPlanManager`）**：
  - 支持多选课程并展开每门课的二级章节列表，按需切换「全部未完成章节 / 自定义勾选章节」；
  - 支持开启**顺序解锁模式**：每完成一节后原生拉取并解析最新章节状态，逐节解锁推进，并在当前课程完成后自动衔接队列中的下一门课程。
- **后台防冻结刷课引擎（`StudyWebService`）**：
  - 支持静音倍速播放（1.0x ~ 2.0x）、自动跳转下一节、文档/图片任务点处理及 `knowledge/cards` 动态 `enc` 校验参数提取（`CardsEnc`）；
  - 修改倍速、答题开关、正确率门槛、挂机护栏或 AI 配置均可**实时热推送**至运行中的后台服务，无需重启任务；
  - 常驻通知栏实时展示课程章节、学习计划进度与视频进度，支持一键停止。
- **双源 AI 容灾切换与一键连通性探测（`AiRouter`、`AiProbe`）**：
  - 支持任意 OpenAI 兼容 HTTPS 接口（默认预设 `https://api.deepseek.com/v1` + `deepseek-flash`），并可配置**备用 AI 源**；当主源发生网络异常、`401/402/403/429` 或 `5xx` 时自动无缝回退至备用源，并自动按目标端点改写模型名与兼容字段；不配置 Key 时仅自动观看视频，不答题、不提交；
  - 设置页内置**一键连通性测试**（`AiProbe`），实时检测主/备 AI 接口连通性、延迟与模型可用性。
- **主观题禁自动提交与待复核队列（`ReviewQueueStore`）**：
  - 严格执行**平均置信度门槛（AI 自评，不代表真实得分）**与**主观题禁自动提交**策略：自动提交统一由设置中的全局开关控制，整卷平均置信度低于门槛或包含主观题时强制跳过提交，避免误交低分答卷；
  - 被跳过的低置信度题目与主观题自动写入本地待复核队列（按题目指纹去重，最多保留 300 条 FIFO 持久化记录），支持仪表盘全量检索、按题型筛选、分批加载，主观题支持保存个人笔记，客观题支持修订入库。
- **本地智能题库缓存与 SAF 零权限导入/导出（`QuizCacheStore`）**：
  - 自动以 SHA-256 题目指纹缓存客观题答案（仅缓存单选、多选、填空、判断，严禁缓存主观题与未知题型），二次命中直接零 Token 作答；
  - 通过 Android 系统存储访问框架（SAF）实现 JSON 题库导入/导出，**零存储权限**，导入时严格校验 5 MB 体积上限、Schema 版本与规范指纹（防止伪造指纹投毒）。
- **挂机护栏与卡死看门狗告警（`GuardPolicy`、`Watchdog`）**：
  - **挂机护栏**：支持「仅 Wi-Fi 学习」（脱离 Wi-Fi 自动暂停并阻断原生网络请求，防止偷跑移动流量）、「低电量自动暂停」（充电时自动豁免）以及「定时停止」（墙钟倒计时到期自动停服）；
  - **卡死看门狗与高优先级告警**：持续监测播放进度（护栏暂停与 60 秒答题宽限期自动冻结计数），连续卡顿 90 秒触发软重载（最多 2 次），若仍卡死或触发验证码/滑块拦截则发送高优先级通知提醒用户介入。
- **应用内手动检查更新（`UpdateChecker`）**：
  - 在设置页点击「检查更新」时手动请求官方 GitHub Releases 最新版本信息，并严格校验下载链接白名单，不后台静默联网。

---

## 安全性与权限透明说明

### 1. 为什么需要 `SYSTEM_ALERT_WINDOW`（悬浮窗 / 显示在其他应用上层）权限？
本应用**不会**在屏幕上绘制任何悬浮广告、悬浮球或遮挡界面。申请该权限的唯一技术用途是在 `StudyWebService` 中挂载一个 **`alpha = 0.01f`、不可聚焦（`FLAG_NOT_FOCUSABLE`）、不可触摸（`FLAG_NOT_TOUCHABLE`）** 的隐藏 WebView 窗口，以防止国产 Android ROM 在应用切入后台或息屏后直接冻结未附着窗口的 WebView 视频渲染与 JS 定时器。

### 2. 网络状态检测与本地题库导入/导出权限说明
- **`ACCESS_NETWORK_STATE`（普通权限）**：仅用于「仅 Wi-Fi 护栏」实时判断设备当前是否处于 Wi-Fi 网络环境。该权限属于 Android 系统普通权限，安装时由系统自动授予，无需运行时弹窗授权，也不会读取移动运营商或定位信息。
- **SAF 零权限题库导入/导出**：题库 JSON 的导入与导出完全通过 Android 原生存储访问框架（`ACTION_OPEN_DOCUMENT` / `ACTION_CREATE_DOCUMENT`）由用户主动选择单个文件完成，**不申请** `READ_EXTERNAL_STORAGE`、`WRITE_EXTERNAL_STORAGE` 或 `MANAGE_EXTERNAL_STORAGE` 等任何存储权限。

### 3. 多层安全加固设计
| 层面 | 安全措施 | 相关源码 |
| --- | --- | --- |
| **主/备 API Key 零明文落盘与零前端暴露** | 用户填写的主、备 AI API Key 均使用 Android Keystore 硬件级不可导出密钥（`AES-256-GCM`）加密存储在 `SharedPreferences`；注入 WebView 的配置仅含占位符 `__native__`，仅当原生 `gmXhrRaw` 请求目标与用户配置的 HTTPS AI 接口严格同源时，才在 Java 内存中完成请求头替换与备用源回退。 | `SecretStore.java`、`Prefs.java`、`AiRouter.java`、`StudyWebService.java` |
| **JS 桥一次性令牌与 SSRF 防护** | 所有 `@JavascriptInterface` 方法均强制校验 `SecureRandom` 生成的 192 位一次性随机令牌（常量时间比较）；`gmXhrRaw` 与 `AiProbe` 使用独立 `HttpURLConnection`（不携带 WebView Cookie、过滤危险请求头、禁自动重定向、拒绝明文 HTTP 及 `localhost` / 内网 / 云元数据 IP）。 | `NetGuard.java`、`AiProbe.java`、`ModernUiShell.java`、`StudyWebService.java` |
| **SAF 题库防投毒与更新链接白名单** | 本地题库导入强制限制 5 MB 体积、校验 `schemaVersion` 与每条记录的规范 SHA-256 题目指纹，且原子落盘；手动更新检查固定官方仓库 API，并强制校验下载链接前缀白名单。 | `QuizCacheStore.java`、`UpdateChecker.java` |
| **网络与备份隔离** | 全局 `usesCleartextTraffic="false"`，网络安全配置仅信任系统根证书（拒绝用户自签 CA 抓包）；关闭 `allowBackup` 并在 `data_extraction_rules.xml` 中排除云备份与设备迁移。 | `AndroidManifest.xml`、`res/xml/` |
| **构建期签名证书自动绑定** | `build.ps1` 在构建期从签名 `keystore` 自动提取证书 DER 的 SHA-256 生成 `BuildCert.java`，运行时由 `IntegrityGuard` 校验签名一致性与非 `debuggable` 状态，防止 Release 安装包被第三方篡改重签分发；同时开源自编译与 CI 构建也能自动绑定各自证书，开箱即用。 | `build.ps1`、`IntegrityGuard.java` |

> **安全边界声明**：客户端 R8 混淆与签名自检旨在提高第三方恶意改包分发门槛；在已获取 Root 权限或挂载运行时 Hook 框架（如 Frida）的设备上，设备所有者始终拥有最高控制权。因此本应用坚持**不在客户端内置任何开发者私有密钥或后端凭证**。

---

## 安装与使用指南

1. 从本仓库 [Releases](https://github.com/HHitCBW/StudyWhaleV2/releases) 下载最新 `StudyWhale-v3.1.2.apk` 并安装（支持 Android 8.0 / API 26 及以上）。
2. 打开应用，阅读首次使用说明后，进入右上角 **设置**：
   - 点击 **悬浮窗权限** → 允许「显示在其他应用上层」（启动后台刷课必选；拒绝后仍可浏览课程与本地复核）；
   - 点击 **忽略电池优化** → 加入后台运行白名单（建议）；
   - 按需配置 **挂机护栏**（仅 Wi-Fi、低电量暂停、定时停止）与 **检查更新**。
3. 回到 **主页** 点击「登录学习通（扫码）」，使用另一台设备的学习通 App 扫码（或截屏后在本机学习通 App 扫一扫）完成登录，应用将自动拉取课程列表。
4. 勾选一门或多门目标课程，可展开二级章节树自定义章节或开启**顺序解锁模式**，点击 **开始刷课** 即可切入后台运行。
5. 如需启用 AI 答题，在 **设置 → AI 答题源** 中填入主/备 OpenAI 兼容 HTTPS 接口地址、模型名与 API Key，可使用「测试连通性」验证后再保存；在 **仪表盘** 中可随时管理待复核题目与本地题库缓存（支持 SAF 导入/导出 JSON）。

---

## 目录结构

```text
StudyWhaleV2/
├─ AndroidManifest.xml            # v3.1.2 (versionCode=53, minSdk=26, targetSdk=34)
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
│  ├─ MainActivity.java           # 精简宿主 Activity、扫码浮层、SAF 文件选择与会话调度
│  ├─ ModernUiShell.java          # 安全离线现代 WebUI 容器
│  ├─ ModernUiBridge.java         # 现代 WebUI 状态序列化与动作路由协调器
│  ├─ StudyWebService.java        # 前台保活服务、隐藏 WebView、双源 AI 桥与护栏/看门狗调度
│  ├─ StudyPlanManager.java       # 两级课程/章节多选队列与顺序解锁状态机
│  ├─ ChaoxingModels.java         # 学习通课程/章节模型、原生 HTML 章节解析与链接构造
│  ├─ AiRouter.java               # 主/备双 AI 容灾路由与请求体改写器
│  ├─ AiProbe.java                # AI 接口一键连通性与模型可用性探测器
│  ├─ GuardPolicy.java            # 仅 Wi-Fi / 低电量 / 定时停止挂机护栏状态机
│  ├─ Watchdog.java               # 播放卡顿 90s 软重载与告警看门狗状态机
│  ├─ QuizCacheStore.java         # SHA-256 指纹本地智能题库缓存与 SAF 校验导入/导出
│  ├─ ReviewQueueStore.java       # 低置信度与主观题待复核持久化队列
│  ├─ UpdateChecker.java          # 手动 GitHub Releases 版本检查与下载链接白名单校验
│  ├─ MiniJson.java               # 零依赖纯 Java JSON 解析与序列化工具
│  ├─ NetGuard.java               # 192 位令牌校验、学习通域名白名单与 SSRF 地址过滤
│  ├─ GmXhrSession.java           # 原生桥接请求会话管理
│  ├─ SecretStore.java            # Android Keystore AES-256-GCM 加解密
│  ├─ IntegrityGuard.java         # 运行时签名证书指纹与非调试态校验
│  ├─ CardsEnc.java               # knowledge/cards 章节 enc 提取器
│  ├─ FishLog.java                # 摸鱼日历与近 7 天看课时长统计
│  ├─ Themes.java                 # 8 套主题（浅/深共 16 组语义色板）
│  ├─ DeviceProfile.java          # 厂商 ROM 与 WebView 版本自适应策略
│  └─ Prefs.java / StudyState.java / Gradients.java / Haptics.java / SpringInterpolator.java / UiMotion.java
└─ tests/
   ├─ *Test.java                  # 18 套零外部依赖纯 JVM 单元测试
   └─ js/                         # 4 套 Node.js 策略与 v3 回归测试
```

---

## 本地构建与单元测试

本项目采用**零 Gradle 纯原生工具链**构建，全量编译 + R8 混淆 + 签名仅需数秒。

### 环境要求
- Windows PowerShell 5.1+（或 PowerShell 7+）
- JDK 17+（需包含 `javac`、`java`、`keytool`）
- Node.js 20+（用于运行 JS 策略与回归测试）
- Android SDK Platform 34（`platforms;android-34`、`build-tools;34.0.0`，可选 `cmdline-tools;latest` 以启用 R8 混淆）

### 1. 运行全量 Node.js 策略与回归测试（4 套）
```powershell
node tests\js\auto_submit_policy.test.js
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
node tests\js\p0_entries_integration.test.js
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
node tests\js\epoch_and_claim_regression.test.js
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
node tests\js\v3_features_regression.test.js
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
```

### 2. 运行全量 JVM 单元测试（18 套）
```powershell
$env:ANDROID_HOME = "D:\AndroidSDK" # 替换为你的 Android SDK 路径
$plat = Join-Path $env:ANDROID_HOME "platforms\android-34\android.jar"
New-Item -ItemType Directory -Force -Path build\test-classes | Out-Null
$src = @(
  "src\com\whale\studyhelper\AiProbe.java",
  "src\com\whale\studyhelper\AiRouter.java",
  "src\com\whale\studyhelper\CardsEnc.java",
  "src\com\whale\studyhelper\ChaoxingModels.java",
  "src\com\whale\studyhelper\FishLog.java",
  "src\com\whale\studyhelper\GmXhrSession.java",
  "src\com\whale\studyhelper\Gradients.java",
  "src\com\whale\studyhelper\GuardPolicy.java",
  "src\com\whale\studyhelper\Haptics.java",
  "src\com\whale\studyhelper\MiniJson.java",
  "src\com\whale\studyhelper\NetGuard.java",
  "src\com\whale\studyhelper\Prefs.java",
  "src\com\whale\studyhelper\QuizCacheStore.java",
  "src\com\whale\studyhelper\ReviewQueueStore.java",
  "src\com\whale\studyhelper\SecretStore.java",
  "src\com\whale\studyhelper\SpringInterpolator.java",
  "src\com\whale\studyhelper\StudyPlanManager.java",
  "src\com\whale\studyhelper\Themes.java",
  "src\com\whale\studyhelper\UiMotion.java",
  "src\com\whale\studyhelper\UpdateChecker.java",
  "src\com\whale\studyhelper\Watchdog.java"
)
$tests = @(
  "tests\AiProbeTest.java",
  "tests\AiRouterTest.java",
  "tests\CardsEncTest.java",
  "tests\ChaoxingModelsTest.java",
  "tests\FishLogTest.java",
  "tests\GmXhrSessionTest.java",
  "tests\GradientsTest.java",
  "tests\GuardPolicyTest.java",
  "tests\MiniJsonTest.java",
  "tests\NetGuardTest.java",
  "tests\QuizCacheStoreTest.java",
  "tests\ReviewQueueStoreTest.java",
  "tests\SpringInterpolatorTest.java",
  "tests\StudyPlanManagerTest.java",
  "tests\ThemesTest.java",
  "tests\UiMotionTest.java",
  "tests\UpdateCheckerTest.java",
  "tests\WatchdogTest.java"
)
javac --release 8 -encoding UTF-8 -classpath $plat -d build\test-classes @src @tests
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
foreach ($cls in @(
  "AiProbeTest",
  "AiRouterTest",
  "CardsEncTest",
  "ChaoxingModelsTest",
  "FishLogTest",
  "GmXhrSessionTest",
  "GradientsTest",
  "GuardPolicyTest",
  "MiniJsonTest",
  "NetGuardTest",
  "QuizCacheStoreTest",
  "ReviewQueueStoreTest",
  "SpringInterpolatorTest",
  "StudyPlanManagerTest",
  "ThemesTest",
  "UiMotionTest",
  "UpdateCheckerTest",
  "WatchdogTest"
)) {
  Write-Host "Running $cls..."
  java -cp "build\test-classes;$plat" "com.whale.studyhelper.$cls"
  if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}
```

### 3. 使用私有签名密钥构建 APK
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
构建产物将输出至 `dist/StudyWhale-v3.1.1.apk`（Release 混淆后约 ~200 KB）。仓库同时附带 GitHub Actions 工作流（[`.github/workflows/build.yml`](./.github/workflows/build.yml)），每次推送自动执行全部 4 套 Node.js 测试、18 套 JVM 单元测试与 APK 构建验证。

---

## 问题反馈

遇到 BUG 或有功能建议，请统一在本仓库的 [GitHub Issues](https://github.com/HHitCBW/StudyWhaleV2/issues) 提交。在 App 内进入「设置 → GitHub Issues 反馈」会自动将 App 版本、机型、WebView 版本与最近 25 条脱敏运行日志复制到剪贴板，方便粘贴排查。

---

## 致谢与开源协议

- 本项目整体基于 [MIT License](./LICENSE) 开源。
- 内嵌学习通自动化脚本衍生自开源项目 `xuexitong-autostudy` / `cx-auto-study`（MIT License，详见 [`assets/LICENSE-userscript.txt`](./assets/LICENSE-userscript.txt)）。
- 仅供个人学习 WebView 自动化与 Android 安全架构研究使用，请勿用于任何违反学校或平台规定的商业用途。
