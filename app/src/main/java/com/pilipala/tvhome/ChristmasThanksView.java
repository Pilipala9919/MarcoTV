// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Scheme A Pixar-grade 3D Christmas Thank-You Hybrid Stage for Android TV (API 23+).
 *
 * <p>Architecture:
 * 1. Hardware-composited {@link TextureView} driven by an {@link EGL14} / {@link GLES20} cinema
 *    shader over bundled high-efficiency WebP Pixar renders (~196 KiB total in {@code assets/christmas/}):
 *    - Act 1 (0s–5.35s): 3D snow-laden illuminated pine tree morphs via a helical flow field and
 *      golden-lilac shockwave into the 3D frosted-crystal MarcoTV stacked-cards sculpture.
 *    - Act 2 (5.35s–8.55s): 9-tap directional motion-blur whip-pan to Pixar Santa & furry reindeer
 *      sleigh with warm lantern flicker and camera push-in as Santa offers a wax-sealed letter.
 *    - Act 3 (8.55s+): Optical {@code f/1.4} rack-focus bokeh transition as the 3D cotton-parchment
 *      envelope floats to center stage and hovers awaiting the TV remote confirm key.
 *    If EGL/GLES20 fails on any legacy or software GPU driver, seamlessly degrades to 2D Canvas
 *    scene composition with zero black screen.
 * 2. Zero-allocation {@link Choreographer}-driven 2D overlay {@link View} rendering pre-allocated
 *    primitive particle pools (helical stardust vortex, 3-depth bokeh snowfall, wax-seal shatter
 *    embers), canonical MarcoTV brand lockups ({@code v1.1.0 @ a2f48dd}), upward-hinged 3D envelope
 *    unfolding, and razor-sharp 10-foot TV typography on cotton-fiber parchment stationery.
 */
final class ChristmasThanksView extends FrameLayout implements Choreographer.FrameCallback {
    private static final float VIRTUAL_W = 1920f;
    private static final float VIRTUAL_H = 1080f;
    private static final float HOVER_HOLD_SEC = 10.35f;
    private static final float SKIP_TO_HOVER_SEC = 9.85f;
    private static final float MIN_READ_BEFORE_DISMISS_SEC = 1.05f;
    private static final float DISMISS_FADE_SEC = 0.48f;

    /**
     * Pure deterministic remote/touch interaction controller so paired ACTION_DOWN/UP rules
     * (preventing stray key-up activation) and Act 1/2/3 transitions are offline unit-testable.
     */
    static final class InteractionController {
        static final int ACTION_NONE = 0;
        static final int ACTION_SKIP_TO_HOVER = 1;
        static final int ACTION_OPEN_ENVELOPE = 2;
        static final int ACTION_START_DISMISS = 3;

        private boolean confirmDownTracked;
        private boolean opened;
        private boolean dismissing;
        private double openAtLiveSec = -1.0;
        private double dismissAtLiveSec = -1.0;

        static boolean isConfirmKey(int keyCode) {
            return keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                    || keyCode == KeyEvent.KEYCODE_ENTER
                    || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                    || keyCode == KeyEvent.KEYCODE_BUTTON_A
                    || keyCode == KeyEvent.KEYCODE_SPACE;
        }

        void resetKeyTracking() {
            confirmDownTracked = false;
        }

        void onConfirmKeyDown(int repeatCount) {
            if (repeatCount == 0) {
                confirmDownTracked = true;
            }
        }

        int onConfirmKeyUp(boolean canceled, float timelineSec, float liveSec) {
            return onConfirmKeyUp(canceled, (double) timelineSec, (double) liveSec);
        }

        int onConfirmKeyUp(boolean canceled, double timelineSec, double liveSec) {
            if (!confirmDownTracked) {
                return ACTION_NONE;
            }
            confirmDownTracked = false;
            if (canceled || !Double.isFinite(timelineSec) || !Double.isFinite(liveSec)) {
                return ACTION_NONE;
            }
            return triggerPrimary(timelineSec, liveSec);
        }

        int triggerPrimary(float timelineSec, float liveSec) {
            return triggerPrimary((double) timelineSec, (double) liveSec);
        }

        int triggerPrimary(double timelineSec, double liveSec) {
            if (dismissing || !Double.isFinite(timelineSec) || !Double.isFinite(liveSec)) {
                return ACTION_NONE;
            }
            double safeLive = Math.max(0.0, liveSec);
            if (!opened) {
                if (timelineSec < 9.05) {
                    return ACTION_SKIP_TO_HOVER;
                }
                opened = true;
                openAtLiveSec = safeLive;
                return ACTION_OPEN_ENVELOPE;
            }
            if (safeLive - openAtLiveSec < MIN_READ_BEFORE_DISMISS_SEC) {
                return ACTION_NONE;
            }
            dismissing = true;
            dismissAtLiveSec = safeLive;
            return ACTION_START_DISMISS;
        }

        int triggerBack(float liveSec) {
            return triggerBack((double) liveSec);
        }

        int triggerBack(double liveSec) {
            confirmDownTracked = false;
            if (dismissing || !Double.isFinite(liveSec)) return ACTION_NONE;
            dismissing = true;
            dismissAtLiveSec = Math.max(0.0, liveSec);
            return ACTION_START_DISMISS;
        }

        boolean isOpened() {
            return opened;
        }

        boolean isDismissing() {
            return dismissing;
        }

        float openElapsed(double liveSec) {
            return opened && Double.isFinite(liveSec) ? (float) Math.max(0.0, liveSec - openAtLiveSec) : -1f;
        }

        float dismissElapsed(double liveSec) {
            return dismissing && Double.isFinite(liveSec) ? (float) Math.max(0.0, liveSec - dismissAtLiveSec) : -1f;
        }
    }

    private final Runnable onDismissCallback;
    private boolean dismissFired;
    private final InteractionController interaction = new InteractionController();

    private final String headlineText;
    private final String buttonLabel;
    private final String[] bodyLines;

    private Bitmap bmpPine;
    private Bitmap bmpCards;
    private Bitmap bmpSanta;
    private Bitmap bmpBokeh;
    private Bitmap bmpPocket;
    private Bitmap bmpFlap;
    private Bitmap bmpSeal;
    private Bitmap bmpPaper;
    private Bitmap bmpLockWhite;
    private Bitmap bmpLockInk;
    private final Object assetLock = new Object();
    private boolean assetsReleased;
    private boolean detached;
    private int activeGlAssetReaders;

    private final TextureView glTextureView;
    private final OverlayStageView overlayView;
    private GlCinemaThread glThread;
    private volatile boolean glHealthy;

    private boolean running;
    private long lastFrameNanos;
    private double liveTimeSec;
    private double timelineOffsetSec;

    // Pre-allocated particle pools (zero per-frame allocations)
    private int seedState = 0x20261225;
    private final int snowCount;
    private final float[] snowX;
    private final float[] snowY;
    private final float[] snowR;
    private final float[] snowVy;
    private final float[] snowAmp;
    private final float[] snowFreq;
    private final float[] snowPhase;
    private final float[] snowAlpha;
    private final boolean[] snowBokeh;

    private final int vortexCount;
    private final float[] vortexSx;
    private final float[] vortexSy;
    private final float[] vortexTx;
    private final float[] vortexTy;
    private final float[] vortexArc;
    private final float[] vortexR;
    private final float[] vortexDelay;
    private final int[] vortexRgb;

    private static final int EMBER_COUNT = 42;
    private final float[] emberCos = new float[EMBER_COUNT];
    private final float[] emberSin = new float[EMBER_COUNT];
    private final float[] emberSpd = new float[EMBER_COUNT];
    private final float[] emberR = new float[EMBER_COUNT];
    private final boolean[] emberGold = new boolean[EMBER_COUNT];

