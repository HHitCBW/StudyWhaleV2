'use strict';

const path = require('path');
const {
  MockElement,
  createMockWindow,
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

function createTiMuChoice(doc, { title, type = '0', options = ['选项1', '选项2', '选项3'], name = 'q1', encrypted = false }) {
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
    li.appendChild(new MockElement('input', {
      type: type === '1' ? 'checkbox' : 'radio',
      name: 'ans_' + name,
      value: String.fromCharCode(65 + i)
    }, doc));
    const after = new MockElement('span', { class: 'after' }, doc);
    after.textContent = optText;
    li.appendChild(after);
    ul.appendChild(li);
  });
  wrap.appendChild(ul);
  return wrap;
}

(async function run() {
  // T01 (AUD-C01): 原型链/Proxy 伪造令牌拒签 + Claim 严格一次性消费
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { autoSubmit: true, minAccuracy: 0.6 }
    });
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    const btn = new MockElement('button', {}, win.document);
    btn.textContent = '提交';
    popup.appendChild(btn);
    win.document.body.appendChild(popup);

    const valid = api.evaluateAutoSubmit({
      entryType: 'popup', totalCount: 1, parsedCount: 1, answeredCount: 1,
      confidenceSum: 0.9, hasUnresolvedEncryption: false
    }, api.getConfig(), { win, root: popup });

    const protoForged = Object.create(valid);
    const proxyForged = new Proxy(valid, {});
    check('T01a AUD-C01: Object.create forged decision rejected', api.isApprovedSubmitDecision(protoForged) === false);
    check('T01b AUD-C01: Proxy forged decision rejected', api.isApprovedSubmitDecision(proxyForged) === false);
    check('T01c AUD-C01: executeApprovedSubmit rejects forged prototype', await api.executeApprovedSubmit(win, popup, protoForged, { scopeOnly: true }) === false);

    const first = await api.executeApprovedSubmit(win, popup, valid, { scopeOnly: true });
    const replay = await api.executeApprovedSubmit(win, popup, valid, { scopeOnly: true });
    check('T01d AUD-C01: valid claim consumed once and replay rejected', first === true && replay === false && btn.clickCount === 1);
  }

  // T02 (AUD-C02): TOCTOU —— 异步空窗期间关闭 autoSubmit 或同节点换题，过期 Claim 被拒
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { autoSubmit: true, minAccuracy: 0.6 }
    });
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    const qText = new MockElement('div', {}, win.document);
    qText.textContent = '旧题目：1+1=?';
    const btn = new MockElement('button', {}, win.document);
    btn.textContent = '提交';
    popup.appendChild(qText);
    popup.appendChild(btn);
    win.document.body.appendChild(popup);

    const claim1 = api.evaluateAutoSubmit({
      entryType: 'popup', totalCount: 1, parsedCount: 1, answeredCount: 1,
      confidenceSum: 0.95, hasUnresolvedEncryption: false
    }, api.getConfig(), { win, root: popup });
    win.__cxApplyConfig({ autoSubmit: false });
    const res1 = await api.executeApprovedSubmit(win, popup, claim1, { scopeOnly: true });
    check('T02a AUD-C02: revoking autoSubmit invalidates pending claim', res1 === false && btn.clickCount === 0);

    win.__cxApplyConfig({ autoSubmit: true });
    const claim2 = api.evaluateAutoSubmit({
      entryType: 'popup', totalCount: 1, parsedCount: 1, answeredCount: 1,
      confidenceSum: 0.95, hasUnresolvedEncryption: false
    }, api.getConfig(), { win, root: popup });
    // 同节点原地换题
    qText.textContent = '新题目：2+2=?';
    const res2 = await api.executeApprovedSubmit(win, popup, claim2, { scopeOnly: true });
    check('T02b AUD-C02: mutating quiz content in-place invalidates claim', res2 === false && btn.clickCount === 0);
  }

  // T03 (AUD-C03): 提交发出后确认阶段抛错，workTask 仍标记 done 不回滚 idle 防重交
  {
    let blueCalls = 0;
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.95 }))
    });
    const outerFrame = new MockElement('iframe', {}, win.document);
    const outerWin = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/work/index.html');
    const innerFrame = new MockElement('iframe', {}, outerWin.document);
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/work/doHomeWorkNew');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '测验题1' }));
    innerWin.btnBlueSubmit = () => {
      blueCalls++;
      // 模拟提交后页面销毁，导致确认阶段访问 querySelectorAll 抛异常
      innerWin.document.querySelectorAll = () => { throw new Error('iframe detached'); };
    };
    innerFrame.contentWindow = innerWin;
    innerFrame.contentDocument = innerWin.document;
    outerWin.document.body.appendChild(innerFrame);
    outerFrame.contentWindow = outerWin;
    outerFrame.contentDocument = outerWin.document;

    await api.workTask(outerFrame);
    await api.workTask(outerFrame);
    check('T03 AUD-C03: confirm exception keeps workState done and prevents duplicate submit',
      innerWin.__cxWorkState === 'done' && blueCalls === 1);
  }

  // T04 (AUD-C04): btnBlueSubmit 抛错不回退点击 DOM 提交按钮（消除单次 Claim 双重提交）
  {
    let blueCalls = 0;
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { autoSubmit: true, minAccuracy: 0.6 }
    });
    const btn = new MockElement('button', {}, win.document);
    btn.textContent = '提交';
    win.document.body.appendChild(btn);
    win.btnBlueSubmit = () => {
      blueCalls++;
      throw new Error('post-submit js error');
    };
    const claim = api.evaluateAutoSubmit({
      entryType: 'work', totalCount: 1, parsedCount: 1, answeredCount: 1,
      confidenceSum: 0.9, hasUnresolvedEncryption: false
    }, api.getConfig(), { win, root: win.document.body });

    const res = await api.executeApprovedSubmit(win, null, claim, { allowGlobalHooks: true });
    check('T04 AUD-C04: throwing btnBlueSubmit never falls back to DOM submit button',
      res === true && blueCalls === 1 && btn.clickCount === 0);
  }

  // T05 & T06 (AUD-C05 / PROBE-01 & PROBE-02): .ans-videoquiz > .TiMu 与 div.custom-modal > .TiMu 冷却期内绝不降级重交
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.95 }))
    });
    const outer = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    const timu = createTiMuChoice(win.document, { title: '弹题1：太阳从哪边升起？', options: ['东', '西'] });
    const btn = new MockElement('button', {}, win.document);
    btn.textContent = '提交';
    outer.appendChild(timu);
    outer.appendChild(btn);
    win.document.body.appendChild(outer);

    await api.tryPopupQuiz([win], { play() {} });
    await api.tryPopupQuiz([win], { play() {} });
    check('T05 AUD-C05a: .ans-videoquiz > .TiMu never double-submits via selector fallback', btn.clickCount === 1);
  }
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.95 }))
    });
    const customModal = new MockElement('div', { class: 'custom-modal' }, win.document);
    const timu = createTiMuChoice(win.document, { title: '自定义弹题：水的化学式是什么？', options: ['H2O', 'CO2'] });
    const btn = new MockElement('button', {}, win.document);
    btn.textContent = '提交';
    timu.appendChild(btn);
    customModal.appendChild(timu);
    win.document.body.appendChild(customModal);

    await api.tryPopupQuiz([win], { play() {} });
    await api.tryPopupQuiz([win], { play() {} });
    check('T06 AUD-C05b: div.custom-modal > .TiMu never double-submits via heuristicFindQuiz ancestor capture',
      btn.clickCount === 1 && api.getSubmitPolicyAudit().length === 1);
  }

  // T07 (AUD-C06 / PROBE-05): clickCloseButton 绝不误点「取消」或「暂不提交」
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { autoSubmit: true, minAccuracy: 0.6 }
    });
    const modal = new MockElement('div', { class: 'confirm-modal' }, win.document);
    const cancelBtn = new MockElement('button', {}, win.document);
    cancelBtn.textContent = '取消';
    const deferBtn = new MockElement('button', {}, win.document);
    deferBtn.textContent = '暂不提交';
    modal.appendChild(cancelBtn);
    modal.appendChild(deferBtn);
    win.document.body.appendChild(modal);

    const clicked = api.clickCloseButton(win, modal, { scopeOnly: true });
    check('T07 AUD-C06: clickCloseButton never clicks 取消 or 暂不提交',
      clicked === false && cancelBtn.clickCount === 0 && deferBtn.clickCount === 0);
  }

  // T08 (AUD-C07 / PROBE-07): tryPopupQuiz 与 topLevelQuiz 互斥，且 topLevelQuiz 只作答新增题目
  {
    let aiCount = 0;
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => { aiCount++; return { answer: 'A', confidence: 0.95 }; })
    });
    const q1 = createTiMuChoice(win.document, { title: '顶层题1？', name: 'top1' });
    const btn = new MockElement('button', {}, win.document);
    btn.textContent = '提交';
    q1.appendChild(btn);
    win.document.body.appendChild(q1);

    await Promise.all([api.tryPopupQuiz([win], null), api.topLevelQuiz()]);
    check('T08a AUD-C07: concurrent tryPopupQuiz and topLevelQuiz mutually exclusive', btn.clickCount === 1 && aiCount === 1);

    // 新增第 2 题，再次调 topLevelQuiz 只应请求第 2 题 1 次 AI
    const q2 = createTiMuChoice(win.document, { title: '顶层题2？', name: 'top2' });
    win.document.body.appendChild(q2);
    await api.topLevelQuiz();
    check('T08b AUD-C07: topLevelQuiz only processes newly added question without re-running old one', aiCount === 2);
  }

  // T09 (AUD-C08 / PROBE-12): 弹窗内无继续/关闭按钮时绝不逃逸点击文档级按钮
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.95 }))
    });
    const outsideContinue = new MockElement('button', {}, win.document);
    outsideContinue.textContent = '继续学习';
    const outsideClose = new MockElement('button', {}, win.document);
    outsideClose.textContent = '关闭';
    win.document.body.appendChild(outsideContinue);
    win.document.body.appendChild(outsideClose);

    const popup = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    popup.appendChild(createTiMuChoice(win.document, { title: '弹题无关闭按钮？' }));
    const submitBtn = new MockElement('button', {}, win.document);
    submitBtn.textContent = '提交';
    popup.appendChild(submitBtn);
    win.document.body.appendChild(popup);

    await api.tryPopupQuiz([win], { play() {} });
    check('T09 AUD-C08: popup continue/close stays strictly inside popup scope',
      submitBtn.clickCount === 1 && outsideContinue.clickCount === 0 && outsideClose.clickCount === 0);
  }

  // T10 (AUD-C09): disabled <button> 内层 <span class="btn"> 不可点击 + 图片题指纹区分
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { autoSubmit: true, minAccuracy: 0.6 }
    });
    const host = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    const disBtn = new MockElement('button', { disabled: 'disabled' }, win.document);
    const innerSpan = new MockElement('span', { class: 'btn' }, win.document);
    innerSpan.textContent = '提交';
    disBtn.appendChild(innerSpan);
    host.appendChild(disBtn);
    win.document.body.appendChild(host);

    const claim = api.evaluateAutoSubmit({
      entryType: 'popup', totalCount: 1, parsedCount: 1, answeredCount: 1,
      confidenceSum: 0.9, hasUnresolvedEncryption: false
    }, api.getConfig(), { win, root: host });
    const ok = await api.executeApprovedSubmit(win, host, claim, { scopeOnly: true });
    check('T10a AUD-C09: inner span inside disabled button rejected', ok === false && innerSpan.clickCount === 0);

    const imgBox1 = new MockElement('div', {}, win.document);
    imgBox1.appendChild(new MockElement('img', { src: 'https://img.chaoxing.com/q1.png' }, win.document));
    const imgBox2 = new MockElement('div', {}, win.document);
    imgBox2.appendChild(new MockElement('img', { src: 'https://img.chaoxing.com/q2.png' }, win.document));
    check('T10b AUD-C09: image-only quiz fingerprints do not collide',
      api.computeQuizFingerprint(imgBox1) !== api.computeQuizFingerprint(imgBox2));
  }

  // T11 (AUD-C10 / PROBE-08a): 嵌套 .TiMu > .TiMu 过滤不重复计数
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { autoSubmit: true, minAccuracy: 0.6 }
    });
    const outer = new MockElement('div', { class: 'TiMu' }, win.document);
    const inner = new MockElement('div', { class: 'TiMu' }, win.document);
    outer.appendChild(inner);
    win.document.body.appendChild(outer);
    const filtered = api.filterOuterElements([outer, inner]);
    check('T11 AUD-C10: nested .TiMu > .TiMu filtered to outer element only',
      filtered.length === 1 && filtered[0] === outer);
  }

  // T12 (AUD-E02 / PROBE-16): 二次注入 ctrl.dispose() 终止旧 videoTask 且共享 SUBMITTED 防重交
  {
    const sharedWin = createMockWindow('https://mooc1.chaoxing.com/mycourse/studentstudy?mooc2=1');
    const inst1 = loadUserscriptForTest(USERSCRIPT_PATH, {
      win: sharedWin,
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.95 }))
    });
    const ctrl1 = inst1.api.startWatch();
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, sharedWin.document);
    popup.appendChild(createTiMuChoice(sharedWin.document, { title: '跨注入弹题？' }));
    const btn = new MockElement('button', {}, sharedWin.document);
    btn.textContent = '提交';
    popup.appendChild(btn);
    sharedWin.document.body.appendChild(popup);

    await inst1.api.tryPopupQuiz([sharedWin], { play() {} });
    check('T12a AUD-E02: gen1 submits popup once', btn.clickCount === 1);

    // 模拟同文档二次注入
    const inst2 = loadUserscriptForTest(USERSCRIPT_PATH, {
      win: sharedWin,
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => ({ answer: 'A', confidence: 0.95 }))
    });
    const ctrl2 = inst2.api.startWatch();
    // 即使抹掉旧 __cxHandledAt，跨注入共享 WeakMap 依然记住该弹窗已提交
    delete popup.__cxHandledAt;
    await inst2.api.tryPopupQuiz([sharedWin], { play() {} });
    check('T12b AUD-E02: gen1 disposed and gen2 respects cross-injection SUBMITTED dedup',
      ctrl1.disposed === true && ctrl2.disposed === false && btn.clickCount === 1);
    ctrl2.dispose();
  }

  // T13 (AUD-E03 / PROBE-15): videoTask 结束取消在途孤儿 tryPopupQuiz，延迟 AI 返回后 0 次提交
  {
    let releaseAi = null;
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: (opts) => {
        releaseAi = () => opts.onload({
          status: 200,
          responseText: JSON.stringify({ choices: [{ message: { content: JSON.stringify({ answer: 'A', confidence: 0.98 }) } }] })
        });
      }
    });
    const videoFrame = new MockElement('iframe', {}, win.document);
    const vWin = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/video/index.html');
    const vEl = new MockElement('video', { id: 'video_html5_api' }, vWin.document);
    vWin.document.body.appendChild(vEl);
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, vWin.document);
    popup.appendChild(createTiMuChoice(vWin.document, { title: '视频孤儿弹题？' }));
    const submitBtn = new MockElement('button', {}, vWin.document);
    submitBtn.textContent = '提交';
    popup.appendChild(submitBtn);
    vWin.document.body.appendChild(popup);

    let endedCb = null;
    vWin.videojs = () => ({
      muted() {}, playbackRate() {}, play() {}, currentTime() { return 10; }, duration() { return 60; },
      paused() { return true; },
      on(ev, cb) { if (ev === 'ended') endedCb = cb; },
      off(ev, cb) { if (ev === 'ended' && endedCb === cb) endedCb = null; }
    });
    videoFrame.contentWindow = vWin;
    videoFrame.contentDocument = vWin.document;
    win.document.body.appendChild(videoFrame);

    const videoPromise = api.videoTask(videoFrame, win);
    // 等待 videoTask 2s 轮询触发 tryPopupQuiz 挂在 AI 上（含 waitIframeLoaded/waitElementLoaded 首次 200ms 轮询）
    const waitStart = Date.now();
    while (typeof releaseAi !== 'function' && Date.now() - waitStart < 3500) {
      await new Promise((r) => setTimeout(r, 50));
    }
    const aiStarted = typeof releaseAi === 'function';
    if (endedCb) endedCb();
    await videoPromise;
    // 视频已结束，现在才释放迟到的 AI 响应
    if (releaseAi) releaseAi();
    await new Promise((r) => setTimeout(r, 50));
    check('T13 AUD-E03: ended videoTask cancels in-flight orphan tryPopupQuiz with 0 submit',
      aiStarted && submitBtn.clickCount === 0);
  }

  // T14 (AUD-E04): videoTask 期间 iframe 脱离文档，有界退出不永久挂起
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { autoVideo: true }
    });
    const videoFrame = new MockElement('iframe', {}, win.document);
    const vWin = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/video/index.html');
    vWin.document.body.appendChild(new MockElement('video', { id: 'video_html5_api' }, vWin.document));
    vWin.videojs = () => ({
      muted() {}, playbackRate() {}, play() {}, currentTime() { return 5; }, duration() { return 60; },
      paused() { return false; }, on() {}, off() {}
    });
    videoFrame.contentWindow = vWin;
    videoFrame.contentDocument = vWin.document;
    win.document.body.appendChild(videoFrame);

    const p = api.videoTask(videoFrame, win);
    setTimeout(() => videoFrame.remove(), 200);
    const race = await Promise.race([
      p.then(() => 'exited'),
      new Promise((r) => setTimeout(() => r('timeout'), 3000))
    ]);
    check('T14 AUD-E04: detached video iframe terminates videoTask instead of hanging forever', race === 'exited');
  }

  // T15 (AUD-E05 / PROBE-13): 暂停中断后恢复能续跑当前章节 + newChapterLoop 尊重 PAUSED
  {
    let workRuns = 0;
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      rules: { pollMs: 50 },
      initialConfig: { autoWork: true, autoJump: false, autoSubmit: false }
    });
    const chapterFrame = new MockElement('iframe', { id: 'iframe' }, win.document);
    const cardsWin = createMockWindow('https://mooc1.chaoxing.com/knowledge/cards?id=1');
    const jobWrap = new MockElement('div', {}, cardsWin.document);
    jobWrap.appendChild(new MockElement('span', { class: 'ans-job-icon' }, cardsWin.document));
    const taskFrame = new MockElement('iframe', { src: 'https://mooc1.chaoxing.com/ananas/modules/pdf/index.html' }, cardsWin.document);
    const pdfWin = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/pdf/index.html');
    pdfWin.scrollTo = () => { workRuns++; };
    taskFrame.contentWindow = pdfWin;
    taskFrame.contentDocument = pdfWin.document;
    jobWrap.appendChild(taskFrame);
    cardsWin.document.body.appendChild(jobWrap);
    chapterFrame.contentWindow = cardsWin;
    chapterFrame.contentDocument = cardsWin.document;
    win.document.body.appendChild(chapterFrame);

    // 启动前先暂停，触发多次轮询不执行；恢复后应立即跑通
    api.togglePause();
    const ctrl = api.startWatch();
    await new Promise((r) => setTimeout(r, 150));
    const runsWhilePaused = workRuns;
    api.togglePause(); // 恢复
    const resumeWaitStart = Date.now();
    while (workRuns === 0 && Date.now() - resumeWaitStart < 1200) {
      await new Promise((r) => setTimeout(r, 50));
    }
    ctrl.dispose();
    check('T15 AUD-E05: paused engine skips chapter and resumes cleanly on unpause',
      runsWhilePaused === 0 && workRuns > 0);
  }

  // T16 (AUD-E06 / PROBE-10): homeworkTask 失败(未解密或全失败)后恢复 idle 允许重试
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true },
      onXhr: (opts) => { if (opts && opts.onerror) opts.onerror({ error: 'network_fail' }); }
    });
    const q1 = new MockElement('div', { class: 'questionLi' }, win.document);
    q1.appendChild(new MockElement('h3', { class: 'mark_name' }, win.document));
    q1.children[0].textContent = '1. (单选题) 测试失败恢复？';
    q1.appendChild(new MockElement('input', { type: 'hidden', name: 'answertype1', value: '0' }, win.document));
    const opt = new MockElement('div', { class: 'answerBg' }, win.document);
    opt.textContent = 'A. 选项1';
    q1.appendChild(opt);
    win.document.body.appendChild(q1);

    await api.homeworkTask();
    check('T16 AUD-E06: homeworkTask resets state to idle when answeredCount is 0',
      win.__cxHomeworkState === 'idle');
  }

  // T17 (AUD-E08): AI 连续失败 3 次触发熔断后，修改配置立即解除冷却
  {
    let mode = 'fail';
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'bad-key', autoWork: true, autoSubmit: false, minAccuracy: 0.6 },
      onXhr: (opts) => {
        if (mode === 'fail') {
          opts.onload({ status: 401, responseText: 'Unauthorized' });
        } else {
          opts.onload({
            status: 200,
            responseText: JSON.stringify({ choices: [{ message: { content: JSON.stringify({ answer: 'A', confidence: 0.95 }) } }] })
          });
        }
      }
    });
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    const timu = createTiMuChoice(win.document, { title: '熔断恢复测试题？' });
    popup.appendChild(timu);
    win.document.body.appendChild(popup);

    // 连续触发 3 次 AI 失败进入 10 分钟熔断
    for (let i = 0; i < 3; i++) {
      delete popup.__cxHandledAt;
      await api.tryPopupQuiz([win], null);
    }
    // 切换正确 Key，熔断应立刻重置，下一次请求直接命中 AI 成功填选
    mode = 'ok';
    win.__cxApplyConfig({ aiKey: 'good-key' });
    delete popup.__cxHandledAt;
    await api.tryPopupQuiz([win], null);
    const checked = timu.querySelectorAll('input[type=radio]:checked').length;
    check('T17a AUD-E08: updating aiKey via __cxApplyConfig immediately resets 10-min AI cooldown', checked === 1);
  }

  // T17b: 原生宿主使用固定占位符 "__native__" 换 Key（携带递增 configVersion）同样立即解除 10 分钟熔断
  {
    let mode = 'fail';
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: '__native__', autoWork: true, autoSubmit: false, minAccuracy: 0.6 },
      onXhr: (opts) => {
        if (mode === 'fail') {
          opts.onload({ status: 401, responseText: 'Unauthorized' });
        } else {
          opts.onload({
            status: 200,
            responseText: JSON.stringify({ choices: [{ message: { content: JSON.stringify({ answer: 'A', confidence: 0.95 }) } }] })
          });
        }
      }
    });
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    const timu = createTiMuChoice(win.document, { title: '占位符换Key熔断恢复测试？' });
    popup.appendChild(timu);
    win.document.body.appendChild(popup);

    for (let i = 0; i < 3; i++) {
      delete popup.__cxHandledAt;
      await api.tryPopupQuiz([win], null);
    }
    mode = 'ok';
    // 宿主 applyLive 推送新 configVersion，但 aiKey 依然为 "__native__"
    win.__cxApplyConfig({ aiEnabled: true, aiKey: '__native__', configVersion: 2 });
    delete popup.__cxHandledAt;
    await api.tryPopupQuiz([win], null);
    const checked = timu.querySelectorAll('input[type=radio]:checked').length;
    check('T17b AUD-E08: native __native__ placeholder key rotation with new configVersion resets AI cooldown', checked === 1);
  }

  // T18 (P02): waitElementLoaded 与 waitIframeLoaded 在 ctrl.dispose() 时立即中止 reject，不残留轮询定时器
  {
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { autoVideo: true }
    });
    const ctrl = api.startWatch();
    const pendingEl = api.waitElementLoaded(win, '#never_exists_elem', 60000, ctrl);
    const dummyIframe = new MockElement('iframe', {}, win.document);
    dummyIframe.contentDocument = { readyState: 'loading' };
    const pendingFrame = api.waitIframeLoaded(dummyIframe, 60000, ctrl);
    ctrl.dispose();
    let elErr = '';
    let frameErr = '';
    try { await pendingEl; } catch (e) { elErr = e.message; }
    try { await pendingFrame; } catch (e) { frameErr = e.message; }
    check('T18 P02: waitElementLoaded & waitIframeLoaded abort immediately on ctrl.dispose()',
      elErr === 'controller_disposed' && frameErr === 'controller_disposed');
  }

  // T19 (P01): workTask 逐题循环中途暂停立即停止并重置为 idle，不继续答题也不提交
  {
    let aiCount = 0;
    const { api, win } = loadUserscriptForTest(USERSCRIPT_PATH, {
      initialConfig: { aiEnabled: true, aiKey: 'k', autoWork: true, autoSubmit: true, minAccuracy: 0.6 },
      onXhr: makeAiResponder(() => {
        aiCount++;
        // 第 1 题返回后立即触发暂停，第 2 题不应发起 AI 请求
        if (aiCount === 1) api.togglePause();
        return { answer: 'A', confidence: 0.95 };
      })
    });
    const outerFrame = new MockElement('iframe', {}, win.document);
    const outerWin = createMockWindow('https://mooc1.chaoxing.com/ananas/modules/work/index.html');
    const innerFrame = new MockElement('iframe', {}, outerWin.document);
    const innerWin = createMockWindow('https://mooc1.chaoxing.com/work/doHomeWorkNew');
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '暂停中断测试题1', name: 'p1' }));
    innerWin.document.body.appendChild(createTiMuChoice(innerWin.document, { title: '暂停中断测试题2', name: 'p2' }));
    let submitCalls = 0;
    innerWin.btnBlueSubmit = () => { submitCalls++; };
    innerFrame.contentWindow = innerWin;
    innerFrame.contentDocument = innerWin.document;
    outerWin.document.body.appendChild(innerFrame);
    outerFrame.contentWindow = outerWin;
    outerFrame.contentDocument = outerWin.document;

    await api.workTask(outerFrame);
    check('T19 P01: pausing mid-workTask stops remaining questions, skips submit, and resets state to idle',
      aiCount === 1 && submitCalls === 0 && innerWin.__cxWorkState === 'idle');
  }

  console.log(`RESULT passed=${passed} failed=${failed}`);
  if (failed > 0) process.exit(1);
})();
