# StudyWhale v3.0 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Upgrade StudyWhaleV2 (`v2.12.4`) to `v3.0.0` with dual-source AI routing & connectivity probe, two-level course/chapter tree multi-select sequential study, Wi-Fi/battery/timer guardrails, stall watchdog & high-priority alerts, offline quiz cache (with SAF JSON import/export), skipped-question review queue, in-app update check, and dead-code cleanup.

**Architecture:** Preserve the zero-third-party-dependency, single-file offline WebUI (`assets/modern_ui.html`) + thin host `MainActivity` + overlay-backed `StudyWebService` architecture. Introduce a tiny pure-Java `MiniJson` helper so every new domain module (`AiRouter`, `AiProbe`, `UpdateChecker`, `StudyPlanManager`, `GuardPolicy`, `Watchdog`, `QuizCacheStore`, `ReviewQueueStore`) runs full JSON/logic JVM unit tests without hitting Android `org.json` stubs. Drive cross-chapter and cross-course transitions natively from `StudyWebService` using cookie-authenticated HTML parsing + `CardsEnc`.

**Tech Stack:** Java 8 (`javac --release 8` on Android SDK 34 `android.jar`), Vanilla HTML/CSS/JS (`assets/modern_ui.html`, `assets/userscript.js`), PowerShell native build pipeline (`build.ps1`: `aapt2 + javac + R8 + zipalign + apksigner`), JVM `main()` unit tests, Node.js regression tests.

**Spec:** [docs/superpowers/specs/2026-12-27-studywhale-v3-design.md](../specs/2026-12-27-studywhale-v3-design.md)

## Global Constraints
- `minSdk = 26`, `targetSdk = 34`, `versionCode = 50`, `versionName = "3.0.0"`.
- Zero third-party libraries, zero Gradle/Kotlin/AndroidX, zero `.so` binaries; final release APK size `<= 230 KB`.
- Only one new normal permission in `AndroidManifest.xml`: `android.permission.ACCESS_NETWORK_STATE`. No storage permission (use SAF `ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT`).
- All outbound HTTP must pass `NetGuard.isAllowedBridgeUrl` (public HTTPS only, no redirects, no private/loopback/metadata IPs); update check strictly fixed to `https://api.github.com/repos/HHitCBW/StudyWhaleV2/releases/latest` and browser open strictly prefixed `https://github.com/HHitCBW/StudyWhaleV2/`.
- Primary & backup API keys encrypted via `SecretStore` (Android Keystore AES-256-GCM); never written to `localStorage`, WebView JS, logs, diagnostic clipboard, or exported quiz JSON.
- Preserve 4-tab glass dock (`主页` · `摸鱼` · `仪表盘` · `皮肤`) + topbar `设置`, and backward-compatible `study_whale_prefs` keys.
- Subjective question types (`'4','5','6','7','9'`) MUST NEVER auto-submit (`contains_subjective`); cached quiz answers MUST still go through fill + DOM read-back verification + `evaluateAutoSubmit` + one-shot Submit Claim.

## Review Focus
1. **DeepSeek `thinking` field leaking to non-DeepSeek backup AI source (`400 Bad Request`)**: `AiRouter.rewriteRequestBody` strips top-level `"thinking"` whenever backup URL/model does not match `deepseek` (pinned in Task 2).
2. **Shuffled multiple-choice options causing wrong-letter cache fill**: `QuizCacheStore` stores option text stripped of leading `A.`/`B、` prefixes and `userscript.js` matches by normalized text on cache hit (pinned in Task 9 & Task 10).
3. **Mobile-data leak during `PAUSE_NO_WIFI`**: `StudyWebService` blocks both `gmXhrRaw` and background chapter/course HTTP fetches whenever `GuardPolicy` returns `PAUSE_NO_WIFI` (pinned in Task 7 & Task 8).
4. **Cross-account course plan pollution after logout (`resetLogin`)**: `resetLogin()` clears `K_STUDY_PLAN_JSON` and in-memory chapter cache while preserving `quiz_cache.json` and `review_queue.json` (pinned in Task 11).
5. **Malformed/oversized SAF import corrupting `quiz_cache.json`**: `QuizCacheStore.importJson` rejects `> 5 MB` input, bad `schemaVersion`, oversized fields, and writes atomically via `.tmp` rename (pinned in Task 9).

---

## File Structure

- **Create (Java)**:
  - `src/com/whale/studyhelper/MiniJson.java` — pure-Java JSON parser/serializer (Map/List/String/Number/Boolean/null) for JVM-testable modules.
  - `src/com/whale/studyhelper/AiRouter.java` — fallback trigger matrix & request-body model/thinking rewriter.
  - `src/com/whale/studyhelper/AiProbe.java` — AI endpoint probe runner & sanitized error classifier.
  - `src/com/whale/studyhelper/UpdateChecker.java` — semver comparator, GitHub Releases JSON parser, URL whitelist guard.
  - `src/com/whale/studyhelper/StudyPlanManager.java` — two-level course/chapter tree multi-select state machine & persistence.
  - `src/com/whale/studyhelper/GuardPolicy.java` — Wi-Fi / battery (charging-exempt) / wall-clock timer guardrail evaluator.
  - `src/com/whale/studyhelper/Watchdog.java` — 90s stall detector (max 2 soft reloads) & alert cooldown state machine.
  - `src/com/whale/studyhelper/QuizCacheStore.java` — normalized SHA-256 fingerprint, atomic JSON store (LRU 5000), SAF import/export merge.
  - `src/com/whale/studyhelper/ReviewQueueStore.java` — atomic JSON review queue (cap 300, dedup by `fp`).
