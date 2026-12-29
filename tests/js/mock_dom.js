'use strict';

const fs = require('fs');
const vm = require('vm');

/**
 * 轻量模拟 DOM / Window / UEditor 环境（纯 Node.js，无第三方依赖）。
 * 仅用于本地 JS 单元测试与答题入口集成模拟测试，不冒充 Android 真机 WebView。
 */
class MockClassList {
  constructor(el) {
    this.el = el;
  }
  _set() {
    return new Set(String(this.el.className || '').split(/\s+/).filter(Boolean));
  }
  _save(set) {
    this.el.className = Array.from(set).join(' ');
  }
  add(...cls) {
    const s = this._set();
    cls.forEach((c) => { if (c) s.add(c); });
    this._save(s);
  }
  remove(...cls) {
    const s = this._set();
    cls.forEach((c) => s.delete(c));
    this._save(s);
  }
  contains(c) {
    return this._set().has(c);
  }
}

class MockElement {
  constructor(tagName, attrs = {}, ownerDocument = null) {
    this.tagName = String(tagName || 'div').toUpperCase();
    this.attributes = {};
    this.children = [];
    this.parentElement = null;
    this.ownerDocument = ownerDocument;
    this.style = {};
    this.hidden = false;
    this.disabled = false;
    this.checked = false;
    this.value = '';
    this.className = '';
    this.id = '';
    this.name = '';
    this.type = '';
    this.src = '';
    this._text = '';
    this._innerHTML = null;
    this._listeners = {};
    this._visible = true;
    this._rect = { width: 100, height: 32, left: 0, top: 0 };
    this.clickCount = 0;
    this.onClickHook = null;
    this.classList = new MockClassList(this);
    this.contentWindow = null;
    this.contentDocument = null;

    Object.keys(attrs || {}).forEach((k) => {
      this.setAttribute(k, attrs[k]);
    });
  }

  get offsetParent() {
    if (!this._visible || this.hidden || this.style.display === 'none') return null;
    let cur = this.parentElement;
    while (cur) {
      if (cur._visible === false || cur.hidden || (cur.style && cur.style.display === 'none')) return null;
      cur = cur.parentElement;
    }
    return this.ownerDocument ? this.ownerDocument.body : {};
  }

  get isContentEditable() {
    const ce = this.getAttribute('contenteditable');
    return ce === 'true' || ce === '';
  }

  get textContent() {
    if (this.children.length === 0) return this._text;
    return this._text + this.children.map((c) => c.textContent).join('');
  }

  set textContent(v) {
    this._text = String(v == null ? '' : v);
    this._innerHTML = null;
    this.children = [];
  }

  get innerText() {
    return this.textContent;
  }

  set innerText(v) {
    this.textContent = v;
  }

  get innerHTML() {
    if (this._innerHTML !== null) return this._innerHTML;
    if (this.children.length === 0) return this._text;
    return this._text + this.children.map((c) => c.outerHTML).join('');
  }

