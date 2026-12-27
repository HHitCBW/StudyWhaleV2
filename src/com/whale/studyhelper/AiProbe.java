package com.whale.studyhelper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * AI 接口一键连通性探测与错误分类工具（纯 Java，不依赖 Android 运行时与 org.json）。
 */
final class AiProbe {
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 12000;
    private static final int MAX_SNIPPET_BYTES = 16 * 1024;
    private static final Pattern BEARER_PATTERN = Pattern.compile("(?i)Bearer\\s+[A-Za-z0-9._~+/=-]+");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("\\b(?:sk|key)-[A-Za-z0-9_-]{6,}");

    private AiProbe() {}

    /** 探测结果数据结构，支持序列化为前端消费的 JSON。 */
    static final class Result {
        final boolean ok;
        final long latencyMs;
        final int httpCode;
        final String category;
        final String message;

        Result(boolean ok, long latencyMs, int httpCode, String category, String message) {
            this.ok = ok;
            this.latencyMs = Math.max(0L, latencyMs);
            this.httpCode = httpCode;
            this.category = category == null ? "" : category;
            this.message = message == null ? "" : message;
        }

        String toJson(String slot) {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("slot", slot == null ? "" : slot);
            m.put("ok", Boolean.valueOf(ok));
            m.put("latencyMs", Long.valueOf(latencyMs));
            m.put("httpCode", Integer.valueOf(httpCode));
            m.put("category", category);
            m.put("message", message);
            return MiniJson.stringify(m);
        }
    }

    /** 剥离可能回显的 API Key 与常见令牌片段，防止密钥泄露到提示或日志中。 */
    static String redactSecret(String text, String apiKey) {
        if (text == null || text.isEmpty()) return "";
        String out = text;
        if (apiKey != null) {
            String trimmed = apiKey.trim();
            if (!trimmed.isEmpty()) {
                out = out.replace(trimmed, "***");
            }
            if (!apiKey.isEmpty() && !apiKey.equals(trimmed)) {
                out = out.replace(apiKey, "***");
            }
        }
        out = BEARER_PATTERN.matcher(out).replaceAll("Bearer ***");
        out = TOKEN_PATTERN.matcher(out).replaceAll("***");
        return out;
    }

    /** 构建最小化连通性探测请求体；DeepSeek 目标自动关闭思考模式以避免慢推理超时。 */
    static String buildProbePayload(String url, String model) {
        Map<String, Object> msg = new LinkedHashMap<String, Object>();
        msg.put("role", "user");
        msg.put("content", "hi");

        List<Object> messages = new ArrayList<Object>(1);
        messages.add(msg);

        Map<String, Object> root = new LinkedHashMap<String, Object>();
        root.put("model", model == null ? "" : model.trim());
        root.put("messages", messages);
        root.put("max_tokens", Integer.valueOf(1));

        if (AiRouter.isDeepSeekTarget(url, model)) {
            Map<String, Object> thinking = new LinkedHashMap<String, Object>();
            thinking.put("type", "disabled");
            root.put("thinking", thinking);
        }
        return MiniJson.stringify(root);
    }

