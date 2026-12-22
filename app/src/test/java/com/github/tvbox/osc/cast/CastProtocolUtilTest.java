package com.github.tvbox.osc.cast;

import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CastProtocolUtilTest {
    @Test
    public void roundTripsZMovieAnnounce() {
        String msg = CastProtocolUtil.buildZMovieAnnounce("客厅电视 | 4K", "http://192.168.1.50:9978/");
        CastDevice dev = CastProtocolUtil.parseZMovieAnnounce(msg, "192.168.1.50");
        assertNotNull(dev);
        assertTrue(dev.isZMovie());
        assertEquals("客厅电视   4K", dev.name);
        assertEquals("192.168.1.50", dev.host);
        assertEquals("http://192.168.1.50:9978", dev.baseUrl);
        assertNull(CastProtocolUtil.parseZMovieAnnounce("OTHER|foo", "1.1.1.1"));
    }

    @Test
    public void parsesSsdpHeadersAndDlnaDescriptionXml() {
        String ssdp = "HTTP/1.1 200 OK\r\n"
                + "LOCATION: http://192.168.1.88:49152/description.xml\r\n"
                + "ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n";
        Map<String, String> headers = CastProtocolUtil.parseSsdpHeaders(ssdp);
        assertEquals("http://192.168.1.88:49152/description.xml", headers.get("location"));

        String xml = "<root><device>"
                + "<friendlyName>小米电视 75</friendlyName>"
                + "<UDN>uuid:abc-123</UDN>"
                + "<serviceList>"
                + "<service><serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>"
                + "<controlURL>/upnp/control/AVTransport1</controlURL></service>"
                + "<service><serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>"
                + "<controlURL>upnp/control/RenderingControl1</controlURL></service>"
                + "</serviceList></device></root>";
        CastDevice dev = CastProtocolUtil.parseDlnaDescription("http://192.168.1.88:49152/description.xml", xml);
        assertNotNull(dev);
        assertFalse(dev.isZMovie());
        assertEquals("小米电视 75", dev.name);
        assertEquals("192.168.1.88", dev.host);
        assertEquals("http://192.168.1.88:49152/upnp/control/AVTransport1", dev.avTransportUrl);
        assertEquals("http://192.168.1.88:49152/upnp/control/RenderingControl1", dev.renderingControlUrl);
    }

    @Test
    public void convertsDlnaTimestampsAndBuildsSoap() {
        assertEquals("01:05:09", CastProtocolUtil.formatDlnaTime(3909_500L));
        assertEquals(3909_000L, CastProtocolUtil.parseDlnaTimeMs("01:05:09"));
        assertEquals(65_000L, CastProtocolUtil.parseDlnaTimeMs("00:01:05.320"));
        assertEquals(0L, CastProtocolUtil.parseDlnaTimeMs("NOT_IMPLEMENTED"));

        String soap = CastProtocolUtil.buildSetAvTransportUriSoap(
                CastProtocolUtil.AV_TRANSPORT_SERVICE,
                "https://cdn.example.com/a.m3u8?x=1&y=2",
                "复仇者 & 终局");
        assertTrue(soap.contains("SetAVTransportURI"));
        assertTrue(soap.contains("https://cdn.example.com/a.m3u8?x=1&amp;y=2"));
        assertTrue(soap.contains("复仇者 &amp;amp; 终局"));
    }

    @Test
    public void detectsPhoneProxyNeedAndRewritesM3u8() {
        assertFalse(CastProtocolUtil.needsPhoneProxyForDlna("https://cdn.example.com/v.mp4", Collections.emptyMap()));
        assertTrue(CastProtocolUtil.needsPhoneProxyForDlna("http://127.0.0.1:9978/proxy?do=x", null));
        Map<String, String> hdr = new HashMap<>();
        hdr.put("Referer", "https://example.com/");
        assertTrue(CastProtocolUtil.needsPhoneProxyForDlna("https://cdn.example.com/v.m3u8", hdr));

        String m3u8 = "#EXTM3U\n"
                + "#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\"\n"
                + "#EXTINF:5.0,\n"
                + "seg001.ts\n"
                + "https://other.cdn.com/seg002.ts\n";
        String rewritten = CastProtocolUtil.rewriteM3u8ForProxy(
                m3u8,
                "https://cdn.example.com/hls/index.m3u8",
                "http://192.168.1.10:9978/cast/stream",
                "tok1");
        assertTrue(rewritten.contains("URI=\"http://192.168.1.10:9978/cast/stream?token=tok1&url=https%3A%2F%2Fcdn.example.com%2Fhls%2Fkey.bin\""));
        assertTrue(rewritten.contains("http://192.168.1.10:9978/cast/stream?token=tok1&url=https%3A%2F%2Fcdn.example.com%2Fhls%2Fseg001.ts"));
        assertTrue(rewritten.contains("http://192.168.1.10:9978/cast/stream?token=tok1&url=https%3A%2F%2Fother.cdn.com%2Fseg002.ts"));
    }
}