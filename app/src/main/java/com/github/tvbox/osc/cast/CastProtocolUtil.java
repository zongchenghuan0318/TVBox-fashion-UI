package com.github.tvbox.osc.cast;

import java.net.URI;
import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 Java 投屏协议工具：SSDP 解析、UPnP 设备描述解析、DLNA SOAP 编解码、M3U8 代理重写、Z影视 UDP 发现协议。
 */
public final class CastProtocolUtil {
    public static final String AV_TRANSPORT_SERVICE = "urn:schemas-upnp-org:service:AVTransport:1";
    public static final String RENDERING_CONTROL_SERVICE = "urn:schemas-upnp-org:service:RenderingControl:1";
    public static final int ZMOVIE_DISCOVERY_PORT = 9979;
    public static final String ZMOVIE_DISCOVER_MAGIC = "ZMOVIE_CAST_DISCOVER_V1";
    public static final String ZMOVIE_ANNOUNCE_PREFIX = "ZMOVIE_CAST_HERE_V1|";

    private static final Pattern SERVICE_BLOCK = Pattern.compile("<service\\b[^>]*>(.*?)</service>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern M3U8_URI_ATTR = Pattern.compile("URI=\"([^\"]+)\"");

    private CastProtocolUtil() {
    }

    public static String buildZMovieAnnounce(String deviceName, String serverBaseUrl) {
        String safeName = (deviceName == null ? "Z影视" : deviceName).replace("|", " ").replace("\n", " ").trim();
        if (safeName.isEmpty()) safeName = "Z影视";
        String safeUrl = serverBaseUrl == null ? "" : serverBaseUrl.trim();
        return ZMOVIE_ANNOUNCE_PREFIX + safeName + "|" + safeUrl;
    }

    public static CastDevice parseZMovieAnnounce(String payload, String senderHost) {
        if (payload == null || !payload.startsWith(ZMOVIE_ANNOUNCE_PREFIX)) return null;
        String rest = payload.substring(ZMOVIE_ANNOUNCE_PREFIX.length());
        int sep = rest.indexOf('|');
        if (sep < 0) return null;
        String name = rest.substring(0, sep).trim();
        String baseUrl = rest.substring(sep + 1).trim();
        if (baseUrl.isEmpty()) return null;
        if (baseUrl.endsWith("/")) baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        String host = extractHost(baseUrl);
        if (host.isEmpty()) host = senderHost == null ? "" : senderHost;
        String displayName = name.isEmpty() ? ("Z影视 (" + host + ")") : name;
        return new CastDevice("zmovie:" + host + ":" + baseUrl, displayName,
                CastDevice.Type.ZMOVIE, host, baseUrl, "", "", "");
    }

    public static String buildSsdpSearchPacket() {
        return "M-SEARCH * HTTP/1.1\r\n"
                + "HOST: 239.255.255.250:1900\r\n"
                + "MAN: \"ssdp:discover\"\r\n"
                + "MX: 2\r\n"
                + "ST: " + AV_TRANSPORT_SERVICE + "\r\n"
                + "USER-AGENT: ZMovie/1.0 UPnP/1.1\r\n\r\n";
    }

