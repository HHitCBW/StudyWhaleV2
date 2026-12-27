package com.whale.studyhelper;

import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 路线 A：离线现代 WebView UI 外壳。
 * - 从 assets/modern_ui.html 读取完整离线 HTML，通过 loadDataWithBaseURL 直接注入渲染；
 * - 完全关闭 file:// 与 content:// 访问，禁止任何外网导航与外网子资源请求；
 * - 所有 JS -> Java 回调均校验 192 位一次性随机令牌与本地虚拟来源。
 */
final class ModernUiShell {
    interface Listener {
        void onAction(String action, String arg);
    }

    private static final String VIRTUAL_ORIGIN = "https://appassets.whale.local/";
    private static final String ENTRY_URL = VIRTUAL_ORIGIN + "index.html";

    private final Activity activity;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final String bridgeToken;
    private final WebView webView;
    private boolean pageReady = false;
    private String pendingSyncJson = null;
    private final List<String> pendingEvalJs = new ArrayList<String>();
    private static final int MAX_PENDING_EVAL = 16;

    ModernUiShell(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
        this.bridgeToken = NetGuard.newToken();
        this.webView = new WebView(activity);
        configure();
    }

    View view() { return webView; }

    boolean isVisible() { return webView.getVisibility() == View.VISIBLE; }

    void setVisible(boolean visible) {
        webView.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private static boolean isTrustedLocalUrl(String url) {
        if (url == null) return false;
        return url.startsWith(VIRTUAL_ORIGIN)
                || url.startsWith("data:text/html")
                || "about:blank".equals(url);
    }

    private void configure() {
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(false);
        ws.setDatabaseEnabled(false);
        ws.setAllowFileAccess(false);
        ws.setAllowContentAccess(false);
        ws.setAllowFileAccessFromFileURLs(false);
        ws.setAllowUniversalAccessFromFileURLs(false);
        ws.setJavaScriptCanOpenWindowsAutomatically(false);
        ws.setGeolocationEnabled(false);
        ws.setSaveFormData(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        if (Build.VERSION.SDK_INT >= 26) ws.setSafeBrowsingEnabled(true);

        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void onAction(final String token, final String action, final String arg) {
                if (!NetGuard.tokenOk(bridgeToken, token)) return;
                ui.post(new Runnable() {
                    @Override public void run() {
                        String url = webView.getUrl();
                        if (!isTrustedLocalUrl(url)) return;
                        if (listener != null) listener.onAction(action == null ? "" : action, arg == null ? "" : arg);
                    }
                });
            }
        }, "WhaleUi");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // 禁止该离线 UI 外壳跳转到任何外部链接
                return true;
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String u = request != null && request.getUrl() != null ? request.getUrl().toString() : "";
                // 放行 loadDataWithBaseURL 产生的内部 data:/about: 流
                if (u.startsWith("data:") || u.startsWith("about:")) {
                    return null;
                }
                if (u.startsWith(VIRTUAL_ORIGIN)) {
                    String rel = u.substring(VIRTUAL_ORIGIN.length());
                    int q = rel.indexOf('?');
                    if (q >= 0) rel = rel.substring(0, q);
                    if (rel.isEmpty() || "index.html".equals(rel) || "modern_ui.html".equals(rel)) {
                        try {
                            InputStream in = activity.getAssets().open("modern_ui.html");
                            Map<String, String> headers = new HashMap<String, String>();
                            headers.put("Cache-Control", "no-store");
                            return new WebResourceResponse("text/html", "UTF-8", 200, "OK", headers, in);
                        } catch (Throwable ignored) {}
                    }
                    return new WebResourceResponse("text/plain", "UTF-8", 204, "No Content",
                            Collections.<String, String>emptyMap(),
                            new ByteArrayInputStream(new byte[0]));
                }
                // 拦截所有外部 http/https 请求，保证完全离线
                return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
                        Collections.<String, String>emptyMap(),
                        new ByteArrayInputStream(new byte[0]));
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (!isTrustedLocalUrl(url)) return;
                pageReady = true;
                view.evaluateJavascript("window.__uiToken=" + JSONObject.quote(bridgeToken) + ";", null);
                if (pendingSyncJson != null) {
                    String js = "window.__whaleSync && window.__whaleSync(" + escapeJsLineSeparators(pendingSyncJson) + ");";
                    pendingSyncJson = null;
                    view.evaluateJavascript(js, null);
                }
                if (!pendingEvalJs.isEmpty()) {
                    List<String> queued = new ArrayList<String>(pendingEvalJs);
                    pendingEvalJs.clear();
                    for (String js : queued) {
                        try {
                            view.evaluateJavascript(js, null);
                        } catch (Throwable ignored) {}
                    }
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request != null && request.isForMainFrame()) {
                    String desc = (Build.VERSION.SDK_INT >= 23 && error != null && error.getDescription() != null)
                            ? error.getDescription().toString() : "unknown";
                    StudyState.log("现代 UI 加载失败，自动切回经典界面：" + desc);
                }
            }
        });

        String html = readAssetUtf8("modern_ui.html");
        if (html != null && !html.isEmpty()) {
            webView.loadDataWithBaseURL(VIRTUAL_ORIGIN, html, "text/html", "UTF-8", ENTRY_URL);
        } else {
            StudyState.log("未找到 modern_ui.html，回退经典界面");
            setVisible(false);
        }
    }

    private String readAssetUtf8(String assetPath) {
        InputStream in = null;
        try {
            in = activity.getAssets().open(assetPath);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            StudyState.log("ModernUiShell read asset failed: " + t.getMessage());
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    private static String escapeJsLineSeparators(String s) {
        if (s == null || (s.indexOf('\u2028') < 0 && s.indexOf('\u2029') < 0)) return s;
        return s.replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
    }

    void sync(JSONObject state) {
        if (state == null) return;
        String json = escapeJsLineSeparators(state.toString());
        if (!pageReady) {
            pendingSyncJson = json;
            return;
        }
        webView.evaluateJavascript("window.__whaleSync && window.__whaleSync(" + json + ");", null);
    }

    /** 在主线程安全执行一段前端 JS；若页面尚未就绪则入队待 onPageFinished 后补发。 */
    void evalJs(final String js) {
        if (js == null || js.isEmpty()) return;
        final String safeJs = escapeJsLineSeparators(js);
        Runnable task = new Runnable() {
            @Override public void run() {
                if (!pageReady) {
                    if (pendingEvalJs.size() >= MAX_PENDING_EVAL) {
                        pendingEvalJs.remove(0);
                    }
                    pendingEvalJs.add(safeJs);
                    return;
                }
                try {
                    webView.evaluateJavascript(safeJs, null);
                } catch (Throwable ignored) {}
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            ui.post(task);
        }
    }

    void handleBack(final Runnable onExit) {
        if (!pageReady) {
            if (onExit != null) onExit.run();
            return;
        }
        webView.evaluateJavascript("(function(){return window.__whaleHandleBack?window.__whaleHandleBack():'exit';})()",
                new android.webkit.ValueCallback<String>() {
                    @Override public void onReceiveValue(String value) {
                        if (value == null || !value.contains("handled")) {
                            if (onExit != null) onExit.run();
                        }
                    }
                });
    }

    void destroy() {
        try {
            webView.stopLoading();
            webView.destroy();
        } catch (Throwable ignored) {}
    }
}
