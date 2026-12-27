# StudyWhale v3.0 设计文档

> 日期：2026-12-27  
> 目标版本：`v3.0.0`（`versionCode = 50`，`versionName = "3.0.0"`）  
> 基线版本：`v2.12.4`（`20a525a`）

---

## 1. 背景与目标（Intent & Why）

StudyWhaleV2 在 `v2.12.4` 已经打下了“零第三方依赖、整包 ~150 KB、全离线现代 WebUI、多层安全隔离、强稳定性回归测试”的坚实基础，但目前仍定位在**单课程学习通基础挂机工具**，存在若干高频使用痛点：
- 配置 AI 接口缺少即时验证手段，主源限流/超时容易中断答题；
- 一次只能刷一门课、无法选定起点或跳过指定章节，夜间挂机缺少 Wi-Fi/电量/定时护栏，出现卡死或验证码/登录失效时难以及时感知；
- 已答过的题目没有离线复用机制，被安全跳过的主观题或低置信度题目缺乏集中复核入口。

**v3.0 的核心意图**：在不破坏轻量化（零三方库、纯本地无作者服务器）与既有安全底线的前提下，将学习通单平台体验升级为**全自动队列连刷 + 挂机护栏自愈 + 离线 AI 题库与人工复核闭环**的完整大版本。

---

## 2. 范围、非目标与反目标

### 2.1 目标（Goals，共 9 项）
1. **AI 接口一键连通性测试**：在设置页独立测试主/备 AI 接口，10 秒内返回连通状态、响应耗时与脱敏错误分类。
2. **主备双 AI 源自动切换**：独立配置并加密存储备用 AI 源；主源遇到 HTTP `429`、`5xx` 或连接/读取超时时，由原生层自动透明降级到备用源重试一次。
3. **应用内轻量「检查更新」**：用户手动触发，直连 GitHub Releases 公开 API 比对版本，展示新版更新日志并跳转下载页。
4. **工程打扫与文档同步**：清理 0 引用旧原生 UI 死代码（`AvatarStore.java`、`RailIconView.java`），同步更新 `README.md` 版本、体积、架构与单测说明。
5. **课程-章节两级树形多选与顺序连刷**：课程列表支持多选与展开；勾选课程默认全选该课所有未完成且未锁定的章节，展开后可自由勾选/取消任意未锁章节（含手动勾选已完成章节重刷），支持多选课程与多选自定义章节组合；点击「开始刷课」后由后台按序逐课、逐选定章节无缝连刷，单课选定章节刷完后后台自动拉取下一门已选课程的章节与 `enc` 入口续刷，全部完成后推送通知并自动停止服务。
6. **挂机护栏**：支持「仅 Wi-Fi 运行」「低电量自动暂停（充电豁免）」「定时停止（含倒计时）」。
7. **异常强提醒与防卡死自愈**：新增进度看门狗（播放卡死自动软重载，超限告警）、登录失效高优通知直达扫码、疑似验证码/滑块检测告警。
8. **离线题库缓存与待复核题目闭环**：高置信度 AI 答案本地归一化缓存复用（支持 SAF 标准 JSON 导入/导出）；被跳过的主观题/低置信度题/作业题进入「待复核清单」供人工对照补交。

### 2.2 非目标（Non-Goals）
- **不做多网课平台适配**（智慧树、雨课堂、中国大学 MOOC 等留待后续结合社区 Issue 与真机实测推进）。
- **不引入任何第三方库、Gradle、Kotlin、AndroidX 或 `.so` 原生库**。
- **不建设云端同步、共享题库后端或作者中转服务器**。
- **不改变既有 4 栏液态玻璃底栏导航结构**（保持 `主页` · `摸鱼` · `仪表盘` · `皮肤` + 顶栏 `设置`）。

### 2.3 反目标（Anti-Goals）
出现以下任意一条即视为实现失败：
- 破坏既有 9 套 Java 单元测试或既有 JS 安全防线回归测试（仅允许按 5.10 的「主观题一刀切不自动提交」决策定向更新原简答题自动提交断言，其余防误交/防串台/防伪造断言必须 100% 保持通过）；
- 主/备真实 API Key 泄露到 `localStorage`、WebView JS、运行日志、诊断剪贴板或导出的题库 JSON；
- 缓存命中的答案绕过既有的 DOM 回读校验、`evaluateAutoSubmit` 或一次性 Submit Claim 闸门；
- 正式签名 APK 体积失控膨胀（目标严格控制在 **≤ 230 KB**）；
- 覆盖升级安装后丢失 `v2.12.4` 原有配置、加密 Key 或摸鱼日历记录。

---

## 3. 硬约束（Constraints）