- **Delete (Java dead code)**:
  - `src/com/whale/studyhelper/AvatarStore.java`
  - `src/com/whale/studyhelper/RailIconView.java`
- **Modify**:
  - `AndroidManifest.xml`, `proguard-rules.pro`, `.github/workflows/build.yml`, `README.md`
  - `src/com/whale/studyhelper/Prefs.java`, `src/com/whale/studyhelper/StudyState.java`, `src/com/whale/studyhelper/ChaoxingModels.java`
  - `src/com/whale/studyhelper/StudyWebService.java`, `src/com/whale/studyhelper/MainActivity.java`, `src/com/whale/studyhelper/ModernUiBridge.java`
  - `assets/userscript.js`, `assets/modern_ui.html`
- **Create/Modify (Tests)**:
  - `tests/MiniJsonTest.java`, `tests/AiRouterTest.java`, `tests/AiProbeTest.java`, `tests/UpdateCheckerTest.java`
  - `tests/StudyPlanManagerTest.java`, `tests/GuardPolicyTest.java`, `tests/WatchdogTest.java`
  - `tests/QuizCacheStoreTest.java`, `tests/ReviewQueueStoreTest.java`, `tests/ChaoxingModelsTest.java`
  - `tests/js/auto_submit_policy.test.js`, `tests/js/p0_entries_integration.test.js`, `tests/js/v3_features_regression.test.js`

---

## Phase 1: AI Routing, Connectivity Probe, Update Checker & Cleanup

### Task 1: Pure-Java `MiniJson` Helper

**Files:**
- Create: `src/com/whale/studyhelper/MiniJson.java`
- Test: `tests/MiniJsonTest.java`

**Interfaces:**
- Consumes: JDK 8 `java.util.*` only.
- Produces:
  - `MiniJson.parse(String json) -> Object` (returns `Map<String, Object>`, `List<Object>`, `String`, `Double`/`Long`, `Boolean`, or `null`; throws `IllegalArgumentException` on invalid JSON or nesting depth > 32)
  - `MiniJson.parseObject(String json) -> Map<String, Object>`
  - `MiniJson.stringify(Object val) -> String`
  - `MiniJson.asString(Map<String, Object> m, String key, String def) -> String`
  - `MiniJson.asBool(Map<String, Object> m, String key, boolean def) -> boolean`
  - `MiniJson.asDouble(Map<String, Object> m, String key, double def) -> double`
  - `MiniJson.asLong(Map<String, Object> m, String key, long def) -> long`
  - `MiniJson.asList(Map<String, Object> m, String key) -> List<Object>`

- [ ] **Step 1: Write failing test `tests/MiniJsonTest.java`**
  Assert round-trip on nested objects/arrays, unicode escapes (`\u4e2d`), control char escaping, numbers (long & double), booleans, null, trailing-garbage rejection, and nesting depth > 32 rejection.
- [ ] **Step 2: Compile & run test to confirm failure**
  Run: `javac --release 8 -encoding UTF-8 -d build\test-classes tests\MiniJsonTest.java`
  Expected: FAIL (`cannot find symbol MiniJson`).
- [ ] **Step 3: Implement `src/com/whale/studyhelper/MiniJson.java`**
  Compact recursive-descent parser + serializer using `LinkedHashMap` (preserves key order) and `ArrayList`; cap depth at 32.
- [ ] **Step 4: Run `MiniJsonTest` to verify PASS**
  Run: `javac --release 8 -encoding UTF-8 -d build\test-classes src\com\whale\studyhelper\MiniJson.java tests\MiniJsonTest.java; java -cp build\test-classes com.whale.studyhelper.MiniJsonTest`
  Expected: `RESULT passed=... failed=0`, exit code 0.
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/MiniJson.java tests/MiniJsonTest.java && git commit -m "feat(v3): add pure-Java MiniJson helper for JVM-testable modules"`

---

### Task 2: Dual AI Backup Config (`Prefs`) & `AiRouter`

**Files:**
- Create: `src/com/whale/studyhelper/AiRouter.java`
- Modify: `src/com/whale/studyhelper/Prefs.java`
- Test: `tests/AiRouterTest.java`

**Interfaces:**
- Consumes: `MiniJson`, `Prefs`, `SecretStore`, `NetGuard`.
- Produces:
  - `Prefs`: `K_API_BACKUP_ENABLED`, `K_API_BACKUP_BASE`, `K_API_BACKUP_MODEL`, `K_API_BACKUP_KEY_ENC`, `apiBackupEnabled(Context)`, `apiBackupBase(Context)`, `apiBackupModel(Context)`, `apiBackupUrl(Context)`, `apiBackupKey(Context)`, `saveApiBackupKey(Context, String)`, `hasValidBackupAi(Context)`.
  - `AiRouter.shouldFallback(int httpCode, boolean ioError, boolean backupReady) -> boolean`
  - `AiRouter.rewriteRequestBody(String bodyJson, String targetUrl, String targetModel) -> String`
  - `AiRouter.isDeepSeekTarget(String url, String model) -> boolean`
  - `AiRouter.buildCompletionsUrl(String base) -> String`

- [ ] **Step 1: Write failing test `tests/AiRouterTest.java`**
  Assert:
  - `shouldFallback`: returns `false` when `!backupReady`, `false` on `200`/`201`/`400`, `true` on `401`/`402`/`403`/`429`/`500`/`502`/`503` and on `ioError=true`.
  - `rewriteRequestBody`: replaces `"model"` with `"gpt-4o-mini"`, preserves `"messages"` & `"temperature"`, **strips `"thinking"`** when target is non-DeepSeek (`https://api.openai.com/v1`), and **keeps `"thinking"`** when target is DeepSeek (`https://api.deepseek.com/v1` or model `"deepseek-chat"`).
  - `buildCompletionsUrl`: appends `/chat/completions` cleanly regardless of trailing slash.
