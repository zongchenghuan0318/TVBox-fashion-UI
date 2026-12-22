package com.github.tvbox.osc.cast;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

import com.github.tvbox.osc.ui.activity.PlayActivity;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * 电视端 Z影视接力投屏接收器：桥接 RemoteServer (/cast/*) 与活跃的 PlayActivity。
 */
public final class CastRemoteReceiver {
    public interface ActivePlayerBridge {
        void onRemoteCastPlay(CastMedia media);
        void onRemoteCastControl(String action, long positionMs, int deltaVolume);
        CastPlaybackState getRemoteCastState();
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<ActivePlayerBridge> activeBridge = new WeakReference<>(null);

    private CastRemoteReceiver() {
    }

    public static void attachPlayer(ActivePlayerBridge bridge) {
        activeBridge = new WeakReference<>(bridge);
    }

    public static void detachPlayer(ActivePlayerBridge bridge) {
        ActivePlayerBridge current = activeBridge.get();
        if (current == bridge) {
            activeBridge = new WeakReference<>(null);
        }
    }

    public static boolean handlePlayRequest(Context context, String jsonBody) {
        if (jsonBody == null || jsonBody.trim().isEmpty()) return false;
        try {
            JsonElement root = JsonParser.parseString(jsonBody);
            if (root == null || !root.isJsonObject()) return false;
            JsonObject obj = root.getAsJsonObject();
            String url = str(obj, "url");
            if (url.isEmpty()) return false;
            String title = str(obj, "title");
            String episodeName = str(obj, "episodeName");
            long positionMs = obj.has("positionMs") ? obj.get("positionMs").getAsLong() : 0L;
            HashMap<String, String> headers = new HashMap<>();
            if (obj.has("headers") && obj.get("headers").isJsonObject()) {
                for (Map.Entry<String, JsonElement> e : obj.getAsJsonObject("headers").entrySet()) {
                    if (e.getValue() != null && e.getValue().isJsonPrimitive()) {
                        headers.put(e.getKey(), e.getValue().getAsString());
                    }
                }
            }
            CastMedia media = new CastMedia(title, episodeName, url, headers, positionMs, 0L);
            MAIN.post(() -> {
                ActivePlayerBridge bridge = activeBridge.get();
                if (bridge != null) {
                    bridge.onRemoteCastPlay(media);
                } else {
                    Intent intent = PlayActivity.createDirectCastIntent(context, media);
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    context.startActivity(intent);
                }
            });
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean handleControlRequest(Context context, String jsonBody) {
        if (jsonBody == null || jsonBody.trim().isEmpty()) return false;
        try {
            JsonElement root = JsonParser.parseString(jsonBody);
            if (root == null || !root.isJsonObject()) return false;
            JsonObject obj = root.getAsJsonObject();
            String action = str(obj, "action");
            if (action.isEmpty()) return false;
            long positionMs = obj.has("positionMs") ? obj.get("positionMs").getAsLong() : 0L;
            int delta = obj.has("delta") ? obj.get("delta").getAsInt() : 0;

            if ("volume".equals(action)) {
                adjustSystemMediaVolume(context, delta);
                return true;
            }
            MAIN.post(() -> {
                ActivePlayerBridge bridge = activeBridge.get();
                if (bridge != null) {
                    bridge.onRemoteCastControl(action, positionMs, delta);
                }
            });
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String buildStatusJson(Context context) {
        JsonObject out = new JsonObject();
        ActivePlayerBridge bridge = activeBridge.get();
        if (bridge != null) {
            CastPlaybackState st = bridge.getRemoteCastState();
            if (st != null) {
                out.addProperty("playing", st.playing);
                out.addProperty("stopped", st.stopped);
                out.addProperty("positionMs", st.positionMs);
                out.addProperty("durationMs", st.durationMs);
                out.addProperty("status", st.statusText);
            } else {
                out.addProperty("playing", false);
                out.addProperty("stopped", true);
                out.addProperty("positionMs", 0L);
                out.addProperty("durationMs", 0L);
                out.addProperty("status", "空闲");
            }
        } else {
            out.addProperty("playing", false);
            out.addProperty("stopped", true);
            out.addProperty("positionMs", 0L);
            out.addProperty("durationMs", 0L);
            out.addProperty("status", "已退出播放");
        }
        out.addProperty("volume", getSystemMediaVolumePercent(context));
        return out.toString();
    }

    private static void adjustSystemMediaVolume(Context context, int deltaPercent) {
        try {
            AudioManager am = (AudioManager) context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (max <= 0) return;
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            int step = Math.max(1, Math.round(max * Math.abs(deltaPercent) / 100f));
            int target = deltaPercent >= 0 ? Math.min(max, cur + step) : Math.max(0, cur - step);
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI);
        } catch (Throwable ignored) {
        }
    }

    private static int getSystemMediaVolumePercent(Context context) {
        try {
            AudioManager am = (AudioManager) context.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return -1;
            int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if (max <= 0) return -1;
            int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            return Math.round(cur * 100f / max);
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static String str(JsonObject obj, String key) {
        JsonElement el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString().trim() : "";
    }
}