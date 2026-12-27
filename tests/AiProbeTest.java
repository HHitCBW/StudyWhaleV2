package com.whale.studyhelper;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;
import javax.net.ssl.SSLException;

/** AiProbe 纯 JVM 单元测试（不依赖 Android 运行时与真实外网）。 */
public class AiProbeTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] args) {
        // 1. classify: 异常分支
        AiProbe.Result timeoutRes = AiProbe.classify(
                0, null, new SocketTimeoutException("Read timed out sk-secret-timeout-999"), 8012L);
        check("timeout !ok", !timeoutRes.ok);
        check("timeout category", "timeout".equals(timeoutRes.category));
        check("timeout exact message", "连接或响应超时".equals(timeoutRes.message));
        check("timeout no secret leak", !timeoutRes.message.contains("sk-secret-timeout-999"));

        AiProbe.Result badUrlErr = AiProbe.classify(
                0, null, new IllegalArgumentException("Blocked URL Bearer sk-secret-url-111"), 0L);
        check("illegalArg !ok", !badUrlErr.ok);
        check("illegalArg category", "bad_endpoint".equals(badUrlErr.category));
        check("illegalArg no secret leak", !badUrlErr.message.contains("sk-secret-url-111"));

        AiProbe.Result sslErr = AiProbe.classify(
                0, null, new SSLException("TLS handshake failed with sk-secret-ssl-222"), 120L);
        check("sslErr !ok", !sslErr.ok);
        check("sslErr category", "tls_or_network".equals(sslErr.category));
        check("sslErr no secret leak", !sslErr.message.contains("sk-secret-ssl-222"));

        AiProbe.Result ioErr = AiProbe.classify(
                0, null, new IOException("Connection reset Authorization: Bearer sk-secret-io-333"), 45L);
        check("ioErr !ok", !ioErr.ok);
        check("ioErr category", "tls_or_network".equals(ioErr.category));
        check("ioErr no secret leak", !ioErr.message.contains("sk-secret-io-333"));

        // 2. classify: 2xx 成功与假 200（HTML/非JSON/缺字段）校验
        String okBody = "{\"id\":\"chatcmpl-1\",\"object\":\"chat.completion\",\"model\":\"gpt-4o-mini\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"hi\"}}]}";
        AiProbe.Result okRes = AiProbe.classify(200, okBody, null, 234L);
        check("200 choices ok", okRes.ok);
        check("200 choices httpCode", okRes.httpCode == 200);
        check("200 choices latency", okRes.latencyMs == 234L);
        check("200 choices category", "ok".equals(okRes.category));
        check("200 choices message", "连接成功（234 ms）".equals(okRes.message));

        String compatBody = "{\"id\":\"resp_123\",\"object\":\"chat.completion\",\"model\":\"qwen-plus\"}";
        AiProbe.Result compatRes = AiProbe.classify(201, compatBody, null, 88L);
        check("201 compat ok", compatRes.ok);
        check("201 compat category", "ok".equals(compatRes.category));
        check("201 compat message", "连接成功（88 ms）".equals(compatRes.message));

        AiProbe.Result htmlDoc = AiProbe.classify(200, "<!DOCTYPE html><html><body>Login</body></html>", null, 50L);
        check("200 doctype html rejected", !htmlDoc.ok && "bad_endpoint".equals(htmlDoc.category));

        AiProbe.Result htmlTag = AiProbe.classify(200, "<html><head><title>502</title></head></html>", null, 50L);
        check("200 html tag rejected", !htmlTag.ok && "bad_endpoint".equals(htmlTag.category));

        AiProbe.Result plain200 = AiProbe.classify(200, "OK", null, 20L);
        check("200 plain text rejected", !plain200.ok && "bad_endpoint".equals(plain200.category));

        AiProbe.Result empty200 = AiProbe.classify(200, "   ", null, 20L);
        check("200 blank rejected", !empty200.ok && "bad_endpoint".equals(empty200.category));