    ChristmasThanksView(MainActivity host, String titleText, String messageText,
                        String dismissText, final Runnable onDismiss) {
        super(host);
        this.onDismissCallback = onDismiss;
        TvFocusGuards.allowFocusOverflow(this);
        setBackgroundColor(0xFF0B0B18);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClickable(true);

        this.headlineText = (titleText == null || titleText.trim().isEmpty())
                ? "圣诞快乐 · 感谢每一位陪伴 MarcoTV 的你"
                : titleText.trim();
        this.buttonLabel = (dismissText == null || dismissText.trim().isEmpty() || "我知道了".equals(dismissText))
                ? "收下祝福 · 回到桌面"
                : dismissText.trim();
        this.bodyLines = splitGreetingLines(cleanBodyMessage(messageText));

        int tier = host != null && host.home != null
                ? host.home.appearanceCache.effectivePerformanceTier : 0;
        this.snowCount = tier >= 2 ? 36 : (tier == 1 ? 60 : 88);
        this.vortexCount = tier >= 2 ? 72 : (tier == 1 ? 130 : 196);

        snowX = new float[snowCount];
        snowY = new float[snowCount];
        snowR = new float[snowCount];
        snowVy = new float[snowCount];
        snowAmp = new float[snowCount];
        snowFreq = new float[snowCount];
        snowPhase = new float[snowCount];
        snowAlpha = new float[snowCount];
        snowBokeh = new boolean[snowCount];

        vortexSx = new float[vortexCount];
        vortexSy = new float[vortexCount];
        vortexTx = new float[vortexCount];
        vortexTy = new float[vortexCount];
        vortexArc = new float[vortexCount];
        vortexR = new float[vortexCount];
        vortexDelay = new float[vortexCount];
        vortexRgb = new int[vortexCount];

        seedParticles();
        loadBundledAssets(host, tier >= 2);

        glTextureView = new TextureView(host);
        glTextureView.setOpaque(true);
        glTextureView.setFocusable(false);
        glTextureView.setClickable(false);
        glTextureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override
            public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                startGlThread(surface, width, height);
            }

