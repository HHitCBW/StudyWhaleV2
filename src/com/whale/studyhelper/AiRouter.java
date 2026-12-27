package com.whale.studyhelper;

import java.util.Locale;
import java.util.Map;

/**
 * 双 AI 备份路由与请求体改写工具（纯 Java，不依赖 Android 运行时与 org.json）。
 */
final class AiRouter {
    private static final String COMPLETIONS_SUFFIX = "/chat/completions";

    private AiRouter() {}

    /**
     * 判断主 AI 请求失败后是否应回退至备用 AI 源。
     * 未就绪时永不回退；IO 异常、非正状态码、鉴权/限流/服务端错误均触发回退；
     * 2xx 与 400（请求格式错误）不回退。
     */
    static boolean shouldFallback(int httpCode, boolean ioError, boolean backupReady) {
        if (!backupReady) return false;
        if (ioError || httpCode <= 0) return true;
        if (httpCode >= 200 && httpCode < 300) return false;
        if (httpCode == 400) return false;
        if (httpCode == 401 || httpCode == 402 || httpCode == 403 || httpCode == 429) return true;
        return httpCode >= 500 && httpCode <= 599;
    }

    /** 大小写无关判断目标 URL 或模型名是否指向 DeepSeek。 */
    static boolean isDeepSeekTarget(String url, String model) {
        if (url != null && url.toLowerCase(Locale.ROOT).contains("deepseek")) {
            return true;
        }
        return model != null && model.toLowerCase(Locale.ROOT).contains("deepseek");
    }

    /** 规范化补全请求地址：去除末尾斜杠并按需拼接 /chat/completions；空输入返回空串。 */
    static String buildCompletionsUrl(String base) {
        if (base == null) return "";
        String b = base.trim();
        if (b.isEmpty()) return "";
        int end = b.length();
        while (end > 0 && b.charAt(end - 1) == '/') {
            end--;
        }
        if (end == 0) return "";
        b = b.substring(0, end);
        if (b.endsWith(COMPLETIONS_SUFFIX)) {
            return b;
        }
        return b + COMPLETIONS_SUFFIX;
    }

    /**
     * 改写发往备用 AI 的 JSON 请求体：
     * 1) 若 targetModel 非空则替换顶层 "model"，保留 messages/temperature 等其他字段；
     * 2) 若目标不是 DeepSeek，移除顶层 "thinking" 字段，避免严格兼容 OpenAI 的服务返回 400；
     * 3) 若 bodyJson 为空或非法 JSON，安全返回原串而不抛异常。
     */
    static String rewriteRequestBody(String bodyJson, String targetUrl, String targetModel) {
        if (bodyJson == null || bodyJson.trim().isEmpty()) {
            return bodyJson;
        }
        try {
            Map<String, Object> obj = MiniJson.parseObject(bodyJson);
            String model = targetModel == null ? "" : targetModel.trim();
            if (!model.isEmpty()) {
                obj.put("model", model);
            }
            if (!isDeepSeekTarget(targetUrl, model)) {
                obj.remove("thinking");
            }
            return MiniJson.stringify(obj);
        } catch (Throwable t) {
            return bodyJson;
        }
    }
}