- **运行环境与构建**：Android 8.0+（`minSdk 26` / `targetSdk 34`），沿用 `build.ps1` 纯原生构建链（`aapt2 + javac --release 8 + R8 + zipalign + apksigner`）。
- **权限最小化**：
  - 仅在 `AndroidManifest.xml` 新增普通权限 `android.permission.ACCESS_NETWORK_STATE`（用于检测 Wi-Fi 网络状态，无需运行时授权弹窗）；
  - 电量与充电状态通过 `ACTION_BATTERY_CHANGED` 粘性广播获取（无需权限）；
  - 题库 JSON 导入导出通过系统 SAF（`ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT`）完成，无需申请存储权限。
- **网络安全**：
  - 所有出站请求强制经过 `NetGuard.isAllowedBridgeUrl`（仅公网 HTTPS、禁重定向、禁私网/链路本地/云元数据 IP）；
  - 「检查更新」严格限定请求 `https://api.github.com/repos/HHitCBW/StudyWhaleV2/releases/latest`，跳转 URL 校验前缀为 `https://github.com/HHitCBW/StudyWhaleV2/`；
  - 后台服务 WebView 仍严格限定在 `NetGuard.isTrustedWebUrl` 学习通 HTTPS 域名内。
- **兼容性**：沿用 `study_whale_prefs` SharedPreferences 文件名与既有键名，所有新增键提供安全默认值，确保从 `v2.12.4` 覆盖升级平滑无损。

---

## 4. 方案评估与选型（Approaches）

在正式设计前评估了两种实现路线：

| 维度 | 方案 1：延续全离线 WebUI + 轻量 JSON 模块分层（**已选定**） | 方案 2：重功能拆为原生 Activity + SQLite |
| --- | --- | --- |
| 数据存储 | `filesDir` 私有目录下原子读写标准 JSON（`quiz_cache.json`、`review_queue.json`），零迁移负担、原生支持导出/导入 | `SQLiteOpenHelper` 建表与版本迁移，导入/导出需额外序列化 |
| 界面承接 | 全在 `assets/modern_ui.html` 内分区承载，天然复用 8 套浅/深 16 组色板与动效 | 需手写多套原生 Android 布局并单独维护 16 组主题适配 |
| 后台解耦 | 在 `src/` 抽离多个纯 Java 无 UI 模块，全部可接入 JVM 单测 | 逻辑分散在多 Activity 与 Cursor 适配层，单测成本高 |
| 体积与维护 | 整包可控在 180 ~ 210 KB，延续薄宿主架构 | 代码量翻倍，违背已完成的薄宿主重构方向 |
| 权衡代价 | `modern_ui.html` 体积增长，需严格模块化分段；超大规模（数万题）下 JSON 读写不如 SQLite | 上万题查询略快，但对普通学生数百~数千题场景收益不明显 |

**选型结论**：采用 **方案 1**，并按 **3 个递进阶段**实施与验收，每阶段确保全量 JVM + JS 测试与 APK 构建通过。

---

## 5. 分阶段详细架构设计

### Phase 1：AI 路由增强、应用内检查更新与工程打扫

#### 5.1 主备双 AI 源配置与原生透明降级
- **持久化扩展（`Prefs.java`）**：
  - 新增键：`K_API_BACKUP_ENABLED`（boolean，默认 `false`）、`K_API_BACKUP_BASE`（默认 `""`）、`K_API_BACKUP_MODEL`（默认 `""`）、`K_API_BACKUP_KEY_ENC`（通过 `SecretStore.encrypt/decrypt` 独立 AES-256-GCM 加密）。
  - 保留 `K_API_BASE` / `K_API_MODEL` / `K_API_KEY_ENC` 语义不变；备用源仅在 `enabled == true` 且三项均有效（`https://` 地址 + 非空模型 + 非空加密 Key）时视为可用。
- **原生透明降级（`AiRouter.java` + `StudyWebService.gmXhrRaw`）**：
  - 当 `gmXhrRaw` 检测到请求命中主 AI 源（`NetGuard.isSameAiOrigin(url, Prefs.apiBase(ctx))`）并完成首次请求后，将结果交由纯 Java 决策方法 `AiRouter.shouldFallback(httpCode, ioException, backupConfigured)` 判断：
    - 触发条件：主源发生连接/读取超时/网络异常，或 HTTP 状态码为 `429` 或 `500..599`（**不**对 `400` 语法错或 `401` 密钥错静默降级？——**设计决定**：`401`/`402`/`403`/`429`/`5xx`/网络超时均允许降级到备用源，唯独 `2xx` 和 `400` 参数错误不降级，最大化挂机不中断概率；并在日志明确打印主源失败码）。
  - 降级执行（仍在同一 `GmXhrSession.CallHandle` 与 `reqEpoch` 内，受 `handle.isCancelled()` 严格约束）：
    1. 用 `NetGuard.isAllowedBridgeUrl` 校验备用源 URL；
    2. 构造新连接指向备用源完整 `chat/completions` URL，将 `Authorization` 替换为 `Bearer <decryptedBackupKey>`；
    3. 使用 `AiRouter.rewriteRequestBody(requestBodyJson, backupUrl, backupModel)` 替换顶层 JSON 的 `"model"` 字段；**［工程默认决策］**当目标备用源 URL 与模型名均不包含 `deepseek` 时自动剥离顶层非标准字段 `"thinking"`，避免严格校验参数的 OpenAI 兼容备源返回 `400 Bad Request`；其余 messages/temperature 等字段原样透传；
    4. `StudyState.log("主 AI 源异常(" + reason + ")，已自动切换备用源：" + backupModel, "warn")`；
    5. 仅降级重试 1 次，防止递归风暴。
  - **安全收益**：JS 侧无需感知备用 Key 或备用地址，两套 Key 均永不离开原生 Java 内存。