- [ ] **Step 2: Run test to verify failure**
  Expected: FAIL (`cannot find symbol AiRouter`).
- [ ] **Step 3: Implement `AiRouter.java` and add encrypted backup AI getters/setters to `Prefs.java`**
  In `Prefs.java`, mirror `apiKey`/`saveApiKey` using `SecretStore.encrypt`/`decrypt` under `K_API_BACKUP_KEY_ENC` (never store plaintext). `hasValidBackupAi(ctx)` returns `true` iff `apiBackupEnabled(ctx)`, `apiBackupBase(ctx)` starts with `https://`, `apiBackupModel(ctx)` non-empty, and `apiBackupKey(ctx)` non-empty.
- [ ] **Step 4: Run `AiRouterTest` (and existing `Prefs`-dependent tests) to verify PASS**
  Expected: `failed=0`.
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/AiRouter.java src/com/whale/studyhelper/Prefs.java tests/AiRouterTest.java && git commit -m "feat(v3): add dual AI backup config and AiRouter fallback logic"`

---

### Task 3: `AiProbe` Connectivity Tester & `UpdateChecker`

**Files:**
- Create: `src/com/whale/studyhelper/AiProbe.java`
- Create: `src/com/whale/studyhelper/UpdateChecker.java`
- Test: `tests/AiProbeTest.java`
- Test: `tests/UpdateCheckerTest.java`

**Interfaces:**
- Consumes: `MiniJson`, `AiRouter`, `NetGuard`.
- Produces:
  - `AiProbe.Result` (`ok`, `latencyMs`, `httpCode`, `category`, `message`, `toJson(String slot)`)
  - `AiProbe.classify(int httpCode, String bodySnippet, Throwable err, long latencyMs) -> Result`
  - `AiProbe.probe(String baseUrl, String model, String apiKey, String userAgent) -> Result` (validates `NetGuard.isAllowedBridgeUrl`, 8s connect / 12s read, `setInstanceFollowRedirects(false)`, sends minimal `{"model":...,"messages":[{"role":"user","content":"hi"}],"max_tokens":1}`, never embeds `apiKey` in `Result.message`)
  - `UpdateChecker.LATEST_API_URL = "https://api.github.com/repos/HHitCBW/StudyWhaleV2/releases/latest"`
  - `UpdateChecker.ALLOWED_RELEASE_PREFIX = "https://github.com/HHitCBW/StudyWhaleV2/"`
  - `UpdateChecker.compareVersions(String a, String b) -> int`
  - `UpdateChecker.parseAndCompare(String currentVersion, String releaseJson) -> UpdateResult` (`ok`, `hasUpdate`, `latestVersion`, `title`, `notes`, `downloadUrl`, `error`, `toJson()`)
  - `UpdateChecker.fetchLatest(String currentVersion) -> UpdateResult`

- [ ] **Step 1: Write failing tests `tests/AiProbeTest.java` and `tests/UpdateCheckerTest.java`**
  - `AiProbeTest`: verify `200` with choices JSON -> `ok=true, category="ok"`; `200` with HTML body -> `ok=false, category="bad_endpoint"`; `401/403` -> `"auth_error"`; `402/429` -> `"quota_or_rate"`; `404` -> `"model_not_found"`; `SocketTimeoutException` -> `"timeout"`; verify `apiKey` substring never appears in `message`.
  - `UpdateCheckerTest`: verify `compareVersions("v2.12.4", "v3.0.0") < 0`, `compareVersions("3.0.0", "v3.0.0") == 0`, `compareVersions("2.12.10", "2.12.4") > 0`; verify `parseAndCompare` extracts `tag_name`, truncates `body` at 600 chars, and **rejects** tampered `html_url` outside `https://github.com/HHitCBW/StudyWhaleV2/` (falls back to releases page or marks invalid).
