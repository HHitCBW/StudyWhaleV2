package com.whale.studyhelper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 手动 GitHub Releases 更新检查器（纯 Java，强制固定官方仓库地址与下载链接白名单）。
 */
final class UpdateChecker {
    static final String LATEST_API_URL = "https://api.github.com/repos/HHitCBW/StudyWhaleV2/releases/latest";
    static final String ALLOWED_RELEASE_PREFIX = "https://github.com/HHitCBW/StudyWhaleV2/";
    static final String FALLBACK_RELEASES_URL = "https://github.com/HHitCBW/StudyWhaleV2/releases";

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final int MAX_NOTES_CHARS = 600;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;

    private UpdateChecker() {}

    /** 更新检查结果，支持序列化为前端弹窗使用的 JSON。 */
    static final class UpdateResult {
        final boolean ok;
        final boolean hasUpdate;
        final String currentVersion;
        final String latestVersion;
        final String title;
        final String notes;
        final String downloadUrl;
        final String error;

        UpdateResult(boolean ok, boolean hasUpdate, String currentVersion, String latestVersion,
                     String title, String notes, String downloadUrl, String error) {
            this.ok = ok;
            this.hasUpdate = hasUpdate;
            this.currentVersion = currentVersion == null ? "" : currentVersion;
            this.latestVersion = latestVersion == null ? "" : latestVersion;
            this.title = title == null ? "" : title;
            this.notes = notes == null ? "" : notes;
            this.downloadUrl = downloadUrl == null ? FALLBACK_RELEASES_URL : downloadUrl;
            this.error = error == null ? "" : error;
        }

        String toJson() {
            Map<String, Object> m = new LinkedHashMap<String, Object>();
            m.put("ok", Boolean.valueOf(ok));
            m.put("hasUpdate", Boolean.valueOf(hasUpdate));
            m.put("currentVersion", currentVersion);
            m.put("latestVersion", latestVersion);
            m.put("title", title);
            m.put("notes", notes);
            m.put("downloadUrl", downloadUrl);
            m.put("error", error);
            return MiniJson.stringify(m);
        }
    }

    private static final class ParsedVersion {
        final int[] nums;
        final String preRelease;

        ParsedVersion(int[] nums, String preRelease) {
            this.nums = nums;
            this.preRelease = preRelease;
        }
    }