#### 5.2 AI 一键连通性测试（`AiProbe.java`）
- **触发入口**：`ModernUiBridge` 新增动作 `testAi`（参数 `"primary"` 或 `"backup"`），在 `MainActivity` 独立单线程后台执行（不依赖 `StudyWebService` 是否启动）。
- **请求构造**：
  - 对目标配置（未保存的表单草稿需先提示保存，或直接测试已保存配置——**设计决定**：允许前端传入当前表单里的 `base` / `model` 与可选新填 `key`；若前端 `key` 为空则回退读取本机已加密保存的对应 Key，测试时绝不落盘、绝不回显 Key）；
  - 校验 `NetGuard.isAllowedBridgeUrl`，发送最小 `POST /chat/completions`：`{"model":"...","messages":[{"role":"user","content":"hi"}],"max_tokens":1}`，连接超时 8s、读取超时 12s，禁重定向。
- **结果回传**：通过 `ModernUiShell` 异步回调 `window.__whaleAiTestResult(json)`，结构：
  ```json
  {
    "slot": "primary",
    "ok": true,
    "latencyMs": 640,
    "httpCode": 200,
    "category": "ok",
    "message": "连接成功（640 ms）"
  }
  ```
- 错误分类由纯 Java `AiProbe.classify(httpCode, bodySnippet, exception)` 统一映射（`auth_error` 401/403、`quota_or_rate` 402/429、`model_not_found` 404、`bad_endpoint` 非 JSON/HTML、`timeout`、`tls_or_network`），可独立 JVM 单测。

#### 5.3 应用内轻量「检查更新」（`UpdateChecker.java`）
- **触发方式**：仅响应用户在设置页主动点击「检查更新」（动作 `checkUpdate`），禁止启动时自动联网。
- **请求与校验**：
  - 仅请求常量地址 `https://api.github.com/repos/HHitCBW/StudyWhaleV2/releases/latest`（经 `NetGuard.isAllowedBridgeUrl` 校验，连接超时 8s，读超时 10s，禁重定向）；
  - 纯 Java `UpdateChecker.parseAndCompare(currentVersionName, responseJson)` 负责提取 `tag_name`、`name`、`body`（截断前 600 字）、`html_url`（强制校验前缀 `https://github.com/HHitCBW/StudyWhaleV2/`），并按语义化版本 `major.minor.patch` 数值比较判断是否 `hasUpdate`；
  - 回传 `window.__whaleUpdateResult(json)`；用户点击「前往下载」调用动作 `openExternalUrl`，原生侧再次校验 URL 前缀为 `https://github.com/HHitCBW/StudyWhaleV2/` 后拉起系统浏览器。

#### 5.4 工程打扫与版本推进
- 删除已确认 0 引用的 `src/com/whale/studyhelper/AvatarStore.java` 与 `src/com/whale/studyhelper/RailIconView.java`；确认无关联测试引用后更新 `README.md` 与 `AndroidManifest.xml`（`versionCode="50"`, `versionName="3.0.0"`）。

---

### Phase 2：课程-章节两级多选连刷、挂机护栏与异常自愈

#### 5.5 课程-章节两级树形多选模型（`StudyPlanManager.java` + `ChaoxingModels.java`）
用一套统一的树形选择模型替代割裂的“单课/队列/跳过”概念：**勾选了就刷，没勾选就不刷**。