    public static Map<String, String> parseSsdpHeaders(String packet) {
        Map<String, String> headers = new HashMap<>();
        if (packet == null || packet.isEmpty()) return headers;
        String[] lines = packet.split("\\r?\\n");
        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) continue;
            String k = lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String v = lines[i].substring(colon + 1).trim();
            headers.put(k, v);
        }
        return headers;
    }

    public static CastDevice parseDlnaDescription(String locationUrl, String xml) {
        if (locationUrl == null || locationUrl.trim().isEmpty() || xml == null || xml.isEmpty()) {
            return null;
        }
        String friendlyName = extractXmlTag(xml, "friendlyName");
        String udn = extractXmlTag(xml, "UDN");
        String urlBase = extractXmlTag(xml, "URLBase");
        String resolveBase = !urlBase.isEmpty() ? urlBase : locationUrl;

        String avControl = "";
        String avServiceType = AV_TRANSPORT_SERVICE;
        String rcControl = "";

        Matcher m = SERVICE_BLOCK.matcher(xml);
        while (m.find()) {
            String block = m.group(1);
            String serviceType = extractXmlTag(block, "serviceType");
            String controlUrl = extractXmlTag(block, "controlURL");
            if (serviceType.isEmpty() || controlUrl.isEmpty()) continue;
            if (serviceType.contains("AVTransport")) {
                avControl = resolveUrl(resolveBase, controlUrl);
                avServiceType = serviceType;
            } else if (serviceType.contains("RenderingControl")) {
                rcControl = resolveUrl(resolveBase, controlUrl);
            }
        }
        if (avControl.isEmpty()) return null;
        String host = extractHost(locationUrl);
        String id = udn.isEmpty() ? ("dlna:" + avControl) : ("dlna:" + udn);
        return new CastDevice(id, friendlyName.isEmpty() ? ("DLNA 设备 (" + host + ")") : friendlyName,
                CastDevice.Type.DLNA, host, locationUrl, avControl, rcControl, avServiceType);
    }

    public static String resolveUrl(String baseUrl, String relativeOrAbsolute) {
        if (relativeOrAbsolute == null) return "";
        String trimmed = relativeOrAbsolute.trim();
        if (trimmed.isEmpty()) return "";
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed;
        try {
            return URI.create(baseUrl).resolve(trimmed).toString();
        } catch (Throwable ignored) {
            if (baseUrl.endsWith("/") && trimmed.startsWith("/")) {
                return baseUrl + trimmed.substring(1);
            }
            if (!baseUrl.endsWith("/") && !trimmed.startsWith("/")) {
                return baseUrl + "/" + trimmed;
            }
            return baseUrl + trimmed;
        }
    }

    public static String extractHost(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : host;
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static String extractXmlTag(String xml, String tagName) {
        if (xml == null || tagName == null || tagName.isEmpty()) return "";
        Pattern p = Pattern.compile("<(?:[A-Za-z0-9_\\-]+:)?" + Pattern.quote(tagName)
                + "\\b[^>]*>(.*?)</(?:[A-Za-z0-9_\\-]+:)?" + Pattern.quote(tagName) + ">",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
        Matcher m = p.matcher(xml);
        if (!m.find()) return "";
        return unescapeXml(m.group(1).trim());
    }

    public static String escapeXml(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    public static String unescapeXml(String text) {
        if (text == null) return "";
        return text.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&amp;", "&");
    }

    public static String buildSetAvTransportUriSoap(String serviceType, String mediaUrl, String title) {
        String st = (serviceType == null || serviceType.isEmpty()) ? AV_TRANSPORT_SERVICE : serviceType;
        String safeTitle = escapeXml(title == null || title.isEmpty() ? "Z影视投屏" : title);
        String safeUrl = escapeXml(mediaUrl);
        String didl = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" "
                + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
                + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"0\" parentID=\"-1\" restricted=\"1\">"
                + "<dc:title>" + safeTitle + "</dc:title>"
                + "<upnp:class>object.item.videoItem</upnp:class>"
                + "<res protocolInfo=\"http-get:*:video/*:*\">" + safeUrl + "</res>"
                + "</item></DIDL-Lite>";
        return wrapSoap(st, "SetAVTransportURI",
                "<InstanceID>0</InstanceID>"
                        + "<CurrentURI>" + safeUrl + "</CurrentURI>"
                        + "<CurrentURIMetaData>" + escapeXml(didl) + "</CurrentURIMetaData>");
    }

    public static String buildPlaySoap(String serviceType) {
        return wrapSoap(serviceType, "Play", "<InstanceID>0</InstanceID><Speed>1</Speed>");
    }

    public static String buildPauseSoap(String serviceType) {
        return wrapSoap(serviceType, "Pause", "<InstanceID>0</InstanceID>");
    }

    public static String buildStopSoap(String serviceType) {
        return wrapSoap(serviceType, "Stop", "<InstanceID>0</InstanceID>");
    }

    public static String buildSeekSoap(String serviceType, long positionMs) {
        return wrapSoap(serviceType, "Seek",
                "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>" + formatDlnaTime(positionMs) + "</Target>");
    }

    public static String buildGetPositionInfoSoap(String serviceType) {
        return wrapSoap(serviceType, "GetPositionInfo", "<InstanceID>0</InstanceID>");
    }

    public static String buildGetTransportInfoSoap(String serviceType) {
        return wrapSoap(serviceType, "GetTransportInfo", "<InstanceID>0</InstanceID>");
    }

    public static String buildGetVolumeSoap() {
        return wrapSoap(RENDERING_CONTROL_SERVICE, "GetVolume",
                "<InstanceID>0</InstanceID><Channel>Master</Channel>");
    }

    public static String buildSetVolumeSoap(int volumePercent) {
        int clamped = Math.max(0, Math.min(100, volumePercent));
        return wrapSoap(RENDERING_CONTROL_SERVICE, "SetVolume",
                "<InstanceID>0</InstanceID><Channel>Master</Channel><DesiredVolume>" + clamped + "</DesiredVolume>");
    }

    private static String wrapSoap(String serviceType, String action, String bodyInner) {
        String st = (serviceType == null || serviceType.isEmpty()) ? AV_TRANSPORT_SERVICE : serviceType;
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" "
                + "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\">"
                + "<s:Body><u:" + action + " xmlns:u=\"" + st + "\">"
                + bodyInner
                + "</u:" + action + "></s:Body></s:Envelope>";
    }

    public static String formatDlnaTime(long ms) {
        long totalSec = Math.max(0L, ms) / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
    }

    public static long parseDlnaTimeMs(String hhmmss) {
        if (hhmmss == null) return 0L;
        String trimmed = hhmmss.trim();
        if (trimmed.isEmpty() || "NOT_IMPLEMENTED".equalsIgnoreCase(trimmed)) return 0L;
        int dot = trimmed.indexOf('.');
        if (dot > 0) trimmed = trimmed.substring(0, dot);
        String[] parts = trimmed.split(":");
        if (parts.length != 3) return 0L;
        try {
            long h = Long.parseLong(parts[0]);
            long m = Long.parseLong(parts[1]);
            long s = Long.parseLong(parts[2]);
            return Math.max(0L, (h * 3600L + m * 60L + s) * 1000L);
        } catch (NumberFormatException ignored) {
            return 0L;
        }
    }

    /**
     * 判断给 DLNA 电视推送时是否需要走手机端局域网中转代理：
     * 1) 地址指向 127.0.0.1 / localhost（本地爬虫/网盘代理）
     * 2) 携带自定义防盗链请求头（Referer / Cookie / Authorization / User-Agent 等）
     */
    public static boolean needsPhoneProxyForDlna(String url, Map<String, String> headers) {
        if (url != null) {
            String lower = url.toLowerCase(Locale.ROOT);
            if (lower.contains("://127.0.0.1") || lower.contains("://localhost")) {
                return true;
            }
        }
        if (headers != null && !headers.isEmpty()) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || entry.getValue().trim().isEmpty()) {
                    continue;
                }
                return true;
            }
        }
        return false;
    }

    /**
     * 重写 M3U8 文本中的分片、子列表与 EXT-X-KEY URI，使其继续走手机代理并透传原始请求头。
     */
    public static String rewriteM3u8ForProxy(String m3u8Content, String upstreamUrl,
                                             String proxyEndpointBase, String token) {
        if (m3u8Content == null || m3u8Content.isEmpty()) return "";
        String[] lines = m3u8Content.split("\\r?\\n");
        StringBuilder out = new StringBuilder(m3u8Content.length() + 512);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                out.append('\n');
                continue;
            }
            if (trimmed.startsWith("#")) {
                if (trimmed.contains("URI=\"")) {
                    Matcher m = M3U8_URI_ATTR.matcher(line);
                    StringBuffer sb = new StringBuffer();
                    while (m.find()) {
                        String rawUri = m.group(1);
                        String resolved = resolveUrl(upstreamUrl, rawUri);
                        String proxied = buildProxyStreamUrl(proxyEndpointBase, token, resolved);
                        m.appendReplacement(sb, Matcher.quoteReplacement("URI=\"" + proxied + "\""));
                    }
                    m.appendTail(sb);
                    out.append(sb).append('\n');
                } else {
                    out.append(line).append('\n');
                }
            } else {
                String resolved = resolveUrl(upstreamUrl, trimmed);
                out.append(buildProxyStreamUrl(proxyEndpointBase, token, resolved)).append('\n');
            }
        }
        return out.toString();
    }

    public static String buildProxyStreamUrl(String proxyEndpointBase, String token, String targetUrl) {
        try {
            return proxyEndpointBase + "?token=" + URLEncoder.encode(token, "UTF-8")
                    + "&url=" + URLEncoder.encode(targetUrl, "UTF-8");
        } catch (Exception e) {
            return proxyEndpointBase + "?token=" + token + "&url=" + targetUrl;
        }
    }
}