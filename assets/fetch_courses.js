(function () {
  function parseCourses(html) {
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var out = [];
    doc.querySelectorAll('div.course').forEach(function (c) {
      if (c.querySelector('a.not-open-tip') || c.querySelector('div.not-open-tip')) return;
      var nameEl = c.querySelector('span.course-name');
      var cidEl = c.querySelector('input.courseId');
      var clzEl = c.querySelector('input.clazzId');
      var a = c.querySelector('a');
      var href = a ? (a.getAttribute('href') || '') : '';
      var m = /[?&]cpi=([^&]+)/.exec(href);
      var entryHref = '';
      try {
        if (href && !/^javascript:/i.test(href)) {
          entryHref = new URL(href, location.href).href;
        }
        if (!/[?&]enc=/.test(entryHref)) {
          var allLinks = Array.from(c.querySelectorAll('a[href]'));
          for (var j = 0; j < allLinks.length; j++) {
            var h2 = allLinks[j].getAttribute('href') || '';
            if (/^javascript:/i.test(h2)) continue;
            var abs2 = new URL(h2, location.href).href;
            if (/[?&]enc=/.test(abs2) && /studentstudy|knowledge\/cards/i.test(abs2)) { entryHref = abs2; break; }
          }
        }
      } catch (e) { /* ignore */ }
      var teacherEl = c.querySelector('p.color3');
      var title = nameEl ? (nameEl.getAttribute('title') || nameEl.textContent || '') : '';
      var teacher = teacherEl ? (teacherEl.getAttribute('title') || teacherEl.textContent || '') : '';
      out.push({
        title: String(title).trim(),
        teacher: String(teacher).trim(),
        courseId: cidEl ? String(cidEl.value || cidEl.getAttribute('value') || '') : '',
        clazzId: clzEl ? String(clzEl.value || clzEl.getAttribute('value') || '') : '',
        cpi: m ? decodeURIComponent(m[1]) : '',
        href: entryHref
      });
    });
    return out;
  }

  async function getList(folderId) {
    var body = 'courseType=1&courseFolderId=' + encodeURIComponent(String(folderId)) +
      '&query=&superstarClass=0';
    var r = await fetch('https://mooc2-ans.chaoxing.com/mooc2-ans/visit/courselistdata', {
      method: 'POST',
      credentials: 'include',
      headers: {
        'Content-Type': 'application/x-www-form-urlencoded',
        'X-Requested-With': 'XMLHttpRequest',
        'Referer': 'https://mooc2-ans.chaoxing.com/mooc2-ans/visit/interaction?moocDomain=https://mooc1-1.chaoxing.com/mooc-ans'
      },
      body: body
    });
    return parseCourses(await r.text());
  }

  (async function () {
    try {
      var all = await getList(0);
      // 二级课程文件夹（如果账号里有）
      try {
        var ih = await (await fetch('https://mooc2-ans.chaoxing.com/mooc2-ans/visit/interaction', {
          credentials: 'include'
        })).text();
        var idoc = new DOMParser().parseFromString(ih, 'text/html');
        var folders = idoc.querySelectorAll('ul.file-list>li[fileid]');
        for (var i = 0; i < folders.length; i++) {
          try {
            var more = await getList(folders[i].getAttribute('fileid'));
            all = all.concat(more);
          } catch (e) { /* 忽略单个文件夹失败 */ }
        }
      } catch (e) { /* 没有文件夹 */ }
      var seen = {};
      var dedup = [];
      all.forEach(function (c) {
        var k = c.courseId + '|' + c.clazzId;
        if (c.courseId && c.clazzId && !seen[k]) {
          seen[k] = 1;
          dedup.push(c);
        }
      });
      AndroidBridge.onCourses(JSON.stringify(dedup));
    } catch (e) {
      AndroidBridge.onCourses(JSON.stringify({ error: String(e) }));
    }
  })();
})();
