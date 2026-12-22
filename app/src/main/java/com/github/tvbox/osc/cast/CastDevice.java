package com.github.tvbox.osc.cast;

public final class CastDevice {
    public enum Type {
        ZMOVIE,
        DLNA
    }

    public final String id;
    public final String name;
    public final Type type;
    public final String host;
    /** ZMOVIE 模式为 http://ip:9978；DLNA 模式为设备描述根地址 */
    public final String baseUrl;
    /** DLNA AVTransport 控制地址 */
    public final String avTransportUrl;
    /** DLNA RenderingControl 控制地址（可能为空） */
    public final String renderingControlUrl;
    /** DLNA AVTransport serviceType */
    public final String avTransportServiceType;

    public CastDevice(String id, String name, Type type, String host, String baseUrl,
                      String avTransportUrl, String renderingControlUrl, String avTransportServiceType) {
        this.id = id == null ? "" : id;
        this.name = (name == null || name.trim().isEmpty()) ? host : name.trim();
        this.type = type;
        this.host = host == null ? "" : host;
        this.baseUrl = baseUrl == null ? "" : baseUrl;
        this.avTransportUrl = avTransportUrl == null ? "" : avTransportUrl;
        this.renderingControlUrl = renderingControlUrl == null ? "" : renderingControlUrl;
        this.avTransportServiceType = (avTransportServiceType == null || avTransportServiceType.isEmpty())
                ? CastProtocolUtil.AV_TRANSPORT_SERVICE : avTransportServiceType;
    }

    public boolean isZMovie() {
        return type == Type.ZMOVIE;
    }
}