- [ ] **Step 2: Run tests to verify failure**
- [ ] **Step 3: Implement `AiProbe.java` and `UpdateChecker.java`**
- [ ] **Step 4: Run `AiProbeTest` and `UpdateCheckerTest` to verify PASS**
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/AiProbe.java src/com/whale/studyhelper/UpdateChecker.java tests/AiProbeTest.java tests/UpdateCheckerTest.java && git commit -m "feat(v3): add AiProbe connectivity tester and GitHub UpdateChecker"`

---

### Task 4: Dead-Code Cleanup & Manifest v3.0 Bump

**Files:**
- Delete: `src/com/whale/studyhelper/AvatarStore.java`
- Delete: `src/com/whale/studyhelper/RailIconView.java`
- Modify: `AndroidManifest.xml`

**Interfaces:**
- Produces: `AndroidManifest.xml` with `versionCode="50"`, `versionName="3.0.0"`, and `<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />`.

- [ ] **Step 1: Confirm zero references to `AvatarStore` and `RailIconView` across `src/` and `tests/`**
  Run: `git grep -n "AvatarStore\|RailIconView" src/ tests/`
  Expected: empty output.
- [ ] **Step 2: Delete `AvatarStore.java` and `RailIconView.java`, update `AndroidManifest.xml`**
- [ ] **Step 3: Verify full `javac --release 8` compilation of `src/` succeeds against `android-34`**
  Expected: exit code 0.
- [ ] **Step 4: Commit**
  `git add -A && git commit -m "chore(v3): remove unused AvatarStore/RailIconView and bump manifest to v3.0.0"`

---

## Phase 2: Two-Level Tree Multi-Select Plan, Guardrails & Watchdog

### Task 5: `ChaoxingModels` HTML Chapter Parser & Target Chapter Resolver

**Files:**
- Modify: `src/com/whale/studyhelper/ChaoxingModels.java`
- Modify: `tests/ChaoxingModelsTest.java`

**Interfaces:**
- Consumes: `CardsEnc` (for `enc` helpers).
- Produces:
  - `ChaoxingModels.parseChaptersFromHtml(String html) -> ChapterParseResult` (pure Java regex/DOM-like extraction matching `assets/fetch_chapters.js` semantics: `div[id^="cur(\d+)"]`, `a.clicktitle`, `input.knowledgeJobCount`, `span.bntHoverTips` (`已完成` / `解锁`), `studentstudy` entry href & `enc`; handles `&amp;` unescaping).
  - `ChaoxingModels.resolveTargetChapters(List<Chapter> chapters, String selectionMode, Set<String> customIds) -> List<Chapter>`:
    - `"ALL_PENDING"`: all chapters with `!ch.finished && !ch.unlock` in catalog order.
    - `"CUSTOM"`: all chapters with `customIds.contains(ch.id) && !ch.unlock` in catalog order (explicitly allows finished chapters for re-watch, always excludes locked chapters).
  - `ChaoxingModels.fetchChaptersNative(Course c, String cookie, String userAgent) -> ChapterParseResult` (uses `HttpURLConnection` against `https://mooc2-ans.chaoxing.com/mooc2-ans/mycourse/studentcourse?...`, `NetGuard.isTrustedWebUrl` check, gzip support, 10s/15s timeouts, login-redirect detection).

- [ ] **Step 1: Add failing tests to `tests/ChaoxingModelsTest.java`**
  Test `parseChaptersFromHtml` with realistic Chaoxing `div.chapter_unit li` fixtures (finished, pending, locked, HTML entities, `enc` extraction, login redirect HTML), and `resolveTargetChapters` for `ALL_PENDING`, `CUSTOM` subset, `CUSTOM` including finished chapter, and `CUSTOM` attempting locked chapter.
- [ ] **Step 2: Run `ChaoxingModelsTest` to verify failure**
- [ ] **Step 3: Implement `parseChaptersFromHtml`, `resolveTargetChapters`, and `fetchChaptersNative` in `ChaoxingModels.java`**
- [ ] **Step 4: Run `ChaoxingModelsTest` to verify PASS**
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/ChaoxingModels.java tests/ChaoxingModelsTest.java && git commit -m "feat(v3): add native HTML chapter parser and target chapter resolver"`

---

### Task 6: Two-Level Course/Chapter Tree Plan State Machine (`StudyPlanManager`)

**Files:**
- Create: `src/com/whale/studyhelper/StudyPlanManager.java`
- Modify: `src/com/whale/studyhelper/Prefs.java` (add `K_STUDY_PLAN_JSON`)
- Test: `tests/StudyPlanManagerTest.java`

**Interfaces:**
- Consumes: `MiniJson`, `ChaoxingModels`.
- Produces:
  - `StudyPlanManager.MODE_ALL_PENDING = "ALL_PENDING"`, `MODE_CUSTOM = "CUSTOM"`
  - `StudyPlanManager.CourseSelection` (`courseKey`, `title`, `teacher`, `courseId`, `clazzId`, `cpi`, `entryHref`, `selectionMode`, `selectedChapterIds`, `sequentialUnlock`)
  - `toggleCourseSelect(ChaoxingModels.Course c)` (adds in `ALL_PENDING` or removes)
  - `toggleSequentialUnlock(ChaoxingModels.Course c, boolean enabled)` (persists per-course sequential unlock mode for gated courses)
  - `isSequentialUnlock(String courseKey) -> boolean`
  - `StudyPlanManager.evaluateUnlockRefresh(List<ChaoxingModels.Chapter> refreshedChapters, String justFinishedChapterId) -> UnlockOutcome` (`NEXT_CHAPTER(ch)`, `ALL_FINISHED`, `STILL_LOCKED`)
  - `toggleChapterSelect(ChaoxingModels.Course c, String chapterId, List<ChaoxingModels.Chapter> allChapters)` (handles 3-state transitions: selecting a chapter on unselected course adds course in `CUSTOM`; unselecting last chapter removes course; matching exact pending set still tracks cleanly)
  - `selectAllPending(ChaoxingModels.Course c)` (sets `ALL_PENDING`)
  - `clearCourse(String courseKey)`
  - `moveOrder(String courseKey, int delta)`
  - `checkStateFor(String courseKey, List<ChaoxingModels.Chapter> cachedChapters) -> String` (`"none"` / `"all"` / `"partial"`)
  - `selectedChapterCountFor(String courseKey, List<ChaoxingModels.Chapter> cachedChapters) -> int`
  - `current() -> CourseSelection`, `advanceNext() -> CourseSelection`, `resetCursor()`, `clearAll()`, `isEmpty()`, `size()`, `currentIndex()`
  - `toJson() -> String`, `StudyPlanManager.fromJson(String json) -> StudyPlanManager`

- [ ] **Step 1: Write failing test `tests/StudyPlanManagerTest.java`**
  Cover: toggle course on (`ALL_PENDING`) & off; expand & uncheck 1 chapter -> switches to `CUSTOM` with `checkState="partial"`; uncheck all chapters -> removes course; check chapter on unselected course -> adds course in `CUSTOM`; order move up/down bounds; `sequentialUnlock` persistence & `evaluateUnlockRefresh` (`NEXT_CHAPTER` when newly unlocked, `ALL_FINISHED` when all done, `STILL_LOCKED` when remaining chapters stay locked); `advanceNext` traversal & `resetCursor`; `toJson`/`fromJson` round-trip; `clearAll` on logout.
- [ ] **Step 2: Run test to verify failure**
- [ ] **Step 3: Implement `StudyPlanManager.java` and add `K_STUDY_PLAN_JSON` helpers in `Prefs.java`**
- [ ] **Step 4: Run `StudyPlanManagerTest` to verify PASS**
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/StudyPlanManager.java src/com/whale/studyhelper/Prefs.java tests/StudyPlanManagerTest.java && git commit -m "feat(v3): implement StudyPlanManager two-level tree selection state machine"`