        AiProbe.Result null200 = AiProbe.classify(200, null, null, 20L);
        check("200 null rejected", !null200.ok && "bad_endpoint".equals(null200.category));

        AiProbe.Result array200 = AiProbe.classify(200, "[1,2,3]", null, 20L);
        check("200 json array rejected", !array200.ok && "bad_endpoint".equals(array200.category));

        AiProbe.Result error200 = AiProbe.classify(200, "{\"error\":{\"message\":\"bad gateway\"}}", null, 20L);
        check("200 json error object rejected", !error200.ok && "bad_endpoint".equals(error200.category));

        // 3. classify: HTTP 状态码分类
        AiProbe.Result r401 = AiProbe.classify(401, "{\"error\":{\"message\":\"Invalid key sk-leak-401\"}}", null, 100L);
        check("401 auth_error", !r401.ok && "auth_error".equals(r401.category) && !r401.message.contains("sk-leak-401"));

        AiProbe.Result r403 = AiProbe.classify(403, "Forbidden", null, 100L);
        check("403 auth_error", !r403.ok && "auth_error".equals(r403.category));

        AiProbe.Result r402 = AiProbe.classify(402, "Insufficient balance", null, 100L);
        check("402 quota_or_rate", !r402.ok && "quota_or_rate".equals(r402.category));

        AiProbe.Result r429 = AiProbe.classify(429, "Rate limit exceeded", null, 100L);
        check("429 quota_or_rate", !r429.ok && "quota_or_rate".equals(r429.category));

        AiProbe.Result r404 = AiProbe.classify(404, "Model not found", null, 100L);
        check("404 model_not_found", !r404.ok && "model_not_found".equals(r404.category));

        AiProbe.Result r500 = AiProbe.classify(500, "Internal error", null, 100L);
        check("500 server_error", !r500.ok && "server_error".equals(r500.category));

        AiProbe.Result r503 = AiProbe.classify(503, "Service unavailable", null, 100L);
        check("503 server_error", !r503.ok && "server_error".equals(r503.category));

        AiProbe.Result r599 = AiProbe.classify(599, "Upstream error", null, 100L);
        check("599 server_error", !r599.ok && "server_error".equals(r599.category));

        AiProbe.Result r302 = AiProbe.classify(302, "", null, 100L);
        check("302 bad_endpoint", !r302.ok && "bad_endpoint".equals(r302.category));

        AiProbe.Result r400 = AiProbe.classify(400, "{\"error\":\"bad\"}", null, 100L);
        check("400 bad_endpoint", !r400.ok && "bad_endpoint".equals(r400.category));

        // 4. Result.toJson 序列化验证
        String okJson = okRes.toJson("primary");
        Map<String, Object> okMap = MiniJson.parseObject(okJson);
        check("toJson slot", "primary".equals(MiniJson.asString(okMap, "slot", "")));
        check("toJson ok", MiniJson.asBool(okMap, "ok", false));
        check("toJson latencyMs", MiniJson.asLong(okMap, "latencyMs", -1L) == 234L);
        check("toJson httpCode", MiniJson.asLong(okMap, "httpCode", -1L) == 200L);
        check("toJson category", "ok".equals(MiniJson.asString(okMap, "category", "")));
        check("toJson message", "连接成功（234 ms）".equals(MiniJson.asString(okMap, "message", "")));

        // 5. buildProbePayload: DeepSeek 禁用 thinking，非 DeepSeek 不附带 thinking
        String dsPayload = AiProbe.buildProbePayload("https://api.deepseek.com/v1/chat/completions", "deepseek-chat");
        Map<String, Object> dsMap = MiniJson.parseObject(dsPayload);
        check("payload ds model", "deepseek-chat".equals(MiniJson.asString(dsMap, "model", "")));
        check("payload ds max_tokens", MiniJson.asLong(dsMap, "max_tokens", -1L) == 1L);
        List<Object> dsMsgs = MiniJson.asList(dsMap, "messages");
        check("payload ds messages", dsMsgs.size() == 1
                && "user".equals(MiniJson.asString((Map<String, Object>) dsMsgs.get(0), "role", ""))
                && "hi".equals(MiniJson.asString((Map<String, Object>) dsMsgs.get(0), "content", "")));
        check("payload ds thinking disabled", dsMap.get("thinking") instanceof Map
                && "disabled".equals(MiniJson.asString((Map<String, Object>) dsMap.get("thinking"), "type", "")));

