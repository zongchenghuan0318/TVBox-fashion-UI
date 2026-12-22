package com.github.tvbox.osc.cast;

public final class CastPlaybackState {
    public final boolean playing;
    public final boolean stopped;
    public final long positionMs;
    public final long durationMs;
    /** 0~100，-1 表示设备未返回音量 */
    public final int volumePercent;
    public final String statusText;

    public CastPlaybackState(boolean playing, boolean stopped, long positionMs,
                             long durationMs, int volumePercent, String statusText) {
        this.playing = playing;
        this.stopped = stopped;
        this.positionMs = Math.max(0L, positionMs);
        this.durationMs = Math.max(0L, durationMs);
        this.volumePercent = volumePercent;
        this.statusText = statusText == null ? "" : statusText;
    }
}