  set innerHTML(v) {
    const raw = String(v == null ? '' : v);
    this._innerHTML = raw;
    this._text = raw.replace(/<[^>]*>/g, '');
    this.children = [];
    // 轻量解析常见子标签（如 initPanel 的 #cxTitle/#cxCfgBtn/#cxLogs 等），供模拟 DOM 查询
    const tagRe = /<([a-zA-Z0-9-]+)([^>]*)>/g;
    let m;
    while ((m = tagRe.exec(raw)) !== null) {
      const tag = m[1];
      const attrRaw = m[2] || '';
      const attrs = {};
      const attrRe = /([a-zA-Z0-9_-]+)\s*=\s*"([^"]*)"/g;
      let am;
      while ((am = attrRe.exec(attrRaw)) !== null) {
        attrs[am[1]] = am[2];
      }
      const child = new MockElement(tag, attrs, this.ownerDocument);
      child.parentElement = this;
      this.children.push(child);
    }
  }

  get outerHTML() {
    const tag = this.tagName.toLowerCase();
    const attrStr = Object.keys(this.attributes)
      .map((k) => `${k}="${String(this.attributes[k]).replace(/"/g, '&quot;')}"`)
      .join(' ');
    return `<${tag}${attrStr ? ' ' + attrStr : ''}>${this.innerHTML}</${tag}>`;
  }

  setAttribute(k, v) {
    const val = v == null ? '' : String(v);
    this.attributes[k] = val;
    if (k === 'id') this.id = val;
    if (k === 'class') this.className = val;
    if (k === 'name') this.name = val;
    if (k === 'type') this.type = val;
    if (k === 'value') this.value = val;
    if (k === 'src') this.src = val;
    if (k === 'disabled') this.disabled = true;
    if (k === 'hidden') this.hidden = true;
  }

  getAttribute(k) {
    if (k === 'id' && this.id) return this.id;
    if (k === 'class' && this.className) return this.className;
    if (k === 'name' && this.name) return this.name;
    if (k === 'type' && this.type) return this.type;
    if (k === 'src' && this.src) return this.src;
    if (Object.prototype.hasOwnProperty.call(this.attributes, k)) return this.attributes[k];
    return null;
  }

  appendChild(child) {
    child.parentElement = this;
    child.ownerDocument = this.ownerDocument;
    const propagateDoc = (node, doc) => {
      node.ownerDocument = doc;
      node.children.forEach((c) => propagateDoc(c, doc));
    };
    propagateDoc(child, this.ownerDocument);
    this.children.push(child);
    return child;
  }

  remove() {
    if (!this.parentElement) return;
    const idx = this.parentElement.children.indexOf(this);
    if (idx >= 0) this.parentElement.children.splice(idx, 1);
    this.parentElement = null;
  }

  contains(other) {
    if (!other) return false;
    let cur = other;
    while (cur) {
      if (cur === this) return true;
      cur = cur.parentElement;
    }
    return false;
  }

  getBoundingClientRect() {
    if (!this._visible || this.hidden || this.style.display === 'none' || this.style.visibility === 'hidden') {
      return { width: 0, height: 0, left: 0, top: 0 };
    }
    return this._rect;
  }

  addEventListener(type, fn) {
    if (!this._listeners[type]) this._listeners[type] = [];
    this._listeners[type].push(fn);
  }

  removeEventListener(type, fn) {
    if (!this._listeners[type]) return;
    this._listeners[type] = this._listeners[type].filter((f) => f !== fn);
  }

  dispatchEvent(ev) {
    const list = this._listeners[ev && ev.type] || [];
    list.forEach((fn) => fn(ev));
    return true;
  }

  focus() {}
  select() {}

  click() {
    this.clickCount++;
    if (this.tagName === 'INPUT') {
      if (this.type === 'radio') {
        // 同名 radio 互斥
        if (this.ownerDocument && this.name) {
          this.ownerDocument.querySelectorAll('input[type=radio]').forEach((r) => {
            if (r.name === this.name) r.checked = false;
          });
        }
        this.checked = true;
      } else if (this.type === 'checkbox') {
        this.checked = !this.checked;
      }
    }
    if (typeof this.onClickHook === 'function') {
      this.onClickHook(this);
    }
    this.dispatchEvent({ type: 'click', target: this });
  }

  matches(selector) {
    return matchSelectorList(this, selector);
  }

  closest(selector) {
    let cur = this;
    while (cur) {
      if (cur.matches(selector)) return cur;
      cur = cur.parentElement;
    }
    return null;
  }

  querySelectorAll(selector) {
    const out = [];
    const walk = (node) => {
      for (const c of node.children) {
        if (matchSelectorList(c, selector)) out.push(c);
        walk(c);
      }
    };
    walk(this);
    return out;
  }

  querySelector(selector) {
    return this.querySelectorAll(selector)[0] || null;
  }
}