- **选择状态模型（纯 Java，独立可单测，持久化至 `Prefs.K_STUDY_PLAN_JSON`）**：
  - 每门被选中的课程对应一条 `CourseSelection`（按勾选顺序排列，支持拖动或上下微调执行顺序）：
    - `courseKey` / `courseId` / `clazzId` / `cpi` / `title` / `teacher` / `entryHref`
    - `selectionMode`：
      - `"ALL_PENDING"`（**默认模式**：勾选课程但未展开自定义时即为此状态；实际执行时动态选定该课全部 `!finished && !unlock` 的章节，避免首页一次性并发拉取全部课程章节拖慢加载与触发风控）；
      - `"CUSTOM"`（展开课程并自定义勾选后进入此状态，携带显式有序集合 `selectedChapterIds: List<String>`，允许包含已完成章节以支持重刷，但锁定章节 `unlock == true` 不可选）。
    - `sequentialUnlock`（boolean，课程级「闯关自动刷新解锁」开关，持久化保存）：专为学习通“学完本节才解锁下一节”的闯关课程设计；当课程章节中检测到存在 `unlock == true`（未解锁章节）时，前端在课程行/展开区显式高亮该开关供一键开启（默认 `false`，也可在课程展开顶部随时切换）。
  - **三态联动规则**：
    - 勾选一门未选课程 → 加入计划，`selectionMode = "ALL_PENDING"`（若该课章节已加载，界面直接把所有 `!finished && !unlock` 章节显示为勾选态）；
    - 取消勾选一门已选课程 → 从计划中移除；
    - 展开任意课程 → 若尚未拉取该课章节，前端显示加载态并触发 `expandCourse(courseKey)` 拉取该课章节缓存到内存（按 `courseKey` 缓存）；
    - 展开后勾选/取消任意单章 → 自动将该课切换为 `CUSTOM` 模式并更新 `selectedChapterIds`：
      - 若勾选数量变为 `0` → 自动取消该课程选中；
      - 若在未选课程展开后直接勾选某章 → 自动将该课程加入计划（`CUSTOM` 模式）；
      - 若 `selectedChapterIds` 恰好等于全部 `!finished && !unlock` 章节 → 课程行显示「全选态」；若仅为子集或包含已完成章 → 课程行显示「半选态 + 已选 N 节」徽标；
    - 提供快捷操作：展开区内提供「全选未完成 / 取消全选」一键切换。

- **目标章节解析（`ChaoxingModels.resolveTargetChapters`）**：
  - 输入：`List<Chapter> allChapters` + `CourseSelection selection`；
  - 输出：按课程原顺序排好的待刷目标章节列表 `List<Chapter>`：
    - `ALL_PENDING`：过滤 `!ch.finished && !ch.unlock`；
    - `CUSTOM`：按目录顺序过滤 `selection.selectedChapterIds.contains(ch.id) && !ch.unlock`。
  - 列表首个元素即为本课起始章节；其余未在目标列表中的章节 ID 自动作为 `skipIds` 或直接由目标列表驱动跳转。

- **前后端交互协议**：
  - `ModernUiBridge.buildStateJson` 下发：
    - `courses` 每项附带 `{ selected, selectionMode, checkState: "none"|"all"|"partial", selectedCount, orderIndex, chaptersLoaded, chapters: [...] }`（仅已展开或已缓存章节的课程附带 `chapters` 数组，保持快照轻量）；
    - `planSummary`：`{ selectedCourseCount, currentIndex, currentCourseTitle }`；
  - 新增动作：`toggleCourseSelect(courseKey)`、`expandCourse(courseKey)`、`toggleChapterSelect({ courseKey, chapterId })`、`selectAllPendingChapters(courseKey)`、`clearCourseChapters(courseKey)`、`moveCourseOrder({ courseKey, delta })`、`toggleSequentialUnlock({ courseKey, enabled })`。

- **计划与账号生命周期规则［工程默认决策］**：
  - **运行期间改计划**：允许随时修改后续未刷课程/章节并立即持久化生效；若用户取消勾选当前正在播放的课程或当前章，服务立即切换至下一个仍被勾选的目标章（若计划已空则优雅停服）；
  - **停止/完成后语义**：手动停止后再次点击「开始刷课」，按已选计划中首个未完成的目标章继续（对于 `CUSTOM` 中用户显式勾选的已完成章按列表顺序推进）；全部已选目标刷完自动停止后保留勾选状态但重置运行游标，避免重复勾选；
  - **退出登录（`resetLogin`）**：强制清空 `K_STUDY_PLAN_JSON` 与内存章节缓存（防止换号后旧 `courseId/clazzId/cpi` 串号）；本地题库 `quiz_cache.json` 与待复核 `review_queue.json` 默认跨账号保留（用户可在仪表盘手动清空）。

#### 5.6 多课程/自定义章节无缝连刷调度（`StudyWebService.java` + `userscript.js`）
- **统一原生抓取章节与 `enc` 链路［工程默认决策］**：
  - 为避免 `mooc1.chaoxing.com`（播放页）与 `mooc2-ans.chaoxing.com`（目录接口）的跨 Origin CORS 冲突，也不在 `StudyWebService.webView` 里引入复杂的双模式抓取状态机，新增纯 Java 原生抓取与解析器 `ChaoxingModels.parseChaptersFromHtml(html)`（可独立 JVM 单测）：使用 `HttpURLConnection` 携带 `CookieManager.getInstance().getCookie(url)` 与 `DESKTOP_UA` 直接请求 `studentcourse` HTML 并解析全部章节与入口 `enc`；
  - 前台展开课程、未展开课程首次启动、以及后台队列自动切下一门课，**全部复用同一条原生抓取 + `CardsEnc.fetch` 补 `enc` 链路**；仅当 `CardsEnc.fetch` 取不到 `enc` 时，做一次原 `entryHref` 兜底，仍失败则记录日志并推告警后顺延跳过该课。
