package com.github.tvbox.osc.cast;

import com.github.tvbox.osc.server.ControlManager;
import com.lcstudio.commonsurport.L;
import com.lzy.okgo.OkGo;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

import fi.iki.elonen.NanoHTTPD;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 手机端 DLNA 中转代理管理器：复用 RemoteServer (9978) 为携带自定义请求头或本地代理地址的视频流做局域网转发。
 */
public final class CastProxyManager {
    private static final class ProxyEntry {
        final String originUrl;
        final Map<String, String> headers;
        final String endpointBase;

        ProxyEntry(String originUrl, Map<String, String> headers, String endpointBase) {
            this.originUrl = originUrl;
            this.headers = headers == null ? Collections.emptyMap() : new HashMap<>(headers);
            this.endpointBase = endpointBase;
        }
    }

    private static final ConcurrentHashMap<String, ProxyEntry> TOKENS = new ConcurrentHashMap<>();
    private static volatile String activeToken = null;

    private CastProxyManager() {
    }

    /**
     * 为需要中转的 DLNA 媒体注册代理 URL；如果无法获取局域网地址则返回原 URL。
     */
    public static String registerProxyUrl(String originUrl, Map<String, String> headers) {
        String serverBase = ControlManager.get().getAddress(false);
        if (serverBase == null || serverBase.trim().isEmpty()) {
            return originUrl;
        }
        String normalizedBase = serverBase.endsWith("/")
                ? serverBase.substring(0, serverBase.length() - 1) : serverBase;
        String endpointBase = normalizedBase + "/cast/stream";
        clearActive();
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        TOKENS.put(token, new ProxyEntry(originUrl, headers, endpointBase));
        activeToken = token;
        return CastProtocolUtil.buildProxyStreamUrl(endpointBase, token, originUrl);
    }

    public static void clearActive() {
        String t = activeToken;
        activeToken = null;
        if (t != null) {
            TOKENS.remove(t);
        }
        if (TOKENS.size() > 8) {
            TOKENS.clear();
        }
    }

    public static NanoHTTPD.Response handleStreamRequest(NanoHTTPD.IHTTPSession session, Map<String, String> params) {
        String token = params == null ? null : params.get("token");
        String targetUrl = params == null ? null : params.get("url");
        if (token == null || token.isEmpty()) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.BAD_REQUEST,
                    NanoHTTPD.MIME_PLAINTEXT, "Missing token");
        }
        ProxyEntry entry = TOKENS.get(token);
        if (entry == null) {
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.NOT_FOUND,
                    NanoHTTPD.MIME_PLAINTEXT, "Cast proxy session expired");
        }
        String url = (targetUrl == null || targetUrl.trim().isEmpty()) ? entry.originUrl : targetUrl.trim();
        try {
            OkHttpClient client = OkGo.getInstance().getOkHttpClient().newBuilder()
                    .connectTimeout(12, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .build();

            Request.Builder reqBuilder = new Request.Builder().url(url);
            for (Map.Entry<String, String> h : entry.headers.entrySet()) {
                if (h.getKey() != null && h.getValue() != null && !h.getKey().equalsIgnoreCase("Host")
                        && !h.getKey().equalsIgnoreCase("Range")) {
                    reqBuilder.header(h.getKey(), h.getValue());
                }
            }
            String range = session.getHeaders() == null ? null : session.getHeaders().get("range");
            if (range != null && !range.trim().isEmpty()) {
                reqBuilder.header("Range", range.trim());
            }

            Response upstream = client.newCall(reqBuilder.build()).execute();
            ResponseBody body = upstream.body();
            if (!upstream.isSuccessful() || body == null) {
                int code = upstream.code();
                upstream.close();
                return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.lookup(code) != null
                                ? NanoHTTPD.Response.Status.lookup(code)
                                : NanoHTTPD.Response.Status.INTERNAL_ERROR,
                        NanoHTTPD.MIME_PLAINTEXT, "Upstream HTTP " + code);
            }

            String contentType = upstream.header("Content-Type", "application/octet-stream");
            String finalUrl = upstream.request().url().toString();
            boolean isM3u8 = isPlaylistResponse(finalUrl, contentType);
            if (isM3u8) {
                String text = body.string();
                upstream.close();
                String rewritten = CastProtocolUtil.rewriteM3u8ForProxy(text, finalUrl, entry.endpointBase, token);
                byte[] bytes = rewritten.getBytes(StandardCharsets.UTF_8);
                NanoHTTPD.Response resp = NanoHTTPD.newFixedLengthResponse(
                        NanoHTTPD.Response.Status.OK,
                        "application/vnd.apple.mpegurl",
                        new ByteArrayInputStream(bytes),
                        bytes.length);
                resp.addHeader("Access-Control-Allow-Origin", "*");
                return resp;
            }

            int statusCode = upstream.code();
            NanoHTTPD.Response.IStatus nanoStatus = statusCode == 206
                    ? NanoHTTPD.Response.Status.PARTIAL_CONTENT
                    : NanoHTTPD.Response.Status.OK;
            long contentLength = body.contentLength();
            InputStream stream = new ClosingInputStream(body.byteStream(), upstream);
            NanoHTTPD.Response resp = contentLength >= 0
                    ? NanoHTTPD.newFixedLengthResponse(nanoStatus, contentType, stream, contentLength)
                    : NanoHTTPD.newChunkedResponse(nanoStatus, contentType, stream);
            String acceptRanges = upstream.header("Accept-Ranges");
            if (acceptRanges != null) resp.addHeader("Accept-Ranges", acceptRanges);
            else resp.addHeader("Accept-Ranges", "bytes");
            String contentRange = upstream.header("Content-Range");
            if (contentRange != null) resp.addHeader("Content-Range", contentRange);
            resp.addHeader("Access-Control-Allow-Origin", "*");
            return resp;
        } catch (Throwable th) {
            L.w("CastProxyManager 转发失败: " + th.getMessage());
            return NanoHTTPD.newFixedLengthResponse(NanoHTTPD.Response.Status.INTERNAL_ERROR,
                    NanoHTTPD.MIME_PLAINTEXT, "Proxy error: " + th.getMessage());
        }
    }

    private static boolean isPlaylistResponse(String url, String contentType) {
        String lowerUrl = url == null ? "" : url.toLowerCase(Locale.ROOT);
        String lowerCt = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        return lowerUrl.contains(".m3u8")
                || lowerCt.contains("mpegurl")
                || lowerCt.contains("x-mpegurl");
    }

    private static final class ClosingInputStream extends java.io.FilterInputStream {
        private final Response response;

        ClosingInputStream(InputStream in, Response response) {
            super(in);
            this.response = response;
        }

        @Override
        public void close() throws java.io.IOException {
            try {
                super.close();
            } finally {
                try {
                    response.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}