---

### Task 7: `GuardPolicy` & `Watchdog` State Machines

**Files:**
- Create: `src/com/whale/studyhelper/GuardPolicy.java`
- Create: `src/com/whale/studyhelper/Watchdog.java`
- Modify: `src/com/whale/studyhelper/Prefs.java` (add `K_GUARD_WIFI_ONLY`, `K_GUARD_MIN_BATTERY`, `K_GUARD_TIMER_MINUTES`)
- Test: `tests/GuardPolicyTest.java`
- Test: `tests/WatchdogTest.java`

**Interfaces:**
- Produces:
  - `GuardPolicy.Config` (`wifiOnly`, `minBatteryPct`, `timerMinutes`)
  - `GuardPolicy.Snapshot` (`onWifi`, `batteryPct`, `isCharging`, `elapsedSeconds`)
  - `GuardPolicy.Decision` enum: `RUN`, `PAUSE_NO_WIFI`, `PAUSE_LOW_BATTERY`, `STOP_TIMER_EXPIRED`
  - `GuardPolicy.evaluate(Config, Snapshot) -> Decision` (priority: `STOP_TIMER_EXPIRED > PAUSE_NO_WIFI > PAUSE_LOW_BATTERY`, charging exempts low battery, `remainingSeconds(Config, elapsedSeconds)`)
  - `GuardPolicy.shouldBlockNetwork(Decision d) -> boolean` (`true` iff `d == PAUSE_NO_WIFI`)
  - `Watchdog`: `STALL_THRESHOLD_SEC = 90`, `MAX_SOFT_RELOADS = 2`, `QUIZ_GRACE_SEC = 60`
  - `Watchdog.Action` enum: `NONE`, `SOFT_RELOAD`, `ALERT_STALLED`
  - `Watchdog.tick(boolean running, boolean guardPaused, boolean videoPaused, int videoCur, int videoDur, long nowMs, long lastQuizActivityMs) -> Action`
  - `Watchdog.onPageChanged()`, `Watchdog.reset()`

- [ ] **Step 1: Write failing tests `tests/GuardPolicyTest.java` and `tests/WatchdogTest.java`**
  - `GuardPolicyTest`: priority matrix, charging exemption at 5% battery, timer wall-clock expiry even while paused, `shouldBlockNetwork` true on `PAUSE_NO_WIFI` and false on `PAUSE_LOW_BATTERY`.
  - `WatchdogTest`: advancing `videoCur` resets stall; guardPaused or quiz activity within 60s freezes counter; 90s stall -> `SOFT_RELOAD` (attempt 1); second 90s stall -> `SOFT_RELOAD` (attempt 2); third 90s stall -> `ALERT_STALLED` (once, latches until reset/progress).