        String proxyDsPayload = AiProbe.buildProbePayload("https://openrouter.ai/api/v1/chat/completions", "deepseek/deepseek-r1");
        Map<String, Object> proxyDsMap = MiniJson.parseObject(proxyDsPayload);
        check("payload proxy deepseek model has thinking", proxyDsMap.containsKey("thinking"));

        String openaiPayload = AiProbe.buildProbePayload("https://api.openai.com/v1/chat/completions", "gpt-4o-mini");
        Map<String, Object> openaiMap = MiniJson.parseObject(openaiPayload);
        check("payload openai model", "gpt-4o-mini".equals(MiniJson.asString(openaiMap, "model", "")));
        check("payload openai no thinking", !openaiMap.containsKey("thinking"));

        // 6. 密钥脱敏函数验证
        String customKey = "custom-secret-token-xyz-98765";
        String redacted = AiProbe.redactSecret(
                "Auth error: Bearer sk-abc12345678 and " + customKey, customKey);
        check("redact custom key", !redacted.contains(customKey));
        check("redact sk token", !redacted.contains("sk-abc12345678"));
        check("redact bearer", !redacted.contains("Bearer sk-"));

        // 7. probe 离线参数校验与 SSRF 拦截（不发外网，不泄露 apiKey）
        String secret = "sk-never-leak-this-key-123456";
        AiProbe.Result emptyBase = AiProbe.probe("", "gpt-4o", secret, "StudyWhaleV2");
        check("probe empty base !ok", !emptyBase.ok && "bad_endpoint".equals(emptyBase.category));
        check("probe empty base no key leak", !emptyBase.toJson("primary").contains(secret));

        AiProbe.Result emptyModel = AiProbe.probe("https://api.openai.com/v1", "  ", secret, "StudyWhaleV2");
        check("probe empty model !ok", !emptyModel.ok);
        check("probe empty model no key leak", !emptyModel.toJson("primary").contains(secret));

        AiProbe.Result emptyKey = AiProbe.probe("https://api.openai.com/v1", "gpt-4o", "", "StudyWhaleV2");
        check("probe empty key auth_error", !emptyKey.ok && "auth_error".equals(emptyKey.category));

        AiProbe.Result httpBlocked = AiProbe.probe("http://api.openai.com/v1", "gpt-4o", secret, "StudyWhaleV2");
        check("probe http blocked", !httpBlocked.ok && "bad_endpoint".equals(httpBlocked.category));
        check("probe http no key leak", !httpBlocked.toJson("backup").contains(secret));

        AiProbe.Result loopbackBlocked = AiProbe.probe("https://127.0.0.1/v1", "gpt-4o", secret, "StudyWhaleV2");
        check("probe 127.0.0.1 blocked", !loopbackBlocked.ok && "bad_endpoint".equals(loopbackBlocked.category));
        check("probe 127.0.0.1 no key leak", !loopbackBlocked.toJson("backup").contains(secret));

        AiProbe.Result localhostBlocked = AiProbe.probe("https://localhost/v1", "gpt-4o", secret, "StudyWhaleV2");
        check("probe localhost blocked", !localhostBlocked.ok && "bad_endpoint".equals(localhostBlocked.category));

        AiProbe.Result metadataBlocked = AiProbe.probe("https://169.254.169.254/latest", "gpt-4o", secret, "StudyWhaleV2");
        check("probe metadata blocked", !metadataBlocked.ok && "bad_endpoint".equals(metadataBlocked.category));

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
