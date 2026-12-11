// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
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

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int width = getWidth();
        int height = getHeight();
        if (width <= 0 || height <= 0) return;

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
                paint.setAlpha(posterAlpha);
                canvas.drawBitmap(bmp, null, rect, paint);
                paint.setAlpha(255);
            } else if (posterAlpha >= 254) {
                canvas.drawColor(Color.BLACK);
            } else {
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.argb(posterAlpha, 0, 0, 0));
                canvas.drawRect(0, 0, width, height, paint);
            }
        }

        if (state.dimAlpha > 0) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.argb(state.dimAlpha, 0, 0, 0));
            canvas.drawRect(0, 0, width, height, paint);
        }
    }
}
