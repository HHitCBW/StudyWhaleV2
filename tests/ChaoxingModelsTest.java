package com.whale.studyhelper;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/** ChaoxingModels 纯 JVM 单元测试（不依赖 Android 运行时 org.json 实现）。 */
public class ChaoxingModelsTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    public static void main(String[] args) throws Exception {
        ChaoxingModels.Course c = new ChaoxingModels.Course();
        c.title = "高等数学";
        c.courseId = "101";
        c.clazzId = "202";
        c.cpi = "303";
        check("course key", "101|202".equals(c.key()));

        ChaoxingModels.Chapter ch1 = new ChaoxingModels.Chapter();
        ch1.id = "10"; ch1.finished = true; ch1.unlock = false;
        ChaoxingModels.Chapter ch2 = new ChaoxingModels.Chapter();
        ch2.id = "11"; ch2.finished = false; ch2.unlock = true;
        ChaoxingModels.Chapter ch3 = new ChaoxingModels.Chapter();
        ch3.id = "12"; ch3.title = "第三章"; ch3.finished = false; ch3.unlock = false;
        ch3.href = "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=99&courseId=101";

        ChaoxingModels.Chapter picked = ChaoxingModels.pickStartChapter(Arrays.asList(ch1, ch2, ch3));
        check("pickStartChapter skips finished & locked", picked != null && "12".equals(picked.id));
        check("pickStartChapter returns null when all done", ChaoxingModels.pickStartChapter(Arrays.asList(ch1, ch2)) == null);

        // buildStudyUrl: knowledge/cards 专属 enc
        String u1 = ChaoxingModels.buildStudyUrl(c, ch3, "cardsEnc777", "12", "");
        check("buildStudyUrl cards enc uses mooc1", u1.startsWith("https://mooc1.chaoxing.com/mycourse/studentstudy?"));
        check("buildStudyUrl cards enc contains enc", u1.contains("enc=cardsEnc777"));
        check("buildStudyUrl cards enc contains chapterId", u1.contains("chapterId=12"));
        check("buildStudyUrl cards enc contains mooc2", u1.contains("mooc2=1"));

        // buildStudyUrl: 替换旧 href 里的 chapterId 并补 enc
        String u2 = ChaoxingModels.buildStudyUrl(c, ch3, "fallbackEnc", "", "");
        check("buildStudyUrl replaces chapterId", u2.contains("chapterId=12") && !u2.contains("chapterId=99"));
        check("buildStudyUrl appends enc & mooc2", u2.contains("enc=fallbackEnc") && u2.contains("mooc2=1"));

        // buildStudyUrl: http 升级 https
        ChaoxingModels.Chapter chHttp = new ChaoxingModels.Chapter();
        chHttp.id = "15";
        chHttp.href = "http://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=15&enc=e1";
        String u3 = ChaoxingModels.buildStudyUrl(c, chHttp, "", "", "");
        check("buildStudyUrl upgrades http to https", u3.startsWith("https://") && u3.contains("mooc2=1"));

        // isLoginUrl & jsEscape
        check("isLoginUrl passport2", ChaoxingModels.isLoginUrl("https://passport2.chaoxing.com/login"));
        check("isLoginUrl sso", ChaoxingModels.isLoginUrl("https://sso.chaoxing.com/auth"));
        check("isLoginUrl false on mooc1", !ChaoxingModels.isLoginUrl("https://mooc1.chaoxing.com/mycourse/studentstudy"));
        check("jsEscape quotes", "a\\'b".equals(ChaoxingModels.jsEscape("a'b")));
        check("jsEscape newline stripped", "ab".equals(ChaoxingModels.jsEscape("a\nb\r")));

