package com.whale.studyhelper;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

public class CardsEncTest {
    static int passed = 0, failed = 0;

    static void check(String name, boolean cond, String detail) {
        if (cond) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name + " -> " + detail); }
    }

    static void eq(String name, String got, String want) {
        check(name, want.equals(got), "want=[" + want + "] got=[" + got + "]");
    }

    public static void main(String[] args) throws Exception {
        // ---- extractEnc ----
        eq("single quote", CardsEnc.extractEnc("var _from = 'abc_123_9f8e7d6c';"), "9f8e7d6c");
        eq("double quote", CardsEnc.extractEnc("var _from=\"x_DEADBEEF\";"), "DEADBEEF");
        eq("extra spaces/newline", CardsEnc.extractEnc("var   _from =\n 'foo_bar_enc123' ;"), "enc123");
        eq("no underscore", CardsEnc.extractEnc("var _from = 'plainvalue';"), "plainvalue");
        eq("other scripts before", CardsEnc.extractEnc("<html><script>var a=1;var _from = 'zz_T0KEN';var b=2;</script></html>"), "T0KEN");
        eq("no _from", CardsEnc.extractEnc("<html><title>温馨提示</title></html>"), "");
        eq("empty html", CardsEnc.extractEnc(""), "");
        eq("null html", CardsEnc.extractEnc(null), "");
        eq("_from empty", CardsEnc.extractEnc("var _from = '';"), "");
        eq("_from trailing underscore", CardsEnc.extractEnc("var _from = 'abc_';"), "");
        eq("let form", CardsEnc.extractEnc("let _from = 'a_b_c';"), "c");

        // ---- hasEnc ----
        check("hasEnc plain", CardsEnc.hasEnc("https://x/y?chapterId=1&enc=abc&mooc2=1"), "");
        check("hasEnc first param", CardsEnc.hasEnc("https://x/y?enc=abc"), "");
        check("hasEnc empty value", !CardsEnc.hasEnc("https://x/y?chapterId=1&enc=&mooc2=1"), "");
        check("hasEnc absent", !CardsEnc.hasEnc("https://x/y?chapterId=1"), "");
        check("hasEnc encx not enc", !CardsEnc.hasEnc("https://x/y?encx=1"), "");
        check("hasEnc null", !CardsEnc.hasEnc(null), "");

        // ---- setEnc ----
        eq("setEnc append", CardsEnc.setEnc("https://x/y?chapterId=1", "abc123"), "https://x/y?chapterId=1&enc=abc123");
        eq("setEnc add ?", CardsEnc.setEnc("https://x/y", "abc123"), "https://x/y?enc=abc123");
        eq("setEnc replace", CardsEnc.setEnc("https://x/y?chapterId=1&enc=old&mooc2=1", "new"), "https://x/y?chapterId=1&enc=new&mooc2=1");
        eq("setEnc replace first", CardsEnc.setEnc("https://x/y?enc=old&x=1", "new"), "https://x/y?enc=new&x=1");
        eq("setEnc fill empty", CardsEnc.setEnc("https://x/y?enc=&x=1", "new"), "https://x/y?enc=new&x=1");
        eq("setEnc encode", CardsEnc.setEnc("https://x/y?a=1", "a b+c"), "https://x/y?a=1&enc=a+b%2Bc");

        // ---- buildCardsUrl ----
        String u = CardsEnc.buildCardsUrl("100", "200", "300", "cpi&x");
        check("cards url endpoint", u.startsWith("https://mooc1.chaoxing.com/mooc-ans/knowledge/cards?"), u);
        check("cards url params", u.contains("clazzid=200") && u.contains("&courseid=100") && u.contains("&knowledgeid=300")
                && u.contains("&num=0&ut=s") && u.contains("&cpi=cpi%26x") && u.endsWith("&mooc2=1&isMicroCourse=false&editorPreview=0"), u);

        // ---- fetchUrl: plain + cookie header check ----
        final String[] seenCookie = new String[1];
        final String[] seenUa = new String[1];
        final String sample = "<!DOCTYPE html><html><head><title>章节</title></head><body><script>var _from = 'xx_abc_DEMOENC999';</script></body></html>";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/plain", new HttpHandler() {
            public void handle(HttpExchange ex) {
                seenCookie[0] = ex.getRequestHeaders().getFirst("Cookie");
                seenUa[0] = ex.getRequestHeaders().getFirst("User-Agent");
                try {
                    byte[] b = sample.getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(200, b.length);
                    OutputStream os = ex.getResponseBody(); os.write(b); os.close();
                } catch (Exception e) { }
            }
        });
        server.createContext("/gzip", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    GZIPOutputStream gz = new GZIPOutputStream(bos); gz.write(sample.getBytes(StandardCharsets.UTF_8)); gz.close();
                    byte[] b = bos.toByteArray();
                    ex.getResponseHeaders().add("Content-Encoding", "gzip");
                    ex.sendResponseHeaders(200, b.length);
                    OutputStream os = ex.getResponseBody(); os.write(b); os.close();
                } catch (Exception e) { }
            }
        });
        server.createContext("/redirect", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try { ex.getResponseHeaders().add("Location", "/plain"); ex.sendResponseHeaders(302, -1); ex.close(); } catch (Exception e) { }
            }
        });
        server.createContext("/login", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try {
                    byte[] b = "<html><head><title>用户登录</title></head><body>请先登录</body></html>".getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(200, b.length);
                    OutputStream os = ex.getResponseBody(); os.write(b); os.close();
                } catch (Exception e) { }
            }
        });
        server.createContext("/403", new HttpHandler() {
            public void handle(HttpExchange ex) {
                try { byte[] b = "forbidden".getBytes(StandardCharsets.UTF_8); ex.sendResponseHeaders(403, b.length); OutputStream os = ex.getResponseBody(); os.write(b); os.close(); } catch (Exception e) { }
            }
        });
        server.start();
        try {
            int port = server.getAddress().getPort();
            String base = "http://127.0.0.1:" + port;
            CardsEnc.FetchResult r1 = CardsEnc.fetchUrl(base + "/plain", "_uid=123; UID=abc", "TestUA/1.0");
            check("fetch plain ok", r1.ok && r1.status == 200, "status=" + r1.status + " err=" + r1.error);
            eq("fetch plain cookie forwarded", seenCookie[0], "_uid=123; UID=abc");
            eq("fetch plain ua forwarded", seenUa[0], "TestUA/1.0");
            eq("fetch plain extractEnc", CardsEnc.extractEnc(r1.body), "DEMOENC999");

            CardsEnc.FetchResult r2 = CardsEnc.fetchUrl(base + "/gzip", "", "UA");
            check("fetch gzip ok", r2.ok, "err=" + r2.error);
            eq("fetch gzip extractEnc", CardsEnc.extractEnc(r2.body), "DEMOENC999");

            CardsEnc.FetchResult r3 = CardsEnc.fetchUrl(base + "/redirect", "", "UA");
            check("fetch redirect ok", r3.ok && r3.finalUrl.endsWith("/plain"), "final=" + r3.finalUrl + " err=" + r3.error);
            eq("fetch redirect extractEnc", CardsEnc.extractEnc(r3.body), "DEMOENC999");

            CardsEnc.FetchResult r4 = CardsEnc.fetchUrl(base + "/login", "", "UA");
            check("login page -> no enc", r4.ok && CardsEnc.extractEnc(r4.body).isEmpty(), "body=" + r4.body);
            String d4 = r4.describeFailure();
            check("login page diagnostic", d4.contains("登录态无效"), d4);

            CardsEnc.FetchResult r5 = CardsEnc.fetchUrl(base + "/403", "", "UA");
            check("403 not ok", !r5.ok && r5.status == 403 && r5.error.contains("403"), "status=" + r5.status + " err=" + r5.error);

            CardsEnc.FetchResult r6 = CardsEnc.fetchUrl("http://127.0.0.1:1/none", "", "UA");
            check("connect failure captured", !r6.ok && !r6.error.isEmpty(), r6.error);

            CardsEnc.FetchResult r7 = CardsEnc.fetchUrl(base + "/plain", null, null);
            check("null cookie/ua tolerated", r7.ok, "err=" + r7.error);
        } finally {
            server.stop(0);
        }

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
