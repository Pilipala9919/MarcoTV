// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * MotionSpring-driven 180ms app launch transition state:
 * selected tile scales from 1.0 to 1.15 and fades out while remaining desktop content fades 30%.
 * Pure Java (no Android runtime dependency) for deterministic host-side verification.
 */
final class LaunchTransitionModel {
    static final String PREF_KEY = "launch_transition_enabled";
    static final long DURATION_MS = 180L;
    static final float DURATION_SECONDS = 0.18f;
    static final float SELECTED_SCALE_END = 1.15f;
    static final float OTHER_CONTENT_FADE = 0.30f;
    static final float SPRING_FREQUENCY = 34f;
    static final float SPRING_TOLERANCE = 0.004f;

    final MotionSpring spring = new MotionSpring(0f, SPRING_FREQUENCY, SPRING_TOLERANCE);
    private boolean active;
    private String targetId;
    private float elapsedSeconds;
    private boolean readyDispatched;

    boolean isActive() {
        return active;
    }

    String targetId() {
        return targetId;
    }

    boolean isTarget(String tileId) {
        return active && targetId != null && targetId.equals(tileId);
    }

    boolean start(String tileId) {
        if (active || tileId == null || tileId.isEmpty()) return false;
        active = true;
        targetId = tileId;
        elapsedSeconds = 0f;
        readyDispatched = false;
        spring.snap(0f);
        spring.target(1f);
        return true;
    }

    /** Advances the launch transition by raw frame delta seconds. Returns true while still animating. */
    boolean step(float seconds) {
        if (!active) return false;
        if (seconds > 0f) {
            elapsedSeconds += seconds;
        }
        boolean moving = spring.step(seconds);
        if (elapsedSeconds >= DURATION_SECONDS || !moving) {
            spring.snap(1f);
            return false;
        }
        return true;
    }

    /** Returns true exactly once when the 180ms transition has completed and startActivity should fire. */
    boolean consumeReady() {
        if (!active || readyDispatched) return false;
        if (elapsedSeconds >= DURATION_SECONDS || spring.value >= 0.996f) {
            readyDispatched = true;
            return true;
        }
        return false;
    }

    /** Immediately restores idle state (used on launch failure fallback or lifecycle pause/return). */
    void cancel() {
        active = false;
        targetId = null;
        elapsedSeconds = 0f;
        readyDispatched = false;
        spring.snap(0f);
    }

    float progress() {
        return active ? clamp01(spring.value) : 0f;
    }

    float selectedScaleMultiplier(String tileId) {
        if (!isTarget(tileId)) return 1f;
        return 1f + (SELECTED_SCALE_END - 1f) * progress();
    }

    float selectedAlphaMultiplier(String tileId) {
        if (!isTarget(tileId)) return 1f;
        return 1f - progress();
    }

    float otherContentAlphaMultiplier() {
        if (!active) return 1f;
        return 1f - OTHER_CONTENT_FADE * progress();
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
