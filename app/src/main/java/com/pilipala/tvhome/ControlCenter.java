// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.TrafficStats;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;

/**
 * Right-side frosted glass Marco Control Center panel drawn directly on Canvas.
 *
 * <p>Reuses Magic Desktop's 160px blurred wallpaper backdrop, UiMotion slide+fade transitions,
 * VolumeRepeatEngine for continuous volume repeat with system readback, and TrafficStats polling
 * strictly while visible.
 */
final class ControlCenter extends View {
    private static final float DESIGN_W = 1920f;
    private static final float DESIGN_H = 1080f;
    private static final float PANEL_W = 560f;
    private static final float PANEL_MARGIN = DesignTokens.SPACE_6; // 48px
    private static final float PANEL_LEFT = DESIGN_W - PANEL_MARGIN - PANEL_W; // 1312px
    private static final float PANEL_TOP = PANEL_MARGIN; // 48px
    private static final float PANEL_RIGHT = DESIGN_W - PANEL_MARGIN; // 1872px
    private static final float PANEL_BOTTOM = DESIGN_H - PANEL_MARGIN; // 1032px
    private static final float PANEL_RADIUS = DesignTokens.RADIUS_L; // 32px
    private static final float SLIDE_OFFSET = DesignTokens.SPACE_5; // 40px
    private static final float CONTENT_PAD = DesignTokens.SPACE_4; // 32px

    private final MainActivity host;
    final ControlCenterModel model = new ControlCenterModel();

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Typeface normal = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
    private final SimpleDateFormat clockFormat = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final Date nowDate = new Date();

    private final RectF panelRect = new RectF();
    private final RectF screenPanelRect = new RectF();
    private final RectF rect = new RectF();
    private final RectF volBarRect = new RectF();
    private final RectF brightBarRect = new RectF();
    private final RectF[] shortcutRects = new RectF[ControlCenterModel.SHORTCUT_LABELS.length];
    private final RectF[] cardRects = new RectF[ControlCenterModel.CARD_LABELS.length];
    private final RectF updateRect = new RectF();
    private final Path clipPath = new Path();
    private final Path iconPath = new Path();

    private UiMotion revealMotion;
    private float reveal;
    private boolean closing;
    private boolean showing;

    private String timeText = "";
    private String networkLabel = "未连接";
    private int wifiLevel = -1;
    private boolean networkConnected;
    private String speedText = "0 B/s";
    private String memoryText = "";

    private long lastTrafficBytes = -1L;
    private long lastTrafficMs = -1L;
    private boolean polling;

    private VolumeRepeatEngine volumeRepeat;
    private int heldVolumeKey;
    private final StabilityGuards.BackdropVersionTracker backdropTracker = new StabilityGuards.BackdropVersionTracker();

    // iPhoneDuo-style top-bar dynamic status badge state (assets/duo/*.png)
    private final HashMap<String, Bitmap> duoArt = new HashMap<>();
    private final Paint duoIconPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF duoIconBounds = new RectF();
    private String statusNetworkIcon = "pending";
    private long statusNetworkRefreshAt;
    private long statusSavedUntil;
    private boolean statusUpdateReady;
    private String lastStatusIcon = "";
    private int lastReceivePercent = -1;
    private boolean statusBadgeActive;

    private final Runnable statusBadgeTick = new Runnable() {
        @Override public void run() {
            if (!statusBadgeActive || !host.foreground) return;
            statusNetworkRefreshAt = 0L;
            readStatusNetwork();
            statusUpdateReady = host.updates != null && host.updates.updates != null && host.updates.updates.ready();
            int progress = host.phone == null ? -1 : host.phone.receivePercent();
            String name = currentStatusIconName();
            if (!lastStatusIcon.equals(name) || lastReceivePercent != progress) {
                lastStatusIcon = name;
                lastReceivePercent = progress;
                if (host.home != null) host.home.invalidate();
            }
            host.handler.postDelayed(this, progress >= 0 ? 250L : 2500L);
        }
    };

    private final Runnable statusPoller = new Runnable() {
        @Override public void run() {
            if (!polling || !showing || closing) return;
            sampleLiveStatus(false);
            invalidate();
            host.handler.postDelayed(this, 1000L);
        }
    };

    ControlCenter(MainActivity host) {
        super(host);
        this.host = host;
        for (int i = 0; i < shortcutRects.length; i++) shortcutRects[i] = new RectF();
        for (int i = 0; i < cardRects.length; i++) cardRects[i] = new RectF();
        setFocusable(true);
        setFocusableInTouchMode(true);
        setVisibility(GONE);
        setLayerType(View.LAYER_TYPE_NONE, null);
        bindSystemBackends();
    }

