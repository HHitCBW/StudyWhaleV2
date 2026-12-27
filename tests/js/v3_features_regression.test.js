'use strict';

const fs = require('fs');
const path = require('path');
const vm = require('vm');
const {
  MockElement,
  createMockWindow,
  createMockUEditor
} = require('./mock_dom');

const USERSCRIPT_PATH = path.resolve(__dirname, '../../assets/userscript.js');

let passed = 0;
let failed = 0;

function check(name, cond, detail = '') {
  if (cond) {
    passed++;
    console.log('PASS ' + name);
  } else {
    failed++;
    console.error('FAIL ' + name + (detail ? ' -> ' + detail : ''));
  }
}

function loadV3UserscriptForTest(options = {}) {
  let code = fs.readFileSync(USERSCRIPT_PATH, 'utf8');
  const exportPoint = '  /* __CX_TEST_EXPORT_INJECTION_POINT__ */';
  const auditInjection = `  const SUBMIT_POLICY_AUDIT = [];
  function recordPolicyAudit(summary, decision) {
    SUBMIT_POLICY_AUDIT.push({ entryType: summary && summary.entryType, allowSubmit: decision.allowSubmit, reason: decision.reason, accuracy: decision.accuracy, summary: Object.assign({}, summary) });
    return decision;
  }
  `;
  code = code.replace('  function recordPolicyAudit(summary, decision) { return decision; }', auditInjection);
  const testApi = `  globalThis.__CX_TEST_API__ = {
    evaluateAutoSubmit, isApprovedSubmitDecision, executeApprovedSubmit,
    workTask, tryPopupQuiz, topLevelQuiz, homeworkTask, newChapterLoop, chapterLoop,
    videoTask, audioTask, startWatch, togglePause, setStatus, log, channelAI,
    normalizeQuestionFingerprint: typeof normalizeQuestionFingerprint === 'function' ? normalizeQuestionFingerprint : null,
    stripOptionPrefix: typeof stripOptionPrefix === 'function' ? stripOptionPrefix : null,
    detectCaptchaOnPage: typeof detectCaptchaOnPage === 'function' ? detectCaptchaOnPage : null,
    getSubmitPolicyAudit: () => SUBMIT_POLICY_AUDIT.slice(),
    clearSubmitPolicyAudit: () => { SUBMIT_POLICY_AUDIT.length = 0; },
    getConfig: () => Object.assign({}, CONFIG),
    setConfig: (patch) => { Object.assign(CONFIG, patch || {}); }
  };
  return;`;
  if (!code.includes(exportPoint)) throw new Error('测试注入点不存在');
  code = code.replace(exportPoint, testApi);
  if (options.simulateWebViewReplace) {
    code = code
      .replace(/AndroidBridge\.studyStatus\(/g, '__cxBridge.status(')
      .replace(/AndroidBridge\.studyLog\(/g, '__cxBridge.log(')
      .replace(/AndroidBridge\.studyProgress\(/g, '__cxBridge.progress(');
  }
  code = code.replace('setTimeout(r, s * 1000)', 'setTimeout(r, 0)');
  if (!options.realSleep) {
    code = code.replace('tid = setTimeout(finish, ms);', 'tid = setTimeout(finish, 0);');
  }

  const win = options.win || createMockWindow(options.url);
  if (options.rules) win.__cxRules = options.rules;
  if (options.bridge) win.__cxBridge = options.bridge;
  if (options.initialConfig) {
    win.localStorage.setItem('cxConfig', JSON.stringify(options.initialConfig));
    win.localStorage.setItem('cxMigV105', '1');
  }

  const xhrCalls = [];
  const logs = [];
  const sandbox = {
    window: win,
    self: win,
    document: win.document,
    location: win.location,
    localStorage: win.localStorage,
    console: {
      log: (...args) => logs.push(args.join(' ')),
      warn: (...args) => logs.push(args.join(' ')),
      error: (...args) => logs.push(args.join(' '))
    },
    setTimeout,
    clearTimeout,
    setInterval,
    clearInterval,
    Date,
    Math,
    JSON,
    URL,
    Promise,
    Set,
    Map,
    WeakMap,
    Proxy,
    Symbol,
    Object,
    Array,
    Number,
    String,
    Boolean,
    RegExp,
    Error,
    Uint8Array,
    Uint32Array,
    Event: win.Event,
    KeyboardEvent: win.KeyboardEvent,
    GM_xmlhttpRequest: (opts) => {
      xhrCalls.push(opts);
      if (typeof options.onXhr === 'function') {
        options.onXhr(opts);
      } else if (opts && opts.onerror) {
        opts.onerror({ error: 'mock-no-handler' });
      }
    }
  };
  sandbox.globalThis = sandbox;
  if (options.androidBridge) {
    sandbox.AndroidBridge = options.androidBridge;
    win.AndroidBridge = options.androidBridge;
  }
  win.GM_xmlhttpRequest = sandbox.GM_xmlhttpRequest;

  vm.createContext(sandbox);
  vm.runInContext(code, sandbox, { filename: USERSCRIPT_PATH });
  return { api: sandbox.__CX_TEST_API__, win, xhrCalls, logs };
}

function makeAiResponder(handler) {
  return (opts) => {
    const body = JSON.parse(opts.data || '{}');
    const userPrompt = (body.messages && body.messages[1] && body.messages[1].content) || '';
    const reply = handler(userPrompt, opts);
    if (opts && opts.onload) {
      opts.onload({
        status: 200,
        responseText: JSON.stringify({
          choices: [{ message: { content: typeof reply === 'string' ? reply : JSON.stringify(reply) } }]
        })
      });
    }
  };
}

function createTiMuChoice(doc, { title, type = '0', options = ['选项1', '选项2', '选项3'], name = 'q1', encrypted = false, disableInputs = false }) {
  const wrap = new MockElement('div', { class: 'TiMu' }, doc);
  const titleBox = new MockElement('div', { class: 'Zy_TItle' }, doc);
  if (encrypted) {
    const encSpan = new MockElement('span', { class: 'font-cxsecret' }, doc);
    encSpan.textContent = title;
    titleBox.appendChild(encSpan);
  } else {
    titleBox.innerHTML = title;
  }
  wrap.appendChild(titleBox);
  wrap.appendChild(new MockElement('input', { type: 'hidden', name: 'answertype_' + name, value: String(type) }, doc));

  const ul = new MockElement('ul', {}, doc);
  options.forEach((optText, i) => {
    const li = new MockElement('li', {}, doc);
    const inp = new MockElement('input', {
      type: type === '1' ? 'checkbox' : 'radio',
      name: 'ans_' + name,
      value: String.fromCharCode(65 + i)
    }, doc);
    if (disableInputs) {
      inp.click = () => { inp.clickCount++; };
    }
    const after = new MockElement('span', { class: 'after' }, doc);
    after.textContent = optText;
    li.appendChild(inp);
    li.appendChild(after);
    ul.appendChild(li);
  });
  wrap.appendChild(ul);
  return wrap;
}

function createTiMuText(doc, { title, type = '4', blanks = 1, useUE = false, ueWin = null, prefix = 't1' }) {
  const wrap = new MockElement('div', { class: 'TiMu' }, doc);
  const titleBox = new MockElement('div', { class: 'Zy_TItle' }, doc);
  titleBox.innerHTML = title;
  wrap.appendChild(titleBox);
  wrap.appendChild(new MockElement('input', { type: 'hidden', name: 'answertype_' + prefix, value: String(type) }, doc));
  const slots = [];
  for (let i = 0; i < blanks; i++) {
    if (useUE && ueWin) {
      const edBox = new MockElement('div', { class: 'edui-editor', id: `edbox_${prefix}_${i}` }, doc);
      const ta = new MockElement('textarea', { id: `ta_${prefix}_${i}`, name: `ta_${prefix}_${i}` }, doc);
      ta._visible = false;
      edBox.appendChild(ta);
      wrap.appendChild(edBox);
      const ed = createMockUEditor(`ta_${prefix}_${i}`, edBox, ta, null);
      if (!ueWin.UE) ueWin.UE = { instants: {} };
      ueWin.UE.instants[`ue_${prefix}_${i}`] = ed;
      slots.push(ed);
    } else {
      const inp = new MockElement('input', { type: 'text', name: `blank_${prefix}_${i}` }, doc);
      wrap.appendChild(inp);
      slots.push(inp);
    }
  }
  return { wrap, slots };
}

function createWorkIframeChain(hostWin, innerWin) {
  const outerWin = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/work/index.html');
  const innerIframe = new MockElement('iframe', { src: 'https://mooc1.chaoxing.com/mooc-ans/api/work' }, outerWin.document);
  innerIframe.contentWindow = innerWin;
  innerIframe.contentDocument = innerWin.document;
  outerWin.document.body.appendChild(innerIframe);

  const outerIframe = new MockElement('iframe', { src: 'https://mooc1.chaoxing.com/ananas/modules/work/index.html' }, hostWin.document);
  outerIframe.contentWindow = outerWin;
  outerIframe.contentDocument = outerWin.document;
  hostWin.document.body.appendChild(outerIframe);
  return outerIframe;
}

async function run() {
  // =========================================================================
  // 1. 4 个跨端指纹黄金向量字节级一致（与 Java QuizCacheStore.fingerprint 完全一致）
  // =========================================================================
  {
    const { api } = loadV3UserscriptForTest();
    check('V0: normalizeQuestionFingerprint exists', typeof api.normalizeQuestionFingerprint === 'function');
    if (typeof api.normalizeQuestionFingerprint === 'function') {
      const v1 = api.normalizeQuestionFingerprint(
        '0',
        '1. 【单选题】 计算机网络的核心协议（TCP/IP）是什么？',
        ['B、UDP协议', 'A. TCP/IP协议族', '(C) HTTP协议', 'D) FTP协议']
      );
      check('V1 golden fingerprint parity', v1 === '3e7a68c2dd95e4d4c8b2d9bc4a3488fc', 'actual=' + v1);

      // 选项顺序打乱后指纹必须完全一致
      const v1Shuffled = api.normalizeQuestionFingerprint(
        '0',
        '1. 【单选题】 计算机网络的核心协议（TCP/IP）是什么？',
        ['A. FTP协议', 'B. HTTP协议', 'C. TCP/IP协议族', 'D. UDP协议']
      );
      check('V1 shuffled options yield identical fingerprint', v1Shuffled === v1, 'actual=' + v1Shuffled);

      const v2 = api.normalizeQuestionFingerprint(
        '1',
        '（多选题）2、以下哪些属于\u3000ＯＳＩ\u3000七层模型？',
        ['C. 网络层', 'A、物理层', 'B 数据链路层', 'D) 传输层']
      );
      check('V2 golden fingerprint parity', v2 === '89a2e85a9a1cca35ec28c4bac130337e', 'actual=' + v2);

      const v3 = api.normalizeQuestionFingerprint(
        '3',
        '3. [判断题] Java 中的 String 是不可变对象。',
        ['A. 正确', 'B. 错误']
      );
      check('V3 golden fingerprint parity', v3 === '9e8681ddb3b36311dc051afcf4ee624a', 'actual=' + v3);

      const v4 = api.normalizeQuestionFingerprint(
        '2',
        '【填空题】 HTTP 状态码 404 表示____。',
        null
      );
      check('V4 golden fingerprint parity', v4 === '77c8182f0fb5953948f04b0faeb92c3b', 'actual=' + v4);
    }
  }

  // =========================================================================
  // 2. 乱序选择题缓存命中 + 完整提交门禁校验（绝不按字母盲填、绝不绕过门禁）
  // =========================================================================
  {
    const cacheMap = new Map();
    const stem = '1. 【单选题】 计算机网络的核心协议（TCP/IP）是什么？';
    const fpV1 = '3e7a68c2dd95e4d4c8b2d9bc4a3488fc';
    cacheMap.set(fpV1, {
      fp: fpV1,
      type: 'single',
      stem,
      options: ['UDP协议', 'TCP/IP协议族', 'HTTP协议', 'FTP协议'],
      answer: ['TCP/IP协议族'], // 存的是剥离前缀的选项文本，而不是字母 A
      confidence: 0.94
    });

    let lookupCount = 0;
    let putCalls = [];
    const { api, win, xhrCalls } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(fp, cb) { lookupCount++; cb(cacheMap.get(fp) || null); },
        cachePut(entry) { putCalls.push(entry); },
        quizActivity() {}
      },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.99 }))
    });

    // 当前页面把选项顺序打乱："TCP/IP协议族" 现在位于索引 2 (C 项)
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qEl = createTiMuChoice(innerWin.document, {
      title: stem,
      type: '0',
      options: ['A. FTP协议', 'B. HTTP协议', 'C. TCP/IP协议族', 'D. UDP协议'],
      name: 'shuf1'
    });
    innerWin.document.body.appendChild(qEl);
    let submits = 0;
    innerWin.btnBlueSubmit = () => { submits++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const radios = qEl.querySelectorAll('input[type=radio]');
    const audit = api.getSubmitPolicyAudit();
    check('cache hit (shuffled single): 0 AI calls, selects C by text match, passes full submit gate',
      lookupCount === 1 && xhrCalls.length === 0
      && radios[0].checked === false && radios[1].checked === false && radios[2].checked === true && radios[3].checked === false
      && audit.length === 1 && audit[0].allowSubmit === true && submits === 1
      && putCalls.length === 0,
      `lookup=${lookupCount} xhr=${xhrCalls.length} checked=${radios.map((r) => r.checked)} submits=${submits} puts=${putCalls.length}`);
  }

  // 2b. 缓存命中但置信度低于门槛 / autoSubmit=false / DOM 回读失败 -> 绝不绕过安全门禁
  {
    const stem = '1. 【单选题】 计算机网络的核心协议（TCP/IP）是什么？';
    const fpV1 = '3e7a68c2dd95e4d4c8b2d9bc4a3488fc';
    const lowConfEntry = {
      fp: fpV1, type: 'single', stem,
      options: ['UDP协议', 'TCP/IP协议族', 'HTTP协议', 'FTP协议'],
      answer: ['TCP/IP协议族'], confidence: 0.65
    };
    const { api, win, xhrCalls } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(fp, cb) { cb(fp === fpV1 ? lowConfEntry : null); }
      }
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, {
      title: stem, type: '0',
      options: ['A. FTP协议', 'B. HTTP协议', 'C. TCP/IP协议族', 'D. UDP协议'],
      name: 'gate_low'
    }));
    let submits = 0;
    innerWin.btnBlueSubmit = () => { submits++; };
    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('cache hit (low confidence): never bypasses evaluateAutoSubmit gate',
      xhrCalls.length === 0 && audit.length === 1 && audit[0].reason === 'low_confidence' && submits === 0,
      JSON.stringify(audit));

    // DOM 回读失败
    const envDomFail = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(fp, cb) { cb(fp === fpV1 ? Object.assign({}, lowConfEntry, { confidence: 0.99 }) : null); }
      }
    });
    const innerWinFail = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWinFail.document.body.appendChild(createTiMuChoice(innerWinFail.document, {
      title: stem, type: '0',
      options: ['A. FTP协议', 'B. HTTP协议', 'C. TCP/IP协议族', 'D. UDP协议'],
      name: 'gate_dom', disableInputs: true
    }));
    let submitsDomFail = 0;
    innerWinFail.btnBlueSubmit = () => { submitsDomFail++; };
    await envDomFail.api.workTask(createWorkIframeChain(envDomFail.win, innerWinFail));
    const auditDomFail = envDomFail.api.getSubmitPolicyAudit();
    check('cache hit (DOM readback failure): rejected with incomplete_answer & 0 submit',
      auditDomFail.length === 1 && auditDomFail[0].reason === 'incomplete_answer' && submitsDomFail === 0,
      JSON.stringify(auditDomFail));
  }

  // 2c. 缓存中误存纯字母 "A"（未匹配任何选项文本）-> 绝不按字母盲填，安全回退 AI
  {
    const stem = '1. 【单选题】 计算机网络的核心协议（TCP/IP）是什么？';
    const fpV1 = '3e7a68c2dd95e4d4c8b2d9bc4a3488fc';
    const badLetterEntry = {
      fp: fpV1, type: 'single', stem,
      options: ['UDP协议', 'TCP/IP协议族', 'HTTP协议', 'FTP协议'],
      answer: ['A'], confidence: 0.99
    };
    const { api, win, xhrCalls } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(fp, cb) { cb(fp === fpV1 ? badLetterEntry : null); }
      },
      onXhr: makeAiResponder(() => ({ answer: 'C', confidence: 0.95 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qEl = createTiMuChoice(innerWin.document, {
      title: stem, type: '0',
      options: ['A. FTP协议', 'B. HTTP协议', 'C. TCP/IP协议族', 'D. UDP协议'],
      name: 'letter_safe'
    });
    innerWin.document.body.appendChild(qEl);
    let submits = 0;
    innerWin.btnBlueSubmit = () => { submits++; };
    await api.workTask(createWorkIframeChain(win, innerWin));
    const radios = qEl.querySelectorAll('input[type=radio]');
    check('cache entry with bare letter does not blind-fill A; falls back to AI (selects C)',
      xhrCalls.length === 1 && radios[2].checked === true && radios[0].checked === false && submits === 1,
      `xhr=${xhrCalls.length} checked=${radios.map((r) => r.checked)} submits=${submits}`);
  }

  // =========================================================================
  // 3. 缓存写入门禁 + 复核队列粒度（workTask 问题题 only vs homeworkTask 全题）
  // =========================================================================
  {
    const putCalls = [];
    const reviewCalls = [];
    let quizActCalls = 0;
    const { api, win } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(_fp, cb) { cb(null); },
        cachePut(entry) { putCalls.push(entry); },
        recordReview(item) { reviewCalls.push(item); },
        quizActivity() { quizActCalls++; }
      },
      onXhr: makeAiResponder((prompt) => {
        if (prompt.includes('高置信单选')) return { answer: 'B', confidence: 0.92 };
        if (prompt.includes('低置信单选')) return { answer: 'A', confidence: 0.60 };
        if (prompt.includes('主观简答题')) return { answer: '主观参考回答内容', confidence: 0.95 };
        return { answer: 'A', confidence: 0.90 };
      })
    });

    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    // Q1: 客观单选 高置信 0.92 -> 应写缓存(剥离前缀的选项文本)，绝不上报复核队列
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, {
      title: '1. 【单选题】 高置信单选？', type: '0',
      options: ['A. 干扰项', 'B、正确项文本', 'C. 其他项'], name: 'mix1'
    }));
    // Q2: 客观单选 低置信 0.60 -> 不写缓存，上报复核队列
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, {
      title: '2. 【单选题】 低置信单选？', type: '0',
      options: ['A. 选项甲', 'B. 选项乙'], name: 'mix2'
    }));
    // Q3: 主观简答 type='4' 置信 0.95 -> 绝不写缓存，上报复核队列，且触发整卷拒绝
    const qSubj = createTiMuText(innerWin.document, {
      title: '3. 【简答题】 主观简答题？', type: '4', blanks: 1, useUE: true, ueWin: innerWin, prefix: 'mix3'
    });
    innerWin.document.body.appendChild(qSubj.wrap);
    // Q4: 未知题型 '99' -> 绝不写缓存，上报复核队列
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, {
      title: '4. 未知题型测试？', type: '99',
      options: ['A. 1', 'B. 2'], name: 'mix4'
    }));

    let submits = 0;
    innerWin.btnBlueSubmit = () => { submits++; };
    await api.workTask(createWorkIframeChain(win, innerWin));

    const audit = api.getSubmitPolicyAudit();
    check('mixed workTask: rejected (0 submit) and quizActivity called',
      audit.length === 1 && audit[0].allowSubmit === false && submits === 0 && quizActCalls > 0,
      `audit=${JSON.stringify(audit)} submits=${submits} quizAct=${quizActCalls}`);

    check('cache write gate: ONLY high-conf verified objective Q1 cached with stripped option text',
      putCalls.length === 1
      && putCalls[0].type === 'single'
      && Array.isArray(putCalls[0].answer)
      && putCalls[0].answer.length === 1
      && putCalls[0].answer[0] === '正确项文本'
      && Array.isArray(putCalls[0].options)
      && putCalls[0].options[1] === '正确项文本',
      JSON.stringify(putCalls));

    const reviewStems = reviewCalls.map((r) => r.stem);
    const hasQ1 = reviewStems.some((s) => s.includes('高置信单选'));
    const hasQ2 = reviewStems.some((s) => s.includes('低置信单选'));
    const hasQ3 = reviewStems.some((s) => s.includes('主观简答题'));
    const hasQ4 = reviewStems.some((s) => s.includes('未知题型测试'));
    check('review granularity (workTask rejected): reports ONLY problematic Q2/Q3/Q4, excludes clean Q1',
      !hasQ1 && hasQ2 && hasQ3 && hasQ4 && reviewCalls.length === 3,
      JSON.stringify(reviewCalls));
  }

  // 3b. Cache write gate 门槛 = Math.max(0.85, CONFIG.minAccuracy)
  {
    const putCalls = [];
    const { api, win } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.90, quizCacheEnabled: true },
      bridge: {
        cacheLookup(_fp, cb) { cb(null); },
        cachePut(entry) { putCalls.push(entry); }
      },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.87 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, {
      title: '门槛测试题？', type: '0', options: ['A. 答案1', 'B. 答案2'], name: 'thr1'
    }));
    await api.workTask(createWorkIframeChain(win, innerWin));
    check('cache write gate respects Math.max(0.85, minAccuracy=0.90) -> 0.87 not cached',
      putCalls.length === 0, JSON.stringify(putCalls));
  }

  // 3c. homeworkTask: 上报全部已解析题目（含高置信客观题和主观题）到复核队列
  {
    const reviewCalls = [];
    const putCalls = [];
    const { api, win } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(_fp, cb) { cb(null); },
        cachePut(entry) { putCalls.push(entry); },
        recordReview(item) { reviewCalls.push(item); },
        quizActivity() {}
      },
      onXhr: makeAiResponder((prompt) => {
        if (prompt.includes('作业单选')) return { answer: 'A', confidence: 0.96 };
        return { answer: '作业简答参考', confidence: 0.91 };
      })
    });

    // Q1 客观单选
    const q1 = new MockElement('div', { class: 'questionLi' }, win.document);
    const m1 = new MockElement('div', { class: 'mark_name' }, win.document);
    m1.innerHTML = '<span>1.</span>作业单选？';
    q1.appendChild(m1);
    q1.appendChild(new MockElement('input', { type: 'hidden', name: 'answertype_hw1', value: '0' }, win.document));
    const ul1 = new MockElement('ul', {}, win.document);
    ['A. 甲项', 'B. 乙项'].forEach((t, i) => {
      const li = new MockElement('li', {}, win.document);
      li.appendChild(new MockElement('input', { type: 'radio', name: 'hw_r1', value: String.fromCharCode(65 + i) }, win.document));
      const p = new MockElement('div', { class: 'answer_p' }, win.document);
      p.textContent = t;
      li.appendChild(p);
      ul1.appendChild(li);
    });
    q1.appendChild(ul1);

    // Q2 主观简答
    const q2 = new MockElement('div', { class: 'questionLi' }, win.document);
    const m2 = new MockElement('div', { class: 'mark_name' }, win.document);
    m2.innerHTML = '<span>2.</span>作业简答？';
    q2.appendChild(m2);
    q2.appendChild(new MockElement('input', { type: 'hidden', name: 'answertype_hw2', value: '4' }, win.document));
    q2.appendChild(new MockElement('textarea', { name: 'hw_ta2' }, win.document));

    win.document.body.appendChild(q1);
    win.document.body.appendChild(q2);

    await api.homeworkTask();
    check('review granularity (homeworkTask): reports ALL parsed questions (objective + subjective)',
      reviewCalls.length === 2
      && reviewCalls.some((r) => r.stem.includes('作业单选') && r.aiAnswer.length > 0)
      && reviewCalls.some((r) => r.stem.includes('作业简答') && r.aiAnswer.includes('作业简答参考')),
      JSON.stringify(reviewCalls));
    check('homeworkTask caches verified high-conf objective Q1 but NOT subjective Q2',
      putCalls.length === 1 && putCalls[0].type === 'single' && putCalls[0].answer[0] === '甲项',
      JSON.stringify(putCalls));
  }

  // =========================================================================
  // 4. chapterFinished 原生钩子 vs 桌面浏览器回退 clickNextSection
  // =========================================================================
  {
    const finishedEvents = [];
    const { api, win } = loadV3UserscriptForTest({
      url: 'https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=987654&mooc2=1',
      initialConfig: { autoJump: true, autoWork: false, autoVideo: false },
      bridge: {
        chapterFinished(cid, reason) { finishedEvents.push({ cid, reason }); }
      }
    });
    const nextBtn = new MockElement('div', { class: 'nextChapter' }, win.document);
    nextBtn.textContent = '下一节';
    win.document.body.appendChild(nextBtn);

    const cardsWin = createMockWindow('https://mooc1.chaoxing.com/knowledge/cards?chapterId=987654');
    // 1 个已完成的任务点
    const jobWrap = new MockElement('div', { class: 'ans-job-finished' }, cardsWin.document);
    jobWrap.appendChild(new MockElement('span', { class: 'ans-job-icon' }, cardsWin.document));
    cardsWin.document.body.appendChild(jobWrap);
    const frame = new MockElement('iframe', { id: 'iframe' }, win.document);
    frame.contentWindow = cardsWin;
    frame.contentDocument = cardsWin.document;
    win.document.body.appendChild(frame);

    await api.chapterLoop(frame);
    check('chapterLoop with native __cxBridge.chapterFinished notifies host and skips DOM next click',
      finishedEvents.length === 1 && finishedEvents[0].cid === '987654' && finishedEvents[0].reason === 'tasks_done' && nextBtn.clickCount === 0,
      JSON.stringify(finishedEvents) + ' nextClicks=' + nextBtn.clickCount);

    // 桌面浏览器（无 __cxBridge.chapterFinished）回退 clickNextSection
    const desktopEnv = loadV3UserscriptForTest({
      url: 'https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=111&mooc2=1',
      initialConfig: { autoJump: true, autoWork: false, autoVideo: false }
    });
    const dNextBtn = new MockElement('div', { class: 'nextChapter' }, desktopEnv.win.document);
    dNextBtn.textContent = '下一节';
    desktopEnv.win.document.body.appendChild(dNextBtn);
    const dCards = createMockWindow('https://mooc1.chaoxing.com/knowledge/cards?chapterId=111');
    const dWrap = new MockElement('div', { class: 'ans-job-finished' }, dCards.document);
    dWrap.appendChild(new MockElement('span', { class: 'ans-job-icon' }, dCards.document));
    dCards.document.body.appendChild(dWrap);
    const dFrame = new MockElement('iframe', { id: 'iframe' }, desktopEnv.win.document);
    dFrame.contentWindow = dCards;
    dFrame.contentDocument = dCards.document;
    desktopEnv.win.document.body.appendChild(dFrame);

    await desktopEnv.api.chapterLoop(dFrame);
    check('chapterLoop without native bridge falls back to clickNextSection', dNextBtn.clickCount === 1);
  }

  // =========================================================================
  // 5. Captcha / 滑块检测 + 单页去重（忽略隐藏节点与自身日志面板）
  // =========================================================================
  {
    const captchaCalls = [];
    const { api, win } = loadV3UserscriptForTest({
      bridge: {
        captchaDetected(detail) { captchaCalls.push(detail); }
      }
    });
    check('detectCaptchaOnPage exists', typeof api.detectCaptchaOnPage === 'function');
    if (typeof api.detectCaptchaOnPage === 'function') {
      // 隐藏的验证码与自身 #cx-panel 均不应误报
      const hiddenCap = new MockElement('div', { class: 'yidun_popup' }, win.document);
      hiddenCap._visible = false;
      hiddenCap.textContent = '请完成安全验证';
      win.document.body.appendChild(hiddenCap);
      const panel = new MockElement('div', { id: 'cx-panel' }, win.document);
      panel.textContent = '日志：请完成安全验证';
      win.document.body.appendChild(panel);

      api.detectCaptchaOnPage([win]);
      check('captcha ignores hidden .yidun_popup and #cx-panel logs', captchaCalls.length === 0, JSON.stringify(captchaCalls));

      // 出现可见安全验证弹窗 -> 上报 1 次；重复扫描不再重复上报
      const modal = new MockElement('div', { class: 'verify-modal' }, win.document);
      modal.textContent = '请向右拖动滑块完成拼图';
      win.document.body.appendChild(modal);

      api.detectCaptchaOnPage([win]);
      api.detectCaptchaOnPage([win]);
      check('captcha reports once per page on visible slider text',
        captchaCalls.length === 1 && captchaCalls[0].includes('向右拖动滑块'),
        JSON.stringify(captchaCalls));
    }

    // 选择器命中（#captcha / .cx_captcha / .yidun_popup）
    const selCalls = [];
    const envSel = loadV3UserscriptForTest({
      bridge: { captchaDetected(d) { selCalls.push(d); } }
    });
    const capDiv = new MockElement('div', { id: 'captcha' }, envSel.win.document);
    envSel.win.document.body.appendChild(capDiv);
    if (typeof envSel.api.detectCaptchaOnPage === 'function') {
      envSel.api.detectCaptchaOnPage([envSel.win]);
      envSel.api.detectCaptchaOnPage([envSel.win]);
      check('captcha detects visible #captcha selector and deduplicates per page', selCalls.length === 1, JSON.stringify(selCalls));
    }
  }

  // =========================================================================
  // 6. window.__cxGuardPause(paused, reason) 暂停、阻止自动恢复并支持恢复播放
  // =========================================================================
  {
    const { api, win } = loadV3UserscriptForTest({
      initialConfig: { autoVideo: true, speed: 1.5 }
    });
    check('window.__cxGuardPause function exposed', typeof win.__cxGuardPause === 'function');

    const videoFrame = new MockElement('iframe', {}, win.document);
    const vWin = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/video/index.html');
    const vEl = new MockElement('video', { id: 'video_html5_api' }, vWin.document);
    let elPaused = false;
    vEl.pause = () => { elPaused = true; };
    vEl.play = () => { elPaused = false; };
    vWin.document.body.appendChild(vEl);

    let playerPaused = false;
    let playCount = 0;
    let pauseCount = 0;
    let endedCb = null;
    vWin.videojs = () => ({
      muted() {},
      playbackRate() {},
      play() { playCount++; playerPaused = false; },
      pause() { pauseCount++; playerPaused = true; },
      currentTime() { return 12; },
      duration() { return 120; },
      paused() { return playerPaused; },
      on(ev, cb) { if (ev === 'ended') endedCb = cb; },
      off(ev, cb) { if (ev === 'ended' && endedCb === cb) endedCb = null; }
    });
    videoFrame.contentWindow = vWin;
    videoFrame.contentDocument = vWin.document;
    win.document.body.appendChild(videoFrame);

    const vp = api.videoTask(videoFrame, win);
    // 等待 videoTask 初始化播放器并开始播放
    const waitStart = Date.now();
    while (playCount === 0 && Date.now() - waitStart < 2000) {
      await new Promise((r) => setTimeout(r, 30));
    }
    const playsBeforeGuard = playCount;
    if (typeof win.__cxGuardPause === 'function') {
      win.__cxGuardPause(true, 'low_battery');
    }
    const pausedImmediately = playerPaused === true && pauseCount >= 1 && elPaused === true;
    // 等一个 2s+ 轮询周期验证绝不会自动恢复播放
    await new Promise((r) => setTimeout(r, 2300));
    const stayedPaused = playerPaused === true && playCount === playsBeforeGuard;

    // 解除护栏暂停后立即恢复播放
    if (typeof win.__cxGuardPause === 'function') {
      win.__cxGuardPause(false, '');
    }
    const resumed = playerPaused === false && playCount > playsBeforeGuard;

    if (endedCb) endedCb();
    await vp;

    check('__cxGuardPause(true) pauses video, prevents auto-resume loop, and __cxGuardPause(false) resumes',
      pausedImmediately && stayedPaused && resumed,
      `pausedImm=${pausedImmediately} stayed=${stayedPaused} resumed=${resumed} playsBefore=${playsBeforeGuard} playsAfter=${playCount} pauses=${pauseCount}`);
  }

  // =========================================================================
  // 7. 补充边界回归：多选乱序缓存命中 / quizCacheEnabled=false / autoSubmit=false 0 复核 / newChapterLoop 原生切章 / popup 主观题
  // =========================================================================
  {
    // 7a. 多选乱序缓存命中（Promise 风格 cacheLookup）
    const stemV2 = '（多选题）2、以下哪些属于\u3000ＯＳＩ\u3000七层模型？';
    const fpV2 = '89a2e85a9a1cca35ec28c4bac130337e';
    const { api, win, xhrCalls } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(fp) {
          return Promise.resolve(fp === fpV2 ? {
            fp: fpV2, type: 'multiple', stem: stemV2,
            options: ['网络层', '物理层', '数据链路层', '传输层'],
            answer: ['物理层', '传输层'],
            confidence: 0.95
          } : null);
        }
      }
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qEl = createTiMuChoice(innerWin.document, {
      title: stemV2, type: '1',
      // 打乱顺序：索引 0=传输层, 1=网络层, 2=数据链路层, 3=物理层
      options: ['A. 传输层', 'B. 网络层', 'C. 数据链路层', 'D. 物理层'],
      name: 'mc_shuf'
    });
    innerWin.document.body.appendChild(qEl);
    let submits = 0;
    innerWin.btnBlueSubmit = () => { submits++; };
    await api.workTask(createWorkIframeChain(win, innerWin));
    const cbs = qEl.querySelectorAll('input[type=checkbox]');
    check('cache hit (shuffled multiple, Promise bridge): selects A & D by text match, 0 AI calls, submits once',
      xhrCalls.length === 0 && cbs[0].checked === true && cbs[1].checked === false && cbs[2].checked === false && cbs[3].checked === true && submits === 1,
      `xhr=${xhrCalls.length} checked=${cbs.map((c) => c.checked)} submits=${submits}`);
  }

  {
    // 7b. quizCacheEnabled=false 不查不写缓存；autoSubmit=false 且全题正常高置信客观题 -> 0 条复核上报
    let lookups = 0;
    let puts = 0;
    let reviews = 0;
    const { api, win, xhrCalls } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: false, minAccuracy: 0.8, quizCacheEnabled: false },
      bridge: {
        cacheLookup(_fp, cb) { lookups++; cb(null); },
        cachePut() { puts++; },
        recordReview() { reviews++; }
      },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.96 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, {
      title: '缓存关闭测试题？', type: '0', options: ['A. 正确项', 'B. 错误项'], name: 'nocache'
    }));
    await api.workTask(createWorkIframeChain(win, innerWin));
    check('quizCacheEnabled=false skips lookup & put, and clean autoSubmit=false emits 0 review items',
      lookups === 0 && puts === 0 && reviews === 0 && xhrCalls.length === 1,
      `lookups=${lookups} puts=${puts} reviews=${reviews} xhr=${xhrCalls.length}`);
  }

  {
    // 7c. newChapterLoop 原生宿主 chapterFinished
    const events = [];
    const { api, win } = loadV3UserscriptForTest({
      url: 'https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=24680&mooc2=1',
      initialConfig: { autoJump: true, autoWork: false, autoVideo: false },
      bridge: {
        chapterFinished(cid, reason) { events.push({ cid, reason }); }
      }
    });
    const nextBtn = new MockElement('button', {}, win.document);
    nextBtn.textContent = '下一节';
    win.document.body.appendChild(nextBtn);
    const cardsWin = createMockWindow('https://mooc1.chaoxing.com/knowledge/cards?chapterId=24680');
    await api.newChapterLoop(cardsWin);
    check('newChapterLoop with native __cxBridge.chapterFinished notifies host and skips DOM next click',
      events.length === 1 && events[0].cid === '24680' && events[0].reason === 'tasks_done' && nextBtn.clickCount === 0,
      JSON.stringify(events) + ' nextClicks=' + nextBtn.clickCount);
  }

  {
    // 7d. tryPopupQuiz 主观题拒绝 (contains_subjective) 且只上报问题题
    const reviews = [];
    const { api, win } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      bridge: {
        recordReview(it) { reviews.push(it); }
      },
      onXhr: makeAiResponder(() => ({ answer: '主观弹题参考答案', confidence: 0.95 }))
    });
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    const qSubj = createTiMuText(win.document, { title: '弹题简答：请简述 TCP 三次握手', type: '4', blanks: 1, useUE: false, prefix: 'popsubj' });
    const submitBtn = new MockElement('button', {}, win.document);
    submitBtn.textContent = '提交';
    popup.appendChild(qSubj.wrap);
    popup.appendChild(submitBtn);
    win.document.body.appendChild(popup);

    await api.tryPopupQuiz([win], null);
    const audit = api.getSubmitPolicyAudit();
    check('tryPopupQuiz(subjective): rejected with contains_subjective, 0 submit, reported to review queue',
      audit.length === 1 && audit[0].reason === 'contains_subjective' && submitBtn.clickCount === 0
      && reviews.length === 1 && reviews[0].reason === 'contains_subjective',
      `audit=${JSON.stringify(audit)} submits=${submitBtn.clickCount} reviews=${JSON.stringify(reviews)}`);
  }

  // =========================================================================
  // 8. Fix Round 1 回归：单次剥离("A. A tree" vs "B. tree")、GUARD_PAUSED 任务间中止与恢复、单链接模式 autoJump
  // =========================================================================
  {
    // 8a. 严格单次 stripOptionPrefix：["A. A tree", "B. tree"] 写缓存 -> 乱序 ["A. tree", "B. A tree"] 命中精准选 B("A tree")
    const sharedCache = new Map();
    const stem = 'Which data structure has no cycles?';

    // 第一轮：AI 回答 A ("A. A tree") -> 写入缓存，剥离一次前缀存为 ["A tree"]
    const envWrite = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(fp, cb) { cb(sharedCache.get(fp) || null); },
        cachePut(entry) { sharedCache.set(entry.fp, entry); }
      },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.95 }))
    });
    const inner1 = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    inner1.document.body.appendChild(createTiMuChoice(inner1.document, {
      title: stem, type: '0', options: ['A. A tree', 'B. tree'], name: 'atree1'
    }));
    await envWrite.api.workTask(createWorkIframeChain(envWrite.win, inner1));
    const storedEntry = Array.from(sharedCache.values())[0];
    check('single-strip write: stores "A tree" intact (not stripped to "tree")',
      storedEntry && Array.isArray(storedEntry.answer) && storedEntry.answer.length === 1 && storedEntry.answer[0] === 'A tree'
      && Array.isArray(storedEntry.options) && storedEntry.options[0] === 'A tree' && storedEntry.options[1] === 'tree',
      JSON.stringify(storedEntry));

    // 第二轮：乱序页面 ["A. tree", "B. A tree"] -> 缓存命中且不二次剥离，精准勾选索引 1 ("B. A tree") 而非索引 0 ("A. tree")
    const envRead = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8, quizCacheEnabled: true },
      bridge: {
        cacheLookup(fp, cb) { cb(sharedCache.get(fp) || null); },
        cachePut(entry) { sharedCache.set(entry.fp, entry); }
      },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.99 }))
    });
    const inner2 = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qShuffled = createTiMuChoice(inner2.document, {
      title: stem, type: '0', options: ['A. tree', 'B. A tree'], name: 'atree2'
    });
    inner2.document.body.appendChild(qShuffled);
    let submits2 = 0;
    inner2.btnBlueSubmit = () => { submits2++; };
    await envRead.api.workTask(createWorkIframeChain(envRead.win, inner2));
    const radios2 = qShuffled.querySelectorAll('input[type=radio]');
    check('single-strip shuffled hit: selects B ("B. A tree") instead of A ("A. tree") with 0 AI calls',
      envRead.xhrCalls.length === 0 && radios2[0].checked === false && radios2[1].checked === true && submits2 === 1,
      `xhr=${envRead.xhrCalls.length} checked=${radios2.map((r) => r.checked)} submits=${submits2}`);
  }

  {
    // 8b. GUARD_PAUSED 章节任务间立即中止并清空 lastIframeUrl，恢复后重扫同一章节完成剩余任务与 chapterFinished
    const finished = [];
    const { api, win } = loadV3UserscriptForTest({
      url: 'https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=777&mooc2=1',
      rules: { pollMs: 50 },
      initialConfig: { autoJump: true, autoWork: false, autoVideo: false },
      bridge: {
        chapterFinished(cid, reason) { finished.push({ cid, reason }); }
      }
    });
    const chapterFrame = new MockElement('iframe', { id: 'iframe' }, win.document);
    const cardsWin = createMockWindow('https://mooc1.chaoxing.com/knowledge/cards?chapterId=777');

    let task1Runs = 0;
    let task2Runs = 0;
    const job1 = new MockElement('div', {}, cardsWin.document);
    job1.appendChild(new MockElement('span', { class: 'ans-job-icon' }, cardsWin.document));
    const pdf1 = new MockElement('iframe', { src: 'https://mooc1.chaoxing.com/ananas/modules/pdf/index.html' }, cardsWin.document);
    const pdfWin1 = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/pdf/index.html');
    pdfWin1.scrollTo = () => {
      task1Runs++;
      job1.classList.add('ans-job-finished');
      // 第 1 个任务刚完成即触发无 Wi-Fi 护栏暂停
      if (task1Runs === 1) win.__cxGuardPause(true, 'no_wifi');
    };
    pdf1.contentWindow = pdfWin1;
    pdf1.contentDocument = pdfWin1.document;
    job1.appendChild(pdf1);

    const job2 = new MockElement('div', {}, cardsWin.document);
    job2.appendChild(new MockElement('span', { class: 'ans-job-icon' }, cardsWin.document));
    const pdf2 = new MockElement('iframe', { src: 'https://mooc1.chaoxing.com/ananas/modules/pdf/index.html' }, cardsWin.document);
    const pdfWin2 = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/pdf/index.html');
    pdfWin2.scrollTo = () => {
      task2Runs++;
      job2.classList.add('ans-job-finished');
    };
    pdf2.contentWindow = pdfWin2;
    pdf2.contentDocument = pdfWin2.document;
    job2.appendChild(pdf2);

    cardsWin.document.body.appendChild(job1);
    cardsWin.document.body.appendChild(job2);
    chapterFrame.contentWindow = cardsWin;
    chapterFrame.contentDocument = cardsWin.document;
    win.document.body.appendChild(chapterFrame);

    const ctrl = api.startWatch();
    const wait1 = Date.now();
    while (task1Runs === 0 && Date.now() - wait1 < 1500) {
      await new Promise((r) => setTimeout(r, 30));
    }
    await new Promise((r) => setTimeout(r, 200));
    const pausedBlockedTask2 = task1Runs === 1 && task2Runs === 0 && finished.length === 0;

    // 恢复护栏暂停 -> 应重扫同一章节 URL，完成 task2 并上报 chapterFinished
    win.__cxGuardPause(false, '');
    const wait2 = Date.now();
    while (finished.length === 0 && Date.now() - wait2 < 2000) {
      await new Promise((r) => setTimeout(r, 30));
    }
    ctrl.dispose();
    check('GUARD_PAUSED halts between chapter tasks, resets lastIframeUrl, and resumes cleanly to chapterFinished',
      pausedBlockedTask2 && task2Runs > 0 && finished.length === 1 && finished[0].cid === '777',
      `pausedBlocked=${pausedBlockedTask2} t1=${task1Runs} t2=${task2Runs} fin=${JSON.stringify(finished)}`);
  }

  {
    // 8c. 单链接模式 (window.__cxPlanMode === false)：即使存在 __cxBridge.chapterFinished 也回退 clickNextSection
    const events = [];
    const { api, win } = loadV3UserscriptForTest({
      url: 'https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=555&mooc2=1',
      initialConfig: { autoJump: true, autoWork: false, autoVideo: false },
      bridge: {
        chapterFinished(cid, reason) { events.push({ cid, reason }); }
      }
    });
    win.__cxPlanMode = false;
    const nextBtn = new MockElement('div', { class: 'nextChapter' }, win.document);
    nextBtn.textContent = '下一节';
    win.document.body.appendChild(nextBtn);
    const cardsWin = createMockWindow('https://mooc1.chaoxing.com/knowledge/cards?chapterId=555');
    const wrap = new MockElement('div', { class: 'ans-job-finished' }, cardsWin.document);
    wrap.appendChild(new MockElement('span', { class: 'ans-job-icon' }, cardsWin.document));
    cardsWin.document.body.appendChild(wrap);
    const frame = new MockElement('iframe', { id: 'iframe' }, win.document);
    frame.contentWindow = cardsWin;
    frame.contentDocument = cardsWin.document;
    win.document.body.appendChild(frame);

    await api.chapterLoop(frame);
    check('single-URL mode (__cxPlanMode=false) falls back to clickNextSection instead of chapterFinished',
      events.length === 0 && nextBtn.clickCount === 1,
      `events=${JSON.stringify(events)} nextClicks=${nextBtn.clickCount}`);
  }

  // =========================================================================
  // 9. Final-Review 回归：真实 Android WebView (*Raw only + window.__cxBridge) status/log/progress 透传 & paused_no_wifi 不计入 AI 熔断
  // =========================================================================
  {
    // 9a. 模拟真实 Android WebView：AndroidBridge 仅暴露 *Raw 方法（无 studyStatus/studyLog/studyProgress），
    //     window.__cxBridge 暴露 status/log/progress 转发至 *Raw
    const rawStatus = [];
    const rawLog = [];
    const rawProgress = [];
    const token = 'test-token-192bit';
    const rawOnlyAndroidBridge = {
      studyStatusRaw(t, s) { rawStatus.push({ t, s }); },
      studyLogRaw(t, m, l) { rawLog.push({ t, m, l }); },
      studyProgressRaw(t, c, d, p) { rawProgress.push({ t, c, d, p }); }
    };
    const cxBridge = {
      status(s) { rawOnlyAndroidBridge.studyStatusRaw(token, String(s)); },
      log(m, l) { rawOnlyAndroidBridge.studyLogRaw(token, String(m), String(l)); },
      progress(c, d, p) { rawOnlyAndroidBridge.studyProgressRaw(token, c | 0, d | 0, !!p); }
    };

    const { api, win } = loadV3UserscriptForTest({
      initialConfig: { autoVideo: true, speed: 1.5 },
      androidBridge: rawOnlyAndroidBridge,
      bridge: cxBridge,
      simulateWebViewReplace: true
    });

    api.setStatus('工作中');
    api.log('AndroidBridge Raw 桥接测试', 'ok');

    const videoFrame = new MockElement('iframe', {}, win.document);
    const vWin = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/video/index.html');
    const vEl = new MockElement('video', { id: 'video_html5_api' }, vWin.document);
    vWin.document.body.appendChild(vEl);
    let endedCb = null;
    vWin.videojs = () => ({
      muted() {},
      playbackRate() {},
      play() {},
      pause() {},
      currentTime() { return 42; },
      duration() { return 180; },
      paused() { return false; },
      on(ev, cb) { if (ev === 'ended') endedCb = cb; },
      off(ev, cb) { if (ev === 'ended' && endedCb === cb) endedCb = null; }
    });
    videoFrame.contentWindow = vWin;
    videoFrame.contentDocument = vWin.document;
    win.document.body.appendChild(videoFrame);

    const vp = api.videoTask(videoFrame, win);
    const waitStart = Date.now();
    while (rawProgress.length === 0 && Date.now() - waitStart < 1500) {
      await new Promise((r) => setTimeout(r, 20));
    }
    if (endedCb) endedCb();
    await vp;

    check('WebView *Raw-only bridge dispatches status/log/progress cleanly via window.__cxBridge',
      rawOnlyAndroidBridge.studyStatus === undefined
      && rawOnlyAndroidBridge.studyLog === undefined
      && rawOnlyAndroidBridge.studyProgress === undefined
      && rawStatus.some((x) => x.t === token && x.s === '工作中')
      && rawLog.some((x) => x.t === token && x.m === 'AndroidBridge Raw 桥接测试' && x.l === 'ok')
      && rawProgress.some((x) => x.t === token && x.c === 42 && x.d === 180 && x.p === false),
      `status=${JSON.stringify(rawStatus)} logCount=${rawLog.length} progress=${JSON.stringify(rawProgress)}`);
  }

  {
    // 9b. channelAI 遇到 paused_no_wifi 护栏拦截时不递增 aiFailCount，不触发 10 分钟熔断
    let mode = 'no_wifi';
    let xhrAttempts = 0;
    const { api } = loadV3UserscriptForTest({
      initialConfig: { aiEnabled: true, aiKey: '__native__', aiUrl: 'https://api.example.com/v1/chat/completions', aiModel: 'gpt-4o-mini' },
      onXhr: (opts) => {
        xhrAttempts++;
        if (mode === 'no_wifi') {
          if (opts.onerror) opts.onerror({ error: 'paused_no_wifi' });
          return;
        }
        if (opts.onload) {
          opts.onload({
            status: 200,
            responseText: JSON.stringify({ choices: [{ message: { content: JSON.stringify({ answer: 'B', confidence: 0.96 }) } }] })
          });
        }
      }
    });
    const sampleQ = { type: '0', title: '护栏恢复测试题', options: ['A. 错', 'B. 对'] };
    for (let i = 0; i < 4; i++) {
      const r = await api.channelAI(sampleQ);
      if (r.form === 'AI(冷却中)') {
        check('channelAI paused_no_wifi does not trip cooldown', false, `tripped on iter ${i}`);
      }
    }
    mode = 'ok';
    const recovered = await api.channelAI(sampleQ);
    check('channelAI paused_no_wifi never increments aiFailCount and recovers immediately after Wi-Fi returns',
      xhrAttempts === 5 && recovered.form === 'AI' && Array.isArray(recovered.answer) && recovered.answer[0] === 'B',
      `attempts=${xhrAttempts} recovered=${JSON.stringify(recovered)}`);
  }

  console.log(`RESULT passed=${passed} failed=${failed}`);
  if (failed > 0) process.exit(1);
}

run().catch((e) => {
  console.error(e);
  process.exit(1);
});
