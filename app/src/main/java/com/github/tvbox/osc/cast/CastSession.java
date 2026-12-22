package com.github.tvbox.osc.cast;

public interface CastSession {
    CastDevice getDevice();
    boolean isUsingPhoneProxy();
    boolean loadMedia(CastMedia media) throws Exception;
    boolean play() throws Exception;
    boolean pause() throws Exception;
    boolean seekTo(long positionMs) throws Exception;
    boolean adjustVolume(int deltaPercent) throws Exception;
    CastPlaybackState queryState() throws Exception;
    void stop() throws Exception;
}