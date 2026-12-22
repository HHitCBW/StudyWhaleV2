package com.whale.studyhelper;

/** 安全策略单测：令牌、学习通域名白名单、gmXhr 出口策略。纯 JVM，无 Android 依赖。 */
public class NetGuardTest {
    static int passed = 0, failed = 0;

    static void check(String name, boolean cond) {
        if (cond) passed++;
        else { failed++; System.out.println("FAIL " + name); }
    }

    public static void main(String[] args) {
        String t1 = NetGuard.newToken();
        String t2 = NetGuard.newToken();
        check("token length 48", t1.length() == 48);
        check("token hex", t1.matches("[0-9a-f]{48}"));
        check("token unique", !t1.equals(t2));
        check("token ok", NetGuard.tokenOk(t1, t1));
        check("token wrong", !NetGuard.tokenOk(t1, t2));
        check("token null", !NetGuard.tokenOk(t1, null));
        check("token empty expected", !NetGuard.tokenOk("", t1));
        check("token length diff", !NetGuard.tokenOk(t1, t1.substring(1)));
        check("token null expected", !NetGuard.tokenOk(null, t1));

        check("chaoxing host", NetGuard.isChaoxingHost("mooc1.chaoxing.com"));
        check("chaoxing cn", NetGuard.isChaoxingHost("a.chaoxing.cn"));
        check("upper case host", NetGuard.isChaoxingHost("MOOC1.CHAOXING.COM"));
        check("fake suffix", !NetGuard.isChaoxingHost("evilchaoxing.com"));
        check("subdomain evil", !NetGuard.isChaoxingHost("chaoxing.com.evil.com"));
        check("null host", !NetGuard.isChaoxingHost(null));

        check("https trusted", NetGuard.isTrustedWebUrl("https://mooc1.chaoxing.com/mycourse/studentstudy?x=1"));
        check("http blocked", !NetGuard.isTrustedWebUrl("http://mooc1.chaoxing.com/"));
        check("userinfo blocked", !NetGuard.isTrustedWebUrl("https://mooc1.chaoxing.com@evil.com/"));
        check("javascript blocked", !NetGuard.isTrustedWebUrl("javascript:alert(1)"));
        check("file blocked", !NetGuard.isTrustedWebUrl("file:///etc/hosts"));
        check("external site blocked", !NetGuard.isTrustedWebUrl("https://evil.com/"));
        check("null url", !NetGuard.isTrustedWebUrl(null));

        check("gm http blocked", !NetGuard.isAllowedBridgeUrl("http://api.deepseek.com/v1"));
        check("gm file blocked", !NetGuard.isAllowedBridgeUrl("file:///etc/hosts"));
        check("gm loopback ip blocked", !NetGuard.isAllowedBridgeUrl("https://127.0.0.1/"));
        check("gm localhost blocked", !NetGuard.isAllowedBridgeUrl("https://localhost/"));
        check("gm local name blocked", !NetGuard.isAllowedBridgeUrl("https://printer.local/"));
        check("gm userinfo blocked", !NetGuard.isAllowedBridgeUrl("https://user@evil.com/"));

        check("ai same origin true", NetGuard.isSameAiOrigin(
                "https://api.deepseek.com/v1/chat/completions", "https://api.deepseek.com/v1"));
        check("ai models under base", NetGuard.isSameAiOrigin(
                "https://api.deepseek.com/v1/models", "https://api.deepseek.com/v1"));
        check("ai other host false", !NetGuard.isSameAiOrigin(
                "https://evil.com/v1/chat/completions", "https://api.deepseek.com/v1"));
        check("ai http false", !NetGuard.isSameAiOrigin(
                "http://api.deepseek.com/v1/models", "https://api.deepseek.com/v1"));
        check("ai other path false", !NetGuard.isSameAiOrigin(
                "https://api.deepseek.com/v2/models", "https://api.deepseek.com/v1"));
        check("ai other port false", !NetGuard.isSameAiOrigin(
                "https://api.deepseek.com:8443/v1/models", "https://api.deepseek.com/v1"));

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
