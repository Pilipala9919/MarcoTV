// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LightingColorFilter;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * Dedicated static-wallpaper and dim-veil layer rendered beneath HomeView.
 *
 * <p>Only invalidates when the wallpaper image, dim alpha, live-video readiness, or screensaver
 * transition changes, preventing focus animations in HomeView from re-recording full-screen
 * wallpaper draws on every frame.
 */
final class WallpaperLayerView extends View {
    /** Pure state-diff tracker so offline checks can verify minimal invalidation without Android UI. */
    static final class LayerState {
        int wallpaperIdentity;
        boolean liveVideoReady;
        int posterAlpha = 255;
        int dimAlpha;
        private boolean initialized;

        boolean update(int nextWallpaperIdentity, boolean nextLiveVideoReady,
                       float nextPosterOverlayAlpha, int nextDimAlpha) {
            int clampedPoster = nextLiveVideoReady
                    ? Math.max(0, Math.min(255, Math.round(255f * Math.max(0f, Math.min(1f, nextPosterOverlayAlpha)))))
                    : 255;
            int clampedDim = Math.max(0, Math.min(255, nextDimAlpha));
            boolean changed = !initialized
                    || wallpaperIdentity != nextWallpaperIdentity
                    || liveVideoReady != nextLiveVideoReady
                    || posterAlpha != clampedPoster
                    || dimAlpha != clampedDim;
            if (changed) {
                wallpaperIdentity = nextWallpaperIdentity;
                liveVideoReady = nextLiveVideoReady;
                posterAlpha = clampedPoster;
                dimAlpha = clampedDim;
                initialized = true;
            }
            return changed;
        }
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF rect = new RectF();
    private final LayerState state = new LayerState();
    private Bitmap wallpaper;
    private int cachedDimFilterAlpha = -1;
    private LightingColorFilter cachedDimFilter;
    private Bitmap kenBurnsCurrent;
    private Bitmap kenBurnsPrevious;
    private float kenBurnsCrossfade = 1f;
    private float kenBurnsScale = 1f;
    private float kenBurnsPanX;
    private float kenBurnsPanY;
    private float kenBurnsPrevScale = 1f;
    private float kenBurnsPrevPanX;
    private float kenBurnsPrevPanY;
    private float kenBurnsVisibility;

    WallpaperLayerView(Context context) {
        super(context);
        setFocusable(false);
        setClickable(false);
        setBackgroundColor(Color.TRANSPARENT);
        setLayerType(View.LAYER_TYPE_NONE, null);
    }

    void update(Bitmap nextWallpaper, boolean liveVideoReady, float posterOverlayAlpha, int dimAlpha) {
        int identity = nextWallpaper == null ? 0
                : (System.identityHashCode(nextWallpaper) * 31) ^ nextWallpaper.getGenerationId();
        boolean bitmapChanged = wallpaper != nextWallpaper;
        wallpaper = nextWallpaper;
        if (state.update(identity, liveVideoReady, posterOverlayAlpha, dimAlpha) || bitmapChanged) {
            invalidate();
        }
    }

    void setKenBurnsFrame(Bitmap current, Bitmap previous, float crossfadeAlpha,
                          float scale, float panXFraction, float panYFraction,
                          float prevScale, float prevPanXFraction, float prevPanYFraction,
                          float visibility) {
        kenBurnsCurrent = current;
        kenBurnsPrevious = previous;
        kenBurnsCrossfade = Math.max(0f, Math.min(1f, crossfadeAlpha));
        kenBurnsScale = Math.max(1.0f, Math.min(1.08f, scale));
        kenBurnsPanX = panXFraction;
        kenBurnsPanY = panYFraction;
        kenBurnsPrevScale = Math.max(1.0f, Math.min(1.08f, prevScale));
        kenBurnsPrevPanX = prevPanXFraction;
        kenBurnsPrevPanY = prevPanYFraction;
        kenBurnsVisibility = Math.max(0f, Math.min(1f, visibility));
        invalidate();
    }

    void clearKenBurns() {
        boolean had = kenBurnsVisibility > 0f || kenBurnsCurrent != null || kenBurnsPrevious != null;
        kenBurnsCurrent = null;
        kenBurnsPrevious = null;
        kenBurnsCrossfade = 1f;
        kenBurnsScale = 1f;
        kenBurnsPanX = 0f;
        kenBurnsPanY = 0f;
        kenBurnsPrevScale = 1f;
        kenBurnsPrevPanX = 0f;
        kenBurnsPrevPanY = 0f;
        kenBurnsVisibility = 0f;
        if (had) invalidate();
    }

