// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Pure directional focus parallax controller for the active home tile.
 * Applies a +/-6px directional impulse driven by independent MotionSpring axes that re-center
 * within 300ms, separating background and content layers at an exact 1 : 1.6 ratio.
 */
final class FocusParallax {
    static final float MAX_SHIFT_PX = 6f;
    static final float CONTENT_TO_BG_RATIO = 1.6f;
    static final float BG_FACTOR = 1f / CONTENT_TO_BG_RATIO;
    static final float CONTENT_FACTOR = 1f;
    static final float RECENTER_FREQUENCY = 26f;
    static final float RECENTER_TOLERANCE = 0.05f;

    final MotionSpring axisX = new MotionSpring(0f, RECENTER_FREQUENCY, RECENTER_TOLERANCE);
    final MotionSpring axisY = new MotionSpring(0f, RECENTER_FREQUENCY, RECENTER_TOLERANCE);

    void impulse(int dirX, int dirY) {
        if (dirX != 0) {
            float sx = dirX > 0 ? MAX_SHIFT_PX : -MAX_SHIFT_PX;
            axisX.snap(sx);
            axisX.target(0f);
        }
        if (dirY != 0) {
            float sy = dirY > 0 ? MAX_SHIFT_PX : -MAX_SHIFT_PX;
            axisY.snap(sy);
            axisY.target(0f);
        }
    }

    void reset() {
        axisX.snap(0f);
        axisY.snap(0f);
    }

    boolean step(float dt) {
        boolean mx = axisX.step(dt);
        boolean my = axisY.step(dt);
        return mx || my;
    }

    float backgroundOffsetX(float emphasis) {
        return axisX.value * BG_FACTOR * clamp01(emphasis);
    }

    float backgroundOffsetY(float emphasis) {
        return axisY.value * BG_FACTOR * clamp01(emphasis);
    }

    float contentOffsetX(float emphasis) {
        return axisX.value * CONTENT_FACTOR * clamp01(emphasis);
    }

    float contentOffsetY(float emphasis) {
        return axisY.value * CONTENT_FACTOR * clamp01(emphasis);
    }

    /** Relative content shift inside a card already shifted by backgroundOffset. */
    float relativeContentOffsetX(float emphasis) {
        return contentOffsetX(emphasis) - backgroundOffsetX(emphasis);
    }

    float relativeContentOffsetY(float emphasis) {
        return contentOffsetY(emphasis) - backgroundOffsetY(emphasis);
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
