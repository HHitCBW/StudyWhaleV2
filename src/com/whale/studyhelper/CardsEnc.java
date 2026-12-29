package com.whale.studyhelper;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * 学习通 2026 版 studentstudy 的 enc 凭据。
 *
 * 新版章节页缺少 enc 时只返回「温馨提示：enc 校验失败」的提示页（没有 iframe / 任务点）。
 * enc 不在章节列表里，而是 knowledge/cards 页面内联脚本里的
 * {@code var _from = 'xxxx_<enc>';} 的最后一段。
 * 这里只做纯 Java 的 URL 拼装、HTML 解析和 HTTP GET，方便脱离 Android 单测。
 */
final class CardsEnc {
    static final String CARDS_ENDPOINT = "https://mooc1.chaoxing.com/mooc-ans/knowledge/cards";

    private static final Pattern FROM_RE = Pattern.compile(
            "(?:var|let|const)?\\s*_from\\s*=\\s*(['\"])([^'\"\\r\\n]+)\\1");
    private static final Pattern ENC_PARAM_RE = Pattern.compile("[?&]enc=([^&#]*)");
    private static final Pattern TITLE_RE = Pattern.compile("<title[^>]*>([\\s\\S]*?)</title>",
            Pattern.CASE_INSENSITIVE);
    private static final int MAX_BODY_BYTES = 2 * 1024 * 1024;

    private CardsEnc() {
    }

    static final class FetchResult {
        final boolean ok;
        final int status;
        final String finalUrl;
        final String body;
        final String error;

        FetchResult(boolean ok, int status, String finalUrl, String body, String error) {
            this.ok = ok;
            this.status = status;
            this.finalUrl = finalUrl == null ? "" : finalUrl;
            this.body = body == null ? "" : body;
            this.error = error == null ? "" : error;
        }

        /** 失败时给日志用的一句话诊断（不含 Cookie 等敏感信息）。 */
        String describeFailure() {
            if (!error.isEmpty()) return error;
            if (status < 200 || status >= 400) return "HTTP " + status;
            if (body.isEmpty()) return "响应为空";
            if (looksLikeLogin(finalUrl, body)) return "登录态无效或已过期（被带到登录页）";
            if (!body.contains("_from")) {
                return "响应里没有 _from（长度 " + body.length() + "，标题：" + titleOf(body) + "）";
            }
            return "_from 格式异常（长度 " + body.length() + "，标题：" + titleOf(body) + "）";
        }
    }

    static String buildCardsUrl(String courseId, String clazzId, String knowledgeId, String cpi) {
        StringBuilder sb = new StringBuilder(CARDS_ENDPOINT).append('?');
        sb.append("clazzid=").append(enc(clazzId));
        sb.append("&courseid=").append(enc(courseId));
        sb.append("&knowledgeid=").append(enc(knowledgeId));
        sb.append("&num=0&ut=s");
        sb.append("&cpi=").append(enc(cpi));
        sb.append("&mooc2=1&isMicroCourse=false&editorPreview=0");
        return sb.toString();
    }

    /**
     * 从 knowledge/cards 的 HTML 里取 enc。
     * 例：{@code var _from = 'abc123_9f8e7d6c';} → {@code 9f8e7d6c}。
     */
    static String extractEnc(String html) {
        if (html == null || html.isEmpty()) return "";
        Matcher m = FROM_RE.matcher(html);
        if (!m.find()) return "";
        String from = m.group(2) == null ? "" : m.group(2).trim();
        if (from.isEmpty()) return "";
        int idx = from.lastIndexOf('_');
        String enc = idx >= 0 ? from.substring(idx + 1) : from;
        return enc.trim();
    }

    /** URL 里是否已经带了非空的 enc 参数。 */
    static boolean hasEnc(String url) {
        if (url == null || url.isEmpty()) return false;
        Matcher m = ENC_PARAM_RE.matcher(url);
        return m.find() && m.group(1) != null && !m.group(1).isEmpty();
    }