- **统一原生驱动跨章推进［工程默认决策］**：
  - 不论 `ALL_PENDING` 还是 `CUSTOM`，开刷前均经 `ChaoxingModels.resolveTargetChapters(chapters, selection)` 产出有序目标章节列表 `List<Chapter>`，由 `StudyWebService` 维护当前课的 `targetChapters` 与 `chapterIndex`；
  - `userscript.js` 在单章所有任务点完成时（不再依赖容易因折叠目录失效的页面 DOM 点击跳节），直接调用受 192 位令牌保护的 `__cxBridge.chapterFinished(chapterId, reason)`（若脚本处于独立桌面浏览器环境无桥接则保留原 `clickNextSection()` 兜底）；
  - `StudyWebService.StudyBridge.chapterFinishedRaw(token, chapterId, reason)` 校验令牌后：
    1. 推进到当前课的下一个目标章节 `nextChapter` → 按需通过 `CardsEnc.fetch` 获取该章专属 `enc` → `ChaoxingModels.buildStudyUrl` 构造新 URL → 调用 `startStudyUrl(...)` 精准加载（彻底解决跨章复用旧 `enc` 失效与折叠目录点不到的问题）；
    2. **闯关模式动态重拉解锁（当 `currentSelection.sequentialUnlock == true` 且当前静态目标列表已到达末尾）**：
       - 在非 `PAUSE_NO_WIFI` 状态下，按有界退避间隔（`3s -> 6s -> 12s`，最多重试 3 次，受服务生命周期取消约束）自动重新调用 `ChaoxingModels.fetchChaptersNative` 拉取最新目录；
       - 若发现新的 `!finished && !unlock` 章节（且非刚刷完的 `chapterId`）：动态更新本课目标队列、立即拉取该新章专属 `enc` 并 `startStudyUrl` 无缝继续闯关；
       - 若 3 次重拉后发现全课已全部 `finished`（无剩余 `unlock` 章节）：按本课完成正常切往下一门已选课程；
       - 若 3 次重拉后仍有 `unlock == true` 章节（例如本章主观题未提交卡住解锁或教师设置了定时开放）：推送 `study_web_alert` 高优告警通知“闯关受阻：下一节尚未解锁（可能需补交测验或等待开放）”，跳过本课避免死循环（若有下一门已选课程则顺延继续，否则停服）。
    3. 若当前课所有目标章节已全部完成（非闯关模式，或闯关已全部通关），向 `StudyPlanManager` 请求下一门已选课程 `nextSelection = planManager.advanceNext()`：
       - 无下一门课：刷新摸鱼日志、发送“已选课程与章节全部刷完”通知、优雅停止前台服务；
       - 有下一门课：复用上述原生链路拉取该课章节与起始章 `enc`；若目标列表为空自动顺延到再下一门；否则更新 `StudyState.queueProgress`（如 `第 2/3 门`）并调用 `startStudyUrl(...)` 无缝开刷。

#### 5.7 挂机护栏（`GuardPolicy.java`）
- **配置项（`Prefs.java`）**：
  - `K_GUARD_WIFI_ONLY`（boolean，默认 `false`）
  - `K_GUARD_MIN_BATTERY`（int，取值 `0/10/15/20/30`，默认 `0` 表示关闭）
  - `K_GUARD_TIMER_MINUTES`（int，取值 `0/30/60/120/180`，默认 `0` 表示不限）
- **纯 Java 决策器（`GuardPolicy.evaluate(config, snapshot)`）**：
  - 输入 `Snapshot`：`{ onWifi, batteryPct, isCharging, elapsedSeconds }`；
  - 返回 `Decision`：`RUN`、`PAUSE_NO_WIFI`、`PAUSE_LOW_BATTERY`、`STOP_TIMER_EXPIRED`；
  - 规则优先级：`STOP_TIMER_EXPIRED` > `PAUSE_NO_WIFI` > `PAUSE_LOW_BATTERY`（**当 `isCharging == true` 时豁免低电量暂停**）> `RUN`；
  - **边界语义［工程默认决策］**：
    - 定时停止按**墙钟时间**倒计时（从启动开始计时，暂停期间照常倒数，到点必停）；
    - 开启「仅 Wi-Fi」但当前处于移动网络时点「开始刷课」：**允许启动服务并立即进入 `PAUSE_NO_WIFI` 等待态**（通知栏提示“等待 Wi-Fi 连接后自动开始”），连上 Wi-Fi 后自动起播；
    - 处于 `PAUSE_NO_WIFI` 期间，原生层同步阻断 `gmXhrRaw`（AI 请求）与后台自动切课联网请求，确保不消耗移动流量。
- **服务侧执行（`StudyWebService` `1s ticker`）**：
  - `STOP_TIMER_EXPIRED`：记录日志、发送通知“已达定时时长，刷课已自动停止”、优雅停止服务；
  - `PAUSE_*`：向 `webView` 注入暂停视频指令（`window.__cxGuardPause && window.__cxGuardPause(true, reason)`），标记 `StudyState.guardPauseReason`，暂停看门狗卡死计时与摸鱼时长累加，通知栏显示暂停原因；
  - 状态恢复 `RUN`：自动调用 `window.__cxGuardPause(false, '')` 恢复播放，继续计时。