    private static boolean isCompatibleCompletionJson(String bodySnippet) {
        if (bodySnippet == null) return false;
        String trimmed = bodySnippet.trim();
        if (trimmed.isEmpty() || trimmed.startsWith("<")) return false;
        try {
            Map<String, Object> obj = MiniJson.parseObject(trimmed);
            return obj.containsKey("choices")
                    || obj.containsKey("id")
                    || obj.containsKey("object")
                    || obj.containsKey("model");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 根据 HTTP 状态码、响应片段与异常类型进行脱敏归类。 */
    static Result classify(int httpCode, String bodySnippet, Throwable err, long latencyMs) {
        long safeLatency = Math.max(0L, latencyMs);
        if (err != null) {
            if (err instanceof SocketTimeoutException) {
                return new Result(false, safeLatency, httpCode, "timeout", "连接或响应超时");
            }
            if (err instanceof IllegalArgumentException) {
                return new Result(false, safeLatency, httpCode, "bad_endpoint", "接口地址无效或未通过安全校验");
            }
            return new Result(false, safeLatency, httpCode, "tls_or_network",
                    "网络或 TLS 连接失败（" + err.getClass().getSimpleName() + "）");
        }

        if (httpCode >= 200 && httpCode < 300) {
            if (isCompatibleCompletionJson(bodySnippet)) {
                return new Result(true, safeLatency, httpCode, "ok", "连接成功（" + safeLatency + " ms）");
            }
            return new Result(false, safeLatency, httpCode, "bad_endpoint",
                    "接口返回非兼容响应（HTTP " + httpCode + "）");
        }

        if (httpCode == 401 || httpCode == 403) {
            return new Result(false, safeLatency, httpCode, "auth_error",
                    "鉴权失败（HTTP " + httpCode + "）：请检查 API Key");
        }
        if (httpCode == 402 || httpCode == 429) {
            return new Result(false, safeLatency, httpCode, "quota_or_rate",
                    "余额不足或触发限流（HTTP " + httpCode + "）");
        }
        if (httpCode == 404) {
            return new Result(false, safeLatency, httpCode, "model_not_found",
                    "接口路径或模型不存在（HTTP 404）");
        }
        if (httpCode >= 500 && httpCode <= 599) {
            return new Result(false, safeLatency, httpCode, "server_error",
                    "AI 服务端异常（HTTP " + httpCode + "）");
        }
        return new Result(false, safeLatency, httpCode, "bad_endpoint",
                "接口响应异常（HTTP " + httpCode + "）");
    }

    /** 发起一次最小化 AI 连通性探测，强制走 NetGuard 出口校验且禁用自动重定向。 */
    static Result probe(String baseUrl, String model, String apiKey, String userAgent) {
        String safeBase = baseUrl == null ? "" : baseUrl.trim();
        String safeModel = model == null ? "" : model.trim();
        String safeKey = apiKey == null ? "" : apiKey.trim();

        if (safeBase.isEmpty()) {
            return new Result(false, 0L, 0, "bad_endpoint", "请先填写接口地址");
        }
        if (safeModel.isEmpty()) {
            return new Result(false, 0L, 0, "bad_endpoint", "请先填写模型名称");
        }
        if (safeKey.isEmpty()) {
            return new Result(false, 0L, 0, "auth_error", "请先填写 API Key");
        }

        String url = AiRouter.buildCompletionsUrl(safeBase);
        if (!NetGuard.isAllowedBridgeUrl(url)) {
            return classify(0, null, new IllegalArgumentException("blocked endpoint"), 0L);
        }

        String payload = buildProbePayload(url, safeModel);
        String ua = (userAgent == null || userAgent.trim().isEmpty()) ? "StudyWhaleV2" : userAgent.trim();

        HttpURLConnection conn = null;
        long startNs = System.nanoTime();
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("POST");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Authorization", "Bearer " + safeKey);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", ua);

            byte[] reqBytes = payload.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(reqBytes.length);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(reqBytes);
                os.flush();
            } finally {
                try { os.close(); } catch (IOException ignored) {}
            }

            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String snippet = readSnippet(stream, MAX_SNIPPET_BYTES);
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
            String cleanSnippet = redactSecret(snippet, safeKey);
            Result res = classify(code, cleanSnippet, null, elapsedMs);
            return new Result(res.ok, res.latencyMs, res.httpCode, res.category, redactSecret(res.message, safeKey));
        } catch (Throwable err) {
            long elapsedMs = Math.max(0L, (System.nanoTime() - startNs) / 1_000_000L);
            Result res = classify(0, null, err, elapsedMs);
            return new Result(res.ok, res.latencyMs, res.httpCode, res.category, redactSecret(res.message, safeKey));
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String readSnippet(InputStream in, int maxBytes) throws IOException {
        if (in == null) return "";
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int remaining = maxBytes;
            while (remaining > 0) {
                int n = in.read(buf, 0, Math.min(buf.length, remaining));
                if (n < 0) break;
                out.write(buf, 0, n);
                remaining -= n;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try { in.close(); } catch (IOException ignored) {}
        }
    }
}