        // ---- parseChaptersFromHtml ----
        String sampleHtml =
                "<html><body>" +
                "<div class=\"top\"><a href=\"/mooc2-ans/mycourse/studentstudy?chapterId=100&amp;courseId=101\">入口无enc</a></div>" +
                "<div class=\"chapter_unit\"><ul>" +
                "  <li>" +
                "    <div class=\"catalog_name\" id=\"cur1001\">" +
                "      <div class=\"nested\"><span>1.1</span></div>" +
                "      <a class=\"posCatalog_name clicktitle\" href=\"/mycourse/studentstudy?chapterId=1001&amp;courseId=101&amp;clazzid=202\">" +
                "        <span class=\"num\">1.1</span>\n  课程导学  " +
                "      </a>" +
                "      <input type=\"hidden\" class=\"knowledgeJobCount\" value=\"1\" />" +
                "      <span class=\"bntHoverTips\">已完成</span>" +
                "    </div>" +
                "  </li>" +
                "  <li>" +
                "    <div id='cur1002' class='catalog_name'>" +
                "      <a title='1.2 微积分基础' href='https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=1002&amp;courseId=101&amp;enc=abc%2F123' class='clicktitle'><span></span></a>" +
                "      <input type='hidden' class='knowledgeJobCount' value='2' />" +
                "      <span class='bntHoverTips'>2个任务点</span>" +
                "    </div>" +
                "  </li>" +
                "  <li>" +
                "    <div id=\"cur1003\">" +
                "      <a class=\"clicktitle\" href=\"javascript:void(0);\">1.3 尚未解锁章节</a>" +
                "      <span class=\"bntHoverTips\">待解锁</span>" +
                "    </div>" +
                "  </li>" +
                "  <li>" +
                "    <div id=\"cur1004\">" +
                "      <a class=\"clicktitle\" href=\"/mycourse/studentstudy?chapterId=1004&amp;courseId=101\">1.4 有任务点但文案含解锁</a>" +
                "      <input type=\"hidden\" class=\"knowledgeJobCount\" value=\"1\" />" +
                "      <span class=\"bntHoverTips\">可解锁测验</span>" +
                "    </div>" +
                "  </li>" +
                "</ul></div>" +
                "</body></html>";

        ChaoxingModels.ChapterParseResult parsed = ChaoxingModels.parseChaptersFromHtml(sampleHtml);
        check("parseHtml no error", parsed.error.isEmpty());
        check("parseHtml count == 4", parsed.chapters.size() == 4);
        check("parseHtml finishedCount == 1", parsed.finishedCount == 1);
        check("parseHtml startChapter is 1002", parsed.startChapter != null && "1002".equals(parsed.startChapter.id));

        ChaoxingModels.Chapter p0 = parsed.chapters.get(0);
        check("parseHtml ch0 id", "1001".equals(p0.id));
        check("parseHtml ch0 title collapsed", "1.1 课程导学".equals(p0.title));
        check("parseHtml ch0 finished", p0.finished && !p0.unlock);
        check("parseHtml ch0 href resolved & unescaped",
                "https://mooc2-ans.chaoxing.com/mycourse/studentstudy?chapterId=1001&courseId=101&clazzid=202".equals(p0.href));

        ChaoxingModels.Chapter p1 = parsed.chapters.get(1);
        check("parseHtml ch1 title attribute fallback", "1.2 微积分基础".equals(p1.title));
        check("parseHtml ch1 pending", !p1.finished && !p1.unlock);
        check("parseHtml ch1 href unescaped",
                "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=1002&courseId=101&enc=abc%2F123".equals(p1.href));

        ChaoxingModels.Chapter p2 = parsed.chapters.get(2);
        check("parseHtml ch2 locked", !p2.finished && p2.unlock);
        check("parseHtml ch2 javascript href ignored", p2.href.isEmpty());

        ChaoxingModels.Chapter p3 = parsed.chapters.get(3);
        check("parseHtml ch3 jobEl prevents unlock", !p3.unlock);

        check("parseHtml entryHref prefers enc",
                "https://mooc1.chaoxing.com/mycourse/studentstudy?chapterId=1002&courseId=101&enc=abc%2F123".equals(parsed.entryHref));
        check("parseHtml enc url-decoded", "abc/123".equals(parsed.enc));

        // login page detection
        ChaoxingModels.ChapterParseResult loginByHost = ChaoxingModels.parseChaptersFromHtml(
                "<html><script>location='https://passport2.chaoxing.com/login?fid=0'</script></html>");
        check("parseHtml login by passport2", "need_login".equals(loginByHost.error));