- [ ] **Step 2: Run tests to verify failure**
- [ ] **Step 3: Implement `GuardPolicy.java`, `Watchdog.java`, and Prefs guardrail keys**
- [ ] **Step 4: Run `GuardPolicyTest` and `WatchdogTest` to verify PASS**
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/GuardPolicy.java src/com/whale/studyhelper/Watchdog.java src/com/whale/studyhelper/Prefs.java tests/GuardPolicyTest.java tests/WatchdogTest.java && git commit -m "feat(v3): add GuardPolicy and Watchdog pure-Java state machines"`

---

### Task 8: `StudyWebService` & `StudyState` Runtime Integration

**Files:**
- Modify: `src/com/whale/studyhelper/StudyState.java`
- Modify: `src/com/whale/studyhelper/StudyWebService.java`

**Interfaces:**
- Consumes: `AiRouter`, `StudyPlanManager`, `ChaoxingModels`, `CardsEnc`, `GuardPolicy`, `Watchdog`, `QuizCacheStore` (hook wired in Task 9/10), `ReviewQueueStore` (hook wired in Task 9/10).
- Produces:
  - `StudyState` new volatile fields: `queueProgress` (e.g. `"第 2/3 门"`), `guardPauseReason`, `timerRemainingSec`, `captchaAlert` (boolean + detail), `lastQuizActivityAt`.
  - `StudyWebService` new actions/extras: `ACTION_PLAN_UPDATED`, `ACTION_START_PLAN`, `ALERT_CHANNEL_ID = "study_web_alert"`, `ALERT_NOTIFICATION_ID = 20362`, `EXTRA_OPEN_LOGIN = "open_login"`.
  - `StudyWebService.StudyBridge` new token-guarded methods: `chapterFinishedRaw(token, chapterId, reason)`, `captchaDetectedRaw(token, detail)`, `quizActivityRaw(token)`.

- [ ] **Step 1: Extend `StudyState.java` with v3 runtime status fields and notification text formatting**
  Ensure `notificationText()` reflects `captchaAlert`, `guardPauseReason`, and `queueProgress` cleanly.
- [ ] **Step 2: Integrate `AiRouter` dual-source fallback in `StudyWebService.gmXhrRaw`**
  - First check `GuardPolicy.shouldBlockNetwork(currentGuardDecision)` -> immediately fail with `"paused_no_wifi"` without opening any socket.
  - On primary AI failure matching `AiRouter.shouldFallback(...)`, execute single fallback attempt within the same `CallHandle` & `reqEpoch` using decrypted backup key, `NetGuard.isAllowedBridgeUrl`, and `AiRouter.rewriteRequestBody`.
- [ ] **Step 3: Integrate native plan runner (`StudyPlanManager` + `ChaoxingModels.fetchChaptersNative` + `CardsEnc`), `GuardPolicy`, `Watchdog`, and `study_web_alert` high-priority channel**
  - Create `study_web_alert` (`IMPORTANCE_HIGH`) alongside `study_web_guard` (`IMPORTANCE_LOW`).
  - Wire `1s ticker` to evaluate `GuardPolicy` (reading `ConnectivityManager` active `TRANSPORT_WIFI` + `ACTION_BATTERY_CHANGED` + wall-clock `startedAt`) and `Watchdog`.
  - Handle `PAUSE_*` via `window.__cxGuardPause(true/false, reason)` and block background course-transition fetches while `PAUSE_NO_WIFI`.
  - Handle `chapterFinishedRaw`: advance to next target chapter with fresh `CardsEnc.fetch` (plus fallback to `entryHref` once); if current course has `sequentialUnlock == true` and static targets exhausted, run bounded backoff refresh (`3s -> 6s -> 12s`, max 3 retries, respecting `PAUSE_NO_WIFI` block) via `ChaoxingModels.fetchChaptersNative` + `StudyPlanManager.evaluateUnlockRefresh`: open newly unlocked chapter immediately, advance to next course if `ALL_FINISHED`, or fire `study_web_alert` high-priority notification ("闯关受阻：下一节尚未解锁") and skip/stop if `STILL_LOCKED` after 3 retries. When plan finishes, flush `FishLog`, post completion alert notification, and `stopSelf()`.
  - Handle `ACTION_PLAN_UPDATED`: reload persisted plan; if current course/chapter was unchecked, immediately transition to next remaining target (or stop cleanly if empty).
  - Handle `handleNeedLogin()` and `captchaDetectedRaw()`: pause playback, push `study_web_alert` high-priority notification (`EXTRA_OPEN_LOGIN=true` for login expiry).
- [ ] **Step 4: Compile `src/` against `android-34` and run all existing JVM unit tests**
  Expected: zero compile errors, all JVM tests PASS.
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/StudyState.java src/com/whale/studyhelper/StudyWebService.java && git commit -m "feat(v3): integrate AiRouter, native plan progression, guardrails, and watchdog in StudyWebService"`

---

## Phase 3: Offline Quiz Cache, Review Queue, Script Upgrade & Modern UI

### Task 9: `QuizCacheStore` & `ReviewQueueStore`

**Files:**
- Create: `src/com/whale/studyhelper/QuizCacheStore.java`
- Create: `src/com/whale/studyhelper/ReviewQueueStore.java`
- Modify: `src/com/whale/studyhelper/Prefs.java` (add `K_QUIZ_CACHE_ENABLED`)
- Test: `tests/QuizCacheStoreTest.java`
- Test: `tests/ReviewQueueStoreTest.java`

**Interfaces:**
- Consumes: `MiniJson`.
- Produces:
  - `QuizCacheStore`:
    - `SCHEMA_VERSION = 1`, `MAX_ENTRIES = 5000`, `MAX_IMPORT_BYTES = 5 * 1024 * 1024`
    - `static String mapQuestionType(String rawType)` (`'0'->"single"`, `'1'->"multiple"`, `'2'->"fill"`, `'3'->"judge"`, `'4'/'5'/'6'/'7'/'9'->"subjective"`)
    - `static String normalizeText(String s)` (full-width to half-width, strip leading numbering/type prefixes, collapse whitespace, lowercase)
    - `static String stripOptionPrefix(String opt)` (removes leading `A.`/`B、` etc.)
    - `static String fingerprint(String semanticType, String stem, List<String> options)` (SHA-256 first 32 hex chars of `semanticType + "|" + normStem + "|" + sortedNormOptions`)
    - `QuizCacheStore(File file)` — `lookup(String fp) -> Entry`, `put(Entry e)`, `search(String query, int limit) -> List<Entry>`, `delete(String fp)`, `clear()`, `size()`, `exportJson() -> String`, `importJson(String rawJson) -> ImportStats` (`imported`, `updated`, `skipped`, `error`)
  - `ReviewQueueStore`:
    - `MAX_ITEMS = 300`
    - `ReviewQueueStore(File file)` — `addOrUpdate(ReviewItem item)`, `listAll() -> List<ReviewItem>`, `resolve(String id)`, `clear()`, `size()`

- [ ] **Step 1: Write failing tests `tests/QuizCacheStoreTest.java` and `tests/ReviewQueueStoreTest.java`**
  - `QuizCacheStoreTest`: verify shuffled options produce **identical** `fp`; verify `1. 【单选题】` prefix and full-width punctuation normalize identically; verify choice answers strip `A.` prefixes; verify subjective types refused by `put`; verify LRU eviction above cap; verify atomic write recovery; verify `importJson` rejects > 5 MB, wrong `schemaVersion`, malformed JSON, oversized fields, and merges preferring higher confidence then newer `updatedAt`.
  - `ReviewQueueStoreTest`: verify dedup by `fp`, FIFO cap at 300, `resolve(id)`, `clear()`, and disk reload.
