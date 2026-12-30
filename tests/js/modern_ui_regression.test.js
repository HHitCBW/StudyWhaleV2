'use strict';

const fs = require('fs');
const path = require('path');
const vm = require('vm');

const HTML_PATH = path.resolve(__dirname, '../../assets/modern_ui.html');
const html = fs.readFileSync(HTML_PATH, 'utf8');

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

// 1. 提取全部内联 <script> 并做真实 V8 语法编译校验（防止任何语法错误导致 WebUI 白屏）
const scriptMatches = [...html.matchAll(/<script\b[^>]*>([\s\S]*?)<\/script>/gi)];
check('modern_ui.html contains inline script', scriptMatches.length > 0);
let combinedScript = '';
scriptMatches.forEach((m, i) => {
  const src = m[1] || '';
  combinedScript += src + '\n';
  let syntaxOk = true;
  let errMsg = '';
  try {
    new vm.Script(src, { filename: `modern_ui.inline_${i}.js` });
  } catch (e) {
    syntaxOk = false;
    errMsg = e && e.stack ? e.stack : String(e);
  }
  check(`inline script #${i} valid JS syntax`, syntaxOk, errMsg);
});

// 2. 源码关键回归断言（覆盖 v3.1.2 修复的 9 个问题）
check('notice banner mentions v3.1.2', html.includes('v3.1.2：'));

// #01 结果清单展示与一键重试
check('#01 runReportBanner & retryFailedCourses present',
  html.includes('id="runReportBanner"')
  && html.includes("callNative('retryFailedCourses')")
  && combinedScript.includes('function openRunReportSheet()')
  && combinedScript.includes("callNative(\\'retryFailedCourses\\')"));

// #02 续学与从头开始双路径
check('#02 resume & restartPlanFromTop present',
  html.includes('id="heroResumeBtns"')
  && html.includes("callNative('restartPlanFromTop')"));

// #04 主观题不再显示“入库”，且异步回执控制弹窗关闭
check('#04 subjective uses personal note and waits for __whaleReviewCommitResult',
  combinedScript.includes('function openReviewNoteSheet(it)')
  && combinedScript.includes("callNative('saveReviewNote'")
  && combinedScript.includes('window.__whaleReviewCommitResult = function(res)')
  && !combinedScript.includes("callNative('commitReviewToCache', JSON.stringify({ id: window.__sheetReviewId || '', answer: ans.trim() }));\n  closeSheet();"));

// #05 去掉单课自动提交覆写 & 改“平均置信度”文案
check('#05 course policy removes autoSubmit override and clarifies confidence wording',
  !combinedScript.includes('客观题自动提交覆写')
  && !combinedScript.includes('自动提交正确率门槛')
  && html.includes('自动提交置信度门槛（AI 自评，不代表得分）'));

// #06 隐藏结课使用 c.isFinishedCourse 且提供撤销入口，不再用 selectedCount === 0
check('#06 hideFinishedCourses uses c.isFinishedCourse and offers unhide button',
  combinedScript.includes('state.hideFinishedCourses && c.isFinishedCourse')
  && !combinedScript.includes('Number(c.selectedCount) === 0 && !c.hasLockedChapters')
  && combinedScript.includes('已隐藏 ${hiddenFinishedCount} 门已结课课程'));

// #07 DDL 弹层热更新与明确同步状态
check('#07 DDL sheet re-renders live when open & shows deadline or unknown',
  combinedScript.includes("activeSheetKind === 'ddl'")
  && combinedScript.includes('renderDdlSheetBody()')
  && combinedScript.includes('截止时间未知')
  && combinedScript.includes('未交作业预览'));

// #08 待复核全量搜索、题型筛选、加载更多与固定 data-id 操作
check('#08 review tab has search, typeFilter, loadMore, and id-based actions',
  html.includes('id="inReviewSearch"')
  && html.includes('id="reviewTypeSegs"')
  && html.includes('id="btnReviewLoadMore"')
  && combinedScript.includes("callNative('setReviewFilter'")
  && combinedScript.includes('function findReviewItemById(id)')
  && !combinedScript.includes('data-ract="editCommit" data-idx='));

// #09 悬浮窗文案诚实表达“必选”且首屏按钮按状态动态切换
check('#09 overlay banner states required and hero button adapts to login/course/plan state',
  html.includes('未开启悬浮窗权限：启动后台刷课需先开启')
  && combinedScript.includes('登录学习通（扫码）')
  && combinedScript.includes('请先在下方选择课程或章节'));

// #10 主 AI 源清空地址或模型后保存，应清除自定义键并恢复默认预设
const bridgeJava = fs.readFileSync(path.resolve(__dirname, '../../src/com/whale/studyhelper/ModernUiBridge.java'), 'utf8');
check('#10 primary AI save resets empty base/model back to default preset',
  bridgeJava.includes('ed.remove(Prefs.K_API_BASE);')
  && bridgeJava.includes('ed.remove(Prefs.K_API_MODEL);')
  && combinedScript.includes('document.activeElement.blur();'));

console.log(`RESULT passed=${passed} failed=${failed}`);
if (failed > 0) process.exit(1);
