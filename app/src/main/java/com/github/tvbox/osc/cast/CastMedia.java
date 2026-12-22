package com.github.tvbox.osc.cast;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public final class CastMedia {
    public final String title;
    public final String episodeName;
    public final String url;
    public final Map<String, String> headers;
    public final long positionMs;
    public final long durationMs;

    public CastMedia(String title, String episodeName, String url,
                     Map<String, String> headers, long positionMs, long durationMs) {
        this.title = title == null ? "" : title;
        this.episodeName = episodeName == null ? "" : episodeName;
        this.url = url == null ? "" : url;
        this.headers = headers == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new HashMap<>(headers));
        this.positionMs = Math.max(0L, positionMs);
        this.durationMs = Math.max(0L, durationMs);
    }

    public String displayTitle() {
        if (episodeName.isEmpty()) return title;
        if (title.isEmpty()) return episodeName;
        return title + " · " + episodeName;
    }
}