'use strict';

const fs = require('fs');
const path = require('path');
const {
  MockElement,
  createMockWindow,
  createMockUEditor,
  loadUserscriptForTest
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
  const typeInp = new MockElement('input', { type: 'hidden', name: 'answertype_' + name, value: String(type) }, doc);
  wrap.appendChild(typeInp);

  const ul = new MockElement('ul', {}, doc);
  options.forEach((optText, i) => {
    const li = new MockElement('li', {}, doc);
    const inp = new MockElement('input', {
      type: type === '1' ? 'checkbox' : 'radio',
      name: 'ans_' + name,
      value: String.fromCharCode(65 + i)
    }, doc);
    if (disableInputs) {
      // 模拟 DOM 写入失败（click 后不改变 checked 状态）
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

function createTiMuText(doc, { title, type = '2', blanks = 1, useUE = false, ueWin = null, prefix = 't1', failSlotIdx = -1 }) {
  const wrap = new MockElement('div', { class: 'TiMu' }, doc);
  const titleBox = new MockElement('div', { class: 'Zy_TItle' }, doc);
  titleBox.innerHTML = title;
  wrap.appendChild(titleBox);
  const typeInp = new MockElement('input', { type: 'hidden', name: 'answertype_' + prefix, value: String(type) }, doc);
  wrap.appendChild(typeInp);

  const slots = [];
  for (let i = 0; i < blanks; i++) {
    if (useUE && ueWin) {
      const edBox = new MockElement('div', { class: 'edui-editor', id: `edbox_${prefix}_${i}` }, doc);
      const ta = new MockElement('textarea', { id: `ta_${prefix}_${i}`, name: `ta_${prefix}_${i}` }, doc);
      ta._visible = false;
      edBox.appendChild(ta);
      wrap.appendChild(edBox);
      const ed = createMockUEditor(`ta_${prefix}_${i}`, edBox, ta, null);
      if (i === failSlotIdx) {
        ed.setContent = () => {};
        ed.getContent = () => '';
      }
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
  // D1: test-only switches and API exports must never ship in production source.
  {
    const source = fs.readFileSync(USERSCRIPT_PATH, 'utf8');
    check('D1 production source has no runtime test hook', !source.includes('__CX_TEST_HOOK__'));
    check('D1 production source has no global test API export', !source.includes('__CX_TEST_API__'));
    check('D1 test export seam is inert marker only', source.includes('__CX_TEST_EXPORT_INJECTION_POINT__'));
  }

  // =========================================================================
  // 1. 静态门禁验证：禁止残留 clickButtonByText 或绕过许可的提交调用
  // =========================================================================
  {
    const src = fs.readFileSync(USERSCRIPT_PATH, 'utf8');
    check('no legacy clickButtonByText remains in userscript.js', !src.includes('clickButtonByText'));
    const blueCalls = src.match(/btnBlueSubmit\s*\(/g) || [];
    const submitWorkCalls = src.match(/submitWork\s*\(/g) || [];
    check('btnBlueSubmit only called once inside executeApprovedSubmit', blueCalls.length === 1, 'count=' + blueCalls.length);
    check('submitWork only called once inside executeApprovedSubmit', submitWorkCalls.length === 1, 'count=' + submitWorkCalls.length);
  }

  // =========================================================================
  // 2. workTask 集成模拟测试
  // =========================================================================

  // 2.1 全题通过 + autoSubmit=true -> 必须经过 evaluateAutoSubmit 并触发提交
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.92 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '题目1？', name: 'q1' }));
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '题目2？', name: 'q2' }));
    const submitBtn = new MockElement('button', {}, innerWin.document);
    submitBtn.textContent = '提交';
    innerWin.document.body.appendChild(submitBtn);
    let noSubmitCount = 0;
    innerWin.noSubmit = () => { noSubmitCount++; };

    const iframe = createWorkIframeChain(win, innerWin);
    await api.workTask(iframe);
    const audit = api.getSubmitPolicyAudit();
    check('workTask(valid): evaluateAutoSubmit called once', audit.length === 1 && audit[0].entryType === 'work' && audit[0].allowSubmit === true);
    check('workTask(valid): submit button clicked once & noSubmit not called', submitBtn.clickCount === 1 && noSubmitCount === 0);

    // 2.10 防重入：再次调用同一测验窗口应直接跳过，不重复提交
    await api.workTask(iframe);
    check('workTask(dedup): second invocation skipped without duplicate submit', submitBtn.clickCount === 1 && api.getSubmitPolicyAudit().length === 1);
  }

  // 2.2 autoSubmit=false -> 全部答对但绝不提交，走暂存
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: false, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.99 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '题目1？', name: 'q1' }));
    const submitBtn = new MockElement('button', {}, innerWin.document); submitBtn.textContent = '交卷';
    innerWin.document.body.appendChild(submitBtn);
    let hookSubmits = 0; let noSubmitCount = 0;
    innerWin.btnBlueSubmit = () => { hookSubmits++; };
    innerWin.noSubmit = () => { noSubmitCount++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('workTask(autoSubmit=false): rejected by policy & zero submit', audit.length === 1 && audit[0].reason === 'auto_submit_disabled' && submitBtn.clickCount === 0 && hookSubmits === 0 && noSubmitCount === 1);
  }

  // 2.3 低置信度 -> 拒绝提交（包括 AI 返回非 JSON 导致置信度归 0）
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.65 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '题目1？', name: 'q1' }));
    let hookSubmits = 0;
    innerWin.btnBlueSubmit = () => { hookSubmits++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('workTask(low confidence): rejected & zero submit', audit.length === 1 && audit[0].reason === 'low_confidence' && hookSubmits === 0);

    const parsedFallback = api.parseAIJsonAnswer('0', '我觉得选 A');
    check('parseAIJsonAnswer fallback without JSON gives confidence 0', parsedFallback.confidence === 0);
  }

  // 2.4 页面有 10 道题但只解析成功 1 道（其余 9 道无题干）-> 必须禁止自动提交
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 1.0 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '唯一可解析题？', name: 'q1' }));
    for (let i = 2; i <= 10; i++) {
      // 无题干内容，模拟解析失败的 9 道题
      const badTiMu = new MockElement('div', { class: 'TiMu' }, innerWin.document);
      badTiMu.appendChild(new MockElement('div', { class: 'Zy_TItle' }, innerWin.document));
      innerWin.document.body.appendChild(badTiMu);
    }
    const submitBtn = new MockElement('button', {}, innerWin.document); submitBtn.textContent = '提交';
    innerWin.document.body.appendChild(submitBtn);
    let hookSubmits = 0;
    innerWin.btnBlueSubmit = () => { hookSubmits++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('workTask(1 of 10 parsed): policy receives totalCount=10 parsedCount=1 and REJECTS',
      audit.length === 1 && audit[0].summary.totalCount === 10 && audit[0].summary.parsedCount === 1
      && audit[0].allowSubmit === false && audit[0].reason === 'incomplete_parse'
      && submitBtn.clickCount === 0 && hookSubmits === 0,
      JSON.stringify(audit));
  }

  // 2.5 未作答 / DOM 验证未通过（点击后 checkbox/radio 未处于 checked 状态）-> 禁止自动提交
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.99 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '正常题？', name: 'q1' }));
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '写入无效题？', name: 'q2', disableInputs: true }));
    let hookSubmits = 0;
    innerWin.btnBlueSubmit = () => { hookSubmits++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('workTask(DOM verify failed): answeredCount=1, unverifiedCount=1 -> REJECTED',
      audit.length === 1 && audit[0].summary.answeredCount === 1 && audit[0].summary.unverifiedCount === 1
      && audit[0].allowSubmit === false && audit[0].reason === 'incomplete_answer' && hookSubmits === 0,
      JSON.stringify(audit));
  }

  // 2.6 未解密字体题 -> 禁止自动提交
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 1.0 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '乱码加密题', name: 'q1', encrypted: true }));
    let hookSubmits = 0;
    innerWin.btnBlueSubmit = () => { hookSubmits++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('workTask(unresolved font encryption): REJECTED & zero submit',
      audit.length === 1 && audit[0].reason === 'unresolved_font_encryption' && hookSubmits === 0,
      JSON.stringify(audit));
  }

  // 2.7 未知题型 -> 禁止自动提交
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 1.0 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '正常题？', type: '0', name: 'q1' }));
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '奇怪题型？', type: '99', name: 'q2' }));
    let hookSubmits = 0;
    innerWin.btnBlueSubmit = () => { hookSubmits++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('workTask(unknown question type): unknownTypeCount=1 -> REJECTED',
      audit.length === 1 && audit[0].summary.unknownTypeCount === 1
      && audit[0].reason === 'unknown_question_type' && hookSubmits === 0,
      JSON.stringify(audit));
  }

  // 2.8 多空题：答案不足不得重复首答案、部分填写失败不得判成功、全部成功才通过
  {
    // 2.8a 3空只给2个答案 -> 第3空不得被首答案填充，整题失败且不提交
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: '第一空答案|第二空答案', confidence: 0.95 }))
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qObj = createTiMuText(innerWin.document, { title: '三空题：___、___、___', type: '2', blanks: 3, useUE: false, prefix: 'b3' });
    innerWin.document.body.appendChild(qObj.wrap);
    let hookSubmits = 0;
    innerWin.btnBlueSubmit = () => { hookSubmits++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('workTask(multi-blank shortage): 3rd blank NOT duplicated with 1st answer & REJECTED',
      qObj.slots[2].value === '' && audit.length === 1 && audit[0].allowSubmit === false && audit[0].summary.answeredCount === 0 && hookSubmits === 0,
      `slotValues=${JSON.stringify(qObj.slots.map((s) => s.value))} audit=${JSON.stringify(audit)}`);

    // 2.8b 3空 UEditor 第2空写入失败 -> 整题失败且不提交
    const envFail = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: ['甲答案', '乙答案', '丙答案'], confidence: 0.96 }))
    });
    const innerWin2 = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qObj2 = createTiMuText(innerWin2.document, { title: '三空UE题', type: '2', blanks: 3, useUE: true, ueWin: innerWin2, prefix: 'ue3', failSlotIdx: 1 });
    innerWin2.document.body.appendChild(qObj2.wrap);
    let hookSubmits2 = 0;
    innerWin2.btnBlueSubmit = () => { hookSubmits2++; };

    await envFail.api.workTask(createWorkIframeChain(envFail.win, innerWin2));
    const audit2 = envFail.api.getSubmitPolicyAudit();
    check('workTask(multi-blank partial UE failure): REJECTED & zero submit',
      audit2.length === 1 && audit2[0].allowSubmit === false && audit2[0].summary.answeredCount === 0 && hookSubmits2 === 0,
      JSON.stringify(audit2));

    // 2.8c 3空 UEditor 全部成功（AI 返回数组）-> 3空准确填对且允许提交
    const envOk = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: ['甲答案', '乙答案', '丙答案'], confidence: 0.96 }))
    });
    const innerWin3 = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qObj3 = createTiMuText(innerWin3.document, { title: '三空UE成功题', type: '2', blanks: 3, useUE: true, ueWin: innerWin3, prefix: 'ueok' });
    innerWin3.document.body.appendChild(qObj3.wrap);
    let hookSubmits3 = 0;
    innerWin3.btnBlueSubmit = () => { hookSubmits3++; };

    await envOk.api.workTask(createWorkIframeChain(envOk.win, innerWin3));
    const audit3 = envOk.api.getSubmitPolicyAudit();
    check('workTask(multi-blank all 3 UE verified): all blanks match & approved',
      qObj3.slots[0].getContent() === '甲答案' && qObj3.slots[1].getContent() === '乙答案' && qObj3.slots[2].getContent() === '丙答案'
      && audit3.length === 1 && audit3[0].allowSubmit === true && hookSubmits3 === 1,
      JSON.stringify(qObj3.slots.map((s) => s.getContent())));
  }

  // 2.9 多个独立简答题各自绑定 UEditor 实例 -> 绝不写错位置、绝不互相覆盖
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder((prompt) => {
        if (prompt.includes('第一道简答')) return { answer: '第一道题完整答案', confidence: 0.92 };
        return { answer: '第二道题完整答案', confidence: 0.93 };
      })
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const q1 = createTiMuText(innerWin.document, { title: '第一道简答', type: '4', blanks: 1, useUE: true, ueWin: innerWin, prefix: 'essay1' });
    const q2 = createTiMuText(innerWin.document, { title: '第二道简答', type: '4', blanks: 1, useUE: true, ueWin: innerWin, prefix: 'essay2' });
    innerWin.document.body.appendChild(q1.wrap);
    innerWin.document.body.appendChild(q2.wrap);
    let hookSubmits = 0;
    innerWin.btnBlueSubmit = () => { hookSubmits++; };

    await api.workTask(createWorkIframeChain(win, innerWin));
    const audit = api.getSubmitPolicyAudit();
    check('workTask(multiple UE instances): q1 and q2 written to their own UEditor without overwrite and subjective never auto-submits',
      q1.slots[0].getContent() === '第一道题完整答案'
      && q2.slots[0].getContent() === '第二道题完整答案'
      && q1.slots[0].setCalls.length === 1
      && q2.slots[0].setCalls.length === 1
      && audit.length === 1
      && audit[0].allowSubmit === false
      && audit[0].reason === 'contains_subjective'
      && hookSubmits === 0,
      `q1=${q1.slots[0].getContent()} q2=${q2.slots[0].getContent()} audit=${JSON.stringify(audit)} submits=${hookSubmits}`);
  }

  // =========================================================================
  // 3. tryPopupQuiz 集成模拟测试
  // =========================================================================
  {
    // 3.1 autoSubmit=false -> 严禁点击提交或确定按钮
    const { api } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: false, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.95 }))
    });
    const pWin = createMockWindow();
    const popup = createTiMuChoice(pWin.document, { title: '视频弹题：1+1=？', name: 'pop1' });
    popup.classList.add('ans-videoquiz');
    const btnSub = new MockElement('button', {}, pWin.document); btnSub.textContent = '提交';
    const btnConf = new MockElement('button', {}, pWin.document); btnConf.textContent = '确定';
    popup.appendChild(btnSub);
    popup.appendChild(btnConf);
    pWin.document.body.appendChild(popup);
    let playCount = 0;
    const player = { play: () => { playCount++; } };

    await api.tryPopupQuiz([pWin, pWin], player);
    const audit = api.getSubmitPolicyAudit();
    check('tryPopupQuiz(autoSubmit=false): policy rejects & zero submit/confirm click',
      audit.length === 1 && audit[0].entryType === 'popup' && audit[0].reason === 'auto_submit_disabled'
      && btnSub.clickCount === 0 && btnConf.clickCount === 0 && playCount === 0);

    // 重复调用同一弹题（60s 内）直接跳过
    await api.tryPopupQuiz([pWin], player);
    check('tryPopupQuiz(dedup): repeated call skipped within cooldown', api.getSubmitPolicyAudit().length === 1);
  }

  {
    // 3.2 弹题合规 + autoSubmit=true -> 经 evaluateAutoSubmit 批准后点击提交并恢复播放
    const { api } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'B', confidence: 0.91 }))
    });
    const pWin = createMockWindow();
    const popup = createTiMuChoice(pWin.document, { title: '视频弹题：2+2=？', name: 'pop2' });
    popup.classList.add('ans-videoquiz');
    const btnSub = new MockElement('button', {}, pWin.document); btnSub.textContent = '提交';
    const btnCont = new MockElement('button', {}, pWin.document); btnCont.textContent = '继续学习';
    popup.appendChild(btnSub);
    popup.appendChild(btnCont);
    pWin.document.body.appendChild(popup);
    let playCount = 0;

    await api.tryPopupQuiz([pWin], { play: () => { playCount++; } });
    const audit = api.getSubmitPolicyAudit();
    check('tryPopupQuiz(valid): approved, submits, continues and resumes playback',
      audit.length === 1 && audit[0].allowSubmit === true && btnSub.clickCount === 1 && btnCont.clickCount === 1 && playCount === 1);
  }

  {
    // 3.3 弹题低置信度 -> 拒绝提交且不点提交/确定
    const { api } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.5 }))
    });
    const pWin = createMockWindow();
    const popup = createTiMuChoice(pWin.document, { title: '视频弹题：低置信度？', name: 'pop3' });
    popup.classList.add('ans-videoquiz');
    const btnSub = new MockElement('button', {}, pWin.document); btnSub.textContent = '提交';
    popup.appendChild(btnSub);
    pWin.document.body.appendChild(popup);

    await api.tryPopupQuiz([pWin], null);
    const audit = api.getSubmitPolicyAudit();
    check('tryPopupQuiz(low confidence): policy rejects & zero submit',
      audit.length === 1 && audit[0].allowSubmit === false && btnSub.clickCount === 0);
  }

  {
    // 3.4 弹题字体未解密 -> 拒绝提交
    const { api } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 1.0 }))
    });
    const pWin = createMockWindow();
    const popup = createTiMuChoice(pWin.document, { title: '加密弹题', name: 'pop4', encrypted: true });
    popup.classList.add('ans-videoquiz');
    const btnSub = new MockElement('button', {}, pWin.document); btnSub.textContent = '提交';
    popup.appendChild(btnSub);
    pWin.document.body.appendChild(popup);

    await api.tryPopupQuiz([pWin], null);
    const audit = api.getSubmitPolicyAudit();
    check('tryPopupQuiz(unresolved font encryption): policy rejects & zero submit',
      audit.length === 1 && audit[0].reason === 'unresolved_font_encryption' && btnSub.clickCount === 0);
  }

  // =========================================================================
  // 4. topLevelQuiz & newChapterLoop 集成模拟测试
  // =========================================================================
  {
    // 4.1 顶层启发式弹题 autoSubmit=false -> 经 evaluateAutoSubmit 拒绝，严禁点提交/确定
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: false, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: '正确', confidence: 0.95 }))
    });
    const box = new MockElement('div', { class: 'popup-box' }, win.document);
    const stem = new MockElement('p', {}, win.document); stem.textContent = '地球是圆的吗？';
    const ul = new MockElement('ul', {}, win.document);
    const li1 = new MockElement('li', {}, win.document);
    const r1 = new MockElement('input', { type: 'radio', name: 'j1', value: 'true' }, win.document);
    li1.appendChild(r1); const s1 = new MockElement('span', {}, win.document); s1.textContent = '正确'; li1.appendChild(s1);
    const li2 = new MockElement('li', {}, win.document);
    const r2 = new MockElement('input', { type: 'radio', name: 'j1', value: 'false' }, win.document);
    li2.appendChild(r2); const s2 = new MockElement('span', {}, win.document); s2.textContent = '错误'; li2.appendChild(s2);
    ul.appendChild(li1); ul.appendChild(li2);
    const btnSub = new MockElement('button', {}, win.document); btnSub.textContent = '提交';
    const btnConf = new MockElement('button', {}, win.document); btnConf.textContent = '确定';
    box.appendChild(stem); box.appendChild(ul); box.appendChild(btnSub); box.appendChild(btnConf);
    win.document.body.appendChild(box);

    await api.topLevelQuiz();
    const audit = api.getSubmitPolicyAudit();
    check('topLevelQuiz(heuristic, autoSubmit=false): policy rejects & zero submit/confirm click',
      audit.length === 1 && audit[0].entryType === 'topLevel' && audit[0].reason === 'auto_submit_disabled'
      && btnSub.clickCount === 0 && btnConf.clickCount === 0);

    // 4.4 重复触发 topLevelQuiz（如 newChapterLoop 二次调用）不重复请求/处理
    await api.topLevelQuiz();
    check('topLevelQuiz(dedup): second call within cooldown skipped', api.getSubmitPolicyAudit().length === 1);
  }

  {
    // 4.2 顶层启发式弹题合规 + autoSubmit=true -> 批准并提交
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: '正确', confidence: 0.96 }))
    });
    const box = new MockElement('div', { class: 'popup-box' }, win.document);
    const stem = new MockElement('p', {}, win.document); stem.textContent = '水在标准大气压下100度沸腾？';
    const ul = new MockElement('ul', {}, win.document);
    const li1 = new MockElement('li', {}, win.document);
    const r1 = new MockElement('input', { type: 'radio', name: 'j2', value: 'true' }, win.document);
    li1.appendChild(r1); const s1 = new MockElement('span', {}, win.document); s1.textContent = '正确'; li1.appendChild(s1);
    const li2 = new MockElement('li', {}, win.document);
    const r2 = new MockElement('input', { type: 'radio', name: 'j2', value: 'false' }, win.document);
    li2.appendChild(r2); const s2 = new MockElement('span', {}, win.document); s2.textContent = '错误'; li2.appendChild(s2);
    ul.appendChild(li1); ul.appendChild(li2);
    const btnSub = new MockElement('button', {}, win.document); btnSub.textContent = '提交';
    box.appendChild(stem); box.appendChild(ul); box.appendChild(btnSub);
    win.document.body.appendChild(box);

    await api.topLevelQuiz();
    const audit = api.getSubmitPolicyAudit();
    check('topLevelQuiz(heuristic, valid): approved & submitted once',
      audit.length === 1 && audit[0].allowSubmit === true && r1.checked === true && btnSub.clickCount === 1);
  }

  {
    // 4.3 newChapterLoop 连续触发顶层 .TiMu（先调一次，点学习检测无 work iframe 又调一次）-> 仅处理一次
    const { api, win, xhrCalls } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, autoJump: false, autoVideo: false, minAccuracy: 0.8 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.94 }))
    });
    win.document.body.appendChild(createTiMuChoice(win.document, { title: '顶层测验题1？', name: 'top1' }));
    const submitBtn = new MockElement('button', {}, win.document); submitBtn.textContent = '提交';
    win.document.body.appendChild(submitBtn);

    const cardsWin = createMockWindow('https://mooc1.chaoxing.com/knowledge/cards');
    const tabBtn = new MockElement('div', {}, cardsWin.document); tabBtn.textContent = '学习检测';
    cardsWin.document.body.appendChild(tabBtn);

    await api.newChapterLoop(cardsWin);
    const audit = api.getSubmitPolicyAudit();
    check('newChapterLoop(topLevel dedup): AI called once & submitted once despite double topLevelQuiz call',
      xhrCalls.length === 1 && audit.length === 1 && submitBtn.clickCount === 1,
      `xhr=${xhrCalls.length} audit=${audit.length} submit=${submitBtn.clickCount}`);
  }

  {
    // 4.4 多选题防双击反选 + 部分选项未命中拒绝提交
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.8 },
      onXhr: makeAiResponder((prompt) => {
        if (prompt.includes('完整多选')) return { answer: 'AC', confidence: 0.95 };
        return { answer: 'AD', confidence: 0.95 }; // 只有 3 个选项 A/B/C，D 不存在 -> 部分匹配必须失败
      })
    });
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qOk = createTiMuChoice(innerWin.document, { title: '完整多选？', type: '1', options: ['甲', '乙', '丙'], name: 'mc1' });
    innerWin.document.body.appendChild(qOk);
    let submitsOk = 0;
    innerWin.btnBlueSubmit = () => { submitsOk++; };
    await api.workTask(createWorkIframeChain(win, innerWin));
    const cbs = qOk.querySelectorAll('input[type=checkbox]');
    check('workTask(multi-choice): checkboxes A&C stay checked without double-click toggle-off',
      cbs[0].checked === true && cbs[1].checked === false && cbs[2].checked === true && submitsOk === 1);

    const innerWinBad = createMockWindow('https://mooc1.chaoxing.com/mooc-ans/api/work');
    const qBad = createTiMuChoice(innerWinBad.document, { title: '残缺多选？', type: '1', options: ['甲', '乙', '丙'], name: 'mc2' });
    innerWinBad.document.body.appendChild(qBad);
    let submitsBad = 0;
    innerWinBad.btnBlueSubmit = () => { submitsBad++; };
    await api.workTask(createWorkIframeChain(win, innerWinBad));
    check('workTask(multi-choice partial match): rejected & zero submit', submitsBad === 0);
  }

  // =========================================================================
  // 5. homeworkTask 集成模拟测试（永不自动交卷 + autoWork/加密/防重入检查）
  // =========================================================================
  {
    const { api, win, xhrCalls } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true, minAccuracy: 0.5 },
      onXhr: makeAiResponder(() => ({ answer: '作业参考答案', confidence: 0.99 }))
    });
    const qLi = new MockElement('div', { class: 'questionLi' }, win.document);
    const mark = new MockElement('div', { class: 'mark_name' }, win.document);
    mark.innerHTML = '<span>1.</span>请简述软件工程三要素';
    const typeInp = new MockElement('input', { type: 'hidden', name: 'answertype_h1', value: '4' }, win.document);
    const ta = new MockElement('textarea', { name: 'hw_1' }, win.document);
    qLi.appendChild(mark); qLi.appendChild(typeInp); qLi.appendChild(ta);
    const submitBtn = new MockElement('button', {}, win.document); submitBtn.textContent = '提交';
    win.document.body.appendChild(qLi);
    win.document.body.appendChild(submitBtn);

    await api.homeworkTask();
    const audit = api.getSubmitPolicyAudit();
    check('homeworkTask: fills and verifies answer but NEVER auto submits',
      ta.value === '作业参考答案' && audit.length === 1 && audit[0].reason === 'homework_manual_only' && submitBtn.clickCount === 0);

    const callsBefore = xhrCalls.length;
    await api.homeworkTask();
    check('homeworkTask(dedup): second invocation skipped', xhrCalls.length === callsBefore);
  }

  {
    // 5.2 homeworkTask autoWork=false 与字体加密未解密中止
    const envOff = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: false, autoSubmit: true },
      onXhr: makeAiResponder(() => ({ answer: '不应调用', confidence: 1.0 }))
    });
    const qLiOff = new MockElement('div', { class: 'questionLi' }, envOff.win.document);
    const markOff = new MockElement('div', { class: 'mark_name' }, envOff.win.document);
    markOff.innerHTML = '<span>1.</span>题目';
    qLiOff.appendChild(markOff);
    envOff.win.document.body.appendChild(qLiOff);
    await envOff.api.homeworkTask();
    check('homeworkTask(autoWork=false): skips without calling AI', envOff.xhrCalls.length === 0);

    const envEnc = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: true },
      onXhr: makeAiResponder(() => ({ answer: '不应写入乱码', confidence: 1.0 }))
    });
    const qLiEnc = new MockElement('div', { class: 'questionLi' }, envEnc.win.document);
    const markEnc = new MockElement('div', { class: 'mark_name' }, envEnc.win.document);
    const encSpan = new MockElement('span', { class: 'font-cxsecret' }, envEnc.win.document);
    encSpan.textContent = '加密乱码';
    markEnc.appendChild(encSpan);
    const taEnc = new MockElement('textarea', { name: 'hw_enc' }, envEnc.win.document);
    qLiEnc.appendChild(markEnc); qLiEnc.appendChild(taEnc);
    envEnc.win.document.body.appendChild(qLiEnc);
    await envEnc.api.homeworkTask();
    check('homeworkTask(unresolved font encryption): aborts without filling or calling AI',
      envEnc.xhrCalls.length === 0 && taEnc.value === '');
  }

  // =========================================================================
  // 6. 重复注入 startWatch 单实例守卫测试
  // =========================================================================
  {
    const { api } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: false }
    });
    const ctrl1 = api.startWatch();
    const ctrl2 = api.startWatch();
    check('startWatch repeated injection disposes previous controller', ctrl1.disposed === true && ctrl2.disposed === false);
    ctrl2.dispose();
  }

  console.log(`RESULT passed=${passed} failed=${failed}`);
  if (failed > 0) process.exit(1);
}

run().catch((e) => {
  console.error(e);
  process.exit(1);
});