#### 5.8 异常强提醒与防卡死自愈（`Watchdog.java`）
- **双通知渠道**：
  - 保留 `study_web_guard`（`IMPORTANCE_LOW`）用于静默常驻进度；
  - 新增 `study_web_alert`（`IMPORTANCE_HIGH`，开启震动与横幅提示），通知 ID `20362`，用于以下 3 类高优告警（含去重冷却，避免刷屏）：
    1. **播放卡死看门狗（`Watchdog` 纯 Java 状态机）**：
       - 仅在 `serviceRunning && !guardPaused && !videoPaused && videoDur > 0` 且最近 60 秒内无答题活动日志时累加停滞秒数 `stalledSec`；
       - 一旦 `videoCur` 变化或切换 URL，`stalledSec` 与连续重载次数 `reloadAttempts` 归零；
       - `stalledSec >= 90`：若 `reloadAttempts < 2`，`reloadAttempts++`、记录日志并自动软重载当前章节（`startStudyUrl(currentUrl, ...)`）；若 `reloadAttempts >= 2`，推送高优告警通知“播放多次卡死，请检查网络或章节状态”并暂停看门狗等待人工处理。
    2. **登录失效告警**：`handleNeedLogin()` 额外通过 `study_web_alert` 发送高优通知，点击 `PendingIntent` 带 `EXTRA_OPEN_LOGIN = true`，`MainActivity` 收到后直接弹出扫码登录浮层。
    3. **疑似验证码 / 滑块检测（已确认 2A 策略）**：`userscript.js` 在页面加载与轮询周期内检测学习通验证码/滑块特征（如 `#captcha`、`.cx_captcha`、`.yidun_popup`、可见文本含“请完成安全验证/向右拖动滑块”），命中后去重触发 `__cxBridge.captchaDetected(detail)` → 原生立即暂停播放、标记告警状态并发送 `study_web_alert` 高优通知；用户点击通知回到 App 后展示清晰引导提示（暂停/重新扫码或前往学习通 App 完成验证后再续刷），不引入前台窗口切换风险。

---

### Phase 3：离线题库缓存与待复核题目闭环

#### 5.9 归一化指纹与本地题库缓存（`QuizCacheStore.java`）
- **文件与原子持久化**：
  - 存放路径：`ctx.getFilesDir()/quiz_cache.json`；
  - 写入策略：写入同目录 `.tmp` 后 `renameTo` 覆盖，所有读写加进程内同步锁；
  - 容量上限：`MAX_ENTRIES = 5000`，超出按 `lastUsedAt` LRU 淘汰。
- **题型语义枚举与选择题答案规范［工程默认决策］**：
  - 公开 JSON Schema 与指纹计算统一使用语义题型枚举（与学习通原始题型码双向映射，Java/JS 共享一致映射表）：
    - 客观题（可入缓存、按门槛自动提交）：`'0' -> "single"`（单选）、`'1' -> "multiple"`（多选）、`'2' -> "fill"`（填空）、`'3' -> "judge"`（判断）；
    - 主观题（不入缓存、一律禁止自动提交，已确认 1A 策略）：`'4'/'5'/'6'/'7'/'9' -> "subjective"`（简答/论述/名词解释/计算/完形等）。
  - **选择题答案存储与回填规则**：因指纹对选项排序以兼容乱序重排，单选/多选写入缓存前**必须把 AI 返回的选项字母（如 `["C"]`）映射还原为去除前导 `A.`/`B、` 标号后的选项原文文本**（如 `["牛顿第一定律"]`）；缓存命中回填时按归一化选项文本在当前页面选项中匹配对应下标，绝不按字母盲填，彻底避免乱序场景下高置信度填错。
- **归一化指纹规则（Java `QuizCacheStore.fingerprint` 与 JS `normalizeQuestionFingerprint` 保持完全一致并双向单测验证）**：
  - 对题干去除首尾空白、折叠连续空白、移除开头题号与题型前缀（如 `^\s*(?:\d+[\.\、\)]\s*|(?:【|\[|\()?(?:单选题?|多选题?|判断题?|填空题?)(?:】|\]|\))?\s*)+`）、全角字母数字标点转半角、转小写；
  - 对选择题选项去前导选项字母标号后按同样规则归一化并排序拼接；
  - 拼接 `semanticType + "|" + normStem + "|" + joinedOptions`，计算 SHA-256 前 32 位十六进制字符串作为 `fp`。
- **JSON Schema（本地落盘与导出/导入共用）**：
  ```json
  {
    "schemaVersion": 1,
    "exportedAt": 1798370000000,
    "entries": [
      {
        "fp": "a1b2c3...",
        "type": "single",
        "stem": "原始题干（脱敏截断 <= 500 字）",
        "options": ["牛顿第一定律", "牛顿第二定律"],
        "answer": ["牛顿第一定律"],
        "confidence": 0.95,
        "hits": 2,
        "updatedAt": 1798370000000,
        "lastUsedAt": 1798370000000
      }
    ]
  }
  ```