    /** 设置/覆盖 URL 里的 enc 参数（没有就追加）；传入原始值，这里负责 URL 编码。 */
    static String setEnc(String url, String enc) {
        if (url == null) url = "";
        String e = enc(url == null ? "" : enc.trim());
        Matcher m = ENC_PARAM_RE.matcher(url);
        if (m.find()) {
            return url.substring(0, m.start(1)) + e + url.substring(m.end(1));
        }
        return url + (url.contains("?") ? "&" : "?") + "enc=" + e;
    }

    /**
     * 用 WebView 的登录 Cookie 原生 GET knowledge/cards。
     *
     * @param cookie    CookieManager.getCookie(...) 拿到的整行 Cookie，可为空
     * @param userAgent 与网页端一致的桌面 UA
     */
    static FetchResult fetch(String courseId, String clazzId, String knowledgeId, String cpi,
                             String cookie, String userAgent) {
        return fetchUrl(buildCardsUrl(courseId, clazzId, knowledgeId, cpi), cookie, userAgent, null);
    }

    static FetchResult fetch(String courseId, String clazzId, String knowledgeId, String cpi,
                             String cookie, String userAgent, AtomicReference<HttpURLConnection> activeConn) {
        return fetchUrl(buildCardsUrl(courseId, clazzId, knowledgeId, cpi), cookie, userAgent, activeConn);
    }

    static FetchResult fetchUrl(String url, String cookie, String userAgent) {
        return fetchUrl(url, cookie, userAgent, null);
    }

    static FetchResult fetchUrl(String url, String cookie, String userAgent,
                                AtomicReference<HttpURLConnection> activeConn) {
        HttpURLConnection conn = null;
        int code = 0;
        String finalUrl = "";
        try {
            URL u = new URL(url);
            conn = (HttpURLConnection) u.openConnection();
            if (activeConn != null) activeConn.set(conn);
            if (Thread.currentThread().isInterrupted()) {
                return new FetchResult(false, 0, "", "", "cancelled");
            }
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", userAgent == null ? "" : userAgent);
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
            conn.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Referer", "https://mooc1.chaoxing.com/mooc-ans/mycourse/studentstudy");
            if (cookie != null && !cookie.isEmpty()) conn.setRequestProperty("Cookie", cookie);
            code = conn.getResponseCode();
            finalUrl = conn.getURL() == null ? "" : conn.getURL().toString();
            InputStream is = code >= 200 && code < 400 ? conn.getInputStream() : conn.getErrorStream();
            if (is == null) {
                return new FetchResult(false, code, finalUrl, "", "HTTP " + code + "（无响应体）");
            }
            String ce = conn.getContentEncoding();
            if (ce != null && ce.toLowerCase().contains("gzip")) {
                is = new GZIPInputStream(is);
            }
            String body;
            try {
                body = readLimited(is, MAX_BODY_BYTES);
            } finally {
                try { is.close(); } catch (Throwable ignored) {}
            }
            boolean ok = code >= 200 && code < 400;
            return new FetchResult(ok, code, finalUrl, body, ok ? "" : "HTTP " + code);
        } catch (Throwable t) {
            String msg = t.getClass().getSimpleName();
            if (t.getMessage() != null && !t.getMessage().isEmpty()) {
                msg += ": " + t.getMessage();
            }
            return new FetchResult(false, code, finalUrl, "", msg);
        } finally {
            if (activeConn != null && conn != null) activeConn.compareAndSet(conn, null);
            if (conn != null) conn.disconnect();
        }
    }

    static boolean looksLikeLogin(String url, String html) {
        String u = url == null ? "" : url;
        String h = html == null ? "" : html;
        if (u.contains("passport2.chaoxing.com") || u.contains("passport.chaoxing.com")
                || u.contains("sso.chaoxing.com") || u.contains("/login?fid=")) {
            return true;
        }
        return (h.contains("用户登录") || h.contains("请先登录") || h.contains("扫码登录"))
                && !h.contains("mArg") && !h.contains("_from");
    }

    static String titleOf(String html) {
        if (html == null) return "";
        Matcher m = TITLE_RE.matcher(html);
        if (!m.find()) return "";
        String t = m.group(1).replaceAll("\\s+", " ").trim();
        return t.length() > 30 ? t.substring(0, 30) + "…" : t;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Throwable t) {
            return s == null ? "" : s;
        }
    }

    private static String readLimited(InputStream is, int limit) throws Exception {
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
