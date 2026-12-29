package com.whale.studyhelper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 手动 GitHub Releases 更新检查与安全应用内下载器（纯 Java，强制官方仓库白名单与 SHA-256 校验）。
 */
final class UpdateChecker {
    static final String LATEST_API_URL = "https://api.github.com/repos/HHitCBW/StudyWhaleV2/releases/latest";
    static final String ALLOWED_RELEASE_PREFIX = "https://github.com/HHitCBW/StudyWhaleV2/";
    static final String ALLOWED_APK_DOWNLOAD_PREFIX = "https://github.com/HHitCBW/StudyWhaleV2/releases/download/";
    static final String FALLBACK_RELEASES_URL = "https://github.com/HHitCBW/StudyWhaleV2/releases";

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final int DOWNLOAD_READ_TIMEOUT_MS = 20000;
    private static final int MAX_NOTES_CHARS = 600;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final long MAX_APK_BYTES = 30L * 1024L * 1024L;
    private static final int MAX_DOWNLOAD_REDIRECTS = 3;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private UpdateChecker() {}

    interface DownloadListener {
        void onProgress(int percent, long downloadedBytes, long totalBytes);
    }

    static final class DownloadResult {
        final boolean ok;
        final boolean cancelled;
        final String sha256;
        final String error;

        DownloadResult(boolean ok, boolean cancelled, String sha256, String error) {
            this.ok = ok;
            this.cancelled = cancelled;
            this.sha256 = sha256 == null ? "" : sha256;
            this.error = error == null ? "" : error;
        }
    }

    /** 更新检查结果，支持序列化为前端弹窗使用的 JSON。 */
    static final class UpdateResult {
        final boolean ok;
        final boolean hasUpdate;
        final String currentVersion;
        final String latestVersion;
        final String title;
        final String notes;
        final String downloadUrl;
        final String apkUrl;
        final String apkSha256;
        final long apkSize;
        final String error;

        UpdateResult(boolean ok, boolean hasUpdate, String currentVersion, String latestVersion,
                     String title, String notes, String downloadUrl, String error) {
            this(ok, hasUpdate, currentVersion, latestVersion, title, notes, downloadUrl, "", "", 0L, error);
        }

        UpdateResult(boolean ok, boolean hasUpdate, String currentVersion, String latestVersion,
                     String title, String notes, String downloadUrl,
                     String apkUrl, String apkSha256, long apkSize, String error) {
            this.ok = ok;
            this.hasUpdate = hasUpdate;
            this.currentVersion = currentVersion == null ? "" : currentVersion;
            this.latestVersion = latestVersion == null ? "" : latestVersion;
            this.title = title == null ? "" : title;
            this.notes = notes == null ? "" : notes;
            this.downloadUrl = downloadUrl == null ? FALLBACK_RELEASES_URL : downloadUrl;
            this.apkUrl = apkUrl == null ? "" : apkUrl;
            this.apkSha256 = apkSha256 == null ? "" : apkSha256;
            this.apkSize = Math.max(0L, apkSize);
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
            m.put("apkUrl", apkUrl);
            m.put("apkSha256", apkSha256);
            m.put("apkSize", Long.valueOf(apkSize));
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

    /** 校验 APK 资产直链归属官方仓库 releases/download/ 且以 .apk 结尾。 */
    static boolean isAllowedApkAssetUrl(String url) {
        if (!isAllowedReleaseUrl(url)) return false;
        if (!url.startsWith(ALLOWED_APK_DOWNLOAD_PREFIX)) return false;
        return url.toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    /** 校验 APK 下载重定向目标仅限官方 GitHub 仓库或 GitHub 官方 Release CDN（HTTPS）。 */
    static boolean isAllowedDownloadRedirectUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c <= 0x20 || c == 0x7F || c == '\\' || Character.isWhitespace(c)) return false;
        }
        try {
            URI u = new URI(url);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            if (u.getUserInfo() != null) return false;
            String host = u.getHost();
            if (host == null) return false;
            String h = host.toLowerCase(Locale.ROOT);
            if ("github.com".equals(h)) {
                return isAllowedApkAssetUrl(url);
            }
            return "objects.githubusercontent.com".equals(h)
                    || "release-assets.githubusercontent.com".equals(h)
                    || "github-releases.githubusercontent.com".equals(h);
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String parseSha256Digest(String digest) {
        if (digest == null) return "";
        String s = digest.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("sha256:")) s = s.substring("sha256:".length()).trim();
        if (s.length() != 64) return "";
        for (int i = 0; i < 64; i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return "";
        }
        return s;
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
            String apkUrl = "";
            String apkSha256 = "";
            long apkSize = 0L;
            List<Object> assets = MiniJson.asList(obj, "assets");
            for (Object a : assets) {
                if (!(a instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> am = (Map<String, Object>) a;
                String name = MiniJson.asString(am, "name", "").trim();
                String bUrl = MiniJson.asString(am, "browser_download_url", "").trim();
                if (name.toLowerCase(Locale.ROOT).endsWith(".apk") && isAllowedApkAssetUrl(bUrl)) {
                    apkUrl = bUrl;
                    apkSha256 = parseSha256Digest(MiniJson.asString(am, "digest", ""));
                    apkSize = Math.max(0L, MiniJson.asLong(am, "size", 0L));
                    break;
                }
            }
            boolean hasUpdate = compareVersions(safeCur, tagName) < 0;
            return new UpdateResult(true, hasUpdate, safeCur, tagName, title, notes, downloadUrl,
                    apkUrl, apkSha256, apkSize, "");
        } catch (Throwable t) {
            return new UpdateResult(false, false, safeCur, "", "", "", FALLBACK_RELEASES_URL, "解析版本信息失败");
        }
    }

    /** 应用内流式下载官方 APK，严格校验重定向白名单、ZIP 魔数与可选 SHA-256 摘要，原子落盘。 */
    static DownloadResult downloadApk(String apkUrl, String expectedSha256, File destFile,
                                      AtomicBoolean cancelFlag, DownloadListener listener) {
        if (!isAllowedApkAssetUrl(apkUrl) || !NetGuard.isAllowedBridgeUrl(apkUrl)) {
            return new DownloadResult(false, false, "", "APK 下载地址未通过官方白名单校验");
        }
        if (destFile == null) {
            return new DownloadResult(false, false, "", "无效的目标缓存路径");
        }
        String normExpected = parseSha256Digest(expectedSha256);
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File tmpFile = new File(parent, destFile.getName() + ".tmp");
        if (tmpFile.exists()) tmpFile.delete();

        String curUrl = apkUrl;
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop <= MAX_DOWNLOAD_REDIRECTS; hop++) {
                if (cancelFlag != null && cancelFlag.get()) {
                    return new DownloadResult(false, true, "", "已取消下载");
                }
                if (!NetGuard.isAllowedBridgeUrl(curUrl) || (hop > 0 && !isAllowedDownloadRedirectUrl(curUrl))) {
                    return new DownloadResult(false, false, "", "重定向目标未通过安全白名单校验");
                }
                conn = (HttpURLConnection) new URL(curUrl).openConnection();
                conn.setRequestMethod("GET");
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(DOWNLOAD_READ_TIMEOUT_MS);
                conn.setRequestProperty("User-Agent", "StudyWhaleV2");
                conn.setRequestProperty("Accept", "application/octet-stream");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.trim().isEmpty()) {
                        return new DownloadResult(false, false, "", "下载重定向地址为空");
                    }
                    curUrl = loc.trim();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    return new DownloadResult(false, false, "", "下载失败（HTTP " + code + "）");
                }
                break;
            }
            if (conn == null) {
                return new DownloadResult(false, false, "", "下载重定向次数过多");
            }

