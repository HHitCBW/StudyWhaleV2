(function () {
  var courseId = '__COURSEID__';
  var clazzId = '__CLAZZID__';
  var cpi = '__CPI__';
  var url = 'https://mooc2-ans.chaoxing.com/mooc2-ans/mycourse/studentcourse?courseid=' +
    encodeURIComponent(courseId) + '&clazzid=' + encodeURIComponent(clazzId) +
    '&cpi=' + encodeURIComponent(cpi) + '&ut=s';
  fetch(url, { credentials: 'include' }).then(function (r) {
    return r.text();
  }).then(function (html) {
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var pts = [];
    doc.querySelectorAll('div.chapter_unit li').forEach(function (li) {
      var d = li.querySelector('div[id^="cur"]');
      if (!d) return;
      var raw = d.getAttribute('id') || '';
      var m = /^cur(\d+)$/.exec(raw);
      if (!m) return;
      var a = d.querySelector('a.clicktitle');
      var title = a ? (a.textContent || '').replace(/\s+/g, ' ').trim() : '';
      if (!title && a) title = a.getAttribute('title') || '';
      var href = '';
      try {
        var rawHref = a ? (a.getAttribute('href') || '') : '';
        if (rawHref && !/^javascript:/i.test(rawHref) && /studentstudy/i.test(rawHref)) {
          href = new URL(rawHref, location.href).href;
        }
      } catch (e) { href = ''; }
      var jobEl = d.querySelector('input.knowledgeJobCount');
      var tip = d.querySelector('span.bntHoverTips');
      var tipText = tip ? (tip.textContent || '') : '';
      var finished = tipText.indexOf('已完成') >= 0;
      var unlock = (!jobEl) && tipText.indexOf('解锁') >= 0;
      pts.push({ id: m[1], title: title, finished: finished, unlock: unlock, href: href });
    });
    // 新版学习通进章节需要 enc 校验；从章节链接或页面源码里抓入口模板
    var entryHref = '';
    var enc = '';
    try {
      var links = Array.from(doc.querySelectorAll('a[href]'));
      for (var i = 0; i < links.length; i++) {
        var raw = links[i].getAttribute('href') || '';
        if (/^javascript:/i.test(raw) || !/studentstudy/i.test(raw)) continue;
        var abs = new URL(raw, location.href).href;
        if (!entryHref) entryHref = abs;
        if (/[?&]enc=/.test(abs)) { entryHref = abs; break; }
      }
      var plainHtml = String(html || '').replace(/&amp;/g, '&');
      var em = /[?&]enc=([^&"'\s<>]+)/.exec(plainHtml);
      if (em) {
        try { enc = decodeURIComponent(em[1]); } catch (e) { enc = em[1]; }
      }
    } catch (e) { /* ignore */ }
    AndroidBridge.onChapters(JSON.stringify({ points: pts, entry_href: entryHref, enc: enc }));
  }).catch(function (e) {
    AndroidBridge.onChapters(JSON.stringify({ error: String(e) }));
  });
})();