            @Override
            public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                if (glThread != null) {
                    glThread.updateSize(width, height);
                }
            }

            @Override
            public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                return stopGlThread(true);
            }

            @Override
            public void onSurfaceTextureUpdated(SurfaceTexture surface) {
            }
        });
        addView(glTextureView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        overlayView = new OverlayStageView(host);
        overlayView.setFocusable(false);
        overlayView.setClickable(false);
        addView(overlayView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        setOnClickListener(v -> handleTapOrClick());
    }

    private float nextRand() {
        int x = seedState;
        x ^= (x << 13);
        x ^= (x >>> 17);
        x ^= (x << 5);
        seedState = (x == 0) ? 0x6D2B79F5 : x;
        return ((seedState >>> 8) & 0x00FFFFFF) / (float) 0x01000000;
    }

    private void seedParticles() {
        for (int i = 0; i < snowCount; i++) {
            float depth = nextRand();
            boolean bokeh = depth > 0.84f;
            snowX[i] = nextRand() * VIRTUAL_W;
            snowY[i] = nextRand() * VIRTUAL_H;
            snowR[i] = bokeh ? (8f + nextRand() * 11f) : (1.5f + depth * 3.8f);
            snowVy[i] = 24f + depth * 58f;
            snowAmp[i] = 16f + nextRand() * 34f;
            snowFreq[i] = 0.45f + nextRand() * 0.85f;
            snowPhase[i] = nextRand() * 6.2831855f;
            snowAlpha[i] = bokeh ? (0.12f + nextRand() * 0.13f) : (0.20f + depth * 0.46f);
            snowBokeh[i] = bokeh;
        }
        for (int i = 0; i < vortexCount; i++) {
            int tier = i % 3;
            float baseY = tier == 0 ? -155f : (tier == 1 ? -15f : 135f);
            float spread = tier == 0 ? 95f : (tier == 1 ? 165f : 235f);
            vortexSx[i] = VIRTUAL_W * 0.50f + (nextRand() - 0.5f) * spread * 2f;
            vortexSy[i] = VIRTUAL_H * 0.50f + baseY + (nextRand() - 0.5f) * 90f;
            vortexTx[i] = VIRTUAL_W * 0.345f + (nextRand() - 0.5f) * 320f;
            vortexTy[i] = VIRTUAL_H * 0.51f + (nextRand() - 0.5f) * 320f;
            vortexArc[i] = (nextRand() - 0.5f) * 190f;
            vortexR[i] = 1.8f + nextRand() * 4.4f;
            vortexDelay[i] = nextRand() * 0.28f;
            vortexRgb[i] = (i % 5 == 0) ? 0xD2AFFF : ((i % 7 == 0) ? 0x87EEC6 : 0xFFE08E);
        }
        for (int i = 0; i < EMBER_COUNT; i++) {
            float ang = (i / (float) EMBER_COUNT) * 6.2831855f + (nextRand() - 0.5f) * 0.16f;
            emberCos[i] = (float) Math.cos(ang);
            emberSin[i] = (float) Math.sin(ang);
            emberSpd[i] = 120f + nextRand() * 320f;
            emberR[i] = 2.4f + nextRand() * 5.2f;
            emberGold[i] = (i % 3 != 0);
        }
    }

    private void loadBundledAssets(Context context, boolean lowRamSample) {
        int sceneSample = lowRamSample ? 2 : 1;
        bmpPine = decodeAsset(context, "christmas/pine.webp", false, sceneSample);
        bmpCards = decodeAsset(context, "christmas/cards.webp", false, sceneSample);
        bmpSanta = decodeAsset(context, "christmas/santa.webp", false, sceneSample);
        bmpBokeh = decodeAsset(context, "christmas/bokeh.webp", false, sceneSample);
        bmpPocket = decodeAsset(context, "christmas/pocket.webp", true, 1);
        bmpFlap = decodeAsset(context, "christmas/flap.webp", true, 1);
        bmpSeal = decodeAsset(context, "christmas/seal.webp", true, 1);
        bmpPaper = decodeAsset(context, "christmas/paper.webp", false, sceneSample);
        bmpLockWhite = decodeAsset(context, "brand/tv-wordmark-white.png", true, 1);
        bmpLockInk = decodeAsset(context, "brand/tv-wordmark-ink.png", true, 1);
    }

    private static Bitmap decodeAsset(Context context, String path, boolean alpha, int sampleSize) {
        try (InputStream in = context.getAssets().open(path)) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inScaled = false;
            opts.inSampleSize = Math.max(1, sampleSize);
            opts.inPreferredConfig = alpha ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
            return BitmapFactory.decodeStream(in, null, opts);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String cleanBodyMessage(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return "从第一行代码到客厅亮起的每一块屏幕，感谢你的信任、包容与真诚反馈。\n"
                    + "因为有你们的陪伴，这方纯净、流畅、免费的电视桌面才有了温度。\n"
                    + "愿今夜飘雪与暖光常伴左右，祝你与家人圣诞快乐、平安喜乐、万事胜意！";
        }
        String trimmed = raw.trim();
        int sigIdx = trimmed.indexOf("—— Pilipala");
        if (sigIdx >= 0) {
            trimmed = trimmed.substring(0, sigIdx).trim();
        }
        return trimmed.isEmpty()
                ? "感谢你的信任与陪伴，祝你与家人圣诞快乐、平安喜乐！"
                : trimmed;
    }

    private static String[] splitGreetingLines(String text) {
        List<String> out = new ArrayList<>(4);
        String[] paragraphs = text.replace("\r\n", "\n").split("\n+");
        for (String para : paragraphs) {
            String p = para.trim();
            if (p.isEmpty()) continue;
            while (p.length() > 36 && out.size() < 4) {
                int cut = findBreakIndex(p, 35);
                out.add(p.substring(0, cut).trim());
                p = p.substring(cut).trim();
            }
            if (!p.isEmpty() && out.size() < 4) {
                out.add(p);
            }
        }
        if (out.isEmpty()) {
            out.add("感谢你的信任与陪伴，祝你与家人圣诞快乐、平安喜乐！");
        }
        return out.toArray(new String[0]);
    }

    private static int findBreakIndex(String s, int target) {
        int cut = Math.min(target, s.length());
        for (int i = Math.min(target, s.length() - 1); i >= 18; i--) {
            char c = s.charAt(i);
            if (c == '，' || c == '。' || c == '；' || c == '！' || c == '、' || c == ' ') {
                cut = i + 1;
                break;
            }
        }
        if (cut > 0 && cut < s.length()
                && Character.isHighSurrogate(s.charAt(cut - 1))
                && Character.isLowSurrogate(s.charAt(cut))) {
            cut--;
        }
        return Math.max(1, cut);
    }

    void requestInitialFocus() {
        post(this::requestFocus);
    }

    private double currentTimelineSec() {
        double raw = liveTimeSec + timelineOffsetSec;
        if (!interaction.isOpened() && raw > HOVER_HOLD_SEC) {
            return HOVER_HOLD_SEC;
        }
        return raw;
    }

    private void applyInteractionAction(int action) {
        if (action == InteractionController.ACTION_SKIP_TO_HOVER) {
            double raw = liveTimeSec + timelineOffsetSec;
            if (raw < SKIP_TO_HOVER_SEC) {
                timelineOffsetSec = SKIP_TO_HOVER_SEC - liveTimeSec;
            }
            overlayView.invalidate();
        } else if (action == InteractionController.ACTION_OPEN_ENVELOPE
                || action == InteractionController.ACTION_START_DISMISS) {
            overlayView.invalidate();
        }
    }

    private void handleTapOrClick() {
        int act = interaction.triggerPrimary(currentTimelineSec(), liveTimeSec);
        applyInteractionAction(act);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (InteractionController.isConfirmKey(keyCode)) {
            interaction.onConfirmKeyDown(event == null ? 0 : event.getRepeatCount());
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE) {
            if (event != null && event.getRepeatCount() == 0) {
                applyInteractionAction(interaction.triggerBack(liveTimeSec));
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (InteractionController.isConfirmKey(keyCode)) {
            boolean canceled = event != null && event.isCanceled();
            int act = interaction.onConfirmKeyUp(canceled, currentTimelineSec(), liveTimeSec);
            applyInteractionAction(act);
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (!hasWindowFocus) {
            interaction.resetKeyTracking();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event != null && event.getActionMasked() == MotionEvent.ACTION_UP) {
            performClick();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        synchronized (assetLock) {
            detached = false;
        }
        if (!running && !dismissFired && getWindowVisibility() == View.VISIBLE) {
            running = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(this);
        }
        if (glTextureView.isAvailable() && glThread == null && glTextureView.getSurfaceTexture() != null) {
            startGlThread(glTextureView.getSurfaceTexture(), glTextureView.getWidth(), glTextureView.getHeight());
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != View.VISIBLE) {
            if (running) {
                running = false;
                Choreographer.getInstance().removeFrameCallback(this);
            }
        } else if (isAttachedToWindow() && !detached && !dismissFired && !running) {
            running = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        interaction.resetKeyTracking();
        Choreographer.getInstance().removeFrameCallback(this);
        synchronized (assetLock) {
            detached = true;
        }
        stopGlThread(false);
        synchronized (assetLock) {
            if (activeGlAssetReaders == 0) {
                releaseAssetsLocked();
            }
        }
        super.onDetachedFromWindow();
    }

    private void releaseAssetsLocked() {
        if (assetsReleased) return;
        assetsReleased = true;
        bmpPine = recycleQuietly(bmpPine);
        bmpCards = recycleQuietly(bmpCards);
        bmpSanta = recycleQuietly(bmpSanta);
        bmpBokeh = recycleQuietly(bmpBokeh);
        bmpPocket = recycleQuietly(bmpPocket);
        bmpFlap = recycleQuietly(bmpFlap);
        bmpSeal = recycleQuietly(bmpSeal);
        bmpPaper = recycleQuietly(bmpPaper);
        bmpLockWhite = recycleQuietly(bmpLockWhite);
        bmpLockInk = recycleQuietly(bmpLockInk);
    }

    private static Bitmap recycleQuietly(Bitmap b) {
        if (b != null && !b.isRecycled()) {
            b.recycle();
        }
        return null;
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running) return;
        double dt = (lastFrameNanos == 0L) ? (1.0 / 60.0)
                : Math.min(0.05, Math.max(0.001, (frameTimeNanos - lastFrameNanos) * 1e-9));
        lastFrameNanos = frameTimeNanos;
        liveTimeSec += dt;

        float dismissElapsed = interaction.dismissElapsed(liveTimeSec);
        if (dismissElapsed >= DISMISS_FADE_SEC) {
            running = false;
            if (!dismissFired) {
                dismissFired = true;
                if (onDismissCallback != null) {
                    onDismissCallback.run();
                }
            }
            return;
        }

        float t = (float) Math.min(10000.0, currentTimelineSec());
        float dismissFactor = dismissElapsed >= 0f ? (1f - easeInOutCubic(dismissElapsed / DISMISS_FADE_SEC)) : 1f;
        float fadeIn = easeOutCubic(t / 0.65f) * dismissFactor;
        float morph = easeInOutCubic((t - 2.35f) / 1.75f);
        float pan = easeInOutCubic((t - 5.35f) / 1.05f);
        float santaZoom = 1.0f + 0.125f * easeInOutCubic((t - 5.9f) / 2.8f);
        float rackFocus = easeInOutCubic((t - 8.55f) / 1.25f);

        if (glThread != null) {
            // Keep uTime bounded (< 635s) once past Act 1 zoom ramps so mediump FP16 GPUs never overflow.
            float shaderTime = t < 6.5f ? t : (float) (6.5 + ((liveTimeSec - 6.5) % 628.3185307179586));
            glThread.submitFrame(shaderTime, fadeIn, morph, pan, santaZoom, rackFocus);
        }
        overlayView.invalidate();
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void startGlThread(SurfaceTexture st, int width, int height) {
        stopGlThread(false);
        synchronized (assetLock) {
            if (detached || assetsReleased || bmpPine == null || bmpCards == null || bmpSanta == null || bmpBokeh == null) {
                glHealthy = false;
                return;
            }
            activeGlAssetReaders++;
            glThread = new GlCinemaThread(st, Math.max(1, width), Math.max(1, height));
        }
        try {
            glThread.start();
        } catch (RuntimeException startErr) {
            synchronized (assetLock) {
                activeGlAssetReaders = Math.max(0, activeGlAssetReaders - 1);
                glThread = null;
            }
            glHealthy = false;
        }
    }

    /**
     * Requests the GL thread to stop and waits up to 350 ms.
     *
     * @param fromSurfaceDestroy true when called from {@code onSurfaceTextureDestroyed}; if the
     *     worker thread is still unwinding a slow driver call, returns {@code false} and transfers
     *     {@link SurfaceTexture#release()} responsibility to the GL thread's {@code finally} block
     *     so native EGL never touches a freed {@code BufferQueueProducer}.
     */
    private boolean stopGlThread(boolean fromSurfaceDestroy) {
        GlCinemaThread t = glThread;
        glThread = null;
        glHealthy = false;
        if (t == null) {
            return true;
        }
        t.requestStop();
        try {
            t.join(350L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        if (t.isAlive()) {
            if (fromSurfaceDestroy) {
                return !t.tryAdoptSurfaceReleaseOnExit();
            }
            return false;
        }
        return true;
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float easeOutCubic(float t) {
        float c = clamp01(t);
        float inv = 1f - c;
        return 1f - inv * inv * inv;
    }

    private static float easeInOutCubic(float t) {
        float c = clamp01(t);
        if (c < 0.5f) {
            return 4f * c * c * c;
        }
        float f = -2f * c + 2f;
        return 1f - (f * f * f) * 0.5f;
    }

    private static float easeOutBack(float t) {
        float c = clamp01(t);
        float c1 = 1.35f;
        float c3 = c1 + 1f;
        float m = c - 1f;
        return 1f + c3 * m * m * m + c1 * m * m;
    }

    /**
     * Dedicated OpenGL ES 2.0 cinema renderer driving helical pine-to-cards morphing,
     * 9-tap directional whip-pan motion blur, sleigh lantern flicker, and f/1.4 rack focus.
     */
    private final class GlCinemaThread extends Thread {
        private static final String VS_SRC =
                "attribute vec2 aPos;\n"
                + "varying vec2 vUv;\n"
                + "void main() {\n"
                + "  vUv = vec2(aPos.x * 0.5 + 0.5, 0.5 - aPos.y * 0.5);\n"
                + "  gl_Position = vec4(aPos, 0.0, 1.0);\n"
                + "}\n";

        private static final String FS_SRC =
                "#ifdef GL_FRAGMENT_PRECISION_HIGH\n"
                + "precision highp float;\n"
                + "#else\n"
                + "precision mediump float;\n"
                + "#endif\n"
                + "varying vec2 vUv;\n"
                + "uniform sampler2D uPine;\n"
                + "uniform sampler2D uCards;\n"
                + "uniform sampler2D uSanta;\n"
                + "uniform sampler2D uBokeh;\n"
                + "uniform float uTime;\n"
                + "uniform float uFadeIn;\n"
                + "uniform float uMorph;\n"
                + "uniform float uPan;\n"
                + "uniform float uSantaZoom;\n"
                + "uniform float uRackFocus;\n"
                + "vec2 zoomAt(vec2 uv, vec2 center, float zoom) {\n"
                + "  return (uv - center) / zoom + center;\n"
                + "}\n"
                + "vec2 rotateAround(vec2 uv, vec2 center, float ang) {\n"
                + "  vec2 p = (uv - center) * vec2(1.7777778, 1.0);\n"
                + "  float c = cos(ang);\n"
                + "  float s = sin(ang);\n"
                + "  vec2 r = vec2(p.x * c - p.y * s, p.x * s + p.y * c);\n"
                + "  return r * vec2(0.5625, 1.0) + center;\n"
                + "}\n"
                + "void main() {\n"
                + "  float pineZoom = 1.0 + 0.065 * clamp(uTime / 3.4, 0.0, 1.0);\n"
                + "  vec2 pineCenter = vec2(0.50, 0.50);\n"
                + "  vec2 cardCenter = vec2(0.345, 0.51);\n"
                + "  vec2 flowCenter = mix(pineCenter, cardCenter, uMorph);\n"
                + "  vec2 aspectDelta = (vUv - flowCenter) * vec2(1.7777778, 1.0);\n"
                + "  float dist = length(aspectDelta);\n"
                + "  float fieldMask = 1.0 - smoothstep(0.06, 0.58, dist);\n"
                + "  vec2 shift = pineCenter - cardCenter;\n"
                + "  float twistPine = 0.85 * uMorph * fieldMask;\n"
                + "  float twistCard = -0.85 * (1.0 - uMorph) * fieldMask;\n"
                + "  vec2 uvP = zoomAt(vUv, pineCenter, pineZoom) + shift * uMorph * fieldMask * 0.88;\n"
                + "  uvP = rotateAround(uvP, pineCenter, twistPine);\n"
                + "  float cardsZoom = 1.0 + 0.035 * clamp((uTime - 3.2) / 2.4, 0.0, 1.0);\n"
                + "  vec2 uvC = zoomAt(vUv, cardCenter, cardsZoom) - shift * (1.0 - uMorph) * fieldMask * 0.88;\n"
                + "  uvC = rotateAround(uvC, cardCenter, twistCard);\n"
                + "  vec3 colPine = texture2D(uPine, clamp(uvP, 0.002, 0.998)).rgb;\n"
                + "  vec3 colCards = texture2D(uCards, clamp(uvC, 0.002, 0.998)).rgb;\n"
                + "  float twinkle = 0.5 + 0.5 * sin(uTime * 3.6 + vUv.y * 18.0);\n"
                + "  colPine += colPine * smoothstep(0.72, 0.98, dot(colPine, vec3(0.3333))) * 0.22 * twinkle;\n"
                + "  vec3 act1 = mix(colPine, colCards, smoothstep(0.0, 1.0, uMorph));\n"
                + "  if (uMorph > 0.01 && uMorph < 0.99) {\n"
                + "    float env = sin(uMorph * 3.14159265);\n"
                + "    float ringR = mix(0.04, 0.44, uMorph);\n"
                + "    float dr = (dist - ringR) / 0.095;\n"
                + "    float ring = exp(-dr * dr) * env;\n"
                + "    vec3 magicGlow = mix(vec3(1.0, 0.83, 0.46), vec3(0.76, 0.58, 1.0), smoothstep(0.25, 0.85, uMorph));\n"
                + "    act1 += magicGlow * ring * 0.44;\n"
                + "  }\n"
                + "  vec2 santaFocus = vec2(0.66, 0.50);\n"
                + "  vec2 uvS = zoomAt(vUv, santaFocus, uSantaZoom);\n"
                + "  float panVel = sin(uPan * 3.14159265);\n"
                + "  vec3 colSanta = vec3(0.0);\n"
                + "  float blurAmt = 0.042 * panVel;\n"
                + "  vec2 panShift2 = vec2(0.28 * (1.0 - uPan), 0.0);\n"
                + "  for (int i = -4; i <= 4; i++) {\n"
                + "    float off = (float(i) / 4.0) * blurAmt;\n"
                + "    vec2 u2 = clamp(uvS + panShift2 + vec2(off, 0.0), 0.002, 0.998);\n"
                + "    colSanta += texture2D(uSanta, u2).rgb;\n"
                + "  }\n"
                + "  colSanta /= 9.0;\n"
                + "  float lanternFlicker = 0.88 + 0.12 * sin(uTime * 7.5) * cos(uTime * 4.3);\n"
                + "  vec2 dl = (uvS - vec2(0.45, 0.42)) * vec2(1.4, 1.0);\n"
                + "  colSanta += vec3(1.0, 0.78, 0.38) * exp(-dot(dl, dl) * 14.0) * 0.11 * lanternFlicker;\n"
                + "  vec2 uvB = zoomAt(vUv, vec2(0.54, 0.50), 1.02 + 0.03 * sin(uTime * 0.5));\n"
                + "  vec3 colBokeh = texture2D(uBokeh, clamp(uvB, 0.002, 0.998)).rgb;\n"
                + "  vec3 act23 = mix(colSanta, colBokeh, smoothstep(0.0, 1.0, uRackFocus));\n"
                + "  vec3 finalCol = mix(act1, act23, smoothstep(0.0, 1.0, uPan));\n"
                + "  float py = (vUv.y - 0.52) / 0.32;\n"
                + "  finalCol += vec3(0.95, 0.78, 0.52) * (panVel * panVel) * 0.12 * exp(-py * py);\n"
                + "  finalCol *= uFadeIn;\n"
                + "  gl_FragColor = vec4(finalCol, 1.0);\n"
                + "}\n";

        private final SurfaceTexture surfaceTexture;
        private final Object lock = new Object();
        private volatile boolean stopRequested;
        private boolean releaseSurfaceOnExit;
        private boolean surfaceReleasePointPassed;
        private boolean frameDirty = true;
        private int viewW;
        private int viewH;
        private float fTime;
        private float fFadeIn = 1f;
        private float fMorph;
        private float fPan;
        private float fSantaZoom = 1f;
        private float fRackFocus;

        GlCinemaThread(SurfaceTexture st, int w, int h) {
            super("MarcoTV-xmas-gl");
            setDaemon(true);
            this.surfaceTexture = st;
            this.viewW = w;
            this.viewH = h;
        }

        void updateSize(int w, int h) {
            synchronized (lock) {
                viewW = Math.max(1, w);
                viewH = Math.max(1, h);
                frameDirty = true;
                lock.notifyAll();
            }
        }

        void submitFrame(float time, float fadeIn, float morph, float pan, float santaZoom, float rackFocus) {
            synchronized (lock) {
                fTime = time;
                fFadeIn = fadeIn;
                fMorph = morph;
                fPan = pan;
                fSantaZoom = santaZoom;
                fRackFocus = rackFocus;
                frameDirty = true;
                lock.notifyAll();
            }
        }

        void requestStop() {
            synchronized (lock) {
                stopRequested = true;
                lock.notifyAll();
            }
        }

        boolean tryAdoptSurfaceReleaseOnExit() {
            synchronized (lock) {
                if (surfaceReleasePointPassed) {
                    return false;
                }
                releaseSurfaceOnExit = true;
                return true;
            }
        }

        @Override
        public void run() {
            EGLDisplay display = EGL14.EGL_NO_DISPLAY;
            EGLContext context = EGL14.EGL_NO_CONTEXT;
            EGLSurface surface = EGL14.EGL_NO_SURFACE;
            int program = 0;
            int[] textures = new int[4];
            try {
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
                if (display == EGL14.EGL_NO_DISPLAY) return;
                int[] ver = new int[2];
                if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) return;

                int[] cfgSpec = {
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_RED_SIZE, 8,
                        EGL14.EGL_GREEN_SIZE, 8,
                        EGL14.EGL_BLUE_SIZE, 8,
                        EGL14.EGL_ALPHA_SIZE, 0,
                        EGL14.EGL_NONE
                };
                EGLConfig[] configs = new EGLConfig[1];
                int[] numCfg = new int[1];
                if (!EGL14.eglChooseConfig(display, cfgSpec, 0, configs, 0, 1, numCfg, 0) || numCfg[0] <= 0) {
                    return;
                }
                int[] ctxSpec = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
                context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxSpec, 0);
                if (context == null || context == EGL14.EGL_NO_CONTEXT) return;

                if (stopRequested) return;
                int[] surfSpec = {EGL14.EGL_NONE};
                surface = EGL14.eglCreateWindowSurface(display, configs[0], surfaceTexture, surfSpec, 0);
                if (surface == null || surface == EGL14.EGL_NO_SURFACE || stopRequested) return;
                if (!EGL14.eglMakeCurrent(display, surface, surface, context) || stopRequested) return;

                int vs = compileShader(GLES20.GL_VERTEX_SHADER, VS_SRC);
                int fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FS_SRC);
                if (vs == 0 || fs == 0) {
                    if (vs != 0) GLES20.glDeleteShader(vs);
                    if (fs != 0) GLES20.glDeleteShader(fs);
                    return;
                }
                program = GLES20.glCreateProgram();
                GLES20.glAttachShader(program, vs);
                GLES20.glAttachShader(program, fs);
                GLES20.glLinkProgram(program);
                GLES20.glDeleteShader(vs);
                GLES20.glDeleteShader(fs);
                int[] linked = new int[1];
                GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0);
                if (linked[0] == 0 || stopRequested) return;
                GLES20.glUseProgram(program);

                FloatBuffer quad = ByteBuffer.allocateDirect(8 * 4)
                        .order(ByteOrder.nativeOrder()).asFloatBuffer();
                quad.put(new float[]{-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f}).position(0);
                int aPos = GLES20.glGetAttribLocation(program, "aPos");
                GLES20.glEnableVertexAttribArray(aPos);
                GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quad);

                GLES20.glGenTextures(4, textures, 0);
                String[] samplerNames = {"uPine", "uCards", "uSanta", "uBokeh"};
                for (int i = 0; i < 4; i++) {
                    if (stopRequested) return;
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + i);
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textures[i]);
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
                    synchronized (assetLock) {
                        if (stopRequested || assetsReleased) return;
                        Bitmap b = i == 0 ? bmpPine : (i == 1 ? bmpCards : (i == 2 ? bmpSanta : bmpBokeh));
                        if (b == null || b.isRecycled()) return;
                        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
                    }
                    GLES20.glUniform1i(GLES20.glGetUniformLocation(program, samplerNames[i]), i);
                }

                int uTimeLoc = GLES20.glGetUniformLocation(program, "uTime");
                int uFadeInLoc = GLES20.glGetUniformLocation(program, "uFadeIn");
                int uMorphLoc = GLES20.glGetUniformLocation(program, "uMorph");
                int uPanLoc = GLES20.glGetUniformLocation(program, "uPan");
                int uSantaZoomLoc = GLES20.glGetUniformLocation(program, "uSantaZoom");
                int uRackFocusLoc = GLES20.glGetUniformLocation(program, "uRackFocus");

                glHealthy = true;

                while (true) {
                    int w;
                    int h;
                    float lt;
                    float fi;
                    float mo;
                    float pa;
                    float sz;
                    float rf;
                    synchronized (lock) {
                        while (!stopRequested && !frameDirty) {
                            lock.wait(100L);
                        }
                        if (stopRequested) break;
                        frameDirty = false;
                        w = viewW;
                        h = viewH;
                        lt = fTime;
                        fi = fFadeIn;
                        mo = fMorph;
                        pa = fPan;
                        sz = fSantaZoom;
                        rf = fRackFocus;
                    }
                    // Cover-fit 16:9 viewport cleanly inside any TV screen aspect
                    int vpW = w;
                    int vpH = Math.round(w * (9f / 16f));
                    if (vpH < h) {
                        vpH = h;
                        vpW = Math.round(h * (16f / 9f));
                    }
                    int vpX = (w - vpW) / 2;
                    int vpY = (h - vpH) / 2;
                    GLES20.glViewport(vpX, vpY, vpW, vpH);
                    GLES20.glUniform1f(uTimeLoc, lt);
                    GLES20.glUniform1f(uFadeInLoc, fi);
                    GLES20.glUniform1f(uMorphLoc, mo);
                    GLES20.glUniform1f(uPanLoc, pa);
                    GLES20.glUniform1f(uSantaZoomLoc, sz);
                    GLES20.glUniform1f(uRackFocusLoc, rf);
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
                    EGL14.eglSwapBuffers(display, surface);
                }
            } catch (Throwable ignored) {
                glHealthy = false;
                overlayView.postInvalidate();
            } finally {
                glHealthy = false;
                try {
                    if (display != EGL14.EGL_NO_DISPLAY) {
                        if (textures[0] != 0) GLES20.glDeleteTextures(4, textures, 0);
                        if (program != 0) GLES20.glDeleteProgram(program);
                        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
                        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
                        EGL14.eglTerminate(display);
                    }
                } catch (Throwable ignored) {
                }
                boolean shouldReleaseSurface;
                synchronized (lock) {
                    surfaceReleasePointPassed = true;
                    shouldReleaseSurface = releaseSurfaceOnExit;
                }
                if (shouldReleaseSurface) {
                    try {
                        surfaceTexture.release();
                    } catch (Throwable ignored) {
                    }
                }
                synchronized (assetLock) {
                    activeGlAssetReaders = Math.max(0, activeGlAssetReaders - 1);
                    if (detached && activeGlAssetReaders == 0) {
                        releaseAssetsLocked();
                    }
                }
            }
        }

        private int compileShader(int type, String src) {
            int s = GLES20.glCreateShader(type);
            if (s == 0) return 0;
            GLES20.glShaderSource(s, src);
            GLES20.glCompileShader(s);
            int[] ok = new int[1];
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) {
                GLES20.glDeleteShader(s);
                return 0;
            }
            return s;
        }
    }

    /**
     * Zero-allocation 2D Canvas overlay for volumetric stardust, bokeh snowfall, canonical MarcoTV
     * brand lockups, upward-hinged 3D envelope unfolding, and 10-foot cotton-parchment typography.
     */
    private final class OverlayStageView extends View {
        private static final float ENV_W = 794f;
        private static final float ENV_H = 533f;
        private static final float FLAP_H = 303f;
        private static final float SEAL_W = 216f;
        private static final float SEAL_H = 213f;
        private static final float LETTER_W = 1160f;
        private static final float LETTER_H = 660f;

        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint additivePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final RectF dstRect = new RectF();
        private final Path pocketMouthClip = new Path();
        private final Path letterRoundClip = new Path();
        private final Typeface boldFace = Typeface.create("sans-serif-medium", Typeface.BOLD);
        private final Typeface mediumFace = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private final RadialGradient lockupCushionShader;
        private final RadialGradient envelopeAuraShader;
        private final LinearGradient buttonGradShader;

        OverlayStageView(Context context) {
            super(context);
            additivePaint.setStyle(Paint.Style.FILL);
            additivePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
            strokePaint.setStyle(Paint.Style.STROKE);

            pocketMouthClip.moveTo(-ENV_W * 0.6f, -ENV_H * 1.4f);
            pocketMouthClip.lineTo(ENV_W * 0.6f, -ENV_H * 1.4f);
            pocketMouthClip.lineTo(ENV_W * 0.6f, -ENV_H * 0.5f + 12f);
            pocketMouthClip.lineTo(ENV_W * 0.48f, -ENV_H * 0.5f + 12f);
            pocketMouthClip.lineTo(8f, 38f);
            pocketMouthClip.lineTo(-ENV_W * 0.48f, -ENV_H * 0.5f + 12f);
            pocketMouthClip.lineTo(-ENV_W * 0.6f, -ENV_H * 0.5f + 12f);
            pocketMouthClip.close();

            RectF lr = new RectF(-LETTER_W * 0.5f, -LETTER_H * 0.5f, LETTER_W * 0.5f, LETTER_H * 0.5f);
            letterRoundClip.addRoundRect(lr, 24f, 24f, Path.Direction.CW);

            lockupCushionShader = new RadialGradient(
                    0f, 0f, 340f,
                    new int[]{0x750B0A18, 0x000B0A18},
                    new float[]{0.06f, 1f},
                    Shader.TileMode.CLAMP);
            envelopeAuraShader = new RadialGradient(
                    0f, 0f, 480f,
                    new int[]{0x57FFD684, 0x24B088F6, 0x00000000},
                    new float[]{0.12f, 0.58f, 1f},
                    Shader.TileMode.CLAMP);
            buttonGradShader = new LinearGradient(
                    -138f, -32f, 138f, 32f,
                    0xFF7F56D4, 0xFF5933A8,
                    Shader.TileMode.CLAMP);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int vw = getWidth();
            int vh = getHeight();
            if (vw <= 0 || vh <= 0 || detached || assetsReleased) return;

            float periodicSec = (float) (liveTimeSec % 3600.0);
            float t = (float) Math.min(10000.0, currentTimelineSec());
            float dismissElapsed = interaction.dismissElapsed(liveTimeSec);
            float dismissFactor = dismissElapsed >= 0f ? (1f - easeInOutCubic(dismissElapsed / DISMISS_FADE_SEC)) : 1f;
            float fadeIn = easeOutCubic(t / 0.65f) * dismissFactor;
            float morph = easeInOutCubic((t - 2.35f) / 1.75f);
            float pan = easeInOutCubic((t - 5.35f) / 1.05f);
            float rackFocus = easeInOutCubic((t - 8.55f) / 1.25f);

            // Fallback 2D scene layer if EGL14/GLES20 context is unavailable on device
            if (!glHealthy) {
                drawFallbackScenes(canvas, vw, vh, fadeIn, morph, pan, rackFocus);
            }

            float scale = Math.min(vw / VIRTUAL_W, vh / VIRTUAL_H);
            float ox = (vw - VIRTUAL_W * scale) * 0.5f;
            float oy = (vh - VIRTUAL_H * scale) * 0.5f;

            int rootSave = canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(scale, scale);

            // 1. Swirling 3D Stardust Vortex connecting Pine Tiers -> Frosted-Glass MarcoTV Stacked Cards
            if (t > 2.25f && t < 4.55f) {
                for (int i = 0; i < vortexCount; i++) {
                    float u = clamp01((t - 2.30f - vortexDelay[i]) / 1.55f);
                    if (u <= 0f || u >= 1f) continue;
                    float eu = easeInOutCubic(u);
                    float env = (float) Math.sin(u * Math.PI) * dismissFactor;
                    float px = lerp(vortexSx[i], vortexTx[i], eu) + (float) Math.sin(u * Math.PI) * vortexArc[i];
                    float py = lerp(vortexSy[i], vortexTy[i], eu) - (float) Math.sin(u * Math.PI * 1.5) * (vortexArc[i] * 0.55f);
                    int rgb = vortexRgb[i];
                    int coreA = Math.round(210f * env);
                    int haloA = Math.round(56f * env);
                    if (haloA > 1) {
                        additivePaint.setColor((haloA << 24) | rgb);
                        canvas.drawCircle(px, py, vortexR[i] * 2.5f * env, additivePaint);
                    }
                    if (coreA > 1) {
                        additivePaint.setColor((coreA << 24) | rgb);
                        canvas.drawCircle(px, py, vortexR[i] * (0.6f + 0.6f * env), additivePaint);
                    }
                }
            }

            // 2. Canonical MarcoTV Dark-Surface Horizontal Lockup beside 3D Crystal Sculpture (3.60s–5.80s)
            if (t > 3.60f && t < 5.80f && bmpLockWhite != null) {
                float inP = easeOutCubic((t - 3.65f) / 0.72f);
                float outP = 1f - easeInOutCubic((t - 5.28f) / 0.48f);
                float la = inP * outP * dismissFactor;
                if (la > 0.005f) {
                    float shiftX = (1f - inP) * 28f - (1f - outP) * 95f;
                    float cx = VIRTUAL_W * 0.70f + shiftX;
                    float cy = VIRTUAL_H * 0.49f;

                    int s = canvas.save();
                    canvas.translate(cx, cy);
                    fillPaint.setShader(lockupCushionShader);
                    fillPaint.setAlpha(Math.round(255f * la));
                    canvas.drawCircle(0f, 0f, 340f, fillPaint);
                    fillPaint.setShader(null);
                    fillPaint.setAlpha(255);
                    canvas.restoreToCount(s);

                    float lh = 152f;
                    float lw = Math.round(lh * 3.15f);
                    dstRect.set(cx - lw * 0.5f, cy - lh * 0.5f - 24f, cx + lw * 0.5f, cy + lh * 0.5f - 24f);
                    bitmapPaint.setAlpha(Math.round(255f * la));
                    canvas.drawBitmap(bmpLockWhite, null, dstRect, bitmapPaint);
                    bitmapPaint.setAlpha(255);

                    textPaint.setTypeface(boldFace);
                    textPaint.setTextSize(22f);
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    textPaint.setLetterSpacing(0.20f);
                    textPaint.setColor((Math.round(235f * la) << 24) | 0xFFE7B2);
                    canvas.drawText("2026 圣诞特别致谢  ·  MERRY CHRISTMAS", cx, cy + 88f, textPaint);
                    textPaint.setLetterSpacing(0f);
                }
            }

            // 3. Magical golden stardust rising from Santa's glowing mailbag & envelope in Act 2
            if (t > 6.0f && t < 9.4f) {
                float sa = clamp01((t - 6.1f) / 0.6f) * (1f - clamp01((t - 8.7f) / 0.6f)) * dismissFactor;
                for (int k = 0; k < 28; k++) {
                    float progU = (periodicSec * 0.55f + k * 0.13f) % 1f;
                    float env = (float) Math.sin(progU * Math.PI) * sa;
                    int a = Math.round(174f * env);
                    if (a <= 1) continue;
                    float bx = VIRTUAL_W * (0.52f + (k % 7) * 0.042f) + (float) Math.sin(periodicSec * 2f + k) * 18f;
                    float by = VIRTUAL_H * 0.63f - progU * 165f;
                    additivePaint.setColor((a << 24) | 0xFFE092);
                    canvas.drawCircle(bx, by, 2.2f + (k % 3) * 1.3f, additivePaint);
                }
            }

            // 4. 3-Depth 3D Bokeh Snowfall across all scenes
            for (int i = 0; i < snowCount; i++) {
                float sy = ((snowY[i] + periodicSec * snowVy[i]) % (VIRTUAL_H + 40f)) - 20f;
                float sx = (snowX[i] + (float) Math.sin(periodicSec * snowFreq[i] + snowPhase[i]) * snowAmp[i] + VIRTUAL_W) % VIRTUAL_W;
                float a = snowAlpha[i] * fadeIn;
                int alphaInt = Math.round(255f * clamp01(a));
                if (alphaInt <= 1) continue;
                if (snowBokeh[i]) {
                    int outerA = Math.round(alphaInt * 0.42f);
                    fillPaint.setColor((outerA << 24) | 0xEBEEFF);
                    canvas.drawCircle(sx, sy, snowR[i], fillPaint);
                    fillPaint.setColor((alphaInt << 24) | 0xFFFCF4);
                    canvas.drawCircle(sx, sy, snowR[i] * 0.52f, fillPaint);
                } else {
                    fillPaint.setColor((alphaInt << 24) | 0xF8F9FF);
                    canvas.drawCircle(sx, sy, snowR[i], fillPaint);
                }
            }

            // 5. Act 3: Pixar 3D Cotton-Parchment Envelope Flight -> Interactive Hover -> Upward Unfold
            if (rackFocus > 0.005f) {
                boolean opened = interaction.isOpened();
                float op = opened ? interaction.openElapsed(liveTimeSec) : 0f;

                float readDim = clamp01(op / 0.95f) * 0.44f * dismissFactor;
                if (readDim > 0.005f) {
                    fillPaint.setColor((Math.round(255f * readDim) << 24) | 0x090814);
                    canvas.drawRect(-200f, -200f, VIRTUAL_W + 200f, VIRTUAL_H + 200f, fillPaint);
                }

                float hoverY = (float) Math.sin(periodicSec * 2.4) * 7.5f * (1f - clamp01(op / 0.35f));
                float hoverRotDeg = (float) Math.toDegrees(Math.sin(periodicSec * 1.7) * 0.012 * (1f - clamp01(op / 0.35f)));
                float dropDown = easeInOutCubic((op - 0.52f) / 0.85f) * 215f;
                float envFade = clamp01(rackFocus * 1.25f) * (1f - easeInOutCubic((op - 0.76f) / 0.62f)) * dismissFactor;

                float ex = lerp(1410f, VIRTUAL_W * 0.5f, rackFocus);
                float ey = lerp(675f, VIRTUAL_H * 0.485f, rackFocus) + hoverY + dropDown;
                float eScale = lerp(0.42f, 0.92f, easeOutBack(rackFocus));
                float eRotDeg = lerp(20.6f, 0f, rackFocus) + hoverRotDeg;

                if (envFade > 0.005f && bmpPocket != null) {
                    int envAlpha = Math.round(255f * envFade);
                    int envSave = canvas.save();
                    canvas.translate(ex, ey);
                    canvas.rotate(eRotDeg);
                    canvas.scale(eScale, eScale);

                    fillPaint.setShader(envelopeAuraShader);
                    fillPaint.setAlpha(envAlpha);
                    canvas.drawCircle(0f, 0f, 480f, fillPaint);
                    fillPaint.setShader(null);
                    fillPaint.setAlpha(255);

                    float flapP = easeInOutCubic((op - 0.12f) / 0.54f);
                    float flapCos = (float) Math.cos(flapP * Math.PI);

                    // Upturned 3D parchment flap pointing UPWARD above top hinge when open > 90 deg
                    if (flapCos < 0f && bmpFlap != null) {
                        int fs = canvas.save();
                        canvas.translate(0f, -ENV_H * 0.5f + 8f);
                        canvas.scale(1f, flapCos);
                        dstRect.set(-ENV_W * 0.5f, 0f, ENV_W * 0.5f, FLAP_H);
                        bitmapPaint.setAlpha(envAlpha);
                        canvas.drawBitmap(bmpFlap, null, dstRect, bitmapPaint);
                        canvas.restoreToCount(fs);
                    }

                    // Soft envelope drop shadow + cotton-parchment pocket
                    fillPaint.setColor((Math.round(135f * envFade) << 24) | 0x04030E);
                    dstRect.set(-ENV_W * 0.485f, -ENV_H * 0.46f + 22f, ENV_W * 0.485f, ENV_H * 0.50f + 26f);
                    canvas.drawRoundRect(dstRect, 20f, 20f, fillPaint);

                    dstRect.set(-ENV_W * 0.5f, -ENV_H * 0.5f, ENV_W * 0.5f, ENV_H * 0.5f);
                    bitmapPaint.setAlpha(envAlpha);
                    canvas.drawBitmap(bmpPocket, null, dstRect, bitmapPaint);

                    // Rising handmade parchment sheet sliding out of inner V-pocket mouth
                    float riseP = easeInOutCubic((op - 0.34f) / 0.54f);
                    if (riseP > 0.01f && riseP < 0.98f && bmpPaper != null) {
                        int ps = canvas.save();
                        canvas.clipPath(pocketMouthClip);
                        float sySheet = lerp(-ENV_H * 0.42f, -ENV_H * 0.94f, riseP);
                        dstRect.set(-ENV_W * 0.44f, sySheet, ENV_W * 0.44f, sySheet + ENV_H * 0.86f);
                        bitmapPaint.setAlpha(envAlpha);
                        canvas.drawBitmap(bmpPaper, null, dstRect, bitmapPaint);
                        canvas.restoreToCount(ps);
                    }

                    // Closed top flap (flapCos >= 0)
                    if (flapCos >= 0f && bmpFlap != null) {
                        int fs = canvas.save();
                        canvas.translate(0f, -ENV_H * 0.5f + 4f);
                        canvas.scale(1f, Math.max(0.02f, flapCos));
                        dstRect.set(-ENV_W * 0.5f, -4f, ENV_W * 0.5f, FLAP_H - 4f);
                        bitmapPaint.setAlpha(envAlpha);
                        canvas.drawBitmap(bmpFlap, null, dstRect, bitmapPaint);
                        canvas.restoreToCount(fs);
                    }

                    // 3D Embossed Purple-Gold MarcoTV Wax Seal
                    float sealPop = clamp01(op / 0.24f);
                    if (sealPop < 1f && bmpSeal != null) {
                        float sealCx = (296f + 512f) * 0.5f - ENV_W * 0.5f;
                        float sealCy = (173f + 386f) * 0.5f - ENV_H * 0.5f;
                        int ss = canvas.save();
                        canvas.translate(sealCx, sealCy);
                        float sScale = opened
                                ? (1f + 0.28f * (float) Math.sin(sealPop * Math.PI)) * (1f - sealPop)
                                : (1f + 0.035f * (float) Math.sin(periodicSec * 3.6));
                        canvas.scale(sScale, sScale);

                        if (!opened && rackFocus > 0.90f) {
                            float rp = (periodicSec * 0.85f) % 1f;
                            int ringA = Math.round(184f * (1f - rp) * envFade);
                            strokePaint.setColor((ringA << 24) | 0xFFE298);
                            strokePaint.setStrokeWidth(3f);
                            canvas.drawCircle(0f, 0f, 96f + rp * 48f, strokePaint);
                        }

                        dstRect.set(-SEAL_W * 0.5f, -SEAL_H * 0.5f, SEAL_W * 0.5f, SEAL_H * 0.5f);
                        bitmapPaint.setAlpha(envAlpha);
                        canvas.drawBitmap(bmpSeal, null, dstRect, bitmapPaint);
                        canvas.restoreToCount(ss);
                    }
                    bitmapPaint.setAlpha(255);
                    canvas.restoreToCount(envSave);
                }

                // 3D Wax-Seal Shatter Golden & Royal-Violet Embers
                if (opened && op > 0f && op < 0.82f) {
                    float ep = op / 0.82f;
                    float easeEp = easeOutCubic(ep);
                    int emberA = Math.round(255f * (float) Math.pow(1f - ep, 1.8) * dismissFactor);
                    if (emberA > 1) {
                        for (int i = 0; i < EMBER_COUNT; i++) {
                            float dist = easeEp * emberSpd[i];
                            float px = VIRTUAL_W * 0.5f + emberCos[i] * dist;
                            float py = VIRTUAL_H * 0.50f + emberSin[i] * dist;
                            int rgb = emberGold[i] ? 0xFFDE88 : 0xCAA2FF;
                            additivePaint.setColor((emberA << 24) | rgb);
                            canvas.drawCircle(px, py, emberR[i] * (1f - ep * 0.35f), additivePaint);
                        }
                    }
                }

                // TV Remote Prompt Pill while envelope hovers waiting for confirm key
                if (!opened && rackFocus > 0.88f) {
                    float pa = clamp01((rackFocus - 0.88f) / 0.12f) * dismissFactor;
                    int pillA = Math.round(220f * pa);
                    float pw = 468f;
                    float ph = 56f;
                    float px = (VIRTUAL_W - pw) * 0.5f;
                    float py = VIRTUAL_H * 0.815f;
                    dstRect.set(px, py, px + pw, py + ph);
                    fillPaint.setColor((pillA << 24) | 0x121022);
                    canvas.drawRoundRect(dstRect, 999f, 999f, fillPaint);
                    strokePaint.setColor((Math.round(184f * pa) << 24) | 0xFFDE94);
                    strokePaint.setStrokeWidth(1.8f);
                    canvas.drawRoundRect(dstRect, 999f, 999f, strokePaint);
                    textPaint.setTypeface(boldFace);
                    textPaint.setTextSize(20f);
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    textPaint.setColor((Math.round(255f * pa) << 24) | 0xFFE9B5);
                    canvas.drawText("按「确定键」拆开圣诞老人的来信", VIRTUAL_W * 0.5f, py + 35.5f, textPaint);
                }

                // Full-Screen Unfolded Pixar Handmade Cotton-Parchment Letter
                float unfoldP = easeOutCubic((op - 0.54f) / 0.80f);
                if (unfoldP > 0.005f) {
                    float cardAlpha = clamp01((op - 0.52f) / 0.38f) * dismissFactor;
                    int cardAlphaInt = Math.round(255f * cardAlpha);
                    int ls = canvas.save();
                    canvas.translate(VIRTUAL_W * 0.5f, lerp(VIRTUAL_H * 0.45f, VIRTUAL_H * 0.50f, unfoldP));
                    canvas.scale(lerp(0.48f, 1.0f, unfoldP), lerp(0.20f, 1.0f, unfoldP));

                    float x0 = -LETTER_W * 0.5f;
                    float y0 = -LETTER_H * 0.5f;

                    // Soft elevated drop shadow behind parchment card
                    fillPaint.setColor((Math.round(165f * cardAlpha) << 24) | 0x04030E);
                    dstRect.set(x0 + 8f, y0 + 24f, x0 + LETTER_W - 8f, y0 + LETTER_H + 30f);
                    canvas.drawRoundRect(dstRect, 26f, 26f, fillPaint);

                    int clipSave = canvas.save();
                    canvas.clipPath(letterRoundClip);
                    dstRect.set(x0, y0, x0 + LETTER_W, y0 + LETTER_H);
                    if (bmpPaper != null) {
                        bitmapPaint.setAlpha(cardAlphaInt);
                        canvas.drawBitmap(bmpPaper, null, dstRect, bitmapPaint);
                        bitmapPaint.setAlpha(255);
                    } else {
                        fillPaint.setColor((cardAlphaInt << 24) | 0xF5E8D0);
                        canvas.drawRect(dstRect, fillPaint);
                    }
                    canvas.restoreToCount(clipSave);

                    // Outer gold-foil stationery border
                    dstRect.set(x0, y0, x0 + LETTER_W, y0 + LETTER_H);
                    strokePaint.setColor((Math.round(218f * cardAlpha) << 24) | 0xDAB670);
                    strokePaint.setStrokeWidth(2.2f);
                    canvas.drawRoundRect(dstRect, 24f, 24f, strokePaint);

                    // Fold crease shadow fading out as parchment flattens
                    if (unfoldP < 0.96f) {
                        int creaseA = Math.round(46f * (1f - unfoldP) * cardAlpha);
                        fillPaint.setColor((creaseA << 24) | 0x5A4123);
                        canvas.drawRect(x0 + 24f, -14f, x0 + LETTER_W - 24f, 14f, fillPaint);
                    }

                    // Crisp 10-foot Typography & Canonical MarcoTV Ink Lockup (brand-template.json v1.1.0)
                    float textP = easeOutCubic((op - 1.00f) / 0.62f);
                    if (textP > 0.01f) {
                        float ta = cardAlpha * textP;
                        int taInt = Math.round(255f * ta);

                        if (bmpLockInk != null) {
                            float ih = 66f;
                            float iw = Math.round(ih * 3.15f);
                            dstRect.set(x0 + 74f, y0 + 60f, x0 + 74f + iw, y0 + 60f + ih);
                            bitmapPaint.setAlpha(taInt);
                            canvas.drawBitmap(bmpLockInk, null, dstRect, bitmapPaint);
                            bitmapPaint.setAlpha(255);
                        }

                        // Top-right embossed holiday postmark pill
                        dstRect.set(x0 + LETTER_W - 344f, y0 + 72f, x0 + LETTER_W - 74f, y0 + 114f);
                        fillPaint.setColor((Math.round(24f * ta) << 24) | 0x744EBC);
                        canvas.drawRoundRect(dstRect, 999f, 999f, fillPaint);
                        strokePaint.setColor((Math.round(108f * ta) << 24) | 0x946C3E);
                        strokePaint.setStrokeWidth(1.4f);
                        canvas.drawRoundRect(dstRect, 999f, 999f, strokePaint);
                        textPaint.setTypeface(boldFace);
                        textPaint.setTextSize(14.5f);
                        textPaint.setTextAlign(Paint.Align.CENTER);
                        textPaint.setColor((taInt << 24) | 0x5E3CA8);
                        canvas.drawText("2026 CHRISTMAS  ·  圣诞老人来信", x0 + LETTER_W - 209f, y0 + 98.5f, textPaint);

                        // Gold hairline divider
                        strokePaint.setColor((Math.round(88f * ta) << 24) | 0xA8864A);
                        strokePaint.setStrokeWidth(1.3f);
                        canvas.drawLine(x0 + 74f, y0 + 152f, x0 + LETTER_W - 74f, y0 + 152f, strokePaint);

                        // Deep-ink headline (auto-fitted & ellipsized within parchment margins)
                        textPaint.setTypeface(boldFace);
                        float maxHeadW = LETTER_W - 148f;
                        float headSize = 36.5f;
                        textPaint.setTextSize(headSize);
                        while (headSize > 27f && textPaint.measureText(headlineText) > maxHeadW) {
                            headSize -= 1.5f;
                            textPaint.setTextSize(headSize);
                        }
                        String shownHeadline = headlineText;
                        if (textPaint.measureText(shownHeadline) > maxHeadW) {
                            int end = shownHeadline.length();
                            while (end > 1 && textPaint.measureText(shownHeadline.substring(0, end) + "…") > maxHeadW) {
                                end = shownHeadline.offsetByCodePoints(end, -1);
                            }
                            shownHeadline = shownHeadline.substring(0, end) + "…";
                        }
                        textPaint.setTextAlign(Paint.Align.LEFT);
                        textPaint.setColor((taInt << 24) | 0x1D182E);
                        canvas.drawText(shownHeadline, x0 + 74f, y0 + 220f, textPaint);

                        // Staggered greeting lines
                        textPaint.setTypeface(mediumFace);
                        textPaint.setTextSize(23.5f);
                        float lineStep = bodyLines.length >= 4 ? 46f : 56f;
                        for (int i = 0; i < bodyLines.length; i++) {
                            float la = easeOutCubic((op - 1.12f - i * 0.12f) / 0.48f);
                            int lineAlpha = Math.round(255f * ta * la);
                            if (lineAlpha <= 1) continue;
                            textPaint.setColor((lineAlpha << 24) | 0x3A312B);
                            canvas.drawText(bodyLines[i], x0 + 74f, y0 + 292f + i * lineStep + (1f - la) * 12f, textPaint);
                        }

                        // Signature & Focused Royal-Purple Wax Action Button
                        float footA = easeOutCubic((op - 1.46f) / 0.48f) * ta;
                        int footAlpha = Math.round(255f * footA);
                        if (footAlpha > 2) {
                            textPaint.setTypeface(boldFace);
                            textPaint.setTextSize(20.5f);
                            textPaint.setTextAlign(Paint.Align.LEFT);
                            textPaint.setColor((footAlpha << 24) | 0x6842B5);
                            canvas.drawText("—— Pilipala · MarcoTV 团队敬上  ·  2026.12.25", x0 + 74f, y0 + 502f, textPaint);

                            textPaint.setTypeface(boldFace);
                            textPaint.setTextSize(21.5f);
                            float halfBtnW = Math.max(138f, Math.min(260f, textPaint.measureText(buttonLabel) * 0.5f + 38f));
                            int bs = canvas.save();
                            float btnPulse = 1f + 0.022f * (float) Math.sin(periodicSec * 3.2);
                            canvas.translate(x0 + LETTER_W - 78f - halfBtnW, y0 + 556f);
                            canvas.scale(btnPulse, btnPulse);

                            dstRect.set(-(halfBtnW - 4f), -24f, halfBtnW - 4f, 40f);
                            fillPaint.setColor((Math.round(92f * footA) << 24) | 0x6842B5);
                            canvas.drawRoundRect(dstRect, 999f, 999f, fillPaint);

                            dstRect.set(-halfBtnW, -32f, halfBtnW, 32f);
                            fillPaint.setShader(buttonGradShader);
                            fillPaint.setAlpha(footAlpha);
                            canvas.drawRoundRect(dstRect, 999f, 999f, fillPaint);
                            fillPaint.setShader(null);
                            fillPaint.setAlpha(255);

                            strokePaint.setColor((footAlpha << 24) | 0xE8C882);
                            strokePaint.setStrokeWidth(1.8f);
                            canvas.drawRoundRect(dstRect, 999f, 999f, strokePaint);

                            textPaint.setTextAlign(Paint.Align.CENTER);
                            textPaint.setColor((footAlpha << 24) | 0xFFFDF8);
                            canvas.drawText(buttonLabel, 0f, 8f, textPaint);
                            canvas.restoreToCount(bs);
                        }
                    }
                    canvas.restoreToCount(ls);
                }
            }

            canvas.restoreToCount(rootSave);
        }

        private void drawFallbackScenes(Canvas canvas, int vw, int vh,
                                        float fadeIn, float morph, float pan, float rackFocus) {
            canvas.drawColor(0xFF0B0B18);
            if (fadeIn <= 0.005f) return;
            if (pan < 0.999f) {
                drawCoverBitmap(canvas, bmpPine, vw, vh, Math.round(255f * fadeIn * (1f - pan)));
                if (morph > 0.005f) {
                    drawCoverBitmap(canvas, bmpCards, vw, vh, Math.round(255f * fadeIn * morph * (1f - pan)));
                }
            }
            if (pan > 0.005f) {
                drawCoverBitmap(canvas, bmpSanta, vw, vh, Math.round(255f * fadeIn * pan * (1f - rackFocus)));
                if (rackFocus > 0.005f) {
                    drawCoverBitmap(canvas, bmpBokeh, vw, vh, Math.round(255f * fadeIn * pan * rackFocus));
                }
            }
            bitmapPaint.setAlpha(255);
        }

        private void drawCoverBitmap(Canvas canvas, Bitmap bmp, int vw, int vh, int alpha) {
            if (bmp == null || bmp.isRecycled() || alpha <= 1) return;
            float factor = Math.max(vw / (float) bmp.getWidth(), vh / (float) bmp.getHeight());
            float dw = bmp.getWidth() * factor;
            float dh = bmp.getHeight() * factor;
            dstRect.set((vw - dw) * 0.5f, (vh - dh) * 0.5f, (vw + dw) * 0.5f, (vh + dh) * 0.5f);
            bitmapPaint.setAlpha(clampAlpha(alpha));
            canvas.drawBitmap(bmp, null, dstRect, bitmapPaint);
        }

        private int clampAlpha(int a) {
            return Math.max(0, Math.min(255, a));
        }
    }
}
