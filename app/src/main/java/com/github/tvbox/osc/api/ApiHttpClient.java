package com.github.tvbox.osc.api;

import com.lcstudio.commonsurport.L;
import com.lcstudio.commonsurport.util.NullUtil;
import com.lzy.okgo.OkGo;

import java.net.IDN;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * 配置与探测共用的无状态 HTTP 与 URL 归一化工具。
 * 从 ApiConfig 拆出，保持 ApiConfig 静态转发方法以兼容现有调用方。
 */
final class ApiHttpClient {
    static final String UA_OKHTTP = "okhttp/3.12.1";
    static final int HTTP_CONNECT_TIMEOUT_MS = 5000;

    private ApiHttpClient() {
    }

    /**
     * 用 OkGo 已配置好的 OkHttpClient 直接 GET（绕开 OkGo 的浏览器公共头），带出响应码与异常信息
     */
    static ApiConfig.HttpResult httpGetWithOkhttpUA(String url) {
        return httpGetWithOkhttpUA(url, 0);
    }

    static ApiConfig.HttpResult httpGetWithOkhttpUA(String url, int timeoutMs) {
        okhttp3.Request request = new okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", UA_OKHTTP)
                .build();
        try {
            okhttp3.OkHttpClient client = OkGo.getInstance().getOkHttpClient();
            if (timeoutMs > 0) {
                client = client.newBuilder()
                        .connectTimeout(Math.min(timeoutMs, HTTP_CONNECT_TIMEOUT_MS), TimeUnit.MILLISECONDS)
                        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        .build();
            }
            okhttp3.Response response = client.newCall(request).execute();
            try {
                if (!response.isSuccessful()) {
                    L.w("getWithOkhttpUA 失败 code=" + response.code() + " url=" + url);
                }
                String body = response.body() == null ? "" : response.body().string();
                return new ApiConfig.HttpResult(response.code(), body, "");
            } finally {
                response.close();
            }
        } catch (Throwable th) {
            L.w("getWithOkhttpUA 异常 " + th.getMessage() + " url=" + url);
            return new ApiConfig.HttpResult(-1, "", th.getMessage() == null ? th.toString() : th.getMessage());
        }
    }

    /**
     * 用 OkGo 已配置好的 OkHttpClient 直接 GET（绕开 OkGo 的浏览器公共头），返回响应体字符串
     */
    static String getWithOkhttpUA(String url) {
        ApiConfig.HttpResult result = httpGetWithOkhttpUA(url);
        return result.ok() ? result.body : "";
    }

    /**
     * 用 OkGo 已配置好的 OkHttpClient 直接 GET，可自定义请求头与超时。
     * 豆瓣接口按出口 IP 风控，需要带上来源页 Referer 与固定的 bid Cookie；
     * aar 的 HttpDoRequest.doGetRequestInOkGo 传不进这两个头，所以这里自己发请求。
     */
    static String getWithHeaders(String url, Map<String, String> headers, int timeoutMs) {
        okhttp3.Request.Builder builder = new okhttp3.Request.Builder().url(url);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                builder.header(entry.getKey(), entry.getValue());
            }
        }
        okhttp3.OkHttpClient client = OkGo.getInstance().getOkHttpClient();
        if (timeoutMs > 0) {
            client = client.newBuilder()
                    .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .build();
        }
        try {
            okhttp3.Response response = client.newCall(builder.build()).execute();
            try {
                if (!response.isSuccessful()) {
                    L.w("getWithHeaders 失败 code=" + response.code() + " url=" + url);
                    return null;
                }
                return response.body() == null ? null : response.body().string();
            } finally {
                response.close();
            }
        } catch (Throwable th) {
            L.w("getWithHeaders 异常 " + th.getMessage() + " url=" + url);
            return null;
        }
    }

    /**
     * 地址归一化：域名部分含中文等非 ASCII 字符时转成 punycode（如 http://肥猫.net/ →
     * http://xn--z7x900a.net/），否则 okhttp 的 Request.Builder 会直接抛 "unexpected url"。
     */
    static String normalizeUrl(String raw) {
        if (NullUtil.isNull(raw)) return raw;
        String url = raw.trim();
        int schemeIdx = url.indexOf("://");
        if (schemeIdx < 0) return url;
        int authStart = schemeIdx + 3;
        int authEnd = url.length();
        for (int i = authStart; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                authEnd = i;
                break;
            }
        }
        String authority = url.substring(authStart, authEnd);
        int at = authority.lastIndexOf('@');
        String userInfo = at >= 0 ? authority.substring(0, at + 1) : "";
        String hostPort = at >= 0 ? authority.substring(at + 1) : authority;
        String host = hostPort;
        String port = "";
        int colon = hostPort.lastIndexOf(':');
        if (colon >= 0 && hostPort.indexOf(']') < 0) {
            host = hostPort.substring(0, colon);
            port = hostPort.substring(colon);
        }
        boolean ascii = true;
        for (int i = 0; i < host.length(); i++) {
            if (host.charAt(i) > 127) {
                ascii = false;
                break;
            }
        }
        if (ascii) return url;
        try {
            String puny = IDN.toASCII(host);
            return url.substring(0, authStart) + userInfo + puny + port + url.substring(authEnd);
        } catch (Exception e) {
            L.w("normalizeUrl 失败 host=" + host);
            return url;
        }
    }

    static String sanitizeProbeHttpUrl(String rawUrl) {
        if (NullUtil.isNull(rawUrl)) return "";
        String normalized = normalizeUrl(rawUrl);
        if (NullUtil.isNull(normalized)) return "";
        String trimmed = normalized.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return "";
        }
        return trimmed;
    }
}