    private void bindSystemBackends() {
        final AudioManager audio = (AudioManager) host.getSystemService(Context.AUDIO_SERVICE);
        ControlCenterModel.VolumeBackend volBackend = new ControlCenterModel.VolumeBackend() {
            @Override public int readVolume() {
                if (audio == null) return 0;
                try { return audio.getStreamVolume(AudioManager.STREAM_MUSIC); }
                catch (RuntimeException e) { return 0; }
            }
            @Override public int readMinVolume() {
                if (audio != null && Build.VERSION.SDK_INT >= 28) {
                    try { return audio.getStreamMinVolume(AudioManager.STREAM_MUSIC); }
                    catch (RuntimeException ignored) { }
                }
                return 0;
            }
            @Override public int readMaxVolume() {
                if (audio == null) return 15;
                try { return Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)); }
                catch (RuntimeException e) { return 15; }
            }
            @Override public boolean writeVolume(int value) {
                if (audio == null) return false;
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0);
                return true;
            }
            @Override public boolean adjustVolume(int direction) {
                if (audio == null) return false;
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        direction > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
                return true;
            }
        };

        ControlCenterModel.BrightnessBackend brightBackend = new ControlCenterModel.BrightnessBackend() {
            @Override public int readBrightness() {
                try {
                    return Settings.System.getInt(host.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
                } catch (RuntimeException e) {
                    return 128;
                }
            }
            @Override public boolean writeBrightness(int value) {
                int clamped = Math.max(0, Math.min(ControlCenterModel.BRIGHTNESS_MAX, value));
                try {
                    Settings.System.putInt(host.getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS_MODE,
                            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                    return Settings.System.putInt(host.getContentResolver(),
                            Settings.System.SCREEN_BRIGHTNESS, clamped);
                } catch (RuntimeException e) {
                    return false;
                }
            }
        };

        model.bindBackends(volBackend, brightBackend);

        // Reuse VolumeRepeatEngine so continuous D-pad hold on the volume bar steps reliably with readback.
        volumeRepeat = new VolumeRepeatEngine(
                (task, delayMs) -> {
                    host.handler.postDelayed(task, delayMs);
                    return () -> host.handler.removeCallbacks(task);
                },
                new VolumeRepeatEngine.Callbacks() {
                    @Override public boolean isEnabled() { return showing && !closing; }
                    @Override public boolean isConnected() { return showing && !closing && audio != null; }
                    @Override public boolean isInteractive() { return host.foreground; }
                    @Override public int readStreamVolume() { return volBackend.readVolume(); }
                    @Override public int readStreamMinVolume() { return volBackend.readMinVolume(); }
                    @Override public int readStreamMaxVolume() { return volBackend.readMaxVolume(); }
                    @Override public boolean adjustVolume(int direction) {
                        int before = volBackend.readVolume();
                        model.stepVolume(direction);
                        invalidate();
                        return model.volume() != before;
                    }
                    @Override public long nowMs() { return SystemClock.elapsedRealtime(); }
                },
                320L, 65L, 220L, 60, 6000L
        );
    }

    boolean isOpen() {
        return showing && !closing;
    }

    boolean isVisibleOnScreen() {
        return getVisibility() == VISIBLE && (showing || reveal > 0.005f);
    }

    private boolean canWriteBrightness() {
        boolean canSys = Build.VERSION.SDK_INT < 23 || Settings.System.canWrite(host);
        boolean hasSecure = SystemIntegration.authorized(host);
        return ControlCenterModel.canWriteBrightness(canSys, hasSecure);
    }

    private String availableUpdateVersion() {
        if (host.updates != null && host.updates.updates != null && host.updates.updates.available != null) {
            return host.updates.updates.available.version;
        }
        return "";
    }

    void onWallpaperGenerationChanged(int wallpaperGeneration) {
        if (backdropTracker.onGenerationChanged(wallpaperGeneration)
                && (showing || closing || getVisibility() == VISIBLE)) {
            invalidate();
        }
    }

    void open(ControlCenterModel.FocusSnapshot snapshot) {
        if (host.isDestroyed() || host.isFinishing()) return;
        if (host.recents != null && host.recents.visible) host.recents.close();
        if (host.home != null) {
            host.home.setIdle(false);
            host.home.overviewRenderer.syncWallpaperGeneration(host.wallpaperGeneration());
        }
        stopVolumeHold();

        boolean reversing = closing && getVisibility() == VISIBLE;
        closing = false;
        showing = true;
        if (!reversing) {
            model.open(snapshot, canWriteBrightness(), availableUpdateVersion());
        } else {
            model.setBrightnessWritable(canWriteBrightness());
            model.setUpdateVersion(availableUpdateVersion());
            model.syncVolumeFromBackend();
            if (model.isBrightnessVisible()) model.syncBrightnessFromBackend();
        }
        sampleLiveStatus(true);
        startPolling();

        if (revealMotion == null) {
            revealMotion = new UiMotion(this, reveal, 26, v -> {
                reveal = Math.max(0f, Math.min(1f, v));
                invalidate();
            });
        }
        setVisibility(VISIBLE);
        bringToFront();
        if (!reversing) revealMotion.snap(0f);
        revealMotion.to(1f);
        requestFocus();
        describeCurrentFocus();
        invalidate();
    }

    void close(boolean restoreHomeFocus) {
        if (!showing && !closing) return;
        stopPolling();
        stopVolumeHold();
        final ControlCenterModel.FocusSnapshot snapshot = model.close();
        showing = false;
        closing = true;
        if (restoreHomeFocus && host.home != null) {
            restoreHomeFocus(snapshot);
        }
        if (revealMotion == null || !isAttachedToWindow()) {
            finishClose();
            return;
        }
        revealMotion.to(0f, () -> {
            if (closing && !showing) finishClose();
        });
    }

    void closeImmediate() {
        stopPolling();
        stopVolumeHold();
        model.close();
        showing = false;
        closing = false;
        if (revealMotion != null) revealMotion.snap(0f);
        reveal = 0f;
        setVisibility(GONE);
        if (host.remoteControl != null) host.remoteControl.onSurfaceChanged();
    }

    private void finishClose() {
        closing = false;
        reveal = 0f;
        setVisibility(GONE);
        if (host.remoteControl != null) host.remoteControl.onSurfaceChanged();
    }

    private void restoreHomeFocus(ControlCenterModel.FocusSnapshot snap) {
        if (host.home == null) return;
        if (snap != null) {
            host.home.restoreFocusSnapshot(snap);
        }
        host.home.requestFocus();
    }

    private void startPolling() {
        stopPolling();
        polling = true;
        host.handler.postDelayed(statusPoller, 1000L);
    }

    private void stopPolling() {
        polling = false;
        host.handler.removeCallbacks(statusPoller);
        lastTrafficBytes = -1L;
        lastTrafficMs = -1L;
    }

    private void stopVolumeHold() {
        if (heldVolumeKey != 0 && volumeRepeat != null) {
            volumeRepeat.onKeyEvent("cc-dpad", VolumeRepeatEngine.EV_KEY, heldVolumeKey, 0);
            heldVolumeKey = 0;
        }
    }

    @Override protected void onDetachedFromWindow() {
        stopPolling();
        pauseStatus();
        stopVolumeHold();
        if (revealMotion != null) {
            revealMotion.dispose();
            revealMotion = null;
        }
        for (Bitmap b : duoArt.values()) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        duoArt.clear();
        super.onDetachedFromWindow();
    }

    void resumeStatus() {
        statusBadgeActive = true;
        host.handler.removeCallbacks(statusBadgeTick);
        statusBadgeTick.run();
    }

    void pauseStatus() {
        statusBadgeActive = false;
        host.handler.removeCallbacks(statusBadgeTick);
    }

    void receivedFile() {
        statusSavedUntil = SystemClock.elapsedRealtime() + 5000L;
        if (host.home != null) {
            host.home.invalidate();
            host.home.postInvalidateDelayed(5050L);
        }
    }

    private Bitmap duoIcon(String name) {
        Bitmap cached = duoArt.get(name);
        if (cached != null && !cached.isRecycled()) return cached;
        try (InputStream in = host.getAssets().open("duo/" + name + ".png")) {
            cached = BitmapFactory.decodeStream(in);
            if (cached != null) duoArt.put(name, cached);
            return cached;
        } catch (IOException e) {
            return null;
        }
    }

    private void readStatusNetwork() {
        long now = SystemClock.elapsedRealtime();
        if (now < statusNetworkRefreshAt) return;
        statusNetworkRefreshAt = now + 2500L;
        try {
            ConnectivityManager cm = (ConnectivityManager) host.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network network = cm == null ? null : cm.getActiveNetwork();
            NetworkCapabilities caps = (cm == null || network == null) ? null : cm.getNetworkCapabilities(network);
            if (caps == null) {
                statusNetworkIcon = "off";
                return;
            }
            boolean wired = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
            boolean wireless = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            statusNetworkIcon = wired ? "wired" : wireless ? "wifi" : "pending";
            if (wireless && !wired && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                statusNetworkIcon = "limited";
            }
        } catch (RuntimeException ignored) {
            statusNetworkIcon = "pending";
        }
    }

    private String currentStatusIconName() {
        readStatusNetwork();
        int receivePercent = host.phone == null ? -1 : host.phone.receivePercent();
        boolean receiveFailed = host.phone != null && host.phone.receiveFailed();
        boolean awaitingConfirmation = host.phone != null && host.phone.awaitingConfirmation();
        boolean recentlySaved = SystemClock.elapsedRealtime() < statusSavedUntil;
        boolean castPlaying = host.cast != null && host.cast.isPlaying();
        boolean paired = host.phone != null && host.phone.paired();
        return ControlCenterModel.resolveStatusIconName(
                statusNetworkIcon, receivePercent, receiveFailed,
                awaitingConfirmation, recentlySaved, castPlaying, statusUpdateReady, paired);
    }

    /** Draws the iPhoneDuo-style dynamic status icon beside the top-right clock. */
    boolean drawStatus(Canvas canvas, float x, float y, float alpha01) {
        Bitmap b = duoIcon(currentStatusIconName());
        if (b == null || b.isRecycled()) return false;
        float clampedAlpha = Math.max(0f, Math.min(1f, alpha01));
        duoIconPaint.setStyle(Paint.Style.FILL);
        duoIconPaint.setColor(Color.WHITE);
        duoIconPaint.setAlpha(Math.round(255f * clampedAlpha));
        duoIconBounds.set(x - 28f, y - 28f, x + 28f, y + 28f);
        canvas.drawBitmap(b, null, duoIconBounds, duoIconPaint);
        int progress = host.phone == null ? -1 : host.phone.receivePercent();
        if (progress >= 0) {
            float radius = 31.7f * 0.7f;
            float cy = y - 0.9f * 0.7f;
            duoIconPaint.setStyle(Paint.Style.STROKE);
            duoIconPaint.setStrokeWidth(3.5f);
            duoIconPaint.setStrokeCap(Paint.Cap.ROUND);
            int track = "limited".equals(statusNetworkIcon)
                    ? DesignTokens.DUO_PROGRESS_LIMITED
                    : DesignTokens.DUO_PROGRESS_TRACK;
            duoIconPaint.setColor(withAlpha(track, clampedAlpha));
            canvas.drawArc(x - radius, cy - radius, x + radius, cy + radius, 150f, 240f, false, duoIconPaint);
            duoIconPaint.setColor(withAlpha(DesignTokens.DUO_PROGRESS_FILL, clampedAlpha));
            canvas.drawArc(x - radius, cy - radius, x + radius, cy + radius, 150f, 240f * progress / 100f, false, duoIconPaint);
            duoIconPaint.setColor(Color.WHITE);
            duoIconPaint.setStyle(Paint.Style.FILL);
        }
        duoIconPaint.setAlpha(255);
        return true;
    }

    private void sampleLiveStatus(boolean resetTraffic) {
        nowDate.setTime(System.currentTimeMillis());
        timeText = clockFormat.format(nowDate);
        model.syncVolumeFromBackend();
        if (model.isBrightnessVisible()) model.syncBrightnessFromBackend();
        sampleNetwork();
        sampleTraffic(resetTraffic);
        sampleMemory();
    }

    private void sampleNetwork() {
        networkConnected = false;
        wifiLevel = -1;
        networkLabel = "未连接";
        try {
            ConnectivityManager cm = (ConnectivityManager) host.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo active = cm == null ? null : cm.getActiveNetworkInfo();
            if (active == null || !active.isConnected()) return;
            networkConnected = true;
            if (active.getType() == ConnectivityManager.TYPE_ETHERNET) {
                networkLabel = "有线网络";
                wifiLevel = 3;
                return;
            }
            WifiManager wifi = (WifiManager) host.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wifi == null ? null : wifi.getConnectionInfo();
            if (info != null && info.getNetworkId() >= 0) {
                String ssid = info.getSSID();
                if (ssid != null && ssid.length() > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
                    ssid = ssid.substring(1, ssid.length() - 1);
                }
                networkLabel = (ssid != null && !ssid.isEmpty() && !"<unknown ssid>".equals(ssid)) ? ssid : "Wi-Fi";
                wifiLevel = WifiManager.calculateSignalLevel(info.getRssi(), 4);
            } else {
                networkLabel = "Wi-Fi";
                wifiLevel = 2;
            }
        } catch (RuntimeException ignored) { }
    }

    private void sampleTraffic(boolean reset) {
        try {
            long rx = TrafficStats.getTotalRxBytes();
            long tx = TrafficStats.getTotalTxBytes();
            long now = SystemClock.elapsedRealtime();
            if (rx == TrafficStats.UNSUPPORTED || tx == TrafficStats.UNSUPPORTED) {
                speedText = "—";
                return;
            }
            long total = rx + tx;
            if (reset || lastTrafficBytes < 0L || lastTrafficMs < 0L || now <= lastTrafficMs) {
                lastTrafficBytes = total;
                lastTrafficMs = now;
                speedText = "0 B/s";
                return;
            }
            long deltaBytes = Math.max(0L, total - lastTrafficBytes);
            long deltaMs = Math.max(1L, now - lastTrafficMs);
            long perSec = (deltaBytes * 1000L) / deltaMs;
            lastTrafficBytes = total;
            lastTrafficMs = now;
            speedText = ControlCenterModel.formatSpeed(perSec);
        } catch (RuntimeException ignored) {
            speedText = "—";
        }
    }

    private void sampleMemory() {
        try {
            ActivityManager am = (ActivityManager) host.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                memoryText = ControlCenterModel.formatMemory(mi.availMem, mi.totalMem);
                return;
            }
        } catch (RuntimeException ignored) { }
        memoryText = "";
    }

    private void describeCurrentFocus() {
        int type = model.focusedRowType();
        if (type == ControlCenterModel.ROW_VOLUME) {
            setContentDescription("控制中心，媒体音量 " + model.volumePercent() + "%，左右调节");
        } else if (type == ControlCenterModel.ROW_BRIGHTNESS) {
            setContentDescription("控制中心，屏幕亮度 " + model.brightnessPercent() + "%，左右调节");
        } else if (type == ControlCenterModel.ROW_SHORTCUTS) {
            setContentDescription("控制中心，" + ControlCenterModel.SHORTCUT_LABELS[model.focusedCol()]);
        } else if (type == ControlCenterModel.ROW_CARDS) {
            setContentDescription("控制中心，" + ControlCenterModel.CARD_LABELS[model.focusedCol()]);
        } else if (type == ControlCenterModel.ROW_UPDATE) {
            setContentDescription("控制中心，更新到 " + model.updateVersion());
        }
    }

    private boolean keySoundEnabled() {
        return host.home != null && host.home.appearanceCache.keySoundEnabled;
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (!showing || closing) return false;
        host.armIdle();
        if (ControlCenterModel.shouldPassThroughToSystem(keyCode)) {
            return false;
        }

        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.getRepeatCount() == 0) close(true);
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            stopVolumeHold();
            if (model.onUp() == ControlCenterModel.NavResult.MOVED) {
                KeySoundPolicy.playNavigation(this, keySoundEnabled(), keyCode);
            }
            describeCurrentFocus();
            invalidate();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            stopVolumeHold();
            if (model.onDown() == ControlCenterModel.NavResult.MOVED) {
                KeySoundPolicy.playNavigation(this, keySoundEnabled(), keyCode);
            }
            describeCurrentFocus();
            invalidate();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            boolean right = keyCode == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (model.focusedRowType() == ControlCenterModel.ROW_VOLUME) {
                if (event.getRepeatCount() == 0) {
                    KeySoundPolicy.playNavigation(this, keySoundEnabled(), keyCode);
                    model.stepVolume(right ? 1 : -1);
                    int evCode = right ? VolumeRepeatEngine.KEY_VOLUMEUP : VolumeRepeatEngine.KEY_VOLUMEDOWN;
                    if (heldVolumeKey != 0 && heldVolumeKey != evCode) stopVolumeHold();
                    heldVolumeKey = evCode;
                    volumeRepeat.onKeyEvent("cc-dpad", VolumeRepeatEngine.EV_KEY, evCode, 1);
                    describeCurrentFocus();
                    invalidate();
                }
                return true;
            }
            ControlCenterModel.NavResult res = right ? model.onRight() : model.onLeft();
            if (res == ControlCenterModel.NavResult.CLOSE) {
                close(true);
            } else {
                if (res == ControlCenterModel.NavResult.MOVED || res == ControlCenterModel.NavResult.ADJUSTED) {
                    KeySoundPolicy.playNavigation(this, keySoundEnabled(), keyCode);
                }
                describeCurrentFocus();
                invalidate();
            }
            return true;
        }
        if (HomeView.isConfirmKey(keyCode)) {
            if (event.getRepeatCount() == 0 && model.onConfirm() == ControlCenterModel.NavResult.ACTIVATE) {
                KeySoundPolicy.playClick(this, keySoundEnabled());
                executeFocusedAction();
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            if (event.getRepeatCount() == 0) close(true);
            return true;
        }
        return true;
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            stopVolumeHold();
        }
        if (ControlCenterModel.shouldPassThroughToSystem(keyCode)) {
            return false;
        }
        if (!showing && !closing) return super.onKeyUp(keyCode, event);
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!showing || closing) return false;
        if (event.getActionMasked() != MotionEvent.ACTION_UP) return true;
        host.armIdle();
        float scale = Math.min(getWidth() / DESIGN_W, getHeight() / DESIGN_H);
        float offsetX = (getWidth() - DESIGN_W * scale) / 2f;
        float offsetY = (getHeight() - DESIGN_H * scale) / 2f;
        float x = (event.getX() - offsetX) / scale;
        float y = (event.getY() - offsetY) / scale;
        if (!panelRect.contains(x, y)) {
            close(true);
            return true;
        }
        if (volBarRect.contains(x, y)) {
            model.focusCell(ControlCenterModel.ROW_VOLUME, 0);
            float frac = Math.max(0f, Math.min(1f, (x - volBarRect.left) / Math.max(1f, volBarRect.width())));
            int target = model.minVolume() + Math.round(frac * (model.maxVolume() - model.minVolume()));
            model.setVolumeExact(target);
            invalidate();
            return true;
        }
        if (model.isBrightnessVisible() && brightBarRect.contains(x, y)) {
            model.focusCell(ControlCenterModel.ROW_BRIGHTNESS, 0);
            float frac = Math.max(0f, Math.min(1f, (x - brightBarRect.left) / Math.max(1f, brightBarRect.width())));
            model.setBrightnessExact(Math.round(frac * ControlCenterModel.BRIGHTNESS_MAX));
            invalidate();
            return true;
        }
        for (int i = 0; i < shortcutRects.length; i++) {
            if (shortcutRects[i].contains(x, y)) {
                model.focusCell(ControlCenterModel.ROW_SHORTCUTS, i);
                executeFocusedAction();
                return true;
            }
        }
        for (int i = 0; i < cardRects.length; i++) {
            if (cardRects[i].contains(x, y)) {
                model.focusCell(ControlCenterModel.ROW_CARDS, i);
                executeFocusedAction();
                return true;
            }
        }
        if (model.isUpdateVisible() && updateRect.contains(x, y)) {
            model.focusCell(ControlCenterModel.ROW_UPDATE, 0);
            executeFocusedAction();
            return true;
        }
        return true;
    }

    private void executeFocusedAction() {
        int type = model.focusedRowType();
        int col = model.focusedCol();
        if (type == ControlCenterModel.ROW_SHORTCUTS) {
            if (col == ControlCenterModel.SHORTCUT_INPUTS) {
                close(false);
                if (host.home != null && !host.home.focusRowByOrderKey("order_inputs")) {
                    host.toast("未检测到可用信号源");
                }
                if (host.home != null) host.home.requestFocus();
            } else if (col == ControlCenterModel.SHORTCUT_CAST) {
                close(false);
                host.cast.show();
            } else if (col == ControlCenterModel.SHORTCUT_CONNECT) {
                close(false);
                host.phone.show();
            } else if (col == ControlCenterModel.SHORTCUT_RECENTS) {
                closeImmediate();
                host.recents.show();
            } else if (col == ControlCenterModel.SHORTCUT_AMBIENT) {
                closeImmediate();
                if (host.home != null) {
                    host.home.setIdle(true);
                    host.home.requestFocus();
                }
            }
        } else if (type == ControlCenterModel.ROW_CARDS) {
            close(false);
            if (col == ControlCenterModel.CARD_WIFI) {
                host.network.show();
            } else if (col == ControlCenterModel.CARD_MAGIC) {
                host.navigator.personalization("cards");
            } else if (col == ControlCenterModel.CARD_SETTINGS) {
                host.settings();
            }
        } else if (type == ControlCenterModel.ROW_UPDATE) {
            close(false);
            host.updates.show();
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float p = Math.max(0f, Math.min(1f, reveal));
        if (p <= 0.004f) return;

        int vw = getWidth();
        int vh = getHeight();
        if (vw <= 0 || vh <= 0) return;

        float scale = Math.min(vw / DESIGN_W, vh / DESIGN_H);
        float offsetX = (vw - DESIGN_W * scale) / 2f;
        float offsetY = (vh - DESIGN_H * scale) / 2f;

        // Subtle left scrim behind floating glass panel
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb(Math.round(72f * p), 4, 8, 14));
        canvas.drawRect(0, 0, vw, vh, paint);

        float slideX = SLIDE_OFFSET * (1f - p);
        panelRect.set(PANEL_LEFT + slideX, PANEL_TOP, PANEL_RIGHT + slideX, PANEL_BOTTOM);

        // Panel frosted glass background using Magic Desktop's 160px blurred wallpaper bitmap
        int bgSave = canvas.save();
        float sxLeft = offsetX + panelRect.left * scale;
        float syTop = offsetY + panelRect.top * scale;
        float sxRight = offsetX + panelRect.right * scale;
        float syBottom = offsetY + panelRect.bottom * scale;
        float sRad = PANEL_RADIUS * scale;
        clipPath.reset();
        screenPanelRect.set(sxLeft, syTop, sxRight, syBottom);
        clipPath.addRoundRect(screenPanelRect, sRad, sRad, Path.Direction.CW);
        canvas.clipPath(clipPath);
        if (p > 0.02f) {
            int layer = canvas.saveLayerAlpha(sxLeft, syTop, sxRight, syBottom, Math.round(255f * p));
            if (host.home != null) {
                int gen = host.wallpaperGeneration();
                if (backdropTracker.needsRegeneration(gen, vw, vh)) {
                    host.home.overviewRenderer.syncWallpaperGeneration(gen);
                    backdropTracker.markGenerated(gen, vw, vh);
                }
                host.home.overviewRenderer.drawBackdrop(canvas);
            } else {
                canvas.drawColor(DesignTokens.BG_LAYER_1);
            }
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(DesignTokens.GLASS_PANEL_FILL); // 0xB3101722
            canvas.drawRect(sxLeft, syTop, sxRight, syBottom, paint);
            canvas.restoreToCount(layer);
        }
        canvas.restoreToCount(bgSave);

        // Content in 1920x1080 design coordinates
        canvas.save();
        canvas.translate(offsetX, offsetY);
        canvas.scale(scale, scale);

        // 1.5px white 22% border
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        paint.setColor(withAlpha(DesignTokens.GLASS_PANEL_STROKE, p));
        canvas.drawRoundRect(panelRect, PANEL_RADIUS, PANEL_RADIUS, paint);
        paint.setStyle(Paint.Style.FILL);

        float left = panelRect.left + CONTENT_PAD;
        float right = panelRect.right - CONTENT_PAD;
        float contentW = right - left;
        float y = panelRect.top + DesignTokens.SPACE_4;

        // 1. Header & Status row
        drawText(canvas, "控制中心", left, y + 32f, 32f, bold, withAlpha(DesignTokens.TEXT_WHITE, p), Paint.Align.LEFT);
        drawText(canvas, timeText, right, y + 32f, 30f, medium, withAlpha(DesignTokens.TEXT_PRIMARY, p), Paint.Align.RIGHT);
        y += 56f;

        // Status info capsule: Network + signal | real-time TrafficStats speed | available memory
        rect.set(left, y, right, y + 88f);
        paint.setColor(withAlpha(0x30FFFFFF, p));
        canvas.drawRoundRect(rect, DesignTokens.RADIUS_M, DesignTokens.RADIUS_M, paint);
        drawMiniWifi(canvas, left + 26f, y + 30f, withAlpha(networkConnected ? DesignTokens.SUCCESS_FG : DesignTokens.WARNING, p));
        String netDisplay = clipText(networkLabel, contentW * 0.50f, 22f, medium);
        drawText(canvas, netDisplay, left + 50f, y + 37f, 22f, medium, withAlpha(DesignTokens.TEXT_WHITE, p), Paint.Align.LEFT);
        drawText(canvas, "↕ " + speedText, right - 20f, y + 37f, 20f, normal, withAlpha(DesignTokens.ACCENT_LILAC, p), Paint.Align.RIGHT);
        String memLine = memoryText.isEmpty() ? "Marco TV 控制面板" : memoryText;
        drawText(canvas, memLine, left + 22f, y + 71f, 20f, normal, withAlpha(DesignTokens.TEXT_SECONDARY, p), Paint.Align.LEFT);
        String sigText = networkConnected ? (wifiLevel >= 3 ? "信号强" : wifiLevel == 2 ? "信号良好" : wifiLevel == 1 ? "信号一般" : "信号弱") : "未联网";
        drawText(canvas, sigText, right - 20f, y + 71f, 20f, normal, withAlpha(DesignTokens.TEXT_SECONDARY, p), Paint.Align.RIGHT);
        y += 88f + DesignTokens.SPACE_3;

        // 2. Large sliders (Volume always; Brightness only if writable)
        boolean volFocus = model.isFocused(ControlCenterModel.ROW_VOLUME, 0);
        String volRight = model.isVolumeReadbackUnchanged()
                ? model.volumePercent() + "% · 系统限制"
                : model.volumePercent() + "%";
        volBarRect.set(left, y, right, y + 104f);
        drawSliderCard(canvas, volBarRect, "媒体音量", volRight, model.volumePercent() / 100f, volFocus, true, p);
        y += 104f + DesignTokens.SPACE_2;

        if (model.isBrightnessVisible()) {
            boolean brightFocus = model.isFocused(ControlCenterModel.ROW_BRIGHTNESS, 0);
            String brightRight = model.isBrightnessReadbackUnchanged()
                    ? model.brightnessPercent() + "% · 系统限制"
                    : model.brightnessPercent() + "%";
            brightBarRect.set(left, y, right, y + 104f);
            drawSliderCard(canvas, brightBarRect, "屏幕亮度", brightRight, model.brightnessPercent() / 100f, brightFocus, false, p);
            y += 104f + DesignTokens.SPACE_3;
        } else {
            brightBarRect.setEmpty();
            y += DesignTokens.SPACE_2;
        }

        // 3. 5 Circular Shortcuts with labels beneath
        drawText(canvas, "快捷功能", left + 4f, y + 20f, 21f, medium, withAlpha(DesignTokens.TEXT_SECONDARY, p), Paint.Align.LEFT);
        y += 36f;
        float slotW = contentW / 5f;
        float circleR = 39f;
        for (int i = 0; i < ControlCenterModel.SHORTCUT_LABELS.length; i++) {
            float cx = left + slotW * (i + 0.5f);
            float cy = y + circleR + 4f;
            boolean focused = model.isFocused(ControlCenterModel.ROW_SHORTCUTS, i);
            shortcutRects[i].set(cx - slotW * 0.48f, y, cx + slotW * 0.48f, y + 124f);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(focused ? DesignTokens.FOCUS_WHITE : 0x26FFFFFF, p));
            canvas.drawCircle(cx, cy, focused ? circleR + 3f : circleR, paint);
            if (focused) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2.4f);
                paint.setColor(withAlpha(DesignTokens.ACCENT, p));
                canvas.drawCircle(cx, cy, circleR + 5f, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            int iconColor = withAlpha(focused ? DesignTokens.FOCUS_INK : DesignTokens.TEXT_WHITE, p);
            drawShortcutIcon(canvas, i, cx, cy, iconColor);
            drawText(canvas, ControlCenterModel.SHORTCUT_LABELS[i], cx, cy + circleR + 30f, 19f,
                    focused ? bold : normal,
                    withAlpha(focused ? DesignTokens.TEXT_WHITE : DesignTokens.TEXT_SECONDARY, p),
                    Paint.Align.CENTER);
        }
        y += 136f + DesignTokens.SPACE_2;

        // 4. Horizontal Action Cards (3 cards)
        drawText(canvas, "常用入口", left + 4f, y + 20f, 21f, medium, withAlpha(DesignTokens.TEXT_SECONDARY, p), Paint.Align.LEFT);
        y += 36f;
        float cardGap = 14f;
        float cardW = (contentW - cardGap * 2f) / 3f;
        float cardH = 112f;
        for (int i = 0; i < ControlCenterModel.CARD_LABELS.length; i++) {
            float cl = left + i * (cardW + cardGap);
            cardRects[i].set(cl, y, cl + cardW, y + cardH);
            boolean focused = model.isFocused(ControlCenterModel.ROW_CARDS, i);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(focused ? DesignTokens.FOCUS_WHITE : 0x24FFFFFF, p));
            canvas.drawRoundRect(cardRects[i], DesignTokens.RADIUS_M, DesignTokens.RADIUS_M, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(focused ? 2.2f : 1.2f);
            paint.setColor(withAlpha(focused ? DesignTokens.ACCENT : 0x2EFFFFFF, p));
            canvas.drawRoundRect(cardRects[i], DesignTokens.RADIUS_M, DesignTokens.RADIUS_M, paint);
            paint.setStyle(Paint.Style.FILL);

            int fg = withAlpha(focused ? DesignTokens.FOCUS_INK : DesignTokens.TEXT_WHITE, p);
            drawCardIcon(canvas, i, cardRects[i].centerX(), y + 38f, fg);
            drawText(canvas, ControlCenterModel.CARD_LABELS[i], cardRects[i].centerX(), y + 88f, 20f,
                    focused ? bold : medium, fg, Paint.Align.CENTER);
        }
        y += cardH + DesignTokens.SPACE_3;

        // 5. Optional Update Capsule at bottom
        if (model.isUpdateVisible()) {
            boolean updFocus = model.isFocused(ControlCenterModel.ROW_UPDATE, 0);
            float updTop = Math.min(y, panelRect.bottom - 118f);
            updateRect.set(left, updTop, right, updTop + 62f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(updFocus ? DesignTokens.FOCUS_WHITE : DesignTokens.ACCENT_BADGE_BG, p));
            canvas.drawRoundRect(updateRect, 31f, 31f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(updFocus ? 2f : 1.5f);
            paint.setColor(withAlpha(updFocus ? DesignTokens.ACCENT : DesignTokens.ACCENT_BADGE_STROKE, p));
            canvas.drawRoundRect(updateRect, 31f, 31f, paint);
            paint.setStyle(Paint.Style.FILL);
            drawText(canvas, "发现新版 · 更新到 " + model.updateVersion(), updateRect.centerX(), updateRect.centerY() + 8f,
                    22f, bold, withAlpha(updFocus ? DesignTokens.FOCUS_INK : DesignTokens.ACCENT_BADGE_FG, p), Paint.Align.CENTER);
        } else {
            updateRect.setEmpty();
        }

        // Bottom remote hint
        drawText(canvas, "方向键选择 · 左右调滑块 · 返回/左键关闭", panelRect.centerX(), panelRect.bottom - 20f,
                18f, normal, withAlpha(DesignTokens.TEXT_MUTED, p), Paint.Align.CENTER);

        canvas.restore();
    }

    private void drawSliderCard(Canvas canvas, RectF bounds, String title, String valueLabel,
                                float fraction, boolean focused, boolean volumeIcon, float alpha) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(withAlpha(focused ? 0x36FFFFFF : 0x20FFFFFF, alpha));
        canvas.drawRoundRect(bounds, DesignTokens.RADIUS_M, DesignTokens.RADIUS_M, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(focused ? 2.4f : 1.2f);
        paint.setColor(withAlpha(focused ? DesignTokens.FOCUS_STROKE : 0x24FFFFFF, alpha));
        canvas.drawRoundRect(bounds, DesignTokens.RADIUS_M, DesignTokens.RADIUS_M, paint);
        paint.setStyle(Paint.Style.FILL);

        float pad = 22f;
        int titleColor = withAlpha(DesignTokens.TEXT_WHITE, alpha);
        if (volumeIcon) drawSpeakerIcon(canvas, bounds.left + pad + 12f, bounds.top + 32f, titleColor);
        else drawSunIcon(canvas, bounds.left + pad + 12f, bounds.top + 32f, titleColor);
        drawText(canvas, title, bounds.left + pad + 36f, bounds.top + 39f, 22f, medium, titleColor, Paint.Align.LEFT);
        drawText(canvas, valueLabel, bounds.right - pad, bounds.top + 39f, 21f, medium,
                withAlpha(focused ? DesignTokens.ACCENT_LILAC : DesignTokens.TEXT_SECONDARY, alpha), Paint.Align.RIGHT);

        // Progress track
        float trackLeft = bounds.left + pad;
        float trackRight = bounds.right - pad;
        float trackTop = bounds.top + 62f;
        float trackH = 22f;
        rect.set(trackLeft, trackTop, trackRight, trackTop + trackH);
        paint.setColor(withAlpha(0x38000000, alpha));
        canvas.drawRoundRect(rect, 11f, 11f, paint);

        float clamped = Math.max(0f, Math.min(1f, fraction));
        float fillRight = trackLeft + Math.max(trackH, (trackRight - trackLeft) * clamped);
        if (clamped > 0.005f) {
            rect.set(trackLeft, trackTop, Math.min(trackRight, fillRight), trackTop + trackH);
            paint.setColor(withAlpha(focused ? DesignTokens.FOCUS_WHITE : DesignTokens.ACCENT, alpha));
            canvas.drawRoundRect(rect, 11f, 11f, paint);
        }
    }

    private void drawMiniWifi(Canvas canvas, float cx, float cy, int color) {
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(cx, cy + 7f, 2.2f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 1; i <= 3; i++) {
            float r = 3.5f + i * 4.2f;
            rect.set(cx - r, cy + 7f - r, cx + r, cy + 7f + r);
            canvas.drawArc(rect, 228f, 84f, false, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSpeakerIcon(Canvas canvas, float cx, float cy, int color) {
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        iconPath.reset();
        iconPath.moveTo(cx - 10f, cy - 4f);
        iconPath.lineTo(cx - 4f, cy - 4f);
        iconPath.lineTo(cx + 2f, cy - 10f);
        iconPath.lineTo(cx + 2f, cy + 10f);
        iconPath.lineTo(cx - 4f, cy + 4f);
        iconPath.lineTo(cx - 10f, cy + 4f);
        iconPath.close();
        canvas.drawPath(iconPath, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        rect.set(cx - 1f, cy - 6f, cx + 9f, cy + 6f);
        canvas.drawArc(rect, -45f, 90f, false, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawSunIcon(Canvas canvas, float cx, float cy, int color) {
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(cx, cy, 5.2f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 8; i++) {
            double ang = i * Math.PI / 4.0;
            float cos = (float) Math.cos(ang), sin = (float) Math.sin(ang);
            canvas.drawLine(cx + cos * 7.8f, cy + sin * 7.8f, cx + cos * 11f, cy + sin * 11f, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawShortcutIcon(Canvas canvas, int index, float cx, float cy, int color) {
        paint.setColor(color);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        if (index == ControlCenterModel.SHORTCUT_INPUTS) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.6f);
            rect.set(cx - 12f, cy - 10f, cx + 13f, cy + 10f);
            canvas.drawRoundRect(rect, 4f, 4f, paint);
            canvas.drawLine(cx - 16f, cy, cx + 2f, cy, paint);
            canvas.drawLine(cx - 3f, cy - 5f, cx + 2f, cy, paint);
            canvas.drawLine(cx - 3f, cy + 5f, cx + 2f, cy, paint);
        } else if (index == ControlCenterModel.SHORTCUT_CAST) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.6f);
            rect.set(cx - 13f, cy - 10f, cx + 13f, cy + 8f);
            canvas.drawRoundRect(rect, 3.5f, 3.5f, paint);
            for (int r = 1; r <= 2; r++) {
                float rad = r * 5.2f;
                rect.set(cx - 13f - rad, cy + 8f - rad, cx - 13f + rad, cy + 8f + rad);
                canvas.drawArc(rect, 270f, 90f, false, paint);
            }
        } else if (index == ControlCenterModel.SHORTCUT_CONNECT) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.5f);
            rect.set(cx - 13f, cy - 10f, cx + 5f, cy + 4f);
            canvas.drawRoundRect(rect, 3f, 3f, paint);
            rect.set(cx + 2f, cy - 4f, cx + 13f, cy + 12f);
            canvas.drawRoundRect(rect, 3f, 3f, paint);
        } else if (index == ControlCenterModel.SHORTCUT_RECENTS) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.5f);
            rect.set(cx - 12f, cy - 8f, cx + 4f, cy + 6f);
            canvas.drawRoundRect(rect, 3.5f, 3.5f, paint);
            rect.set(cx - 4f, cy - 4f, cx + 12f, cy + 10f);
            canvas.drawRoundRect(rect, 3.5f, 3.5f, paint);
        } else {
            // Ambient / Screensaver moon icon
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.6f);
            rect.set(cx - 11f, cy - 11f, cx + 11f, cy + 11f);
            canvas.drawArc(rect, 40f, 260f, false, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(cx + 5f, cy - 5f, 2.5f, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawCardIcon(Canvas canvas, int index, float cx, float cy, int color) {
        paint.setColor(color);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        if (index == ControlCenterModel.CARD_WIFI) {
            drawMiniWifi(canvas, cx, cy - 2f, color);
        } else if (index == ControlCenterModel.CARD_MAGIC) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.4f);
            rect.set(cx - 13f, cy - 10f, cx + 5f, cy + 4f);
            canvas.drawRoundRect(rect, 3.5f, 3.5f, paint);
            rect.set(cx - 4f, cy - 3f, cx + 13f, cy + 11f);
            canvas.drawRoundRect(rect, 3.5f, 3.5f, paint);
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.4f);
            canvas.drawCircle(cx, cy, 6.5f, paint);
            for (int i = 0; i < 8; i++) {
                double ang = i * Math.PI / 4.0;
                float cos = (float) Math.cos(ang), sin = (float) Math.sin(ang);
                canvas.drawLine(cx + cos * 8.2f, cy + sin * 8.2f, cx + cos * 11.2f, cy + sin * 11.2f, paint);
            }
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawText(Canvas canvas, String text, float x, float y, float size,
                          Typeface font, int color, Paint.Align align) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setTypeface(font);
        paint.setTextSize(size);
        paint.setTextAlign(align);
        canvas.drawText(text, x, y, paint);
    }

    private String clipText(String value, float maxWidth, float size, Typeface font) {
        paint.setTypeface(font);
        paint.setTextSize(size);
        if (paint.measureText(value) <= maxWidth) return value;
        int end = value.length();
        while (end > 0 && paint.measureText(value.substring(0, end) + "…") > maxWidth) {
            end = value.offsetByCodePoints(end, -1);
        }
        return value.substring(0, end) + "…";
    }

    private static int withAlpha(int color, float alpha01) {
        int a = Math.max(0, Math.min(255, Math.round(Color.alpha(color) * Math.max(0f, Math.min(1f, alpha01)))));
        return (color & DesignTokens.RGB_MASK) | (a << 24);
    }
}