            long total = conn.getContentLengthLong();
            if (total > MAX_APK_BYTES) {
                return new DownloadResult(false, false, "", "安装包体积异常超限");
            }

            MessageDigest md = MessageDigest.getInstance("SHA-256");
            InputStream in = conn.getInputStream();
            FileOutputStream fos = new FileOutputStream(tmpFile);
            long downloaded = 0L;
            byte[] header = new byte[4];
            int headerFilled = 0;
            int lastPct = -1;
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (cancelFlag != null && cancelFlag.get()) {
                        return new DownloadResult(false, true, "", "已取消下载");
                    }
                    if (n == 0) continue;
                    downloaded += n;
                    if (downloaded > MAX_APK_BYTES) {
                        return new DownloadResult(false, false, "", "安装包体积超过 30 MB 上限");
                    }
                    if (headerFilled < 4) {
                        int take = Math.min(4 - headerFilled, n);
                        System.arraycopy(buf, 0, header, headerFilled, take);
                        headerFilled += take;
                    }
                    fos.write(buf, 0, n);
                    md.update(buf, 0, n);
                    if (listener != null) {
                        int pct = total > 0 ? (int) Math.min(99L, (downloaded * 100L) / total) : -1;
                        if (pct != lastPct || downloaded % 32768 < 8192) {
                            lastPct = pct;
                            listener.onProgress(pct, downloaded, total);
                        }
                    }
                }
                fos.flush();
            } finally {
                try { fos.close(); } catch (Throwable ignored) {}
                try { in.close(); } catch (Throwable ignored) {}
            }

            // 基础 ZIP/APK 魔数校验（PK\x03\x04）
            if (headerFilled < 4 || header[0] != 0x50 || header[1] != 0x4B || header[2] != 0x03 || header[3] != 0x04) {
                tmpFile.delete();
                return new DownloadResult(false, false, "", "下载文件不是有效的 APK 安装包");
            }

            String actualSha = toHex(md.digest());
            if (!normExpected.isEmpty() && !normExpected.equals(actualSha)) {
                tmpFile.delete();
                return new DownloadResult(false, false, actualSha, "安装包 SHA-256 校验不匹配，已拦截安装");
            }

            if (destFile.exists()) destFile.delete();
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.delete();
                return new DownloadResult(false, false, actualSha, "保存安装包失败");
            }
            if (listener != null) {
                listener.onProgress(100, downloaded, total > 0 ? total : downloaded);
            }
            return new DownloadResult(true, false, actualSha, "");
        } catch (SocketTimeoutException e) {
            tmpFile.delete();
            return new DownloadResult(false, false, "", "下载超时，可重试或改用浏览器下载");
        } catch (Throwable t) {
            tmpFile.delete();
            return new DownloadResult(false, false, "", "下载失败（" + t.getClass().getSimpleName() + "）");
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX[v >>> 4];
            out[i * 2 + 1] = HEX[v & 0x0F];
        }
        return new String(out);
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
