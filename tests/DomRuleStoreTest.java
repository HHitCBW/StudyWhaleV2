package com.whale.studyhelper;

/** DomRuleStore 单元测试（纯 JVM）。 */
public final class DomRuleStoreTest {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
    }

    public static void main(String[] args) {
        // 1. 合法顶层规则解析并过滤未知键
        String raw = "{\"jobIconSelector\":\".ans-job-icon\",\"videoSelector\":\"video.vjs-tech\",\"unknownKey\":\".ignored\"}";
        DomRuleStore.ParseResult r = DomRuleStore.parseAndValidate(raw);
        check(r.ok, "valid rules should pass");
        check(r.ruleCount == 2, "unknown key should be ignored, got " + r.ruleCount);
        check(DomRuleStore.countRules(r.normalizedJson) == 2, "countRules should be 2");

        // 2. 包裹在 rules 节点下也支持
        String wrapped = "{\"rules\":{\"captchaSelector\":\"#captcha, .yidun_popup\"}}";
        DomRuleStore.ParseResult r2 = DomRuleStore.parseAndValidate(wrapped);
        check(r2.ok && r2.ruleCount == 1, "wrapped rules should pass");

        // 3. 拦截脚本/危险字符
        check(!DomRuleStore.isSafeSelector("<script>alert(1)</script>"), "script tag rejected");
        check(!DomRuleStore.isSafeSelector(".a;javascript:alert(1)"), "javascript protocol rejected");
        check(!DomRuleStore.isSafeSelector("div{background:url(x)}"), "braces/url rejected");
        DomRuleStore.ParseResult bad = DomRuleStore.parseAndValidate("{\"videoSelector\":\"javascript:void(0)\"}");
        check(!bad.ok && bad.error.startsWith("unsafe_selector:"), "unsafe selector should fail");

        // 4. 空或无有效键失败
        check(!DomRuleStore.parseAndValidate("{}").ok, "empty object should fail");
        check(!DomRuleStore.parseAndValidate("{\"foo\":\"bar\"}").ok, "no allowed keys should fail");

        // 5. 超 64KB 拒绝
        StringBuilder big = new StringBuilder("{\"videoSelector\":\"");
        for (int i = 0; i < DomRuleStore.MAX_JSON_BYTES + 100; i++) big.append('a');
        big.append("\"}");
        DomRuleStore.ParseResult tooBig = DomRuleStore.parseAndValidate(big.toString());
        check(!tooBig.ok && "file_too_large".equals(tooBig.error), "oversize json should fail");

        System.out.println("DomRuleStoreTest PASSED");
    }
}
