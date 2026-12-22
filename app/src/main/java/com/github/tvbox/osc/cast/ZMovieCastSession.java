package com.github.tvbox.osc.cast;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.lzy.okgo.OkGo;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Z影视同应用接力投屏会话：通过电视端 RemoteServer (/cast/*) 直传播放地址、请求头与控制指令。
 */
public final class ZMovieCastSession implements CastSession {
    private static final MediaType JSON_MEDIA = MediaType.parse("application/json; charset=utf-8");
    private final CastDevice device;
    private final OkHttpClient client;
    private volatile boolean usingPhoneProxy = false;

    public ZMovieCastSession(CastDevice device) {
        this.device = device;
        this.client = OkGo.getInstance().getOkHttpClient().newBuilder()
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(6, TimeUnit.SECONDS)
                .writeTimeout(6, TimeUnit.SECONDS)
                .build();
    }

    @Override
    public CastDevice getDevice() {
        return device;
    }

    @Override
    public boolean isUsingPhoneProxy() {
        return usingPhoneProxy;
    }

    @Override
    public boolean loadMedia(CastMedia media) throws Exception {
        if (media == null || media.url.isEmpty()) return false;
        String targetUrl = media.url;
        String lower = targetUrl.toLowerCase();
        // 只有 127.0.0.1 本地爬虫代理流需要手机中转；其余带自定义 Header 的外网流由电视端 Z影视直连播放！
        if (lower.contains("://127.0.0.1") || lower.contains("://localhost")) {
            String proxied = CastProxyManager.registerProxyUrl(media.url, media.headers);
            usingPhoneProxy = !proxied.equals(media.url);
            targetUrl = proxied;
        } else {
            CastProxyManager.clearActive();
            usingPhoneProxy = false;
        }

        JsonObject body = new JsonObject();
        body.addProperty("title", media.title);
        body.addProperty("episodeName", media.episodeName);
        body.addProperty("url", targetUrl);
        body.addProperty("positionMs", media.positionMs);
        if (!usingPhoneProxy && !media.headers.isEmpty()) {
            JsonObject hdr = new JsonObject();
            for (Map.Entry<String, String> e : media.headers.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    hdr.addProperty(e.getKey(), e.getValue());
                }
            }
            body.add("headers", hdr);
        }
        return postJson("/cast/play", body) != null;
    }

    @Override
    public boolean play() throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("action", "play");
        return postJson("/cast/control", body) != null;
    }

    @Override
    public boolean pause() throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("action", "pause");
        return postJson("/cast/control", body) != null;
    }

    @Override
    public boolean seekTo(long positionMs) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("action", "seek");
        body.addProperty("positionMs", Math.max(0L, positionMs));
        return postJson("/cast/control", body) != null;
    }

    @Override
    public boolean adjustVolume(int deltaPercent) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("action", "volume");
        body.addProperty("delta", deltaPercent);
        return postJson("/cast/control", body) != null;
    }

    @Override
    public CastPlaybackState queryState() throws Exception {
        Request req = new Request.Builder()
                .url(device.baseUrl + "/cast/status")
                .get()
                .build();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful() || resp.body() == null) return null;
            String text = resp.body().string();
            JsonElement root = JsonParser.parseString(text);
            if (root == null || !root.isJsonObject()) return null;
            JsonObject obj = root.getAsJsonObject();
            boolean playing = obj.has("playing") && obj.get("playing").getAsBoolean();
            boolean stopped = obj.has("stopped") && obj.get("stopped").getAsBoolean();
            long pos = obj.has("positionMs") ? obj.get("positionMs").getAsLong() : 0L;
            long dur = obj.has("durationMs") ? obj.get("durationMs").getAsLong() : 0L;
            int vol = obj.has("volume") ? obj.get("volume").getAsInt() : -1;
            String statusText = obj.has("status") ? obj.get("status").getAsString()
                    : (playing ? "电视播放中" : (stopped ? "已停止" : "已暂停"));
            return new CastPlaybackState(playing, stopped, pos, dur, vol, statusText);
        }
    }

    @Override
    public void stop() throws Exception {
        try {
            JsonObject body = new JsonObject();
            body.addProperty("action", "stop");
            postJson("/cast/control", body);
        } finally {
            if (usingPhoneProxy) {
                CastProxyManager.clearActive();
                usingPhoneProxy = false;
            }
        }
    }

    private String postJson(String path, JsonObject json) throws Exception {
        Request req = new Request.Builder()
                .url(device.baseUrl + path)
                .post(RequestBody.create(JSON_MEDIA, json.toString().getBytes(StandardCharsets.UTF_8)))
                .build();
        try (Response resp = client.newCall(req).execute()) {
            if (!resp.isSuccessful()) return null;
            return resp.body() == null ? "" : resp.body().string();
        }
    }
}