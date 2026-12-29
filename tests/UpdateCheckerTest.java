package com.whale.studyhelper;

import java.util.Map;

/** UpdateChecker 纯 JVM 单元测试（不依赖 Android 运行时与真实外网）。 */
public class UpdateCheckerTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean ok) {
        if (ok) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + name);
        }
    }

    public static void main(String[] args) {
        // 1. 常量精确检查
        check("LATEST_API_URL exact",
                "https://api.github.com/repos/HHitCBW/StudyWhaleV2/releases/latest"
                        .equals(UpdateChecker.LATEST_API_URL));
        check("ALLOWED_RELEASE_PREFIX exact",
                "https://github.com/HHitCBW/StudyWhaleV2/"
                        .equals(UpdateChecker.ALLOWED_RELEASE_PREFIX));
        check("FALLBACK_RELEASES_URL exact",
                "https://github.com/HHitCBW/StudyWhaleV2/releases"
                        .equals(UpdateChecker.FALLBACK_RELEASES_URL));

        // 2. compareVersions 边界用例
        check("2.12.10 > 2.12.4", UpdateChecker.compareVersions("2.12.10", "2.12.4") > 0);
        check("2.12.4 < 2.12.10", UpdateChecker.compareVersions("2.12.4", "2.12.10") < 0);
        check("v3.0.0 == 3.0.0", UpdateChecker.compareVersions("v3.0.0", "3.0.0") == 0);
        check("V3.0.0 == v3.0.0", UpdateChecker.compareVersions("V3.0.0", "v3.0.0") == 0);
        check("v2.12.4 < v3.0.0", UpdateChecker.compareVersions("v2.12.4", "v3.0.0") < 0);
        check("3.0.0 < 3.0.1", UpdateChecker.compareVersions("3.0.0", "3.0.1") < 0);
        check("3.1 > 3.0.9", UpdateChecker.compareVersions("3.1", "3.0.9") > 0);
        check("3.0 == 3.0.0", UpdateChecker.compareVersions("3.0", "3.0.0") == 0);
        check("3.0.0-beta > 2.12.4", UpdateChecker.compareVersions("3.0.0-beta", "2.12.4") > 0);
        check("3.0.0-rc.1 < 3.0.0", UpdateChecker.compareVersions("3.0.0-rc.1", "3.0.0") < 0);
        check("3.0.0+build1 == 3.0.0", UpdateChecker.compareVersions("3.0.0+build1", "3.0.0") == 0);
        check("null vs 1.0.0", UpdateChecker.compareVersions(null, "1.0.0") < 0);
        check("empty vs empty", UpdateChecker.compareVersions("", "  ") == 0);

        // 3. isAllowedReleaseUrl 白名单校验
        check("valid release tag url",
                UpdateChecker.isAllowedReleaseUrl("https://github.com/HHitCBW/StudyWhaleV2/releases/tag/v3.0.0"));
        check("valid release asset url",
                UpdateChecker.isAllowedReleaseUrl("https://github.com/HHitCBW/StudyWhaleV2/releases/download/v3.0.0/StudyWhale-v3.0.0.apk"));
        check("null url rejected", !UpdateChecker.isAllowedReleaseUrl(null));
        check("empty url rejected", !UpdateChecker.isAllowedReleaseUrl(""));
        check("http url rejected",
                !UpdateChecker.isAllowedReleaseUrl("http://github.com/HHitCBW/StudyWhaleV2/releases"));
        check("domain suffix spoof rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://github.com/HHitCBW/StudyWhaleV2.evil.com/releases"));
        check("other repo rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://github.com/attacker/StudyWhaleV2/releases"));
        check("other domain rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://evil.com/HHitCBW/StudyWhaleV2/releases"));
        check("path traversal rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://github.com/HHitCBW/StudyWhaleV2/../../attacker/repo"));
        check("userinfo spoof rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://github.com/HHitCBW/StudyWhaleV2@evil.com/releases"));
        check("leading userinfo spoof rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://user@github.com/HHitCBW/StudyWhaleV2/releases"));
        check("backslash rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://github.com/HHitCBW/StudyWhaleV2\\..\\..\\evil"));
        check("newline rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://github.com/HHitCBW/StudyWhaleV2/releases\n"));
        check("space rejected",
                !UpdateChecker.isAllowedReleaseUrl("https://github.com/HHitCBW/StudyWhaleV2/releases foo"));

        // 4. parseAndCompare: 发现新版本、同版本、body 截断 600 字符、被篡改的 html_url 回退
        StringBuilder longBody = new StringBuilder();
        for (int i = 0; i < 750; i++) {
            longBody.append((char) ('a' + (i % 26)));
        }
        String validJson = "{"
                + "\"tag_name\":\"v3.0.0\","
                + "\"name\":\"StudyWhale v3.0.0\","
                + "\"body\":\"" + longBody.toString() + "\","
                + "\"html_url\":\"https://github.com/HHitCBW/StudyWhaleV2/releases/tag/v3.0.0\""
                + "}";
        UpdateChecker.UpdateResult updateAvail = UpdateChecker.parseAndCompare("2.12.4", validJson);
        check("updateAvail ok", updateAvail.ok);
        check("updateAvail hasUpdate", updateAvail.hasUpdate);
        check("updateAvail currentVersion", "2.12.4".equals(updateAvail.currentVersion));
        check("updateAvail latestVersion", "v3.0.0".equals(updateAvail.latestVersion));
        check("updateAvail title", "StudyWhale v3.0.0".equals(updateAvail.title));
        check("updateAvail notes truncated <= 600", updateAvail.notes.length() <= 600 && updateAvail.notes.length() > 0);
        check("updateAvail downloadUrl kept",
                "https://github.com/HHitCBW/StudyWhaleV2/releases/tag/v3.0.0".equals(updateAvail.downloadUrl));
        check("updateAvail empty error", "".equals(updateAvail.error));

        UpdateChecker.UpdateResult upToDate = UpdateChecker.parseAndCompare("v3.0.0", validJson);
        check("upToDate ok", upToDate.ok);
        check("upToDate !hasUpdate", !upToDate.hasUpdate);

        UpdateChecker.UpdateResult newerLocal = UpdateChecker.parseAndCompare("3.1.0", validJson);
        check("newerLocal ok", newerLocal.ok);
        check("newerLocal !hasUpdate", !newerLocal.hasUpdate);

        // 被篡改 / 缺失的 html_url 必须回退到 FALLBACK_RELEASES_URL
        String tamperedJson = "{"
                + "\"tag_name\":\"v3.0.0\","
                + "\"name\":\"v3.0.0\","
                + "\"body\":\"short notes\","
                + "\"html_url\":\"https://evil.example.com/phish.apk\""
                + "}";
        UpdateChecker.UpdateResult tamperedRes = UpdateChecker.parseAndCompare("2.12.4", tamperedJson);
        check("tampered url ok", tamperedRes.ok);
        check("tampered url fallback",
                UpdateChecker.FALLBACK_RELEASES_URL.equals(tamperedRes.downloadUrl));
        check("short notes untouched", "short notes".equals(tamperedRes.notes));

        String missingUrlJson = "{\"tag_name\":\"v3.0.0\",\"name\":\"\",\"body\":\"\"}";
        UpdateChecker.UpdateResult missingUrlRes = UpdateChecker.parseAndCompare("2.12.4", missingUrlJson);
        check("missing url fallback", UpdateChecker.FALLBACK_RELEASES_URL.equals(missingUrlRes.downloadUrl));
        check("empty name falls back to tag", "v3.0.0".equals(missingUrlRes.title));

        // 5. parseAndCompare: 非法 JSON / 缺少 tag_name
        UpdateChecker.UpdateResult badJsonRes = UpdateChecker.parseAndCompare("2.12.4", "<html>502</html>");
        check("bad json !ok", !badJsonRes.ok);
        check("bad json !hasUpdate", !badJsonRes.hasUpdate);
        check("bad json fallback url", UpdateChecker.FALLBACK_RELEASES_URL.equals(badJsonRes.downloadUrl));
        check("bad json has error", !badJsonRes.error.isEmpty());

        UpdateChecker.UpdateResult noTagRes = UpdateChecker.parseAndCompare("2.12.4", "{\"message\":\"Not Found\"}");
        check("no tag !ok", !noTagRes.ok);
        check("no tag !hasUpdate", !noTagRes.hasUpdate);
        check("no tag fallback url", UpdateChecker.FALLBACK_RELEASES_URL.equals(noTagRes.downloadUrl));

        // 6. UpdateResult.toJson 序列化检查
        String serialized = updateAvail.toJson();
        Map<String, Object> map = MiniJson.parseObject(serialized);
        check("toJson ok", MiniJson.asBool(map, "ok", false));
        check("toJson hasUpdate", MiniJson.asBool(map, "hasUpdate", false));
        check("toJson currentVersion", "2.12.4".equals(MiniJson.asString(map, "currentVersion", "")));
        check("toJson latestVersion", "v3.0.0".equals(MiniJson.asString(map, "latestVersion", "")));
        check("toJson title", "StudyWhale v3.0.0".equals(MiniJson.asString(map, "title", "")));
        check("toJson notes", updateAvail.notes.equals(MiniJson.asString(map, "notes", "")));
        check("toJson downloadUrl", updateAvail.downloadUrl.equals(MiniJson.asString(map, "downloadUrl", "")));
        check("toJson error", "".equals(MiniJson.asString(map, "error", "x")));

        // 7. APK 资产解析、白名单与重定向域名校验
        String withAssetJson = "{"
                + "\"tag_name\":\"v3.2.0\","
                + "\"name\":\"StudyWhale v3.2.0\","
                + "\"body\":\"in-app update\","
                + "\"html_url\":\"https://github.com/HHitCBW/StudyWhaleV2/releases/tag/v3.2.0\","
                + "\"assets\":[{"
                + "\"name\":\"StudyWhale-v3.2.0.apk\","
                + "\"size\":231531,"
                + "\"digest\":\"sha256:4194347552e6bad8490bddd9becab90dbaf38366a5e704fb532992045d32b183\","
                + "\"browser_download_url\":\"https://github.com/HHitCBW/StudyWhaleV2/releases/download/v3.2.0/StudyWhale-v3.2.0.apk\""
                + "}]}";
        UpdateChecker.UpdateResult assetRes = UpdateChecker.parseAndCompare("3.1.1", withAssetJson);
        check("assetRes hasUpdate", assetRes.ok && assetRes.hasUpdate);
        check("assetRes apkUrl parsed",
                "https://github.com/HHitCBW/StudyWhaleV2/releases/download/v3.2.0/StudyWhale-v3.2.0.apk".equals(assetRes.apkUrl));
        check("assetRes sha256 parsed",
                "4194347552e6bad8490bddd9becab90dbaf38366a5e704fb532992045d32b183".equals(assetRes.apkSha256));
        check("assetRes size parsed", assetRes.apkSize == 231531L);
        check("redirect github cdn allowed",
                UpdateChecker.isAllowedDownloadRedirectUrl("https://objects.githubusercontent.com/github-production-release-asset/123"));
        check("redirect release-assets cdn allowed",
                UpdateChecker.isAllowedDownloadRedirectUrl("https://release-assets.githubusercontent.com/github-production-release-asset/123"));
        check("redirect evil host rejected",
                !UpdateChecker.isAllowedDownloadRedirectUrl("https://evil.com/StudyWhale.apk"));
        check("redirect http rejected",
                !UpdateChecker.isAllowedDownloadRedirectUrl("http://objects.githubusercontent.com/123"));

        System.out.println("RESULT passed=" + passed + " failed=" + failed);
        if (failed > 0) System.exit(1);
    }
}
