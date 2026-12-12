// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Pure deterministic Ken Burns slideshow policy for F5 Photo Screensaver.
 *
 * <p>Uses static photos from "我的壁纸", cycling every 12 seconds with gentle scaling strictly
 * bounded within [1.0, 1.08] and matching pan bounds that never expose blank edges.
 */
final class PhotoSlideshowPolicy {
    static final String PREF_AMBIENT_SOURCE = "ambient_source";
    static final int SOURCE_CURRENT_WALLPAPER = 0;
    static final int SOURCE_PHOTO_KEN_BURNS = 1;
    static final String[] SOURCE_LABELS = {"当前壁纸", "照片轮播（Ken Burns 推拉）"};

    static final long SLIDE_DURATION_MS = 12_000L;
    static final long CROSSFADE_MS = 1_200L;
    static final float SCALE_MIN = 1.00f;
    static final float SCALE_MAX = 1.08f;
    static final float MAX_PAN_FRACTION = 0.032f;

    static final class Frame {
        final int currentIndex;
        final int previousIndex;
        final float crossfadeAlpha;
        final float scale;
        final float panXFraction;
        final float panYFraction;

        Frame(int currentIndex, int previousIndex, float crossfadeAlpha,
              float scale, float panXFraction, float panYFraction) {
            this.currentIndex = currentIndex;
            this.previousIndex = previousIndex;
            this.crossfadeAlpha = crossfadeAlpha;
            this.scale = scale;
            this.panXFraction = panXFraction;
            this.panYFraction = panYFraction;
        }
    }

    private static final float[][] PAN_DIRS = {
            {1f, 0.55f},
            {-1f, 0.45f},
            {0.85f, -0.55f},
            {-0.9f, -0.5f}
    };

    private PhotoSlideshowPolicy() {}

    static int clampSource(int raw) {
        return raw == SOURCE_PHOTO_KEN_BURNS ? SOURCE_PHOTO_KEN_BURNS : SOURCE_CURRENT_WALLPAPER;
    }

    static String sourceLabel(int source) {
        return SOURCE_LABELS[clampSource(source)];
    }

    static Frame evaluate(long elapsedMs, int photoCount) {
        if (photoCount <= 0) {
            return new Frame(0, -1, 1f, SCALE_MIN, 0f, 0f);
        }
        long safeElapsed = Math.max(0L, elapsedMs);
        long cycleIndex = safeElapsed / SLIDE_DURATION_MS;
        int current = (int) (cycleIndex % photoCount);
        long inSlide = safeElapsed % SLIDE_DURATION_MS;
        float t = Math.max(0f, Math.min(1f, inSlide / (float) SLIDE_DURATION_MS));
        float eased = t * t * (3f - 2f * t);

        // Alternate subtle zoom-in [1.0 -> 1.08] and zoom-out [1.08 -> 1.0] across slides.
        boolean zoomIn = (cycleIndex % 2L) == 0L;
        float rawScale = zoomIn
                ? (SCALE_MIN + (SCALE_MAX - SCALE_MIN) * eased)
                : (SCALE_MAX - (SCALE_MAX - SCALE_MIN) * eased);
        float scale = Math.max(SCALE_MIN, Math.min(SCALE_MAX, rawScale));

        // Bound translation within available overscan ((scale - 1) / 2) so edges never bleed.
        float safeOverscan = Math.min(MAX_PAN_FRACTION, Math.max(0f, (scale - 1f) * 0.45f));
        float[] dir = PAN_DIRS[(int) (cycleIndex % PAN_DIRS.length)];
        float sweep = (eased - 0.5f) * 2f; // -1 .. +1
        float panX = Math.max(-safeOverscan, Math.min(safeOverscan, dir[0] * safeOverscan * sweep));
        float panY = Math.max(-safeOverscan, Math.min(safeOverscan, dir[1] * safeOverscan * sweep));

        int prev = -1;
        float crossfade = 1f;
        if (photoCount > 1 && cycleIndex > 0L && inSlide < CROSSFADE_MS) {
            prev = (current + photoCount - 1) % photoCount;
            crossfade = Math.max(0f, Math.min(1f, inSlide / (float) CROSSFADE_MS));
        }
        return new Frame(current, prev, crossfade, scale, panX, panY);
    }
}
