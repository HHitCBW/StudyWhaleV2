package com.whale.studyhelper;

import java.util.List;
import java.util.Map;

/** AiRouter 纯 JVM 单元测试（不依赖 Android 运行时与 org.json）。 */
public class AiRouterTest {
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
        // 1. shouldFallback 全矩阵
        check("fallback disabled ignores ioError", !AiRouter.shouldFallback(0, true, false));
        check("fallback disabled ignores 500", !AiRouter.shouldFallback(500, false, false));
        check("fallback disabled ignores 429", !AiRouter.shouldFallback(429, false, false));
        check("fallback disabled ignores 401", !AiRouter.shouldFallback(401, false, false));

        check("ioError triggers fallback even on 200", AiRouter.shouldFallback(200, true, true));
        check("ioError triggers fallback on 0", AiRouter.shouldFallback(0, true, true));
        check("httpCode 0 triggers fallback", AiRouter.shouldFallback(0, false, true));
        check("httpCode negative triggers fallback", AiRouter.shouldFallback(-1, false, true));

        check("200 does not fallback", !AiRouter.shouldFallback(200, false, true));
        check("201 does not fallback", !AiRouter.shouldFallback(201, false, true));
        check("299 does not fallback", !AiRouter.shouldFallback(299, false, true));
        check("400 does not fallback", !AiRouter.shouldFallback(400, false, true));
        check("404 does not fallback", !AiRouter.shouldFallback(404, false, true));
        check("302 does not fallback", !AiRouter.shouldFallback(302, false, true));

        check("401 triggers fallback", AiRouter.shouldFallback(401, false, true));
        check("402 triggers fallback", AiRouter.shouldFallback(402, false, true));
        check("403 triggers fallback", AiRouter.shouldFallback(403, false, true));
        check("429 triggers fallback", AiRouter.shouldFallback(429, false, true));
        check("500 triggers fallback", AiRouter.shouldFallback(500, false, true));
        check("502 triggers fallback", AiRouter.shouldFallback(502, false, true));
        check("503 triggers fallback", AiRouter.shouldFallback(503, false, true));
        check("504 triggers fallback", AiRouter.shouldFallback(504, false, true));
        check("599 triggers fallback", AiRouter.shouldFallback(599, false, true));

        // 2. buildCompletionsUrl 变体
        check("buildUrl null", "".equals(AiRouter.buildCompletionsUrl(null)));
        check("buildUrl empty", "".equals(AiRouter.buildCompletionsUrl("")));
        check("buildUrl blank", "".equals(AiRouter.buildCompletionsUrl("   ")));
        check("buildUrl only slashes", "".equals(AiRouter.buildCompletionsUrl("///")));
        check("buildUrl standard",
                "https://api.openai.com/v1/chat/completions".equals(
                        AiRouter.buildCompletionsUrl("https://api.openai.com/v1")));
        check("buildUrl single trailing slash",
                "https://api.openai.com/v1/chat/completions".equals(
                        AiRouter.buildCompletionsUrl("https://api.openai.com/v1/")));
        check("buildUrl multiple trailing slashes",
                "https://api.openai.com/v1/chat/completions".equals(
                        AiRouter.buildCompletionsUrl("https://api.openai.com/v1///")));
        check("buildUrl trimmed",
                "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions".equals(
                        AiRouter.buildCompletionsUrl("  https://dashscope.aliyuncs.com/compatible-mode/v1/  ")));
        check("buildUrl already completions",
                "https://api.openai.com/v1/chat/completions".equals(
                        AiRouter.buildCompletionsUrl("https://api.openai.com/v1/chat/completions")));
        check("buildUrl already completions with trailing slash",
                "https://api.openai.com/v1/chat/completions".equals(
                        AiRouter.buildCompletionsUrl("https://api.openai.com/v1/chat/completions/")));

