'use strict';

const path = require('path');
const { MockElement, createMockWindow, loadUserscriptForTest } = require('./mock_dom');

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

function makeValidSummary(overrides = {}) {
  return Object.assign({
    entryType: 'work',
    totalCount: 5,
    parsedCount: 5,
    answeredCount: 5,
    confidenceSum: 4.5,
    hasUnresolvedEncryption: false,
    unknownTypeCount: 0,
    unverifiedCount: 0,
    subjectiveCount: 0
  }, overrides);
}

function makeValidConfig(overrides = {}) {
  return Object.assign({
    autoSubmit: true,
    minAccuracy: 0.8
  }, overrides);
}

(function run() {
  const { api } = loadUserscriptForTest(USERSCRIPT_PATH, {
    rules: {
      extraButtonTexts: ['继续观看', '开始学习', '好的', '提交答案'],
      extraSubmitTexts: ['提交答案', '完成答题']
    }
  });

  // =========================================================================
  // 1. 正常通过场景
  // =========================================================================
  {
    const d1 = api.evaluateAutoSubmit(makeValidSummary(), makeValidConfig());
    check('valid work summary approved', d1.allowSubmit === true && d1.reason === 'approved' && api.isApprovedSubmitDecision(d1));
    check('valid work accuracy computed accurately', Math.abs(d1.accuracy - 0.9) < 1e-9);

    const dEq = api.evaluateAutoSubmit(
      makeValidSummary({ totalCount: 10, parsedCount: 10, answeredCount: 10, confidenceSum: 8.0 }),
      makeValidConfig({ minAccuracy: 0.8 })
    );
    check('accuracy exactly equal to threshold approved', dEq.allowSubmit === true && api.isApprovedSubmitDecision(dEq));

    const dPopup = api.evaluateAutoSubmit(
      makeValidSummary({ entryType: 'popup', totalCount: 1, parsedCount: 1, answeredCount: 1, confidenceSum: 0.85 }),
      makeValidConfig({ minAccuracy: 0.8 })
    );
    check('valid popup single question approved', dPopup.allowSubmit === true);

    const dTop = api.evaluateAutoSubmit(
      makeValidSummary({ entryType: 'topLevel', totalCount: 1, parsedCount: 1, answeredCount: 1, confidenceSum: 0.95 }),
      makeValidConfig({ minAccuracy: 0.8 })
    );
    check('valid topLevel single question approved', dTop.allowSubmit === true);
  }

  // =========================================================================
  // 2. 业务拦截规则（开关/低置信度/10题解析1题/未作答/字体加密/未知题型/作业页）
  // =========================================================================
  {
    const dOff = api.evaluateAutoSubmit(makeValidSummary(), makeValidConfig({ autoSubmit: false }));
    check('autoSubmit=false rejected', dOff.allowSubmit === false && dOff.reason === 'auto_submit_disabled');

    const dHw = api.evaluateAutoSubmit(makeValidSummary({ entryType: 'homework' }), makeValidConfig({ autoSubmit: true }));
    check('homework always rejected', dHw.allowSubmit === false && dHw.reason === 'homework_manual_only');

    // P0-2 核心场景：10 题只解析成功 1 题（即使该题置信度 100%）
    const d1of10 = api.evaluateAutoSubmit(
      makeValidSummary({ totalCount: 10, parsedCount: 1, answeredCount: 1, confidenceSum: 1.0 }),
      makeValidConfig({ minAccuracy: 0.6 })
    );
    check('10 questions with only 1 parsed MUST be rejected', d1of10.allowSubmit === false && d1of10.reason === 'incomplete_parse', JSON.stringify(d1of10));
    check('10 questions accuracy denominator uses totalCount (0.1)', Math.abs(d1of10.accuracy - 0.1) < 1e-9);

    const d9of10 = api.evaluateAutoSubmit(
      makeValidSummary({ totalCount: 10, parsedCount: 9, answeredCount: 9, confidenceSum: 9.0 }),
      makeValidConfig({ minAccuracy: 0.8 })
    );
    check('10 questions with 9 parsed MUST be rejected', d9of10.allowSubmit === false && d9of10.reason === 'incomplete_parse');

    const dUnanswered = api.evaluateAutoSubmit(
      makeValidSummary({ totalCount: 10, parsedCount: 10, answeredCount: 9, confidenceSum: 9.0 }),
      makeValidConfig({ minAccuracy: 0.8 })
    );
    check('10 parsed but only 9 verified answered MUST be rejected', dUnanswered.allowSubmit === false && dUnanswered.reason === 'incomplete_answer');

    const dUnverified = api.evaluateAutoSubmit(
      makeValidSummary({ totalCount: 5, parsedCount: 5, answeredCount: 5, unverifiedCount: 1, confidenceSum: 5.0 }),
      makeValidConfig({ minAccuracy: 0.8 })
    );
    check('unverifiedCount > 0 rejected', dUnverified.allowSubmit === false && dUnverified.reason === 'incomplete_answer');

    const dLowConf = api.evaluateAutoSubmit(
      makeValidSummary({ totalCount: 5, parsedCount: 5, answeredCount: 5, confidenceSum: 3.9 }),
      makeValidConfig({ minAccuracy: 0.8 })
    );
    check('confidence below threshold rejected', dLowConf.allowSubmit === false && dLowConf.reason === 'low_confidence');

    const dEnc = api.evaluateAutoSubmit(
      makeValidSummary({ hasUnresolvedEncryption: true }),
      makeValidConfig()
    );
    check('unresolved font encryption rejected', dEnc.allowSubmit === false && dEnc.reason === 'unresolved_font_encryption');

    const dUnknown = api.evaluateAutoSubmit(
      makeValidSummary({ unknownTypeCount: 1 }),
      makeValidConfig()
    );
    check('unknown question type rejected', dUnknown.allowSubmit === false && dUnknown.reason === 'unknown_question_type');

    // Decision 1A: 主观题永不自动提交
    const dSubjWork = api.evaluateAutoSubmit(
      makeValidSummary({ subjectiveCount: 1 }),
      makeValidConfig()
    );
    check('subjective question in work rejected with contains_subjective',
      dSubjWork.allowSubmit === false && dSubjWork.reason === 'contains_subjective' && !api.isApprovedSubmitDecision(dSubjWork),
      JSON.stringify(dSubjWork));

    const dSubjPopup = api.evaluateAutoSubmit(
      makeValidSummary({ entryType: 'popup', totalCount: 1, parsedCount: 1, answeredCount: 1, confidenceSum: 1.0, subjectiveCount: 1 }),
      makeValidConfig()
    );
    check('subjective question in popup rejected with contains_subjective',
      dSubjPopup.allowSubmit === false && dSubjPopup.reason === 'contains_subjective',
      JSON.stringify(dSubjPopup));

    const dSubjHw = api.evaluateAutoSubmit(
      makeValidSummary({ entryType: 'homework', subjectiveCount: 1 }),
      makeValidConfig()
    );
    check('subjective question in homework still rejected with homework_manual_only',
      dSubjHw.allowSubmit === false && dSubjHw.reason === 'homework_manual_only',
      JSON.stringify(dSubjHw));
  }

  // =========================================================================
  // 3. 异常输入防御性拒绝（缺失字段/非法数字/NaN/Infinity/负数/非整数/越界）
  // =========================================================================
  const invalidCases = [
    ['null summary', null, makeValidConfig()],
    ['undefined summary', undefined, makeValidConfig()],
    ['array summary', [], makeValidConfig()],
    ['null config', makeValidSummary(), null],
    ['missing entryType', makeValidSummary({ entryType: undefined }), makeValidConfig()],
    ['invalid entryType', makeValidSummary({ entryType: 'other' }), makeValidConfig()],
    ['missing autoSubmit', makeValidSummary(), { minAccuracy: 0.8 }],
    ['string autoSubmit "true"', makeValidSummary(), { autoSubmit: 'true', minAccuracy: 0.8 }],
    ['missing minAccuracy', makeValidSummary(), { autoSubmit: true }],
    ['NaN minAccuracy', makeValidSummary(), makeValidConfig({ minAccuracy: NaN })],
    ['Infinity minAccuracy', makeValidSummary(), makeValidConfig({ minAccuracy: Infinity })],
    ['-Infinity minAccuracy', makeValidSummary(), makeValidConfig({ minAccuracy: -Infinity })],
    ['negative minAccuracy', makeValidSummary(), makeValidConfig({ minAccuracy: -0.1 })],
    ['minAccuracy > 1', makeValidSummary(), makeValidConfig({ minAccuracy: 1.01 })],
    ['string minAccuracy', makeValidSummary(), makeValidConfig({ minAccuracy: '0.8' })],
    ['missing hasUnresolvedEncryption', makeValidSummary({ hasUnresolvedEncryption: undefined }), makeValidConfig()],
    ['totalCount = 0', makeValidSummary({ totalCount: 0, parsedCount: 0, answeredCount: 0, confidenceSum: 0 }), makeValidConfig()],
    ['negative totalCount', makeValidSummary({ totalCount: -1 }), makeValidConfig()],
    ['NaN totalCount', makeValidSummary({ totalCount: NaN }), makeValidConfig()],
    ['Infinity totalCount', makeValidSummary({ totalCount: Infinity }), makeValidConfig()],
    ['float totalCount', makeValidSummary({ totalCount: 2.5 }), makeValidConfig()],
    ['string totalCount', makeValidSummary({ totalCount: '5' }), makeValidConfig()],
    ['parsedCount > totalCount', makeValidSummary({ totalCount: 5, parsedCount: 6, answeredCount: 5 }), makeValidConfig()],
    ['negative parsedCount', makeValidSummary({ parsedCount: -1 }), makeValidConfig()],
    ['NaN parsedCount', makeValidSummary({ parsedCount: NaN }), makeValidConfig()],
    ['answeredCount > parsedCount', makeValidSummary({ totalCount: 5, parsedCount: 4, answeredCount: 5 }), makeValidConfig()],
    ['answeredCount > totalCount', makeValidSummary({ totalCount: 5, parsedCount: 5, answeredCount: 6 }), makeValidConfig()],
    ['negative answeredCount', makeValidSummary({ answeredCount: -1 }), makeValidConfig()],
    ['float answeredCount', makeValidSummary({ answeredCount: 4.5 }), makeValidConfig()],
    ['NaN confidenceSum', makeValidSummary({ confidenceSum: NaN }), makeValidConfig()],
    ['Infinity confidenceSum', makeValidSummary({ confidenceSum: Infinity }), makeValidConfig()],
    ['-Infinity confidenceSum', makeValidSummary({ confidenceSum: -Infinity }), makeValidConfig()],
    ['negative confidenceSum', makeValidSummary({ confidenceSum: -0.5 }), makeValidConfig()],
    ['confidenceSum > answeredCount', makeValidSummary({ totalCount: 5, parsedCount: 5, answeredCount: 4, confidenceSum: 4.5 }), makeValidConfig()],
    ['confidenceSum > totalCount', makeValidSummary({ totalCount: 5, parsedCount: 5, answeredCount: 5, confidenceSum: 5.5 }), makeValidConfig()],
    ['string confidenceSum', makeValidSummary({ confidenceSum: '4.5' }), makeValidConfig()],
    ['negative unknownTypeCount', makeValidSummary({ unknownTypeCount: -1 }), makeValidConfig()],
    ['unknownTypeCount > parsedCount', makeValidSummary({ totalCount: 5, parsedCount: 5, unknownTypeCount: 6 }), makeValidConfig()],
    ['NaN unverifiedCount', makeValidSummary({ unverifiedCount: NaN }), makeValidConfig()],
    ['unverifiedCount > parsedCount', makeValidSummary({ totalCount: 5, parsedCount: 5, unverifiedCount: 6 }), makeValidConfig()],
    ['negative subjectiveCount', makeValidSummary({ subjectiveCount: -1 }), makeValidConfig()],
    ['NaN subjectiveCount', makeValidSummary({ subjectiveCount: NaN }), makeValidConfig()],
    ['subjectiveCount > parsedCount', makeValidSummary({ totalCount: 5, parsedCount: 5, subjectiveCount: 6 }), makeValidConfig()]
  ];

  for (const [label, sum, cfg] of invalidCases) {
    const res = api.evaluateAutoSubmit(sum, cfg);
    check('invalid input rejected: ' + label, res.allowSubmit === false && res.reason === 'invalid_input' && !api.isApprovedSubmitDecision(res), JSON.stringify(res));
  }

  // D3: scoped submit lookup must not fall back to unrelated page-level buttons.
  {
    const scopedWin = createMockWindow();
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, scopedWin.document);
    const unrelatedSubmit = new MockElement('button', {}, scopedWin.document);
    unrelatedSubmit.textContent = '提交';
    scopedWin.document.body.appendChild(popup);
    scopedWin.document.body.appendChild(unrelatedSubmit);
    const decision = api.evaluateAutoSubmit(makeValidSummary({ entryType: 'popup' }), makeValidConfig());
    const clicked = api.clickSubmitButton(scopedWin, popup, decision, { scopeOnly: true });
    check('D3 scoped submit refuses unrelated document button', clicked === false && unrelatedSubmit.clickCount === 0);
  }

  // =========================================================================
  // 4. 按钮拆分与许可令牌门禁测试
  // =========================================================================
  {
    const win = createMockWindow();
    const popup = new MockElement('div', { class: 'ans-videoquiz' }, win.document);
    const btnSubmit = new MockElement('button', {}, win.document); btnSubmit.textContent = '提交';
    const btnContinue = new MockElement('button', {}, win.document); btnContinue.textContent = '继续学习';
    const btnClose = new MockElement('button', {}, win.document); btnClose.textContent = '关闭';
    const btnConfirm = new MockElement('button', {}, win.document); btnConfirm.textContent = '确定';
    const btnHiddenSubmit = new MockElement('button', {}, win.document); btnHiddenSubmit.textContent = '提交'; btnHiddenSubmit._visible = false;
    const panel = new MockElement('div', { id: 'cx-panel' }, win.document);
    const panelClose = new MockElement('button', {}, win.document); panelClose.textContent = '关闭';
    panel.appendChild(panelClose);

    popup.appendChild(btnHiddenSubmit);
    popup.appendChild(btnSubmit);
    popup.appendChild(btnContinue);
    popup.appendChild(btnClose);
    popup.appendChild(btnConfirm);
    win.document.body.appendChild(panel);
    win.document.body.appendChild(popup);

    // 伪造的 { allowSubmit: true } 必须被提交门禁拒绝！
    const fakeDecision = { allowSubmit: true, reason: 'approved', accuracy: 1 };
    check('forged decision fails token verification', !api.isApprovedSubmitDecision(fakeDecision));
    check('clickSubmitButton rejects forged decision', api.clickSubmitButton(win, popup, fakeDecision) === false && btnSubmit.clickCount === 0);
    check('clickSubmitButton rejects rejected decision', api.clickSubmitButton(win, popup, api.evaluateAutoSubmit(makeValidSummary(), makeValidConfig({ autoSubmit: false }))) === false && btnSubmit.clickCount === 0);

    // 未授权的 clickConfirmButton 必须拒绝
    check('clickConfirmButton rejects unauthorized call', api.clickConfirmButton(win, popup, {}) === false && btnConfirm.clickCount === 0);
    check('clickConfirmButton rejects forged submit decision', api.clickConfirmButton(win, popup, { forSubmit: true, decision: fakeDecision }) === false && btnConfirm.clickCount === 0);

    // 仅含“提交”和“确定”时，continue/close 绝不能误点提交或确定
    const submitOnlyWin = createMockWindow();
    const sBtn = new MockElement('button', {}, submitOnlyWin.document); sBtn.textContent = '提交答案';
    const cBtn = new MockElement('button', {}, submitOnlyWin.document); cBtn.textContent = '确定';
    submitOnlyWin.document.body.appendChild(sBtn);
    submitOnlyWin.document.body.appendChild(cBtn);
    check('clickContinueButton never clicks submit/confirm (even when extraButtonTexts has 提交答案)',
      api.clickContinueButton(submitOnlyWin, null) === false && sBtn.clickCount === 0 && cBtn.clickCount === 0);
    check('clickCloseButton never clicks submit/confirm',
      api.clickCloseButton(submitOnlyWin, null) === false && sBtn.clickCount === 0 && cBtn.clickCount === 0);

    // extraButtonTexts 不混入 clickSubmitButton
    const contOnlyWin = createMockWindow();
    const onlyCont = new MockElement('button', {}, contOnlyWin.document); onlyCont.textContent = '继续观看';
    const onlySave = new MockElement('button', {}, contOnlyWin.document); onlySave.textContent = '暂不提交';
    contOnlyWin.document.body.appendChild(onlyCont);
    contOnlyWin.document.body.appendChild(onlySave);
    const validDecision = api.evaluateAutoSubmit(makeValidSummary(), makeValidConfig());
    check('clickSubmitButton never clicks continue or save-without-submit',
      api.clickSubmitButton(contOnlyWin, null, validDecision) === false && onlyCont.clickCount === 0 && onlySave.clickCount === 0);

    // 合法许可下，clickSubmitButton 与 clickConfirmButton(forSubmit) 精准点击可见按钮
    check('clickSubmitButton succeeds with valid decision on visible button',
      api.clickSubmitButton(win, popup, validDecision) === true && btnSubmit.clickCount === 1 && btnHiddenSubmit.clickCount === 0);
    check('clickConfirmButton succeeds for approved submit',
      api.clickConfirmButton(win, popup, { forSubmit: true, decision: validDecision }) === true && btnConfirm.clickCount === 1);
    check('clickContinueButton clicks continue button',
      api.clickContinueButton(win, popup) === true && btnContinue.clickCount === 1);
    check('clickCloseButton clicks popup close button and ignores #cx-panel close button',
      api.clickCloseButton(win, null) === true && btnClose.clickCount === 1 && panelClose.clickCount === 0);
  }

  console.log(`RESULT passed=${passed} failed=${failed}`);
  if (failed > 0) process.exit(1);
})();
