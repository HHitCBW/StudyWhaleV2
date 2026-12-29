// ==UserScript==
// @name         学习通刷课助手
// @namespace    cx-auto-study
// @version      1.0.10
// @description  学习通任务点自动完成:视频/音频原速静音连播、自动切章、弹题与章节测验自动答题(字体加密自动解密 + DeepSeek AI 作答)、文档/图片任务处理、拟人化防检测
// @author       cx-auto-study contributors
// @license      MIT
// @homepageURL  https://github.com/DaRin1403/xuexitong-autostudy
// @supportURL   https://github.com/DaRin1403/xuexitong-autostudy/issues
// @updateURL    https://cdn.jsdelivr.net/gh/DaRin1403/xuexitong-autostudy@main/%E5%AD%A6%E4%B9%A0%E9%80%9A%E5%88%B7%E8%AF%BE%E5%8A%A9%E6%89%8B.user.js
// @downloadURL  https://cdn.jsdelivr.net/gh/DaRin1403/xuexitong-autostudy@main/%E5%AD%A6%E4%B9%A0%E9%80%9A%E5%88%B7%E8%AF%BE%E5%8A%A9%E6%89%8B.user.js
// @match        *://*.chaoxing.com/*
// @run-at       document-end
// @grant        GM_getValue
// @grant        GM_info
// @grant        GM_setValue
// @grant        GM_xmlhttpRequest
// @connect      127.0.0.1
// @connect      api.tikuhai.com
// @connect      cx.icodef.com
// @connect      tk.enncy.cn
// @connect      api.muketool.com
// @connect      api.deepseek.com
// @connect      cdn.jsdelivr.net
// @noframes
// ==/UserScript==
//
// ⚠️ 免责声明
// 本脚本仅供个人学习辅助与技术研究使用。使用本脚本可能违反学习通(超星)平台服务条款,
// 平台已声明使用人工智能等技术监控"刷课"行为并可能通报所在高校。请自行评估风险,
// 合理设置(原速、每日上限、拟人化),使用产生的一切后果由使用者自行承担。

