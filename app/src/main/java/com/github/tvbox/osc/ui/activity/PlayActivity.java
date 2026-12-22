package com.github.tvbox.osc.ui.activity;

import android.annotation.TargetApi;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.net.http.SslError;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ConsoleMessage;
import android.webkit.JsPromptResult;
import android.webkit.JsResult;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.github.tvbox.osc.api.ApiConfig;
import com.github.tvbox.osc.cast.CastMedia;
import com.github.tvbox.osc.cast.CastOverlayController;
import com.github.tvbox.osc.cast.CastPlaybackState;
import com.github.tvbox.osc.cast.CastRemoteReceiver;
import com.github.tvbox.osc.base.BaseActivity;
import com.github.tvbox.osc.bean.ParseBean;
import com.github.tvbox.osc.bean.PlayBean;
import com.github.tvbox.osc.bean.SiteBean;
import com.github.tvbox.osc.bean.VodInfo;
import com.github.tvbox.osc.cache.CacheManager;
import com.github.tvbox.osc.cache.RoomDataManger;
import com.github.tvbox.osc.event.RefreshEvent;
import com.github.tvbox.osc.player.controller.VodController;
import com.github.tvbox.osc.player.PlaybackOptionsManager;
import com.github.tvbox.osc.player.thirdparty.MXPlayer;
import com.github.tvbox.osc.player.thirdparty.ReexPlayer;
import com.github.tvbox.osc.util.AdBlocker;
import com.github.tvbox.osc.util.DefaultConfig;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.MD5;
import com.github.tvbox.osc.util.PlayerHelper;
import com.github.tvbox.osc.viewmodel.SourceViewModel;
import com.google.gson.Gson;
import com.lcstudio.commonsurport.L;
import com.lcstudio.commonsurport.util.NullUtil;
import com.lcstudio.commonsurport.util.StringUtil;
import com.lzy.okgo.OkGo;
import com.lzy.okgo.callback.AbsCallback;
import com.lzy.okgo.model.Response;
import com.orhanobut.hawk.Hawk;
import com.studio.osc.R;

import org.greenrobot.eventbus.EventBus;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import androidx.annotation.NonNull;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModelProvider;
import me.jessyan.autosize.AutoSize;
import xyz.doikki.videoplayer.player.ProgressManager;
import xyz.doikki.videoplayer.player.VideoView;
import xyz.doikki.videoplayer.util.PrintUtil;

public class PlayActivity extends BaseActivity implements View.OnClickListener, CastRemoteReceiver.ActivePlayerBridge {
    private VideoView mVideoView;
    private TextView mTimeTV;
    private TextView mPlayLoadTipTV;
    private TextView mMovieNameTV;
    private TextView mAdTipTV;
    /** 播放中自动收起顶部节目介绍/时间与右下角提示的倒计时 */
    private final Runnable mHideOverlaysRunnable = new Runnable() {
        @Override
        public void run() {
            if (mController == null || !mController.isBottomVisible()) setOverlaysVisible(false);
        }
    };
    private ImageView mPlayErrImg;
    private View mPlayErrActions;
    private TextView mPlayErrRetryBtn;
    private TextView mPlayErrSwitchBtn;
    private ProgressBar mPlayLoadingPb;
    private VodController mController;
    private PlaybackOptionsManager mPlaybackOptions;
    private SourceViewModel sourceViewModel;
    private String parseFlagStr;
    private String mWebUrl;
    private Map<String, Boolean> loadedUrlsMap = new HashMap<>();
    private boolean m_bLoadFound = false;
    private ExecutorService mExecutorService;
    private VodInfo mVodInfo;
    private String mSourceKeyStr;
    private JSONObject mVodPlayerCfgJsonObject;
    private SiteBean mSiteBean;
    private int autoRetryCount = 0;
    /** 本片是否已经尝试过 Exo 失败后回退 IJK，避免同一部片来回抖动 */
    private boolean kernelFallbackTried = false;
    /** 内核回退重播时直接续播，不再弹“从头开始”提示 */
    private boolean autoResumeWithoutPrompt = false;
    private Handler mHandler;
    private PlayBean mPlayBean;
    private String mLegacyProgressKey;
    /** 本次实际播放地址：旧版本以播放 URL 作为进度 key，用它兜底读取老进度 */
    private static final String EXTRA_CAST_DIRECT = "cast_direct";
    private static final String EXTRA_CAST_TITLE = "cast_title";
    private static final String EXTRA_CAST_EPISODE = "cast_episode";
    private static final String EXTRA_CAST_URL = "cast_url";
    private static final String EXTRA_CAST_HEADERS = "cast_headers";
    private static final String EXTRA_CAST_POSITION = "cast_position";

    private String mCurrentPlayUrl;
    private HashMap<String, String> mCurrentPlayHeaders;
    private CastOverlayController mCastOverlay;
    private boolean mDirectCastMode = false;
    private long mPendingCastSeekMs = 0L;