- **答题链路集成（严格不绕过防误交闸门）**：
  - `Prefs` 新增开关 `K_QUIZ_CACHE_ENABLED`（boolean，默认 `true`）；
  - `StudyBridge` 新增令牌保护的异步桥方法 `quizCacheLookupRaw(token, reqEpoch, reqId, fp)`（回调 `window.__quizCacheDone(ep, reqId, hitJson)`，同样受 `epoch` 隔离）与 `quizCachePutRaw(token, entryJson)`；
  - `userscript.js` 答题前若 `CONFIG.quizCacheEnabled` 为真且为客观题（`single/multiple/fill/judge`），先查本地缓存；
    - **命中**：记录日志 `命中本地题库缓存（省 1 次 AI 调用）`，将缓存答案还原匹配至当前页选项后，以 `{ answer, confidence }` 形式喂入现有的填涂 + DOM 回读校验 + `evaluateAutoSubmit` + 一次性 Submit Claim 流水线；
    - **未命中**：正常调用 AI；当该单题满足“客观题 + 无未解密字体 + 填入后 DOM 回读校验通过 + 单题置信度 ≥ `Math.max(0.85, CONFIG.minAccuracy)`”时（**［工程默认决策］**即便同卷因其他题低置信度或含主观题而整卷暂存未提交，已独立校验通过的高置信度客观题仍允许入库），调用 `quizCachePutRaw` 写入缓存。
- **SAF 导入 / 导出**：
  - 设置/仪表盘点击「导出题库」→ `MainActivity` 发起 `ACTION_CREATE_DOCUMENT`（默认文件名 `studywhale-quiz-cache.json`）将 `quiz_cache.json` 写出；
  - 点击「导入题库」→ `ACTION_OPEN_DOCUMENT` 读取文件（限制大小 ≤ 5 MB），交由 `QuizCacheStore.importJson(rawJson)` 严格校验 schema 版本、条目上限与字段长度，按 `fp` 合并（置信度高者优先，同置信度取更新时间新者），返回 `{ imported, updated, skipped }` 统计给前端提示。

#### 5.10 主观题策略升级与待复核清单（`ReviewQueueStore.java`）
- **主观题一刀切禁自动提交（已确认 1A 策略）**：
  - `userscript.js` 的 `evaluateAutoSubmit` 新增 `subjectiveCount > 0` 硬拦截条件（对应学习通 `q.type` 为 `'4'/'5'/'6'/'7'/'9'`）：含任意主观题的试卷一律返回 `allow: false, reason: 'contains_subjective'`，AI 仍为其生成参考答案并尝试填入输入框暂存（不触发提交按钮），同步更新 `tests/js/p0_entries_integration.test.js` 与 `auto_submit_policy.test.js` 对 `type: '4'` 的预期断言。
- **文件与容量**：`ctx.getFilesDir()/review_queue.json`，原子写，上限 `MAX_ITEMS = 300`（按 `fp` 去重更新，超限淘汰最旧条目）。
- **上报粒度与时机［工程默认决策］**：
  - `StudyBridge` 新增令牌保护方法 `recordReviewRaw(token, itemJson)`；
  - 当整卷被 `evaluateAutoSubmit` 拒交时，**仅上报导致拒交的问题题**（主观题、未知题型、未解析/回读失败题、或单题置信度低于 `minAccuracy` 的题目），避免把同卷高置信度客观题一并塞入占满 300 条配额；对于 `homeworkTask`（课后作业永不自动提交）则上报该次作业全部题目与参考答案。
- **记录字段**：
  ```json
  {
    "id": "rev_...",
    "fp": "a1b2c3...",
    "courseTitle": "课程名",
    "chapterTitle": "章节名",
    "type": "subjective",
    "stem": "题干",
    "options": [],
    "aiAnswer": "AI 参考答案（若有）",
    "confidence": 0.62,
    "reason": "主观题不自动提交 / 低置信度未提交 / 课后作业仅填不交",
    "createdAt": 1798370000000
  }
  ```
- **UI 展示**：在「仪表盘 → 待复核」中支持展开查看详情、一键复制参考答案、单条标记「已处理（删除）」或全部清空。

---

## 6. 界面信息架构草图（UI Layout Sketch）

保持现有 4 栏液态玻璃底栏不变，所有新功能自然融入既有页面：