        ChaoxingModels.ChapterParseResult loginByText = ChaoxingModels.parseChaptersFromHtml(
                "<html><head><title>用户登录</title></head><body>请扫码</body></html>");
        check("parseHtml login by text", "need_login".equals(loginByText.error));

        ChaoxingModels.ChapterParseResult emptyRes = ChaoxingModels.parseChaptersFromHtml("");
        check("parseHtml empty safe", emptyRes.chapters.isEmpty() && emptyRes.error.isEmpty() && emptyRes.startChapter == null);
        ChaoxingModels.ChapterParseResult nullRes = ChaoxingModels.parseChaptersFromHtml(null);
        check("parseHtml null safe", nullRes.chapters.isEmpty() && nullRes.error.isEmpty());

        // unquoted self-closing attribute: <input class=knowledgeJobCount/>
        ChaoxingModels.ChapterParseResult unquotedRes = ChaoxingModels.parseChaptersFromHtml(
                "<div class=\"chapter_unit\"><ul><li><div id=\"cur2001\">" +
                "<a class=\"clicktitle\" href=\"/mycourse/studentstudy?chapterId=2001\">2.1 自闭合属性</a>" +
                "<input class=knowledgeJobCount/>" +
                "<span class=bntHoverTips>待解锁测验</span>" +
                "</div></li></ul></div>");
        check("parseHtml unquoted self-closing knowledgeJobCount parsed",
                unquotedRes.chapters.size() == 1 && !unquotedRes.chapters.get(0).unlock);

        // ---- resolveTargetChapters ----
        List<ChaoxingModels.Chapter> catalog = parsed.chapters; // 1001(done), 1002(pending), 1003(locked), 1004(pending)
        List<ChaoxingModels.Chapter> allPending = ChaoxingModels.resolveTargetChapters(catalog, "ALL_PENDING", null);
        check("resolve ALL_PENDING size == 2", allPending.size() == 2);
        check("resolve ALL_PENDING order", "1002".equals(allPending.get(0).id) && "1004".equals(allPending.get(1).id));

        List<ChaoxingModels.Chapter> defaultPending = ChaoxingModels.resolveTargetChapters(catalog, null, null);
        check("resolve null mode defaults to ALL_PENDING", defaultPending.size() == 2);

        Set<String> customIds = new HashSet<String>(Arrays.asList("1001", "1003", "1004"));
        List<ChaoxingModels.Chapter> custom = ChaoxingModels.resolveTargetChapters(catalog, "CUSTOM", customIds);
        check("resolve CUSTOM size == 2 (rewatch 1001, skip locked 1003, include 1004)", custom.size() == 2);
        check("resolve CUSTOM catalog order & allows finished", "1001".equals(custom.get(0).id) && "1004".equals(custom.get(1).id));

        check("resolve null chapters -> empty", ChaoxingModels.resolveTargetChapters(null, "ALL_PENDING", null).isEmpty());
        check("resolve CUSTOM null ids -> empty", ChaoxingModels.resolveTargetChapters(catalog, "CUSTOM", null).isEmpty());
        check("resolve CUSTOM empty ids -> empty", ChaoxingModels.resolveTargetChapters(catalog, "CUSTOM", Collections.<String>emptySet()).isEmpty());
        check("resolve list with null element",
                ChaoxingModels.resolveTargetChapters(Arrays.asList((ChaoxingModels.Chapter) null, ch3), "ALL_PENDING", null).size() == 1);

        // fetchChaptersNative / fetchChaptersInternal / fetchChaptersWithCheck
        ChaoxingModels.ChapterParseResult nullCourseRes = ChaoxingModels.fetchChaptersNative(null, "", "");
        check("fetchChaptersNative null course sets error", !nullCourseRes.error.isEmpty());

        ChaoxingModels.ChapterParseResult untrustedInit = ChaoxingModels.fetchChaptersInternal(
                "http://evil.example.com/studentcourse", "", "UA", true);
        check("fetchChaptersInternal rejects untrusted host", "不可信目标地址".equals(untrustedInit.error));