(function () {
  'use strict';

  /* ==================== 配置 ==================== */
  const DEFAULT_CONFIG = {
    speed: 2,              // 视频倍速(默认 2x 最快;1 = 原速最安全,2x 检测风险最高,自行权衡)
    autoVideo: true,       // 自动处理视频任务
    autoAudio: true,       // 自动处理音频任务
    autoWork: true,        // 自动做章节测验
    autoSubmit: true,      // 正确率达标自动提交测验
    autoJump: true,        // 本章完成后自动切下一章
    answerIntervalMin: 0,  // 每题最小间隔(秒,0=最快)
    answerIntervalMax: 0,  // 每题最大间隔(秒,0=最快)
    submitDelayMin: 0,     // 提交前最小延迟(秒,0=最快)
    submitDelayMax: 0,     // 提交前最大延迟(秒,0=最快)
    minAccuracy: 0.6,      // 最低正确率,低于则暂存不提交
    quizDelayMin: 0,       // 弹题作答前等待(秒,0=最快)
    quizDelayMax: 0,
    dailyLimitMinutes: 0,   // 每日刷课时长上限(分钟),0 = 不限
    deliberateErrorRate: 0, // 故意答错率 0~0.2(0=不故意错)
    aiEnabled: false,      // 启用 DeepSeek AI 答题(需填 key)
    aiKey: '',              // 个人 API Key:点面板 ⚙ 填写(platform.deepseek.com 创建,只存本机)
    aiUrl: 'https://api.deepseek.com/v1/chat/completions',
    aiModel: 'deepseek-reasoner',
    useTiku: false,         // 免费题库站(已停止免费,默认关闭,纯 AI 答题)
    quizCacheEnabled: true, // 本地智能题库缓存开关(由原生宿主同步)
    reportUrl: '',          // 状态上报地址(调试用,留空=关闭);如 http://127.0.0.1:8790/report
  };

  function loadConfig() {
    try {
      const saved = (typeof GM_getValue !== 'undefined')
        ? GM_getValue('cxConfig', null)
        : JSON.parse(localStorage.getItem('cxConfig') || 'null');
      if (saved && typeof saved === 'object') return Object.assign({}, DEFAULT_CONFIG, saved);
    } catch (e) { /* ignore */ }
    return Object.assign({}, DEFAULT_CONFIG);
  }
  function saveConfig(cfg) {
    try {
      if (typeof GM_setValue !== 'undefined') GM_setValue('cxConfig', cfg);
      else localStorage.setItem('cxConfig', JSON.stringify(cfg));
    } catch (e) { /* ignore */ }
  }
  let CONFIG = loadConfig();
  let configVersion = (typeof window !== 'undefined' && typeof window.__cxConfigVersion === 'number' && Number.isFinite(window.__cxConfigVersion))
    ? window.__cxConfigVersion
    : 1;
  let activeCtrl = null;
  let aiFailCount = 0;
  let aiCooldownUntil = 0;
  let aiCooldownWarned = false;

  function bumpConfigVersion(patch) {
    const prev = { aiKey: CONFIG.aiKey, aiUrl: CONFIG.aiUrl, aiModel: CONFIG.aiModel, aiEnabled: CONFIG.aiEnabled };
    const hasExplicitVersion = !!(patch && typeof patch.configVersion === 'number' && Number.isFinite(patch.configVersion) && patch.configVersion > configVersion);
    if (hasExplicitVersion) {
      configVersion = patch.configVersion;
    } else {
      configVersion++;
    }
    const aiFieldsUpdated = !!(patch && (
      // 宿主下发真实 Key 始终使用固定占位符 "__native__"，只要带 aiKey 且启用 AI（或带新 configVersion）即视为可能更换了真实 Key
      ('aiKey' in patch && (patch.aiKey !== prev.aiKey || (patch.aiKey === '__native__' && hasExplicitVersion))) ||
      ('aiUrl' in patch && patch.aiUrl !== prev.aiUrl) ||
      ('aiModel' in patch && patch.aiModel !== prev.aiModel) ||
      ('aiEnabled' in patch && patch.aiEnabled !== prev.aiEnabled)
    ));
    if (aiFieldsUpdated) {
      // 用户修改 AI 配置后立即解除旧配置触发的 10 分钟熔断
      aiFailCount = 0;
      aiCooldownUntil = 0;
      aiCooldownWarned = false;
    }
  }

  function isCtrlAlive(ctrl) {
    const target = ctrl || activeCtrl;
    return !target || !target.disposed;
  }

  function isNodeConnected(node) {
    if (!node) return false;
    if (typeof node.isConnected === 'boolean') return node.isConnected;
    const doc = node.ownerDocument;
    if (!doc) return true;
    const root = doc.documentElement || doc.body;
    if (root && typeof root.contains === 'function') return root.contains(node);
    return true;
  }

  // [StudyWhale] 允许 Android 宿主动态调整配置（门槛/AI Key 等），无需重载页面
  let GUARD_PAUSED = false;
  let GUARD_PAUSE_REASON = '';
  let activeVideoPlayer = null;
  let activeAudioEl = null;

  function collectMediaElements(rootWin, depth, out) {
    const res = out || { videos: [], audios: [] };
    if (!rootWin || (depth || 0) > 3) return res;
    try {
      const doc = rootWin.document;
      if (!doc) return res;
      Array.from(doc.querySelectorAll('video')).forEach((v) => res.videos.push(v));
      Array.from(doc.querySelectorAll('audio')).forEach((a) => res.audios.push(a));
      const frames = Array.from(doc.querySelectorAll('iframe'));
      for (let i = 0; i < frames.length; i++) {
        try {
          if (frames[i].contentWindow) collectMediaElements(frames[i].contentWindow, (depth || 0) + 1, res);
        } catch (e) { /* 跨域忽略 */ }
      }
    } catch (e) { /* ignore */ }
    return res;
  }

  try {
    window.__cxGetConfig = function () { return CONFIG; };
    window.__cxApplyConfig = function (patch) {
      try {
        const cleanPatch = patch && typeof patch === 'object' ? Object.assign({}, patch) : {};
        bumpConfigVersion(cleanPatch);
        delete cleanPatch.configVersion;
        if (cleanPatch.domRules && typeof cleanPatch.domRules === 'object') {
          try { Object.assign(RULES, cleanPatch.domRules); } catch (e) {}
        }
        Object.assign(CONFIG, cleanPatch);
        saveConfig(CONFIG);
      } catch (e) {}
    };
    // [StudyWhale] 原生挂机护栏/安全验证暂停与恢复钩子
    window.__cxGuardPause = function (paused, reason) {
      try {
        GUARD_PAUSED = !!paused;
        GUARD_PAUSE_REASON = GUARD_PAUSED ? String(reason || '') : '';
        const media = collectMediaElements(window, 0);
        if (GUARD_PAUSED) {
          try { if (activeVideoPlayer && typeof activeVideoPlayer.pause === 'function') activeVideoPlayer.pause(); } catch (e) {}
          try { if (activeAudioEl && typeof activeAudioEl.pause === 'function') activeAudioEl.pause(); } catch (e) {}
          media.videos.forEach((v) => { try { if (typeof v.pause === 'function') v.pause(); } catch (e) {} });
          media.audios.forEach((a) => { try { if (typeof a.pause === 'function') a.pause(); } catch (e) {} });
          log('⏸ 护栏已暂停播放' + (GUARD_PAUSE_REASON ? '（' + GUARD_PAUSE_REASON + '）' : ''), 'warn');
        } else if (!PAUSED) {
          let resumed = false;
          if (activeVideoPlayer && typeof activeVideoPlayer.play === 'function') {
            try { activeVideoPlayer.play(); resumed = true; } catch (e) {}
          }
          if (activeAudioEl && typeof activeAudioEl.play === 'function') {
            try { const r = activeAudioEl.play(); if (r && typeof r.catch === 'function') r.catch(() => {}); resumed = true; } catch (e) {}
          }
          if (!resumed) {
            media.videos.forEach((v) => {
              try { if (typeof v.play === 'function' && !v.ended) { const r = v.play(); if (r && typeof r.catch === 'function') r.catch(() => {}); } } catch (e) {}
            });
          }
          log('▶ 护栏条件恢复，继续播放', 'ok');
        }
      } catch (e) {}
    };
  } catch (e) {}

  // [StudyWhale] 机型/WebView 自适应规则（Android 宿主 DeviceProfile 注入 window.__cxRules）
  const RULES = (typeof window !== 'undefined' && window.__cxRules && typeof window.__cxRules === 'object') ? window.__cxRules : {};
  function ruleStr(name, fallback) { const v = RULES[name]; return (typeof v === 'string' && v) ? v : fallback; }
  function ruleNum(name, fallback) { const v = Number(RULES[name]); return (isFinite(v) && v > 0) ? v : fallback; }
  function ruleList(name) { const v = RULES[name]; return Array.isArray(v) ? v.filter((x) => typeof x === 'string' && x) : []; }
  if (RULES.profile) {
    try { console.log('[StudyWhale] device rule profile: ' + RULES.profile); } catch (e) {}
  }
  // 一次性迁移(v1.0.6):旧存储的 240 分钟上限 / 1x 倍速 强制升级为新默认(0 不限 + 2x)
  try {
    const MIG = 'cxMigV105';
    const done = (typeof GM_getValue !== 'undefined') ? GM_getValue(MIG, false) : localStorage.getItem(MIG);
    if (!done) {
      CONFIG.dailyLimitMinutes = 0;
      CONFIG.speed = 2;
      saveConfig(CONFIG);
      if (typeof GM_setValue !== 'undefined') GM_setValue(MIG, true);
      else localStorage.setItem(MIG, '1');
    }
  } catch (e) { /* ignore */ }
  if (CONFIG.speed > 2) { CONFIG.speed = 2; }  // 倍速上限 2x

  /* 题目收集器:做过的题(题干+选项+答案)自动积累,导出后交给 AI 整理成考前手册 */
  let COLLECTED = [];
  try {
    COLLECTED = (typeof GM_getValue !== 'undefined')
      ? GM_getValue('cxQuestions', [])
      : JSON.parse(localStorage.getItem('cxQuestions') || '[]');
    if (!Array.isArray(COLLECTED)) COLLECTED = [];
  } catch (e) { COLLECTED = []; }
  function recordQuestion(q, answer) {
    try {
      COLLECTED.push({ q: q.question, t: String(q.type), o: (q.options || []).join('§'), a: (answer || []).join('|') });
      if (COLLECTED.length > 5000) COLLECTED = COLLECTED.slice(-5000);
      if (typeof GM_setValue !== 'undefined') GM_setValue('cxQuestions', COLLECTED);
      else localStorage.setItem('cxQuestions', JSON.stringify(COLLECTED));
    } catch (e) { /* ignore */ }
  }
  function exportQuestions() {
    if (!COLLECTED.length) { log('📋 还没有收集到题目(做完学习检测/弹题后自动收集)', 'warn'); return; }
    const data = JSON.stringify(COLLECTED);
    const done = () => log(`📋 已导出 ${COLLECTED.length} 道题,全选复制发给 AI 助手`, 'ok');
    try {
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(data).then(done).catch(() => { showExportBox(data); });
      } else showExportBox(data);
    } catch (e) { showExportBox(data); }
  }
  function showExportBox(data) {
    const ta = document.createElement('textarea');
    ta.value = data;
    ta.style.cssText = 'position:fixed;left:16px;bottom:16px;width:460px;height:220px;z-index:2147483647;background:rgba(255,255,255,0.95);color:#3b3b43;border:1px solid rgba(255,255,255,0.6);border-radius:8px;padding:8px;font:12px monospace;box-shadow:0 8px 32px rgba(160,60,120,0.22)';
    document.body.appendChild(ta);
    ta.focus(); ta.select();
    ta.addEventListener('blur', () => { try { ta.remove(); } catch (e) {} });
    log('📋 题目数据已生成在左下角文本框,全选(Ctrl+A)复制后发给 AI 助手', 'ok');
  }

  /* ==================== 工具函数 ==================== */
  const sleep = (s) => new Promise((r) => setTimeout(r, s * 1000));
  const randomSleep = (min, max) => sleep(Math.floor(Math.random() * (max - min + 1)) + min);

  function sleepCancelable(s, ctrl, cancelCheck) {
    const ms = Math.max(0, Math.round((Number(s) || 0) * 1000));
    if (ms === 0) return Promise.resolve();
    return new Promise((resolve) => {
      if (!isCtrlAlive(ctrl) || (cancelCheck && cancelCheck())) { resolve(); return; }
      let done = false;
      let tid = null;
      const finish = () => {
        if (done) return;
        done = true;
        if (tid !== null) { try { clearTimeout(tid); } catch (e) {} }
        resolve();
      };
      tid = setTimeout(finish, ms);
      const target = ctrl || activeCtrl;
      if (target && typeof target.addCleanup === 'function') {
        target.addCleanup(finish);
      }
    });
  }

  function waitElementLoaded(win, selector, timeoutMs = 60000, ctrl) {
    timeoutMs = Math.round(timeoutMs * ruleNum('waitScale', 1));
    const targetCtrl = ctrl || activeCtrl;
    return new Promise((resolve, reject) => {
      if (!isCtrlAlive(targetCtrl)) { reject(new Error('controller_disposed')); return; }
      let done = false;
      let timer = null;
      const finish = (ok, err) => {
        if (done) return;
        done = true;
        if (timer !== null) { try { clearInterval(timer); } catch (e) {} timer = null; }
        if (ok) resolve();
        else reject(err);
      };
      if (targetCtrl && typeof targetCtrl.addCleanup === 'function') {
        targetCtrl.addCleanup(() => finish(false, new Error('controller_disposed')));
      }
      const start = Date.now();
      timer = setInterval(() => {
        if (!isCtrlAlive(targetCtrl)) { finish(false, new Error('controller_disposed')); return; }
        try {
          if (win.document.querySelector(selector)) { finish(true); return; }
        } catch (e) { /* iframe 未就绪 */ }
        if (Date.now() - start > timeoutMs) { finish(false, new Error('等待元素超时: ' + selector)); }
      }, 200);
    });
  }

  function waitIframeLoaded(iframe, timeoutMs = 60000, ctrl) {
    timeoutMs = Math.round(timeoutMs * ruleNum('waitScale', 1));
    const targetCtrl = ctrl || activeCtrl;
    return new Promise((resolve, reject) => {
      if (!isCtrlAlive(targetCtrl)) { reject(new Error('controller_disposed')); return; }
      let done = false;
      let timer = null;
      const finish = (ok, err) => {
        if (done) return;
        done = true;
        if (timer !== null) { try { clearInterval(timer); } catch (e) {} timer = null; }
        if (ok) resolve();
        else reject(err);
      };
      if (targetCtrl && typeof targetCtrl.addCleanup === 'function') {
        targetCtrl.addCleanup(() => finish(false, new Error('controller_disposed')));
      }
      const start = Date.now();
      timer = setInterval(() => {
        if (!isCtrlAlive(targetCtrl)) { finish(false, new Error('controller_disposed')); return; }
        try {
          if (iframe.contentDocument && iframe.contentDocument.readyState === 'complete') { finish(true); return; }
        } catch (e) { /* ignore */ }
        if (Date.now() - start > timeoutMs) { finish(false, new Error('iframe 加载超时')); }
      }, 200);
    });
  }

  // HTML 转纯文本(保留 img/sub/sup/br)
  function clean(html) {
    if (html == null) return '';
    return String(html)
      .replace(/<((?!img|sub|sup|br)[^>]+)>/g, '')
      .replace(/&nbsp;/g, ' ')
      .replace(/\s+/g, ' ')
      .replace(/<br\s*\/?>/gi, '\n')
      .trim();
  }
  // 去题型前缀【单选题】和分值后缀(2.0分)
  const cl = (str) => String(str).replace(/^【.*?】\s*/, '').replace(/\s*（\d+(\.\d+)?分）$/, '');

  // 跨域请求:油猴环境用 GM_xmlhttpRequest,普通环境降级 fetch
  function cxFetch(url, { method = 'GET', data = null, headers = {}, timeout = 10000 } = {}) {
    return new Promise((resolve, reject) => {
      if (typeof GM_xmlhttpRequest !== 'undefined') {
        GM_xmlhttpRequest({
          method, url, data, headers, timeout,
          onload: (res) => resolve(res.responseText),
          onerror: (err) => reject(err),
          ontimeout: () => reject(new Error('timeout'))
        });
      } else {
        fetch(url, { method, headers, body: data }).then((r) => r.text()).then(resolve).catch(reject);
      }
    });
  }

  /* ==================== 日志面板 ==================== */
  let logPanel = null;
  let logLines = [];

  function setStatus(text) {
    if (!isCtrlAlive()) return;
    try {
      if (typeof window !== 'undefined' && window.__cxBridge && typeof window.__cxBridge.status === 'function') {
        window.__cxBridge.status(String(text));
      } else if (typeof AndroidBridge !== 'undefined' && AndroidBridge.studyStatus) {
        AndroidBridge.studyStatus(String(text));
      }
    } catch (e) {}
    const el = document.getElementById('cxStatus');
    if (el) el.textContent = text;
    // 状态文字右侧按钮:工作中(未暂停)→ 停止;待机/已暂停 → 开始
    const btn = document.getElementById('cxRunBtn');
    if (btn) btn.textContent = (text === '工作中' && !PAUSED) ? '⏸' : '▶';
  }

  function log(msg, level = 'info') {
    try {
      if (typeof window !== 'undefined' && window.__cxBridge && typeof window.__cxBridge.log === 'function') {
        window.__cxBridge.log(String(msg), String(level));
      } else if (typeof AndroidBridge !== 'undefined' && AndroidBridge.studyLog) {
        AndroidBridge.studyLog(String(msg), String(level));
      }
    } catch (e) {}
    const time = new Date().toLocaleTimeString('zh-CN', { hour12: false });
    const line = `[${time}] ${msg}`;
    const color = level === 'ok' ? '#7ee787' : level === 'warn' ? '#f0b72f' : level === 'err' ? '#f85149' : '#58a6ff';
    console.log(`%c[刷课助手] ${line}`, `color:${color}`);
    if (logPanel) {
      logLines.push({ line, level });
      if (logLines.length > 60) logLines.shift();
      const logsEl = document.getElementById('cxLogs');
      if (logsEl) {
        logsEl.innerHTML = logLines.map((l) => `<div class="${l.level}">${l.line}</div>`).join('');
        logsEl.scrollTop = logsEl.scrollHeight;
      }
    }
    scheduleReport();
  }

  // ===== 本地状态上报(可选:填了「上报地址」才生效,把页面真实状态推给本机监听程序)=====
  let lastReportAt = 0;
  let reportTimer = null;
  function scriptVersion() {
    try { if (typeof GM_info !== 'undefined' && GM_info.script && GM_info.script.version) return GM_info.script.version; } catch (e) { /* ignore */ }
    // [StudyWhale] 宿主没有注入 GM_info 时退回内置版本号（原先显示 vunknown）
    return '1.0.10';
  }
  function buildSnapshot() {
    const v = document.querySelector('video');
    const jobs = Array.from(document.querySelectorAll(ruleStr('jobIconSelector', '.ans-job-icon')));
    const statusEl = document.getElementById('cxStatus');
    return {
      at: Date.now(),
      time: new Date().toLocaleString('zh-CN'),
      version: scriptVersion(),
      url: location.href,
      title: document.title,
      status: statusEl ? statusEl.textContent : '',
      config: {
        speed: CONFIG.speed, aiEnabled: CONFIG.aiEnabled, aiModel: CONFIG.aiModel,
        useTiku: CONFIG.useTiku, dailyLimitMinutes: CONFIG.dailyLimitMinutes,
        autoSubmit: CONFIG.autoSubmit, autoJump: CONFIG.autoJump,
        minAccuracy: CONFIG.minAccuracy, deliberateErrorRate: CONFIG.deliberateErrorRate,
        answerIntervalMin: CONFIG.answerIntervalMin, submitDelayMin: CONFIG.submitDelayMin
      },
      video: v ? {
        cur: Math.round(v.currentTime), dur: Math.round(v.duration) || null,
        rate: v.playbackRate, paused: v.paused, muted: v.muted
      } : null,
      jobsOld: jobs.length ? {
        total: jobs.length,
        finished: jobs.filter((e) => e.classList.contains('ans-job-finished')).length
      } : null,
      cards: document.querySelectorAll('mooc-ans, .knowledge-card').length,
      frames: Array.from(document.querySelectorAll('iframe')).map((f) => (f.src || '').slice(0, 120)).slice(0, 12),
      quiz: {
        TiMu: document.querySelectorAll('.TiMu').length,
        questionLi: document.querySelectorAll('.questionLi').length,
        fontEnc: document.querySelectorAll('.font-cxsecret').length,
        checked: document.querySelectorAll('input[type=radio]:checked, input[type=checkbox]:checked').length
      },
      logs: logLines.slice(-25).map((l) => l.line),
      diag: (function () {
        try {
          const li = document.querySelector('.questionLi') || document.querySelector('.TiMu');
          if (!li) return null;
          const ti = li.querySelector('input[name^=answertype]');
          const ue = (typeof window.UE !== 'undefined') ? window.UE : null;
          const keys = (ue && ue.instants) ? Object.keys(ue.instants) : null;
          let ueLen = null;
          try {
            if (keys && keys.length) {
              const ed = ue.instants[keys[0]];
              if (ed && typeof ed.getContent === 'function') ueLen = String(ed.getContent()).replace(/<[^>]*>/g, '').length;
            }
          } catch (e) { /* ignore */ }
          return {
            answertype: ti ? ti.value : null,
            textareas: Array.from(li.querySelectorAll('textarea')).map((t) => ({
              id: t.id || null, name: t.name || null,
              hidden: (t.offsetParent === null), cls: (t.className || '').slice(0, 40)
            })),
            iframes: Array.from(li.querySelectorAll('iframe')).map((f) => ({
              id: f.id || null, cls: (f.className || '').slice(0, 40),
              sameOrigin: (function () { try { return !!f.contentDocument; } catch (e) { return false; } })()
            })),
            editables: li.querySelectorAll('[contenteditable="true"]').length,
            hasUE: !!ue,
            ueInstants: keys,
            ueContentLen: ueLen,
            optionInputs: li.querySelectorAll('input[type=radio], input[type=checkbox]').length
          };
        } catch (e) { return { error: String(e && e.message) }; }
      })()
    };
  }
  function pushReport(force) {
    const url = (CONFIG.reportUrl || '').trim();
    if (!url) return;
    const now = Date.now();
    if (!force && now - lastReportAt < 4000) return;   // 限流:最快 4 秒一次
    lastReportAt = now;
    try {
      GM_xmlhttpRequest({
        method: 'POST',
        url: url,
        data: JSON.stringify(buildSnapshot()),
        headers: { 'Content-Type': 'application/json' },
        timeout: 4000,
        onerror: () => {},
        ontimeout: () => {}
      });
    } catch (e) { /* 上报是可选能力,失败静默 */ }
  }
  function scheduleReport() {
    if (reportTimer) return;
    reportTimer = setTimeout(() => { reportTimer = null; pushReport(true); }, 800);
  }
  function startReporterHeartbeat() {
    if (!(CONFIG.reportUrl || '').trim()) return;
    pushReport(true);
    const id = setInterval(() => {
      if (!isCtrlAlive()) { clearInterval(id); return; }
      pushReport(false);
    }, 10000);
    if (activeCtrl && typeof activeCtrl.addCleanup === 'function') {
      activeCtrl.addCleanup(() => clearInterval(id));
    }
  }

  function initPanel() {
    if (logPanel) return;
    logPanel = document.createElement('div');
    logPanel.id = 'cx-panel';
    logPanel.innerHTML =
      '<div id="cxTitle" title="按住此处可拖动面板">📚 学习通刷课助手 <span id="cxStatus">待机</span><span id="cxRunBtn" title="开始/停止挂机">▶</span><span id="cxToggleBtn" title="展开/收起日志">▼</span><span id="cxCfgBtn" title="配置">⚙</span></div>' +
      '<div id="cxLogs"></div>';
    const style = document.createElement('style');
    style.textContent =
      // ===== Kaguya 主题(樱花粉 × 液态玻璃)=====
      '#cx-panel{position:fixed;right:16px;bottom:16px;width:360px;max-height:280px;overflow:hidden;background:linear-gradient(rgba(252,232,243,0.97),rgba(248,224,238,0.94));color:#3b3b43;border:1px solid rgba(255,255,255,0.6);border-radius:12px;font:12px/1.6 "Microsoft YaHei",sans-serif;z-index:2147483647;box-shadow:inset 0 1px 0 rgba(255,255,255,0.85),0 8px 32px rgba(160,60,120,0.22);backdrop-filter:blur(14px) saturate(160%)}' +
      '#cxTitle{padding:8px 12px;font-weight:600;cursor:move;display:flex;gap:8px;align-items:center;color:#3b3b43;background:linear-gradient(rgba(238,161,195,0.82),rgba(228,146,184,0.68));border-bottom:1px solid rgba(255,255,255,0.6);box-shadow:inset 0 1px 0 rgba(255,255,255,0.85);user-select:none}' +
      '#cxStatus{color:#15803d;font-weight:400}' +
      '#cxRunBtn,#cxToggleBtn,#cxCfgBtn{cursor:pointer;font-size:13px;color:#fff;background:linear-gradient(rgba(238,120,180,0.72),rgba(224,100,165,0.55));border:1px solid rgba(255,255,255,0.55);border-radius:8px;padding:2px 8px;line-height:1.4;box-shadow:0 3px 10px rgba(200,110,155,0.3);transition:box-shadow .15s}' +
      '#cxRunBtn:hover,#cxToggleBtn:hover,#cxCfgBtn:hover{background:linear-gradient(rgba(236,90,163,0.95),rgba(224,80,152,0.85))}' +
      '#cxRunBtn:active,#cxToggleBtn:active,#cxCfgBtn:active{background:linear-gradient(rgba(0,0,0,0.12),rgba(0,0,0,0.12)),linear-gradient(rgba(236,90,163,0.95),rgba(224,80,152,0.85));box-shadow:inset 0 2px 4px rgba(150,30,90,0.3)}' +
      '#cxCfgBtn{margin-left:auto}' +
      '#cxLogs{padding:0 12px 8px;overflow-y:auto;max-height:220px}' +
      '#cxLogs div{color:#6b6670;margin:2px 0;border-left:3px solid rgba(228,146,184,0.5);padding-left:6px;word-break:break-all}' +
      '#cxLogs div.ok{border-color:#16a34a;color:#15803d}' +
      '#cxLogs div.warn{border-color:#d97706;color:#b45309}' +
      '#cxLogs div.err{border-color:#dc2626;color:#b91c1c}' +
      '#cxCfgPanel{position:fixed;right:16px;bottom:8px;width:400px;max-height:82vh;overflow-y:auto;background:linear-gradient(rgba(252,228,240,0.88),rgba(247,215,232,0.72));color:#3b3b43;border:1px solid rgba(255,255,255,0.6);border-radius:12px;padding:12px;z-index:2147483647;font:13px/1.5 "Microsoft YaHei";box-shadow:inset 0 1px 0 rgba(255,255,255,0.85),0 8px 32px rgba(160,60,120,0.22);backdrop-filter:blur(14px) saturate(160%)}' +
      '#cxCfgPanel .field{margin:10px 0;border-bottom:1px solid rgba(255,255,255,0.5);padding-bottom:10px}' +
      '#cxCfgPanel .label{font-weight:600;margin-bottom:4px}' +
      '#cxCfgPanel .hint{font-size:11px;color:#9a949c;margin-top:4px;line-height:1.5}' +
      '#cxCfgPanel input{width:100%;box-sizing:border-box;background:rgba(255,255,255,0.75);color:#3b3b43;border:1px solid rgba(255,255,255,0.6);border-radius:8px;padding:5px 8px}' +
      '#cxCfgPanel input:focus{outline:none;border-color:#ec4899}' +
      '#cxCfgPanel input[type=checkbox]{width:16px;height:16px;accent-color:#ec4899}' +
      '#cxCfgPanel select{width:100%;box-sizing:border-box;background:rgba(255,255,255,0.75);color:#3b3b43;border:1px solid rgba(255,255,255,0.6);border-radius:8px;padding:5px 8px}' +
      '#cxCfgPanel select:focus{outline:none;border-color:#ec4899}' +
      '#cxCfgPanel .btns{display:flex;justify-content:flex-end;gap:8px;margin-top:4px}' +
      '#cxCfgPanel button{background:linear-gradient(rgba(238,120,180,0.72),rgba(224,100,165,0.55));border:1px solid rgba(255,255,255,0.55);color:#fff;border-radius:8px;padding:6px 14px;cursor:pointer;font-size:13px;box-shadow:0 3px 10px rgba(200,110,155,0.3)}' +
      '#cxCfgPanel button:hover{background:linear-gradient(rgba(236,90,163,0.95),rgba(224,80,152,0.85))}' +
      '#cxCfgPanel button:active{background:linear-gradient(rgba(0,0,0,0.12),rgba(0,0,0,0.12)),linear-gradient(rgba(236,90,163,0.95),rgba(224,80,152,0.85));box-shadow:inset 0 2px 4px rgba(150,30,90,0.3)}' +
      '#cxCfgPanel button#cfgClose{background:transparent;color:#3b3b43;border:1px solid transparent;box-shadow:none}' +
      '#cxCfgPanel button#cfgClose:hover{background:linear-gradient(rgba(240,155,196,0.4),rgba(228,145,184,0.32));border-color:rgba(255,255,255,0.6)}' +
      '#cxCfgPanel button#cfgClose:active{background:linear-gradient(rgba(0,0,0,0.12),rgba(0,0,0,0.12)),linear-gradient(rgba(240,155,196,0.4),rgba(228,145,184,0.32))}';
    document.head.appendChild(style);
    document.body.appendChild(logPanel);
    log('刷课助手 v' + scriptVersion() + ' 已加载(看这一行确认版本)');
    document.getElementById('cxCfgBtn').addEventListener('click', showConfigUI);
    document.getElementById('cxRunBtn').addEventListener('click', togglePause);
    // 展开/收起日志(小按钮,表头其余区域留给拖拽)
    document.getElementById('cxToggleBtn').addEventListener('click', () => {
      const logsEl = document.getElementById('cxLogs');
      const hidden = logsEl.style.display === 'none';
      logsEl.style.display = hidden ? '' : 'none';
      document.getElementById('cxToggleBtn').textContent = hidden ? '▼' : '▲';
    });
    // 表头拖拽移动面板(按住表头空白处拖动;按钮区域不触发拖拽)
    const titleEl = document.getElementById('cxTitle');
    titleEl.addEventListener('mousedown', (e) => {
      if (e.target.closest('#cxRunBtn, #cxToggleBtn, #cxCfgBtn')) return;
      e.preventDefault();
      const rect = logPanel.getBoundingClientRect();
      const startX = e.clientX;
      const startY = e.clientY;
      logPanel.style.left = rect.left + 'px';
      logPanel.style.top = rect.top + 'px';
      logPanel.style.right = 'auto';
      logPanel.style.bottom = 'auto';
      const onMove = (ev) => {
        logPanel.style.left = (rect.left + ev.clientX - startX) + 'px';
        logPanel.style.top = (rect.top + ev.clientY - startY) + 'px';
      };
      const onUp = () => {
        document.removeEventListener('mousemove', onMove);
        document.removeEventListener('mouseup', onUp);
      };
      document.addEventListener('mousemove', onMove);
      document.addEventListener('mouseup', onUp);
    });
    // 首次启动引导(显示在日志区顶部,滚动可见)
    if (logLines.length === 0) {
      logLines.push({ line: '💡 打开课程章节页即自动开始挂机(无需任何操作)', level: 'info' });
      logLines.push({ line: '⚙ 设置(每项都有说明) | 「开始/停止」控制挂机 | ▼ 展开收起日志', level: 'info' });
      logLines.push({ line: '🤖 自动做题:请点 ⚙ → 勾选 AI 答题并填写 DeepSeek API Key', level: 'warn' });
    }
    const initLogs = document.getElementById('cxLogs');
    if (initLogs) initLogs.innerHTML = logLines.map((l) => `<div class="${l.level}">${l.line}</div>`).join('');
  }

  let PAUSED = false;
  function togglePause() {
    PAUSED = !PAUSED;
    setStatus(PAUSED ? '已暂停' : '工作中');
    log(PAUSED ? '⏸ 已暂停挂机(当前任务完成后不再继续,点「开始」恢复)' : '▶ 已恢复挂机', PAUSED ? 'warn' : 'ok');
  }

  function showConfigUI() {
    const existing = document.getElementById('cxCfgPanel');
    if (existing) { existing.remove(); return; }
    const panel = document.createElement('div');
    panel.id = 'cxCfgPanel';
    panel.innerHTML =
      '<div class="field"><div class="label">🎬 视频倍速</div>' +
        '<input id="cfgSpeed" type="number" step="0.25" min="1" max="2" value="' + CONFIG.speed + '">' +
        '<div class="hint">默认 2x(最快);1 = 原速最安全,2x 被检测风险最高,自行权衡</div></div>' +
      '<div class="field"><div class="label">🤖 AI 答题(DeepSeek)</div>' +
        '<input id="cfgAI" type="checkbox" ' + (CONFIG.aiEnabled ? 'checked' : '') + '>' +
        '<div class="hint">开启后,题库查不到的题目交给大模型自动作答(单选/判断接近 100%)。需在下方填写 API Key</div></div>' +
      '<div class="field"><div class="label">🔑 AI Key</div>' +
        '<input id="cfgAIKey" type="password" placeholder="sk-..." value="' + CONFIG.aiKey + '">' +
        '<div class="hint">到所选平台的官网注册并创建 API Key(sk- 开头)。只保存在你本机浏览器,不会上传;各平台注册地址见仓库 docs/get-api-key.md</div></div>' +
      '<div class="field"><div class="label">🏢 AI 平台</div>' +
        '<select id="cfgProvider">' +
        '<option value="deepseek">DeepSeek(推荐)</option>' +
        '<option value="siliconflow">硅基流动(注册送额度)</option>' +
        '<option value="minimax">MiniMax</option>' +
        '<option value="zhipu">智谱 AI</option>' +
        '<option value="qwen">通义千问</option>' +
        '<option value="kimi">Kimi(月之暗面)</option>' +
        '<option value="openai">OpenAI 官方</option>' +
        '<option value="custom">其他 / 自定义</option>' +
        '</select>' +
        '<div class="hint">选好平台后,下面的模型名和接口地址会自动填好,你只需填 Key。选"其他/自定义"时手动填下面两格</div></div>' +
      '<div class="field"><div class="label">🧠 AI 模型</div>' +
        '<input id="cfgAIModel" type="text" list="cxModelList" value="' + CONFIG.aiModel + '">' +
        '<datalist id="cxModelList"></datalist>' +
        '<button id="cfgFetchModels" type="button" style="margin-top:6px">📋 自动获取模型列表</button>' +
        '<div class="hint">先填好上方 Key 和接口地址,再点按钮:自动拉取该平台的可用模型,点输入框即可选择,无需手动抄模型名。拉取失败就手动填(各平台模型名见仓库 docs/get-api-key.md)</div></div>' +
      '<div class="field"><div class="label">🌐 AI 接口地址</div>' +
        '<input id="cfgAIUrl" type="text" value="' + CONFIG.aiUrl + '">' +
        '<div class="hint">OpenAI 兼容接口地址(以 /chat/completions 结尾)。默认 DeepSeek;MiniMax、智谱、硅基流动等平台的地址见仓库 docs/get-api-key.md</div></div>' +
      '<div class="field"><div class="label">🎭 故意答错率(%)</div>' +
        '<input id="cfgErrRate" type="number" step="1" min="0" max="20" value="' + Math.round(CONFIG.deliberateErrorRate * 100) + '">' +
        '<div class="hint">拟人化:真人不会全对。填 8 = 8% 概率故意答错(判断题反着点、单选题点错项);填 0 关闭;多选不受影响</div></div>' +
      '<div class="field"><div class="label">⏱ 每日刷课上限(分钟)</div>' +
        '<input id="cfgDaily" type="number" step="30" min="0" max="1440" value="' + CONFIG.dailyLimitMinutes + '">' +
        '<div class="hint">0 = 不限时长(当前默认);设正数则刷满该时长自动停止,第二天恢复。防"一天刷完"的异常曲线时可设 240</div></div>' +
      '<div class="field"><div class="label">📤 自动提交测验</div>' +
        '<input id="cfgSubmit" type="checkbox" ' + (CONFIG.autoSubmit ? 'checked' : '') + '>' +
        '<div class="hint">正确率 ≥ 60% 才自动提交;不足则暂存不交(不乱交卷),你可以回该章重做</div></div>' +
      '<div class="field"><div class="label">📖 自动切章</div>' +
        '<input id="cfgJump" type="checkbox" ' + (CONFIG.autoJump ? 'checked' : '') + '>' +
        '<div class="hint">本章任务点全部完成后,自动进入下一章继续刷</div></div>' +
      '<div class="field"><div class="label">📡 状态上报地址(调试用)</div>' +
        '<input id="cfgReport" type="text" placeholder="http://127.0.0.1:8790/report" value="' + CONFIG.reportUrl + '">' +
        '<div class="hint">留空 = 关闭。填入本机监听地址后,脚本会把当前页面状态(视频进度/任务点/题目容器/最近日志)定时推过去,方便本机程序或 AI 直接读真实状态。只发往你自己填的地址,不经过任何第三方服务器</div></div>' +
      '<div class="field"><div class="label">📋 导出已收集题目</div>' +
        '<button id="cfgExport" type="button">复制题目数据</button>' +
        '<div class="hint">把做过的所有题目(题干+选项+答案)复制到剪贴板,可发给 AI 整理成考前手册;也可以拿去做题库备份</div></div>' +
      '<div class="btns"><button id="cfgClose">关闭</button><button id="cfgSave">保存</button></div>';
    document.body.appendChild(panel);
    document.getElementById('cfgSave').addEventListener('click', () => {
      const nextPatch = {
        speed: Math.min(2, Math.max(1, parseFloat(document.getElementById('cfgSpeed').value) || 1)),
        aiEnabled: document.getElementById('cfgAI').checked,
        aiKey: document.getElementById('cfgAIKey').value.trim(),
        aiModel: document.getElementById('cfgAIModel').value.trim() || 'deepseek-reasoner',
        aiUrl: document.getElementById('cfgAIUrl').value.trim() || 'https://api.deepseek.com/v1/chat/completions',
        deliberateErrorRate: (parseFloat(document.getElementById('cfgErrRate').value) || 0) / 100,
        dailyLimitMinutes: parseFloat(document.getElementById('cfgDaily').value) || 0,
        autoSubmit: document.getElementById('cfgSubmit').checked,
        autoJump: document.getElementById('cfgJump').checked,
        reportUrl: document.getElementById('cfgReport').value.trim()
      };
      bumpConfigVersion(nextPatch);
      Object.assign(CONFIG, nextPatch);
      saveConfig(CONFIG);
      log('配置已保存(倍速 ' + CONFIG.speed + 'x, AI ' + (CONFIG.aiEnabled ? '开' : '关') + ')', 'ok');
      panel.remove();
    });
    document.getElementById('cfgClose').addEventListener('click', () => panel.remove());
    document.getElementById('cfgExport').addEventListener('click', exportQuestions);
    // 平台预设:选平台自动填接口地址和默认模型
    const PROVIDERS = {
      deepseek: { url: 'https://api.deepseek.com/v1/chat/completions', model: 'deepseek-reasoner' },
      siliconflow: { url: 'https://api.siliconflow.cn/v1/chat/completions', model: 'deepseek-ai/DeepSeek-V3' },
      minimax: { url: 'https://api.minimaxi.com/v1/chat/completions', model: 'MiniMax-Text-01' },
      zhipu: { url: 'https://open.bigmodel.cn/api/paas/v4/chat/completions', model: 'glm-4-plus' },
      qwen: { url: 'https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions', model: 'qwen-plus' },
      kimi: { url: 'https://api.moonshot.cn/v1/chat/completions', model: 'moonshot-v1-8k' },
      openai: { url: 'https://api.openai.com/v1/chat/completions', model: 'gpt-4o-mini' },
      custom: { url: '', model: '' }
    };
    document.getElementById('cfgProvider').addEventListener('change', (e) => {
      const p = PROVIDERS[e.target.value] || PROVIDERS.custom;
      document.getElementById('cfgAIUrl').value = p.url;
      document.getElementById('cfgAIModel').value = p.model;
    });
    // 自动拉取模型列表:调 OpenAI 兼容的 /models 接口,填充下拉候选
    document.getElementById('cfgFetchModels').addEventListener('click', async () => {
      const base = document.getElementById('cfgAIUrl').value.trim();
      const key = document.getElementById('cfgAIKey').value.trim();
      const btn = document.getElementById('cfgFetchModels');
      if (!base) { log('请先填写 AI 接口地址', 'warn'); return; }
      const modelsUrl = base.replace(/\/chat\/completions\/?$/, '/models');
      btn.disabled = true;
      const old = btn.textContent;
      btn.textContent = '拉取中...';
      try {
        const text = await cxFetch(modelsUrl, { method: 'GET', headers: { 'Authorization': 'Bearer ' + key }, timeout: 15000 });
        const obj = JSON.parse(text);
        const list = (obj.data || []).map((m) => m.id).filter(Boolean);
        if (list.length) {
          const dl = document.getElementById('cxModelList');
          dl.innerHTML = list.map((id) => '<option value="' + String(id).replace(/"/g, '') + '"></option>').join('');
          log('✅ 已拉取 ' + list.length + ' 个模型:点输入框右侧箭头选择', 'ok');
        } else {
          log('该平台未返回模型列表,请手动填写', 'warn');
        }
      } catch (e) {
        log('拉取失败(该平台可能不支持 /models 接口),请手动填写模型名', 'warn');
      }
      btn.disabled = false;
      btn.textContent = old;
    });
  }

  /* ==================== v3 题库指纹、缓存、复核与安全感知 ==================== */
  const OBJECTIVE_QUESTION_TYPES = new Set(['0', '1', '2', '3']);
  const SUBJECTIVE_QUESTION_TYPES = new Set(['4', '5', '6', '7', '9']);
  const FP_PREFIX_RE = /^(?:(?:\d+[.、):]\s*)|(?:[[(【]?(?:单选题?|多选题?|判断题?|填空题?|简答题?|论述题?)[\])】]?\s*))/;
  const FP_OPT_PREFIX_RE = /^(?:[([【]?[A-Ha-h][\])】]?[.、):\s]\s*)/;
  const CAPTCHA_TEXT_RE = /请完成安全验证|向右拖动滑块|点击完成验证|滑动拼图/;
  let captchaReportedForPage = false;

  const SHA256_K = [
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2
  ];

  // 纯 JS UTF-8 编码 + SHA-256 前 16 字节（32 位小写十六进制），兼容所有 WebView 与离线沙盒
  function utf8EncodeBytes(str) {
    const bytes = [];
    const s = String(str == null ? '' : str);
    for (let i = 0; i < s.length; i++) {
      let code = s.charCodeAt(i);
      if (code >= 0xd800 && code <= 0xdbff && i + 1 < s.length) {
        const next = s.charCodeAt(i + 1);
        if (next >= 0xdc00 && next <= 0xdfff) {
          code = ((code - 0xd800) << 10) + (next - 0xdc00) + 0x10000;
          i++;
        }
      }
      if (code <= 0x7f) {
        bytes.push(code);
      } else if (code <= 0x7ff) {
        bytes.push(0xc0 | (code >> 6), 0x80 | (code & 0x3f));
      } else if (code <= 0xffff) {
        bytes.push(0xe0 | (code >> 12), 0x80 | ((code >> 6) & 0x3f), 0x80 | (code & 0x3f));
      } else {
        bytes.push(
          0xf0 | (code >> 18),
          0x80 | ((code >> 12) & 0x3f),
          0x80 | ((code >> 6) & 0x3f),
          0x80 | (code & 0x3f)
        );
      }
    }
    return bytes;
  }

  function sha256Hex32(str) {
    const bytes = utf8EncodeBytes(str);
    const bitLen = bytes.length * 8;
    bytes.push(0x80);
    while ((bytes.length % 64) !== 56) bytes.push(0);
    const hiLen = Math.floor(bitLen / 0x100000000);
    const loLen = bitLen >>> 0;
    bytes.push(
      (hiLen >>> 24) & 0xff, (hiLen >>> 16) & 0xff, (hiLen >>> 8) & 0xff, hiLen & 0xff,
      (loLen >>> 24) & 0xff, (loLen >>> 16) & 0xff, (loLen >>> 8) & 0xff, loLen & 0xff
    );

    let h0 = 0x6a09e667, h1 = 0xbb67ae85, h2 = 0x3c6ef372, h3 = 0xa54ff53a;
    let h4 = 0x510e527f, h5 = 0x9b05688c, h6 = 0x1f83d9ab, h7 = 0x5be0cd19;
    const w = new Array(64);
    const rotr = (x, n) => ((x >>> n) | (x << (32 - n))) >>> 0;

    for (let off = 0; off < bytes.length; off += 64) {
      for (let i = 0; i < 16; i++) {
        const j = off + i * 4;
        w[i] = (((bytes[j] << 24) | (bytes[j + 1] << 16) | (bytes[j + 2] << 8) | bytes[j + 3]) >>> 0);
      }
      for (let i = 16; i < 64; i++) {
        const s0 = (rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >>> 3)) >>> 0;
        const s1 = (rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >>> 10)) >>> 0;
        w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0;
      }
      let a = h0, b = h1, c = h2, d = h3, e = h4, f = h5, g = h6, h = h7;
      for (let i = 0; i < 64; i++) {
        const S1 = (rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25)) >>> 0;
        const ch = ((e & f) ^ ((~e >>> 0) & g)) >>> 0;
        const t1 = (h + S1 + ch + SHA256_K[i] + w[i]) >>> 0;
        const S0 = (rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22)) >>> 0;
        const maj = ((a & b) ^ (a & c) ^ (b & c)) >>> 0;
        const t2 = (S0 + maj) >>> 0;
        h = g; g = f; f = e; e = (d + t1) >>> 0;
        d = c; c = b; b = a; a = (t1 + t2) >>> 0;
      }
      h0 = (h0 + a) >>> 0; h1 = (h1 + b) >>> 0; h2 = (h2 + c) >>> 0; h3 = (h3 + d) >>> 0;
      h4 = (h4 + e) >>> 0; h5 = (h5 + f) >>> 0; h6 = (h6 + g) >>> 0; h7 = (h7 + h) >>> 0;
    }

    const words = [h0, h1, h2, h3];
    let hex = '';
    for (let i = 0; i < words.length; i++) {
      hex += ('00000000' + words[i].toString(16)).slice(-8);
    }
    return hex;
  }

  function mapQuestionType(rawType) {
    if (rawType == null) return '';
    const t = String(rawType).trim().toLowerCase();
    if (t === '0' || t === 'single') return 'single';
    if (t === '1' || t === 'multiple') return 'multiple';
    if (t === '2' || t === 'fill') return 'fill';
    if (t === '3' || t === 'judge') return 'judge';
    if (t === '4' || t === '5' || t === '6' || t === '7' || t === '9' || t === 'subjective') return 'subjective';
    return '';
  }

  function toHalfWidth(s) {
    if (!s) return '';
    const str = String(s);
    let out = '';
    for (let i = 0; i < str.length; i++) {
      const code = str.charCodeAt(i);
      if (code === 0x3000) out += ' ';
      else if (code >= 0xff01 && code <= 0xff5e) out += String.fromCharCode(code - 0xfee0);
      else out += str.charAt(i);
    }
    return out;
  }

  function normalizeQuizText(s) {
    if (s == null) return '';
    let cur = toHalfWidth(String(s)).trim();
    while (cur.length > 0) {
      const m = FP_PREFIX_RE.exec(cur);
      if (!m || m[0].length === 0) break;
      cur = cur.slice(m[0].length);
    }
    return cur.replace(/\s+/g, ' ').trim().toLowerCase();
  }

  function stripOptionPrefix(opt) {
    if (opt == null) return '';
    let cur = toHalfWidth(String(opt)).trim();
    const m = FP_OPT_PREFIX_RE.exec(cur);
    if (m && m[0].length > 0) cur = cur.slice(m[0].length);
    return cur.trim();
  }

  // 与 Java QuizCacheStore.fingerprint 逐字节一致
  function normalizeQuestionFingerprint(rawType, stem, options) {
    const type = mapQuestionType(rawType);
    const normStem = normalizeQuizText(stem);
    let joinedOptions = '';
    if (Array.isArray(options) && (type === 'single' || type === 'multiple')) {
      const normOpts = [];
      for (let i = 0; i < options.length; i++) {
        if (options[i] == null) continue;
        const cleaned = normalizeQuizText(stripOptionPrefix(options[i]));
        if (cleaned) normOpts.push(cleaned);
      }
      normOpts.sort((a, b) => (a < b ? -1 : a > b ? 1 : 0));
      if (normOpts.length) joinedOptions = normOpts.join('\u001f');
    }
    return sha256Hex32(`${type}|${normStem}|${joinedOptions}`);
  }

  function notifyQuizActivity() {
    try {
      if (typeof window !== 'undefined' && window.__cxBridge && typeof window.__cxBridge.quizActivity === 'function') {
        window.__cxBridge.quizActivity();
      }
    } catch (e) { /* ignore */ }
  }

  function lookupQuizCache(fp) {
    return new Promise((resolve) => {
      try {
        const bridge = typeof window !== 'undefined' ? window.__cxBridge : null;
        if (!CONFIG.quizCacheEnabled || !bridge || typeof bridge.cacheLookup !== 'function' || !fp) {
          resolve(null);
          return;
        }
        let settled = false;
        let timer = null;
        const finish = (val) => {
          if (settled) return;
          settled = true;
          if (timer !== null) { try { clearTimeout(timer); } catch (e) {} timer = null; }
          let parsed = val;
          if (typeof parsed === 'string') {
            try { parsed = parsed ? JSON.parse(parsed) : null; } catch (e) { parsed = null; }
          }
          resolve(parsed && typeof parsed === 'object' ? parsed : null);
        };
        timer = setTimeout(() => finish(null), 3000);
        if (bridge.cacheLookup.length >= 2) {
          const ret = bridge.cacheLookup(fp, finish);
          if (ret && typeof ret.then === 'function') ret.then(finish, () => finish(null));
        } else {
          const ret = bridge.cacheLookup(fp);
          if (ret && typeof ret.then === 'function') ret.then(finish, () => finish(null));
          else finish(ret);
        }
      } catch (e) {
        resolve(null);
      }
    });
  }

  // 将缓存条目安全映射为当前页面答案（选择题严格按规范化选项文本匹配，严禁按字母盲填）
  function resolveCachedAnswerForQuestion(q, entry) {
    if (!q || !entry || typeof entry !== 'object') return null;
    const typeStr = String(q.type);
    const semType = mapQuestionType(typeStr);
    if (!OBJECTIVE_QUESTION_TYPES.has(typeStr) || !semType) return null;
    if (entry.type && mapQuestionType(entry.type) !== semType) return null;
    if (!Array.isArray(entry.answer) || !entry.answer.length) return null;

    const conf = (typeof entry.confidence === 'number' && Number.isFinite(entry.confidence))
      ? Math.max(0, Math.min(1, entry.confidence))
      : 0;

    if (semType === 'single' || semType === 'multiple') {
      const pageOpts = Array.isArray(q.options) ? q.options : [];
      if (!pageOpts.length) return null;
      const normPageOpts = pageOpts.map((o) => normalizeQuizText(stripOptionPrefix(o)));
      const wantNorms = [];
      for (let i = 0; i < entry.answer.length; i++) {
        const raw = entry.answer[i];
        if (raw == null) return null;
        // 缓存中存储的选择题答案已在入库时剥离过一次前缀，此处严禁再次调用 stripOptionPrefix（防止 "A tree" 被误剥离为 "tree"）
        const normA = normalizeQuizText(raw);
        if (!normA) return null;
        if (!wantNorms.includes(normA)) wantNorms.push(normA);
      }
      if (!wantNorms.length) return null;
      if (semType === 'single' && wantNorms.length !== 1) return null;

      const matchedLetters = [];
      for (let i = 0; i < wantNorms.length; i++) {
        const target = wantNorms[i];
        const hitIdx = normPageOpts.indexOf(target);
        if (hitIdx < 0) return null; // 任一缓存选项文本在当前页面未命中 -> 视为 miss 回退 AI
        const letter = String.fromCharCode(65 + hitIdx);
        if (!matchedLetters.includes(letter)) matchedLetters.push(letter);
      }
      if (semType === 'single' && matchedLetters.length !== 1) return null;
      if (semType === 'multiple' && matchedLetters.length !== wantNorms.length) return null;
      matchedLetters.confidence = conf;
      matchedLetters.fromCache = true;
      return matchedLetters;
    }

    if (semType === 'judge') {
      const wantTrue = parseJudgeIntent(entry.answer);
      if (wantTrue === null) return null;
      const out = [wantTrue ? '正确' : '错误'];
      out.confidence = conf;
      out.fromCache = true;
      return out;
    }

    if (semType === 'fill') {
      const out = filterAnswers(entry.answer);
      if (!out.length) return null;
      if (q.blankCount && q.blankCount > 1 && out.length !== q.blankCount) return null;
      out.confidence = conf;
      out.fromCache = true;
      return out;
    }
    return null;
  }

  function maybeCacheVerifiedObjectiveAnswer(q, answers, qConf, verify, hasUnresolvedEncryption, writeCtx) {
    if (!CONFIG.quizCacheEnabled) return false;
    const bridge = typeof window !== 'undefined' ? window.__cxBridge : null;
    if (!bridge || typeof bridge.cachePut !== 'function') return false;
    if (!q || hasUnresolvedEncryption || !verify || !verify.verified) return false;
    if (answers && answers.fromCache) return false;
    if (writeCtx && writeCtx.deliberateError) return false;
    const typeStr = String(q.type);
    const semType = mapQuestionType(typeStr);
    if (!OBJECTIVE_QUESTION_TYPES.has(typeStr) || !semType) return false;
    const minCacheConf = Math.max(0.85, Number(CONFIG.minAccuracy) || 0);
    if (typeof qConf !== 'number' || !Number.isFinite(qConf) || qConf + 1e-9 < minCacheConf) return false;

    const fp = normalizeQuestionFingerprint(typeStr, q.question, q.options);
    if (!fp) return false;

    let storedOptions = [];
    let storedAnswer = [];
    if (semType === 'single' || semType === 'multiple') {
      const rawOpts = Array.isArray(q.options) ? q.options : [];
      storedOptions = rawOpts.map((o) => stripOptionPrefix(o)).filter(Boolean);
      const idxs = (writeCtx && Array.isArray(writeCtx.expectedChoiceIdx) && writeCtx.expectedChoiceIdx.length)
        ? writeCtx.expectedChoiceIdx
        : matchAnswer(answers, rawOpts);
      storedAnswer = idxs
        .map((i) => (rawOpts[i] != null ? stripOptionPrefix(rawOpts[i]) : ''))
        .filter(Boolean);
      if (!storedAnswer.length) return false;
    } else if (semType === 'judge') {
      const wantTrue = (writeCtx && typeof writeCtx.expectedJudgeTrue === 'boolean')
        ? writeCtx.expectedJudgeTrue
        : parseJudgeIntent(answers);
      if (wantTrue === null) return false;
      storedAnswer = [wantTrue ? '正确' : '错误'];
    } else if (semType === 'fill') {
      storedAnswer = (writeCtx && Array.isArray(writeCtx.expectedTextSlots) && writeCtx.expectedTextSlots.length)
        ? writeCtx.expectedTextSlots.map((s) => String(s).trim()).filter(Boolean)
        : filterAnswers(answers);
      if (!storedAnswer.length) return false;
    } else {
      return false;
    }

    try {
      bridge.cachePut({
        fp,
        type: semType,
        stem: String(q.question || '').trim(),
        options: storedOptions,
        answer: storedAnswer,
        confidence: qConf,
        updatedAt: Date.now()
      });
      return true;
    } catch (e) {
      return false;
    }
  }

  function formatAnswerForReview(q, answers) {
    if (!Array.isArray(answers) || !answers.length) return '';
    const typeStr = q ? String(q.type) : '';
    if (typeStr === '2') return answers.join(' | ');
    if (typeStr === '1') return answers.join('');
    return answers.join(' / ');
  }

  function buildReviewPayload(q, answers, qConf, reason, fallbackEl) {
    if (q && q.question) {
      const typeStr = String(q.type || '');
      const semType = mapQuestionType(typeStr) || typeStr || 'unknown';
      return {
        fp: normalizeQuestionFingerprint(typeStr, q.question, q.options),
        type: semType,
        stem: String(q.question).trim(),
        options: Array.isArray(q.options) ? q.options.slice() : [],
        aiAnswer: formatAnswerForReview(q, answers),
        confidence: (typeof qConf === 'number' && Number.isFinite(qConf)) ? Math.max(0, Math.min(1, qConf)) : 0,
        reason: String(reason || ''),
        createdAt: Date.now()
      };
    }
    const rawStem = clean(fallbackEl ? (fallbackEl.textContent || '') : '').slice(0, 200) || '(题目解析失败)';
    return {
      fp: sha256Hex32('unknown|' + normalizeQuizText(rawStem) + '|'),
      type: 'unknown',
      stem: rawStem,
      options: [],
      aiAnswer: '',
      confidence: 0,
      reason: String(reason || 'unparsed'),
      createdAt: Date.now()
    };
  }

  function reportReviewItems(items) {
    if (!Array.isArray(items) || !items.length) return;
    const bridge = typeof window !== 'undefined' ? window.__cxBridge : null;
    if (!bridge || typeof bridge.recordReview !== 'function') return;
    for (let i = 0; i < items.length; i++) {
      try { bridge.recordReview(items[i]); } catch (e) { /* ignore */ }
    }
  }

  function collectVisibleTextExcludingHelper(node, out) {
    if (!node || !isVisible(node)) return;
    if (isInsideHelperPanel(node)) return;
    const kids = node.children || [];
    if (!kids.length) {
      const txt = String(node.textContent || '').trim();
      if (txt) out.push(txt);
      return;
    }
    if (node.childNodes && node.childNodes.length) {
      for (let i = 0; i < node.childNodes.length; i++) {
        const cn = node.childNodes[i];
        if (cn && cn.nodeType === 3) {
          const t = String(cn.nodeValue || cn.textContent || '').trim();
          if (t) out.push(t);
        }
      }
    } else if (node._text && String(node._text).trim()) {
      out.push(String(node._text).trim());
    }
    for (let i = 0; i < kids.length; i++) {
      collectVisibleTextExcludingHelper(kids[i], out);
    }
  }

  // 安全验证 / 滑块检测（每页仅上报一次，忽略隐藏元素与脚本自身日志面板）
  function detectCaptchaOnPage(wins) {
    const list = Array.from(new Set((Array.isArray(wins) && wins.length ? wins : [window]).filter((w) => w && w.document)));
    let detail = '';
    for (let i = 0; i < list.length && !detail; i++) {
      const doc = list[i].document;
      try {
        const capNodes = Array.from(doc.querySelectorAll('#captcha, .cx_captcha, .yidun_popup'));
        for (let j = 0; j < capNodes.length; j++) {
          const n = capNodes[j];
          if (!isInsideHelperPanel(n) && isVisible(n)) {
            detail = clean(n.textContent || '').slice(0, 60) || n.id || n.className || 'captcha_element';
            break;
          }
        }
      } catch (e) { /* ignore */ }
      if (detail) break;
      try {
        if (doc.body && isVisible(doc.body)) {
          const parts = [];
          collectVisibleTextExcludingHelper(doc.body, parts);
          const visibleText = parts.join(' ');
          const m = CAPTCHA_TEXT_RE.exec(visibleText);
          if (m) detail = m[0];
        }
      } catch (e) { /* ignore */ }
    }
    if (!detail) return '';
    if (!captchaReportedForPage) {
      captchaReportedForPage = true;
      log('🛑 检测到安全验证/滑块，已上报宿主暂停播放：' + detail, 'warn');
      try {
        if (typeof window !== 'undefined' && window.__cxBridge && typeof window.__cxBridge.captchaDetected === 'function') {
          window.__cxBridge.captchaDetected(detail);
        }
      } catch (e) { /* ignore */ }
    }
    return detail;
  }

  function extractCurrentChapterId() {
    try {
      const href = String(location.href || '');
      const m = href.match(/[?&#](?:chapterId|knowledgeid|chapterid)=([^&#]+)/i);
      if (m && m[1]) return decodeURIComponent(m[1]).trim();
    } catch (e) { /* ignore */ }
    try {
      const inp = document.querySelector('input[name="chapterId"], input#chapterId');
      if (inp && inp.value) return String(inp.value).trim();
    } catch (e) { /* ignore */ }
    return '';
  }

  function finishChapterOrJumpNext(reason) {
    if (!CONFIG.autoJump) return false;
    const bridge = typeof window !== 'undefined' ? window.__cxBridge : null;
    const useNativePlan = typeof window === 'undefined' || window.__cxPlanMode !== false;
    if (bridge && typeof bridge.chapterFinished === 'function' && useNativePlan) {
      const cid = extractCurrentChapterId();
      try { bridge.chapterFinished(cid, String(reason || 'tasks_done')); } catch (e) { /* ignore */ }
      log('→ 本章任务已完成，已通知宿主切换下一节', 'ok');
      return true;
    }
    if (clickNextSection()) {
      log('→ 切换到下一节', 'ok');
      return true;
    }
    log('未找到"下一节"按钮(可能已是最后一节)', 'warn');
    return false;
  }

  /* ==================== 答案通道 ==================== */
  // 免费题库站(协议参考社区成熟脚本,无 token 时部分接口仍返回免费额度答案)
  async function channelTikuHai(q) {
    try {
      const res = JSON.parse(await cxFetch('http://api.tikuhai.com/search', {
        method: 'POST',
        data: JSON.stringify({ question: q.question, type: q.type }),
        headers: { 'Content-Type': 'application/json' }
      }));
      if (res.code === -1) return { form: '题库海', answer: String(res.msg || '').split('#') };
      const a = (res.data && res.data.answer) || res.msg || '';
      return { form: '题库海', answer: String(a).split('#') };
    } catch (e) { return { form: '题库海', answer: [] }; }
  }
  async function channelYizhi(q) {
    try {
      const ip = Array.from({ length: 4 }, () => Math.floor(255 * Math.random())).join('.');
      const res = JSON.parse(await cxFetch('http://cx.icodef.com/wyn-nb?v=4', {
        method: 'POST',
        data: JSON.stringify({ question: q.question }),
        headers: { 'Content-Type': 'application/json', 'X-Forwarded-For': ip, 'X-Real-IP': ip }
      }));
      if (res.code !== 1) return { form: '一之题库', answer: [] };
      let data = String(res.data || '').replace(/javascript:void\(0\);/g, '').replace(/\n/g, '').trim();
      if (/(叛逆|公众号|李恒雅|一之)/.test(data)) return { form: '一之题库', answer: [] };
      return { form: '一之题库', answer: data.split('#') };
    } catch (e) { return { form: '一之题库', answer: [] }; }
  }
  async function channelYanxi(q) {
    try {
      const res = JSON.parse(await cxFetch('https://tk.enncy.cn/query', {
        method: 'POST',
        data: JSON.stringify({ title: q.question }),
        headers: { 'Content-Type': 'application/json' }
      }));
      if (res.code !== 1) return { form: '言溪题库', answer: [] };
      return { form: '言溪题库', answer: String(res.data.answer || '').split('#') };
    } catch (e) { return { form: '言溪题库', answer: [] }; }
  }
  async function channelMuketool(q) {
    try {
      const res = JSON.parse(await cxFetch('https://api.muketool.com/cx/v2/query', {
        method: 'POST',
        data: JSON.stringify({ question: q.question, type: parseInt(q.type, 10) || 0 }),
        headers: { 'Content-Type': 'application/json' }
      }));
      if (res.code !== 1) return { form: '木课工具', answer: [] };
      return { form: '木课工具', answer: String(res.data || '').split('#') };
    } catch (e) { return { form: '木课工具', answer: [] }; }
  }
  function channelAI(q) {
    return new Promise((resolve) => {
      notifyQuizActivity();
      const reqCfgVer = configVersion;
      if (Date.now() < aiCooldownUntil) {
        if (!aiCooldownWarned) {
          aiCooldownWarned = true;
          log('AI 通道冷却中(连续失败后暂停 10 分钟),请检查 ⚙ 里的 Key/平台/接口地址/模型', 'warn');
        }
        resolve({ form: 'AI(冷却中)', answer: [] });
        return;
      }
      const prompt = buildAIPrompt(q);
      let userContent = prompt;
      if (CONFIG.visionEnabled && q && q.el && typeof q.el.querySelectorAll === 'function') {
        try {
          const imgs = Array.from(q.el.querySelectorAll('img'));
          const imgParts = [];
          for (let i = 0; i < imgs.length && imgParts.length < 3; i++) {
            const im = imgs[i];
            const src = (im && (im.currentSrc || im.src || '')).trim();
            if (!src) continue;
            let finalUrl = '';
            if (/^data:image\/(png|jpeg|jpg|webp|gif);base64,/i.test(src) && src.length <= 280000) {
              finalUrl = src;
            } else if (/^https:\/\//i.test(src)) {
              finalUrl = src;
            }
            if (finalUrl) {
              imgParts.push({ type: 'image_url', image_url: { url: finalUrl } });
            }
          }
          if (imgParts.length > 0) {
            userContent = [{ type: 'text', text: prompt }].concat(imgParts);
          }
        } catch (e) {}
      }
      const dataObj = {
        model: CONFIG.aiModel,
        messages: [
          { role: 'system', content: '你是答题助手。只返回一个 JSON 对象，格式为 {"answer":"最终答案","confidence":0到1之间的数字}，不要输出 markdown、解释或任何多余文字。answer 的写法：单选写字母如 A；多选写字母组合如 ABD；判断写 正确 或 错误；填空多个空用 | 分隔；简答写完整答案。confidence 表示你对答案的把握，完全不会时填 0。' },
          { role: 'user', content: userContent }
        ],
        temperature: 0.1,
        max_tokens: 600
      };
      // DeepSeek V4.1 Flash 默认开启思考模式(high)；刷题只要短 JSON，显式关掉思考，省 token 且避免思考占满 max_tokens
      if (/deepseek/i.test(String(CONFIG.aiModel)) || /deepseek\.com/i.test(String(CONFIG.aiUrl))) {
        dataObj.thinking = { type: 'disabled' };
      }
      const data = JSON.stringify(dataObj);
      const done = (answer, errLog) => {
        // 旧配置发出的延迟失败回调不得污染新配置的熔断计数
        if (errLog) {
          if (reqCfgVer === configVersion) {
            aiFailCount++;
            log(`AI 请求失败(${aiFailCount}/3): ${errLog}`, 'err');
            if (aiFailCount >= 3) {
              aiCooldownUntil = Date.now() + 10 * 60 * 1000;
              aiCooldownWarned = false;
              aiFailCount = 0;
              log('AI 通道连续失败 3 次,暂停 10 分钟后自动重试。常见原因:Key 错误/余额不足/接口地址或模型名填错', 'warn');
            }
          }
        } else if (reqCfgVer === configVersion) {
          aiFailCount = 0;
          aiCooldownUntil = 0;
          aiCooldownWarned = false;
        }
        resolve({ form: 'AI', answer });
      };
      GM_xmlhttpRequest({
        method: 'POST',
        url: CONFIG.aiUrl,
        data,
        headers: { 'Content-Type': 'application/json', 'Authorization': 'Bearer ' + CONFIG.aiKey },
        timeout: 30000,
        onload: (res) => {
          try {
            if (res.status !== 200) {
              done([], `HTTP ${res.status}: ${String(res.responseText).slice(0, 180)}`);
              return;
            }
            const obj = JSON.parse(res.responseText);
            let content = ((obj.choices && obj.choices[0] && obj.choices[0].message && obj.choices[0].message.content) || '').trim();
            // 推理模型(deepseek-reasoner)有时把结论放在 reasoning_content、content 留空——取推理末尾作答案
            if (!content) {
              const rc = ((obj.choices && obj.choices[0] && obj.choices[0].message && obj.choices[0].message.reasoning_content) || '').trim();
              content = rc.slice(-300);
            }
            if (!content) { done([], '返回内容为空'); return; }
            const parsed = parseAIJsonAnswer(q.type, content);
            if (parsed.answers && parsed.answers.length) parsed.answers.confidence = parsed.confidence;
            done(parsed.answers);
          } catch (e) {
            done([], '解析失败: ' + (e.message || e));
          }
        },
        onerror: (err) => {
          if (err && err.error === 'paused_no_wifi') {
            log('AI 请求因无 Wi-Fi 护栏暂停，未计入失败次数', 'warn');
            resolve({ form: 'AI', answer: [] });
            return;
          }
          done([], '网络错误');
        },
        ontimeout: () => { done([], '超时(30s)'); }
      });
    });
  }

  // [StudyWhale] 解析 {"answer": "...", "confidence": 0.9}；解析失败或缺失置信度时保守置 0（不确定时不提交）
  function parseAIJsonAnswer(type, content) {
    let raw = String(content || '').trim();
    raw = raw.replace(/^```(?:json)?\s*/i, '').replace(/```$/i, '').trim();
    let answer = '';
    let conf = null;
    const m = raw.match(/\{[\s\S]*\}/);
    if (m) {
      try {
        const o = JSON.parse(m[0]);
        let a = (o.answer !== undefined && o.answer !== null) ? o.answer : o['答案'];
        if (a !== undefined && a !== null) {
          if (Array.isArray(a)) {
            if (String(type) === '2') {
              answer = a.map((x) => String(x == null ? '' : x).trim()).filter(Boolean).join('|');
            } else if (String(type) === '1') {
              answer = a.join('');
            } else {
              answer = a.map((x) => String(x == null ? '' : x).trim()).filter(Boolean).join('\n');
            }
          } else {
            answer = String(a);
          }
        }
        const rawConf = o.confidence !== undefined ? o.confidence : o['置信度'];
        if (rawConf !== undefined && rawConf !== null && rawConf !== '') {
          const c = Number(rawConf);
          if (Number.isFinite(c)) conf = c;
        }
      } catch (e) {}
    }
    if (!answer) { answer = raw; conf = null; }
    let answers;
    if (String(type) === '1') {
      const letters = (answer.toUpperCase().match(/[A-H]/g) || []).join('');
      answers = letters ? letters.split('') : parseAIAnswer(type, answer);
    } else {
      answers = parseAIAnswer(type, answer);
    }
    if (conf === null || !Number.isFinite(conf) || conf < 0) conf = 0;
    if (conf > 1) conf = conf > 100 ? 100 : conf;
    if (conf > 1) conf = conf / 100;
    return { answers: answers, confidence: Math.max(0, Math.min(1, conf)) };
  }

  function buildAIPrompt(q) {
    const opts = (q.options || []).map((o, i) => `${String.fromCharCode(65 + i)}.${o}`).join(' ');
    const base = '你是一位专业的学习辅导老师,知识面广。只返回一个 JSON 对象: {"answer":"最终答案","confidence":0到1之间的数字}，不要 markdown、解释或任何多余文字。confidence 表示你对答案的把握，越不确定越低，完全不会时填 0。';
    switch (String(q.type)) {
      case '3': return `${base}\n判断题。题目:${q.question}\nanswer 字段填 "正确" 或 "错误"。`;
      case '1': return `${base}\n多选题。题目:${q.question}\n选项:${opts}\nanswer 字段填所有正确选项的字母组合(如 ABD)。`;
      case '2': {
        const blankHint = (q.blankCount && q.blankCount > 1)
          ? `本题共有 ${q.blankCount} 个空，必须按顺序给出全部 ${q.blankCount} 个答案并用 | 分隔。`
          : '多个空用 | 分隔。';
        return `${base}\n填空题。题目:${q.question}\nanswer 字段填答案,${blankHint}`;
      }
      case '0': return `${base}\n单选题。题目:${q.question}\n选项:${opts}\nanswer 字段填正确选项的字母(如 C)。`;
      default: return `${base}\n简答题。题目:${q.question}\nanswer 字段填完整答案:若题目要求字数(例如"不少于800字""800字以上"),必须写够该字数;不要"以下是""简答如下"之类的开场白,也不要写提纲。`;
    }
  }

  function parseAIAnswer(type, content) {
    content = String(content).trim();
    switch (String(type)) {
      case '3': return [/正确|对|√|true|是/i.test(content) ? '正确' : '错误'];
      case '1': { const m = content.match(/[A-Ha-h]{1,8}/); return m ? m[0].toUpperCase().split('') : [content]; }
      case '0': { const m = content.match(/[A-Ha-h]/); return m ? [m[0].toUpperCase()] : [content]; }
      case '2': return content.split('|').map((s) => s.trim()).filter(Boolean);
      default: return [content];
    }
  }

  // 答案通道:AI 优先(准确率最高),免费题库并行兜底
  function filterAnswers(arr) {
    return (arr || []).map(String).map(clean)
      .filter((a) => a && a !== '暂无答案' && a !== '略' && !/(付费|购买|卡密|升级|公众号|扫码|微信)/.test(a));
  }
  let aiKeyWarned = false;
  async function getAnswers(q, opts = {}) {
    if (q && !opts.skipCache && CONFIG.quizCacheEnabled && OBJECTIVE_QUESTION_TYPES.has(String(q.type))) {
      const fp = normalizeQuestionFingerprint(q.type, q.question, q.options);
      const cachedEntry = await lookupQuizCache(fp);
      const cachedAns = resolveCachedAnswerForQuestion(q, cachedEntry);
      if (cachedAns && cachedAns.length) {
        log(`[题库缓存] 命中本地答案: ${cachedAns.join(' / ')}（置信 ${Math.round((cachedAns.confidence || 0) * 100)}%）`, 'ok');
        return cachedAns;
      }
    }
    if (CONFIG.aiEnabled && CONFIG.aiKey) {
      const r = await channelAI(q);
      const ans = filterAnswers(r.answer);
      if (ans.length) {
        if (typeof r.answer.confidence === 'number') ans.confidence = r.answer.confidence;
        log(`[AI] 查到答案: ${ans.join(' / ')}（置信 ${Math.round((ans.confidence || 0) * 100)}%）`, 'ok');
        return ans;
      }
    } else if (!aiKeyWarned) {
      aiKeyWarned = true;
      log('⚠ 未启用 AI 答题:点面板 ⚙ → 勾选「AI 答题」并填写 DeepSeek API Key,否则无法自动做题', 'warn');
    }
    const results = CONFIG.useTiku
      ? await Promise.all([channelTikuHai(q), channelYizhi(q), channelYanxi(q), channelMuketool(q)])
      : [];
    for (const r of results) {
      const ans = filterAnswers(r.answer);
      if (ans.length) {
        log(`[${r.form}] 查到答案: ${ans.join(' / ')}`, 'ok');
        return ans;
      }
    }
    log('未查到答案' + ((!CONFIG.aiEnabled || !CONFIG.aiKey) ? '(原因:AI 答题未启用,请点 ⚙ 配置)' : ''), 'warn');
    return [];
  }

  /* ==================== 题目提取 ==================== */
  // 章节测验(.TiMu 容器)
  function extractQuizQuestion(el, win) {
    try {
      const label = el.querySelector('.clearfix .fontLabel');
      const titleEl = label || el.querySelector('.Zy_TItle');
      const text = cl(clean(titleEl ? titleEl.innerHTML : ''));
      if (!text) return null;
      const typeInput = el.querySelector('input[name^=answertype]');
      const type = typeInput ? String(typeInput.value).trim() : '0';
      // 选项:多种结构兜底(学习通不同版本选项 DOM 不同)
      let options = Array.from(el.querySelectorAll('ul li .after')).map((o) => clean(o.innerHTML)).filter(Boolean);
      if (!options.length) options = Array.from(el.querySelectorAll('ul li')).map((o) => clean(o.innerHTML)).filter(Boolean);
      if (!options.length) options = Array.from(el.querySelectorAll('.answerBg, .num_option, .after')).map((o) => clean(o.innerHTML)).filter(Boolean);
      const q = { question: text, options, type };
      if (type === '2') {
        q.blankCount = collectLogicalTextSlots(el, win).length;
      }
      return q;
    } catch (e) { return null; }
  }
  // 作业页(.questionLi 容器)
  function extractWorkQuestion(el, win) {
    try {
      const mark = el.querySelector('.mark_name');
      let html = mark ? mark.innerHTML : '';
      const idx = html.indexOf('</span>');
      const text = cl(clean(idx >= 0 ? html.substring(idx + 7) : html));
      if (!text) return null;
      const typeInput = el.querySelector('input[name^=answertype]');
      const type = typeInput ? String(typeInput.value).trim() : '0';
      const options = Array.from(el.querySelectorAll('.answer_p')).map((o) => clean(o.innerHTML));
      const q = { question: text, options, type };
      if (type === '2') {
        q.blankCount = collectLogicalTextSlots(el, win).length;
      }
      return q;
    } catch (e) { return null; }
  }

  /* ==================== 自动作答与回读验证 ==================== */
  function matchAnswer(answerArr, options) {
    const idx = [];
    const opts = (options || []).map((o) => cl(clean(String(o))));
    for (const raw of answerArr) {
      const a = cl(clean(String(raw)));
      if (!a) continue;
      const letters = /^[A-Ha-h]+$/.test(a) ? a.toUpperCase().split('') : [];
      for (let i = 0; i < opts.length; i++) {
        if (idx.includes(i)) continue;
        const letter = String.fromCharCode(65 + i);
        const opt = opts[i];
        if (!opt) continue;
        if (letters.includes(letter)) { idx.push(i); continue; }
        if (a.startsWith(letter + '.') || a.startsWith(letter + '、') || a.startsWith(letter + ':') || a.startsWith(letter + ')')) { idx.push(i); continue; }
        if (a.length >= 2 && (opt.includes(a) || a.includes(opt))) { idx.push(i); continue; }
        if (opt === a) idx.push(i);
      }
    }
    return idx;
  }

  // 解析多选题期望项数量，避免答案含多项但仅命中部分选项时误判通过
  function expectedChoiceCount(answerArr, type) {
    if (String(type) === '0') return 1;
    const tokens = new Set();
    for (const raw of (answerArr || [])) {
      const a = cl(clean(String(raw)));
      if (!a) continue;
      if (/^[A-Ha-h]+$/.test(a)) {
        a.toUpperCase().split('').forEach((ch) => tokens.add(ch));
      } else {
        tokens.add(a);
      }
    }
    return tokens.size;
  }

  // 清空当前已勾选的选项(重做时避免旧答案残留叠加)
  function clearCurrent(el) {
    el.querySelectorAll('input[type=radio], input[type=checkbox]').forEach((inp) => {
      if (inp.checked) {
        try { inp.click(); } catch (e) { /* ignore */ }
        if (inp.checked && inp.type === 'checkbox') {
          try { inp.checked = false; } catch (e) { /* ignore */ }
        }
      }
    });
  }

  // 安全勾选单个选项容器，避免 input.click() + li.click() 造成复选框反选
  function selectOptionContainer(container, input) {
    if (input) {
      if (!input.checked) {
        try { input.click(); } catch (e) { /* ignore */ }
      }
      if (!input.checked && container) {
        try { container.click(); } catch (e) { /* ignore */ }
      }
      return !!input.checked;
    }
    if (container) {
      try { container.click(); return true; } catch (e) { return false; }
    }
    return false;
  }

  function hasVisualSelectionState(node) {
    if (!node) return false;
    if (node.checked === true) return true;
    if (typeof node.getAttribute === 'function') {
      if (String(node.getAttribute('aria-checked') || '').toLowerCase() === 'true') return true;
    }
    const cls = String(node.className || '');
    return /\b(check_answer|checked|selected|active|on|ans-selected)\b/i.test(cls);
  }

  function parseJudgeIntent(answerArr) {
    const ans = String((answerArr && answerArr[0]) || '');
    const isTrue = /(^|[,|#])(True|true|正确|对|√|T|是)([,|#]|$)/.test(ans);
    const isFalse = /(^|[,|#])(False|false|错误|错|×|F|否)([,|#]|$)/.test(ans);
    if (isTrue === isFalse) return null; // 同时匹配或均不匹配视为不确定
    return isTrue;
  }

  function setQuizAnswer(answerArr, q, el, win, writeCtx) {
    if (!q || !el || !Array.isArray(answerArr) || !answerArr.length) return false;
    const typeStr = String(q.type);
    if (!SUPPORTED_QUESTION_TYPES.has(typeStr)) return false;
    const $$ = (sel) => Array.from(el.querySelectorAll(sel));
    switch (typeStr) {
      case '0':
      case '1': {
        let idx = matchAnswer(answerArr, q.options);
        if (!idx.length) return false;
        const needCount = expectedChoiceCount(answerArr, typeStr);
        if (typeStr === '0' && idx.length > 1) idx = [idx[0]];
        if (typeStr === '1' && needCount > 0 && idx.length < needCount) return false;
        // 拟人:单选题按配置概率故意点错(多选不故意错)
        if (typeStr === '0' && CONFIG.deliberateErrorRate > 0 && Math.random() < CONFIG.deliberateErrorRate && q.options && q.options.length > 1) {
          const wrongIdx = [];
          for (let i = 0; i < q.options.length; i++) if (!idx.includes(i)) wrongIdx.push(i);
          if (wrongIdx.length) {
            idx = [wrongIdx[Math.floor(Math.random() * wrongIdx.length)]];
            if (writeCtx) writeCtx.deliberateError = true;
            log('🎭 拟人模式:本题故意答错(配置概率)', 'info');
          }
        }
        if (writeCtx) writeCtx.expectedChoiceIdx = idx.slice();
        clearCurrent(el);
        const lis = $$('ul li');
        if (lis.length) {
          let allClicked = true;
          for (const i of idx) {
            const li = lis[i];
            if (!li) { allClicked = false; continue; }
            const input = li.querySelector('input[type=radio], input[type=checkbox]');
            if (!selectOptionContainer(li, input)) allClicked = false;
          }
          return allClicked;
        }
        // 兜底1:直接点第 idx 个选项控件
        const inputs = $$('input[type=radio], input[type=checkbox]');
        if (inputs.length) {
          let allClicked = true;
          for (const i of idx) {
            const inp = inputs[i];
            if (!inp || !selectOptionContainer(null, inp)) allClicked = false;
          }
          return allClicked;
        }
        // 兜底2:点第 idx 个常见选项容器
        const optEls = $$('.answerBg, .num_option, .after, .ans-opt');
        if (optEls.length) {
          let allClicked = true;
          for (const i of idx) {
            const o = optEls[i];
            if (!o) { allClicked = false; continue; }
            const inp = o.querySelector && o.querySelector('input[type=radio], input[type=checkbox]');
            if (!selectOptionContainer(o, inp)) allClicked = false;
          }
          return allClicked;
        }
        return false;
      }
      case '3': {
        let wantTrue = parseJudgeIntent(answerArr);
        if (wantTrue === null) return false;
        if (CONFIG.deliberateErrorRate > 0 && Math.random() < CONFIG.deliberateErrorRate) {
          wantTrue = !wantTrue;
          if (writeCtx) writeCtx.deliberateError = true;
          log('🎭 拟人模式:本题故意答错(配置概率)', 'info');
        }
        if (writeCtx) writeCtx.expectedJudgeTrue = wantTrue;
        clearCurrent(el);
        const lis = $$('ul li');
        let matched = false;
        for (const li of lis) {
          const input = li.querySelector('input[type=radio], input[type=checkbox], input');
          const val = input ? String(input.value).toLowerCase() : '';
          const txt = clean(li.textContent || '');
          const isTrueLi = val === 'true' || /^(正确|对|√)$/.test(txt.replace(/^[A-Ha-h][、.．:)\s]+/, '').trim());
          const isFalseLi = val === 'false' || /^(错误|错|×)$/.test(txt.replace(/^[A-Ha-h][、.．:)\s]+/, '').trim());
          if ((wantTrue && isTrueLi) || (!wantTrue && isFalseLi)) {
            if (selectOptionContainer(li, input)) matched = true;
          }
        }
        return matched;
      }
      case '2':
      case '4':
      case '5':
      case '6':
      case '7':
      case '9': {
        return fillTextAnswer(el, answerArr, win, typeStr, writeCtx);
      }
      default:
        return false;
    }
  }

  // ===== 文本类(填空/简答)填写与多 UEditor 精确定位 =====
  function stripTags(s) {
    return String(s || '').replace(/<[^>]*>/g, '').replace(/&nbsp;/g, ' ').replace(/\s+/g, '');
  }
  function textValueOf(node) {
    try {
      if (!node) return '';
      if (typeof node.value === 'string') return stripTags(node.value);
      return stripTags(node.innerText || node.textContent || '');
    } catch (e) { return ''; }
  }
  function isTextMatched(actualRaw, expectedRaw) {
    const actual = stripTags(actualRaw);
    const expected = stripTags(expectedRaw);
    if (!expected) return false;
    return actual === expected || (expected.length >= 6 && actual.includes(expected));
  }
  function isRichHost(node, frame) {
    try {
      if (node && node.isContentEditable) return true;
      const tag = frame ? (frame.className || '') + ' ' + (frame.id || '') : '';
      return /edui|ueditor|cke|ql-editor|w-e-text/i.test(tag);
    } catch (e) { return false; }
  }

  // 计算节点在容器 el 内的 DOM 前序位置，保证多空与多 UEditor 顺序严格一致
  function buildDomOrderMap(root) {
    const order = new Map();
    let idx = 0;
    const walk = (node) => {
      if (!node) return;
      order.set(node, idx++);
      const kids = node.children || [];
      for (let i = 0; i < kids.length; i++) walk(kids[i]);
    };
    walk(root);
    return order;
  }

  function orderOfNode(orderMap, node) {
    let cur = node;
    while (cur) {
      if (orderMap.has(cur)) return orderMap.get(cur);
      cur = cur.parentElement;
    }
    return Number.MAX_SAFE_INTEGER;
  }

  // 严格按当前题目容器 el 收集归属于该题的 UEditor 实例（禁止写错到其他题的 UE 实例）
  function findUEInstancesInContainer(el, win) {
    const matched = [];
    if (!el || !win || !win.UE) return matched;
    const UE = win.UE;
    const seen = new Set();
    const orderMap = buildDomOrderMap(el);

    const elTextareas = Array.from(el.querySelectorAll('textarea'));
    const taByKey = new Map();
    elTextareas.forEach((ta) => {
      const id = ta.id || (ta.getAttribute && ta.getAttribute('id'));
      const name = ta.name || (ta.getAttribute && ta.getAttribute('name'));
      if (id) taByKey.set(String(id), ta);
      if (name && !taByKey.has(String(name))) taByKey.set(String(name), ta);
    });

    const belongsToEl = (ed) => {
      if (!ed || typeof ed.setContent !== 'function') return null;
      if (ed.container && typeof el.contains === 'function' && el.contains(ed.container)) return ed.container;
      if (ed.textarea && typeof el.contains === 'function' && el.contains(ed.textarea)) return ed.textarea;
      if (ed.iframe && typeof el.contains === 'function' && el.contains(ed.iframe)) return ed.iframe;
      if (ed.key && taByKey.has(String(ed.key))) return taByKey.get(String(ed.key));
      if (ed.uid && taByKey.has(String(ed.uid))) return taByKey.get(String(ed.uid));
      return null;
    };

    if (UE.instants && typeof UE.instants === 'object') {
      for (const k of Object.keys(UE.instants)) {
        const ed = UE.instants[k];
        if (!ed || seen.has(ed)) continue;
        const anchor = belongsToEl(ed);
        if (anchor) {
          seen.add(ed);
          matched.push({
            editor: ed,
            anchor,
            textarea: ed.textarea || (ed.key && taByKey.get(String(ed.key))) || null,
            iframe: ed.iframe || null,
            order: orderOfNode(orderMap, anchor)
          });
        }
      }
    }

    // 兜底：若当前题目容器内仍有未在 UE.instants 中命中的隐藏 textarea，按自身 id/name 精确查询 UE.getEditor
    if (typeof UE.getEditor === 'function') {
      for (const ta of elTextareas) {
        if (ta.offsetParent !== null) continue;
        const key = (ta.id || (ta.getAttribute && ta.getAttribute('id')) || ta.name || (ta.getAttribute && ta.getAttribute('name')) || '').trim();
        if (!key) continue;
        try {
          const ed = UE.getEditor(key);
          if (ed && typeof ed.setContent === 'function' && !seen.has(ed)) {
            const anchor = belongsToEl(ed) || ta;
            seen.add(ed);
            matched.push({
              editor: ed,
              anchor,
              textarea: ta,
              iframe: ed.iframe || null,
              order: orderOfNode(orderMap, anchor)
            });
          }
        } catch (e) { /* ignore */ }
      }
    }

    matched.sort((a, b) => a.order - b.order);
    return matched;
  }

  function collectTextTargets(el) {
    const rich = [];   // 富文本(iframe body / contenteditable)
    const plain = [];  // textarea / 单行 input
    if (!el) return { rich, plain };
    const seen = new Set();
    const pushRich = (doc, node, anchor) => {
      if (!node || seen.has(node)) return;
      seen.add(node);
      rich.push({ kind: 'rich', doc, node, anchor: anchor || node });
    };
    const scanFrames = (root) => Array.from(root.querySelectorAll('iframe')).forEach((f) => {
      try {
        const doc = f.contentDocument;
        if (!doc || !doc.body) return;
        if (isRichHost(doc.body, f)) pushRich(doc, doc.body, f);
      } catch (e) { /* 跨域跳过 */ }
    });
    scanFrames(el);
    Array.from(el.querySelectorAll('[contenteditable="true"], [contenteditable=""]')).forEach((n) => pushRich(n.ownerDocument, n, n));

    const pushPlain = (n) => plain.push({
      kind: (n.tagName || '').toLowerCase() === 'textarea' ? 'textarea' : 'input',
      doc: n.ownerDocument,
      node: n,
      anchor: n,
      hidden: n.offsetParent === null
    });
    Array.from(el.querySelectorAll('textarea')).forEach(pushPlain);
    Array.from(el.querySelectorAll('input[type=text], input:not([type])')).forEach(pushPlain);

    // 仅在“当前文档确认只有唯一一道题且容器内无任何输入控件”时才谨慎查找同文档外置编辑器；多题页面绝不跨题扫描
    const ownerDoc = el.ownerDocument;
    if (!rich.length && !plain.length && ownerDoc) {
      const allQs = ownerDoc.querySelectorAll('.TiMu, .questionLi');
      if (allQs.length <= 1) {
        scanFrames(ownerDoc);
        Array.from(ownerDoc.querySelectorAll('[contenteditable="true"], .edui-body, .ql-editor, .w-e-text, .cke_editable')).forEach((n) => pushRich(n.ownerDocument, n, n));
        if (!rich.length) {
          Array.from(ownerDoc.querySelectorAll('textarea')).forEach(pushPlain);
        }
      }
    }
    return { rich, plain };
  }

  // 将当前题的 UEditor / 富文本 / 可见输入框归一化为有序、不重复的逻辑空格槽位
  function collectLogicalTextSlots(el, win) {
    const slots = [];
    if (!el) return slots;
    const orderMap = buildDomOrderMap(el);
    const claimedNodes = new Set();

    const markClaimed = (node) => {
      if (!node) return;
      claimedNodes.add(node);
    };

    // 1) 优先归属到当前题目容器的 UEditor 实例
    const ueList = findUEInstancesInContainer(el, win);
    for (const item of ueList) {
      slots.push({
        kind: 'ue',
        editor: item.editor,
        anchor: item.anchor,
        textarea: item.textarea,
        iframe: item.iframe,
        order: item.order
      });
      markClaimed(item.textarea);
      markClaimed(item.iframe);
      try {
        if (item.iframe && item.iframe.contentDocument && item.iframe.contentDocument.body) {
          markClaimed(item.iframe.contentDocument.body);
        }
      } catch (e) { /* ignore */ }
      if (item.editor && item.editor.container && typeof item.editor.container.querySelectorAll === 'function') {
        item.editor.container.querySelectorAll('iframe, textarea, [contenteditable]').forEach((n) => {
          markClaimed(n);
          try {
            if (n.contentDocument && n.contentDocument.body) markClaimed(n.contentDocument.body);
          } catch (e) { /* ignore */ }
        });
      }
    }

    // 2) 未被 UE 认领的富文本槽位与可见普通输入框
    const { rich, plain } = collectTextTargets(el);
    for (const r of rich) {
      if (claimedNodes.has(r.node) || claimedNodes.has(r.anchor)) continue;
      markClaimed(r.node);
      markClaimed(r.anchor);
      slots.push({
        kind: 'rich',
        doc: r.doc,
        node: r.node,
        anchor: r.anchor,
        order: orderOfNode(orderMap, r.anchor)
      });
    }
    for (const p of plain) {
      if (p.hidden || claimedNodes.has(p.node)) continue;
      markClaimed(p.node);
      slots.push({
        kind: 'plain',
        doc: p.doc,
        node: p.node,
        anchor: p.anchor,
        order: orderOfNode(orderMap, p.anchor)
      });
    }

    slots.sort((a, b) => a.order - b.order);
    return slots;
  }

  function writeRich(t, text) {
    const { doc, node } = t;
    try { if (node.focus) node.focus(); } catch (e) { /* ignore */ }
    try {
      if (doc && doc.execCommand) {
        const sel = doc.getSelection ? doc.getSelection() : (doc.defaultView && doc.defaultView.getSelection && doc.defaultView.getSelection());
        const range = doc.createRange && doc.createRange();
        if (sel && range) {
          range.selectNodeContents(node);
          sel.removeAllRanges();
          sel.addRange(range);
          doc.execCommand('delete', false, null);
          doc.execCommand('insertText', false, text);
        }
      }
    } catch (e) { /* ignore */ }
    if (!isTextMatched(textValueOf(node), text)) {
      try { node.textContent = text; } catch (e) { /* ignore */ }
    }
    try {
      node.dispatchEvent(new Event('input', { bubbles: true }));
      node.dispatchEvent(new Event('change', { bubbles: true }));
      node.dispatchEvent(new KeyboardEvent('keyup', { bubbles: true }));
    } catch (e) { /* ignore */ }
  }

  function setPlain(t, val) {
    try {
      t.node.value = val;
      t.node.dispatchEvent(new Event('input', { bubbles: true }));
      t.node.dispatchEvent(new Event('change', { bubbles: true }));
      t.node.dispatchEvent(new KeyboardEvent('keyup', { bubbles: true }));
    } catch (e) { /* ignore */ }
    return isTextMatched(t.node.value, val);
  }

  function readSlotValue(slot) {
    try {
      if (!slot) return '';
      if (slot.kind === 'ue') {
        return (slot.editor && typeof slot.editor.getContent === 'function')
          ? stripTags(slot.editor.getContent())
          : '';
      }
      if (slot.kind === 'rich') {
        return textValueOf(slot.node);
      }
      if (slot.kind === 'plain') {
        return stripTags(slot.node && slot.node.value);
      }
    } catch (e) { /* ignore */ }
    return '';
  }

  function writeSlotValue(slot, text) {
    try {
      if (!slot) return false;
      if (slot.kind === 'ue') {
        if (!slot.editor || typeof slot.editor.setContent !== 'function') return false;
        slot.editor.setContent(text);
        return isTextMatched(readSlotValue(slot), text);
      }
      if (slot.kind === 'rich') {
        writeRich(slot, text);
        return isTextMatched(readSlotValue(slot), text);
      }
      if (slot.kind === 'plain') {
        return setPlain(slot, text);
      }
    } catch (e) { /* ignore */ }
    return false;
  }

  function normalizeTextAnswers(answerArr, typeStr, slotCount) {
    const cleaned = (answerArr || [])
      .map((a) => cl(clean(String(a == null ? '' : a)).replace(/^第.空[:：]?/, '')).trim())
      .filter(Boolean);
    if (!cleaned.length) return [];
    // 多空填空题：严禁拿第一个答案重复补齐空缺；答案数必须与空格数精确一致
    if (slotCount > 1) {
      if (cleaned.length === 1 && cleaned[0].includes('|')) {
        const split = cleaned[0].split('|').map((s) => s.trim()).filter(Boolean);
        return split;
      }
      return cleaned;
    }
    // 单空/简答题：若有多个片段，简答按换行合并，单空取整段
    if (slotCount === 1 && cleaned.length > 1) {
      return [typeStr === '2' ? cleaned.join(' ') : cleaned.join('\n')];
    }
    return cleaned;
  }

  function fillTextAnswer(el, answerArr, win, typeStr = '2', writeCtx = null) {
    const slots = collectLogicalTextSlots(el, win);
    if (!slots.length) return false;
    const texts = normalizeTextAnswers(answerArr, String(typeStr), slots.length);
    if (!texts.length) return false;

    // 多空题：必须答案数等于空格数，绝不重复第一个答案填充剩余空格，也不允许部分成功判定整题成功
    if (slots.length > 1 && texts.length !== slots.length) {
      log(`⚠ 多空题答案数量(${texts.length})与空格数量(${slots.length})不匹配，拒绝部分填写`, 'warn');
      return false;
    }

    if (writeCtx) {
      writeCtx.expectedTextSlots = texts.slice();
    }

    let verifiedCount = 0;
    for (let i = 0; i < slots.length; i++) {
      const targetText = texts[i];
      if (!targetText) return false;
      const ok = writeSlotValue(slots[i], targetText);
      if (ok && isTextMatched(readSlotValue(slots[i]), targetText)) {
        verifiedCount++;
      } else {
        // 只要任意一空写入或回读失败，整题即判定失败
        return false;
      }
    }
    return verifiedCount === slots.length;
  }

  /**
   * 独立答案回读验证：直接从 DOM / UEditor 验证答案确实已写入且状态正确。
   * answeredCount 只能基于本函数返回 verified=true 累加，不盲信填写函数返回值。
   */
  function verifyQuestionAnswer(q, el, answerArr, win, writeCtx = null) {
    if (!q || !el || !Array.isArray(answerArr) || !answerArr.length) {
      return { verified: false, reason: 'missing_answer' };
    }
    const typeStr = String(q.type);
    if (!SUPPORTED_QUESTION_TYPES.has(typeStr)) {
      return { verified: false, reason: 'unknown_type' };
    }
    const $$ = (sel) => Array.from(el.querySelectorAll(sel));

    switch (typeStr) {
      case '0':
      case '1': {
        let expectedIdx = (writeCtx && Array.isArray(writeCtx.expectedChoiceIdx))
          ? writeCtx.expectedChoiceIdx
          : matchAnswer(answerArr, q.options);
        if (!expectedIdx.length) return { verified: false, reason: 'no_option_match' };
        if (typeStr === '0' && expectedIdx.length !== 1) expectedIdx = [expectedIdx[0]];
        if (typeStr === '1') {
          const needCount = expectedChoiceCount(answerArr, typeStr);
          if (needCount > 0 && expectedIdx.length < needCount) {
            return { verified: false, reason: 'partial_multi_choice' };
          }
        }
        const expectedSet = new Set(expectedIdx);
        const lis = $$('ul li');
        if (lis.length) {
          const liInputs = lis.map((li) => li.querySelector('input[type=radio], input[type=checkbox]'));
          const hasAnyInput = liInputs.some(Boolean);
          if (hasAnyInput) {
            for (let i = 0; i < lis.length; i++) {
              const inp = liInputs[i];
              const want = expectedSet.has(i);
              if (want && (!inp || !inp.checked)) return { verified: false, reason: 'option_not_checked' };
              if (!want && inp && inp.checked) return { verified: false, reason: 'unexpected_option_checked' };
            }
            return { verified: true, reason: 'ok' };
          }
          // 无 input 控件时验证可见选中态类/aria-checked
          for (const i of expectedIdx) {
            if (!lis[i] || !hasVisualSelectionState(lis[i])) return { verified: false, reason: 'visual_state_unverified' };
          }
          return { verified: true, reason: 'ok' };
        }
        const inputs = $$('input[type=radio], input[type=checkbox]');
        if (inputs.length) {
          for (let i = 0; i < inputs.length; i++) {
            const want = expectedSet.has(i);
            if (want && !inputs[i].checked) return { verified: false, reason: 'input_not_checked' };
            if (!want && inputs[i].checked) return { verified: false, reason: 'unexpected_input_checked' };
          }
          return { verified: true, reason: 'ok' };
        }
        const optEls = $$('.answerBg, .num_option, .after, .ans-opt');
        if (optEls.length) {
          for (const i of expectedIdx) {
            if (!optEls[i] || !hasVisualSelectionState(optEls[i])) return { verified: false, reason: 'opt_state_unverified' };
          }
          return { verified: true, reason: 'ok' };
        }
        return { verified: false, reason: 'no_option_dom' };
      }
      case '3': {
        const wantTrue = (writeCtx && typeof writeCtx.expectedJudgeTrue === 'boolean')
          ? writeCtx.expectedJudgeTrue
          : parseJudgeIntent(answerArr);
        if (wantTrue === null) return { verified: false, reason: 'invalid_judge_answer' };
        const normOpt = (t) => String(t || '').replace(/^[A-Ha-h][、.．:)\s]+/, '').trim();
        const lis = $$('ul li');
        const candidates = lis.length
          ? lis
          : Array.from(el.querySelectorAll('li, label, .option, div, span, a'))
              .filter((n) => /^(正确|对|√|错误|错|×)$/.test(normOpt(clean(n.textContent))));
        if (!candidates.length) return { verified: false, reason: 'no_judge_options' };
        let targetVerified = false;
        let oppositeChecked = false;
        for (const node of candidates) {
          const inp = node.querySelector ? node.querySelector('input[type=radio], input[type=checkbox], input') : null;
          const val = inp ? String(inp.value).toLowerCase() : '';
          const txt = normOpt(clean(node.textContent));
          const isTrueNode = val === 'true' || /^(正确|对|√)$/.test(txt);
          const isFalseNode = val === 'false' || /^(错误|错|×)$/.test(txt);
          if (!isTrueNode && !isFalseNode) continue;
          const isTarget = (wantTrue && isTrueNode) || (!wantTrue && isFalseNode);
          const checked = inp ? !!inp.checked : hasVisualSelectionState(node);
          if (isTarget && checked) targetVerified = true;
          if (!isTarget && checked) oppositeChecked = true;
        }
        if (targetVerified && !oppositeChecked) return { verified: true, reason: 'ok' };
        return { verified: false, reason: 'judge_not_verified' };
      }
      case '2':
      case '4':
      case '5':
      case '6':
      case '7':
      case '9': {
        const slots = collectLogicalTextSlots(el, win);
        if (!slots.length) return { verified: false, reason: 'no_text_slots' };
        const expectedTexts = (writeCtx && Array.isArray(writeCtx.expectedTextSlots))
          ? writeCtx.expectedTextSlots
          : normalizeTextAnswers(answerArr, typeStr, slots.length);
        if (!expectedTexts.length) return { verified: false, reason: 'empty_text_answer' };
        if (slots.length > 1 && expectedTexts.length !== slots.length) {
          return { verified: false, reason: 'blank_count_mismatch' };
        }
        for (let i = 0; i < slots.length; i++) {
          const actual = readSlotValue(slots[i]);
          if (!isTextMatched(actual, expectedTexts[i])) {
            return { verified: false, reason: `slot_${i}_mismatch` };
          }
        }
        return { verified: true, reason: 'ok' };
      }
      default:
        return { verified: false, reason: 'unknown_type' };
    }
  }

  function isVisible(el) {
    if (!el) return false;
    if (el.hidden) return false;
    if (el.style && (el.style.display === 'none' || el.style.visibility === 'hidden')) return false;
    if (typeof el.getBoundingClientRect === 'function') {
      const r = el.getBoundingClientRect();
      if (!r || r.width < 2 || r.height < 2) return false;
    }
    try {
      const view = el.ownerDocument && el.ownerDocument.defaultView;
      if (view && typeof view.getComputedStyle === 'function') {
        const cs = view.getComputedStyle(el);
        if (cs && (cs.display === 'none' || cs.visibility === 'hidden' || cs.opacity === '0')) return false;
      }
    } catch (e) { /* ignore */ }
    return true;
  }

  /* ==================== 统一自动提交许可机制 ==================== */
  // 私有 WeakMap 元数据表：仅 evaluateAutoSubmit 颁发的原始对象实例有效，彻底免疫原型链与 Proxy 伪造
  const CLAIM_META = new WeakMap();
  const SUBMITTED_STORE_KEY = Symbol.for('cx.studywhale.submittedRoots');
  const ALLOWED_ENTRY_TYPES = new Set(['work', 'popup', 'topLevel', 'homework']);
  const SUPPORTED_QUESTION_TYPES = new Set(['0', '1', '2', '3', '4', '5', '6', '7', '9']);

  function recordPolicyAudit(summary, decision) { return decision; }

  function getSubmittedMap(win) {
    const host = win || (typeof window !== 'undefined' ? window : null);
    if (!host) return null;
    try {
      if (!host[SUBMITTED_STORE_KEY]) {
        Object.defineProperty(host, SUBMITTED_STORE_KEY, {
          value: new WeakMap(),
          enumerable: false,
          configurable: false,
          writable: false
        });
      }
      return host[SUBMITTED_STORE_KEY];
    } catch (e) {
      return null;
    }
  }

  function computeQuizFingerprint(root) {
    if (!root) return '';
    try {
      const text = String(root.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 600);
      let imgs = '';
      if (typeof root.querySelectorAll === 'function') {
        imgs = Array.from(root.querySelectorAll('img'))
          .map((im) => String((im.getAttribute && (im.getAttribute('src') || im.getAttribute('alt'))) || im.src || '').trim())
          .filter(Boolean)
          .slice(0, 12)
          .join('|');
      }
      const optCount = typeof root.querySelectorAll === 'function'
        ? root.querySelectorAll('input[type=radio], input[type=checkbox], li').length
        : 0;
      return `${text}#img:${imgs}#opt:${optCount}`;
    } catch (e) {
      return '';
    }
  }

  function markRootSubmitted(win, root, fingerprint) {
    if (!root) return;
    const map = getSubmittedMap(win);
    const fp = fingerprint || computeQuizFingerprint(root);
    if (map) {
      try { map.set(root, { at: Date.now(), fingerprint: fp }); } catch (e) {}
    }
    try { root.__cxHandledAt = Date.now(); } catch (e) {}
  }

  function wasRootSubmitted(win, root) {
    if (!root) return false;
    const map = getSubmittedMap(win);
    if (!map || !map.has(root)) return false;
    const rec = map.get(root);
    if (!rec) return false;
    // 若同一弹窗挂载节点被原地替换为全新题目（内容指纹不同），允许重新作答
    if (rec.fingerprint) {
      const nowFp = computeQuizFingerprint(root);
      if (nowFp && nowFp !== rec.fingerprint) return false;
    }
    return true;
  }

  function filterOuterElements(els) {
    const arr = Array.from(new Set((els || []).filter(Boolean)));
    return arr.filter((el) => !arr.some((other) => other !== el && typeof other.contains === 'function' && other.contains(el)));
  }

  function isNonNegativeInt(v) {
    return typeof v === 'number' && Number.isFinite(v) && Number.isInteger(v) && v >= 0;
  }

  function isFiniteUnitNumber(v) {
    return typeof v === 'number' && Number.isFinite(v) && v >= 0 && v <= 1;
  }

  function rejectSubmit(reason, message, accuracy) {
    const safeAcc = (typeof accuracy === 'number' && Number.isFinite(accuracy))
      ? Math.max(0, Math.min(1, accuracy))
      : 0;
    return Object.freeze({
      allowSubmit: false,
      reason,
      message,
      accuracy: safeAcc
    });
  }

  /**
   * 统一自动提交裁决函数（所有答题入口共用）。
   * 原则：不确定时不提交；任何字段缺失、非法数字、NaN、Infinity、负数、越界、
   * 未解析、未验证、未知题型、未解密字体或低置信度一律拒绝提交。
   */
  function evaluateAutoSubmit(summary, config, ctx) {
    const finish = (decision) => recordPolicyAudit(summary, decision);
    if (!summary || typeof summary !== 'object' || Array.isArray(summary)) {
      return finish(rejectSubmit('invalid_input', '提交汇总信息缺失或格式非法，禁止自动提交', 0));
    }
    if (!config || typeof config !== 'object' || Array.isArray(config)) {
      return finish(rejectSubmit('invalid_input', '配置对象缺失或格式非法，禁止自动提交', 0));
    }

    const {
      entryType,
      totalCount,
      parsedCount,
      answeredCount,
      confidenceSum,
      hasUnresolvedEncryption,
      unknownTypeCount = 0,
      unverifiedCount = 0,
      subjectiveCount = 0
    } = summary;

    if (typeof entryType !== 'string' || !ALLOWED_ENTRY_TYPES.has(entryType)) {
      return finish(rejectSubmit('invalid_input', '答题入口类型非法，禁止自动提交', 0));
    }
    if (typeof config.autoSubmit !== 'boolean') {
      return finish(rejectSubmit('invalid_input', '自动提交开关类型非法，禁止自动提交', 0));
    }
    if (!isFiniteUnitNumber(config.minAccuracy)) {
      return finish(rejectSubmit('invalid_input', '置信度门槛配置非法，禁止自动提交', 0));
    }
    if (typeof hasUnresolvedEncryption !== 'boolean') {
      return finish(rejectSubmit('invalid_input', '字体加密状态缺失或非法，禁止自动提交', 0));
    }
    if (!isNonNegativeInt(totalCount) || totalCount <= 0) {
      return finish(rejectSubmit('invalid_input', '题目总数无效（必须为正整数），禁止自动提交', 0));
    }
    if (!isNonNegativeInt(parsedCount) || parsedCount > totalCount) {
      return finish(rejectSubmit('invalid_input', '已解析题数非法或越界，禁止自动提交', 0));
    }
    if (!isNonNegativeInt(answeredCount) || answeredCount > parsedCount || answeredCount > totalCount) {
      return finish(rejectSubmit('invalid_input', '已验证作答题数非法或越界，禁止自动提交', 0));
    }
    if (!isNonNegativeInt(unknownTypeCount) || unknownTypeCount > parsedCount) {
      return finish(rejectSubmit('invalid_input', '未知题型计数非法或越界，禁止自动提交', 0));
    }
    if (!isNonNegativeInt(unverifiedCount) || unverifiedCount > parsedCount) {
      return finish(rejectSubmit('invalid_input', '未验证题数非法或越界，禁止自动提交', 0));
    }
    if (!isNonNegativeInt(subjectiveCount) || subjectiveCount > parsedCount) {
      return finish(rejectSubmit('invalid_input', '主观题计数非法或越界，禁止自动提交', 0));
    }
    if (typeof confidenceSum !== 'number' || !Number.isFinite(confidenceSum) || confidenceSum < 0) {
      return finish(rejectSubmit('invalid_input', '置信度总和非法（缺失/NaN/Infinity/负数），禁止自动提交', 0));
    }
    // 浮点累加误差容忍 1e-6，超过已验证题数或总题数视为越界
    if (confidenceSum > answeredCount + 1e-6 || confidenceSum > totalCount + 1e-6) {
      return finish(rejectSubmit('invalid_input', '置信度总和越界（超过已验证作答题数），禁止自动提交', 0));
    }

    const rawAccuracy = confidenceSum / totalCount;
    if (!Number.isFinite(rawAccuracy) || rawAccuracy < 0 || rawAccuracy > 1 + 1e-6) {
      return finish(rejectSubmit('invalid_input', '计算出的平均置信度非法，禁止自动提交', 0));
    }
    const accuracy = Math.max(0, Math.min(1, rawAccuracy));

    // 独立作业页始终不自动交卷
    if (entryType === 'homework') {
      return finish(rejectSubmit('homework_manual_only', '独立作业页不自动交卷，请人工检查后手动提交', accuracy));
    }
    // 自动提交开关检查
    if (config.autoSubmit !== true) {
      return finish(rejectSubmit('auto_submit_disabled', '自动提交开关已关闭，暂存不提交', accuracy));
    }
    // 字体加密完整性检查
    if (hasUnresolvedEncryption) {
      return finish(rejectSubmit('unresolved_font_encryption', '存在未解密的字体加密内容，禁止自动提交', accuracy));
    }
    // 未知题型检查
    if (unknownTypeCount > 0) {
      return finish(rejectSubmit('unknown_question_type', `存在 ${unknownTypeCount} 道未知或不支持的题型，禁止自动提交`, accuracy));
    }
    // 主观题永不自动提交（Decision 1A）
    if (subjectiveCount > 0) {
      return finish(rejectSubmit('contains_subjective', `包含 ${subjectiveCount} 道主观题，已填写参考答案但不自动提交，请人工核对`, accuracy));
    }
    // 题目解析完整性检查（例如 10 题只解析成功 1 题必须禁止自动提交）
    if (parsedCount < totalCount) {
      return finish(rejectSubmit('incomplete_parse', `题目解析不完整（${parsedCount}/${totalCount}），禁止自动提交`, accuracy));
    }
    // 题目作答及回读验证完整性检查
    if (unverifiedCount > 0 || answeredCount < totalCount) {
      return finish(rejectSubmit('incomplete_answer', `题目未全部作答并验证通过（${answeredCount}/${totalCount}），禁止自动提交`, accuracy));
    }
    // 置信度门槛检查（分母恒为 totalCount；仅为 AI 自评平均置信度，不代表真实得分）
    if (accuracy + 1e-9 < config.minAccuracy) {
      return finish(rejectSubmit(
        'low_confidence',
        `平均置信度 ${Math.round(accuracy * 100)}% 低于门槛 ${Math.round(config.minAccuracy * 100)}%（不代表真实得分），暂存不提交`,
        accuracy
      ));
    }

    const approved = Object.freeze({
      allowSubmit: true,
      reason: 'approved',
      message: `满足自动提交条件（${answeredCount}/${totalCount} 题已验证，置信度 ${Math.round(accuracy * 100)}%）`,
      accuracy
    });
    const boundRoot = ctx && ctx.root ? ctx.root : null;
    CLAIM_META.set(approved, {
      state: 'ISSUED',
      entryType,
      ctrl: (ctx && ctx.ctrl) || activeCtrl || null,
      configVersion,
      win: (ctx && ctx.win) || null,
      root: boundRoot,
      fingerprint: (ctx && typeof ctx.fingerprint === 'string')
        ? ctx.fingerprint
        : (boundRoot ? computeQuizFingerprint(boundRoot) : null)
    });
    return finish(approved);
  }

  function isApprovedSubmitDecision(decision) {
    if (!decision || typeof decision !== 'object' || decision.allowSubmit !== true) return false;
    const meta = CLAIM_META.get(decision);
    return !!(meta && meta.state !== 'DONE');
  }

  /* ==================== 按钮分类处理（严禁通用匹配绕过提交许可） ==================== */
  const BUTTON_SELECTOR = 'button, .btn, a, .el-button, .jb_btn, input[type=button], input[type=submit]';
  const SUBMIT_KEYWORD_GUARD = ['提交', '交卷', '确认提交', '提交答案', '完成答题', '立即交卷'];
  const CONFIRM_KEYWORD_GUARD = ['确定', '确认'];

  function isInsideHelperPanel(node) {
    let cur = node;
    while (cur) {
      if (cur.id === 'cx-panel' || cur.id === 'cxCfgPanel') return true;
      cur = cur.parentElement;
    }
    return false;
  }

  function isNodeDisabled(node) {
    if (!node) return true;
    if (node.disabled === true) return true;
    if (typeof node.getAttribute === 'function') {
      if (node.getAttribute('disabled') !== null) return true;
      if (String(node.getAttribute('aria-disabled') || '').toLowerCase() === 'true') return true;
    }
    return false;
  }

  function isClickableButton(node, scopeRoot) {
    if (!node) return false;
    if (isNodeDisabled(node)) return false;
    // 沿祖先校验最近原生交互控件是否被禁用（防止 <button disabled><span class="btn">提交</span></button> 绕过）
    let anc = node.parentElement;
    while (anc) {
      const tag = String(anc.tagName || '').toUpperCase();
      if (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || (anc.getAttribute && anc.getAttribute('role') === 'button')) {
        if (isNodeDisabled(anc)) return false;
        if (scopeRoot && typeof scopeRoot.contains === 'function' && !scopeRoot.contains(anc)) return false;
        break;
      }
      if (scopeRoot && anc === scopeRoot) break;
      anc = anc.parentElement;
    }
    if (isInsideHelperPanel(node)) return false;
    return isVisible(node);
  }

  function getButtonLabel(node) {
    return String((node && (node.textContent || node.value)) || '').replace(/\s+/g, ' ').trim();
  }

  function containsAnyKeyword(text, keywords) {
    if (!text || !keywords || !keywords.length) return false;
    return keywords.some((kw) => kw && text.includes(kw));
  }

  function findActionButton(win, scope, { exactTexts = [], partialTexts = [], excludeTexts = [], scopeOnly = false } = {}) {
    if (!win) return null;
    let doc = null;
    try { doc = win.document; } catch (e) { return null; }
    if (!doc) return null;
    const roots = [];
    if (scope && typeof scope.querySelectorAll === 'function') roots.push(scope);
    if (!scopeOnly && (!scope || scope !== doc)) roots.push(doc);

    const cleanExact = exactTexts.filter((x) => typeof x === 'string' && x.trim()).map((x) => x.trim());
    const cleanPartial = partialTexts.filter((x) => typeof x === 'string' && x.trim()).map((x) => x.trim());

    for (const root of roots) {
      let nodes;
      try { nodes = Array.from(root.querySelectorAll(BUTTON_SELECTOR)); } catch (e) { continue; }
      const candidates = [];
      for (const n of nodes) {
        try {
          if (!isClickableButton(n, scopeOnly ? root : null)) continue;
          const label = getButtonLabel(n);
          if (!label || label.length > 20) continue;
          if (containsAnyKeyword(label, excludeTexts)) continue;
          candidates.push({ node: n, label });
        } catch (e) { /* 跳过已卸载/异常节点 */ }
      }
      // 第一轮：精确文案优先
      for (const kw of cleanExact) {
        const hit = candidates.find((c) => c.label === kw);
        if (hit) return hit.node;
      }
      // 第二轮：受控包含匹配
      for (const kw of cleanPartial) {
        const hit = candidates.find((c) => c.label.length <= 16 && c.label.includes(kw));
        if (hit) return hit.node;
      }
    }
    return null;
  }

  function clickNodeAttempt(node) {
    if (!node) return { found: false, attempted: false, ok: false };
    try {
      node.click();
      return { found: true, attempted: true, ok: true };
    } catch (e) {
      // 点击动作已发出但页面 onclick 抛错：记为 attempted=true 防止重复点击
      return { found: true, attempted: true, ok: false };
    }
  }

  function clickNodeSafely(node) {
    return clickNodeAttempt(node).ok;
  }

  // 1) 继续类按钮：严禁匹配提交/交卷/确定/确认
  function clickContinueButton(win, scope, opts = {}) {
    const exclude = SUBMIT_KEYWORD_GUARD.concat(CONFIRM_KEYWORD_GUARD, ['删除', '重置', '退出', '取消', '关闭']);
    const safeExtra = ruleList('extraButtonTexts').filter((t) => !containsAnyKeyword(t, exclude) && !/知道|好的/.test(t));
    const btn = findActionButton(win, scope, {
      exactTexts: ['继续学习', '继续观看', '继续播放', '点击继续', '开始学习', '继续'].concat(safeExtra),
      partialTexts: ['继续学习', '继续观看', '继续播放', '点击继续'],
      excludeTexts: exclude,
      scopeOnly: !!opts.scopeOnly
    });
    return clickNodeSafely(btn);
  }

  // 2) 关闭类按钮：严禁匹配提交/交卷/确定/确认/继续，且剔除「取消/暂不提交」防提交后误撤单
  function clickCloseButton(win, scope, opts = {}) {
    const exclude = SUBMIT_KEYWORD_GUARD.concat(CONFIRM_KEYWORD_GUARD, ['继续', '下一题', '取消', '暂不提交']);
    const btn = findActionButton(win, scope, {
      exactTexts: ['关闭', '我知道了', '知道了', '稍后再说'],
      partialTexts: ['我知道了', '关闭'],
      excludeTexts: exclude,
      scopeOnly: !!opts.scopeOnly
    });
    return clickNodeSafely(btn);
  }

  // 3) 确认类按钮：涉及提交确认时必须持有合法通过的 decision；非提交确认必须显式授权
  function clickConfirmButton(win, scope, opts = {}) {
    const forSubmit = opts.forSubmit === true;
    if (forSubmit) {
      if (!isApprovedSubmitDecision(opts.decision)) {
        log('⛔ 拒绝点击提交确认按钮：未通过自动提交许可校验', 'warn');
        return false;
      }
    } else if (opts.allowNonSubmitConfirm !== true) {
      log('⛔ 拒绝点击未授权的确认按钮', 'warn');
      return false;
    }
    const exclude = forSubmit
      ? ['暂存', '不提交', '取消', '关闭']
      : SUBMIT_KEYWORD_GUARD.concat(['暂存', '取消', '关闭']);
    const btn = findActionButton(win, scope, {
      exactTexts: ['确定', '确认', '好的'],
      partialTexts: [],
      excludeTexts: exclude,
      scopeOnly: !!opts.scopeOnly
    });
    return clickNodeSafely(btn);
  }

  function findSubmitButton(win, scope, opts = {}) {
    const extraSubmit = ruleList('extraSubmitTexts').filter((t) => !containsAnyKeyword(t, ['暂存', '保存', '不提交', '取消', '关闭', '继续']));
    return findActionButton(win, scope, {
      exactTexts: ['交卷', '提交', '确认提交', '提交答案', '完成答题', '立即交卷'].concat(extraSubmit),
      partialTexts: ['确认提交', '提交答案', '立即交卷', '提交'],
      excludeTexts: ['暂存', '保存', '不提交', '取消', '关闭', '继续', '回看'],
      scopeOnly: !!opts.scopeOnly
    });
  }

  // 4) 提交类按钮：强制校验 evaluateAutoSubmit 颁发的私有许可令牌，绝不混入 extraButtonTexts
  function clickSubmitButton(win, scope, decision, opts = {}) {
    if (!isApprovedSubmitDecision(decision)) {
      log('⛔ 拒绝点击提交按钮：未通过自动提交许可校验', 'warn');
      return false;
    }
    return clickNodeSafely(findSubmitButton(win, scope, opts));
  }

  // 唯一受控提交执行器：强制一次性消费、TOCTOU 复检、不可逆提交点隔离与确认异常兜底
  async function executeApprovedSubmit(win, scope, decision, opts = {}) {
    const outStatus = opts && opts.outStatus && typeof opts.outStatus === 'object' ? opts.outStatus : null;
    const setOut = (patch) => { if (outStatus) Object.assign(outStatus, patch); };
    const meta = (decision && typeof decision === 'object') ? CLAIM_META.get(decision) : null;
    if (!meta || decision.allowSubmit !== true || meta.state !== 'ISSUED') {
      setOut({ attempted: false, confirmed: false, rejectedByGuard: true });
      log('⛔ 拒绝执行提交：许可无效、伪造或已被消费', 'warn');
      return false;
    }

    // 原子抢占消费权，彻底杜绝并发或重放
    meta.state = 'EXECUTING';
    try {
      // TOCTOU 二次上下文校验：防止异步延迟期间撤销 autoSubmit、暂停、销毁、换题或任务取消
      if ((meta.ctrl && meta.ctrl.disposed) || !isCtrlAlive(meta.ctrl)) {
        setOut({ attempted: false, confirmed: false, rejectedByGuard: true });
        log('⛔ 拒绝执行提交：控制器已销毁（过期 Claim）', 'warn');
        return false;
      }
      if (PAUSED || GUARD_PAUSED || CONFIG.autoSubmit !== true || meta.configVersion !== configVersion) {
        setOut({ attempted: false, confirmed: false, rejectedByGuard: true });
        log('⛔ 拒绝执行提交：配置已变更、已暂停或已关闭自动提交（过期 Claim）', 'warn');
        return false;
      }
      if (opts.taskState && opts.taskState.cancelled) {
        setOut({ attempted: false, confirmed: false, rejectedByGuard: true });
        log('⛔ 拒绝执行提交：所属视频/章节任务已结束（孤儿协程拦截）', 'warn');
        return false;
      }
      const targetRoot = meta.root || scope || null;
      if (targetRoot) {
        if (!isNodeConnected(targetRoot)) {
          setOut({ attempted: false, confirmed: false, rejectedByGuard: true });
          log('⛔ 拒绝执行提交：目标题目容器已脱离文档', 'warn');
          return false;
        }
        if (meta.fingerprint) {
          const curFp = computeQuizFingerprint(targetRoot);
          if (curFp && curFp !== meta.fingerprint) {
            setOut({ attempted: false, confirmed: false, rejectedByGuard: true });
            log('⛔ 拒绝执行提交：题目容器内容已变更（疑似同节点换题）', 'warn');
            return false;
          }
        }
      }

      let attempted = false;
      if (opts.allowGlobalHooks === true && win) {
        if (typeof win.btnBlueSubmit === 'function') {
          attempted = true;
          try { win.btnBlueSubmit(); } catch (e) {
            log('⚠ btnBlueSubmit 抛出异常，已按不可逆提交处理，禁止回退二次点击', 'warn');
          }
        } else if (typeof win.submitWork === 'function') {
          attempted = true;
          try { win.submitWork(); } catch (e) {
            log('⚠ submitWork 抛出异常，已按不可逆提交处理，禁止回退二次点击', 'warn');
          }
        }
      }
      if (!attempted) {
        const btn = findSubmitButton(win, scope, { scopeOnly: !!opts.scopeOnly });
        const clickRes = clickNodeAttempt(btn);
        attempted = clickRes.attempted;
      }

      if (!attempted) {
        setOut({ attempted: false, confirmed: false, rejectedByGuard: false });
        return false;
      }

      // 不可逆点达成：先落盘已提交去重标记，再执行确认，绝不因确认异常回滚状态
      if (targetRoot) markRootSubmitted(win, targetRoot, meta.fingerprint);

      let confirmed = false;
      try {
        if (opts.waitAfterSubmitSec > 0) {
          await sleepCancelable(opts.waitAfterSubmitSec, meta.ctrl, () => !!(opts.taskState && opts.taskState.cancelled));
        }
        if (opts.confirmAfterSubmit === true) {
          confirmed = clickConfirmButton(win, scope, { forSubmit: true, decision, scopeOnly: !!opts.scopeOnly });
        }
        if (opts.allowGlobalHooks === true && win) {
          try { if (typeof win.submitCheckTimes === 'function') win.submitCheckTimes(); } catch (e) { /* ignore */ }
        }
      } catch (e) {
        log('⚠ 提交后确认阶段异常（主提交已发出，保留已提交态）: ' + (e && e.message || e), 'warn');
      }

      setOut({ attempted: true, confirmed, rejectedByGuard: false });
      return true;
    } finally {
      meta.state = 'DONE';
    }
  }

  /* ==================== 字体加密解密(Canvas 字形对比法) ==================== */
  // 候选字符集:常用汉字 + 数字字母 + 常见符号(课程题目用字基本都在内)
  const COMMON_CHARS =
    '的一是在不了有和人这中大为上个国我以要他时来用们生到作地于出就分对成会可主发年动同工也能下过子说产种面而方后多定行学法所民得经十三之进着等部度家电力里如水化高自二理起小物实现加量都两体制机当使点从业本去把性好应开它合还因由其些然前外天政四日那社义事平形相全表间样与关各重新线内数正心反你明看原又么利比或但质气第向道命此变条只没结解问意建月公无系军很情者最立代想已通并提直题党程展五果料象员革位入常文总次品式活设及管特件长求老头基资边流路级少图山统接知较将组见计别她手角期根论运农指几九区强放决西被干做必战先回则任取据处队南给色光门即保治北造百规热领七海口东导器压志世金增争济阶油思术极交受联什认六共权收证改清己美再采转更单风切打白教速花带安场身车例真务具万每目至达走积示议声报斗完类八离华名确才科张信马节话米整空元况今集温传土许步群广石记需段研界拉林律叫且究观越织装影算低持音众书布复容儿须际商非验连断深难近千周委素技备半办青省列习响约支般史感劳便团往酸历市克何除消构府称太准精值号率族维划选标写存候毛亲快效斯院查江型眼王按格养易置派层片始却专状育厂京识适属圆包火住调满县局照参红细引听该铁价严龙飞' +
    '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz' +
    '，。、；：？！“”‘’（）《》〈〉【】[]{}·—…%＋－×÷＝√（）+-×÷=%/\\.,;:!?_*&#@' +
    '一二三四五六七八九十百千万亿年月日时分秒甲乙丙丁戊己庚辛壬癸子丑寅卯辰巳午未申酉戌亥';
  const FONT_NAME = 'cxfontdec';
  let _fontCanvas = null;
  let _fontCtx = null;

  function getFontCtx() {
    if (!_fontCanvas) {
      _fontCanvas = document.createElement('canvas');
      _fontCanvas.width = 32;
      _fontCanvas.height = 32;
      _fontCtx = _fontCanvas.getContext('2d');
    }
    return _fontCtx;
  }

  // 用解密字体渲染一个字符,返回二值化的字形指纹
  function glyphBits(ch) {
    const ctx = getFontCtx();
    ctx.clearRect(0, 0, 32, 32);
    ctx.font = '28px ' + FONT_NAME;
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    ctx.fillText(ch, 16, 17);
    const d = ctx.getImageData(0, 0, 32, 32).data;
    let s = '';
    for (let i = 3; i < d.length; i += 4) s += d[i] > 120 ? '1' : '0';
    return s;
  }

  function extractFontBase64(win) {
    const styles = win.document.querySelectorAll('style');
    for (const st of styles) {
      const t = st.textContent || '';
      if (t.includes('font-cxsecret') || t.includes('cxsecret')) {
        const m = t.match(/base64,([\w\W]+?)'/);
        if (m) return m[1];
        const m2 = t.match(/base64,([\w\W]+?)"/);
        if (m2) return m2[1];
      }
    }
    return null;
  }

  // 核心:学习通的加密字体内,把"真实字符"的字形映射到了错误码点。
  // 用同一字体渲染"候选常用字"和"乱码字符",字形指纹相同即为同一字符。
  async function decodeFont(win) {
    const b64 = extractFontBase64(win);
    if (!b64) {
      if (win.document.querySelector('.font-cxsecret')) log('未找到字体定义(可能为其他加密方式)', 'warn');
      return false;
    }
    try {
      const ff = new FontFace(FONT_NAME, 'url(data:font/ttf;base64,' + b64 + ')');
      document.fonts.add(ff);
      await ff.load();
    } catch (e) { log('加密字体加载失败: ' + (e.message || e), 'warn'); return false; }
    const els = Array.from(win.document.querySelectorAll('.font-cxsecret'));
    if (!els.length) return false;
    const targets = new Set();
    els.forEach((el) => {
      for (const ch of String(el.textContent || '')) {
        if (ch.trim()) targets.add(ch);
      }
    });
    if (!targets.size) return false;
    const tHashes = new Map();
    for (const ch of targets) {
      try { tHashes.set(ch, glyphBits(ch)); } catch (e) { /* ignore */ }
    }
    if (!tHashes.size) return false;
    log(`🔓 字体解密: ${tHashes.size} 个乱码字符,正在对比常用字字形...`, 'info');
    const resolved = new Map();
    const start = Date.now();
    let timedOut = false;
    outer:
    for (let ci = 0; ci < COMMON_CHARS.length; ci++) {
      const ch = COMMON_CHARS[ci];
      if (resolved.size < tHashes.size) {
        const bits = glyphBits(ch);
        for (const [target, thash] of tHashes) {
          if (!resolved.has(target) && bits === thash) {
            resolved.set(target, ch);
            if (resolved.size >= tHashes.size) break outer;
          }
        }
      }
      if (Date.now() - start > 10000) {
        timedOut = true;
        log('字体解密超时,保留未完全解密元素的加密标记', 'warn');
        break;
      }
    }
    if (!resolved.size) { log('字体解密未能匹配(可能含非常用字),跳过自动作答', 'warn'); return false; }
    let fullyDecodedEls = 0;
    els.forEach((el) => {
      const orig = String(el.textContent || '');
      let allResolved = !timedOut;
      if (allResolved) {
        for (const ch of orig) {
          if (ch.trim() && !resolved.has(ch)) {
            allResolved = false;
            break;
          }
        }
      }
      let text = orig;
      for (const [t, r] of resolved) text = text.split(t).join(r);
      el.textContent = text;
      // 仅在该元素全部非空白加密字符均已成功还原时才移除 .font-cxsecret，防止乱码击穿门禁
      if (allResolved) {
        el.classList.remove('font-cxsecret');
        fullyDecodedEls++;
      }
    });
    const allDone = !timedOut && fullyDecodedEls === els.length;
    log(`🔓 字体解密${allDone ? '完成' : '部分完成'},还原 ${resolved.size}/${tHashes.size} 个字符`, allDone ? 'ok' : 'warn');
    return allDone;
  }

  /* ==================== 视频弹题处理 ==================== */
  // 外层弹窗容器优先于内层 .TiMu，避免先标记内层后 2 秒内降级到外层重复提交
  const POPUP_ROOT_SELECTORS = ['.ans-videoquiz', '.ans-topic', '.el-dialog', '.popContent', '.maskDiv'];
  const QUIZ_SELECTORS = ['.ans-videoquiz', '.ans-topic', '#subtitle .TiMu', '.el-dialog .TiMu', '.popContent .TiMu', '.maskDiv .TiMu', '.TiMu', '.topic-item'].concat(ruleList('extraQuizSelectors'));

  function normalizeQuizRoot(el) {
    if (!el) return null;
    for (const sel of POPUP_ROOT_SELECTORS) {
      try {
        const anc = typeof el.closest === 'function' ? el.closest(sel) : null;
        if (anc && isVisible(anc)) return anc;
      } catch (e) { /* ignore */ }
    }
    return el;
  }

  // 启发式:找"题干特征 + 2~8 个选项控件"的可见容器
  function heuristicFindQuiz(win) {
    let best = null;
    let bestLen = Infinity;
    let nodes;
    try { nodes = win.document.querySelectorAll('div, section, form, fieldset, ul'); } catch (e) { return null; }
    for (const el of nodes) {
      if (!isVisible(el)) continue;
      if (isRootBlockedByHistory(win, el)) continue;
      const t = String(el.textContent || '').trim();
      if (t.length < 8 || t.length > 900) continue;
      const nInputs = el.querySelectorAll('input[type=radio], input[type=checkbox]').length;
      const nLis = el.querySelectorAll('li').length;
      const optCount = nInputs || nLis;
      if (optCount < 2 || optCount > 8) continue;
      if (!/[?？]|（\s*）|\(\s*\)|__+/.test(t)) continue;
      if (t.length < bestLen) { bestLen = t.length; best = el; }
    }
    return best;
  }

  // 启发式提取:判断题(对/错双选项)与单选
  function extractHeuristicQuestion(el) {
    try {
      const optNodes = Array.from(el.querySelectorAll('li'));
      const opts = optNodes.map((li) => clean(li.textContent))
        .filter((t) => t && t.length < 80 && !/(提交|继续学习|回看|确定|下一题|上一题|提交中)/.test(t));
      let type = '0';
      // 判断题:两个选项,去掉"A、"这类前缀后是 对/错
      const norm = (t) => String(t).replace(/^[A-Ha-h][、.．:)\s]+/, '').trim();
      if (opts.length === 2 && /^(正确|对|√|错误|错|×)$/.test(norm(opts[0])) && /^(正确|对|√|错误|错|×)$/.test(norm(opts[1]))) type = '3';
      let text = String(el.textContent || '');
      for (const o of opts) text = text.split(o).join('');
      text = cl(clean(text)).replace(/[（(]\s*[)）]\s*$/, '').slice(0, 300);
      if (!text) return null;
      return { question: text, options: opts, type };
    } catch (e) { return null; }
  }

  // 启发式作答:判断题按语义点击,选择题按索引点击（修复双击反选与空命中误判）
  function setHeuristicAnswer(answerArr, q, el, writeCtx) {
    try {
      if (!q || !el || !Array.isArray(answerArr) || !answerArr.length) return false;
      const typeStr = String(q.type);
      if (!SUPPORTED_QUESTION_TYPES.has(typeStr)) return false;
      if (typeStr === '3') {
        let wantTrue = parseJudgeIntent(answerArr);
        if (wantTrue === null) return false;
        // 拟人:按配置概率故意答错(真人不会全对)
        if (CONFIG.deliberateErrorRate > 0 && Math.random() < CONFIG.deliberateErrorRate) {
          wantTrue = !wantTrue;
          if (writeCtx) writeCtx.deliberateError = true;
          log('🎭 拟人模式:本题故意答错(配置概率)', 'info');
        }
        if (writeCtx) writeCtx.expectedJudgeTrue = wantTrue;
        clearCurrent(el);
        const normOpt = (t) => String(t).replace(/^[A-Ha-h][、.．:)\s]+/, '').trim();
        const nodes = Array.from(el.querySelectorAll('li, label, .option, div, span, a'))
          .filter((n) => /^(正确|对|√|错误|错|×)$/.test(normOpt(clean(n.textContent))));
        let clicked = false;
        for (const n of nodes) {
          const t = normOpt(clean(n.textContent));
          const isTrueOpt = /^(正确|对|√)$/.test(t);
          if ((wantTrue && isTrueOpt) || (!wantTrue && !isTrueOpt)) {
            const inp = n.querySelector ? n.querySelector('input[type=radio], input[type=checkbox], input') : null;
            if (selectOptionContainer(n, inp)) clicked = true;
          }
        }
        return clicked;
      }
      if (typeStr === '0' || typeStr === '1') {
        let idx = matchAnswer(answerArr, q.options || []);
        if (!idx.length) return false;
        const needCount = expectedChoiceCount(answerArr, typeStr);
        if (typeStr === '0' && idx.length > 1) idx = [idx[0]];
        if (typeStr === '1' && needCount > 0 && idx.length < needCount) return false;
        // 拟人:单选按配置概率故意点一个错误选项
        if (typeStr === '0' && CONFIG.deliberateErrorRate > 0 && Math.random() < CONFIG.deliberateErrorRate && (q.options || []).length > 1) {
          const wrongIdx = [];
          for (let i = 0; i < q.options.length; i++) if (!idx.includes(i)) wrongIdx.push(i);
          if (wrongIdx.length) {
            idx = [wrongIdx[Math.floor(Math.random() * wrongIdx.length)]];
            if (writeCtx) writeCtx.deliberateError = true;
            log('🎭 拟人模式:本题故意答错(配置概率)', 'info');
          }
        }
        if (writeCtx) writeCtx.expectedChoiceIdx = idx.slice();
        clearCurrent(el);
        const lis = Array.from(el.querySelectorAll('li'));
        if (!lis.length) return false;
        let allOk = true;
        for (const i of idx) {
          const li = lis[i];
          if (!li) { allOk = false; continue; }
          const inp = li.querySelector('input[type=radio], input[type=checkbox], input');
          if (!selectOptionContainer(li, inp)) allOk = false;
        }
        return allOk;
      }
      return fillTextAnswer(el, answerArr, el.ownerDocument && el.ownerDocument.defaultView, typeStr, writeCtx);
    } catch (e) { return false; }
  }

  // 弹题"已处理"标记有效期:60 秒后过期,支持"答错→回看→重弹"场景的重新作答
  function wasHandledRecently(el) {
    return !!(el && el.__cxHandledAt && (Date.now() - el.__cxHandledAt < 60000));
  }

  function hasHandledOrSubmittedDescendant(win, root) {
    if (!root || !root.children) return false;
    const stack = Array.from(root.children);
    let visited = 0;
    while (stack.length && visited < 400) {
      const node = stack.pop();
      visited++;
      if (!node) continue;
      if (wasHandledRecently(node) || wasRootSubmitted(win, node)) return true;
      if (node.children && node.children.length) {
        for (let i = 0; i < node.children.length; i++) stack.push(node.children[i]);
      }
    }
    return false;
  }

  // 检查自身、任意祖先或任意后代是否已被处理/提交，阻断冷却期内选择器降级到外层容器重交
  function isRootBlockedByHistory(win, el) {
    if (!el) return true;
    if (wasHandledRecently(el) || wasRootSubmitted(win, el)) return true;
    let anc = el.parentElement;
    while (anc) {
      if (wasHandledRecently(anc) || wasRootSubmitted(win, anc)) return true;
      anc = anc.parentElement;
    }
    if (hasHandledOrSubmittedDescendant(win, el)) return true;
    return false;
  }

  // 跨入口（tryPopupQuiz / topLevelQuiz）统一互斥锁，防止并发重复作答与双交
  let activeQuizLock = false;

  async function tryPopupQuiz(wins, player, taskState) {
    if (activeQuizLock) return false;
    if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;
    activeQuizLock = true;
    try {
      const uniqueWins = Array.from(new Set((wins || []).filter((w) => w && w.document)));
      for (const win of uniqueWins) {
        if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;
        let container = null;
        for (const sel of QUIZ_SELECTORS) {
          let els;
          try { els = win.document.querySelectorAll(sel); } catch (e) { continue; }
          for (const el of els) {
            if (!isVisible(el)) continue;
            const normRoot = normalizeQuizRoot(el);
            if (!normRoot || isRootBlockedByHistory(win, normRoot)) continue;
            container = normRoot;
            break;
          }
          if (container) break;
        }
        if (!container) container = heuristicFindQuiz(win);
        if (!container || isRootBlockedByHistory(win, container)) continue;

        if (!CONFIG.autoWork) {
          container.__cxHandledAt = Date.now();
          log('检测到弹题，但自动答题已关闭，不自动作答/提交（请手动处理）', 'warn');
          return true;
        }
        container.__cxHandledAt = Date.now();
        notifyQuizActivity();

        // 若弹题内存在字体加密，先尝试解密；仍残留则禁止自动提交
        let hasUnresolvedEncryption = false;
        if (container.querySelector && container.querySelector('.font-cxsecret')) {
          log('🔐 弹题检测到字体加密，正在尝试解密...', 'warn');
          await decodeFont(win);
          if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;
          if (container.querySelector('.font-cxsecret')) {
            hasUnresolvedEncryption = true;
          }
        }

        // 检查容器内是否包含多个子题目（并过滤嵌套 .TiMu > .TiMu 避免重复计数）
        const subItems = Array.from(container.querySelectorAll('.TiMu, .questionLi')).filter((n) => isVisible(n));
        const containerIsQuestion = container.matches && container.matches('.TiMu, .questionLi');
        const questionItems = containerIsQuestion ? [container].concat(subItems) : subItems;
        const targets = questionItems.length ? filterOuterElements(questionItems) : [container];
        const totalCount = targets.length;
        let parsedCount = 0;
        let answeredCount = 0;
        let unknownTypeCount = 0;
        let unverifiedCount = 0;
        let subjectiveCount = 0;
        let confidenceSum = 0;
        const problematicItems = [];

        if (hasUnresolvedEncryption) {
          problematicItems.push(buildReviewPayload(null, [], 0, 'unresolved_font_encryption', container));
        } else {
          for (const itemEl of targets) {
            if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;
            let q = extractQuizQuestion(itemEl, win);
            const fromHeuristic = !q || !q.question;
            if (fromHeuristic) q = extractHeuristicQuestion(itemEl);
            if (!q || !q.question) {
              log('⚠ 发现疑似弹题但无法解析题目,已记录 DOM', 'warn');
              log('DOM: ' + String(itemEl.outerHTML).slice(0, 1500), 'info');
              problematicItems.push(buildReviewPayload(null, [], 0, 'unparsed', itemEl));
              continue;
            }
            parsedCount++;
            const typeStr = String(q.type);
            if (!SUPPORTED_QUESTION_TYPES.has(typeStr)) {
              unknownTypeCount++;
              log(`⚠ 弹题为未知题型(${q.type})，跳过自动作答并禁止提交`, 'warn');
              problematicItems.push(buildReviewPayload(q, [], 0, 'unknown_question_type', itemEl));
              continue;
            }
            const isSubj = SUBJECTIVE_QUESTION_TYPES.has(typeStr);
            if (isSubj) subjectiveCount++;
            if (!itemEl.__cxDomLogged) {
              itemEl.__cxDomLogged = true;
              log('DOM侦察: ' + String(itemEl.outerHTML).slice(0, 1500), 'info');
            }
            log(`❓ 检测到视频弹题${fromHeuristic ? '(启发式)' : ''}: ${q.question.slice(0, 40)}...`, 'warn');
            await sleepCancelable(0.2, activeCtrl, () => !!(taskState && taskState.cancelled));
            if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;
            const answers = await getAnswers(q);
            if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;
            const qConf = (answers && typeof answers.confidence === 'number' && Number.isFinite(answers.confidence))
              ? Math.max(0, Math.min(1, answers.confidence))
              : 0;
            if (qConf < CONFIG.minAccuracy) {
              unverifiedCount++;
              problematicItems.push(buildReviewPayload(q, answers, qConf, isSubj ? 'contains_subjective' : 'low_confidence', itemEl));
              log(`弹题置信 ${Math.round(qConf * 100)}% 低于门槛 ${Math.round(CONFIG.minAccuracy * 100)}%，不自动作答/提交`, 'warn');
              continue;
            }
            const writeCtx = {};
            const filled = fromHeuristic
              ? setHeuristicAnswer(answers, q, itemEl, writeCtx)
              : setQuizAnswer(answers, q, itemEl, win, writeCtx);
            const verify = filled
              ? verifyQuestionAnswer(q, itemEl, answers, win, writeCtx)
              : { verified: false, reason: 'fill_failed' };
            recordQuestion(q, answers);
            if (verify.verified) {
              answeredCount++;
              confidenceSum += qConf;
              maybeCacheVerifiedObjectiveAnswer(q, answers, qConf, verify, hasUnresolvedEncryption, writeCtx);
              if (isSubj) {
                problematicItems.push(buildReviewPayload(q, answers, qConf, 'contains_subjective', itemEl));
              }
            } else {
              unverifiedCount++;
              problematicItems.push(buildReviewPayload(q, answers, qConf, isSubj ? 'contains_subjective' : 'unverified', itemEl));
              log(`弹题作答验证未通过(${verify.reason})，禁止自动提交`, 'warn');
            }
          }
        }

        if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;

        const fp = computeQuizFingerprint(container);
        const decision = evaluateAutoSubmit({
          entryType: 'popup',
          totalCount,
          parsedCount,
          answeredCount,
          confidenceSum,
          hasUnresolvedEncryption,
          unknownTypeCount,
          unverifiedCount,
          subjectiveCount
        }, CONFIG, { win, root: container, ctrl: activeCtrl, fingerprint: fp });

        if (!decision.allowSubmit) {
          reportReviewItems(problematicItems);
          log(`弹题未自动提交：${decision.message}`, 'warn');
          return true;
        }

        log(`弹题已验证作答（置信 ${Math.round(decision.accuracy * 100)}%），准备提交`, 'ok');
        await sleepCancelable(0.3, activeCtrl, () => !!(taskState && taskState.cancelled));
        if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;
        const submitStatus = {};
        const submitted = await executeApprovedSubmit(win, container, decision, {
          scopeOnly: true,
          confirmAfterSubmit: true,
          waitAfterSubmitSec: 0.2,
          taskState,
          outStatus: submitStatus
        });
        if (!isCtrlAlive() || (taskState && taskState.cancelled)) return false;
        if (submitted) {
          // 提交完成后，优先点弹窗内“继续学习”；仅当不存在待确认弹窗时才点关闭
          if (!clickContinueButton(win, container, { scopeOnly: true })) {
            const hasPendingConfirm = !!findActionButton(win, container, {
              exactTexts: ['确定', '确认', '好的'],
              scopeOnly: true
            });
            if (submitStatus.confirmed || !hasPendingConfirm) {
              clickCloseButton(win, container, { scopeOnly: true });
            }
          }
          try { if (player && !GUARD_PAUSED) player.play(); } catch (e) { /* ignore */ }
        } else if (!submitStatus.rejectedByGuard && isCtrlAlive() && !PAUSED && !GUARD_PAUSED && CONFIG.autoSubmit === true) {
          // 某些弹题提交按钮本身文案为“继续学习”时，仅在未因守卫拒绝且上下文仍有效时允许点击继续
          if (clickContinueButton(win, container, { scopeOnly: true })) {
            markRootSubmitted(win, container, fp);
            try { if (player && !GUARD_PAUSED) player.play(); } catch (e) { /* ignore */ }
          } else {
            log('弹题未找到提交入口，请手动处理', 'warn');
          }
        }
        return true;
      }
      return false;
    } finally {
      activeQuizLock = false;
    }
  }

  /* ==================== 每日刷课时长统计(纪律) ==================== */
  function getTodayStats() {
    try {
      const s = (typeof GM_getValue !== 'undefined')
        ? GM_getValue('cxDaily', null)
        : JSON.parse(localStorage.getItem('cxDaily') || 'null');
      const today = new Date().toDateString();
      if (s && s.date === today) return s;
      return { date: today, minutes: 0 };
    } catch (e) { return { date: new Date().toDateString(), minutes: 0 }; }
  }
  function saveTodayStats(s) {
    try {
      if (typeof GM_setValue !== 'undefined') GM_setValue('cxDaily', s);
      else localStorage.setItem('cxDaily', JSON.stringify(s));
    } catch (e) { /* ignore */ }
  }
  let dailyLimitReached = false;

  /* ==================== 任务点处理 ==================== */
  async function videoTask(iframe, outerWin) {
    // 每日时长上限检查
    if (CONFIG.dailyLimitMinutes > 0) {
      const st = getTodayStats();
      if (st.minutes >= CONFIG.dailyLimitMinutes) {
        dailyLimitReached = true;
        log(`⏹ 今日刷课已达上限 ${CONFIG.dailyLimitMinutes} 分钟,自动停止(明天自动恢复)`, 'warn');
        return;
      }
      log(`⏱ 今日已刷约 ${st.minutes} 分钟 / 上限 ${CONFIG.dailyLimitMinutes} 分钟`);
    }
    await waitIframeLoaded(iframe);
    const win = iframe.contentWindow;
    await waitElementLoaded(win, ruleStr('videoPlayerSelector', '#video_html5_api'), 90000);
    let player = null;
    try { player = win.videojs(ruleStr('videoPlayerId', 'video_html5_api')); } catch (e) { /* ignore */ }
    if (!player) { log('无法获取播放器对象,跳过', 'err'); return; }
    try { player.muted(true); } catch (e) { /* ignore */ }
    try { player.playbackRate(CONFIG.speed); } catch (e) { /* ignore */ }
    activeVideoPlayer = player;
    if (GUARD_PAUSED) {
      try { if (typeof player.pause === 'function') player.pause(); } catch (e) { /* ignore */ }
    } else {
      try { player.play(); } catch (e) { /* ignore */ }
    }
    log(`▶ 开始播放视频(静音, ${CONFIG.speed}x 原速)`, 'ok');
    const ctrl = activeCtrl;
    await new Promise((resolve) => {
      let finished = false;
      let timer = null;
      let progressTimer = null;
      let quizBusy = false;
      let consecutiveErrors = 0;
      const taskState = { cancelled: false };
      const onEnded = () => {
        if (finished || !isCtrlAlive(ctrl)) return;
        log('视频播放结束', 'ok');
        finish();
      };
      const finish = () => {
        if (finished) return;
        finished = true;
        taskState.cancelled = true;
        if (activeVideoPlayer === player) activeVideoPlayer = null;
        if (timer !== null) { try { clearInterval(timer); } catch (e) {} timer = null; }
        if (progressTimer !== null) { try { clearInterval(progressTimer); } catch (e) {} progressTimer = null; }
        try { if (typeof player.off === 'function') player.off('ended', onEnded); } catch (e) {}
        resolve();
      };
      if (ctrl && typeof ctrl.addCleanup === 'function') {
        ctrl.addCleanup(finish);
      }
      timer = setInterval(async () => {
        if (finished || !isCtrlAlive(ctrl)) { finish(); return; }
        if (!isNodeConnected(iframe)) {
          log('视频 iframe 已脱离文档，提前结束等待', 'warn');
          finish();
          return;
        }
        if (detectCaptchaOnPage([window, outerWin, win])) {
          try { if (typeof player.pause === 'function') player.pause(); } catch (e) { /* ignore */ }
          return;
        }
        if (GUARD_PAUSED) {
          try {
            if (typeof player.paused === 'function' && !player.paused() && typeof player.pause === 'function') {
              player.pause();
            }
          } catch (e) { /* ignore */ }
          consecutiveErrors = 0;
          return;
        }
        if (quizBusy) return;
        quizBusy = true;
        try {
          if (player.paused()) {
            // 暂停 = 大概率是弹题,先在三个窗口里找题目(播放器iframe/章节iframe/顶层)
            await tryPopupQuiz([win, outerWin, window], player, taskState);
          }
          if (finished || !isCtrlAlive(ctrl)) { finish(); return; }
          if (typeof win.isUnFinishJob === 'function' && !win.isUnFinishJob()) {
            log('学习通报告本任务点已完成', 'ok');
            finish();
            return;
          }
          if (!GUARD_PAUSED && player.paused()) {
            try { player.play(); } catch (e) { /* ignore */ }
          }
          consecutiveErrors = 0;
        } catch (e) {
          consecutiveErrors++;
          if (consecutiveErrors >= 5) {
            log('视频播放器连续异常，退出等待防止卡死', 'warn');
            finish();
            return;
          }
        } finally {
          quizBusy = false;
        }
      }, 2000);
      // [StudyWhale] 向安卓宿主上报视频进度（秒），用于状态栏通知
      const reportProgress = () => {
        if (finished || !isCtrlAlive(ctrl)) { finish(); return; }
        try {
          const curSec = Math.round(player.currentTime() || 0);
          const durSec = Math.round(player.duration() || 0);
          const isPaused = !!player.paused();
          if (typeof window !== 'undefined' && window.__cxBridge && typeof window.__cxBridge.progress === 'function') {
            window.__cxBridge.progress(curSec, durSec, isPaused);
          } else if (typeof AndroidBridge !== 'undefined' && AndroidBridge.studyProgress) {
            AndroidBridge.studyProgress(curSec, durSec, isPaused);
          }
        } catch (e) {}
      };
      reportProgress();
      progressTimer = setInterval(reportProgress, 1000);
      try { player.on('ended', onEnded); } catch (e) { /* ignore */ }
    });
    // 累加今日刷课时长(按视频实际时长折算)
    try {
      const dur = typeof player.duration === 'function' ? player.duration() : 0;
      if (dur > 0) {
        const st = getTodayStats();
        st.minutes += Math.round(dur / 60);
        saveTodayStats(st);
        log(`⏱ 今日累计刷课约 ${st.minutes} 分钟`, 'info');
      }
    } catch (e) { /* ignore */ }
    log('✓ 视频任务完成');
  }

  async function audioTask(iframe) {
    await waitIframeLoaded(iframe);
    const win = iframe.contentWindow;
    await waitElementLoaded(win, ruleStr('audioPlayerSelector', '#audio_html5_api'), 90000);
    const audio = win.document.getElementById(ruleStr('audioPlayerId', 'audio_html5_api'));
    audio.muted = true;
    audio.volume = 0;
    activeAudioEl = audio;
    if (GUARD_PAUSED) {
      try { if (typeof audio.pause === 'function') audio.pause(); } catch (e) { /* ignore */ }
    } else {
      try { audio.play().catch(() => { /* 首次可能需要用户点击页面 */ }); } catch (e) { /* ignore */ }
    }
    log('♪ 开始播放音频(静音)', 'ok');
    const ctrl = activeCtrl;
    await new Promise((resolve) => {
      let finished = false;
      let timer = null;
      let consecutiveErrors = 0;
      const onEnded = () => finish();
      const finish = () => {
        if (finished) return;
        finished = true;
        if (activeAudioEl === audio) activeAudioEl = null;
        if (timer !== null) { try { clearInterval(timer); } catch (e) {} timer = null; }
        try { if (typeof audio.removeEventListener === 'function') audio.removeEventListener('ended', onEnded); } catch (e) {}
        resolve();
      };
      if (ctrl && typeof ctrl.addCleanup === 'function') {
        ctrl.addCleanup(finish);
      }
      timer = setInterval(() => {
        if (finished || !isCtrlAlive(ctrl)) { finish(); return; }
        if (!isNodeConnected(iframe)) { finish(); return; }
        try {
          if (audio.ended) { finish(); return; }
          if (GUARD_PAUSED) {
            if (!audio.paused && typeof audio.pause === 'function') {
              try { audio.pause(); } catch (e) { /* ignore */ }
            }
            consecutiveErrors = 0;
            return;
          }
          if (audio.paused) { try { audio.play().catch(() => { /* ignore */ }); } catch (e) { /* ignore */ } }
          consecutiveErrors = 0;
        } catch (e) {
          consecutiveErrors++;
          if (consecutiveErrors >= 5) finish();
        }
      }, 2000);
      audio.addEventListener('ended', onEnded);
    });
    log('✓ 音频任务完成');
  }

  async function pdfTask(iframe) {
    await waitIframeLoaded(iframe);
    if (!isCtrlAlive()) return;
    const win = iframe.contentWindow;
    try {
      const pan = win.document.querySelector('#panView');
      if (pan && pan.contentWindow) {
        const pw = pan.contentWindow;
        pw.scrollTo(0, pw.document.body.scrollHeight);
        await sleepCancelable(1, activeCtrl);
        if (!isCtrlAlive()) return;
        pw.scrollTo(0, pw.document.body.scrollHeight);
      } else {
        win.scrollTo(0, win.document.body.scrollHeight);
      }
    } catch (e) { /* ignore */ }
    await sleepCancelable(1, activeCtrl);
    if (!isCtrlAlive()) return;
    log('✓ 文档任务处理完成');
  }

  // 图片任务点:没有视频,打开后"看完"图片即完成(停留 + 轻微滚动模拟查看)
  async function imageTask(iframe) {
    await waitIframeLoaded(iframe);
    if (!isCtrlAlive()) return;
    const win = iframe.contentWindow;
    try {
      win.scrollTo(0, win.document.body.scrollHeight);
      await sleepCancelable(0.5, activeCtrl);
      if (!isCtrlAlive()) return;
      win.scrollTo(0, 0);
    } catch (e) { /* ignore */ }
    log('🖼 图片任务:已打开并停留查看...', 'ok');
    const staySec = Math.floor(Math.random() * 4) + 5;
    await sleepCancelable(staySec, activeCtrl);
    if (!isCtrlAlive()) return;
    log('✓ 图片任务处理完成');
  }

  async function workTask(iframe) {
    if (!CONFIG.autoWork) { log('自动答题已关闭，跳过章节测验', 'warn'); return; }
    await waitIframeLoaded(iframe);
    const outerWin = iframe.contentWindow;
    let innerIframe = null;
    try { innerIframe = outerWin.document.querySelector('iframe'); } catch (e) { /* ignore */ }
    if (!innerIframe) { log('测验内层 iframe 未找到,跳过', 'warn'); return; }
    await waitIframeLoaded(innerIframe);
    const win = innerIframe.contentWindow;
    if (!win || !win.document) return;
    // 防重入/防重复提交守卫
    if (win.__cxWorkState === 'running' || win.__cxWorkState === 'done') {
      log('该测验窗口正在处理或已完成，跳过重复处理', 'info');
      return;
    }
    win.__cxWorkState = 'running';
    try {
      await waitElementLoaded(win, '.TiMu, .questionLi', 30000);
      // 双结构:老版章节测验(.TiMu)/ 新版内嵌作业(.questionLi,如 doHomeWorkNew)，过滤嵌套 .TiMu > .TiMu
      let els = filterOuterElements(Array.from(win.document.querySelectorAll('.TiMu')));
      let workStyle = false;
      if (!els.length) {
        els = filterOuterElements(Array.from(win.document.querySelectorAll('.questionLi')));
        workStyle = true;
      }
      if (!els.length) { log('未找到题目', 'warn'); return; }
      notifyQuizActivity();

      let hasUnresolvedEncryption = false;
      if (win.document.querySelector('.font-cxsecret')) {
        log('🔐 测验检测到字体加密,正在自动解密...', 'warn');
        await decodeFont(win);
        if (win.document.querySelector('.font-cxsecret')) {
          hasUnresolvedEncryption = true;
        }
      }

      const totalCount = els.length;
      let parsedCount = 0;
      let answeredCount = 0;
      let unknownTypeCount = 0;
      let unverifiedCount = 0;
      let subjectiveCount = 0;
      let confidenceSum = 0;
      const problematicItems = [];

      if (hasUnresolvedEncryption) {
        problematicItems.push(buildReviewPayload(null, [], 0, 'unresolved_font_encryption', win.document.body));
      } else {
        log(`📝 章节测验${workStyle ? '(作业结构)' : ''},共 ${totalCount} 题`, 'ok');
        for (let i = 0; i < els.length; i++) {
          if (!isCtrlAlive() || PAUSED || GUARD_PAUSED) return;
          const el = els[i];
          const q = workStyle ? extractWorkQuestion(el, win) : extractQuizQuestion(el, win);
          if (!q) {
            log(`第 ${i + 1}/${totalCount} 题 ✗ 解析失败`, 'warn');
            problematicItems.push(buildReviewPayload(null, [], 0, 'unparsed', el));
            continue;
          }
          parsedCount++;
          const typeStr = String(q.type);
          if (!SUPPORTED_QUESTION_TYPES.has(typeStr)) {
            unknownTypeCount++;
            log(`第 ${i + 1}/${totalCount} 题 ✗ 未知题型(${q.type})，跳过作答`, 'warn');
            problematicItems.push(buildReviewPayload(q, [], 0, 'unknown_question_type', el));
            continue;
          }
          const isSubj = SUBJECTIVE_QUESTION_TYPES.has(typeStr);
          if (isSubj) subjectiveCount++;
          const waitSec = Math.floor(Math.random() * (CONFIG.answerIntervalMax - CONFIG.answerIntervalMin + 1)) + CONFIG.answerIntervalMin;
          await sleepCancelable(waitSec, activeCtrl, () => PAUSED || GUARD_PAUSED);
          if (!isCtrlAlive() || PAUSED || GUARD_PAUSED) return;
          const answers = await getAnswers(q);
          if (!isCtrlAlive() || PAUSED || GUARD_PAUSED) return;
          const qConf = (answers && typeof answers.confidence === 'number' && Number.isFinite(answers.confidence))
            ? Math.max(0, Math.min(1, answers.confidence))
            : 0;
          const writeCtx = {};
          const filled = setQuizAnswer(answers, q, el, win, writeCtx);
          const verify = filled
            ? verifyQuestionAnswer(q, el, answers, win, writeCtx)
            : { verified: false, reason: 'fill_failed' };
          recordQuestion(q, answers);  // 收集测验题进题库
          if (verify.verified) {
            answeredCount++;
            confidenceSum += qConf;
            maybeCacheVerifiedObjectiveAnswer(q, answers, qConf, verify, hasUnresolvedEncryption, writeCtx);
          } else {
            unverifiedCount++;
          }
          if (isSubj) {
            problematicItems.push(buildReviewPayload(q, answers, qConf, 'contains_subjective', el));
          } else if (!verify.verified) {
            problematicItems.push(buildReviewPayload(q, answers, qConf, 'unverified', el));
          } else if (qConf + 1e-9 < CONFIG.minAccuracy) {
            problematicItems.push(buildReviewPayload(q, answers, qConf, 'low_confidence', el));
          }
          log(
            `第 ${i + 1}/${totalCount} 题(类型 ${q.type}) ${verify.verified ? '✓ 已作答并验证' : `✗ 未通过验证(${verify.reason})`} · 置信 ${Math.round(qConf * 100)}%`,
            verify.verified ? 'ok' : 'warn'
          );
        }
      }

      const workRoot = win.document.body || win.document.documentElement;
      const workFp = computeQuizFingerprint(workRoot);
      const decision = evaluateAutoSubmit({
        entryType: 'work',
        totalCount,
        parsedCount,
        answeredCount,
        confidenceSum,
        hasUnresolvedEncryption,
        unknownTypeCount,
        unverifiedCount,
        subjectiveCount
      }, CONFIG, { win, root: workRoot, ctrl: activeCtrl, fingerprint: workFp });

      if (decision.allowSubmit) {
        const delaySec = Math.floor(Math.random() * (CONFIG.submitDelayMax - CONFIG.submitDelayMin + 1)) + CONFIG.submitDelayMin;
        await sleepCancelable(delaySec, activeCtrl);
        if (!isCtrlAlive()) return;
        log(`${decision.message}，正在提交...`, 'ok');
        const submitted = await executeApprovedSubmit(win, null, decision, {
          allowGlobalHooks: true,
          confirmAfterSubmit: true,
          waitAfterSubmitSec: 3
        });
        if (submitted) {
          win.__cxWorkState = 'done';
          log('已触发提交', 'ok');
        } else {
          log('未找到提交入口,请手动提交', 'warn');
        }
      } else {
        reportReviewItems(problematicItems);
        log(decision.message, 'warn');
        try { win.alert = () => {}; if (typeof win.noSubmit === 'function') win.noSubmit(); } catch (e) { /* ignore */ }
      }
    } finally {
      if (win.__cxWorkState === 'running') win.__cxWorkState = 'idle';
    }
  }

  async function homeworkTask() {
    initPanel();
    if (!CONFIG.autoWork) {
      log('自动答题已关闭，跳过作业页自动填写', 'warn');
      return;
    }
    if (window.__cxHomeworkState === 'running' || window.__cxHomeworkState === 'done') {
      log('当前作业页正在处理或已完成，跳过重复处理', 'info');
      return;
    }
    window.__cxHomeworkState = 'running';
    try {
      await waitElementLoaded(window, '.questionLi', 30000);
      const els = Array.from(document.querySelectorAll('.questionLi'));
      if (!els.length) { log('未找到作业题目', 'warn'); return; }
      notifyQuizActivity();

      let hasUnresolvedEncryption = false;
      if (window.document.querySelector('.font-cxsecret')) {
        log('🔐 作业检测到字体加密,正在自动解密...', 'warn');
        await decodeFont(window);
        if (window.document.querySelector('.font-cxsecret')) {
          hasUnresolvedEncryption = true;
        }
      }

      const totalCount = els.length;
      let parsedCount = 0;
      let answeredCount = 0;
      let unknownTypeCount = 0;
      let unverifiedCount = 0;
      let subjectiveCount = 0;
      let confidenceSum = 0;
      const homeworkReviewItems = [];

      if (hasUnresolvedEncryption) {
        log('⚠ 作业字体解密未成功，中止自动填写（避免写入乱码答案）', 'warn');
      } else {
        log(`📝 作业页,共 ${totalCount} 题(填写后不会自动交卷,请检查后手动提交)`, 'ok');
        for (let i = 0; i < els.length; i++) {
          if (!isCtrlAlive() || PAUSED || GUARD_PAUSED) return;
          const waitSec = Math.floor(Math.random() * (CONFIG.answerIntervalMax - CONFIG.answerIntervalMin + 1)) + CONFIG.answerIntervalMin;
          await sleepCancelable(waitSec, activeCtrl, () => PAUSED || GUARD_PAUSED);
          if (!isCtrlAlive() || PAUSED || GUARD_PAUSED) return;
          const q = extractWorkQuestion(els[i], window);
          if (!q) {
            log(`第 ${i + 1}/${totalCount} 题 ✗ 解析失败`, 'warn');
            continue;
          }
          parsedCount++;
          const typeStr = String(q.type);
          if (!SUPPORTED_QUESTION_TYPES.has(typeStr)) {
            unknownTypeCount++;
            log(`第 ${i + 1}/${totalCount} 题 ✗ 未知题型(${q.type})，跳过填写`, 'warn');
            homeworkReviewItems.push(buildReviewPayload(q, [], 0, 'unknown_question_type', els[i]));
            continue;
          }
          if (SUBJECTIVE_QUESTION_TYPES.has(typeStr)) subjectiveCount++;
          const answers = await getAnswers(q);
          if (!isCtrlAlive() || PAUSED || GUARD_PAUSED) return;
          const qConf = (answers && typeof answers.confidence === 'number' && Number.isFinite(answers.confidence))
            ? Math.max(0, Math.min(1, answers.confidence))
            : 0;
          const writeCtx = {};
          const filled = setQuizAnswer(answers, q, els[i], window, writeCtx);
          const verify = filled
            ? verifyQuestionAnswer(q, els[i], answers, window, writeCtx)
            : { verified: false, reason: 'fill_failed' };
          if (verify.verified) {
            answeredCount++;
            confidenceSum += qConf;
            maybeCacheVerifiedObjectiveAnswer(q, answers, qConf, verify, hasUnresolvedEncryption, writeCtx);
          } else {
            unverifiedCount++;
          }
          // 作业页永不自动交卷：所有已解析题目连同 AI 参考答案全部上报复核队列
          homeworkReviewItems.push(buildReviewPayload(q, answers, qConf, 'homework_manual_only', els[i]));
          const size = (answers || []).join('').length;
          log(
            `第 ${i + 1}/${totalCount} 题 ${verify.verified ? `✓ 已作答(回读校验通过, ${size} 字)` : `✗ 写入或回读验证失败(${verify.reason}, 收到 ${size} 字)`}`,
            verify.verified ? 'ok' : 'warn'
          );
        }
      }

      const decision = evaluateAutoSubmit({
        entryType: 'homework',
        totalCount,
        parsedCount,
        answeredCount,
        confidenceSum,
        hasUnresolvedEncryption,
        unknownTypeCount,
        unverifiedCount,
        subjectiveCount
      }, CONFIG);
      reportReviewItems(homeworkReviewItems);
      // 仅在解密未阻断且至少成功写入并验证 1 题时标记完成；全失败/未解密时恢复 idle 允许重试
      if (!hasUnresolvedEncryption && answeredCount > 0) {
        window.__cxHomeworkState = 'done';
      }
      log(`作业填写完成(${answeredCount}/${totalCount})，${decision.message}`);
    } finally {
      if (window.__cxHomeworkState === 'running') window.__cxHomeworkState = 'idle';
    }
  }

  /* ==================== 章节主循环 ==================== */
  let running = false;
  let lastIframeUrl = '';

  // 通用:按可见文本点击元素(tab/按钮)
  function clickByText(win, texts) {
    const nodes = win.document.querySelectorAll('button, a, div, span, li');
    for (const n of nodes) {
      const t = (n.textContent || '').trim();
      if (!t || t.length > 20) continue;
      for (const kw of texts) {
        if (t === kw || (t.includes(kw) && !n.querySelector('input'))) {
          try { n.click(); } catch (e) { /* ignore */ }
          return true;
        }
      }
    }
    return false;
  }

  // 切下一节:优先老版 .nextChapter,兜底新版"下一节"按钮
  function clickNextSection() {
    const next = document.querySelector(ruleStr('nextChapterSelector', '.nextChapter'));
    if (next) { try { next.click(); } catch (e) { /* ignore */ } return true; }
    const nextTexts = ['下一节'].concat(ruleList('extraNextTexts'));
    const nodes = Array.from(document.querySelectorAll('button, a, div, span'));
    for (const n of nodes) {
      if (nextTexts.indexOf((n.textContent || '').trim()) >= 0) {
        try { n.click(); } catch (e) { /* ignore */ }
        return true;
      }
    }
    return false;
  }

  // 顶层弹题/顶层测验处理（统一接入 evaluateAutoSubmit、跨入口互斥、去重与回读验证）
  async function topLevelQuiz() {
    if (!CONFIG.autoWork || PAUSED || dailyLimitReached || !isCtrlAlive()) return;
    if (activeQuizLock) return;
    activeQuizLock = true;
    try {
      const els = filterOuterElements(Array.from(document.querySelectorAll('.TiMu')).filter((el) => isVisible(el)));
      if (els.length) {
        // 仅作答尚未处理且未提交的新题，避免 1 道新题导致整页旧题被重复作答和双交
        const pendingEls = els.filter((el) => !isRootBlockedByHistory(window, el));
        if (!pendingEls.length) {
          log('顶层测验近期已处理，跳过重复作答', 'info');
          return;
        }
        pendingEls.forEach((el) => { el.__cxHandledAt = Date.now(); });
        notifyQuizActivity();

        let hasUnresolvedEncryption = false;
        if (document.querySelector('.font-cxsecret')) {
          log('🔐 顶层测验检测到字体加密，正在自动解密...', 'warn');
          await decodeFont(window);
          if (!isCtrlAlive()) return;
          if (document.querySelector('.font-cxsecret')) hasUnresolvedEncryption = true;
        }

        const totalCount = pendingEls.length;
        let parsedCount = 0;
        let answeredCount = 0;
        let unknownTypeCount = 0;
        let unverifiedCount = 0;
        let subjectiveCount = 0;
        let confidenceSum = 0;
        const problematicItems = [];

        if (hasUnresolvedEncryption) {
          problematicItems.push(buildReviewPayload(null, [], 0, 'unresolved_font_encryption', document.body));
        } else {
          log(`📝 检测到顶层测验(共 ${totalCount} 题)`, 'ok');
          for (let i = 0; i < pendingEls.length; i++) {
            if (!isCtrlAlive() || PAUSED) return;
            await randomSleep(CONFIG.answerIntervalMin, CONFIG.answerIntervalMax);
            const q = extractQuizQuestion(pendingEls[i], window);
            if (!q) {
              log(`第 ${i + 1}/${totalCount} 题 ✗ 解析失败`, 'warn');
              problematicItems.push(buildReviewPayload(null, [], 0, 'unparsed', pendingEls[i]));
              continue;
            }
            parsedCount++;
            const typeStr = String(q.type);
            if (!SUPPORTED_QUESTION_TYPES.has(typeStr)) {
              unknownTypeCount++;
              log(`第 ${i + 1}/${totalCount} 题 ✗ 未知题型(${q.type})，跳过作答`, 'warn');
              problematicItems.push(buildReviewPayload(q, [], 0, 'unknown_question_type', pendingEls[i]));
              continue;
            }
            const isSubj = SUBJECTIVE_QUESTION_TYPES.has(typeStr);
            if (isSubj) subjectiveCount++;
            const answers = await getAnswers(q);
            if (!isCtrlAlive() || PAUSED) return;
            const topConf = (answers && typeof answers.confidence === 'number' && Number.isFinite(answers.confidence))
              ? Math.max(0, Math.min(1, answers.confidence))
              : 0;
            if (topConf < CONFIG.minAccuracy) {
              unverifiedCount++;
              problematicItems.push(buildReviewPayload(q, answers, topConf, isSubj ? 'contains_subjective' : 'low_confidence', pendingEls[i]));
              log(`顶层测验第 ${i + 1} 题置信 ${Math.round(topConf * 100)}% 低于门槛 ${Math.round(CONFIG.minAccuracy * 100)}%，不自动作答`, 'warn');
              continue;
            }
            const writeCtx = {};
            const filled = setQuizAnswer(answers, q, pendingEls[i], window, writeCtx);
            const verify = filled
              ? verifyQuestionAnswer(q, pendingEls[i], answers, window, writeCtx)
              : { verified: false, reason: 'fill_failed' };
            if (verify.verified) {
              answeredCount++;
              confidenceSum += topConf;
              maybeCacheVerifiedObjectiveAnswer(q, answers, topConf, verify, hasUnresolvedEncryption, writeCtx);
              if (isSubj) {
                problematicItems.push(buildReviewPayload(q, answers, topConf, 'contains_subjective', pendingEls[i]));
              }
            } else {
              unverifiedCount++;
              problematicItems.push(buildReviewPayload(q, answers, topConf, isSubj ? 'contains_subjective' : 'unverified', pendingEls[i]));
            }
            log(`第 ${i + 1}/${totalCount} 题 ${verify.verified ? '✓ 已作答并验证' : `✗ 未通过验证(${verify.reason})`}`, verify.verified ? 'ok' : 'warn');
          }
        }

        const topRoot = pendingEls.length === 1 ? normalizeQuizRoot(pendingEls[0]) : (document.body || document.documentElement);
        const topFp = computeQuizFingerprint(topRoot);
        const decision = evaluateAutoSubmit({
          entryType: 'topLevel',
          totalCount,
          parsedCount,
          answeredCount,
          confidenceSum,
          hasUnresolvedEncryption,
          unknownTypeCount,
          unverifiedCount,
          subjectiveCount
        }, CONFIG, { win: window, root: topRoot, ctrl: activeCtrl, fingerprint: topFp });

        if (decision.allowSubmit) {
          const submitted = await executeApprovedSubmit(window, null, decision, {
            allowGlobalHooks: false,
            confirmAfterSubmit: true,
            waitAfterSubmitSec: 0.3
          });
          if (submitted) {
            pendingEls.forEach((el) => markRootSubmitted(window, el, computeQuizFingerprint(el)));
          }
          log(submitted ? `顶层测验已自动提交(${answeredCount}/${totalCount})` : `顶层测验作答完成(${answeredCount}/${totalCount}),未找到提交按钮请留意`, 'ok');
        } else {
          reportReviewItems(problematicItems);
          log(`顶层测验未自动提交(${answeredCount}/${totalCount})：${decision.message}`, 'warn');
        }
        return;
      }

      const container = heuristicFindQuiz(window);
      if (container && !isRootBlockedByHistory(window, container)) {
        container.__cxHandledAt = Date.now();
        notifyQuizActivity();
        let hasUnresolvedEncryption = false;
        if (container.querySelector && container.querySelector('.font-cxsecret')) {
          log('🔐 顶层弹题检测到字体加密，正在尝试解密...', 'warn');
          await decodeFont(window);
          if (!isCtrlAlive()) return;
          if (container.querySelector('.font-cxsecret')) hasUnresolvedEncryption = true;
        }
        let parsedCount = 0;
        let answeredCount = 0;
        let unknownTypeCount = 0;
        let unverifiedCount = 0;
        let subjectiveCount = 0;
        let confidenceSum = 0;
        const problematicItems = [];

        if (hasUnresolvedEncryption) {
          problematicItems.push(buildReviewPayload(null, [], 0, 'unresolved_font_encryption', container));
        } else {
          const q = extractHeuristicQuestion(container);
          if (q && q.question) {
            parsedCount = 1;
            const typeStr = String(q.type);
            if (!SUPPORTED_QUESTION_TYPES.has(typeStr)) {
              unknownTypeCount = 1;
              problematicItems.push(buildReviewPayload(q, [], 0, 'unknown_question_type', container));
            } else {
              const isSubj = SUBJECTIVE_QUESTION_TYPES.has(typeStr);
              if (isSubj) subjectiveCount = 1;
              log(`❓ 检测到顶层弹题: ${q.question.slice(0, 40)}...`, 'warn');
              const answers = await getAnswers(q);
              if (!isCtrlAlive() || PAUSED) return;
              const topConf = (answers && typeof answers.confidence === 'number' && Number.isFinite(answers.confidence))
                ? Math.max(0, Math.min(1, answers.confidence))
                : 0;
              if (topConf >= CONFIG.minAccuracy) {
                const writeCtx = {};
                const filled = setHeuristicAnswer(answers, q, container, writeCtx);
                const verify = filled
                  ? verifyQuestionAnswer(q, container, answers, window, writeCtx)
                  : { verified: false, reason: 'fill_failed' };
                if (verify.verified) {
                  answeredCount = 1;
                  confidenceSum = topConf;
                  maybeCacheVerifiedObjectiveAnswer(q, answers, topConf, verify, hasUnresolvedEncryption, writeCtx);
                  if (isSubj) {
                    problematicItems.push(buildReviewPayload(q, answers, topConf, 'contains_subjective', container));
                  }
                  log('顶层弹题已作答并验证', 'ok');
                } else {
                  unverifiedCount = 1;
                  problematicItems.push(buildReviewPayload(q, answers, topConf, isSubj ? 'contains_subjective' : 'unverified', container));
                  log(`顶层弹题作答验证未通过(${verify.reason})`, 'warn');
                }
              } else {
                unverifiedCount = 1;
                problematicItems.push(buildReviewPayload(q, answers, topConf, isSubj ? 'contains_subjective' : 'low_confidence', container));
                log(`顶层弹题置信 ${Math.round(topConf * 100)}% 低于门槛 ${Math.round(CONFIG.minAccuracy * 100)}%，不自动作答/提交`, 'warn');
              }
            }
          } else {
            problematicItems.push(buildReviewPayload(null, [], 0, 'unparsed', container));
          }
        }

        const fp = computeQuizFingerprint(container);
        const decision = evaluateAutoSubmit({
          entryType: 'topLevel',
          totalCount: 1,
          parsedCount,
          answeredCount,
          confidenceSum,
          hasUnresolvedEncryption,
          unknownTypeCount,
          unverifiedCount,
          subjectiveCount
        }, CONFIG, { win: window, root: container, ctrl: activeCtrl, fingerprint: fp });

        if (decision.allowSubmit) {
          await sleepCancelable(0.3, activeCtrl);
          if (!isCtrlAlive()) return;
          const submitStatus = {};
          const submitted = await executeApprovedSubmit(window, container, decision, {
            scopeOnly: true,
            confirmAfterSubmit: true,
            waitAfterSubmitSec: 0.2,
            outStatus: submitStatus
          });
          if (submitted) {
            if (!clickContinueButton(window, container, { scopeOnly: true })) {
              const hasPendingConfirm = !!findActionButton(window, container, {
                exactTexts: ['确定', '确认', '好的'],
                scopeOnly: true
              });
              if (submitStatus.confirmed || !hasPendingConfirm) {
                clickCloseButton(window, container, { scopeOnly: true });
              }
            }
          } else if (!submitStatus.rejectedByGuard && isCtrlAlive() && !PAUSED && !GUARD_PAUSED && CONFIG.autoSubmit === true) {
            if (clickContinueButton(window, container, { scopeOnly: true })) {
              markRootSubmitted(window, container, fp);
            }
          }
        } else {
          reportReviewItems(problematicItems);
          log(`顶层弹题未自动提交：${decision.message}`, 'warn');
        }
      }
    } finally {
      activeQuizLock = false;
    }
  }

  // 新版知识卡片循环(2025-2026 knowledge/cards 结构:卡片内嵌视频/图片/检测模块,顶层切节)
  async function newChapterLoop(cardsWin) {
    const shouldStop = () => {
      if (PAUSED || GUARD_PAUSED) { lastIframeUrl = ''; return true; }
      return dailyLimitReached || !isCtrlAlive();
    };
    if (shouldStop()) return;
    log('🧭 检测到新版知识卡片结构,启用新适配', 'ok');
    const limitHit = () => {
      try {
        const txt = String(document.body ? document.body.textContent : '') + ' ' + String(cardsWin.document.body ? cardsWin.document.body.textContent : '');
        return txt.includes('今日视频任务点完成数已达上限');
      } catch (e) { return false; }
    };
    if (limitHit()) {
      log('⏹ 平台提示:今日视频任务点已达上限,跳过视频任务(明天恢复),只处理学习检测', 'warn');
    }
    // 0) 顶层题目(新版弹题/判断题直接渲染在顶层 document)
    try { await topLevelQuiz(); } catch (e) { log('顶层题目处理异常: ' + e.message, 'err'); }
    if (shouldStop()) return;
    // 1) 学习检测:点击 tab → 等 work iframe → 做题;若无 work iframe 则尝试顶层题目
    if (CONFIG.autoWork) {
      const tabClicked = clickByText(cardsWin, ['学习检测', '学习测验']);
      if (tabClicked) {
        await sleepCancelable(2, activeCtrl);
        if (shouldStop()) return;
        let workFrame = null;
        for (let i = 0; i < 20 && !workFrame; i++) {
          if (shouldStop()) return;
          const fs = Array.from(cardsWin.document.querySelectorAll('iframe'));
          workFrame = fs.find((f) => /\/ananas\/modules\/work\//.test(String(f.src || ''))) || null;
          if (!workFrame) await sleepCancelable(1, activeCtrl);
        }
        if (shouldStop()) return;
        try {
          if (workFrame) {
            await workTask(workFrame);
            log('✓ 学习检测完成', 'ok');
          } else {
            log('学习检测 tab 已点,但未找到 work iframe,尝试顶层题目', 'warn');
            await topLevelQuiz();
          }
        } catch (e) {
          log('学习检测处理异常: ' + e.message, 'err');
        }
      }
    }
    if (shouldStop()) return;
    // 2) 视频任务(平台未限流时)
    if (!limitHit()) {
      let videoFrame = null;
      for (let i = 0; i < 20 && !videoFrame; i++) {
        if (shouldStop()) return;
        const fs = Array.from(cardsWin.document.querySelectorAll('iframe'));
        videoFrame = fs.find((f) => /\/ananas\/modules\/video\//.test(String(f.src || ''))) || null;
        if (!videoFrame) await sleepCancelable(1, activeCtrl);
      }
      if (shouldStop()) return;
      if (videoFrame && CONFIG.autoVideo) {
        try { await videoTask(videoFrame, cardsWin); } catch (e) { log('视频任务处理异常: ' + e.message, 'err'); }
      }
    }
    if (shouldStop()) return;
    // 3) 图片任务
    {
      const fs = Array.from(cardsWin.document.querySelectorAll('iframe'));
      const imgFrame = fs.find((f) => /\/ananas\/modules\/(img|image|picture)\//.test(String(f.src || '')));
      if (imgFrame && !shouldStop()) {
        try { await imageTask(imgFrame); } catch (e) { log('图片任务处理异常: ' + e.message, 'err'); }
      }
    }
    if (shouldStop()) return;
    // 3.5) PDF/文档任务(纯 PDF 单模块卡片,如 3.8 节)
    {
      const fs = Array.from(cardsWin.document.querySelectorAll('iframe'));
      const pdfFrame = fs.find((f) => /\/ananas\/modules\/pdf\//.test(String(f.src || '')));
      if (pdfFrame && !shouldStop()) {
        try { await pdfTask(pdfFrame); } catch (e) { log('文档任务处理异常: ' + e.message, 'err'); }
      }
    }
    if (shouldStop()) return;
    // 4) 切下一节
    await sleepCancelable(0.3, activeCtrl);
    if (shouldStop()) return;
    finishChapterOrJumpNext('tasks_done');
  }

  // [StudyWhale] 尽量找到章节 iframe：常见 id、src 特征、最后退化为面积最大的 iframe
  function findChapterFrame() {
    const selectors = [ruleStr('chapterFrameSelector', '#iframe'), '#iframe', 'iframe#iframe',
      'iframe[src*="knowledge/cards"]', 'iframe[src*="studentstudy"]', 'iframe[src*="/ananas/"]'];
    for (const sel of selectors) {
      try {
        const list = Array.from(document.querySelectorAll(sel));
        for (const f of list) {
          if (f && f.contentWindow) return f;
        }
      } catch (e) { /* ignore */ }
    }
    try {
      const list = Array.from(document.querySelectorAll('iframe'));
      let best = null, bestArea = 0;
      for (const f of list) {
        const r = f.getBoundingClientRect();
        const area = Math.max(0, r.width) * Math.max(0, r.height);
        if (area > bestArea && f.contentWindow) { bestArea = area; best = f; }
      }
      if (best) return best;
    } catch (e) { /* ignore */ }
    return null;
  }

  function describePageForDiagnostics() {
    try {
      const frames = Array.from(document.querySelectorAll('iframe')).map((f) => ({
        id: f.id || '', src: String(f.src || f.getAttribute('data') || '').slice(0, 70)
      }));
      return JSON.stringify({
        path: location.pathname, title: String(document.title || '').slice(0, 30),
        iframeCount: frames.length, iframes: frames.slice(0, 3),
        icons: document.querySelectorAll('.ans-job-icon').length,
        text: (document.body && document.body.innerText ? document.body.innerText : '').replace(/\s+/g, ' ').slice(0, 70)
      });
    } catch (e) { return 'diag error: ' + e.message; }
  }

  async function chapterLoop(preFrame, topLevel) {
    let cardsIframe = preFrame || null;
    if (!cardsIframe && !topLevel) {
      const deadline = Date.now() + 30000;
      while (!cardsIframe && Date.now() < deadline) {
        if (!isCtrlAlive() || PAUSED || GUARD_PAUSED) {
          if (PAUSED || GUARD_PAUSED) lastIframeUrl = '';
          return;
        }
        cardsIframe = findChapterFrame();
        if (!cardsIframe) await sleepCancelable(0.5, activeCtrl, () => PAUSED || GUARD_PAUSED);
      }
    }
    if (!isCtrlAlive() || PAUSED || GUARD_PAUSED) {
      if (PAUSED || GUARD_PAUSED) lastIframeUrl = '';
      return;
    }
    let cardsWin = null;
    if (cardsIframe) {
      await waitIframeLoaded(cardsIframe);
      try { cardsWin = cardsIframe.contentWindow; } catch (e) {
        log('章节 iframe 无法访问(跨域),请确认页面域名与脚本匹配', 'err');
        return;
      }
    } else if (topLevel) {
      cardsWin = window;
      log('未检测到章节 iframe，改为直接处理当前页面', 'warn');
    } else {
      log('30 秒内未找到章节 iframe，页面诊断: ' + describePageForDiagnostics(), 'err');
      return;
    }
    if (!cardsWin || !cardsWin.document) { log('章节内容窗口不可用', 'err'); return; }
    try {
      log('章节内容已就绪: icons=' + cardsWin.document.querySelectorAll(ruleStr('jobIconSelector', '.ans-job-icon')).length
        + ', iframes=' + cardsWin.document.querySelectorAll('iframe').length, 'info');
    } catch (e) { /* ignore */ }
    try { if (typeof window.scroll2Job === 'function') window.scroll2Job(); } catch (e) { /* ignore */ }
    const icons = cardsWin.document.querySelectorAll(ruleStr('jobIconSelector', '.ans-job-icon'));
    if (!icons.length) {
      log('未找到任务点图标,尝试新版知识卡片模式处理...', 'warn');
      // 结构侦察:输出卡片 iframe 信息,帮助定位新版页面结构
      try {
        const frames = Array.from(cardsWin.document.querySelectorAll('iframe'));
        const srcs = frames.map((f) => String(f.src || f.getAttribute('data') || '').slice(0, 120));
        log('🔍 侦察:卡片 iframe 共 ' + frames.length + ' 个,src 列表: ' + JSON.stringify(srcs), 'info');
      } catch (e) {
        log('🔍 侦察失败: ' + e.message, 'err');
      }
      // 降级:按新版知识卡片模式直接处理(纯 PDF/视频/图片单模块卡片也能过)
      await newChapterLoop(cardsWin);
      return;
    }
    let finishedCount = 0;
    for (const icon of Array.from(icons)) {
      if (!isCtrlAlive()) return;
      if (PAUSED || GUARD_PAUSED) {
        lastIframeUrl = '';
        log(GUARD_PAUSED ? '⏸ 护栏已暂停,本轮后续任务暂缓执行' : '⏸ 已暂停,本轮任务停止(点面板 ▶ 恢复)', 'warn');
        return;
      }
      if (dailyLimitReached) { log('⏹ 今日刷课已到上限,停止任务处理', 'warn'); return; }
      const parent = icon.parentElement;
      if (parent && parent.classList.contains('ans-job-finished')) { finishedCount++; continue; }
      const iframe = parent ? parent.querySelector('iframe') : null;
      if (!iframe) { log('任务点无 iframe,跳过', 'warn'); continue; }
      let info = {};
      try { info = JSON.parse(iframe.getAttribute('data') || '{}'); } catch (e) { /* ignore */ }
      const name = info.name || info.title || '';
      const src = iframe.src || '';
      log(`开始任务点: ${name || src.slice(-40)}`);
      try {
        if (src.includes('/ananas/modules/video/index.html')) {
          if (CONFIG.autoVideo) await videoTask(iframe, cardsWin); else log('视频任务已跳过(配置关闭)');
        } else if (src.includes('/ananas/modules/audio/index.html')) {
          if (CONFIG.autoAudio) await audioTask(iframe); else log('音频任务已跳过(配置关闭)');
        } else if (src.includes('/ananas/modules/work/index.html')) {
          if (CONFIG.autoWork) await workTask(iframe); else log('测验任务已跳过(配置关闭)');
        } else if (src.includes('/ananas/modules/pdf/index.html')) {
          await pdfTask(iframe);
        } else if (src.includes('/ananas/modules/img/') || src.includes('/ananas/modules/image/') || src.includes('/ananas/modules/picture/') || /img.*index\.html/.test(src)) {
          await imageTask(iframe);
        } else {
          log('未知任务类型: ' + src, 'warn');
          // 记录未知类型 src,方便识别新模块
          log('🔍 未知模块 src 全文: ' + src, 'info');
        }
      } catch (e) {
        log(`任务处理异常: ${e.message}`, 'err');
      }
      await sleepCancelable(0.3, activeCtrl);
    }
    if (!isCtrlAlive() || PAUSED || GUARD_PAUSED || dailyLimitReached) {
      if (PAUSED || GUARD_PAUSED) lastIframeUrl = '';
      return;
    }
    log(`本章扫描结束(共 ${icons.length} 个任务点)`, 'ok');
    finishChapterOrJumpNext('tasks_done');
  }

  // 防止同一文档多次注入时产生多个并发轮询引擎（统一托管定时器与子任务清理器）
  function registerActiveController() {
    try {
      if (window.__cxActiveStudyController && typeof window.__cxActiveStudyController.dispose === 'function') {
        window.__cxActiveStudyController.dispose();
      }
    } catch (e) { /* ignore */ }
    const timers = new Set();
    const timeouts = new Set();
    const cleanups = new Set();
    let epochSeq = 1;
    try {
      epochSeq = (Number(window.__cxStudyEpochSeq) || 0) + 1;
      window.__cxStudyEpochSeq = epochSeq;
    } catch (e) { /* ignore */ }
    const ctrl = {
      epoch: epochSeq,
      disposed: false,
      isAlive() {
        return !ctrl.disposed;
      },
      addInterval(fn, ms) {
        if (ctrl.disposed) return null;
        const id = setInterval(() => {
          if (ctrl.disposed) return;
          fn();
        }, ms);
        timers.add(id);
        return id;
      },
      addTimeout(fn, ms) {
        if (ctrl.disposed) return null;
        const id = setTimeout(() => {
          timeouts.delete(id);
          if (ctrl.disposed) return;
          fn();
        }, ms);
        timeouts.add(id);
        return id;
      },
      addCleanup(fn) {
        if (typeof fn !== 'function') return;
        if (ctrl.disposed) {
          try { fn(); } catch (e) {}
          return;
        }
        cleanups.add(fn);
      },
      dispose() {
        if (ctrl.disposed) return;
        ctrl.disposed = true;
        timers.forEach((id) => { try { clearInterval(id); } catch (e) {} });
        timers.clear();
        timeouts.forEach((id) => { try { clearTimeout(id); } catch (e) {} });
        timeouts.clear();
        const cbs = Array.from(cleanups);
        cleanups.clear();
        cbs.forEach((fn) => { try { fn(); } catch (e) {} });
      }
    };
    activeCtrl = ctrl;
    try { window.__cxActiveStudyController = ctrl; } catch (e) { /* ignore */ }
    return ctrl;
  }

  function startWatch() {
    const ctrl = registerActiveController();
    initPanel();
    log('挂机引擎已启动,开始扫描任务点...', 'ok');
    let lastNoFrameDiag = 0;
    let lastCrossDiag = 0;
    let lastBlankDiag = 0;
    let lastTopRunAt = 0;
    ctrl.addInterval(async () => {
      try {
        if (ctrl.disposed) return;
        detectCaptchaOnPage([window]);
        if (PAUSED || GUARD_PAUSED || dailyLimitReached) return;
        const f = findChapterFrame();
        if (f) {
          try { if (f.contentWindow) detectCaptchaOnPage([window, f.contentWindow]); } catch (e) { /* ignore */ }
        }
        if (!f) {
          const now = Date.now();
          if (now - lastNoFrameDiag > 12000) {
            lastNoFrameDiag = now;
            log('🔎 未找到章节 iframe，页面诊断: ' + describePageForDiagnostics(), 'warn');
            const direct = document.querySelector('.ans-job-icon') || document.querySelector('.TiMu') || document.querySelector('mooc-ans, .knowledge-card');
            if (direct && !running && !PAUSED && !dailyLimitReached && now - lastTopRunAt > 15000) {
              lastTopRunAt = now;
              running = true;
              setStatus('工作中');
              try {
                await chapterLoop(null, true);
              } catch (e) {
                try { log('主循环异常: ' + e.message, 'err'); } catch (_) {}
              } finally {
                if (PAUSED || GUARD_PAUSED) lastTopRunAt = 0;
                running = false;
                if (!ctrl.disposed) setStatus((PAUSED || GUARD_PAUSED) ? '已暂停' : '待机');
              }
            }
          }
          return;
        }
        let url = '';
        try { url = f.contentWindow.location.href; } catch (e) {
          const now = Date.now();
          if (now - lastCrossDiag > 15000) {
            lastCrossDiag = now;
            log('🔎 找到 iframe 但无法读取地址(可能跨域): id=' + (f.id || '') + ' src=' + String(f.src || '').slice(0, 100), 'warn');
          }
          return;
        }
        if (!url || url === 'about:blank') {
          const now = Date.now();
          if (now - lastBlankDiag > 12000) {
            lastBlankDiag = now;
            log('🔎 章节 iframe 还是 about:blank，页面诊断: ' + describePageForDiagnostics(), 'warn');
          }
          return;
        }
        // 先检查是否空闲再更新 lastIframeUrl，避免并发期间切章的新 url 被永久跳过
        if (url !== lastIframeUrl && !running) {
          lastIframeUrl = url;
          running = true;
          setStatus('工作中');
          let failed = false;
          try {
            await chapterLoop(f);
          } catch (e) {
            failed = true;
            try { log('主循环异常: ' + e.message, 'err'); } catch (_) {}
          } finally {
            if (PAUSED || GUARD_PAUSED || failed) lastIframeUrl = '';
            running = false;
            if (!ctrl.disposed) setStatus((PAUSED || GUARD_PAUSED) ? '已暂停' : '待机');
          }
        }
      } catch (e) { /* ignore */ }
    }, ruleNum('pollMs', 3000));
    return ctrl;
  }

  /* ==================== 自动更新检测(空闲时自动刷新升级) ==================== */
  function startAutoUpdater() {
    let lastReloadAt = 0;
    setInterval(async () => {
      try {
        if (PAUSED || running) return; // 有任务进行中不打断
        const myV = (typeof GM_info !== 'undefined' && GM_info.script) ? GM_info.script.version : '0';
        const text = await cxFetch('https://cdn.jsdelivr.net/gh/DaRin1403/xuexitong-autostudy@main/version.json', { timeout: 10000 });
        const obj = JSON.parse(text);
        if (obj.v && obj.v !== myV && Date.now() - lastReloadAt > 10 * 60 * 1000) {
          log(`🔄 检测到新版本 v${obj.v}(当前 v${myV}),页面即将自动刷新升级...`, 'warn');
          await sleep(3);
          lastReloadAt = Date.now();
          location.reload();
        }
      } catch (e) { /* 服务器不在线则忽略 */ }
    }, 5 * 60 * 1000);
  }

  /* ==================== 路由 ==================== */
  /* __CX_TEST_EXPORT_INJECTION_POINT__ */

  (function main() {
    startReporterHeartbeat();
    const path = location.pathname;
    const chapterPages = ['/mycourse/studentstudy', '/mooc-ans/mycourse/studentstudy', '/mooc2-ans/mycourse/studentstudy'];
    const homeworkPages = [
      '/work/doHomeWorkNew', '/mooc-ans/work/doHomeWorkNew', '/mooc2-ans/work/doHomeWorkNew',
      '/mooc2/work/dowork', '/mooc-ans/mooc2/work/dowork', '/mooc2-ans/mooc2/work/dowork'
    ];
    const isChapterPage = chapterPages.some((p) => path === p || path.endsWith(p + '/') || path.indexOf(p + '/') >= 0)
      || /\/mycourse\/studentstudy/.test(path);
    if (isChapterPage) {
      initPanel();
      if (!location.href.includes('mooc2=1')) {
        log('检测到旧版章节页,正在切换到新版(mooc2)...', 'warn');
        location.href += (location.href.includes('?') ? '&' : '?') + 'mooc2=1';
        return;
      }
      startWatch();
      /* startAutoUpdater() disabled in app */
    } else if (homeworkPages.includes(path)) {
      homeworkTask();
      /* startAutoUpdater() disabled in app */
    } else {
      console.log('[刷课助手] 当前页面不支持自动任务,请在课程章节学习页使用。');
    }
  })();
})();