    private static ParsedVersion parseVersion(String raw) {
        if (raw == null) return new ParsedVersion(new int[]{0}, "");
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1).trim();
        }
        int plusIdx = s.indexOf('+');
        if (plusIdx >= 0) {
            s = s.substring(0, plusIdx);
        }
        String preRelease = "";
        int dashIdx = s.indexOf('-');
        if (dashIdx >= 0) {
            preRelease = s.substring(dashIdx + 1).trim();
            s = s.substring(0, dashIdx);
        }
        if (s.isEmpty()) {
            return new ParsedVersion(new int[]{0}, preRelease);
        }
        String[] parts = s.split("\\.");
        int[] nums = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            nums[i] = parseLeadingInt(parts[i]);
        }
        return new ParsedVersion(nums, preRelease);
    }

    private static int parseLeadingInt(String segment) {
        if (segment == null) return 0;
        String s = segment.trim();
        int end = 0;
        while (end < s.length() && s.charAt(end) >= '0' && s.charAt(end) <= '9') {
            end++;
        }
        if (end == 0) return 0;
        try {
            return Integer.parseInt(s.substring(0, end));
        } catch (NumberFormatException ignored) {
            return Integer.MAX_VALUE;
        }
    }

    /** 语义化版本比较：剥离前导 v/V 与 +build，支持数字分段与 -prerelease 判定。 */
    static int compareVersions(String a, String b) {
        ParsedVersion va = parseVersion(a);
        ParsedVersion vb = parseVersion(b);
        int maxLen = Math.max(va.nums.length, vb.nums.length);
        for (int i = 0; i < maxLen; i++) {
            int na = i < va.nums.length ? va.nums[i] : 0;
            int nb = i < vb.nums.length ? vb.nums[i] : 0;
            if (na != nb) {
                return Integer.compare(na, nb);
            }
        }
        boolean aPre = !va.preRelease.isEmpty();
        boolean bPre = !vb.preRelease.isEmpty();
        if (!aPre && !bPre) return 0;
        if (aPre && !bPre) return -1;
        if (!aPre) return 1;
        int cmp = va.preRelease.compareToIgnoreCase(vb.preRelease);
        return Integer.compare(cmp, 0);
    }

    /** 校验跳转下载链接严格归属官方仓库 HTTPS 前缀，且不含空白、控制字符或路径穿越。 */
    static boolean isAllowedReleaseUrl(String url) {
        if (url == null || !url.startsWith(ALLOWED_RELEASE_PREFIX)) {
            return false;
        }
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= 0x20 || c == 0x7F || c == '\\' || Character.isWhitespace(c)) {
                return false;
            }
        }
        try {
            URI u = new URI(url);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            if (!"github.com".equalsIgnoreCase(u.getHost())) return false;
            if (u.getUserInfo() != null) return false;
            String normPath = u.normalize().getPath();
            return normPath != null && normPath.startsWith("/HHitCBW/StudyWhaleV2/");
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String truncateNotes(String body) {
        if (body == null) return "";
        String trimmed = body.trim();
        if (trimmed.length() <= MAX_NOTES_CHARS) {
            return trimmed;
        }
        return trimmed.substring(0, MAX_NOTES_CHARS - 3) + "...";
    }

    /** 解析 GitHub Release JSON 并与当前版本比对；被篡改或缺失的 html_url 自动回退官方 releases 页。 */
    static UpdateResult parseAndCompare(String currentVersion, String releaseJson) {
        String safeCur = currentVersion == null ? "" : currentVersion.trim();
        if (releaseJson == null || releaseJson.trim().isEmpty()) {
            return new UpdateResult(false, false, safeCur, "", "", "", FALLBACK_RELEASES_URL, "更新响应为空");
        }
        try {
            Map<String, Object> obj = MiniJson.parseObject(releaseJson);
            String tagName = MiniJson.asString(obj, "tag_name", "").trim();
            if (tagName.isEmpty()) {
                return new UpdateResult(false, false, safeCur, "", "", "", FALLBACK_RELEASES_URL, "未获取到有效版本号");
            }
            String title = MiniJson.asString(obj, "name", "").trim();
            if (title.isEmpty()) {
                title = tagName;
            }
            String notes = truncateNotes(MiniJson.asString(obj, "body", ""));
            String htmlUrl = MiniJson.asString(obj, "html_url", "").trim();
            String downloadUrl = isAllowedReleaseUrl(htmlUrl) ? htmlUrl : FALLBACK_RELEASES_URL;
            boolean hasUpdate = compareVersions(safeCur, tagName) < 0;
            return new UpdateResult(true, hasUpdate, safeCur, tagName, title, notes, downloadUrl, "");
        } catch (Throwable t) {
            return new UpdateResult(false, false, safeCur, "", "", "", FALLBACK_RELEASES_URL, "解析版本信息失败");
        }
    }

    /** 手动请求 GitHub Releases 最新版本接口，强制校验出口白名单并禁用重定向。 */
    static UpdateResult fetchLatest(String currentVersion) {
        String safeCur = currentVersion == null ? "" : currentVersion.trim();
        if (!NetGuard.isAllowedBridgeUrl(LATEST_API_URL)) {
            return new UpdateResult(false, false, safeCur, "", "", "", FALLBACK_RELEASES_URL, "更新地址未通过安全校验");
        }

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(LATEST_API_URL).openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "StudyWhaleV2");

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                String msg;
                if (code == 403 || code == 429) {
                    msg = "GitHub 接口限流或拒绝访问（HTTP " + code + "）";
                } else if (code == 404) {
                    msg = "未找到发布版本（HTTP 404）";
                } else {
                    msg = "检查更新失败（HTTP " + code + "）";
                }
                return new UpdateResult(false, false, safeCur, "", "", "", FALLBACK_RELEASES_URL, msg);
            }

            String body = readUtf8Limited(conn.getInputStream(), MAX_RESPONSE_BYTES);
            return parseAndCompare(safeCur, body);
        } catch (SocketTimeoutException e) {
            return new UpdateResult(false, false, safeCur, "", "", "", FALLBACK_RELEASES_URL, "检查更新超时");
        } catch (Throwable t) {
            return new UpdateResult(false, false, safeCur, "", "", "", FALLBACK_RELEASES_URL,
                    "检查更新失败（" + t.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String readUtf8Limited(InputStream in, int maxBytes) throws IOException {
        if (in == null) return "";
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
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
