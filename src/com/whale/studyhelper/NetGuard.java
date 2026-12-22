package com.whale.studyhelper;

import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * 运行时安全策略（纯 Java，可在 JVM 单测里验证）：
 * - JS 桥一次性令牌：每次注入随机生成，常量时间比较；
 * - WebView 导航白名单：只允许学习通 https 域名；
 * - gmXhr 出口策略：只放行公网 https，拒绝本机/内网/链路本地/云元数据地址。
 * 说明：这些是提高门槛的工程手段，不能替代服务端鉴权；真正的密钥永远不应下发到客户端。
 */
final class NetGuard {
    private NetGuard() {}

    private static final SecureRandom RNG = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /** 192 位随机令牌（十六进制，48 字符）。 */
    static String newToken() {
        byte[] b = new byte[24];
        RNG.nextBytes(b);
        char[] out = new char[b.length * 2];
        for (int i = 0; i < b.length; i++) {
            out[i * 2] = HEX[(b[i] >> 4) & 0x0F];
            out[i * 2 + 1] = HEX[b[i] & 0x0F];
        }
        return new String(out);
    }

    /** 常量时间比较，避免按字节短路。 */
    static boolean tokenOk(String expected, String got) {
        if (expected == null || expected.isEmpty() || got == null) return false;
        byte[] a = expected.getBytes(StandardCharsets.UTF_8);
        byte[] b = got.getBytes(StandardCharsets.UTF_8);
        if (a.length != b.length) return false;
        int diff = 0;
        for (int i = 0; i < a.length; i++) diff |= a[i] ^ b[i];
        return diff == 0;
    }

    /** 学习通相关域名（含子域）。 */
    static boolean isChaoxingHost(String host) {
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        return h.equals("chaoxing.com") || h.endsWith(".chaoxing.com")
                || h.equals("chaoxing.cn") || h.endsWith(".chaoxing.cn");
    }

    /** WebView 只允许在学习通 https 页面之间导航。 */
    static boolean isTrustedWebUrl(String url) {
        try {
            if (url == null) return false;
            URI u = new URI(url);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            if (u.getUserInfo() != null) return false;
            return isChaoxingHost(u.getHost());
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isPrivateAddress(InetAddress a) {
        if (a == null) return true;
        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) return true;
        byte[] b = a.getAddress();
        if (b.length == 16) {
            int b0 = b[0] & 0xFF;
            if ((b0 & 0xFE) == 0xFC) return true; // fc00::/7 唯一本地地址
            if (b0 == 0xFE && (b[1] & 0xC0) == 0x80) return true; // fe80::/10
        }
        return false;
    }

    /**
     * gmXhr 桥的出口策略：只放行公网 https；禁止本机/内网/链路本地地址与元数据主机。
     * 注意：不防 DNS rebinding 的高级变种，也没有做证书固定（由系统 CA + 网络安全配置兜底）。
     */
    static boolean isAllowedBridgeUrl(String url) {
        try {
            if (url == null) return false;
            URI u = new URI(url);
            if (!"https".equalsIgnoreCase(u.getScheme())) return false;
            if (u.getUserInfo() != null) return false;
            String host = u.getHost();
            if (host == null || host.isEmpty()) return false;
            String h = host.toLowerCase(Locale.ROOT);
            if (h.equals("localhost") || h.endsWith(".local") || h.endsWith(".internal")
                    || h.equals("metadata.google.internal") || h.equals("169.254.169.254")) return false;
            InetAddress[] all = InetAddress.getAllByName(host);
            if (all == null || all.length == 0) return false;
            for (InetAddress a : all) {
                if (isPrivateAddress(a)) return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 请求是否指向用户配置的 AI 接口（同协议 https、同主机、同端口，且路径在 API 基础路径下）。
     * 用于决定是否把 Authorization 里的占位符替换成本机 Key：/v1/chat/completions 与 /v1/models 都算。
     */
    static boolean isSameAiOrigin(String url, String apiBase) {
        try {
            if (url == null || apiBase == null) return false;
            URI u = new URI(url);
            URI b = new URI(apiBase);
            if (!"https".equalsIgnoreCase(u.getScheme()) || !"https".equalsIgnoreCase(b.getScheme())) return false;
            String uh = u.getHost(), bh = b.getHost();
            if (uh == null || bh == null || !uh.equalsIgnoreCase(bh)) return false;
            int up = u.getPort() == -1 ? 443 : u.getPort();
            int bp = b.getPort() == -1 ? 443 : b.getPort();
            if (up != bp) return false;
            String bp2 = b.getPath() == null ? "" : b.getPath();
            String up2 = u.getPath() == null ? "" : u.getPath();
            if (bp2.isEmpty() || "/".equals(bp2)) return true;
            return up2.equals(bp2) || up2.startsWith(bp2.endsWith("/") ? bp2 : bp2 + "/");
        } catch (Throwable t) {
            return false;
        }
    }
}