        final String[] seenCookie = new String[1];
        final String[] seenUa = new String[1];
        final String[] seenAe = new String[1];
        final byte[] htmlBytes = sampleHtml.getBytes(StandardCharsets.UTF_8);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/plain", new HttpHandler() {
            public void handle(HttpExchange ex) {
                seenCookie[0] = ex.getRequestHeaders().getFirst("Cookie");
                seenUa[0] = ex.getRequestHeaders().getFirst("User-Agent");
                seenAe[0] = ex.getRequestHeaders().getFirst("Accept-Encoding");
                try {
                    ex.sendResponseHeaders(200, htmlBytes.length);
                    OutputStream os = ex.getResponseBody();
                    os.write(htmlBytes);
                    os.close();
                } catch (Exception ignored) {}
            }
        });
        server.createContext("/gzip", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    GZIPOutputStream gz = new GZIPOutputStream(bos);
                    gz.write(htmlBytes);
                    gz.close();
                    byte[] gzBytes = bos.toByteArray();
                    ex.getResponseHeaders().add("Content-Encoding", "gzip");
                    ex.sendResponseHeaders(200, gzBytes.length);
                    OutputStream os = ex.getResponseBody();
                    os.write(gzBytes);
                    os.close();
                } catch (Exception ignored) {}
            }
        });
        server.createContext("/r0", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try { ex.getResponseHeaders().add("Location", "/r1"); ex.sendResponseHeaders(302, -1); ex.close(); } catch (Exception ignored) {}
            }
        });
        server.createContext("/r1", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try { ex.getResponseHeaders().add("Location", "/r2"); ex.sendResponseHeaders(302, -1); ex.close(); } catch (Exception ignored) {}
            }
        });
        server.createContext("/r2", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try { ex.getResponseHeaders().add("Location", "/r3"); ex.sendResponseHeaders(302, -1); ex.close(); } catch (Exception ignored) {}
            }
        });
        server.createContext("/r3", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try { ex.getResponseHeaders().add("Location", "/plain"); ex.sendResponseHeaders(302, -1); ex.close(); } catch (Exception ignored) {}
            }
        });
        server.createContext("/to-login", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try {
                    ex.getResponseHeaders().add("Location", "https://passport2.chaoxing.com/login?fid=0");
                    ex.sendResponseHeaders(302, -1);
                    ex.close();
                } catch (Exception ignored) {}
            }
        });
        server.createContext("/to-evil-login", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try {
                    ex.getResponseHeaders().add("Location", "http://evil.com/login?fid=1");
                    ex.sendResponseHeaders(302, -1);
                    ex.close();
                } catch (Exception ignored) {}
            }
        });
        server.createContext("/403", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try {
                    byte[] b = "forbidden".getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(403, b.length);
                    OutputStream os = ex.getResponseBody();
                    os.write(b);
                    os.close();
                } catch (Exception ignored) {}
            }
        });
        server.createContext("/500", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try {
                    byte[] b = "error".getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(500, b.length);
                    OutputStream os = ex.getResponseBody();
                    os.write(b);
                    os.close();
                } catch (Exception ignored) {}
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            final String base = "http://127.0.0.1:" + port;
            ChaoxingModels.TrustUrlCheck localOrChaoxing = new ChaoxingModels.TrustUrlCheck() {
                @Override
                public boolean isTrusted(String u) {
                    return (u != null && u.startsWith(base + "/")) || NetGuard.isTrustedWebUrl(u);
                }
            };

            ChaoxingModels.ChapterParseResult httpPlain = ChaoxingModels.fetchChaptersInternal(
                    base + "/plain", "UID=42; _d=abc", "StudyWhaleTest/3.0", false);
            check("fetchChaptersInternal 200 plain ok", httpPlain.error.isEmpty() && httpPlain.chapters.size() == 4);
            check("fetchChaptersInternal sends Cookie", "UID=42; _d=abc".equals(seenCookie[0]));
            check("fetchChaptersInternal sends User-Agent", "StudyWhaleTest/3.0".equals(seenUa[0]));
            check("fetchChaptersInternal sends Accept-Encoding gzip",
                    seenAe[0] != null && seenAe[0].toLowerCase().contains("gzip"));

            ChaoxingModels.ChapterParseResult httpGzip = ChaoxingModels.fetchChaptersInternal(
                    base + "/gzip", "", "UA", false);
            check("fetchChaptersInternal 200 gzip ok", httpGzip.error.isEmpty() && httpGzip.chapters.size() == 4 && "abc/123".equals(httpGzip.enc));

            ChaoxingModels.ChapterParseResult redir3 = ChaoxingModels.fetchChaptersWithCheck(
                    base + "/r1", "", "UA", localOrChaoxing);
            check("fetchChaptersWithCheck 3 redirects allowed", redir3.error.isEmpty() && redir3.chapters.size() == 4);

            ChaoxingModels.ChapterParseResult redir4 = ChaoxingModels.fetchChaptersWithCheck(
                    base + "/r0", "", "UA", localOrChaoxing);
            check("fetchChaptersWithCheck >3 redirects rejected", "重定向次数过多".equals(redir4.error));

            ChaoxingModels.ChapterParseResult redirLogin = ChaoxingModels.fetchChaptersWithCheck(
                    base + "/to-login", "", "UA", localOrChaoxing);
            check("fetchChaptersWithCheck login redirect -> need_login", "need_login".equals(redirLogin.error));

            ChaoxingModels.ChapterParseResult redirEvilLogin = ChaoxingModels.fetchChaptersWithCheck(
                    base + "/to-evil-login", "", "UA", localOrChaoxing);
            check("fetchChaptersWithCheck untrusted login redirect rejected as untrusted",
                    "重定向地址不受信任".equals(redirEvilLogin.error));

            ChaoxingModels.ChapterParseResult res403 = ChaoxingModels.fetchChaptersInternal(
                    base + "/403", "", "UA", false);
            check("fetchChaptersInternal 403 error", "HTTP 403".equals(res403.error));

            ChaoxingModels.ChapterParseResult res500 = ChaoxingModels.fetchChaptersInternal(
                    base + "/500", "", "UA", false);
            check("fetchChaptersInternal 500 error", "HTTP 500".equals(res500.error));
        } finally {
            server.stop(0);
        }

        // v3.1.2 #07：parseDdlItems 覆盖 0 条、超过 8 条截断标记、可靠截止时间提取与升序排序
        ChaoxingModels.DdlParseResult ddlEmpty = ChaoxingModels.parseDdlItems("", 8);
        check("parseDdlItems empty -> 0 items & !hasMore", ddlEmpty.items.isEmpty() && !ddlEmpty.hasMore);

        StringBuilder ddlHtml = new StringBuilder();
        ddlHtml.append("<li><p class=\"overHidden2\">无截止时间练习</p><span>未提交</span></li>");
        ddlHtml.append("<li><p class=\"overHidden2\">较晚作业</p><span>截止时间：2026-12-31 23:59</span></li>");
        ddlHtml.append("<li><p class=\"overHidden2\">最早作业</p><span>截止时间：2026-12-30 18:00</span></li>");
        for (int k = 1; k <= 8; k++) {
            ddlHtml.append("<li><p class=\"overHidden2\">常规作业").append(k).append("</p><span>未提交</span></li>");
        }
        ChaoxingModels.DdlParseResult ddlMany = ChaoxingModels.parseDdlItems(ddlHtml.toString(), 8);
        check("parseDdlItems >8 caps at 8 and marks hasMore",
                ddlMany.items.size() == 8 && ddlMany.hasMore && ddlMany.totalDetected == 11);
        check("parseDdlItems sorts dated items ascending before undated",
                "最早作业".equals(ddlMany.items.get(0).title)
                        && "2026-12-30 18:00".equals(ddlMany.items.get(0).deadline)
                        && "较晚作业".equals(ddlMany.items.get(1).title)
                        && "2026-12-31 23:59".equals(ddlMany.items.get(1).deadline)
                        && ddlMany.items.get(2).deadline.isEmpty());

        // v3.1.3：stu-work 真实 <li data=...> 结构、非未交状态过滤、相对倒计时排序与端点自动降级
        check("DDL_ENDPOINTS are trusted chaoxing URLs and avoid broken mooc2-ans/work/stu/work",
                ChaoxingModels.DDL_ENDPOINTS.length >= 2
                        && NetGuard.isTrustedWebUrl(ChaoxingModels.DDL_ENDPOINTS[0])
                        && !ChaoxingModels.DDL_ENDPOINTS[0].contains("/mooc2-ans/work/stu/work"));

        long fixedNow = new java.util.GregorianCalendar(2026, java.util.Calendar.DECEMBER, 29, 17, 0, 0).getTimeInMillis();
        String stuWorkHtml = "<ul>"
                + "<li data=\"https://mooc1-api.chaoxing.com/work/phone/doHomeWork?workId=1\">"
                + "<p>已完成实验</p><span class=\"status\">已完成</span><span>大学生科技素养</span></li>"
                + "<li data=\"https://mooc1-api.chaoxing.com/work/phone/doHomeWork?workId=2\">"
                + "<p>已批阅作业</p><span class=\"status\">96分</span><span>数据结构</span></li>"
                + "<li data=\"https://mooc1-api.chaoxing.com/work/phone/doHomeWork?workId=3\">"
                + "<p>已过期作业</p><span class=\"status\">已过期</span><span>高等数学</span></li>"
                + "<li data=\"https://mooc1-api.chaoxing.com/work/phone/doHomeWork?workId=4\">"
                + "<p>较晚绝对日期作业</p><span class=\"status\">未交</span><span>操作系统</span><span>截止：2026-12-31 20:00</span></li>"
                + "<li data=\"https://mooc1-api.chaoxing.com/work/phone/doHomeWork?workId=5\">"
                + "<p>紧急倒计时作业</p><span class=\"status\">待做</span><span>大学生科技素养</span><span class=\"time\">剩余2小时30分钟</span></li>"
                + "<li data=\"https://mooc1-api.chaoxing.com/work/phone/doHomeWork?workId=6\">"
                + "<p>无时间退回作业</p><span class=\"status\">重做</span><span>计算机网络</span></li>"
                + "</ul>";
        ChaoxingModels.DdlParseResult stuRes = ChaoxingModels.parseDdlItems(stuWorkHtml, 8, fixedNow);
        check("parseDdlItems stu-work filters finished/scored/expired and keeps pending",
                stuRes.items.size() == 3 && !stuRes.hasMore && stuRes.totalDetected == 3);
        check("parseDdlItems stu-work sorts countdown before later absolute date and undated last",
                stuRes.items.size() == 3
                        && "紧急倒计时作业".equals(stuRes.items.get(0).title)
                        && "待做".equals(stuRes.items.get(0).status)
                        && "大学生科技素养".equals(stuRes.items.get(0).course)
                        && "剩余2小时30分钟".equals(stuRes.items.get(0).deadline)
                        && "较晚绝对日期作业".equals(stuRes.items.get(1).title)
                        && "操作系统".equals(stuRes.items.get(1).course)
                        && "2026-12-31 20:00".equals(stuRes.items.get(1).deadline)
                        && "无时间退回作业".equals(stuRes.items.get(2).title)
                        && "重做".equals(stuRes.items.get(2).status)
                        && stuRes.items.get(2).deadline.isEmpty());

        String allDoneHtml = "<ul>"
                + "<li data=\"https://mooc1-api.chaoxing.com/work/phone/doHomeWork?workId=9\">"
                + "<p class=\"overHidden2\">已交作业</p><span class=\"status\">待批阅</span></li>"
                + "</ul>";
        ChaoxingModels.DdlParseResult allDoneRes = ChaoxingModels.parseDdlItems(allDoneHtml, 8, fixedNow);
        check("parseDdlItems returns 0 when all work li items are submitted",
                allDoneRes.items.isEmpty() && allDoneRes.totalDetected == 0);

        // 本地 HttpServer 验证 fetchDdlFromEndpoints：404 自动降级、gzip、可信重定向、登录失效短路、不可信重定向拦截
        HttpServer ddlServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final java.util.concurrent.atomic.AtomicInteger fallbackHits = new java.util.concurrent.atomic.AtomicInteger(0);
        try {
            final int ddlPort = ddlServer.getAddress().getPort();
            final String ddlBase = "http://127.0.0.1:" + ddlPort;
            ddlServer.createContext("/ddl-404", new HttpHandler() {
                @Override public void handle(HttpExchange ex) throws IOException {
                    byte[] body = "Not Found".getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(404, body.length);
                    try (OutputStream os = ex.getResponseBody()) { os.write(body); }
                }
            });
            ddlServer.createContext("/ddl-ok-gz", new HttpHandler() {
                @Override public void handle(HttpExchange ex) throws IOException {
                    fallbackHits.incrementAndGet();
                    ByteArrayOutputStream gz = new ByteArrayOutputStream();
                    try (GZIPOutputStream gos = new GZIPOutputStream(gz)) {
                        gos.write(stuWorkHtml.getBytes(StandardCharsets.UTF_8));
                    }
                    byte[] body = gz.toByteArray();
                    ex.getResponseHeaders().set("Content-Encoding", "gzip");
                    ex.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
                    ex.sendResponseHeaders(200, body.length);
                    try (OutputStream os = ex.getResponseBody()) { os.write(body); }
                }
            });
            ddlServer.createContext("/ddl-redir-ok", new HttpHandler() {
                @Override public void handle(HttpExchange ex) throws IOException {
                    ex.getResponseHeaders().set("Location", "/ddl-ok-gz");
                    ex.sendResponseHeaders(302, -1);
                    ex.close();
                }
            });
            ddlServer.createContext("/ddl-redir-login", new HttpHandler() {
                @Override public void handle(HttpExchange ex) throws IOException {
                    ex.getResponseHeaders().set("Location", "https://passport2.chaoxing.com/login?fid=0");
                    ex.sendResponseHeaders(302, -1);
                    ex.close();
                }
            });
            ddlServer.createContext("/ddl-redir-evil", new HttpHandler() {
                @Override public void handle(HttpExchange ex) throws IOException {
                    ex.getResponseHeaders().set("Location", "https://evil.example.com/phish");
                    ex.sendResponseHeaders(302, -1);
                    ex.close();
                }
            });
            ddlServer.start();

            ChaoxingModels.DdlParseResult fbRes = ChaoxingModels.fetchDdlFromEndpoints(
                    new String[]{ ddlBase + "/ddl-404", ddlBase + "/ddl-redir-ok" },
                    "UID=1", "UA", null, 8);
            check("fetchDdlFromEndpoints falls back past 404, follows redirect & gunzips",
                    fbRes.error.isEmpty() && fbRes.items.size() == 3);

            int hitsBeforeLogin = fallbackHits.get();
            ChaoxingModels.DdlParseResult loginRes = ChaoxingModels.fetchDdlFromEndpoints(
                    new String[]{ ddlBase + "/ddl-redir-login", ddlBase + "/ddl-ok-gz" },
                    "UID=1", "UA",
                    new ChaoxingModels.TrustUrlCheck() {
                        @Override public boolean isTrusted(String u) {
                            return u.startsWith(ddlBase + "/") || NetGuard.isTrustedWebUrl(u);
                        }
                    }, 8);
            check("fetchDdlFromEndpoints stops immediately on need_login without hitting backup",
                    "need_login".equals(loginRes.error) && fallbackHits.get() == hitsBeforeLogin);

            ChaoxingModels.DdlParseResult evilRes = ChaoxingModels.fetchDdlFromEndpoints(
                    new String[]{ ddlBase + "/ddl-redir-evil" },
                    "UID=1", "UA",
                    new ChaoxingModels.TrustUrlCheck() {
                        @Override public boolean isTrusted(String u) {
                            return u.startsWith(ddlBase + "/") || NetGuard.isTrustedWebUrl(u);
                        }
                    }, 8);
            check("fetchDdlFromEndpoints blocks untrusted redirect",
                    "重定向地址不受信任".equals(evilRes.error));

            ChaoxingModels.DdlParseResult all404 = ChaoxingModels.fetchDdlFromEndpoints(
                    new String[]{ ddlBase + "/ddl-404" }, "UID=1", "UA", null, 8);
            check("fetchDdlFromEndpoints reports HTTP 404 when all endpoints fail",
                    "HTTP 404".equals(all404.error));
        } finally {
            ddlServer.stop(0);
        }

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
