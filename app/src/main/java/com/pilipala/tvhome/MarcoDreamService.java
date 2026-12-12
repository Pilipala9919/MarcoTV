// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ValueAnimator;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.service.dreams.DreamService;
import android.view.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.*;

/** System screensaver, shares the desktop clock, artwork, and F5 Ken Burns photo slideshow without launching HOME. */
public final class MarcoDreamService extends DreamService {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private AmbientView view;
    private final Runnable tick = new Runnable() {
        public void run() {
            if (view != null) {
                view.invalidate();
                long toMinute = 60000L - (System.currentTimeMillis() % 60000L) + 20L;
                handler.postDelayed(this, Math.min(toMinute, 5000L));
            }
        }
    };

    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);
        setFullscreen(true);
        setScreenBright(false);
        view = new AmbientView();
        setContentView(view);
        loader.execute(() -> {
            Bitmap bitmap = WallpaperSource.load(this);
            final float topRightLum = DesktopContrast.sampleTopRightLuminance(bitmap);
            final WeatherSnapshot cachedWeather = WeatherRepository.loadCached(this);
            final ArrayList<String> photoUris = collectStaticPhotoUris();
            handler.post(() -> {
                if (view != null) {
                    Bitmap old = view.wallpaper;
                    view.wallpaper = bitmap;
                    view.clock.setTopRightLuminance(topRightLum);
                    view.clock.setWeather(cachedWeather, false);
                    view.setPhotoUris(photoUris);
                    if (old != null && old != bitmap && !old.isRecycled()) old.recycle();
                    view.invalidate();
                } else if (bitmap != null && !bitmap.isRecycled()) {
                    bitmap.recycle();
                }
            });
        });
    }

    private ArrayList<String> collectStaticPhotoUris() {
        ArrayList<String> out = new ArrayList<>();
        try {
            WallpaperLibrary lib = new WallpaperLibrary(this);
            for (WallpaperLibrary.Entry entry : lib.list()) {
                if (!entry.video) {
                    File f = lib.mediaFile(entry);
                    if (f.isFile()) out.add(Uri.fromFile(f).toString());
                }
            }
        } catch (RuntimeException ignored) {}
        if (out.isEmpty()) {
            for (int i = 0; i < WallpaperSource.ASSETS.length; i++) {
                out.add("builtin:" + i);
            }
        }
        return out;
    }

    @Override public void onDreamingStarted() {
        super.onDreamingStarted();
        if (view != null) view.start();
        handler.post(tick);
    }

    @Override public void onDreamingStopped() {
        handler.removeCallbacksAndMessages(null);
        if (view != null) view.stop();
        super.onDreamingStopped();
    }

    @Override public void onDetachedFromWindow() {
        if (view != null) view.release();
        view = null;
        handler.removeCallbacksAndMessages(null);
        super.onDetachedFromWindow();
    }

    @Override public void onDestroy() {
        loader.shutdownNow();
        super.onDestroy();
    }

    private final class AmbientView extends View {
        Bitmap wallpaper;
        float ambient;
        final ClockScene clock = new ClockScene(MarcoDreamService.this, HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE);
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final RectF rect = new RectF();
        final SharedPreferences prefs = getSharedPreferences("home", 0);
        ValueAnimator animator;

        private final ArrayList<String> photoUris = new ArrayList<>();
        private final PhotoSlideshowPolicy.SlideDecodeState slideDecode = new PhotoSlideshowPolicy.SlideDecodeState();
        private boolean slideshowActive;
        private int slideshowGen;
        private long slideshowStartMs;
        private Bitmap slideCurrent;
        private Bitmap slidePrevious;
        private float slideLastScale = PhotoSlideshowPolicy.SCALE_MIN;
        private float slideLastPanX;
        private float slideLastPanY;
        private float slidePrevScale = PhotoSlideshowPolicy.SCALE_MIN;
        private float slidePrevPanX;
        private float slidePrevPanY;
        private boolean hasLastTransform;
        private long slideSwappedCycle = -1L;
        private PhotoSlideshowPolicy.Frame currentFrame = PhotoSlideshowPolicy.evaluate(0L, 0);
        private final Choreographer.FrameCallback kenBurnsTick = this::onKenBurnsFrame;

        AmbientView() {
            super(MarcoDreamService.this);
            setContentDescription("Marco TV 时钟屏保");
        }

        void setPhotoUris(List<String> uris) {
            photoUris.clear();
            if (uris != null) photoUris.addAll(uris);
            slideDecode.reset(photoUris.size());
            if (slideshowActive && !photoUris.isEmpty()) {
                ensureSlideLoaded(0, 0L);
            }
        }

        void start() {
            animator = ValueAnimator.ofFloat(0, 1);
            animator.setDuration(prefs.getInt("ambient_transition", 3) * 1000L);
            animator.addUpdateListener(a -> {
                ambient = (float) a.getAnimatedValue();
                invalidate();
            });
            animator.start();
            if (PhotoSlideshowPolicy.clampSource(prefs.getInt(PhotoSlideshowPolicy.PREF_AMBIENT_SOURCE, 0))
                    == PhotoSlideshowPolicy.SOURCE_PHOTO_KEN_BURNS) {
                slideshowActive = true;
                slideshowGen++;
                slideshowStartMs = SystemClock.uptimeMillis();
                hasLastTransform = false;
                slideSwappedCycle = -1L;
                slideDecode.reset(photoUris.size());
                if (!photoUris.isEmpty()) ensureSlideLoaded(0, 0L);
                Choreographer.getInstance().postFrameCallback(kenBurnsTick);
            }
        }

        void stop() {
            if (animator != null) animator.cancel();
            slideshowActive = false;
            slideshowGen++;
            slideDecode.reset(photoUris.size());
            Choreographer.getInstance().removeFrameCallback(kenBurnsTick);
        }

        private void onKenBurnsFrame(long frameNanos) {
            if (!slideshowActive) return;
            if (!photoUris.isEmpty()) {
                long elapsed = SystemClock.uptimeMillis() - slideshowStartMs;
                currentFrame = PhotoSlideshowPolicy.evaluate(elapsed, photoUris.size());
                ensureSlideLoaded(currentFrame.currentIndex, currentFrame.cycleIndex);
                invalidate();
            }
            Choreographer.getInstance().postFrameCallback(kenBurnsTick);
        }

        private void ensureSlideLoaded(int desiredIndex, long cycleIndex) {
            if (photoUris.isEmpty()) return;
            final int index = slideDecode.beginLoad(desiredIndex, SystemClock.uptimeMillis());
            if (index < 0 || index >= photoUris.size()) return;
            final int gen = slideshowGen;
            final String spec = photoUris.get(index);
            try {
                loader.execute(() -> {
                    if (!slideshowActive || gen != slideshowGen) {
                        handler.post(() -> slideDecode.onTaskDiscarded(index));
                        return;
                    }
                    Bitmap decoded = null;
                    try {
                        decoded = spec.startsWith("builtin:")
                                ? WallpaperSource.load(MarcoDreamService.this, "", Integer.parseInt(spec.substring(8)))
                                : WallpaperSource.load(MarcoDreamService.this, spec, 0);
                    } catch (Throwable ignored) {
                        decoded = null;
                    }
                    final Bitmap result = decoded;
                    handler.post(() -> {
                        if (!slideshowActive || view != this || gen != slideshowGen) {
                            if (result != null && !result.isRecycled()) result.recycle();
                            slideDecode.onTaskDiscarded(index);
                            return;
                        }
                        if (result != null) {
                            slideDecode.onLoadSuccess(index);
                            if (slidePrevious != null && slidePrevious != slideCurrent && !slidePrevious.isRecycled()) {
                                slidePrevious.recycle();
                            }
                            if (hasLastTransform) {
                                slidePrevScale = slideLastScale;
                                slidePrevPanX = slideLastPanX;
                                slidePrevPanY = slideLastPanY;
                            } else {
                                slidePrevScale = currentFrame.prevScale;
                                slidePrevPanX = currentFrame.prevPanXFraction;
                                slidePrevPanY = currentFrame.prevPanYFraction;
                            }
                            slidePrevious = slideCurrent;
                            slideCurrent = result;
                            slideSwappedCycle = cycleIndex;
                            invalidate();
                        } else {
                            slideDecode.onLoadFailure(index, SystemClock.uptimeMillis());
                            ensureSlideLoaded(desiredIndex, cycleIndex);
                        }
                    });
                });
            } catch (RejectedExecutionException rejected) {
                slideDecode.onTaskDiscarded(index);
            }
        }

        void release() {
            stop();
            clock.release();
            if (wallpaper != null && !wallpaper.isRecycled()) wallpaper.recycle();
            wallpaper = null;
            if (slideCurrent != null && !slideCurrent.isRecycled()) slideCurrent.recycle();
            if (slidePrevious != null && slidePrevious != slideCurrent && !slidePrevious.isRecycled()) slidePrevious.recycle();
            slideCurrent = null;
            slidePrevious = null;
            hasLastTransform = false;
            slideSwappedCycle = -1L;
        }

        private void drawScaled(Canvas c, Bitmap bmp, float zoom, float panXFrac, float panYFrac, int alpha) {
            if (bmp == null || bmp.isRecycled() || alpha <= 0) return;
            int w = getWidth(), h = getHeight();
            float k = Math.max(w / (float) bmp.getWidth(), h / (float) bmp.getHeight()) * zoom;
            float dw = k * bmp.getWidth(), dh = k * bmp.getHeight();
            float maxDx = Math.max(0f, (dw - w) * 0.5f);
            float maxDy = Math.max(0f, (dh - h) * 0.5f);
            float dx = Math.max(-maxDx, Math.min(maxDx, w * panXFrac));
            float dy = Math.max(-maxDy, Math.min(maxDy, h * panYFrac));
            rect.set((w - dw) * 0.5f + dx, (h - dh) * 0.5f + dy, (w + dw) * 0.5f + dx, (h + dh) * 0.5f + dy);
            paint.setColor(Color.WHITE);
            paint.setAlpha(alpha);
            c.drawBitmap(bmp, null, rect, paint);
            paint.setAlpha(255);
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(Color.BLACK);
            float scale = Math.min(getWidth() / 1920f, getHeight() / 1080f);
            if (slideshowActive && slideCurrent != null && !slideCurrent.isRecycled()) {
                int targetIdx = slideDecode.resolveTargetIndex(currentFrame.currentIndex, SystemClock.uptimeMillis());
                if (targetIdx >= 0 && targetIdx == slideDecode.loadedIndex()) {
                    slideLastScale = currentFrame.scale;
                    slideLastPanX = currentFrame.panXFraction;
                    slideLastPanY = currentFrame.panYFraction;
                    hasLastTransform = true;
                    if (slidePrevious != null && !slidePrevious.isRecycled()
                            && slideSwappedCycle == currentFrame.cycleIndex
                            && currentFrame.crossfadeAlpha < 0.995f) {
                        drawScaled(c, slidePrevious, slidePrevScale, slidePrevPanX, slidePrevPanY, 255);
                        drawScaled(c, slideCurrent, currentFrame.scale, currentFrame.panXFraction, currentFrame.panYFraction,
                                Math.round(255f * currentFrame.crossfadeAlpha));
                    } else {
                        drawScaled(c, slideCurrent, currentFrame.scale, currentFrame.panXFraction, currentFrame.panYFraction, 255);
                    }
                } else {
                    float holdScale = hasLastTransform ? slideLastScale : currentFrame.prevScale;
                    float holdPanX = hasLastTransform ? slideLastPanX : currentFrame.prevPanXFraction;
                    float holdPanY = hasLastTransform ? slideLastPanY : currentFrame.prevPanYFraction;
                    drawScaled(c, slideCurrent, holdScale, holdPanX, holdPanY, 255);
                }
            } else if (wallpaper != null && !wallpaper.isRecycled()) {
                drawScaled(c, wallpaper, 1f, 0f, 0f, 255);
            }
            c.drawColor(Color.argb(ClockScene.dim(prefs, ambient), 0, 0, 0));
            c.save();
            c.translate((getWidth() - 1920 * scale) / 2, (getHeight() - 1080 * scale) / 2);
            c.scale(scale, scale);
            clock.draw(c, prefs, ambient, true);
            c.restore();
        }
    }
}
