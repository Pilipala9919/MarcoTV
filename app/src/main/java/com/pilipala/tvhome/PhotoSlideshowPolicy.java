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
    static final long FAIL_BACKOFF_BASE_MS = 15_000L;
    static final long FAIL_BACKOFF_MAX_MS = 300_000L;

    static final class Frame {
        final long cycleIndex;
        final int currentIndex;
        final int previousIndex;
        final float crossfadeAlpha;
        final float scale;
        final float panXFraction;
        final float panYFraction;
        final float prevScale;
        final float prevPanXFraction;
        final float prevPanYFraction;

        Frame(long cycleIndex, int currentIndex, int previousIndex, float crossfadeAlpha,
              float scale, float panXFraction, float panYFraction,
              float prevScale, float prevPanXFraction, float prevPanYFraction) {
            this.cycleIndex = cycleIndex;
            this.currentIndex = currentIndex;
            this.previousIndex = previousIndex;
            this.crossfadeAlpha = crossfadeAlpha;
            this.scale = scale;
            this.panXFraction = panXFraction;
            this.panYFraction = panYFraction;
            this.prevScale = prevScale;
            this.prevPanXFraction = prevPanXFraction;
            this.prevPanYFraction = prevPanYFraction;
        }
    }

    /**
     * Tracks slideshow decode state, resets in-flight index on discard, and skips corrupt photos
     * with bounded exponential backoff so failed decodes never spin on every VSync.
     */
    static final class SlideDecodeState {
        private int loadedIndex = -1;
        private int loadingIndex = -1;
        private int[] failCounts = new int[0];
        private long[] retryAfterMs = new long[0];

        void reset(int photoCount) {
            int n = Math.max(0, photoCount);
            loadedIndex = -1;
            loadingIndex = -1;
            failCounts = new int[n];
            retryAfterMs = new long[n];
        }

        int loadedIndex() {
            return loadedIndex;
        }

        int loadingIndex() {
            return loadingIndex;
        }

        boolean isBackedOff(int index, long nowMs) {
            return index >= 0 && index < retryAfterMs.length && retryAfterMs[index] > nowMs;
        }

        int resolveTargetIndex(int desiredIndex, long nowMs) {
            int n = failCounts.length;
            if (n <= 0) return -1;
            int start = ((desiredIndex % n) + n) % n;
            for (int offset = 0; offset < n; offset++) {
                int candidate = (start + offset) % n;
                if (retryAfterMs[candidate] <= nowMs) {
                    return candidate;
                }
            }
            return -1;
        }

        /** Returns the index to start decoding, or -1 if already loaded, already loading, or all backed off. */
        int beginLoad(int desiredIndex, long nowMs) {
            int target = resolveTargetIndex(desiredIndex, nowMs);
            if (target < 0 || target == loadedIndex || target == loadingIndex) {
                return -1;
            }
            loadingIndex = target;
            return target;
        }

        void onLoadSuccess(int index) {
            if (loadingIndex == index) loadingIndex = -1;
            loadedIndex = index;
            if (index >= 0 && index < failCounts.length) {
                failCounts[index] = 0;
                retryAfterMs[index] = 0L;
            }
        }

        long onLoadFailure(int index, long nowMs) {
            if (loadingIndex == index) loadingIndex = -1;
            if (index < 0 || index >= failCounts.length) return FAIL_BACKOFF_BASE_MS;
            int count = Math.min(10, failCounts[index] + 1);
            failCounts[index] = count;
            long delay = Math.min(FAIL_BACKOFF_MAX_MS, FAIL_BACKOFF_BASE_MS << Math.min(5, count - 1));
            retryAfterMs[index] = nowMs + delay;
            return delay;
        }

        /** Clears in-flight loading state when a queued task is discarded/stale without penalizing the photo. */
        void onTaskDiscarded(int index) {
            if (loadingIndex == index) loadingIndex = -1;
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

    private static float[] transformForCycle(long cycleIndex, float eased) {
        boolean zoomIn = (cycleIndex % 2L) == 0L;
        float rawScale = zoomIn
                ? (SCALE_MIN + (SCALE_MAX - SCALE_MIN) * eased)
                : (SCALE_MAX - (SCALE_MAX - SCALE_MIN) * eased);
        float scale = Math.max(SCALE_MIN, Math.min(SCALE_MAX, rawScale));
        float safeOverscan = Math.min(MAX_PAN_FRACTION, Math.max(0f, (scale - 1f) * 0.45f));
        float[] dir = PAN_DIRS[(int) (cycleIndex % PAN_DIRS.length)];
        float sweep = (eased - 0.5f) * 2f; // -1 .. +1
        float panX = Math.max(-safeOverscan, Math.min(safeOverscan, dir[0] * safeOverscan * sweep));
        float panY = Math.max(-safeOverscan, Math.min(safeOverscan, dir[1] * safeOverscan * sweep));
        return new float[]{scale, panX, panY};
    }

    static Frame evaluate(long elapsedMs, int photoCount) {
        if (photoCount <= 0) {
            return new Frame(0L, 0, -1, 1f, SCALE_MIN, 0f, 0f, SCALE_MIN, 0f, 0f);
        }
        long safeElapsed = Math.max(0L, elapsedMs);
        long cycleIndex = safeElapsed / SLIDE_DURATION_MS;
        int current = (int) (cycleIndex % photoCount);
        long inSlide = safeElapsed % SLIDE_DURATION_MS;
        float t = Math.max(0f, Math.min(1f, inSlide / (float) SLIDE_DURATION_MS));
        float eased = t * t * (3f - 2f * t);

        float[] cur = transformForCycle(cycleIndex, eased);
        int prev = -1;
        float crossfade = 1f;
        float prevScale = cur[0];
        float prevPanX = cur[1];
        float prevPanY = cur[2];
        if (photoCount > 1 && cycleIndex > 0L && inSlide < CROSSFADE_MS) {
            prev = (current + photoCount - 1) % photoCount;
            crossfade = Math.max(0f, Math.min(1f, inSlide / (float) CROSSFADE_MS));
            // Match exact ending transform (eased == 1.0) of the previous slide so crossfade never jumps.
            float[] prevEnd = transformForCycle(cycleIndex - 1L, 1f);
            prevScale = prevEnd[0];
            prevPanX = prevEnd[1];
            prevPanY = prevEnd[2];
        }
        return new Frame(cycleIndex, current, prev, crossfade, cur[0], cur[1], cur[2], prevScale, prevPanX, prevPanY);
    }
}