function matchSimplePart(el, part) {
  let rest = part.trim();
  if (!rest) return false;
  // 处理 :checked / :not([type])
  const checkedReq = rest.includes(':checked');
  if (checkedReq) {
    if (!el.checked) return false;
    rest = rest.replace(':checked', '');
  }
  const notTypeReq = rest.includes(':not([type])');
  if (notTypeReq) {
    if (el.getAttribute('type') !== null) return false;
    rest = rest.replace(':not([type])', '');
  }
  // 属性选择器 [k=v] / [k^=v] / [k*=v] / [k]
  const attrMatches = [];
  rest = rest.replace(/\[([^\]]+)\]/g, (_, inner) => {
    attrMatches.push(inner);
    return '';
  });
  for (const attrExpr of attrMatches) {
    const m = /^([^=^*]+)(?:(\^=|\*=|=)(["']?)(.*)\3)?$/.exec(attrExpr.trim());
    if (!m) return false;
    const key = m[1].trim();
    const op = m[2];
    const expected = m[4];
    const actual = el.getAttribute(key);
    if (!op) {
      if (actual === null) return false;
    } else if (op === '=') {
      if (actual !== expected) return false;
    } else if (op === '^=') {
      if (actual === null || !actual.startsWith(expected)) return false;
    } else if (op === '*=') {
      if (actual === null || !actual.includes(expected)) return false;
    }
  }
  // id 选择器
  const idMatch = rest.match(/#([A-Za-z0-9_-]+)/);
  if (idMatch) {
    if (el.id !== idMatch[1]) return false;
    rest = rest.replace(idMatch[0], '');
  }
  // class 选择器
  const classMatches = rest.match(/\.[A-Za-z0-9_-]+/g) || [];
  for (const cm of classMatches) {
    if (!el.classList.contains(cm.slice(1))) return false;
    rest = rest.replace(cm, '');
  }
  // tag 选择器
  const tag = rest.trim();
  if (tag && tag !== '*' && el.tagName !== tag.toUpperCase()) return false;
  return true;
}

function matchSingleSelector(el, sel) {
  const tokens = sel.trim().split(/\s+/).filter(Boolean);
  if (!tokens.length) return false;
  if (!matchSimplePart(el, tokens[tokens.length - 1])) return false;
  let cur = el.parentElement;
  for (let i = tokens.length - 2; i >= 0; i--) {
    let found = false;
    while (cur) {
      if (matchSimplePart(cur, tokens[i])) {
        found = true;
        cur = cur.parentElement;
        break;
      }
      cur = cur.parentElement;
    }
    if (!found) return false;
  }
  return true;
}

function matchSelectorList(el, selector) {
  return String(selector || '')
    .split(',')
    .some((s) => matchSingleSelector(el, s));
}

class MockDocument {
  constructor(win) {
    this.defaultView = win;
    this.readyState = 'complete';
    this.title = '测试页面';
    this.head = new MockElement('head', {}, this);
    this.body = new MockElement('body', {}, this);
    this.documentElement = new MockElement('html', {}, this);
    this.documentElement.appendChild(this.head);
    this.documentElement.appendChild(this.body);
    this.fonts = { add() {} };
  }
  createElement(tag) {
    return new MockElement(tag, {}, this);
  }
  getElementById(id) {
    return this.querySelector('#' + id);
  }
  querySelectorAll(sel) {
    return this.documentElement.querySelectorAll(sel);
  }
  querySelector(sel) {
    return this.documentElement.querySelector(sel);
  }
}

function createMockWindow(url = 'https://mooc1.chaoxing.com/mycourse/studentstudy?mooc2=1') {
  const parsed = new URL(url);
  const storage = new Map();
  const win = {
    location: {
      href: parsed.href,
      pathname: parsed.pathname,
      hostname: parsed.hostname,
      protocol: parsed.protocol
    },
    localStorage: {
      getItem: (k) => (storage.has(k) ? storage.get(k) : null),
      setItem: (k, v) => storage.set(k, String(v)),
      removeItem: (k) => storage.delete(k)
    },
    getComputedStyle: (el) => ({
      display: (el && el.style && el.style.display) || (el && el._visible === false ? 'none' : 'block'),
      visibility: (el && el.style && el.style.visibility) || 'visible',
      opacity: (el && el.style && el.style.opacity) || '1'
    }),
    alert: () => {},
    scrollTo: () => {},
    Event: function Event(type, opts) { this.type = type; Object.assign(this, opts || {}); },
    KeyboardEvent: function KeyboardEvent(type, opts) { this.type = type; Object.assign(this, opts || {}); }
  };
  win.document = new MockDocument(win);
  win.window = win;
  win.self = win;
  return win;
}

function createMockUEditor(id, container, textarea, iframe) {
  let content = '';
  const ed = {
    key: id,
    uid: id,
    container: container || null,
    textarea: textarea || null,
    iframe: iframe || null,
    setCalls: [],
    setContent(html) {
      content = String(html == null ? '' : html);
      this.setCalls.push(content);
      if (this.textarea) this.textarea.value = content;
    },
    getContent() {
      return content;
    }
  };
  return ed;
}

/**
 * 在隔离沙盒中加载 userscript.js，并返回 __CX_TEST_API__ 与模拟宿主上下文。
 */
function loadUserscriptForTest(userscriptPath, options = {}) {
  let code = fs.readFileSync(userscriptPath, 'utf8');
  const exportPoint = '  /* __CX_TEST_EXPORT_INJECTION_POINT__ */';
  const auditInjection = `  const SUBMIT_POLICY_AUDIT = [];
  function recordPolicyAudit(summary, decision) {
    SUBMIT_POLICY_AUDIT.push({ entryType: summary && summary.entryType, allowSubmit: decision.allowSubmit, reason: decision.reason, accuracy: decision.accuracy, summary: Object.assign({}, summary) });
    return decision;
  }
  `;
  code = code.replace('  function recordPolicyAudit(summary, decision) { return decision; }', auditInjection);
  const testApi = `  globalThis.__CX_TEST_API__ = {
    evaluateAutoSubmit, isApprovedSubmitDecision, clickContinueButton, clickCloseButton,
    clickConfirmButton, clickSubmitButton, executeApprovedSubmit, parseAIJsonAnswer,
    buildAIPrompt, extractQuizQuestion, extractWorkQuestion, setQuizAnswer,
    setHeuristicAnswer, verifyQuestionAnswer, fillTextAnswer, collectTextTargets,
    collectLogicalTextSlots, findUEInstancesInContainer, workTask, tryPopupQuiz,
    topLevelQuiz, homeworkTask, newChapterLoop, startWatch,
    videoTask, audioTask, chapterLoop, togglePause, decodeFont,
    waitElementLoaded, waitIframeLoaded,
    computeQuizFingerprint, filterOuterElements,
    getSubmitPolicyAudit: () => SUBMIT_POLICY_AUDIT.slice(),
    clearSubmitPolicyAudit: () => { SUBMIT_POLICY_AUDIT.length = 0; },
    getConfig: () => Object.assign({}, CONFIG),
    setConfig: (patch) => { Object.assign(CONFIG, patch || {}); }
  };
  return;`;
  if (!code.includes(exportPoint)) throw new Error('测试注入点不存在');
  code = code.replace(exportPoint, testApi);
  // Accelerate waits only in this isolated test copy; production timing remains unchanged.
  code = code.replace('setTimeout(r, s * 1000)', 'setTimeout(r, 0)');
  if (!options.realSleep) {
    code = code.replace('tid = setTimeout(finish, ms);', 'tid = setTimeout(finish, 0);');
  }
  const win = options.win || createMockWindow(options.url);
  if (options.rules) win.__cxRules = options.rules;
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
    Event: win.Event,
    KeyboardEvent: win.KeyboardEvent,
    GM_xmlhttpRequest: (opts) => {
      xhrCalls.push(opts);
      if (typeof options.onXhr === 'function') {
        options.onXhr(opts);
      } else if (opts && opts.onerror) {
        opts.onerror({ error: 'mock-no-handler' });
      }
    },
  };
  sandbox.globalThis = sandbox;
  win.GM_xmlhttpRequest = sandbox.GM_xmlhttpRequest;

  vm.createContext(sandbox);
  vm.runInContext(code, sandbox, { filename: userscriptPath });

  if (!sandbox.__CX_TEST_API__) {
    throw new Error('userscript.js 未导出 __CX_TEST_API__');
  }
  return {
    api: sandbox.__CX_TEST_API__,
    win,
    sandbox,
    xhrCalls,
    logs
  };
}

module.exports = {
  MockElement,
  MockDocument,
  createMockWindow,
  createMockUEditor,
  loadUserscriptForTest
};