        // 3. isDeepSeekTarget
        check("deepseek in url", AiRouter.isDeepSeekTarget("https://api.deepseek.com/v1/chat/completions", "gpt-4o"));
        check("deepseek uppercase in url", AiRouter.isDeepSeekTarget("https://API.DEEPSEEK.COM/v1", null));
        check("deepseek in model", AiRouter.isDeepSeekTarget("https://openrouter.ai/api/v1/chat/completions", "deepseek/deepseek-chat"));
        check("deepseek mixed case in model", AiRouter.isDeepSeekTarget(null, "Pro/DeepSeek-V3"));
        check("non-deepseek openai", !AiRouter.isDeepSeekTarget("https://api.openai.com/v1/chat/completions", "gpt-4o-mini"));
        check("non-deepseek qwen", !AiRouter.isDeepSeekTarget("https://dashscope.aliyuncs.com/compatible-mode/v1", "qwen-plus"));
        check("non-deepseek kimi", !AiRouter.isDeepSeekTarget("https://api.moonshot.cn/v1", "moonshot-v1-8k"));
        check("deepseek both null", !AiRouter.isDeepSeekTarget(null, null));
        check("deepseek both empty", !AiRouter.isDeepSeekTarget("", ""));

        // 4. rewriteRequestBody：替换 model、保留 messages/temperature、非 DeepSeek 剥离 thinking
        String dsBody = "{\"model\":\"deepseek-reasoner\",\"messages\":[{\"role\":\"user\",\"content\":\"1+1=?\"}],\"temperature\":0.2,\"max_tokens\":512,\"thinking\":{\"type\":\"enabled\"}}";

        String openaiOut = AiRouter.rewriteRequestBody(
                dsBody, "https://api.openai.com/v1/chat/completions", "gpt-4o-mini");
        Map<String, Object> openaiMap = MiniJson.parseObject(openaiOut);
        check("openai model replaced", "gpt-4o-mini".equals(MiniJson.asString(openaiMap, "model", "")));
        check("openai thinking stripped", !openaiMap.containsKey("thinking"));
        check("openai temperature preserved", Math.abs(MiniJson.asDouble(openaiMap, "temperature", -1) - 0.2) < 1e-9);
        check("openai max_tokens preserved", MiniJson.asLong(openaiMap, "max_tokens", -1) == 512L);
        List<Object> msgs = MiniJson.asList(openaiMap, "messages");
        check("openai messages preserved", msgs.size() == 1
                && "1+1=?".equals(MiniJson.asString((Map<String, Object>) msgs.get(0), "content", "")));

        String qwenOut = AiRouter.rewriteRequestBody(
                dsBody, "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions", "qwen-plus");
        Map<String, Object> qwenMap = MiniJson.parseObject(qwenOut);
        check("qwen model replaced", "qwen-plus".equals(MiniJson.asString(qwenMap, "model", "")));
        check("qwen thinking stripped", !qwenMap.containsKey("thinking"));

        String kimiOut = AiRouter.rewriteRequestBody(
                dsBody, "https://api.moonshot.cn/v1/chat/completions", "kimi-k2-0711-preview");
        Map<String, Object> kimiMap = MiniJson.parseObject(kimiOut);
        check("kimi model replaced", "kimi-k2-0711-preview".equals(MiniJson.asString(kimiMap, "model", "")));
        check("kimi thinking stripped", !kimiMap.containsKey("thinking"));

        // DeepSeek 备用源：保留 thinking
        String dsUrlOut = AiRouter.rewriteRequestBody(
                dsBody, "https://api.deepseek.com/v1/chat/completions", "deepseek-chat");
        Map<String, Object> dsUrlMap = MiniJson.parseObject(dsUrlOut);
        check("deepseek url model replaced", "deepseek-chat".equals(MiniJson.asString(dsUrlMap, "model", "")));
        check("deepseek url thinking preserved", dsUrlMap.containsKey("thinking")
                && dsUrlMap.get("thinking") instanceof Map
                && "enabled".equals(MiniJson.asString((Map<String, Object>) dsUrlMap.get("thinking"), "type", "")));