```text
┌─────────────────────────────────────┐
│ [鲸] 网课小鲸鱼 v3.0.0   [☀] [⚙设置] │
├─────────────────────────────────────┤
│ ▼ 主页 (Home)                        │
│  ├─ [实时运行日志]（刷课时顶端展开）  │
│  ├─ [后台刷课引擎卡片]               │
│  │   ├─ 状态胶囊（含队列进度 2/4 或护栏暂停原因）│
│  │   └─ 倒计时标签（若开启定时）     │
│  └─ [课程与章节选择卡片]（已选 2 门课 · 顺序连刷）│
│      ├─ [☑] 计算机网络（默认全选未完成）      [▸ 展开]│
│      └─ [⊟] 大学物理（自定义已选 3 节）       [▾ 收起]│
│           ├─ [全选未完成] [取消全选] [闯关自动解锁 ○]│
│           ├─ [ ] 1.1 绪论（已完成）            │
│           ├─ [☑] 1.2 力学基础                  │
│           ├─ [☑] 1.3 能量守恒                  │
│           └─ [🔒] 1.4 期末测验（未解锁）       │
├─────────────────────────────────────┤
│ ▼ 仪表盘 (Dashboard)                 │
│  [ 运行概览 | 待复核 (3) | 本地题库 (128) ] │
│  ├─ 运行概览：7天趋势 + 完整日志     │
│  ├─ 待复核：题目卡片 + AI参考答案 + 复制/已处理│
│  └─ 本地题库：搜索 + 数量 + 导出/导入/清空│
├─────────────────────────────────────┤
│ ▼ 设置页 (Settings)                  │
│  ├─ AI 答题源：主源配置 + [测试连接]  │
│  │             ▸ 备用 AI 源（开关+配置+[测试]）│
│  ├─ 挂机护栏：仅 Wi-Fi / 低电量暂停 / 定时停止 │
│  ├─ 离线题库：启用本地题库缓存开关    │
│  └─ 关于与更新：当前版本 v3.0.0 + [检查更新]│
└─────────────────────────────────────┘
```

---

## 7. 验证与测试策略

1. **新增 JVM 单元测试（接入 `.github/workflows/build.yml` CI）**：
   - `AiRouterTest.java`：主备降级触发矩阵（2xx/400/401/429/500/IO异常）、JSON `model` 精准改写与非 DeepSeek 备源自动剥离 `thinking` 字段；
   - `AiProbeTest.java`：各 HTTP 状态码与异常的错误分类与脱敏校验；
   - `UpdateCheckerTest.java`：语义化版本比较（含 `v` 前缀、多位数段）、GitHub Release JSON 解析与 URL 域名白名单防篡改；
   - `StudyPlanManagerTest.java`：课程默认全选（`ALL_PENDING`）、展开自定义章节（`CUSTOM`）、三态联动（全选/半选/归零退选）、顺序调整、持久化恢复、跨课顺延与空目标自动跳过；
   - `GuardPolicyTest.java`：Wi-Fi/低电量/充电豁免/定时墙钟优先级全组合与无 Wi-Fi 阻断信号；
   - `WatchdogTest.java`：正常播放重置、护栏暂停冻结、答题期豁免、90s 软重载 2 次后触发告警；
   - `QuizCacheStoreTest.java` & `ReviewQueueStoreTest.java`：归一化指纹一致性、选择题选项文本存储与乱序匹配、LRU 淘汰、SAF 导入校验（畸形 JSON / 超限拒绝 / 高置信度优先合并）、去重与清理；
   - 扩充 `ChaoxingModelsTest.java`：覆盖 `parseChaptersFromHtml(html)` 原生 HTML 章节解析与 `resolveTargetChapters(chapters, selection)`（含默认全选未完成、自定义子集、手动勾已完成章重刷、过滤锁定章）。
2. **新增/更新 Node JS 回归测试（`tests/js/`）**：
   - 更新 `auto_submit_policy.test.js` / `p0_entries_integration.test.js`：`type: '4'` 等主观题触发 `contains_subjective` 拒交并上报待复核；
   - 单章完成后上报 `__cxBridge.chapterFinished`（并保留无桥接桌面端兜底）；
   - 本地题库缓存命中（含选择题乱序选项文本匹配）仍完整经过 `evaluateAutoSubmit` 与一次性 Submit Claim；
   - 缓存写入门槛过滤（未解密字体 / 低置信度 / 主观题 / 回读失败严禁入库）；
   - 整卷拒交仅上报问题题进 `recordReview`，作业全量上报；
   - 验证码 DOM 特征识别与去重上报。
3. **构建与体量红线验收**：
   - 运行 `build.ps1` 完成全量编译 + R8 混淆 + 正式签名校验，确认 APK 体积 ≤ 230 KB 且全部 Java + JS 测试 0 失败。

---

## 8. 留给实现阶段的自由裁量项（Left to Builder）

- `modern_ui.html` 内部 CSS/JS 模块分段组织方式、卡片间距与微交互文案（须遵循 [DESIGN.md](file:///D:/Download/StudyWhaleV2-git/DESIGN.md) 与 WCAG AA 对比度规范）；
- 后台异步请求线程池细节（复用或轻量单线程 executor，须保证 `onDestroy` 干净关闭无泄漏）；
- `proguard-rules.pro` 针对新增桥接回调方法的必要 `-keep` 补充；
- 各阶段内部 commit 拆分粒度。
