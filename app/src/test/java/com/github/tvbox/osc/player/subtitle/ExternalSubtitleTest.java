package com.github.tvbox.osc.player.subtitle;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class ExternalSubtitleTest {
    private static void invalid(String source) {
        try {
            ExternalSubtitle.parse(source, "invalid.srt");
        } catch (IllegalArgumentException expected) {
            return;
        }
        fail("Accepted invalid subtitle: " + source);
    }

    @Test
    public void parsesSrtOverlapAndBoundaries() {
        ExternalSubtitle srt = ExternalSubtitle.parse(
                "1\n00:00:01,000 --> 00:00:03,000\n甲\n\n"
                        + "2\n00:00:02,000 --> 00:00:04,000\n乙", "sample.srt");
        assertEquals("", srt.textAt(999));
        assertEquals("甲", srt.textAt(1000));
        assertEquals("甲\n乙", srt.textAt(2500));
        assertEquals("乙", srt.textAt(3000));
        assertEquals("", srt.textAt(4000));
        assertEquals("", srt.textAt(-1));
    }

    @Test
    public void parsesVttAndAssFormatting() {
        ExternalSubtitle vtt = ExternalSubtitle.parse(
                "WEBVTT\n\nNOTE ignored\n00:01.000 --> 00:02.000\nnot a cue\n\n"
                        + "cue-id\n00:01.000 --> 00:02.000 align:center\n"
                        + "<v Speaker><b>Hello &amp; world</b>\n", "sample.vtt");
        assertEquals("Hello & world", vtt.textAt(1500));

        ExternalSubtitle ass = ExternalSubtitle.parse(
                "[Script Info]\nTitle: sample\n[Events]\n"
                        + "Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
                        + "Dialogue: 0,0:00:01.00,0:00:02.50,Default,,0,0,0,,{\\b1}Hello\\Nworld, too",
                "sample.ass");
        assertEquals("Hello\nworld, too", ass.textAt(2499));
        assertEquals("", ass.textAt(2500));
    }

    @Test
    public void rejectsInvalidSubtitles() {
        invalid("");
        invalid("<html>not subtitles</html>");
        invalid("00:00:03,000 --> 00:00:02,000\ninvalid range");
        invalid("00:80:00,000 --> 00:81:00,000\ninvalid minutes");
        invalid("00:00:01 --> 00:00:02\ninvalid precision");
    }
}