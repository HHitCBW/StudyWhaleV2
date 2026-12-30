package com.whale.studyhelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * 学习通领域模型、JSON 解析与学习入口 URL 构造器（纯 Java，无 Android UI 依赖，可独立 JVM 单测）。
 */
final class ChaoxingModels {
    private ChaoxingModels() {}

    static final class Course {
        String title = "";
        String teacher = "";
        String courseId = "";
        String clazzId = "";
        String cpi = "";
        String entryHref = "";

        String key() { return courseId + "|" + clazzId; }
    }

    static final class Chapter {
        String id = "";
        String title = "";
        String href = "";
        boolean finished = false;
        boolean unlock = false;
    }

    static final class CourseParseResult {
        final List<Course> courses = new ArrayList<Course>();
        String error = "";
    }

    static final class ChapterParseResult {
        final List<Chapter> chapters = new ArrayList<Chapter>();
        Chapter startChapter = null;
        int finishedCount = 0;
        String entryHref = "";
        String enc = "";
        String error = "";
    }

    static boolean isLoginUrl(String url) {
        if (url == null) return false;
        return url.contains("passport2.chaoxing.com") || url.contains("passport.chaoxing.com")
                || url.contains("sso.chaoxing.com") || url.contains("/login?fid=");
    }

    static String jsEscape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "").replace("\r", "");
    }

    static CourseParseResult parseCourses(String json) {
        CourseParseResult res = new CourseParseResult();
        if (json == null || json.trim().isEmpty()) return res;
        try {
            String t = json.trim();
            if (t.startsWith("{")) {
                JSONObject o = new JSONObject(t);
                if (o.has("error")) {
                    res.error = o.optString("error", "未知错误");
                    return res;
                }
            }
            JSONArray arr = new JSONArray(t);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Course c = new Course();
                c.title = o.optString("title", "").trim();
                c.teacher = o.optString("teacher", "").trim();
                c.courseId = o.optString("courseId", "").trim();
                c.clazzId = o.optString("clazzId", "").trim();
                c.cpi = o.optString("cpi", "").trim();
                c.entryHref = o.optString("href", "").trim();
                if (!c.courseId.isEmpty() && !c.clazzId.isEmpty()) res.courses.add(c);
            }
        } catch (Throwable t) {
            res.error = t.getClass().getSimpleName();
        }
        return res;
    }

    static ChapterParseResult parseChapters(String json) {
        ChapterParseResult res = new ChapterParseResult();
        if (json == null || json.trim().isEmpty()) return res;
        try {
            JSONObject root = new JSONObject(json.trim());
            if (root.has("error")) {
                res.error = root.optString("error", "未知错误");
                return res;
            }
            res.entryHref = root.optString("entry_href", "").trim();
            res.enc = root.optString("enc", "").trim();
            JSONArray arr = root.optJSONArray("points");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    Chapter ch = new Chapter();
                    ch.id = o.optString("id", "").trim();
                    ch.title = o.optString("title", "").trim();
                    ch.href = o.optString("href", "").trim();
                    ch.finished = o.optBoolean("finished", false);
                    ch.unlock = o.optBoolean("unlock", false);
                    if (ch.id.isEmpty()) continue;
                    if (ch.finished) res.finishedCount++;
                    res.chapters.add(ch);
                }
            }
            res.startChapter = pickStartChapter(res.chapters);
        } catch (Throwable t) {
            res.error = t.getClass().getSimpleName();
        }
        return res;
    }

    /** 挑选首个未完成且未锁定的章节作为起始章节（纯 Java，可直接 JVM 单测）。 */
    static Chapter pickStartChapter(List<Chapter> chapters) {
        if (chapters == null) return null;
        for (Chapter ch : chapters) {
            if (ch != null && !ch.finished && !ch.unlock) return ch;
        }
        return null;
    }

    private static String urlEnc(String s) {
        if (s == null) return "";
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Throwable t) {
            return s;
        }
    }

    /** 构造带 enc 与 mooc2=1 的标准学习通章节学习页 HTTPS 地址。 */
    static String buildStudyUrl(Course c, Chapter ch, String chapterEnc, String chapterEncFor, String chapterEntryHref) {
        if (c == null || ch == null) return "";
        String url = "";
        String id = ch.id == null ? "" : ch.id;
        boolean forThisChapter = chapterEnc != null && !chapterEnc.isEmpty()
                && chapterEncFor != null && chapterEncFor.equals(id);
        if (forThisChapter) {
            return "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=" + urlEnc(id)
                    + "&courseId=" + urlEnc(c.courseId)
                    + "&clazzid=" + urlEnc(c.clazzId)
                    + "&cpi=" + urlEnc(c.cpi)
                    + "&enc=" + urlEnc(chapterEnc)
                    + "&mooc2=1";
        }
        if (ch.href != null && !ch.href.isEmpty() && ch.href.contains("studentstudy")) {
            url = ch.href.replaceAll("([?&]chapterId=)\\d+", "$1" + id);
        } else if (chapterEntryHref != null && !chapterEntryHref.isEmpty()) {
            url = chapterEntryHref;
            if (url.contains("chapterId=")) {
                url = url.replaceAll("([?&]chapterId=)\\d+", "$1" + id);
            } else if (url.contains("knowledgeid=")) {
                url = url.replaceAll("([?&]knowledgeid=)\\d+", "$1" + id);
            } else {
                url += (url.contains("?") ? "&" : "?") + "chapterId=" + urlEnc(id);
            }
        }
        if (url.isEmpty()) {
            url = "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=" + urlEnc(id)
                    + "&courseId=" + urlEnc(c.courseId)
                    + "&clazzid=" + urlEnc(c.clazzId)
                    + "&cpi=" + urlEnc(c.cpi);
        }
        if (!CardsEnc.hasEnc(url) && chapterEnc != null && !chapterEnc.isEmpty()) {
            url = CardsEnc.setEnc(url, chapterEnc);
        }
        if (!url.contains("mooc2=1")) {
            url += (url.contains("?") ? "&" : "?") + "mooc2=1";
        }
        if (url.startsWith("http://")) url = "https://" + url.substring(7);
        return url;
    }

    private static final String STUDENTCOURSE_BASE = "https://mooc2-ans.chaoxing.com/mooc2-ans/mycourse/studentcourse";
    private static final int FETCH_CONNECT_TIMEOUT_MS = 10_000;
    private static final int FETCH_READ_TIMEOUT_MS = 15_000;
    private static final int MAX_CHAPTER_HTML_BYTES = 3 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 3;

    private static final Pattern CUR_ID_ATTR_RE = Pattern.compile("id\\s*=\\s*(['\"])cur(\\d+)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern ENC_QUERY_RE = Pattern.compile("[?&]enc=([^&\"'\\s<>]+)");
    private static final Pattern HAS_ENC_RE = Pattern.compile("[?&]enc=");
    private static final Pattern HTML_TAG_RE = Pattern.compile("<[^>]*>");
    private static final Pattern WHITESPACE_RE = Pattern.compile("\\s+");
    private static final Pattern NUMERIC_ENTITY_RE = Pattern.compile("&#(x[0-9a-fA-F]+|\\d+);");

    private static final class CurAnchor {
        final int tagStart;
        final int openTagEnd;
        final String tagName;
        final String id;

        CurAnchor(int tagStart, int openTagEnd, String tagName, String id) {
            this.tagStart = tagStart;
            this.openTagEnd = openTagEnd;
            this.tagName = tagName;
            this.id = id;
        }
    }

    /**
     * 解析学习通 studentcourse 页面 HTML，提取章节列表、入口 href 与 enc 凭据（纯 Java，无 org.json 依赖）。
     */
    static ChapterParseResult parseChaptersFromHtml(String html) {
        ChapterParseResult res = new ChapterParseResult();
        if (html == null || html.trim().isEmpty()) return res;

        List<CurAnchor> anchors = findCurAnchors(html);
        for (int i = 0; i < anchors.size(); i++) {
            CurAnchor a = anchors.get(i);
            int limit = (i + 1 < anchors.size()) ? anchors.get(i + 1).tagStart : html.length();
            int blockEnd = findMatchingBlockEnd(html, a.openTagEnd, limit, a.tagName);
            if (blockEnd <= a.openTagEnd) continue;
            String block = html.substring(a.openTagEnd, blockEnd);

            Chapter ch = parseChapterBlock(a.id, block);
            if (ch.finished) res.finishedCount++;
            res.chapters.add(ch);
        }

        res.entryHref = extractEntryHref(html);
        res.enc = extractEncFromHtml(html);

        if (res.chapters.isEmpty() && looksLikeLoginHtml(html)) {
            res.error = "need_login";
            return res;
        }

        res.startChapter = pickStartChapter(res.chapters);
        return res;
    }

    /**
     * 根据章节选择模式过滤出目标待学章节（保持目录顺序）。
     * CUSTOM 模式下允许重刷已完成章节，但永远排除未解锁（unlock=true）章节。
     */
    static List<Chapter> resolveTargetChapters(List<Chapter> chapters, String selectionMode, Set<String> customIds) {
        List<Chapter> out = new ArrayList<Chapter>();
        if (chapters == null || chapters.isEmpty()) return out;
        if ("CUSTOM".equals(selectionMode)) {
            if (customIds == null || customIds.isEmpty()) return out;
            for (Chapter ch : chapters) {
                if (ch != null && !ch.unlock && customIds.contains(ch.id)) {
                    out.add(ch);
                }
            }
            return out;
        }
        for (Chapter ch : chapters) {
            if (ch != null && !ch.finished && !ch.unlock) {
                out.add(ch);
            }
        }
        return out;
    }

    interface TrustUrlCheck {
        boolean isTrusted(String url);
    }

    private static final TrustUrlCheck CHAOXING_TRUST_CHECK = new TrustUrlCheck() {
        @Override
        public boolean isTrusted(String url) {
            return NetGuard.isTrustedWebUrl(url);
        }
    };

    /**
     * 使用原生 HttpURLConnection 携带 Cookie 拉取 studentcourse HTML 并解析章节（支持 gzip 与可信重定向）。
     */
    static ChapterParseResult fetchChaptersNative(Course c, String cookie, String userAgent) {
        return fetchChaptersNative(c, cookie, userAgent, null);
    }

    static ChapterParseResult fetchChaptersNative(Course c, String cookie, String userAgent,
                                                  AtomicReference<HttpURLConnection> activeConn) {
        ChapterParseResult res = new ChapterParseResult();
        if (c == null || isBlank(c.courseId) || isBlank(c.clazzId)) {
            res.error = "课程参数缺失";
            return res;
        }
        String url = STUDENTCOURSE_BASE
                + "?courseid=" + urlEnc(c.courseId)
                + "&clazzid=" + urlEnc(c.clazzId)
                + "&cpi=" + urlEnc(c.cpi)
                + "&ut=s";
        return fetchChaptersWithCheck(url, cookie, userAgent, CHAOXING_TRUST_CHECK, activeConn);
    }

    /** 包内可见：供原生拉取与本地 HttpServer 单测共用；生产入口固定传入 enforceTrustedHost=true。 */
    static ChapterParseResult fetchChaptersInternal(String url, String cookie, String userAgent, boolean enforceTrustedHost) {
        return fetchChaptersWithCheck(url, cookie, userAgent, enforceTrustedHost ? CHAOXING_TRUST_CHECK : null, null);
    }

    /** 包内可见：允许单测注入本地白名单策略以验证外部重定向拦截。 */
    static ChapterParseResult fetchChaptersWithCheck(String url, String cookie, String userAgent, TrustUrlCheck trustCheck) {
        return fetchChaptersWithCheck(url, cookie, userAgent, trustCheck, null);
    }

    static ChapterParseResult fetchChaptersWithCheck(String url, String cookie, String userAgent,
                                                     TrustUrlCheck trustCheck,
                                                     AtomicReference<HttpURLConnection> activeConn) {
        ChapterParseResult res = new ChapterParseResult();
        if (isBlank(url)) {
            res.error = "目标地址为空";
            return res;
        }
        if (trustCheck != null && !trustCheck.isTrusted(url)) {
            res.error = "不可信目标地址";
            return res;
        }

        int redirects = 0;
        while (true) {
            HttpURLConnection conn = null;
            try {
                if (Thread.currentThread().isInterrupted()) {
                    res.error = "cancelled";
                    return res;
                }
                URL u = new URL(url);
                conn = (HttpURLConnection) u.openConnection();
                if (activeConn != null) activeConn.set(conn);
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(FETCH_CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(FETCH_READ_TIMEOUT_MS);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                conn.setRequestProperty("Referer", "https://mooc2-ans.chaoxing.com/");
                conn.setRequestProperty("User-Agent", userAgent == null ? "" : userAgent);
                if (cookie != null && !cookie.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookie);
                }

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    if (activeConn != null) activeConn.compareAndSet(conn, null);
                    conn.disconnect();
                    conn = null;
                    if (location == null || location.trim().isEmpty()) {
                        res.error = "重定向缺少 Location";
                        return res;
                    }
                    String nextUrl = resolveUrl(url, location.trim());
                    if (nextUrl.isEmpty()) {
                        res.error = "重定向地址无效";
                        return res;
                    }
                    if (trustCheck != null && !trustCheck.isTrusted(nextUrl)) {
                        res.error = "重定向地址不受信任";
                        return res;
                    }
                    if (isLoginUrl(nextUrl)) {
                        res.error = "need_login";
                        return res;
                    }
                    if (redirects >= MAX_REDIRECTS) {
                        res.error = "重定向次数过多";
                        return res;
                    }
                    url = nextUrl;
                    redirects++;
                    continue;
                }

                if (code < 200 || code >= 400) {
                    res.error = "HTTP " + code;
                    return res;
                }

                InputStream is = conn.getInputStream();
                if (is == null) {
                    res.error = "响应为空";
                    return res;
                }
                String ce = conn.getContentEncoding();
                if (ce != null && ce.toLowerCase(Locale.ROOT).contains("gzip")) {
                    is = new GZIPInputStream(is);
                }
                String html;
                try {
                    html = readLimitedUtf8(is, MAX_CHAPTER_HTML_BYTES);
                } finally {
                    try { is.close(); } catch (Throwable ignored) {}
                }
                return parseChaptersFromHtml(html);
            } catch (Throwable t) {
                String msg = t.getClass().getSimpleName();
                if (t.getMessage() != null && !t.getMessage().isEmpty()) {
                    msg += ": " + t.getMessage();
                }
                res.error = msg;
                return res;
            } finally {
                if (activeConn != null && conn != null) activeConn.compareAndSet(conn, null);
                if (conn != null) conn.disconnect();
            }
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static List<CurAnchor> findCurAnchors(String html) {
        List<CurAnchor> list = new ArrayList<CurAnchor>();
        Matcher m = CUR_ID_ATTR_RE.matcher(html);
        int len = html.length();
        while (m.find()) {
            int attrStart = m.start();
            if (attrStart <= 0 || !Character.isWhitespace(html.charAt(attrStart - 1))) {
                continue;
            }
            int tagStart = findOpeningTagStart(html, attrStart);
            if (tagStart < 0) continue;
            String tagName = readTagName(html, tagStart + 1);
            if (tagName.isEmpty()) continue;
            int openTagEnd = findTagEnd(html, m.end(), len);
            if (openTagEnd < 0) continue;
            list.add(new CurAnchor(tagStart, openTagEnd, tagName, m.group(2)));
        }
        return list;
    }

    private static int findOpeningTagStart(String html, int attrStart) {
        int min = Math.max(0, attrStart - 4096);
        char quote = 0;
        for (int i = attrStart - 1; i >= min; i--) {
            char ch = html.charAt(i);
            if (quote != 0) {
                if (ch == quote) quote = 0;
                continue;
            }
            if (ch == '"' || ch == '\'') {
                quote = ch;
            } else if (ch == '>') {
                return -1;
            } else if (ch == '<') {
                return i;
            }
        }
        return -1;
    }

    private static String readTagName(String html, int pos) {
        int len = html.length();
        if (pos >= len) return "";
        char first = html.charAt(pos);
        if (!((first >= 'a' && first <= 'z') || (first >= 'A' && first <= 'Z'))) return "";
        int i = pos + 1;
        while (i < len) {
            char ch = html.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')) {
                i++;
            } else {
                break;
            }
        }
        if (i < len && !Character.isWhitespace(html.charAt(i))) return "";
        return html.substring(pos, i);
    }

    private static int findTagEnd(String html, int from, int limit) {
        char quote = 0;
        for (int i = from; i < limit; i++) {
            char ch = html.charAt(i);
            if (quote != 0) {
                if (ch == quote) quote = 0;
            } else if (ch == '"' || ch == '\'') {
                quote = ch;
            } else if (ch == '>') {
                return i + 1;
            }
        }
        return -1;
    }

    private static int findMatchingBlockEnd(String html, int openTagEnd, int limit, String tagName) {
        if (openTagEnd >= 2 && html.charAt(openTagEnd - 2) == '/') {
            return openTagEnd;
        }
        Pattern tagPat = Pattern.compile("(?is)</?" + Pattern.quote(tagName) + "(?=\\s|>|/)");
        Matcher m = tagPat.matcher(html);
        m.region(openTagEnd, limit);
        int depth = 1;
        int pos = openTagEnd;
        while (pos < limit && m.find(pos)) {
            int matchStart = m.start();
            boolean isClose = matchStart + 1 < limit && html.charAt(matchStart + 1) == '/';
            int tagEnd = findTagEnd(html, m.end(), limit);
            if (tagEnd < 0) break;
            if (isClose) {
                depth--;
                if (depth == 0) {
                    return matchStart;
                }
            } else {
                boolean selfClosing = tagEnd >= 2 && html.charAt(tagEnd - 2) == '/';
                if (!selfClosing) depth++;
            }
            pos = tagEnd;
        }
        return limit;
    }

    private static Chapter parseChapterBlock(String id, String block) {
        Chapter ch = new Chapter();
        ch.id = id;

        // 1. 提取 <a ... class="...clicktitle..." ...>
        int pos = 0;
        int len = block.length();
        while (pos < len) {
            int aStart = findTagOpen(block, "a", pos, len);
            if (aStart < 0) break;
            int openEnd = findTagEnd(block, aStart + 2, len);
            if (openEnd < 0) break;
            String attrs = block.substring(aStart + 2, openEnd - 1);
            if (hasClassToken(extractAttr(attrs, "class"), "clicktitle")) {
                int closeIdx = indexOfIgnoreCase(block, "</a>", openEnd);
                String inner = closeIdx >= openEnd ? block.substring(openEnd, closeIdx) : "";
                String title = stripTagsAndCollapse(inner);
                if (title.isEmpty()) {
                    title = WHITESPACE_RE.matcher(unescapeHtml(extractAttr(attrs, "title"))).replaceAll(" ").trim();
                }
                ch.title = title;

                String rawHref = unescapeHtml(extractAttr(attrs, "href")).trim();
                if (!rawHref.isEmpty() && !startsWithIgnoreCase(rawHref, "javascript:")
                        && containsIgnoreCase(rawHref, "studentstudy")) {
                    ch.href = resolveUrl(STUDENTCOURSE_BASE, rawHref);
                }
                break;
            }
            pos = openEnd;
        }

        // 2. 检测 input.knowledgeJobCount
        boolean hasJobInput = false;
        pos = 0;
        while (pos < len) {
            int inStart = findTagOpen(block, "input", pos, len);
            if (inStart < 0) break;
            int openEnd = findTagEnd(block, inStart + 6, len);
            if (openEnd < 0) break;
            String attrs = block.substring(inStart + 6, openEnd - 1);
            if (hasClassToken(extractAttr(attrs, "class"), "knowledgeJobCount")) {
                hasJobInput = true;
                break;
            }
            pos = openEnd;
        }

        // 3. 检测 span.bntHoverTips
        String tipText = "";
        pos = 0;
        while (pos < len) {
            int spStart = findTagOpen(block, "span", pos, len);
            if (spStart < 0) break;
            int openEnd = findTagEnd(block, spStart + 5, len);
            if (openEnd < 0) break;
            String attrs = block.substring(spStart + 5, openEnd - 1);
            if (hasClassToken(extractAttr(attrs, "class"), "bntHoverTips")) {
                int closeIdx = findMatchingBlockEnd(block, openEnd, len, "span");
                tipText = stripTagsAndCollapse(block.substring(openEnd, closeIdx));
                break;
            }
            pos = openEnd;
        }

        ch.finished = tipText.contains("已完成");
        ch.unlock = !hasJobInput && tipText.contains("解锁");
        return ch;
    }

    private static String extractEntryHref(String html) {
        String entryHref = "";
        int pos = 0;
        int len = html.length();
        while (pos < len) {
            int aStart = findTagOpen(html, "a", pos, len);
            if (aStart < 0) break;
            int openEnd = findTagEnd(html, aStart + 2, len);
            if (openEnd < 0) break;
            String attrs = html.substring(aStart + 2, openEnd - 1);
            String raw = unescapeHtml(extractAttr(attrs, "href")).trim();
            if (!raw.isEmpty() && !startsWithIgnoreCase(raw, "javascript:")
                    && containsIgnoreCase(raw, "studentstudy")) {
                String abs = resolveUrl(STUDENTCOURSE_BASE, raw);
                if (!abs.isEmpty()) {
                    if (entryHref.isEmpty()) entryHref = abs;
                    if (HAS_ENC_RE.matcher(abs).find()) {
                        return abs;
                    }
                }
            }
            pos = openEnd;
        }
        return entryHref;
    }

    private static String extractEncFromHtml(String html) {
        String plainHtml = html.replace("&amp;", "&");
        Matcher m = ENC_QUERY_RE.matcher(plainHtml);
        if (!m.find()) return "";
        String raw = m.group(1);
        if (raw == null || raw.isEmpty()) return "";
        try {
            return URLDecoder.decode(raw.replace("+", "%2B"), StandardCharsets.UTF_8.name());
        } catch (Throwable t) {
            return raw;
        }
    }

    private static boolean looksLikeLoginHtml(String html) {
        return html.contains("passport2.chaoxing.com")
                || html.contains("passport.chaoxing.com")
                || html.contains("sso.chaoxing.com")
                || html.contains("/login?fid=")
                || html.contains("用户登录")
                || html.contains("请先登录")
                || html.contains("扫码登录");
    }

    private static int findTagOpen(String s, String tagName, int from, int limit) {
        int tagLen = tagName.length();
        int i = from;
        while (i < limit) {
            int lt = s.indexOf('<', i);
            if (lt < 0 || lt + 1 + tagLen >= limit) return -1;
            if (s.regionMatches(true, lt + 1, tagName, 0, tagLen)) {
                char next = s.charAt(lt + 1 + tagLen);
                if (Character.isWhitespace(next) || next == '>' || next == '/') {
                    return lt;
                }
            }
            i = lt + 1;
        }
        return -1;
    }

    private static String extractAttr(String attrs, String name) {
        if (attrs == null || attrs.isEmpty()) return "";
        int len = attrs.length();
        int i = 0;
        while (i < len) {
            while (i < len && (Character.isWhitespace(attrs.charAt(i)) || attrs.charAt(i) == '/')) i++;
            if (i >= len) break;
            int nameStart = i;
            while (i < len) {
                char ch = attrs.charAt(i);
                if (ch == '=' || Character.isWhitespace(ch) || ch == '/') break;
                i++;
            }
            String key = attrs.substring(nameStart, i);
            while (i < len && Character.isWhitespace(attrs.charAt(i))) i++;
            String val = "";
            if (i < len && attrs.charAt(i) == '=') {
                i++;
                while (i < len && Character.isWhitespace(attrs.charAt(i))) i++;
                if (i < len) {
                    char q = attrs.charAt(i);
                    if (q == '"' || q == '\'') {
                        int valStart = i + 1;
                        int valEnd = attrs.indexOf(q, valStart);
                        if (valEnd < 0) valEnd = len;
                        val = attrs.substring(valStart, valEnd);
                        i = valEnd + 1;
                    } else {
                        int valStart = i;
                        while (i < len && !Character.isWhitespace(attrs.charAt(i))
                                && attrs.charAt(i) != '/' && attrs.charAt(i) != '>') {
                            i++;
                        }
                        val = attrs.substring(valStart, i);
                    }
                }
            }
            if (key.equalsIgnoreCase(name)) return val;
        }
        return "";
    }

    private static boolean hasClassToken(String classAttr, String token) {
        if (classAttr == null || classAttr.isEmpty()) return false;
        int len = classAttr.length();
        int tokLen = token.length();
        int i = 0;
        while (i < len) {
            while (i < len && Character.isWhitespace(classAttr.charAt(i))) i++;
            if (i >= len) break;
            int start = i;
            while (i < len && !Character.isWhitespace(classAttr.charAt(i))) i++;
            if (i - start == tokLen && classAttr.regionMatches(start, token, 0, tokLen)) {
                return true;
            }
        }
        return false;
    }

    private static String stripTagsAndCollapse(String fragment) {
        if (fragment == null || fragment.isEmpty()) return "";
        String noTags = HTML_TAG_RE.matcher(fragment).replaceAll("");
        return WHITESPACE_RE.matcher(unescapeHtml(noTags)).replaceAll(" ").trim();
    }

    private static String unescapeHtml(String s) {
        if (s == null || s.isEmpty() || s.indexOf('&') < 0) return s == null ? "" : s;
        String out = s.replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&amp;", "&");
        if (out.indexOf("&#") < 0) return out;
        Matcher m = NUMERIC_ENTITY_RE.matcher(out);
        StringBuffer sb = new StringBuffer(out.length());
        while (m.find()) {
            String code = m.group(1);
            try {
                int cp = (code.charAt(0) == 'x' || code.charAt(0) == 'X')
                        ? Integer.parseInt(code.substring(1), 16)
                        : Integer.parseInt(code, 10);
                if (Character.isValidCodePoint(cp)) {
                    m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
                    continue;
                }
            } catch (Throwable ignored) {}
            m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String resolveUrl(String baseUrl, String raw) {
        try {
            return new URL(new URL(baseUrl), raw).toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean startsWithIgnoreCase(String s, String prefix) {
        return s.length() >= prefix.length() && s.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static boolean containsIgnoreCase(String s, String sub) {
        return indexOfIgnoreCase(s, sub, 0) >= 0;
    }

    private static int indexOfIgnoreCase(String s, String sub, int from) {
        int max = s.length() - sub.length();
        for (int i = Math.max(0, from); i <= max; i++) {
            if (s.regionMatches(true, i, sub, 0, sub.length())) return i;
        }
        return -1;
    }

    /** 学习通全局学生作业列表真实端点（按优先级自动降级；原 mooc2-ans/work/stu/work 已返回 404）。 */
    static final String[] DDL_ENDPOINTS = {
            "https://mooc1-api.chaoxing.com/work/stu-work",
            "https://mooc1.chaoxing.com/mooc-ans/work/stu-work",
            "https://mooc1.chaoxing.com/work/stu-work"
    };
    private static final int MAX_DDL_HTML_BYTES = 512 * 1024;

    /** 作业列表只读预览项（含可选所属课程与截止时间/倒计时）。 */
    static final class DdlItem {
        String title = "";
        String course = "";
        String status = "未提交";
        String deadline = "";
        long sortEpoch = Long.MAX_VALUE;
    }

    static final class DdlParseResult {
        final List<DdlItem> items = new ArrayList<DdlItem>();
        boolean hasMore = false;
        int totalDetected = 0;
        String error = "";
    }

    private static final Pattern DDL_TITLE_RE = Pattern.compile(
            "class=\"[^\"]*overHidden2[^\"]*\"[^>]*>\\s*([^<]{1,120})\\s*<");
    private static final Pattern DDL_ISO_DATE_RE = Pattern.compile(
            "(20\\d{2})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?(?:\\s+(\\d{1,2}):(\\d{2}))?");
    private static final Pattern DDL_REMAIN_RE = Pattern.compile(
            "剩余\\s*(?:(\\d+)\\s*天)?\\s*(?:(\\d+)\\s*(?:小时|时))?\\s*(?:(\\d+)\\s*(?:分钟|分))?");
    private static final Pattern DDL_SCORE_RE = Pattern.compile("^\\d+(?:\\.\\d+)?\\s*分$");

    private static final String[] DDL_EXCLUDED_STATUS_WORDS = {
            "已完成", "已提交", "待批阅", "已批阅", "已批改", "已过期",
            "已截止", "已结束", "待互评", "批阅中", "互评中", "已作答", "已交"
    };
    private static final String[] DDL_PENDING_STATUS_WORDS = {
            "未提交", "未交", "待完成", "待做", "未完成", "待重做", "重做", "已退回"
    };

    private static boolean isExcludedDdlStatus(String text) {
        if (isBlank(text)) return false;
        String t = text.trim();
        if (DDL_SCORE_RE.matcher(t).matches()) return true;
        for (String w : DDL_EXCLUDED_STATUS_WORDS) {
            if (t.contains(w)) return true;
        }
        return false;
    }

    private static String extractPendingDdlStatus(String text) {
        if (isBlank(text)) return "";
        String t = text.trim();
        for (String w : DDL_PENDING_STATUS_WORDS) {
            if (t.contains(w)) return w;
        }
        return "";
    }

    private static void extractDdlDeadline(String text, long nowEpochMs, DdlItem it) {
        if (isBlank(text) || it == null) return;
        Matcher dm = DDL_ISO_DATE_RE.matcher(text);
        if (dm.find()) {
            try {
                int yr = Integer.parseInt(dm.group(1));
                int mo = Integer.parseInt(dm.group(2));
                int dy = Integer.parseInt(dm.group(3));
                int hh = dm.group(4) != null ? Integer.parseInt(dm.group(4)) : 23;
                int mm = dm.group(5) != null ? Integer.parseInt(dm.group(5)) : 59;
                if (mo >= 1 && mo <= 12 && dy >= 1 && dy <= 31 && hh >= 0 && hh <= 23 && mm >= 0 && mm <= 59) {
                    it.deadline = String.format(Locale.US, "%04d-%02d-%02d %02d:%02d", yr, mo, dy, hh, mm);
                    java.util.GregorianCalendar cal = new java.util.GregorianCalendar(yr, mo - 1, dy, hh, mm, 0);
                    cal.set(java.util.Calendar.MILLISECOND, 0);
                    it.sortEpoch = cal.getTimeInMillis();
                    return;
                }
            } catch (Throwable ignored) {}
        }
        Matcher rm = DDL_REMAIN_RE.matcher(text);
        while (rm.find()) {
            String dStr = rm.group(1);
            String hStr = rm.group(2);
            String mStr = rm.group(3);
            if (dStr == null && hStr == null && mStr == null) continue;
            try {
                long days = dStr != null ? Long.parseLong(dStr) : 0L;
                long hours = hStr != null ? Long.parseLong(hStr) : 0L;
                long mins = mStr != null ? Long.parseLong(mStr) : 0L;
                long remainMs = (days * 86400L + hours * 3600L + mins * 60L) * 1000L;
                StringBuilder label = new StringBuilder("剩余");
                if (days > 0) label.append(days).append("天");
                if (hours > 0) label.append(hours).append("小时");
                if (mins > 0) label.append(mins).append("分钟");
                if (label.length() > 2) {
                    it.deadline = label.toString();
                    it.sortEpoch = nowEpochMs + remainMs;
                    return;
                }
            } catch (Throwable ignored) {}
        }
    }

    private static String extractFirstTagText(String block, String tagName) {
        int len = block.length();
        int open = findTagOpen(block, tagName, 0, len);
        if (open < 0) return "";
        int openEnd = findTagEnd(block, open + 1 + tagName.length(), len);
        if (openEnd < 0) return "";
        int close = findMatchingBlockEnd(block, openEnd, len, tagName);
        if (close <= openEnd) return "";
        return stripTagsAndCollapse(block.substring(openEnd, close));
    }

    /**
     * 解析学习通未交作业列表 HTML：
     * - 兼容全局学生作业页（mooc1-api / mooc1 `work/stu-work` 的 `<li data="...">` 结构）与新版 `overHidden2` 列表结构；
     * - 自动过滤已完成 / 已提交 / 待批阅 / 已批阅 / 已过期 / 已得分条目，仅保留未交与待重做作业；
     * - 支持绝对截止时间（YYYY-MM-DD [HH:mm]）与相对倒计时（剩余X天X小时X分钟），统一按截止先后升序排列；
     * - 超过 maxItems 条时设置 hasMore=true，不把预览条数误当总数。
     */
    static DdlParseResult parseDdlItems(String html, int maxItems) {
        return parseDdlItems(html, maxItems, System.currentTimeMillis());
    }

    static DdlParseResult parseDdlItems(String html, int maxItems, long nowEpochMs) {
        DdlParseResult res = new DdlParseResult();
        if (isBlank(html)) return res;
        int cap = maxItems <= 0 ? 8 : maxItems;
        List<DdlItem> all = new ArrayList<DdlItem>();
        boolean sawWorkLi = false;

        int pos = 0;
        int len = html.length();
        while (pos < len) {
            int liStart = findTagOpen(html, "li", pos, len);
            if (liStart < 0) break;
            int openEnd = findTagEnd(html, liStart + 3, len);
            if (openEnd < 0) break;
            int close = findMatchingBlockEnd(html, openEnd, len, "li");
            if (close < openEnd) {
                pos = openEnd;
                continue;
            }
            String attrs = html.substring(liStart + 3, openEnd - 1);
            String block = html.substring(openEnd, close);
            pos = close;

            String dataAttr = extractAttr(attrs, "data").trim();
            boolean hasDataAttr = !dataAttr.isEmpty() && !startsWithIgnoreCase(dataAttr, "javascript:");
            boolean hasOverHidden = containsIgnoreCase(block, "overHidden2");
            if (!hasDataAttr && !hasOverHidden) continue;
            sawWorkLi = true;

            String title = "";
            Matcher tm = DDL_TITLE_RE.matcher(block);
            if (tm.find()) {
                title = stripTagsAndCollapse(tm.group(1));
            }
            if (title.isEmpty()) {
                title = extractFirstTagText(block, "p");
            }
            if (title.isEmpty()) continue;

            // 扫描块内 span / div：提取状态与所属课程名
            String statusFromClass = "";
            String statusFromScan = "";
            boolean excluded = false;
            String courseCandidate = "";

            String[] tagNames = { "span", "div", "em" };
            for (String tag : tagNames) {
                int tp = 0;
                int blen = block.length();
                while (tp < blen) {
                    int ts = findTagOpen(block, tag, tp, blen);
                    if (ts < 0) break;
                    int te = findTagEnd(block, ts + 1 + tag.length(), blen);
                    if (te < 0) break;
                    int tc = findMatchingBlockEnd(block, te, blen, tag);
                    if (tc < te) {
                        tp = te;
                        continue;
                    }
                    String tAttrs = block.substring(ts + 1 + tag.length(), te - 1);
                    String tCls = extractAttr(tAttrs, "class");
                    String txt = stripTagsAndCollapse(block.substring(te, tc));
                    tp = tc;
                    if (txt.isEmpty()) continue;

                    boolean isStatusEl = hasClassToken(tCls, "status") || containsIgnoreCase(tCls, "status");
                    if (isStatusEl) {
                        if (isExcludedDdlStatus(txt)) {
                            excluded = true;
                            break;
                        }
                        String pend = extractPendingDdlStatus(txt);
                        if (!pend.isEmpty() && statusFromClass.isEmpty()) {
                            statusFromClass = pend;
                        } else if (statusFromClass.isEmpty() && txt.length() <= 16) {
                            statusFromClass = txt;
                        }
                        continue;
                    }

                    if (txt.length() <= 24) {
                        if (isExcludedDdlStatus(txt)) {
                            excluded = true;
                            break;
                        }
                        String pend = extractPendingDdlStatus(txt);
                        if (!pend.isEmpty()) {
                            if (statusFromScan.isEmpty()) statusFromScan = pend;
                            continue;
                        }
                    }

                    if ("span".equals(tag) && courseCandidate.isEmpty()
                            && !txt.equals(title)
                            && txt.length() <= 40
                            && !hasClassToken(tCls, "time")
                            && !containsIgnoreCase(tCls, "time")
                            && !txt.contains("截止")
                            && !txt.contains("剩余")
                            && !DDL_ISO_DATE_RE.matcher(txt).find()
                            && !DDL_SCORE_RE.matcher(txt).matches()) {
                        courseCandidate = txt;
                    }
                }
                if (excluded) break;
            }
            if (excluded) continue;

            String finalStatus = !statusFromClass.isEmpty() ? statusFromClass
                    : (!statusFromScan.isEmpty() ? statusFromScan : "");
            if (finalStatus.isEmpty()) {
                String plainBlock = stripTagsAndCollapse(block);
                if (isExcludedDdlStatus(plainBlock) && extractPendingDdlStatus(plainBlock).isEmpty()) {
                    continue;
                }
                finalStatus = "未提交";
            }

            DdlItem it = new DdlItem();
            it.title = title;
            it.course = courseCandidate;
            it.status = finalStatus;
            String ariaLabel = unescapeHtml(extractAttr(attrs, "aria-label"));
            extractDdlDeadline(block + " " + ariaLabel, nowEpochMs, it);
            all.add(it);
        }

        // 若页面完全不包含作业 <li> 结构，再回退按 overHidden2 扫描旧格式片段
        if (!sawWorkLi) {
            Matcher m = DDL_TITLE_RE.matcher(html);
            while (m.find()) {
                String title = stripTagsAndCollapse(m.group(1));
                if (title.isEmpty()) continue;
                int winStart = m.end();
                int winEnd = Math.min(html.length(), m.end() + 500);
                int nextLi = indexOfIgnoreCase(html, "</li>", winStart);
                if (nextLi >= winStart && nextLi < winEnd) {
                    winEnd = nextLi;
                }
                int nextItem = indexOfIgnoreCase(html, "overHidden2", winStart);
                if (nextItem >= winStart && nextItem < winEnd) {
                    winEnd = nextItem;
                }
                String window = html.substring(winStart, winEnd);
                String plainWin = stripTagsAndCollapse(window);
                if (isExcludedDdlStatus(plainWin) && extractPendingDdlStatus(plainWin).isEmpty()) {
                    continue;
                }
                DdlItem it = new DdlItem();
                it.title = title;
                String pend = extractPendingDdlStatus(plainWin);
                it.status = pend.isEmpty() ? "未提交" : pend;
                extractDdlDeadline(window, nowEpochMs, it);
                all.add(it);
            }
        }

        res.totalDetected = all.size();
        java.util.Collections.sort(all, new java.util.Comparator<DdlItem>() {
            @Override
            public int compare(DdlItem a, DdlItem b) {
                return Long.compare(a.sortEpoch, b.sortEpoch);
            }
        });
        if (all.size() > cap) {
            res.hasMore = true;
            res.items.addAll(all.subList(0, cap));
        } else {
            res.items.addAll(all);
        }
        return res;
    }

    /** 原生拉取学习通全局未交作业列表（带多端点自动降级、gzip 与可信重定向校验）。 */
    static DdlParseResult fetchDdlNative(String cookie, String userAgent) {
        return fetchDdlFromEndpoints(DDL_ENDPOINTS, cookie, userAgent, CHAOXING_TRUST_CHECK, 8);
    }

    /** 包内可见：支持 JVM 本地 HttpServer 单测注入端点列表与白名单策略。 */
    static DdlParseResult fetchDdlFromEndpoints(String[] endpoints, String cookie, String userAgent,
                                                TrustUrlCheck trustCheck, int maxItems) {
        DdlParseResult lastErr = new DdlParseResult();
        if (endpoints == null || endpoints.length == 0) {
            lastErr.error = "未配置作业接口地址";
            return lastErr;
        }
        for (String ep : endpoints) {
            if (isBlank(ep)) continue;
            DdlParseResult attempt = fetchDdlSingleEndpoint(ep, cookie, userAgent, trustCheck, maxItems);
            if (attempt.error.isEmpty()) {
                return attempt;
            }
            // 登录失效或重定向安全拦截应立即中止，不再继续尝试备用端点
            if ("need_login".equals(attempt.error)
                    || attempt.error.startsWith("登录态")
                    || attempt.error.contains("不受信任")
                    || attempt.error.contains("不可信")) {
                return attempt;
            }
            lastErr = attempt;
        }
        if (lastErr.error.isEmpty()) {
            lastErr.error = "未获取到作业数据";
        }
        return lastErr;
    }

    private static DdlParseResult fetchDdlSingleEndpoint(String startUrl, String cookie, String userAgent,
                                                         TrustUrlCheck trustCheck, int maxItems) {
        DdlParseResult res = new DdlParseResult();
        if (isBlank(startUrl)) {
            res.error = "目标地址为空";
            return res;
        }
        if (trustCheck != null && !trustCheck.isTrusted(startUrl)) {
            res.error = "不可信目标地址";
            return res;
        }
        String url = startUrl;
        int redirects = 0;
        while (true) {
            HttpURLConnection conn = null;
            try {
                if (Thread.currentThread().isInterrupted()) {
                    res.error = "已取消";
                    return res;
                }
                URL u = new URL(url);
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                conn.setRequestMethod("GET");
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
                conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                conn.setRequestProperty("Referer", u.getProtocol() + "://" + u.getAuthority() + "/");
                conn.setRequestProperty("User-Agent", userAgent == null ? "" : userAgent);
                if (cookie != null && !cookie.isEmpty()) {
                    conn.setRequestProperty("Cookie", cookie);
                }

                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (location == null || location.trim().isEmpty()) {
                        res.error = "重定向缺少 Location";
                        return res;
                    }
                    String nextUrl = resolveUrl(url, location.trim());
                    if (nextUrl.isEmpty()) {
                        res.error = "重定向地址无效";
                        return res;
                    }
                    if (isLoginUrl(nextUrl)) {
                        res.error = "need_login";
                        return res;
                    }
                    if (trustCheck != null && !trustCheck.isTrusted(nextUrl)) {
                        res.error = "重定向地址不受信任";
                        return res;
                    }
                    if (redirects >= MAX_REDIRECTS) {
                        res.error = "重定向次数过多";
                        return res;
                    }
                    url = nextUrl;
                    redirects++;
                    continue;
                }

                if (code == 401 || code == 403) {
                    res.error = "登录态可能已过期（HTTP " + code + "）";
                    return res;
                }
                if (code < 200 || code >= 300) {
                    res.error = "HTTP " + code;
                    return res;
                }

                InputStream is = conn.getInputStream();
                if (is == null) {
                    res.error = "响应为空";
                    return res;
                }
                String ce = conn.getContentEncoding();
                if (ce != null && ce.toLowerCase(Locale.ROOT).contains("gzip")) {
                    is = new GZIPInputStream(is);
                }
                String html;
                try {
                    html = readLimitedUtf8(is, MAX_DDL_HTML_BYTES);
                } finally {
                    try { is.close(); } catch (Throwable ignored) {}
                }
                DdlParseResult parsed = parseDdlItems(html, maxItems);
                if (parsed.items.isEmpty() && looksLikeLoginHtml(html)) {
                    parsed.error = "need_login";
                }
                return parsed;
            } catch (Throwable t) {
                res.error = "网络异常：" + t.getClass().getSimpleName();
                return res;
            } finally {
                if (conn != null) {
                    try { conn.disconnect(); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static String readLimitedUtf8(InputStream is, int limit) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(16384);
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = is.read(buf)) > 0) {
            int keep = Math.min(n, limit - total);
            if (keep > 0) {
                bos.write(buf, 0, keep);
                total += keep;
            }
            if (total >= limit) break;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