    public static Intent createDirectCastIntent(Context context, CastMedia media) {
        Intent intent = new Intent(context, PlayActivity.class);
        intent.putExtra(EXTRA_CAST_DIRECT, true);
        intent.putExtra(EXTRA_CAST_TITLE, media.title);
        intent.putExtra(EXTRA_CAST_EPISODE, media.episodeName);
        intent.putExtra(EXTRA_CAST_URL, media.url);
        intent.putExtra(EXTRA_CAST_POSITION, media.positionMs);
        if (!media.headers.isEmpty()) {
            intent.putExtra(EXTRA_CAST_HEADERS, new HashMap<>(media.headers));
        }
        return intent;
    }
    private String mResumeKey;
    private String mResumeNameKey;
    private String mResumeIndexKey;
    /** 刚看完并已切到下一集的那一集的 key：切集过程中不再回写它的进度，避免把片尾位置写回去 */
    private String mFinishedProgressKey;
    private long mResumePosition;
    private long mPendingSeekVerifyMs;
    private int mSeekVerifyRetries;
    private long mResumeDisplayPositionMs;
    private boolean mHasSavedResumePosition;
    private boolean mResumePromptShown;
    private View mResumeRestartHint;
    private TextView mResumeHintLabel;
    private TextView mResumeContinueBtn;
    private TextView mResumeRestartBtn;
    private boolean mResumeHintPending;
    private long mResumeHintDeadline;
    private int mResumeHintConsumedKey = KeyEvent.KEYCODE_UNKNOWN;
    private long lastBackPressedMs;
    private static final long BACK_EXIT_INTERVAL_MS = 1500L;
    private final Runnable mResumeHintTick = this::refreshResumeHintCountdown;
    private final Runnable mVerifyResumeSeek = this::verifyResumeSeekLanded;
    private static final long RESUME_PROMPT_MIN_POSITION_MS = 30_000L;
    // 进度的内存副本（进程内有效），保证写入后立即可读，不依赖后台写库的完成时机
    private static final Map<String, Long> PROGRESS_LATEST = new ConcurrentHashMap<>();
    private boolean playbackStartPending;
    private long playbackStartDeadline;
    private String mPrefetchedNextKey;
    private JSONObject mPrefetchedNextInfo;
    private String mPrefetchInFlightKey;
    private final Runnable mProgressSaveRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isActivityActive() || mVideoView == null) return;
            saveCurrentProgress();
            maybePrefetchNextEpisode();
            if (mHandler != null) {
                mHandler.postDelayed(this, 5000L);
            }
        }
    };
    private final Runnable playbackStartTimeout = new Runnable() {
        @Override
        public void run() {
            if (!playbackStartPending || !isActivityActive()) return;
            long remaining = playbackStartDeadline - SystemClock.uptimeMillis();
            if (!hasWindowFocus() && remaining > 0 && mHandler != null) {
                // 网盘爬虫弹窗扫码期间暂停播放超时，避免扫码未完成就被打断
                mHandler.postDelayed(this, Math.min(3000L, remaining));
                return;
            }
            playbackStartPending = false;
            errorWithRetry("播放超时，请检查线路或网络", false, true);
        }
    };

    private WebView mSysWebView;
    private SysWebClient mSysWebClient;

    @Override
    protected int getLayoutResID() {
        return R.layout.activity_play;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        L.d("onConfigurationChanged()");
        if (this.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
        } else if (this.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT) {
        }
    }

    @Override
    protected void init() {
        mPlayBean = new PlayBean();
        mHandler = new Handler(Looper.getMainLooper());
        mExecutorService = Executors.newSingleThreadExecutor();
        getIntentData();
        initView();
        showSystemTime();
        initModelObserver();
        initPlayerConfig();
        mPlaybackOptions = new PlaybackOptionsManager(this, mVideoView,
                mController.findViewById(R.id.player_subtitle_text), mVodPlayerCfgJsonObject,
                this::savePlayerConfig, () -> mController.setOptionsOpen(true),
                () -> { if (mController != null) mController.setOptionsOpen(false); });
        initCastOverlay();
        CastRemoteReceiver.attachPlayer(this);
        if (mDirectCastMode && !NullUtil.isNull(mCurrentPlayUrl)) {
            playVideo(mCurrentPlayUrl, mCurrentPlayHeaders);
        } else {
            preGetPlayUrl();
        }
        PrintUtil.printPlayErrorMap();
    }

    private void getIntentData() {
        Intent intent = getIntent();
        if (intent != null && intent.getBooleanExtra(EXTRA_CAST_DIRECT, false)) {
            applyDirectCastIntent(intent);
            return;
        }
        if (intent != null && intent.getExtras() != null) {
            Bundle bundle = intent.getExtras();
            mVodInfo = (VodInfo) bundle.getSerializable("VodInfo");
            mSourceKeyStr = bundle.getString("sourceKey");
            mSiteBean = ApiConfig.getInstance().getSiteBean(mSourceKeyStr);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_CAST_DIRECT, false)) {
            applyDirectCastIntent(intent);
            if (!NullUtil.isNull(mCurrentPlayUrl)) {
                playVideo(mCurrentPlayUrl, mCurrentPlayHeaders);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void applyDirectCastIntent(Intent intent) {
        String title = intent.getStringExtra(EXTRA_CAST_TITLE);
        String episode = intent.getStringExtra(EXTRA_CAST_EPISODE);
        String url = intent.getStringExtra(EXTRA_CAST_URL);
        long posMs = intent.getLongExtra(EXTRA_CAST_POSITION, 0L);
        HashMap<String, String> hdrs = null;
        Object rawHdr = intent.getSerializableExtra(EXTRA_CAST_HEADERS);
        if (rawHdr instanceof HashMap) {
            hdrs = (HashMap<String, String>) rawHdr;
        }
        applyDirectCastMedia(new CastMedia(title, episode, url, hdrs, posMs, 0L));
    }

    private void applyDirectCastMedia(CastMedia media) {
        mDirectCastMode = true;
        mCurrentPlayUrl = media.url;
        mCurrentPlayHeaders = media.headers.isEmpty() ? null : new HashMap<>(media.headers);
        mPendingCastSeekMs = media.positionMs;
        VodInfo info = new VodInfo();
        info.id = "cast_" + Math.abs(media.url.hashCode());
        info.name = media.title.isEmpty() ? "投屏播放" : media.title;
        info.sourceKey = "__zmovie_cast__";
        info.playFlag = "投屏直连";
        info.playIndex = 0;
        info.seriesMap = new java.util.LinkedHashMap<>();
        java.util.List<VodInfo.VodSeries> list = new java.util.ArrayList<>();
        list.add(new VodInfo.VodSeries(media.episodeName.isEmpty() ? "当前播放" : media.episodeName, media.url));
        info.seriesMap.put(info.playFlag, list);
        info.seriesFlags = new java.util.ArrayList<>();
        info.seriesFlags.add(new VodInfo.VodSeriesFlag(info.playFlag));
        mVodInfo = info;
        mSourceKeyStr = info.sourceKey;
        mSiteBean = null;
        if (mPlayBean == null) mPlayBean = new PlayBean();
        mPlayBean.url = media.url;
        mPlayBean.playUrl = media.url;
        mPlayBean.headersMap = mCurrentPlayHeaders;
        mPlayBean.flag = info.playFlag;
        mPlayBean.progressKeyStr = "cast_" + info.id;
        if (mMovieNameTV != null) {
            mMovieNameTV.setText(media.displayTitle());
        }
        if (mController != null) {
            mController.setTitle(media.displayTitle());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        L.d("onResume()");
        if (mVideoView != null && (mCastOverlay == null || !mCastOverlay.isCasting())) {
            mVideoView.resume();
        }
        if (mPlaybackOptions != null) mPlaybackOptions.onResume();
        if (mHandler != null) {
            mHandler.removeCallbacks(mProgressSaveRunnable);
            mHandler.postDelayed(mProgressSaveRunnable, 5000L);
        }
    }

    private boolean isActivityActive() {
        return !isFinishing() && !isDestroyed();
    }

    private void initView() {
        mVideoView = findViewById(R.id.mVideoView);
        // 点播开启磁盘缓存：边看边存，拖动/回看命中本地缓存（看完即释放由播放器负责）
        xyz.doikki.videoplayer.exo.ExoMediaSourceHelper.getInstance(this).setCacheEnabled(true);
        mResumeRestartHint = findViewById(R.id.resume_restart_hint);
        mResumeHintLabel = findViewById(R.id.resume_hint_label);
        mResumeContinueBtn = findViewById(R.id.resume_continue_btn);
        mResumeRestartBtn = findViewById(R.id.resume_restart_btn);
        // 续播位置在 STATE_PREPARED 时已经 seek 好，“继续播放”只需收起提示
        mResumeContinueBtn.setOnClickListener(v -> dismissResumePrompt(true));
        mResumeRestartBtn.setOnClickListener(v -> restartFromResumeHint());
        mTimeTV = findViewById(R.id.system_time_tv);
        mPlayLoadTipTV = findViewById(R.id.play_load_tip);
        mMovieNameTV = findViewById(R.id.movie_name_tv);
        mAdTipTV = findViewById(R.id.play_ad_tip);
        mPlayLoadingPb = findViewById(R.id.play_loading);
        mPlayErrImg = findViewById(R.id.play_load_error);
        mPlayErrActions = findViewById(R.id.play_error_actions);
        mPlayErrRetryBtn = findViewById(R.id.play_error_retry);
        mPlayErrSwitchBtn = findViewById(R.id.play_error_switch);
        mPlayErrRetryBtn.setOnClickListener(v -> {
            hideTipsView();
            autoRetryCount = 0;
            preGetPlayUrl();
        });
        mPlayErrSwitchBtn.setOnClickListener(v -> {
            if (mController != null) mController.showEpisodeSelector();
        });
        mVideoView.addOnStateChangeListener(new VideoView.SimpleOnStateChangeListener() {
            @Override
            public void onPlayStateChanged(int playState) {
                if (playState == VideoView.STATE_ERROR || playState == VideoView.STATE_PLAYBACK_COMPLETED
                        || playState == VideoView.STATE_PAUSED) dismissResumePrompt(false);
                if (playState == VideoView.STATE_PREPARED) {
                    if (mResumePosition > 0) {
                        long resumePosition = mResumePosition;
                        mResumePosition = 0;
                        mPendingSeekVerifyMs = resumePosition;
                        mSeekVerifyRetries = 0;
                        mResumeDisplayPositionMs = resumePosition;
                        if (mHasSavedResumePosition && !mResumePromptShown && !autoResumeWithoutPrompt
                                && hasUsefulResumePosition(resumePosition)) {
                            mResumeHintPending = true;
                        }
                        autoResumeWithoutPrompt = false;
                        mVideoView.seekTo(resumePosition);
                        if (mHandler != null) {
                            mHandler.removeCallbacks(mVerifyResumeSeek);
                            mHandler.postDelayed(mVerifyResumeSeek, 400L);
                        }
                    }
                } else if (playState == VideoView.STATE_PREPARING || playState == VideoView.STATE_BUFFERING) {
                    showTipsView("缓冲中...", true, false);
                } else if (playState == VideoView.STATE_PLAYING) {
                    playbackStartPending = false;
                    mHandler.removeCallbacks(playbackStartTimeout);
                    hideTipsView();
                    verifyResumeSeekLanded();
                    if (mResumeHintPending) showResumePrompt();
                } else if (playState == VideoView.STATE_BUFFERED) {
                    hideTipsView();
                } else if (playState == VideoView.STATE_PLAYBACK_COMPLETED) {
                    mPendingSeekVerifyMs = 0L;
                    clearSavedProgressKeys(mResumeKey, mResumeNameKey, mResumeIndexKey);
                } else if (playState == VideoView.STATE_ERROR) {
                    playbackStartPending = false;
                    mHandler.removeCallbacks(playbackStartTimeout);
                    errorWithRetry("视频播放出错", false, true);
                }
            }
        });
        mMovieNameTV.setOnClickListener(this);
        findViewById(R.id.player_back).setOnClickListener(this);
        //触摸屏幕（手机/平板）时同样重新显示，但不拦截手势
        mVideoView.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                showOverlaysThenAutoHide();
            }
            return false;
        });
        addControl();
        addProcessMng();
    }

    private void initModelObserver() {
        sourceViewModel = new ViewModelProvider(this).get(SourceViewModel.class);
        sourceViewModel.playResult.observe(this, new Observer<JSONObject>() {
            @Override
            public void onChanged(JSONObject info) {
                handlePlayResultInfo(info);
            }
        });
    }

    private void handlePlayResultInfo(JSONObject info) {
        L.d("observe onChanged():" + new Gson().toJson(info));
        if (info != null) {
            if (mPlaybackOptions != null) mPlaybackOptions.setSources(info);
            mPlayBean = UiHelper.getPlayBean(info);
            String url = null;
            if (!NullUtil.isNull(mPlayBean.playUrl) && DefaultConfig.isVideoFormat2(mPlayBean.playUrl)) {
                url = mPlayBean.playUrl;
            } else if (!NullUtil.isNull(mPlayBean.url)) {
                url = mPlayBean.url;
            }
            if (!NullUtil.isNull(mPlayBean.playUrl) && !NullUtil.isNull(mPlayBean.url)
                    && !mPlayBean.bNeedParse && !mPlayBean.bNeedJx
                    && Uri.parse(mPlayBean.url).isRelative()) {
                url = mPlayBean.playUrl + mPlayBean.url;
            }
            if (NullUtil.isNull(url)) {
                String msg = !NullUtil.isNull(mPlayBean.msg) ? mPlayBean.msg : "获取播放地址错误";
                errorWithRetry(msg, false);
                return;
            }
            boolean directPlayableScheme = url.startsWith("http://") || url.startsWith("https://")
                    || url.startsWith("rtmp://") || url.startsWith("rtsp://")
                    || url.startsWith("file://") || url.startsWith("content://");
            if (!mPlayBean.bNeedParse && !mPlayBean.bNeedJx && directPlayableScheme) {
                // 网盘直链、本地代理流等明确声明 parse=0 的地址直接起播并保留请求头，不再误送 WebView 嗅探
                playVideo(url, mPlayBean.headersMap);
            } else if (DefaultConfig.isVideoFormat2(url) || DefaultConfig.isVideoFormat(url)) {
                playVideo(url, mPlayBean.headersMap);
            } else {
                boolean bUseJxList = (mPlayBean.playUrl.isEmpty() && ApiConfig.getInstance().getmVipFlagList().contains(mPlayBean.flag)) || mPlayBean.bNeedJx;
                initParse(mPlayBean.flag, bUseJxList, mPlayBean.playUrl, mPlayBean.url);
            }
        } else {
            errorWithRetry("获取播放地址错误", true);
        }
    }

    private void initPlayerConfig() {
        try {
            mVodPlayerCfgJsonObject = new JSONObject(mVodInfo.playerCfg);
        } catch (Throwable th) {
            mVodPlayerCfgJsonObject = new JSONObject();
        }
        try {
            // 只有用户主动选过内核（或本片已自动回退过）才用影片自己存的 pl；
            // 旧版本没这个标记，存下来的只是当年的默认值，统一跟随全局默认，
            // 否则升级后老片仍停在 IJK，磁盘缓存等于没开。
            // 只有用户在播放页手动切换过内核（带 pl_pinned_manual 标记）才沿用影片自己的 pl；
            // 旧版本因 Exo 报错自动回退写入的 pl_pinned 不带该标记，忽略它，跟随全局 Exo 设置
            int globalPlayType = Hawk.get(HawkConfig.PLAY_TYPE, HawkConfig.PLAY_TYPE_DEFAULT);
            boolean manualPinned = mVodPlayerCfgJsonObject.optBoolean("pl_pinned", false)
                    && mVodPlayerCfgJsonObject.optBoolean("pl_pinned_manual", false);
            if (!manualPinned) {
                mVodPlayerCfgJsonObject.put("pl", globalPlayType);
            }
            if (!mVodPlayerCfgJsonObject.has("pr")) {
                mVodPlayerCfgJsonObject.put("pr", Hawk.get(HawkConfig.PLAY_RENDER, HawkConfig.PLAY_RENDER_DEFAULT));
            }
            PlayerHelper.applyHardwareDefault(mVodPlayerCfgJsonObject);
            // 已有影片统一恢复一次默认比例，此后的手动选择不再重置。
            if (mVodPlayerCfgJsonObject.optInt("scv", 0) < 4) {
                int scale = mVodPlayerCfgJsonObject.has("sc") ? VideoView.SCREEN_SCALE_DEFAULT
                        : Hawk.get(HawkConfig.PLAY_SCALE, HawkConfig.PLAY_SCALE_DEFAULT);
                mVodPlayerCfgJsonObject.put("sc", scale);
                mVodPlayerCfgJsonObject.put("scv", 4);
            }
            if (!mVodPlayerCfgJsonObject.has("sc")) {
                mVodPlayerCfgJsonObject.put("sc", Hawk.get(HawkConfig.PLAY_SCALE, HawkConfig.PLAY_SCALE_DEFAULT));
            }
            if (!mVodPlayerCfgJsonObject.has("sp")) {
                mVodPlayerCfgJsonObject.put("sp", 1.0f);
            }
            if (!mVodPlayerCfgJsonObject.has("st")) {
                mVodPlayerCfgJsonObject.put("st", Hawk.get(HawkConfig.PLAY_TIME_START, 0));
            }
            if (!mVodPlayerCfgJsonObject.has("et")) {
                mVodPlayerCfgJsonObject.put("et", Hawk.get(HawkConfig.PLAY_TIME_END, 0));
            }
            if (!mVodPlayerCfgJsonObject.has("audio_language")) {
                mVodPlayerCfgJsonObject.put("audio_language",
                        Hawk.get(HawkConfig.AUDIO_LANGUAGE, ""));
            }
            if (!mVodPlayerCfgJsonObject.has("subtitle_language")) {
                mVodPlayerCfgJsonObject.put("subtitle_language",
                        Hawk.get(HawkConfig.SUBTITLE_LANGUAGE, ""));
            }
            if (!mVodPlayerCfgJsonObject.has("subtitle_off")) {
                mVodPlayerCfgJsonObject.put("subtitle_off",
                        Hawk.get(HawkConfig.SUBTITLE_OFF, false));
            }
        } catch (Throwable th) {
            L.e(th.getMessage());
        }
        mController.setPlayerConfig(mVodPlayerCfgJsonObject);
    }

    private void preGetPlayUrl() {
        if (!isActivityActive() || mVodInfo == null || mVodInfo.seriesMap == null
                || mVodInfo.playFlag == null || mHandler == null || mController == null) {
            return;
        }
        java.util.List<VodInfo.VodSeries> episodes = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        if (episodes == null || mVodInfo.playIndex < 0 || mVodInfo.playIndex >= episodes.size()) {
            L.e("preGetPlayUrl() ignored because current episode is invalid");
            return;
        }
        L.d("preGetPlayUrl() start");
        dismissResumePrompt(false);
        if (mPlaybackOptions != null) {
            mPlaybackOptions.stopSession();
            mPlaybackOptions.setSources(null);
        }
        mHandler.removeCallbacks(playbackStartTimeout);
        playbackStartPending = true;
        playbackStartDeadline = SystemClock.uptimeMillis() + SourceViewModel.PLAY_DIALOG_TIMEOUT_MS;
        mHandler.postDelayed(playbackStartTimeout, 20000L);
        VodInfo.VodSeries vs = episodes.get(mVodInfo.playIndex);
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH, mVodInfo.playIndex));
        showTipsView("正在获取播放信息", true, false);
        String title = mVodInfo.name + " " + vs.name;
        mMovieNameTV.setText(title);
        mController.setTitle("");
        playVideo(null, null); //stopPlay

        String progressKey = mVodInfo.sourceKey + mVodInfo.id + mVodInfo.playFlag + mVodInfo.playIndex;
        String targetPrefetchKey = mSourceKeyStr + "|" + mVodInfo.playFlag + "|" + vs.url;
        if (autoRetryCount == 0 && targetPrefetchKey.equals(mPrefetchedNextKey) && mPrefetchedNextInfo != null) {
            final JSONObject cachedInfo = mPrefetchedNextInfo;
            mPrefetchedNextKey = null;
            mPrefetchedNextInfo = null;
            L.d("preGetPlayUrl() hit prefetched next episode");
            mHandler.post(() -> {
                if (isActivityActive()) handlePlayResultInfo(cachedInfo);
            });
            return;
        }
        sourceViewModel.getPlayUrl(mSourceKeyStr, mVodInfo.playFlag, progressKey, vs.url);
    }

    private void maybePrefetchNextEpisode() {
        if (mVideoView == null || mVodInfo == null || mVodInfo.seriesMap == null
                || mVodInfo.playFlag == null || sourceViewModel == null || !isActivityActive()) {
            return;
        }
        java.util.List<VodInfo.VodSeries> episodes = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        int nextIndex = mVodInfo.playIndex + 1;
        if (episodes == null || nextIndex < 0 || nextIndex >= episodes.size()) return;

        long duration = mVideoView.getDuration();
        long pos = mVideoView.getCurrentPosition();
        if (duration <= 0 || pos <= 0) return;
        boolean nearEnd = (duration - pos <= 45_000L) || (duration <= 90_000L && pos >= duration * 0.6f);
        if (!nearEnd) return;

        VodInfo.VodSeries nextEpisode = episodes.get(nextIndex);
        if (nextEpisode == null || nextEpisode.url == null || nextEpisode.url.trim().isEmpty()) return;
        final String nextKey = mSourceKeyStr + "|" + mVodInfo.playFlag + "|" + nextEpisode.url;
        if (nextKey.equals(mPrefetchedNextKey) || nextKey.equals(mPrefetchInFlightKey)) return;

        mPrefetchInFlightKey = nextKey;
        String nextProgressKey = mVodInfo.sourceKey + mVodInfo.id + mVodInfo.playFlag + nextIndex;
        L.d("prefetch next episode index=" + nextIndex);
        sourceViewModel.prefetchPlayUrl(mSourceKeyStr, mVodInfo.playFlag, nextProgressKey, nextEpisode.url, info -> {
            if (!isActivityActive()) return;
            if (nextKey.equals(mPrefetchInFlightKey)) {
                mPrefetchInFlightKey = null;
                if (info != null) {
                    mPrefetchedNextKey = nextKey;
                    mPrefetchedNextInfo = info;
                    L.d("prefetch next episode ready index=" + nextIndex);
                }
            }
        });
    }

    private void addControl() {
        mController = new VodController(this);
        mController.setCanChangePosition(true);
        mController.setEnableInNormal(true);
        mController.setFocusable(true);
        mController.setFocusableInTouchMode(true);
        mController.setGestureEnabled(true);
        mController.setControlListener(new VodController.VodControlListener() {
            @Override
            public void onControlsVisibilityChanged(boolean visible) {
                if (mHandler != null) mHandler.removeCallbacks(mHideOverlaysRunnable);
                setOverlaysVisible(visible);
            }

            @Override
            public void playNext(boolean rmProgress) {
                // 必须在切集前取当前集的 key（切集后 playIndex 已变）；同时清理同集名/集序号兜底 key
                String finishedKey = mResumeKey != null ? mResumeKey : buildEpisodeProgressKey();
                String finishedNameKey = mResumeNameKey != null ? mResumeNameKey : buildEpisodeNameProgressKey();
                String finishedIndexKey = mResumeIndexKey != null ? mResumeIndexKey : buildStableProgressKey();
                boolean leavingEpisode = mVodInfo != null && mVodInfo.seriesMap != null && mVodInfo.playFlag != null
                        && mVodInfo.seriesMap.get(mVodInfo.playFlag) != null
                        && mVodInfo.playIndex + 1 < mVodInfo.seriesMap.get(mVodInfo.playFlag).size();
                PlayActivity.this.playNext();
                if (rmProgress && finishedKey != null && !finishedKey.trim().isEmpty()) {
                    if (leavingEpisode) mFinishedProgressKey = finishedKey;
                    clearSavedProgressKeys(finishedKey, finishedNameKey, finishedIndexKey);
                }
            }

            @Override
            public void playPre() {
                playPrevious();
            }

            @Override
            public void playEpisode(int index) {
                PlayActivity.this.playEpisode(index);
            }

            @Override
            public void changeParse(ParseBean pb) {
                autoRetryCount = 0;
                doParse(pb);
            }

            @Override
            public void updatePlayerCfg() {
                // 用户手动换内核（含换回 Exo）后，允许重新走一次失败回退判断
                kernelFallbackTried = false;
                savePlayerConfig();
            }

            @Override
            public void replay() {
                autoRetryCount = 0;
                preGetPlayUrl();
            }

            @Override
            public void errReplay() {
                errorWithRetry("视频播放出错", false, true);
            }

            @Override
            public void showSubtitles() {
                if (mPlaybackOptions != null) mPlaybackOptions.showSubtitles();
            }

            @Override
            public void showAudioTracks() {
                if (mPlaybackOptions != null) mPlaybackOptions.showAudioTracks();
            }

            @Override
            public void openCast() {
                if (mCastOverlay != null) mCastOverlay.openDevicePicker();
            }
        });
        mVideoView.addControlView(mController);
        if (mVodInfo != null && mVodInfo.seriesMap != null && mVodInfo.playFlag != null) {
            mController.setEpisodes(mVodInfo.seriesMap.get(mVodInfo.playFlag), mVodInfo.playIndex);
        }
        mController.requestFocus();
    }

    private void savePlayerConfig() {
        if (mVodInfo == null || mVodPlayerCfgJsonObject == null) return;
        mVodInfo.playerCfg = mVodPlayerCfgJsonObject.toString();
        // 异步持久化配置，避免切换设置时阻塞主线程导致画面卡顿
        final VodInfo info = mVodInfo;
        final String sKey = mSourceKeyStr;
        AsyncTask.SERIAL_EXECUTOR.execute(() -> {
            try {
                RoomDataManger.insertVodRecord(sKey, info);
            } catch (Throwable ignored) {
            }
        });
        EventBus.getDefault().post(new RefreshEvent(RefreshEvent.TYPE_REFRESH, mVodPlayerCfgJsonObject));
    }

    private void addProcessMng(){
        mVideoView.setProgressManager(null);
    }

    private long readSavedProgress(String key) {
        if (key == null || key.trim().isEmpty()) return 0L;
        // 先取内存里最新写入的值：后台写库可能还没完成，直接读库会拿到旧进度
        Long latest = PROGRESS_LATEST.get(key);
        if (latest != null) return Math.max(0L, latest);
        Object cached = CacheManager.getCache(MD5.string2MD5(key));
        return cached instanceof Number ? Math.max(0L, ((Number) cached).longValue()) : 0L;
    }

    private void saveProgressValue(String key, long position) {
        if (key == null || key.trim().isEmpty()) return;
        // 先同步更新内存，之后任何读取都能拿到最新值
        PROGRESS_LATEST.put(key, position);
        // 播放进度高频保存改走异步线程，消除主线程每 5 秒同步写库导致的微卡顿
        AsyncTask.SERIAL_EXECUTOR.execute(() -> {
            try {
                CacheManager.save(MD5.string2MD5(key), position);
            } catch (Throwable ignored) {
            }
        });
    }

    private String buildStableProgressKey() {
        if (mVodInfo == null) return mPlayBean == null ? "" : mPlayBean.progressKeyStr;
        //source 以启动参数为准（详情页传入的 sourceKey），避免不同入口取到不同的 mVodInfo.sourceKey
        String source = mSourceKeyStr;
        if (source == null || source.trim().isEmpty()) source = mVodInfo.sourceKey;
        return "resume|v2|" + source + "|" + mVodInfo.id + "|" + mVodInfo.playFlag + "|" + mVodInfo.playIndex;
    }

    private String buildEpisodeProgressKey() {
        if (mVodInfo == null || mVodInfo.seriesMap == null || mVodInfo.playFlag == null) {
            return buildStableProgressKey();
        }
        java.util.List<VodInfo.VodSeries> episodes = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        if (episodes == null || mVodInfo.playIndex < 0 || mVodInfo.playIndex >= episodes.size()) {
            return buildStableProgressKey();
        }
        VodInfo.VodSeries episode = episodes.get(mVodInfo.playIndex);
        String episodeIdentity = episode.url;
        if (episodeIdentity == null || episodeIdentity.trim().isEmpty()) {
            episodeIdentity = episode.name;
        }
        if (episodeIdentity == null || episodeIdentity.trim().isEmpty()) {
            return buildStableProgressKey();
        }
        String source = mSourceKeyStr;
        if (source == null || source.trim().isEmpty()) source = mVodInfo.sourceKey;
        return "resume|v3|" + source + "|" + mVodInfo.id + "|" + mVodInfo.playFlag
                + "|" + episodeIdentity;
    }

    private String buildEpisodeNameProgressKey() {
        if (mVodInfo == null || mVodInfo.seriesMap == null || mVodInfo.playFlag == null) {
            return null;
        }
        java.util.List<VodInfo.VodSeries> episodes = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        if (episodes == null || mVodInfo.playIndex < 0 || mVodInfo.playIndex >= episodes.size()) {
            return null;
        }
        VodInfo.VodSeries episode = episodes.get(mVodInfo.playIndex);
        if (episode == null || episode.name == null || episode.name.trim().isEmpty()) {
            return null;
        }
        String source = mSourceKeyStr;
        if (source == null || source.trim().isEmpty()) source = mVodInfo.sourceKey;
        return "resume|v3n|" + source + "|" + mVodInfo.id + "|" + mVodInfo.playFlag + "|" + episode.name.trim();
    }

    private void clearSavedProgressKeys(String... keys) {
        if (keys == null) return;
        for (String key : keys) {
            if (key == null || key.trim().isEmpty()) continue;
            PROGRESS_LATEST.put(key, 0L);
            final String k = key;
            AsyncTask.SERIAL_EXECUTOR.execute(() -> {
                try {
                    CacheManager.delete(MD5.string2MD5(k), 0);
                } catch (Throwable ignored) {
                }
            });
        }
    }

    private String buildLegacyProgressKey() {
        if (mPlayBean != null && mPlayBean.progressKeyStr != null && !mPlayBean.progressKeyStr.trim().isEmpty()) {
            return mPlayBean.progressKeyStr;
        }
        if (mCurrentPlayUrl != null && !mCurrentPlayUrl.trim().isEmpty()) {
            return mCurrentPlayUrl;
        }
        return null;
    }

    private void errorWithRetry(String err, boolean finish) {
        errorWithRetry(err, finish, false);
    }

    /**
     * @param fromPlayer true 表示错误来自播放器本身（起播失败、起播超时、播放中报错），
     *                   这类错误先尝试 Exo→IJK 内核回退，再走原来的解析重试
     */
    private void errorWithRetry(String err, boolean finish, boolean fromPlayer) {
        if (!isActivityActive() || mVodInfo == null || mVodInfo.seriesMap == null
                || mVodInfo.playFlag == null || mHandler == null) {
            return;
        }
        java.util.List<VodInfo.VodSeries> episodes = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        if (episodes == null || mVodInfo.playIndex < 0 || mVodInfo.playIndex >= episodes.size()) {
            L.e("errorWithRetry() ignored because current episode is invalid");
            return;
        }
        L.d("errorWithRetry() "+err);
        mHandler.removeCallbacks(playbackStartTimeout);
        playbackStartPending = false;
        VodInfo.VodSeries vs = episodes.get(mVodInfo.playIndex);
        SiteBean siteBean = ApiConfig.getInstance().getSiteBean(mVodInfo.sourceKey);
        String site = siteBean == null ? mVodInfo.sourceKey : siteBean.getName();
        PrintUtil.saveError(site + "|" + mVodInfo.name + vs.name, err);
        runOnUiThread(() -> {
            if (!isActivityActive()) return;
            if (fromPlayer && fallbackToIjkIfNeeded(err)) return;
            if (!doRetry()) {
                if (finish) {
                    Toast.makeText(mContext, err, Toast.LENGTH_SHORT).show();
                    finish();
                } else {
                    showTipsView(err, false, true);
                }
            }
        });
    }

    /**
     * Exo 内核播放失败时自动回退 IJK：保留当前进度，用同一播放地址重播。
     * 只对点播自带播放器生效，同一部片只回退一次；回退后本片播放内核记为 IJK，
     * 后续集数直接用 IJK 播放，不会反复经历 Exo 失败。
     */
    private boolean fallbackToIjkIfNeeded(String err) {
        if (kernelFallbackTried || mVodPlayerCfgJsonObject == null || mVideoView == null) return false;
        if (mVodPlayerCfgJsonObject.optInt("pl", -1) != HawkConfig.PLAY_TYPE_EXO) return false;
        kernelFallbackTried = true;
        long position = mVideoView.getCurrentPosition();
        if (position > 0) {
            String key = buildEpisodeProgressKey();
            mResumeKey = key;
            saveProgressValue(key, position);
            mResumePosition = position;
            mHasSavedResumePosition = position >= RESUME_PROMPT_MIN_POSITION_MS;
            autoResumeWithoutPrompt = true;
        }
        try {
            mVodPlayerCfgJsonObject.put("pl", HawkConfig.PLAY_TYPE_IJK);
            // 注意：自动回退不写 pl_pinned，只对本次播放生效；下次打开仍跟随全局 Exo 设置，
            // 否则一次 Exo 报错就会把整部片永久锁在 IJK，全局设成 Exo 也不生效
        } catch (JSONException ignored) {
        }
        savePlayerConfig();
        L.d("Exo 播放失败，自动回退 IJK，position=" + position + " err=" + err);
        showTipsView("该片源用 Exo 放不了，已自动切换到 IJK", true, false);
        autoRetryCount = 0;
        String url = mCurrentPlayUrl;
        if (!NullUtil.isNull(url)) {
            playVideo(url, mPlayBean == null ? null : mPlayBean.headersMap);
        } else {
            preGetPlayUrl();
        }
        return true;
    }

    private boolean doRetry() {
        L.d("doRetry （）autoRetryCount= " + autoRetryCount);
        int parseSize = ApiConfig.getInstance().getmParseBeanList().size();
        if (autoRetryCount < parseSize) {
            autoRetryCount++;
            preGetPlayUrl();
            return true;
        } else {
            autoRetryCount = 0;
            if (mPlayBean == null) return false;
            //最后重试播放url
            String url = null;
            if (!NullUtil.isNull(mPlayBean.playUrl)) {
                url = mPlayBean.playUrl;
            }
            if (!NullUtil.isNull(mPlayBean.url)) {
                url = mPlayBean.url;
            }
            if (!NullUtil.isNull(url)) {
                initWebViewAndLoad(url);
            }
            return false;
        }
    }

    private void playVideo(final String url, HashMap<String, String> headers) {
        L.d("playVideo() stop if url==null, url=" + url);
        runOnUiThread(() -> {
            if (!isActivityActive() || mVideoView == null || mVodInfo == null
                    || mVodInfo.seriesMap == null || mVodInfo.playFlag == null
                    || mPlayBean == null || mController == null) {
                return;
            }
            java.util.List<VodInfo.VodSeries> episodes = mVodInfo.seriesMap.get(mVodInfo.playFlag);
            if (episodes == null || mVodInfo.playIndex < 0 || mVodInfo.playIndex >= episodes.size()) {
                L.e("playVideo() ignored because current episode is invalid");
                return;
            }
            stopParse();
            VodInfo.VodSeries vs = episodes.get(mVodInfo.playIndex);
            String playTitle = mVodInfo.name + " " + vs.name;
            SiteBean siteBean = ApiConfig.getInstance().getSiteBean(mVodInfo.sourceKey);
            String site = siteBean == null ? mVodInfo.sourceKey : siteBean.getName();
            if (mVodPlayerCfgJsonObject == null) {
                L.e("playVideo() ignored because player configuration is missing");
                return;
            }
            //停止播放， 再开始
            saveCurrentProgress();
            mVideoView.release();
            if (mPlaybackOptions != null) mPlaybackOptions.stopSession();
            String playUrl = url;
            if (!NullUtil.isNull(playUrl)) {
                    showTipsView("缓冲中...", true, false);
                    //修复鑫鑫影视播放地址错误问题
                    if (playUrl.contains("bf.hhuus.com")) {
                        playUrl = playUrl.replace("bf.hhuus.com", "play.hhuus.com");
                        L.d("after replace playUrl=" + playUrl);
                    }
                    //记录最终播放地址与请求头，供投屏与旧版 URL 进度兜底读取
                    mCurrentPlayUrl = playUrl;
                    mCurrentPlayHeaders = headers == null ? null : new HashMap<>(headers);
                    if (mCastOverlay != null && mCastOverlay.isCasting()) {
                        hideTipsView();
                        playbackStartPending = false;
                        mHandler.removeCallbacks(playbackStartTimeout);
                        CastMedia nextMedia = new CastMedia(
                                mVodInfo.name, vs.name, playUrl, mCurrentPlayHeaders, 0L, 0L);
                        mCastOverlay.pushNewEpisode(nextMedia);
                        return;
                    }

                    try {
                        int playerType = mVodPlayerCfgJsonObject.getInt("pl");
                        L.d("playerType=" + playerType);
                        if (playerType >= 10) {
                            showTipsView("调用外部播放器" + PlayerHelper.getPlayerName(playerType) + "进行播放", true, false);
                            boolean bSuccess = false;
                            switch (playerType) {
                                case 10: {
                                    bSuccess = MXPlayer.run(PlayActivity.this, playUrl, playTitle, mPlayBean.playSubtitleStr, headers);
                                    break;
                                }
                                case 11: {
                                    bSuccess = ReexPlayer.run(PlayActivity.this, playUrl, playTitle, mPlayBean.playSubtitleStr, headers);
                                    break;
                                }
                            }
                            showTipsView("调用外部播放器" + PlayerHelper.getPlayerName(playerType) + (bSuccess ? "成功" : "失败"), bSuccess, !bSuccess);
                            playbackStartPending = false;
                            mHandler.removeCallbacks(playbackStartTimeout);
                            insertVod(mSourceKeyStr, mVodInfo);
                            return;
                        }
                    } catch (JSONException e) {
                        L.e("playVideo " + e.getMessage());
                    }
                    L.d("调用自带播放器播放");
                    PlayerHelper.updateCfg(mVideoView, mVodPlayerCfgJsonObject);
                    mLegacyProgressKey = mPlayBean.progressKeyStr;
                    prepareResumePosition();
                    mVideoView.setProgressKey(null);
                    if (headers != null) {
                        mVideoView.setUrl(playUrl, headers);
                    } else {
                        mVideoView.setUrl(playUrl);
                    }
                    mVideoView.setInfo("(" + site + ")" + playTitle);
                    mVideoView.start();
                    if (mPlaybackOptions != null) mPlaybackOptions.beginSession(headers);
                    showOverlaysThenAutoHide();
                    mController.resetSpeed();
                    insertVod(mSourceKeyStr, mVodInfo);
            }
        });
    }

    private void insertVod(String sourceKey, VodInfo vodInfo) {
        if (vodInfo == null) return;
        try {
            vodInfo.playNote = vodInfo.seriesMap.get(vodInfo.playFlag).get(vodInfo.playIndex).name;
        } catch (Throwable th) {
            vodInfo.playNote = "";
        }
        AsyncTask.SERIAL_EXECUTOR.execute(() -> {
            try {
                RoomDataManger.insertVodRecord(sourceKey, vodInfo);
            } catch (Throwable ignored) {
            }
        });
    }

    private void playNext() {
        boolean hasNext;
        if (mVodInfo == null || mVodInfo.seriesMap.get(mVodInfo.playFlag) == null) {
            hasNext = false;
        } else {
            hasNext = mVodInfo.playIndex + 1 < mVodInfo.seriesMap.get(mVodInfo.playFlag).size();
        }
        if (!hasNext) {
            Toast.makeText(this, "已经是最后一集了!", Toast.LENGTH_SHORT).show();
            return;
        }
        mVodInfo.playIndex++;
        mController.setCurrentEpisode(mVodInfo.playIndex);
        preGetPlayUrl();
    }

    private void playPrevious() {
        boolean hasPre = true;
        if (mVodInfo == null || mVodInfo.seriesMap.get(mVodInfo.playFlag) == null) {
            hasPre = false;
        } else {
            hasPre = mVodInfo.playIndex - 1 >= 0;
        }
        if (!hasPre) {
            Toast.makeText(this, "已经是第一集了!", Toast.LENGTH_SHORT).show();
            return;
        }
        mVodInfo.playIndex--;
        mController.setCurrentEpisode(mVodInfo.playIndex);
        preGetPlayUrl();
    }

    private void playEpisode(int index) {
        if (mVodInfo == null || mVodInfo.seriesMap == null || mVodInfo.playFlag == null) {
            return;
        }
        java.util.List<VodInfo.VodSeries> episodes = mVodInfo.seriesMap.get(mVodInfo.playFlag);
        if (episodes == null || index < 0 || index >= episodes.size() || index == mVodInfo.playIndex) {
            return;
        }
        mVodInfo.playIndex = index;
        mController.setCurrentEpisode(index);
        preGetPlayUrl();
    }


    private void initParse(String flag, boolean useParse, String playUrl, final String url) {
        L.d("initParse() " + useParse + "=useParse \t url =" + url);
        parseFlagStr = flag;
        mWebUrl = url;
        ParseBean parseBean = null;
        if (useParse) {
            if (autoRetryCount == 0) {
                parseBean = ApiConfig.getInstance().getDefaultParse();
            } else {
                parseBean = ApiConfig.getInstance().getmParseBeanList().get(autoRetryCount-1);
            }
        } else {
            if (playUrl.startsWith("json:")) {
                parseBean = new ParseBean();
                parseBean.setType(1);
                parseBean.setUrl(playUrl.substring(5));
            } else if (playUrl.startsWith("parse:")) {
                String parseRedirect = playUrl.substring(6);
                for (ParseBean pb : ApiConfig.getInstance().getmParseBeanList()) {
                    if (pb.getName().equals(parseRedirect)) {
                        parseBean = pb;
                        break;
                    }
                }
            }
        }
        if (parseBean == null) {
            parseBean = new ParseBean();
            parseBean.setType(0);
            parseBean.setUrl(playUrl);
        }
        m_bLoadFound = false;
        doParse(parseBean);
    }

    @Override
    public void onClick(View view) {
        switch (view.getId()) {
            case R.id.player_back:
            case R.id.movie_name_tv:
                if (mController != null && mController.bLocked) {
                    mController.showLockImg();
                    return;
                }
                finish();
                break;
            default:
                break;
        }
    }

    @Override
    public void onBackPressed() {
        if (mCastOverlay != null && mCastOverlay.isCasting()) {
            mCastOverlay.exitCast(true);
            return;
        }
        dismissResumePrompt(false);
        if (mController != null && mController.lockWarning()) {
            return;
        }
        if (mController != null) {
            mController.cancelAutoNextCountdown();
            mController.cancelSpeedBoost(true);
        }
        // 电视端层级返回体验优化：若底栏正处于呼出展示状态，按返回键首选动作是收起底栏回到纯净全屏，绝不误触退出！
        if (mController != null && mController.isBottomVisible()) {
            mController.hideBottom(true);
            lastBackPressedMs = 0;
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastBackPressedMs != 0 && now - lastBackPressedMs <= BACK_EXIT_INTERVAL_MS) {
            lastBackPressedMs = 0;
            super.onBackPressed();
            return;
        }
        lastBackPressedMs = now;
        Toast.makeText(this, "再按一次返回键退出播放", Toast.LENGTH_SHORT).show();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event != null) {
            int keyCode = event.getKeyCode();
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                return super.dispatchKeyEvent(event);
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN) lastBackPressedMs = 0;
            // 播放失败的操作按钮（重试 / 选集）有焦点时，按键直接交给按钮，不进入控制器
            if (mPlayErrActions != null && mPlayErrActions.getVisibility() == View.VISIBLE
                    && mPlayErrActions.hasFocus()) {
                return super.dispatchKeyEvent(event);
            }
            if (mResumeHintConsumedKey != KeyEvent.KEYCODE_UNKNOWN && keyCode == mResumeHintConsumedKey) {
                if (event.getAction() == KeyEvent.ACTION_UP) mResumeHintConsumedKey = KeyEvent.KEYCODE_UNKNOWN;
                return true;
            }
            if (isResumeHintVisible() && event.getAction() == KeyEvent.ACTION_DOWN) {
                boolean volumeKey = keyCode == KeyEvent.KEYCODE_VOLUME_UP
                        || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_MUTE;
                boolean horizontalKey = keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                        || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
                boolean selectKey = keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                        || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER;
                if (horizontalKey) {
                    // 左右键在“继续播放 / 从头开始”之间移动焦点
                    return super.dispatchKeyEvent(event);
                }
                if (selectKey) {
                    mResumeHintConsumedKey = keyCode;
                    if (event.getRepeatCount() == 0) {
                        if (getCurrentFocus() == mResumeRestartBtn) {
                            restartFromResumeHint();
                        } else {
                            dismissResumePrompt(true);
                        }
                    }
                    return true;
                }
                if (!volumeKey) {
                    // 其他操作键：收起提示，但按键本身照常处理，不吞掉
                    dismissResumePrompt(true);
                }
            }
            //有按键操作时重新显示已自动收起的节目介绍/时间/右下提示，5 秒后再次收起
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                showOverlaysThenAutoHide();
                if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
                    if (mController != null) {
                        mController.showEpisodeSelector();
                    }
                    return true;
                }
            }
            if (mController != null && mController.dealKeyEvent(event)) {
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) lastBackPressedMs = 0;
        if (event.getAction() == MotionEvent.ACTION_DOWN && isResumeHintVisible()) {
            Rect bounds = new Rect();
            mResumeRestartHint.getGlobalVisibleRect(bounds);
            if (!bounds.contains((int) event.getRawX(), (int) event.getRawY())) dismissResumePrompt(true);
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    protected void onPause() {
        lastBackPressedMs = 0;
        dismissResumePrompt(false);
        mResumeHintConsumedKey = KeyEvent.KEYCODE_UNKNOWN;
        if (mController != null) mController.cancelAutoNextCountdown();
        super.onPause();
        if (mPlaybackOptions != null) mPlaybackOptions.onPause();
        if (mHandler != null) mHandler.removeCallbacks(mProgressSaveRunnable);
        if (mVideoView != null) {
            mVideoView.pause();
        }
        saveCurrentProgress();
    }

    @Override
    protected void onStop() {
        saveCurrentProgress();
        super.onStop();
    }

    private void saveCurrentProgress() {
        if (mVideoView == null || mVodInfo == null) return;
        long position = mController != null ? mController.getCurrentOrPendingPosition() : mVideoView.getCurrentPosition();
        long duration = mVideoView.getDuration();
        if (position <= 0 || (duration > 0 && position >= duration - 1000)) return;
        // 刚起播且续播 seek 尚未落地前，禁止用前几秒的位置覆盖已有历史进度
        if (mPendingSeekVerifyMs >= 10_000L && position < 5_000L) return;
        // 切集时 playIndex 已先变成下一集，这里必须用当前正在播放的那一集的 key，否则进度会写错集
        String key = mResumeKey != null ? mResumeKey : buildEpisodeProgressKey();
        // 已看完并切走的那一集不再回写进度
        if (mFinishedProgressKey != null && mFinishedProgressKey.equals(key)) return;
        saveProgressValue(key, position);
        if (mResumeNameKey != null && !mResumeNameKey.equals(key)) {
            saveProgressValue(mResumeNameKey, position);
        }
        if (mResumeIndexKey != null && !mResumeIndexKey.equals(key)) {
            saveProgressValue(mResumeIndexKey, position);
        }
        L.d("resume save key=" + key + " position=" + position);
    }

    private void prepareResumePosition() {
        dismissResumePrompt(false);
        mResumePromptShown = false;
        mPendingSeekVerifyMs = 0L;
        mSeekVerifyRetries = 0;
        mFinishedProgressKey = null;
        mResumeKey = buildEpisodeProgressKey();
        mResumeNameKey = buildEpisodeNameProgressKey();
        mResumeIndexKey = buildStableProgressKey();
        mResumePosition = readSavedProgress(mResumeKey);
        if (mResumePosition <= 0 && mResumeNameKey != null) {
            mResumePosition = readSavedProgress(mResumeNameKey);
        }
        if (mResumePosition <= 0 && mResumeIndexKey != null) {
            mResumePosition = readSavedProgress(mResumeIndexKey);
        }
        mHasSavedResumePosition = mResumePosition >= RESUME_PROMPT_MIN_POSITION_MS;
        if (mResumePosition <= 0) {
            int st = 0;
            try {
                if (mVodPlayerCfgJsonObject != null) st = mVodPlayerCfgJsonObject.getInt("st");
            } catch (JSONException e) {
                L.e(e);
            }
            mResumePosition = st * 1000L;
        }
        if (mPendingCastSeekMs > 0L) {
            mResumePosition = mPendingCastSeekMs;
            mHasSavedResumePosition = false;
            mPendingCastSeekMs = 0L;
        }
        L.d("resume read key=" + mResumeKey + " position=" + mResumePosition);
    }

    private void verifyResumeSeekLanded() {
        if (mPendingSeekVerifyMs <= 0 || mVideoView == null || !isActivityActive()) return;
        long current = mVideoView.getCurrentPosition();
        long threshold = Math.min(3000L, mPendingSeekVerifyMs / 2);
        if (current >= threshold) {
            mPendingSeekVerifyMs = 0L;
            return;
        }
        if (mSeekVerifyRetries < 2) {
            mSeekVerifyRetries++;
            L.d("resume seek verify retry=" + mSeekVerifyRetries + " target=" + mPendingSeekVerifyMs + " current=" + current);
            mVideoView.seekTo(mPendingSeekVerifyMs);
            if (mHandler != null) {
                mHandler.removeCallbacks(mVerifyResumeSeek);
                mHandler.postDelayed(mVerifyResumeSeek, 500L);
            }
        } else {
            mPendingSeekVerifyMs = 0L;
        }
    }

    private boolean hasUsefulResumePosition(long position) {
        if (position < RESUME_PROMPT_MIN_POSITION_MS) return false;
        long duration = mVideoView == null ? 0L : mVideoView.getDuration();
        return duration <= 0 || position < duration - 15_000L;
    }

    private void showResumePrompt() {
        mResumeHintPending = false;
        if (mVideoView == null || !isActivityActive() || mResumePromptShown) return;
        mResumePromptShown = true;
        mResumeHintDeadline = SystemClock.uptimeMillis() + 6000L;
        if (mResumeHintLabel != null) {
            mResumeHintLabel.setText("已续播至 " + formatResumeTime(mResumeDisplayPositionMs));
        }
        mResumeRestartHint.setVisibility(View.VISIBLE);
        mResumeRestartHint.setAlpha(0f);
        mResumeRestartHint.animate().alpha(1f).setDuration(150L).start();
        mResumeContinueBtn.requestFocus();
        refreshResumeHintCountdown();
    }

    private String formatResumeTime(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long hours = totalSec / 3600L;
        long minutes = (totalSec % 3600L) / 60L;
        long seconds = totalSec % 60L;
        if (hours > 0) {
            return String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds);
    }

    private boolean isResumeHintVisible() {
        return mResumeRestartHint != null && mResumeRestartHint.getVisibility() == View.VISIBLE;
    }

    private void refreshResumeHintCountdown() {
        if (!isResumeHintVisible()) return;
        long remaining = mResumeHintDeadline - SystemClock.uptimeMillis();
        if (remaining <= 0L) {
            dismissResumePrompt(true);
            return;
        }
        mResumeRestartBtn.setText("重头播 · " + ((remaining + 999L) / 1000L) + "s");
        mHandler.removeCallbacks(mResumeHintTick);
        mHandler.postDelayed(mResumeHintTick, Math.min(1000L, remaining));
    }

    private void restartFromResumeHint() {
        if (!isResumeHintVisible()) return;
        if (SystemClock.uptimeMillis() >= mResumeHintDeadline) {
            dismissResumePrompt(true);
            return;
        }
        dismissResumePrompt(true);
        if (mVideoView == null || !isActivityActive()) return;
        mResumePosition = 0L;
        mPendingSeekVerifyMs = 0L;
        mHasSavedResumePosition = false;
        clearSavedProgressKeys(mResumeKey, mResumeNameKey, mResumeIndexKey);
        mVideoView.seekTo(0L);
        mVideoView.start();
    }

    private void dismissResumePrompt(boolean restoreFocus) {
        mResumeHintPending = false;
        if (mHandler != null) mHandler.removeCallbacks(mResumeHintTick);
        if (mResumeRestartHint == null) return;
        boolean hadFocus = mResumeRestartHint.hasFocus();
        mResumeRestartHint.animate().cancel();
        mResumeRestartHint.setVisibility(View.GONE);
        if (hadFocus && mController != null && isActivityActive() && !isFinishing() && !isDestroyed()) {
            mController.requestFocus();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        CastRemoteReceiver.detachPlayer(this);
        if (mCastOverlay != null) {
            mCastOverlay.release();
            mCastOverlay = null;
        }
        dismissResumePrompt(false);
        if (mHandler != null) {
            mHandler.removeCallbacks(mProgressSaveRunnable);
        }
        if (mPlaybackOptions != null) {
            mPlaybackOptions.release();
            mPlaybackOptions = null;
        }
        if (mVideoView != null) {
            mVideoView.release();
            mVideoView = null;
        }
        stopLoadWebView(true);
        stopParse();
        if (mController != null) {
            mController.releaseController();
            mController = null;
        }
        if (mExecutorService != null) {
            mExecutorService.shutdownNow();
            mExecutorService = null;
        }
        if (null != mHandler) {
            // removeCallbacks(null) 在 MessageQueue 里会直接 return，清不掉任何定时器，
            // 会导致 showSystemTime() 的每秒自循环在退出后继续持有本 Activity 并刷新已销毁的视图
            mHandler.removeCallbacksAndMessages(null);
        }
        playbackStartPending = false;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PlaybackOptionsManager.REQUEST_SUBTITLE && resultCode == Activity.RESULT_OK
                && data != null && data.getData() != null && mPlaybackOptions != null) {
            mPlaybackOptions.chooseLocalSubtitleResult(data.getData());
        }
    }

    private void stopParse() {
        stopLoadWebView(false);
        m_bLoadFound = false;
        OkGo.getInstance().cancelTag("json_jx");
    }

    private void doParse(ParseBean parseBean) {
        if (!isActivityActive() || parseBean == null || mExecutorService == null) return;
        stopParse();
        L.d("doParse parseBean.getType()=" + parseBean.getType() + " \t" +parseBean.getName());
        if (parseBean.getType() == 0) {
            showTipsView("缓冲中...", true, false);
            initWebViewAndLoad(parseBean.getUrl() + mWebUrl);
        } else if (parseBean.getType() == 1) { // json 解析
            showTipsView("正在解析播放地址", true, false);
            requestJx1Url(parseBean);
        } else if (parseBean.getType() == 2) { // json 扩展
            showTipsView("正在解析扩展播放地址", true, false);
            LinkedHashMap<String, String> jxsMap = new LinkedHashMap<>();
            for (ParseBean p : ApiConfig.getInstance().getmParseBeanList()) {
                if (p.getType() == 1) {
                    jxsMap.put(p.getName(), p.mixUrl());
                }
            }
            mExecutorService.execute(() -> {
                JSONObject rs = ApiConfig.getInstance().jarExt(parseBean.getUrl(), jxsMap, mWebUrl);
                if (rs == null || !rs.has("url")) {
                    errorWithRetry("解析错误", false);
                } else {
                    boolean bParseWV = (rs.optInt("parse", 0) == 1);
                    if (bParseWV) {
                        String wvUrl = DefaultConfig.checkReplaceProxy(rs.optString("url", ""));
                        loadInWebView(wvUrl);
                    } else {
                        playVideo(rs.optString("url", ""), UiHelper.getHttpHeader(rs));
                    }
                }
            });
        } else if (parseBean.getType() == 3) { // json 聚合
            showTipsView("正在解析聚合播放地址", true, false);
            LinkedHashMap<String, HashMap<String, String>> jxsMap = new LinkedHashMap<>();
            String extendName = "";
            for (ParseBean p : ApiConfig.getInstance().getmParseBeanList()) {
                HashMap map = new HashMap<String, String>();
                map.put("url", p.getUrl());
                if (p.getUrl().equals(parseBean.getUrl())) {
                    extendName = p.getName();
                }
                map.put("type", p.getType() + "");
                map.put("ext", p.getExt());
                jxsMap.put(p.getName(), map);
            }
            String finalExtendName = extendName;
            mExecutorService.execute(() -> {
                JSONObject rs = ApiConfig.getInstance().jarExtMix(parseFlagStr + "111", parseBean.getUrl(), finalExtendName, jxsMap, mWebUrl);
                if (rs == null || !rs.has("url")) {
                    errorWithRetry("解析错误", false);
                } else {
                    if (rs.has("parse") && rs.optInt("parse", 0) == 1) {
                        runOnUiThread(() -> {
                            String mixParseUrl = DefaultConfig.checkReplaceProxy(rs.optString("url", ""));
                            stopParse();
                            showTipsView("缓冲中...", true, false);
                            initWebViewAndLoad(mixParseUrl);
                        });
                    } else {
                        playVideo(rs.optString("url", ""), UiHelper.getHttpHeader(rs));
                    }
                }
            });
        }
    }

    private void requestJx1Url(ParseBean parseBean) {
        L.d("OkGo get " + (parseBean.getUrl() + mWebUrl));
        OkGo.<String>get(parseBean.getUrl() + mWebUrl)
                .tag("json_jx")
                .headers(UiHelper.getHttpHeader(parseBean))
                .execute(new AbsCallback<String>() {
                    @Override
                    public String convertResponse(okhttp3.Response response) throws Throwable {
                        if (response.body() != null) {
                            return response.body().string();
                        } else {
                            throw new IllegalStateException("网络请求错误");
                        }
                    }

                    @Override
                    public void onSuccess(Response<String> response) {
                        String json = response.body();
                        L.d("onSuccess json=" + json);
                        try {
                            JSONObject rs = UiHelper.jsonParse(json);
                            playVideo(rs.getString("url"), UiHelper.getHttpHeader(rs));
                        } catch (Throwable e) {
                            errorWithRetry("解析错误", false);
                        }
                    }

                    @Override
                    public void onError(Response<String> response) {
                        super.onError(response);
                        L.d("onError response=" + (response == null ? "" : response.toString()));
                        errorWithRetry("解析错误", false);
                    }
                });
    }

    private void initWebViewAndLoad(String url) {
        L.d("initWebViewAndLoad()  " + url);
        if (mSysWebView == null) {
            doInitWebView();
            loadInWebView(url);
        } else {
            loadInWebView(url);
        }
    }

    private void doInitWebView() {
        mSysWebView = new MyWebView(mContext);
        configWebViewSys(mSysWebView);
    }

    private void loadInWebView(String url) {
        L.d("loadInWebView() url=" + url);
        runOnUiThread(() -> {
            if (isActivityActive() && mSysWebView != null) {
                mSysWebView.stopLoading();
                mSysWebView.clearCache(true);
                mSysWebView.loadUrl(url);
            }
        });
    }

    private void stopLoadWebView(boolean bDestroy) {
        runOnUiThread(() -> {
            if (mSysWebView != null) {
                mSysWebView.stopLoading();
                mSysWebView.loadUrl("about:blank");
                if (bDestroy) {
                    if (mSysWebView.getParent() instanceof ViewGroup) {
                        ((ViewGroup) mSysWebView.getParent()).removeView(mSysWebView);
                    }
                    mSysWebView.clearCache(true);
                    mSysWebView.removeAllViews();
                    mSysWebView.destroy();
                    mSysWebView = null;
                }
            }
        });
    }

    private boolean checkVideoFormat(String url) {
        return DefaultConfig.isVideoFormat(url);
    }

    private final Runnable mSystemTimeRunnable = new Runnable() {
        @Override
        public void run() {
            if (!isActivityActive() || mTimeTV == null || mHandler == null) return;
            if (mTimeTV.getVisibility() == View.VISIBLE) {
                mTimeTV.setText(StringUtil.getFormatTimeStr(System.currentTimeMillis()));
                mHandler.postDelayed(this, 1000L);
            }
        }
    };

    private void showSystemTime() {
        if (mHandler == null) return;
        mHandler.removeCallbacks(mSystemTimeRunnable);
        if (mTimeTV != null && mTimeTV.getVisibility() == View.VISIBLE) {
            mTimeTV.setText(StringUtil.getFormatTimeStr(System.currentTimeMillis()));
            mHandler.postDelayed(mSystemTimeRunnable, 1000L);
        }
    }

    /**
     * 顶部节目介绍、右上角时间、右下角提示：播放中显示 5 秒后自动收起，按键操作时重新显示
     */
    private void setOverlaysVisible(boolean visible) {
        int vis = visible ? View.VISIBLE : View.GONE;
        View topBar = findViewById(R.id.player_top_bar);
        if (topBar != null) topBar.setVisibility(vis);
        if (mMovieNameTV != null) mMovieNameTV.setVisibility(vis);
        if (mTimeTV != null) mTimeTV.setVisibility(vis);
        if (mAdTipTV != null) mAdTipTV.setVisibility(vis);
        if (visible) {
            showSystemTime();
        } else if (mHandler != null) {
            mHandler.removeCallbacks(mSystemTimeRunnable);
        }
    }

    private void showOverlaysThenAutoHide() {
        setOverlaysVisible(true);
        if (mHandler != null) {
            mHandler.removeCallbacks(mHideOverlaysRunnable);
            mHandler.postDelayed(mHideOverlaysRunnable, 5000);
        }
    }

    private void showTipsView(String msg, boolean loading, boolean err) {
        if (!isActivityActive() || mHandler == null) return;
        mHandler.post(() -> {
            if (!isActivityActive() || mPlayLoadTipTV == null
                    || mPlayLoadingPb == null || mPlayErrImg == null) return;
            mPlayLoadTipTV.setText(msg);
            mPlayLoadTipTV.setVisibility(View.VISIBLE);
            mPlayLoadingPb.setVisibility(loading ? View.VISIBLE : View.GONE);
            mPlayErrImg.setVisibility(err ? View.VISIBLE : View.GONE);
            if (mPlayErrActions != null) {
                mPlayErrActions.setVisibility(err ? View.VISIBLE : View.GONE);
                if (err && mPlayErrRetryBtn != null) mPlayErrRetryBtn.requestFocus();
            }
        });
    }

    private void hideTipsView() {
        if (!isActivityActive() || mHandler == null) return;
        mHandler.post(() -> {
            if (!isActivityActive() || mPlayLoadTipTV == null
                    || mPlayLoadingPb == null || mPlayErrImg == null) return;
            mPlayLoadTipTV.setVisibility(View.GONE);
            mPlayLoadingPb.setVisibility(View.GONE);
            mPlayErrImg.setVisibility(View.GONE);
            if (mPlayErrActions != null) mPlayErrActions.setVisibility(View.GONE);
        });
    }

    private void configWebViewSys(WebView webView) {
        if (webView == null) return;
        ViewGroup.LayoutParams layoutParams = Hawk.get(HawkConfig.DEBUG_OPEN, false)
                ? new ViewGroup.LayoutParams(800, 400) :
                new ViewGroup.LayoutParams(1, 1);
        webView.setFocusable(false);
        webView.setFocusableInTouchMode(false);
        webView.clearFocus();
        webView.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        addContentView(webView, layoutParams);
        /* 添加webView配置 */
        final WebSettings settings = webView.getSettings();
        settings.setNeedInitialFocus(false);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccess(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setDatabaseEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptEnabled(true);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1) {
            settings.setMediaPlaybackRequiresUserGesture(false);
        }
        if (Hawk.get(HawkConfig.DEBUG_OPEN, false)) {
            settings.setBlockNetworkImage(false);
        } else {
            settings.setBlockNetworkImage(true);
        }
        settings.setUseWideViewPort(true);
        settings.setDomStorageEnabled(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setSupportZoom(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        /* 添加webView配置 */
        settings.setDefaultTextEncodingName("utf-8");
        settings.setUserAgentString(webView.getSettings().getUserAgentString());
        // settings.setUserAgentString(ANDROID_UA);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                return false;
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView view, String url, String message, String defaultValue, JsPromptResult result) {
                return true;
            }
        });
        mSysWebClient = new SysWebClient();
        webView.setWebViewClient(mSysWebClient);
        webView.setBackgroundColor(Color.BLACK);
    }

    //========================webView类==============================================
    class MyWebView extends WebView {
        public MyWebView(@NonNull Context context) {
            super(context);
        }

        @Override
        public void setOverScrollMode(int mode) {
            super.setOverScrollMode(mode);
            if (mContext instanceof Activity) {
                AutoSize.autoConvertDensityOfCustomAdapt((Activity) mContext, PlayActivity.this);
            }
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent event) {
            return false;
        }
    }

    class SysWebClient extends WebViewClient {
        @Override
        public void onReceivedSslError(WebView webView, SslErrorHandler sslErrorHandler, SslError sslError) {
            sslErrorHandler.proceed();
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return false;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
            L.d("shouldInterceptRequest() url");
            WebResourceResponse response = checkIsVideo(url, null);
            if (response == null) {
                return super.shouldInterceptRequest(view, url);
            } else {
                return response;
            }
        }

        @Override
        @TargetApi(Build.VERSION_CODES.LOLLIPOP)
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            L.d("shouldInterceptRequest() request ");
            String url = request.getUrl().toString();
            HashMap<String, String> webHeaders = new HashMap<>();
            try {
                Map<String, String> hds = request.getRequestHeaders();
                for (String k : hds.keySet()) {
                    if (k.equalsIgnoreCase("user-agent")
                            || k.equalsIgnoreCase("referer")
                            || k.equalsIgnoreCase("origin")) {
                        webHeaders.put(k, " " + hds.get(k));
                    }
                }
            } catch (Throwable th) {
                L.w("shouldInterceptRequest " + th.getMessage());
            }
            WebResourceResponse response = checkIsVideo(url, webHeaders);
            if (response == null) {
                return super.shouldInterceptRequest(view, request);
            } else {
                return response;
            }
        }

        private WebResourceResponse checkIsVideo(String url, HashMap<String, String> headers) {
            L.d("checkIsVideo() url=" + url);
            if (url.endsWith("/favicon.ico")) {
                return new WebResourceResponse("image/png", null, null);
            }
            boolean isAd;
            if (!loadedUrlsMap.containsKey(url)) {
                isAd = AdBlocker.isAd(url);
                loadedUrlsMap.put(url, isAd);
            } else {
                isAd = loadedUrlsMap.get(url);
            }

            if (checkVideoFormat(url)) {
                m_bLoadFound = true;
                playVideo(url, headers);
                stopLoadWebView(false);
            }
            return isAd || m_bLoadFound ? AdBlocker.createEmptyResource() : null;
        }
    }


    private void initCastOverlay() {
        mCastOverlay = new CastOverlayController(this, findViewById(android.R.id.content), new CastOverlayController.Host() {
            @Override
            public CastMedia buildCurrentCastMedia() {
                if (NullUtil.isNull(mCurrentPlayUrl)) return null;
                String title = mVodInfo == null ? "" : (mVodInfo.name == null ? "" : mVodInfo.name);
                String epName = "";
                if (mVodInfo != null && mVodInfo.seriesMap != null && mVodInfo.playFlag != null) {
                    java.util.List<VodInfo.VodSeries> eps = mVodInfo.seriesMap.get(mVodInfo.playFlag);
                    if (eps != null && mVodInfo.playIndex >= 0 && mVodInfo.playIndex < eps.size()) {
                        epName = eps.get(mVodInfo.playIndex).name;
                    }
                }
                long pos = mVideoView != null ? Math.max(0L, mVideoView.getCurrentPosition()) : 0L;
                long dur = mVideoView != null ? Math.max(0L, mVideoView.getDuration()) : 0L;
                return new CastMedia(title, epName, mCurrentPlayUrl, mCurrentPlayHeaders, pos, dur);
            }

            @Override
            public void pauseLocalPlaybackForCast() {
                if (mVideoView != null) {
                    try {
                        mVideoView.pause();
                    } catch (Throwable ignored) {
                    }
                }
                if (mController != null) {
                    mController.hideBottom(false);
                }
            }

            @Override
            public void resumeLocalPlaybackAfterCast(long positionMs) {
                if (!isActivityActive() || mVideoView == null) return;
                if (NullUtil.isNull(mCurrentPlayUrl)) return;
                if (positionMs > 0L) {
                    mPendingCastSeekMs = positionMs;
                }
                if (mVideoView.getCurrentPlayState() == VideoView.STATE_PAUSED
                        || mVideoView.getCurrentPlayState() == VideoView.STATE_PLAYING) {
                    if (positionMs > 0L) {
                        mVideoView.seekTo(positionMs);
                    }
                    mVideoView.start();
                } else {
                    playVideo(mCurrentPlayUrl, mCurrentPlayHeaders);
                }
            }

            @Override
            public void requestPreviousEpisodeForCast() {
                playPrevious();
            }

            @Override
            public void requestNextEpisodeForCast() {
                playNext();
            }
        });
    }

    @Override
    public void onRemoteCastPlay(CastMedia media) {
        if (!isActivityActive() || media == null || media.url.isEmpty()) return;
        if (mCastOverlay != null && mCastOverlay.isCasting()) {
            mCastOverlay.exitCast(false);
        }
        applyDirectCastMedia(media);
        playVideo(mCurrentPlayUrl, mCurrentPlayHeaders);
    }

    @Override
    public void onRemoteCastControl(String action, long positionMs, int deltaVolume) {
        if (!isActivityActive() || mVideoView == null) return;
        if ("play".equals(action)) {
            mVideoView.start();
        } else if ("pause".equals(action)) {
            mVideoView.pause();
        } else if ("seek".equals(action)) {
            mVideoView.seekTo(Math.max(0L, positionMs));
        } else if ("stop".equals(action)) {
            finish();
        }
    }

    @Override
    public CastPlaybackState getRemoteCastState() {
        if (!isActivityActive() || mVideoView == null) {
            return new CastPlaybackState(false, true, 0L, 0L, -1, "已退出");
        }
        int st = mVideoView.getCurrentPlayState();
        boolean playing = (st == VideoView.STATE_PLAYING || st == VideoView.STATE_BUFFERING || st == VideoView.STATE_PREPARING);
        boolean stopped = (st == VideoView.STATE_IDLE || st == VideoView.STATE_PLAYBACK_COMPLETED || st == VideoView.STATE_ERROR);
        String text = st == VideoView.STATE_PLAYING ? "电视播放中"
                : (st == VideoView.STATE_PAUSED ? "已暂停"
                : (st == VideoView.STATE_BUFFERING || st == VideoView.STATE_PREPARING ? "电视缓冲中…" : "已停止"));
        long pos = 0L;
        long dur = 0L;
        try {
            pos = Math.max(0L, mVideoView.getCurrentPosition());
            dur = Math.max(0L, mVideoView.getDuration());
        } catch (Throwable ignored) {
        }
        return new CastPlaybackState(playing, stopped, pos, dur, -1, text);
    }
}