- [ ] **Step 2: Run tests to verify failure**
- [ ] **Step 3: Implement `QuizCacheStore.java`, `ReviewQueueStore.java`, and `Prefs.K_QUIZ_CACHE_ENABLED`**
- [ ] **Step 4: Run `QuizCacheStoreTest` and `ReviewQueueStoreTest` to verify PASS**
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/QuizCacheStore.java src/com/whale/studyhelper/ReviewQueueStore.java src/com/whale/studyhelper/Prefs.java tests/QuizCacheStoreTest.java tests/ReviewQueueStoreTest.java && git commit -m "feat(v3): implement atomic QuizCacheStore and ReviewQueueStore with SAF validation"`

---

### Task 10: `userscript.js` v3 Upgrade, Bridge Wiring & JS Regression Tests

**Files:**
- Modify: `src/com/whale/studyhelper/StudyWebService.java` (wire `quizCacheLookupRaw`, `quizCachePutRaw`, `recordReviewRaw` in `StudyBridge` & inject prelude helpers)
- Modify: `assets/userscript.js`
- Modify: `tests/js/auto_submit_policy.test.js`
- Modify: `tests/js/p0_entries_integration.test.js`
- Create: `tests/js/v3_features_regression.test.js`

**Interfaces:**
- Consumes: `QuizCacheStore`, `ReviewQueueStore`, `StudyWebService` prelude (`__cxBridge.chapterFinished`, `__cxBridge.captchaDetected`, `__cxBridge.quizActivity`, `__cxBridge.cacheLookup`, `__cxBridge.cachePut`, `__cxBridge.recordReview`, `window.__cxGuardPause`).
- Produces:
  - `evaluateAutoSubmit`: hard-rejects `subjectiveCount > 0` (`reason: 'contains_subjective'`, learning types `'4','5','6','7','9'`).
  - `normalizeQuestionFingerprint(rawType, stem, options)` matching Java `QuizCacheStore.fingerprint` byte-for-byte.
  - Choice option-text answer extraction (on cache put) and normalized-text option matching (on cache hit) feeding straight into existing DOM fill + verification + `evaluateAutoSubmit` + one-shot Submit Claim.
  - Per-problem-question review reporting on `evaluateAutoSubmit` rejection; full-question review reporting on `homeworkTask`.
  - Captcha/slider detector (`#captcha`, `.cx_captcha`, `.yidun_popup`, visible verification text) with once-per-page dedup.
  - `window.__cxGuardPause(paused, reason)` pausing/resuming active `<video>`/`player` cleanly.

- [ ] **Step 1: Update `tests/js/auto_submit_policy.test.js`, `tests/js/p0_entries_integration.test.js`, and write failing `tests/js/v3_features_regression.test.js`**
  - Update existing `type: '4'` short-answer assertions per confirmed decision `1A` (`allow: false, reason: 'contains_subjective'`, `hookSubmits === 0`, `recordReview` called).
  - Add new tests in `v3_features_regression.test.js`:
    1. Fingerprint parity fixture (exact SHA-256 hex matching `QuizCacheStoreTest` vector for shuffled options & full-width prefixes);
    2. Cache hit on shuffled choice options selects correct option by text AND still passes through `evaluateAutoSubmit` & one-shot Submit Claim (forged/low-confidence cache still rejected);
    3. Cache write gate rejects unresolved font encryption, low confidence, failed read-back, and subjective questions, while allowing high-confidence verified objective questions in a mixed rejected quiz;
    4. Mixed quiz rejection (1 subjective/low-conf + 2 good objective) reports **only** the problematic question(s) to `recordReview`; `homeworkTask` reports all questions;
    5. Chapter end triggers `__cxBridge.chapterFinished` when native bridge is present;
    6. Captcha DOM triggers `__cxBridge.captchaDetected` once per page.
- [ ] **Step 2: Run Node test suite to verify new tests fail**
  Run: `node tests\js\v3_features_regression.test.js`
  Expected: FAIL.
