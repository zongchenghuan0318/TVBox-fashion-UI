package com.github.tvbox.osc.cast;

import com.lcstudio.commonsurport.L;
import com.lzy.okgo.OkGo;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 标准 DLNA / UPnP AVTransport + RenderingControl 投屏会话。
 */
public final class DlnaCastSession implements CastSession {
    private static final MediaType XML_MEDIA = MediaType.parse("text/xml; charset=\"utf-8\"");
    private final CastDevice device;
    private final OkHttpClient client;
    private volatile boolean usingPhoneProxy = false;
    private volatile int lastKnownVolume = 50;

    public DlnaCastSession(CastDevice device) {
        this.device = device;
        this.client = OkGo.getInstance().getOkHttpClient().newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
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
        if (CastProtocolUtil.needsPhoneProxyForDlna(media.url, media.headers)) {
            String proxied = CastProxyManager.registerProxyUrl(media.url, media.headers);
            usingPhoneProxy = !proxied.equals(media.url);
            targetUrl = proxied;
        } else {
            CastProxyManager.clearActive();
            usingPhoneProxy = false;
        }

        // 先停止旧会话（忽略部分电视空闲状态返回 701）
        try {
            sendSoap(device.avTransportUrl, device.avTransportServiceType, "Stop",
                    CastProtocolUtil.buildStopSoap(device.avTransportServiceType));
        } catch (Throwable ignored) {
        }

        String setResp = sendSoap(device.avTransportUrl, device.avTransportServiceType, "SetAVTransportURI",
                CastProtocolUtil.buildSetAvTransportUriSoap(device.avTransportServiceType, targetUrl, media.displayTitle()));
        if (setResp == null) return false;

        String playResp = sendSoap(device.avTransportUrl, device.avTransportServiceType, "Play",
                CastProtocolUtil.buildPlaySoap(device.avTransportServiceType));
        if (playResp == null) return false;

        if (media.positionMs > 3000L) {
            try {
                Thread.sleep(600L);
                seekTo(media.positionMs);
            } catch (Throwable ignored) {
            }
        }
        return true;
    }

    @Override
    public boolean play() throws Exception {
        return sendSoap(device.avTransportUrl, device.avTransportServiceType, "Play",
                CastProtocolUtil.buildPlaySoap(device.avTransportServiceType)) != null;
    }

    @Override
    public boolean pause() throws Exception {
        return sendSoap(device.avTransportUrl, device.avTransportServiceType, "Pause",
                CastProtocolUtil.buildPauseSoap(device.avTransportServiceType)) != null;
    }

    @Override
    public boolean seekTo(long positionMs) throws Exception {
        return sendSoap(device.avTransportUrl, device.avTransportServiceType, "Seek",
                CastProtocolUtil.buildSeekSoap(device.avTransportServiceType, positionMs)) != null;
    }

    @Override
    public boolean adjustVolume(int deltaPercent) throws Exception {
        if (device.renderingControlUrl.isEmpty()) return false;
        int current = queryVolume();
        int target = Math.max(0, Math.min(100, current + deltaPercent));
        boolean ok = sendSoap(device.renderingControlUrl, CastProtocolUtil.RENDERING_CONTROL_SERVICE, "SetVolume",
                CastProtocolUtil.buildSetVolumeSoap(target)) != null;
        if (ok) lastKnownVolume = target;
        return ok;
    }

    private int queryVolume() {
        if (device.renderingControlUrl.isEmpty()) return lastKnownVolume;
        try {
            String resp = sendSoap(device.renderingControlUrl, CastProtocolUtil.RENDERING_CONTROL_SERVICE, "GetVolume",
                    CastProtocolUtil.buildGetVolumeSoap());
            String val = CastProtocolUtil.extractXmlTag(resp, "CurrentVolume");
            if (!val.isEmpty()) {
                lastKnownVolume = Math.max(0, Math.min(100, Integer.parseInt(val)));
            }
        } catch (Throwable ignored) {
        }
        return lastKnownVolume;
    }

    @Override
    public CastPlaybackState queryState() throws Exception {
        long posMs = 0L;
        long durMs = 0L;
        boolean playing = false;
        boolean stopped = false;
        String statusText = "已连接";

        String posResp = sendSoap(device.avTransportUrl, device.avTransportServiceType, "GetPositionInfo",
                CastProtocolUtil.buildGetPositionInfoSoap(device.avTransportServiceType));
        if (posResp != null) {
            posMs = CastProtocolUtil.parseDlnaTimeMs(CastProtocolUtil.extractXmlTag(posResp, "RelTime"));
            durMs = CastProtocolUtil.parseDlnaTimeMs(CastProtocolUtil.extractXmlTag(posResp, "TrackDuration"));
        }
        String infoResp = sendSoap(device.avTransportUrl, device.avTransportServiceType, "GetTransportInfo",
                CastProtocolUtil.buildGetTransportInfoSoap(device.avTransportServiceType));
        if (infoResp != null) {
            String state = CastProtocolUtil.extractXmlTag(infoResp, "CurrentTransportState").toUpperCase();
            if ("PLAYING".equals(state)) {
                playing = true;
                statusText = "电视播放中";
            } else if ("PAUSED_PLAYBACK".equals(state)) {
                playing = false;
                statusText = "已暂停";
            } else if ("TRANSITIONING".equals(state)) {
                playing = true;
                statusText = "电视缓冲中…";
            } else if ("STOPPED".equals(state) || "NO_MEDIA_PRESENT".equals(state)) {
                playing = false;
                stopped = true;
                statusText = "已停止";
            }
        }
        return new CastPlaybackState(playing, stopped, posMs, durMs, lastKnownVolume, statusText);
    }

    @Override
    public void stop() throws Exception {
        try {
            sendSoap(device.avTransportUrl, device.avTransportServiceType, "Stop",
                    CastProtocolUtil.buildStopSoap(device.avTransportServiceType));
        } finally {
            if (usingPhoneProxy) {
                CastProxyManager.clearActive();
                usingPhoneProxy = false;
            }
        }
    }

    private String sendSoap(String controlUrl, String serviceType, String action, String xmlBody) throws Exception {
        if (controlUrl == null || controlUrl.isEmpty()) return null;
        Request req = new Request.Builder()
                .url(controlUrl)
                .header("SOAPACTION", "\"" + serviceType + "#" + action + "\"")
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .post(RequestBody.create(XML_MEDIA, xmlBody.getBytes(StandardCharsets.UTF_8)))
                .build();
        try (Response resp = client.newCall(req).execute()) {
            String body = resp.body() == null ? "" : resp.body().string();
            if (!resp.isSuccessful()) {
                L.w("DLNA SOAP " + action + " HTTP " + resp.code() + " url=" + controlUrl);
                return null;
            }
            return body;
        }
    }
}