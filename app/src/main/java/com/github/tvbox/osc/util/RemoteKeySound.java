package com.github.tvbox.osc.util;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;
import android.view.KeyEvent;
import android.view.Window;

import com.orhanobut.hawk.Hawk;
import com.studio.osc.R;

import java.lang.reflect.Proxy;

public final class RemoteKeySound {
    private static SoundPool soundPool;
    private static int moveSound;
    private static int confirmSound;
    private static int backSound;
    private static volatile Boolean cachedEnabled;

    private RemoteKeySound() {
    }

    public static boolean isEnabled() {
        Boolean enabled = cachedEnabled;
        if (enabled != null) {
            return enabled;
        }
        boolean value = true;
        try {
            if (Hawk.isBuilt()) {
                value = Hawk.get(HawkConfig.REMOTE_KEY_SOUND, true);
            }
        } catch (Throwable ignored) {
        }
        cachedEnabled = value;
        return value;
    }

    public static void setEnabled(boolean enabled) {
        cachedEnabled = enabled;
        AppExecutors.io().execute(() -> {
            try {
                if (Hawk.isBuilt()) {
                    Hawk.put(HawkConfig.REMOTE_KEY_SOUND, enabled);
                }
            } catch (Throwable ignored) {
            }
        });
    }

    public static void preload(Context context) {
        if (soundPool != null) {
            return;
        }
        soundPool = new SoundPool.Builder()
                .setMaxStreams(1)
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .build();
        Context appContext = context.getApplicationContext();
        moveSound = soundPool.load(appContext, R.raw.tv_menu_move, 1);
        confirmSound = soundPool.load(appContext, R.raw.tv_menu_confirm, 1);
        backSound = soundPool.load(appContext, R.raw.tv_menu_back, 1);
    }

    public static void attach(Window window, Context context) {
        if (isEnabled()) {
            preload(context);
        }
        final Window.Callback delegate = window.getCallback();
        if (delegate == null) {
            return;
        }
        Window.Callback wrapped = (Window.Callback) Proxy.newProxyInstance(
                Window.Callback.class.getClassLoader(),
                new Class<?>[]{Window.Callback.class},
                (proxy, method, args) -> {
                    if ("dispatchKeyEvent".equals(method.getName())
                            && args != null && args.length == 1
                            && args[0] instanceof KeyEvent) {
                        playKeySound((KeyEvent) args[0]);
                    }
                    return method.invoke(delegate, args);
                }
        );
        window.setCallback(wrapped);
    }

    private static void playKeySound(KeyEvent event) {
        if (soundPool == null || event.getAction() != KeyEvent.ACTION_DOWN
                || event.getRepeatCount() != 0 || !isEnabled()) {
            return;
        }
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                soundPool.play(moveSound, 1f, 1f, 1, 0, 1f);
                break;
            case KeyEvent.KEYCODE_BACK:
                soundPool.play(backSound, 1f, 1f, 1, 0, 1f);
                break;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                soundPool.play(confirmSound, 1f, 1f, 1, 0, 1f);
                break;
        }
    }
}