- [ ] **Step 3: Wire cache/review bridge methods in `StudyWebService.java` and implement v3 features in `assets/userscript.js`**
- [ ] **Step 4: Run all 4 Node JS test suites to verify PASS**
  Run: `node tests\js\auto_submit_policy.test.js; node tests\js\p0_entries_integration.test.js; node tests\js\epoch_and_claim_regression.test.js; node tests\js\v3_features_regression.test.js`
  Expected: all 4 exit code 0, `failed=0`.
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/StudyWebService.java assets/userscript.js tests/js/ && git commit -m "feat(v3): enforce subjective-no-submit, wire quiz cache/review, captcha guard, and native chapter finish"`

---

### Task 11: Full Modern WebUI, `ModernUiBridge`, `MainActivity` & SAF Integration

**Files:**
- Modify: `src/com/whale/studyhelper/ModernUiBridge.java`
- Modify: `src/com/whale/studyhelper/MainActivity.java`
- Modify: `assets/modern_ui.html`
- Modify: `proguard-rules.pro` (verify `@JavascriptInterface` coverage)

**Interfaces:**
- Consumes: `StudyPlanManager`, `AiProbe`, `UpdateChecker`, `QuizCacheStore`, `ReviewQueueStore`, `GuardPolicy`, `ChaoxingModels`.
- Produces:
  - `ModernUiBridge` actions:
    - Tree plan: `toggleCourseSelect`, `expandCourse`, `toggleChapterSelect`, `selectAllPendingChapters`, `clearCourseChapters`, `moveCourseOrder`, `toggleSequentialUnlock`
    - AI & update: `saveBackupApi`, `clearBackupApiKey`, `testAi`, `checkUpdate`, `openExternalUrl`
    - Guardrails & cache: `setGuard`, `exportQuizCache`, `importQuizCache`, `deleteQuizCache`, `clearQuizCache`, `resolveReview`, `clearReview`
  - `MainActivity`:
    - Handles `EXTRA_OPEN_LOGIN` intent from high-priority login-expiry notification;
    - Handles `ACTION_CREATE_DOCUMENT` / `ACTION_OPEN_DOCUMENT` (`onActivityResult`) for SAF quiz cache export/import (enforcing 5 MB limit);
    - Clears `K_STUDY_PLAN_JSON` and in-memory chapter cache in `resetLogin()`, preserving `quiz_cache.json` and `review_queue.json`;
    - Displays clear banner/dialog when returning from `captchaAlert` notification (decision `2A`).
  - `assets/modern_ui.html` (maintaining 4-tab glass dock & 8 light/dark WCAG AA themes):
    - **主页**: course list with 3-state checkboxes (`none/all/partial`), order buttons when ≥ 2 selected, expandable chapter tree with finished/locked badges & per-chapter toggle, queue progress & guardrail pause/countdown pills, captcha alert banner.
    - **仪表盘**: segmented control switching `运行概览` / `待复核 (N)` / `本地题库 (M)` with search, copy reference answer, mark resolved, export/import/clear.
    - **设置页**: Primary AI `[测试连接]` button + collapsible Backup AI source card with `[测试连接]`; Guardrails card (`仅 Wi-Fi` / `低电量阈值` / `定时停止`); Local Quiz Cache toggle; Version `v3.0.0` + `[检查更新]` card.

- [ ] **Step 1: Extend `ModernUiBridge.java` with new actions and state snapshot fields**
  Keep state JSON compact (only include `chapters` for expanded/cached courses; send `reviewItems` and `quizCacheSummary` / paginated or filtered cache entries cleanly).
- [ ] **Step 2: Update `MainActivity.java` with `StudyPlanManager` orchestration, async `AiProbe` & `UpdateChecker`, SAF import/export, `EXTRA_OPEN_LOGIN`, and `resetLogin` cleanup**
- [ ] **Step 3: Update `assets/modern_ui.html` implementing the 3 UI surfaces cleanly in modular sections**
  Validate JS syntax with Node (`new Function(...)`) and respect `DESIGN.md` semantic tokens and `prefers-reduced-motion`.
- [ ] **Step 4: Compile `src/` and verify JS syntax + existing tests**
  Run: `node -e "const fs=require('fs'); const m=fs.readFileSync('assets/modern_ui.html','utf8').match(/<script>([\s\S]*?)<\/script>/); new Function(m[1]); console.log('modern_ui.html JS OK');"`
  Expected: `modern_ui.html JS OK`, zero Java compile errors.
- [ ] **Step 5: Commit**
  `git add src/com/whale/studyhelper/ModernUiBridge.java src/com/whale/studyhelper/MainActivity.java assets/modern_ui.html proguard-rules.pro && git commit -m "feat(v3): integrate tree multi-select UI, dashboard review/cache tabs, AI probe, guardrails, and SAF"`

---

### Task 12: CI Workflow Expansion, `README.md` Sync & Full Release Verification

**Files:**
- Modify: `.github/workflows/build.yml`
- Modify: `README.md`

- [ ] **Step 1: Add all new JVM tests (`MiniJsonTest`, `AiRouterTest`, `AiProbeTest`, `UpdateCheckerTest`, `StudyPlanManagerTest`, `GuardPolicyTest`, `WatchdogTest`, `QuizCacheStoreTest`, `ReviewQueueStoreTest`) and `v3_features_regression.test.js` to `.github/workflows/build.yml`**
- [ ] **Step 2: Update `README.md` to reflect `v3.0.0`, actual APK size, new architecture modules, and updated unit test commands**
- [ ] **Step 3: Run complete local verification suite (all 18 JVM tests + all 4 Node JS tests)**
  Expected: every single suite exits 0 with `failed=0`.
- [ ] **Step 4: Run `build.ps1` with release keystore and verify APK size `<= 230 KB` + `apksigner verify`**
  Expected: `Verifies`, `StudyWhale-v3.0.0.apk <= 230 KB`, SHA-256 cert matches `45a5c7d0697ba5d8...`.
- [ ] **Step 5: Commit**
  `git add .github/workflows/build.yml README.md && git commit -m "chore(v3): expand CI tests and update README for StudyWhale v3.0.0"`

---

## Self-Review Check
- **Spec coverage**: Every one of the 8/9 spec goals (dual AI, AI probe, update check, cleanup/README, two-level tree multi-select + native progression, guardrails, watchdog/alerts, quiz cache + SAF, subjective 1A + review queue) maps to Tasks 1–12 with zero orphan requirements.
- **Type consistency**: Verified `StudyPlanManager` (`MODE_ALL_PENDING`/`MODE_CUSTOM`), `ChaoxingModels.resolveTargetChapters`, `AiRouter.rewriteRequestBody`, `GuardPolicy.shouldBlockNetwork`, `QuizCacheStore.fingerprint`, and `StudyBridge` method names match across all tasks.
- **Review Focus coverage**: All 5 high-risk failure modes are explicitly pinned to unit/regression tests in Tasks 2, 7, 8, 9, 10, and 11.
