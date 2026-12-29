package com.whale.studyhelper;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 外置 DOM 选择器规则热覆写校验器（纯 Java，零依赖，可 JVM 单测）。
 *
 * <p>安全边界：
 * <ul>
 *   <li>仅允许导入 ≤ 64 KB 的纯 JSON 对象；</li>
 *   <li>仅允许白名单内的选择器键名，拒绝未知键；</li>
 *   <li>每个选择器值必须为长度 1..256 的纯 CSS 选择器字符串，严格拦截脚本/协议/事件处理器特征。</li>
 * </ul>
 */
final class DomRuleStore {
    static final int MAX_JSON_BYTES = 64 * 1024;
    static final int MAX_SELECTOR_LEN = 256;

    static final Set<String> ALLOWED_KEYS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "jobIconSelector",
            "videoSelector",
            "audioSelector",
            "workIframeSelector",
            "questionItemSelector",
            "submitBtnSelector",
            "confirmBtnSelector",
            "captchaSelector",
            "nextSectionSelector",
            "docContainerSelector"
    )));

    static final class ParseResult {
        boolean ok;
        String error = "";
        int ruleCount;
        String normalizedJson = "";
    }

    private DomRuleStore() {}

    /** 校验并规范化外部导入的 DOM 规则 JSON（支持顶层直接键值或包裹在 {"rules": {...}} 中）。 */
    static ParseResult parseAndValidate(String rawJson) {
        ParseResult res = new ParseResult();
        if (rawJson == null || rawJson.trim().isEmpty()) {
            res.error = "empty_json";
            return res;
        }
        if (rawJson.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_JSON_BYTES) {
            res.error = "file_too_large";
            return res;
        }
        Map<String, Object> root;
        try {
            root = MiniJson.parseObject(rawJson);
        } catch (Throwable t) {
            res.error = "invalid_json";
            return res;
        }
        Map<String, Object> source = root;
        Object wrapped = root.get("rules");
        if (wrapped instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = (Map<String, Object>) wrapped;
            source = m;
        }

        Map<String, Object> clean = new LinkedHashMap<String, Object>();
        for (Map.Entry<String, Object> entry : source.entrySet()) {
            String key = entry.getKey();
            if (key == null || !ALLOWED_KEYS.contains(key)) {
                continue;
            }
            Object valObj = entry.getValue();
            if (!(valObj instanceof String)) {
                res.error = "invalid_selector_type:" + key;
                return res;
            }
            String sel = ((String) valObj).trim();
            if (!isSafeSelector(sel)) {
                res.error = "unsafe_selector:" + key;
                return res;
            }
            clean.put(key, sel);
        }

        if (clean.isEmpty()) {
            res.error = "no_valid_rules";
            return res;
        }
        res.ok = true;
        res.ruleCount = clean.size();
        res.normalizedJson = MiniJson.stringify(clean);
        return res;
    }

    /** 校验单个 CSS 选择器字符串安全性：拒绝空串、超长、控制字符及脚本注入关键字。 */
    static boolean isSafeSelector(String sel) {
        if (sel == null) return false;
        String s = sel.trim();
        if (s.isEmpty() || s.length() > MAX_SELECTOR_LEN) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F || c == '<' || c == ';' || c == '{' || c == '}' || c == '`') {
                return false;
            }
        }
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.contains("javascript:") || lower.contains("expression(") || lower.contains("url(")
                || lower.contains("eval(") || lower.contains("function(") || lower.contains("script")) {
            return false;
        }
        return true;
    }

    static int countRules(String storedJson) {
        if (storedJson == null || storedJson.trim().isEmpty()) return 0;
        try {
            Map<String, Object> obj = MiniJson.parseObject(storedJson);
            int n = 0;
            for (String k : obj.keySet()) {
                if (ALLOWED_KEYS.contains(k)) n++;
            }
            return n;
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
