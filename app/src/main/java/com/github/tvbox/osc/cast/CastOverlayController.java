package com.github.tvbox.osc.cast;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.github.tvbox.osc.ui.dialog.CastDeviceDialog;
import com.github.tvbox.osc.util.AppExecutors;
import com.lcstudio.commonsurport.L;
import com.studio.osc.R;

/**
 * 点播播放页投屏控制层协调器：管理设备选择、双模会话、定时进度同步、切集推送与退出本地续播。
 */
public final class CastOverlayController {
    public interface Host {
        CastMedia buildCurrentCastMedia();
        void pauseLocalPlaybackForCast();
        void resumeLocalPlaybackAfterCast(long positionMs);
        void requestPreviousEpisodeForCast();
        void requestNextEpisodeForCast();
    }

    private static final long POLL_INTERVAL_MS = 1500L;
    private final Activity activity;
    private final Host host;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final View rootOverlay;
    private final TextView tvModeBadge;
    private final TextView tvDeviceLabel;
    private final TextView tvMediaTitle;
    private final TextView tvStatusText;
    private final TextView tvProxyNotice;
    private final TextView tvCurrTime;
    private final TextView tvTotalTime;
    private final SeekBar seekBar;
    private final TextView btnPlayPause;

    private volatile CastSession activeSession;
    private CastDeviceDialog deviceDialog;
    private boolean userSeeking = false;
    private boolean remotePlaying = true;
    private long lastKnownPositionMs = 0L;
    private long lastKnownDurationMs = 0L;
    private int sessionGeneration = 0;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            final CastSession session = activeSession;
            final int gen = sessionGeneration;
            if (session == null || activity.isFinishing() || activity.isDestroyed()) return;
            AppExecutors.io().execute(() -> {
                try {
                    CastPlaybackState st = session.queryState();
                    mainHandler.post(() -> {
                        if (gen != sessionGeneration || activeSession != session) return;
                        if (st != null) {
                            applyRemoteState(st);
                        }
                        mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
                    });
                } catch (Throwable ignored) {
                    mainHandler.post(() -> {
                        if (gen == sessionGeneration && activeSession == session) {
                            mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS * 2);
                        }
                    });
                }
            });
        }
    };

    public CastOverlayController(Activity activity, View rootView, Host host) {
        this.activity = activity;
        this.host = host;
        this.rootOverlay = rootView.findViewById(R.id.cast_control_overlay);
        this.tvModeBadge = rootView.findViewById(R.id.cast_mode_badge);
        this.tvDeviceLabel = rootView.findViewById(R.id.cast_device_label);
        this.tvMediaTitle = rootView.findViewById(R.id.cast_media_title);
        this.tvStatusText = rootView.findViewById(R.id.cast_status_text);
        this.tvProxyNotice = rootView.findViewById(R.id.cast_proxy_notice);
        this.tvCurrTime = rootView.findViewById(R.id.cast_curr_time);
        this.tvTotalTime = rootView.findViewById(R.id.cast_total_time);
        this.seekBar = rootView.findViewById(R.id.cast_seek_bar);
        this.btnPlayPause = rootView.findViewById(R.id.cast_btn_play_pause);

        bindActions(rootView);
    }

    private void bindActions(View rootView) {
        View btnSwitch = rootView.findViewById(R.id.cast_btn_switch);
        if (btnSwitch != null) btnSwitch.setOnClickListener(v -> openDevicePicker());

        View btnExit = rootView.findViewById(R.id.cast_btn_exit);
        if (btnExit != null) btnExit.setOnClickListener(v -> exitCast(true));

        View btnPrev = rootView.findViewById(R.id.cast_btn_prev);
        if (btnPrev != null) btnPrev.setOnClickListener(v -> {
            if (tvStatusText != null) tvStatusText.setText("正在切换上一集…");
            host.requestPreviousEpisodeForCast();
        });

        View btnNext = rootView.findViewById(R.id.cast_btn_next);
        if (btnNext != null) btnNext.setOnClickListener(v -> {
            if (tvStatusText != null) tvStatusText.setText("正在切换下一集…");
            host.requestNextEpisodeForCast();
        });

        if (btnPlayPause != null) {
            btnPlayPause.setOnClickListener(v -> togglePlayPause());
        }

        View btnVolDown = rootView.findViewById(R.id.cast_btn_vol_down);
        if (btnVolDown != null) btnVolDown.setOnClickListener(v -> adjustVolume(-8));

        View btnVolUp = rootView.findViewById(R.id.cast_btn_vol_up);
        if (btnVolUp != null) btnVolUp.setOnClickListener(v -> adjustVolume(8));

        if (seekBar != null) {
            seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                    if (fromUser && lastKnownDurationMs > 0) {
                        long previewMs = Math.round(lastKnownDurationMs * (progress / 1000.0));
                        if (tvCurrTime != null) tvCurrTime.setText(formatShortTime(previewMs));
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar sb) {
                    userSeeking = true;
                }

                @Override
                public void onStopTrackingTouch(SeekBar sb) {
                    userSeeking = false;
                    if (lastKnownDurationMs > 0) {
                        long targetMs = Math.round(lastKnownDurationMs * (sb.getProgress() / 1000.0));
                        seekTo(targetMs);
                    }
                }
            });
        }
    }

    public boolean isCasting() {
        return activeSession != null && rootOverlay != null && rootOverlay.getVisibility() == View.VISIBLE;
    }

    public void openDevicePicker() {
        CastMedia media = host.buildCurrentCastMedia();
        if (media == null || media.url.isEmpty()) {
            Toast.makeText(activity, "影片尚未加载完成，请稍候再投屏", Toast.LENGTH_SHORT).show();
            return;
        }
        dismissDialog();
        deviceDialog = new CastDeviceDialog(activity, device -> connectAndCast(device, host.buildCurrentCastMedia()));
        deviceDialog.show();
    }

    public void pushNewEpisode(CastMedia media) {
        final CastSession session = activeSession;
        if (session == null || media == null || media.url.isEmpty()) return;
        final int gen = sessionGeneration;
        if (tvMediaTitle != null) tvMediaTitle.setText(media.displayTitle());
        if (tvStatusText != null) tvStatusText.setText("正在推送剧集到电视…");
        lastKnownPositionMs = media.positionMs;
        lastKnownDurationMs = media.durationMs;
        updateTimeViews(lastKnownPositionMs, lastKnownDurationMs);
        AppExecutors.io().execute(() -> {
            boolean ok = false;
            try {
                ok = session.loadMedia(media);
            } catch (Throwable th) {
                L.w("Cast pushNewEpisode failed: " + th.getMessage());
            }
            final boolean success = ok;
            mainHandler.post(() -> {
                if (gen != sessionGeneration || activeSession != session) return;
                if (tvProxyNotice != null) {
                    tvProxyNotice.setVisibility(session.isUsingPhoneProxy() ? View.VISIBLE : View.GONE);
                }
                if (success) {
                    remotePlaying = true;
                    updatePlayPauseText();
                    if (tvStatusText != null) tvStatusText.setText("电视播放中");
                } else {
                    if (tvStatusText != null) tvStatusText.setText("推送失败，请重试或切换设备");
                    Toast.makeText(activity, "投屏推送失败", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void connectAndCast(CastDevice device, CastMedia media) {
        if (device == null || media == null || media.url.isEmpty()) return;
        // 停止旧会话（若切换设备）
        stopSessionQuietly(activeSession);
        sessionGeneration++;
        final int gen = sessionGeneration;
        final CastSession session = device.isZMovie()
                ? new ZMovieCastSession(device)
                : new DlnaCastSession(device);
        activeSession = session;

        host.pauseLocalPlaybackForCast();
        showOverlay(device, media);

        AppExecutors.io().execute(() -> {
            boolean ok = false;
            String errMsg = null;
            try {
                ok = session.loadMedia(media);
            } catch (Throwable th) {
                errMsg = th.getMessage();
                L.w("Cast connectAndCast failed: " + errMsg);
            }
            final boolean success = ok;
            final String err = errMsg;
            mainHandler.post(() -> {
                if (gen != sessionGeneration || activeSession != session) return;
                if (tvProxyNotice != null) {
                    tvProxyNotice.setVisibility(session.isUsingPhoneProxy() ? View.VISIBLE : View.GONE);
                }
                if (success) {
                    remotePlaying = true;
                    updatePlayPauseText();
                    if (tvStatusText != null) tvStatusText.setText("已投屏 · 电视播放中");
                    mainHandler.removeCallbacks(pollRunnable);
                    mainHandler.postDelayed(pollRunnable, 1200L);
                } else {
                    if (tvStatusText != null) {
                        tvStatusText.setText("连接或推送失败" + (err == null ? "" : "：" + err));
                    }
                    Toast.makeText(activity, "投屏失败，请检查设备状态或切换设备", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private void showOverlay(CastDevice device, CastMedia media) {
        if (rootOverlay == null) return;
        rootOverlay.setVisibility(View.VISIBLE);
        if (tvModeBadge != null) {
            tvModeBadge.setText(device.isZMovie() ? "Z影视接力" : "DLNA 投屏");
        }
        if (tvDeviceLabel != null) {
            tvDeviceLabel.setText(device.name + " (" + device.host + ")");
        }
        if (tvMediaTitle != null) {
            tvMediaTitle.setText(media.displayTitle());
        }
        if (tvStatusText != null) {
            tvStatusText.setText("正在推送到 " + device.name + "…");
        }
        if (tvProxyNotice != null) {
            tvProxyNotice.setVisibility(View.GONE);
        }
        lastKnownPositionMs = media.positionMs;
        lastKnownDurationMs = media.durationMs;
        updateTimeViews(lastKnownPositionMs, lastKnownDurationMs);
        remotePlaying = true;
        updatePlayPauseText();
        if (btnPlayPause != null) btnPlayPause.requestFocus();
    }

    private void togglePlayPause() {
        final CastSession session = activeSession;
        if (session == null) return;
        final boolean targetPlay = !remotePlaying;
        AppExecutors.io().execute(() -> {
            try {
                boolean ok = targetPlay ? session.play() : session.pause();
                if (ok) {
                    mainHandler.post(() -> {
                        remotePlaying = targetPlay;
                        updatePlayPauseText();
                        if (tvStatusText != null) tvStatusText.setText(targetPlay ? "电视播放中" : "已暂停");
                    });
                }
            } catch (Throwable ignored) {
            }
        });
    }

    private void seekTo(long targetMs) {
        final CastSession session = activeSession;
        if (session == null) return;
        lastKnownPositionMs = targetMs;
        updateTimeViews(lastKnownPositionMs, lastKnownDurationMs);
        AppExecutors.io().execute(() -> {
            try {
                session.seekTo(targetMs);
            } catch (Throwable ignored) {
            }
        });
    }

    private void adjustVolume(int deltaPercent) {
        final CastSession session = activeSession;
        if (session == null) return;
        AppExecutors.io().execute(() -> {
            try {
                boolean ok = session.adjustVolume(deltaPercent);
                mainHandler.post(() -> {
                    if (!ok) {
                        Toast.makeText(activity, "当前设备不支持远程调音", Toast.LENGTH_SHORT).show();
                    } else if (tvStatusText != null) {
                        tvStatusText.setText(deltaPercent > 0 ? "已调大电视音量" : "已调小电视音量");
                    }
                });
            } catch (Throwable ignored) {
            }
        });
    }

    private void applyRemoteState(CastPlaybackState st) {
        remotePlaying = st.playing;
        updatePlayPauseText();
        if (st.durationMs > 0) lastKnownDurationMs = st.durationMs;
        if (st.positionMs > 0) lastKnownPositionMs = st.positionMs;
        if (!userSeeking) {
            updateTimeViews(lastKnownPositionMs, lastKnownDurationMs);
        }
        if (tvStatusText != null && !st.statusText.isEmpty()) {
            tvStatusText.setText(st.statusText);
        }
    }

    private void updatePlayPauseText() {
        if (btnPlayPause != null) {
            btnPlayPause.setText(remotePlaying ? "暂停" : "播放");
        }
    }

    private void updateTimeViews(long posMs, long durMs) {
        if (tvCurrTime != null) tvCurrTime.setText(formatShortTime(posMs));
        if (tvTotalTime != null) tvTotalTime.setText(durMs > 0 ? formatShortTime(durMs) : "--:--");
        if (seekBar != null && durMs > 0) {
            int progress = (int) Math.max(0L, Math.min(1000L, Math.round(posMs * 1000.0 / durMs)));
            seekBar.setProgress(progress);
        }
    }

    public void exitCast(boolean resumeLocal) {
        mainHandler.removeCallbacks(pollRunnable);
        sessionGeneration++;
        final CastSession session = activeSession;
        activeSession = null;
        final long resumePos = lastKnownPositionMs;
        if (rootOverlay != null) rootOverlay.setVisibility(View.GONE);
        stopSessionQuietly(session);
        if (resumeLocal) {
            host.resumeLocalPlaybackAfterCast(resumePos);
        }
    }

    public void release() {
        dismissDialog();
        exitCast(false);
    }

    private void dismissDialog() {
        if (deviceDialog != null) {
            try {
                if (deviceDialog.isShowing()) deviceDialog.dismiss();
            } catch (Throwable ignored) {
            }
            deviceDialog = null;
        }
    }

    private static void stopSessionQuietly(CastSession session) {
        if (session == null) return;
        AppExecutors.io().execute(() -> {
            try {
                session.stop();
            } catch (Throwable ignored) {
            }
        });
    }

    private static String formatShortTime(long ms) {
        long sec = Math.max(0L, ms) / 1000L;
        long h = sec / 3600L;
        long m = (sec % 3600L) / 60L;
        long s = sec % 60L;
        if (h > 0) {
            return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, s);
        }
        return String.format(java.util.Locale.US, "%02d:%02d", m, s);
    }
}