    private void drawKenBurnsBitmap(Canvas canvas, Bitmap bmp, int width, int height,
                                    float scale, float panXFrac, float panYFrac, int alpha) {
        if (bmp == null || bmp.isRecycled() || alpha <= 0) return;
        float baseFactor = Math.max(width / (float) bmp.getWidth(), height / (float) bmp.getHeight());
        float factor = baseFactor * scale;
        float w = bmp.getWidth() * factor;
        float h = bmp.getHeight() * factor;
        float maxDx = Math.max(0f, (w - width) * 0.5f);
        float maxDy = Math.max(0f, (h - height) * 0.5f);
        float dx = Math.max(-maxDx, Math.min(maxDx, width * panXFrac));
        float dy = Math.max(-maxDy, Math.min(maxDy, height * panYFrac));
        rect.set((width - w) * 0.5f + dx, (height - h) * 0.5f + dy,
                (width + w) * 0.5f + dx, (height + h) * 0.5f + dy);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(alpha);
        canvas.drawBitmap(bmp, null, rect, paint);
        paint.setAlpha(255);
    }

    /**
     * When drawing a full-opacity static wallpaper with no Ken Burns overlay, dim can be folded into
     * the single bitmap texture fetch via LightingColorFilter instead of blending a second 1080p quad.
     */
    static boolean canApplyInlineDim(boolean liveVideoReady, int posterAlpha,
                                     float kenBurnsVisibility, boolean hasWallpaper, int dimAlpha) {
        return hasWallpaper
                && dimAlpha > 0
                && (!liveVideoReady || posterAlpha >= 254)
                && kenBurnsVisibility <= 0.005f;
    }

    static int dimFilterMultiplier(int dimAlpha) {
        int clamped = Math.max(0, Math.min(255, dimAlpha));
        return 255 - clamped;
    }

    private LightingColorFilter dimFilterFor(int dimAlpha) {
        int clamped = Math.max(0, Math.min(255, dimAlpha));
        if (cachedDimFilter == null || cachedDimFilterAlpha != clamped) {
            int mul = dimFilterMultiplier(clamped);
            cachedDimFilterAlpha = clamped;
            cachedDimFilter = new LightingColorFilter(Color.rgb(mul, mul, mul), 0);
        }
        return cachedDimFilter;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

        boolean dimAppliedInline = false;
        if (!state.liveVideoReady || state.posterAlpha > 1) {
            int posterAlpha = state.posterAlpha;
            Bitmap bmp = wallpaper;
            if (bmp != null && !bmp.isRecycled()) {
                float factor = Math.max(width / (float) bmp.getWidth(), height / (float) bmp.getHeight());
                float w = bmp.getWidth() * factor;
                float h = bmp.getHeight() * factor;
                rect.set((width - w) / 2f, (height - h) / 2f, (width + w) / 2f, (height + h) / 2f);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                if (canApplyInlineDim(state.liveVideoReady, posterAlpha, kenBurnsVisibility, true, state.dimAlpha)) {
                    paint.setAlpha(255);
                    paint.setColorFilter(dimFilterFor(state.dimAlpha));
                    canvas.drawBitmap(bmp, null, rect, paint);
                    paint.setColorFilter(null);
                    dimAppliedInline = true;
                } else {
                    paint.setColorFilter(null);
                    paint.setAlpha(posterAlpha);
                    canvas.drawBitmap(bmp, null, rect, paint);
                    paint.setAlpha(255);
                }
            } else if (posterAlpha >= 254) {
                canvas.drawColor(Color.BLACK);
            } else {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.argb(posterAlpha, 0, 0, 0));
                canvas.drawRect(0, 0, width, height, paint);
            }
        }

        if (kenBurnsVisibility > 0.005f && kenBurnsCurrent != null && !kenBurnsCurrent.isRecycled()) {
            int visAlpha = Math.round(255f * kenBurnsVisibility);
            if (kenBurnsPrevious != null && !kenBurnsPrevious.isRecycled() && kenBurnsCrossfade < 0.995f) {
                drawKenBurnsBitmap(canvas, kenBurnsPrevious, width, height,
                        kenBurnsPrevScale, kenBurnsPrevPanX, kenBurnsPrevPanY, visAlpha);
                int curAlpha = Math.round(visAlpha * kenBurnsCrossfade);
                drawKenBurnsBitmap(canvas, kenBurnsCurrent, width, height, kenBurnsScale, kenBurnsPanX, kenBurnsPanY, curAlpha);
            } else {
                drawKenBurnsBitmap(canvas, kenBurnsCurrent, width, height, kenBurnsScale, kenBurnsPanX, kenBurnsPanY, visAlpha);
            }
        }

        if (state.dimAlpha > 0 && !dimAppliedInline) {
            paint.setShader(null);
            paint.setColorFilter(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(state.dimAlpha, 0, 0, 0));
            canvas.drawRect(0, 0, width, height, paint);
        }
    }
}