        String dsModelProxyOut = AiRouter.rewriteRequestBody(
                dsBody, "https://openrouter.ai/api/v1/chat/completions", "deepseek/deepseek-r1");

        // 5. 多模态视觉载荷检测与降级纯文本
        String visionBody = "{\"model\":\"qwen-vl-max\",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"求导\"},{\"type\":\"image_url\",\"image_url\":{\"url\":\"data:image/png;base64,AAAA\"}}]}]}";
        check("hasVisionContent true", AiRouter.hasVisionContent(visionBody));
        check("hasVisionContent false on text", !AiRouter.hasVisionContent(dsBody));
        String downgraded = AiRouter.downgradeVisionToText(visionBody);
        check("downgradeVisionToText strips image_url", !AiRouter.hasVisionContent(downgraded));
        Map<String, Object> downMap = MiniJson.parseObject(downgraded);
        List<Object> downMsgs = MiniJson.asList(downMap, "messages");
        check("downgradeVisionToText keeps text", downMsgs.size() == 1
                && "求导".equals(MiniJson.asString((Map<String, Object>) downMsgs.get(0), "content", "")));
        Map<String, Object> dsModelProxyMap = MiniJson.parseObject(dsModelProxyOut);
        check("deepseek model on proxy preserves thinking", dsModelProxyMap.containsKey("thinking"));
        check("deepseek model on proxy replaced", "deepseek/deepseek-r1".equals(MiniJson.asString(dsModelProxyMap, "model", "")));

        // 无 thinking 字段的请求体在非 DeepSeek 上同样正常改写 model
        String noThinkingBody = "{\"model\":\"deepseek-chat\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"stream\":false}";
        String noThinkingOut = AiRouter.rewriteRequestBody(noThinkingBody, "https://api.openai.com/v1/chat/completions", "gpt-4o");
        Map<String, Object> noThinkingMap = MiniJson.parseObject(noThinkingOut);
        check("no-thinking openai model replaced", "gpt-4o".equals(MiniJson.asString(noThinkingMap, "model", "")));
        check("no-thinking openai stream preserved", !MiniJson.asBool(noThinkingMap, "stream", true));
        check("no-thinking openai absent thinking stays absent", !noThinkingMap.containsKey("thinking"));

        // targetModel 为空时不覆盖 model，但仍按目标 URL 处理 thinking
        String keepModelOut = AiRouter.rewriteRequestBody(
                dsBody, "https://api.openai.com/v1/chat/completions", "   ");
        Map<String, Object> keepModelMap = MiniJson.parseObject(keepModelOut);
        check("blank targetModel keeps original model", "deepseek-reasoner".equals(MiniJson.asString(keepModelMap, "model", "")));
        check("blank targetModel on openai still strips thinking", !keepModelMap.containsKey("thinking"));

        // 5. rewriteRequestBody 异常/非法输入安全回退原串
        check("rewrite null returns null", AiRouter.rewriteRequestBody(null, "https://api.openai.com/v1", "gpt-4o") == null);
        check("rewrite empty returns empty", "".equals(AiRouter.rewriteRequestBody("", "https://api.openai.com/v1", "gpt-4o")));
        check("rewrite blank returns original", "   ".equals(AiRouter.rewriteRequestBody("   ", "https://api.openai.com/v1", "gpt-4o")));
        String badJson = "{not-valid-json";
        check("rewrite malformed json returns original", badJson.equals(AiRouter.rewriteRequestBody(badJson, "https://api.openai.com/v1", "gpt-4o")));
        String arrJson = "[1,2,3]";
        check("rewrite array json returns original", arrJson.equals(AiRouter.rewriteRequestBody(arrJson, "https://api.openai.com/v1", "gpt-4o")));

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
