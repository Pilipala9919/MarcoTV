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
    static final long DISPATCH_WATCHDOG_TIMEOUT_MS = 3000L;
    static final float DURATION_SECONDS = 0.18f;
    static final float SELECTED_SCALE_END = 1.15f;
    static final float OTHER_CONTENT_FADE = 0.30f;
    static final float SPRING_FREQUENCY = 34f;
    static final float SPRING_TOLERANCE = 0.004f;

    final MotionSpring spring = new MotionSpring(0f, SPRING_FREQUENCY, SPRING_TOLERANCE);
    private boolean active;
    private int targetRow = -1;
    private int targetIndex = -1;
    private float elapsedSeconds;
    private boolean readyDispatched;
    private long dispatchedAtMs = -1L;
    private boolean pauseObserved;

    boolean isActive() {
        return active;
    }

    boolean isDispatched() {
        return active && readyDispatched;
    }

    boolean isPauseObserved() {
        return pauseObserved;
    }

    int targetRow() {
        return targetRow;
    }

    int targetIndex() {
        return targetIndex;
    }

    boolean isTarget(int rowIndex, int tileIndex) {
        return active && targetRow == rowIndex && targetIndex == tileIndex;
    }

    boolean start(int rowIndex, int tileIndex) {
        if (active || rowIndex < 0 || tileIndex < 0) return false;
        active = true;
        targetRow = rowIndex;
        targetIndex = tileIndex;
        elapsedSeconds = 0f;
        readyDispatched = false;
        dispatchedAtMs = -1L;
        pauseObserved = false;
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
        return consumeReady(0L);
    }

    /** Records dispatch timestamp so the 3s watchdog can recover if neither onPause nor onStop arrives. */
    boolean consumeReady(long nowMs) {
        if (!active || readyDispatched) return false;
        if (elapsedSeconds >= DURATION_SECONDS || spring.value >= 0.996f) {
            readyDispatched = true;
            dispatchedAtMs = Math.max(0L, nowMs);
            pauseObserved = false;
            return true;
        }
        return false;
    }

    /** True while dispatched and awaiting either onPause/onStop or the 3s recovery watchdog. */
    boolean shouldArmDispatchWatchdog() {
        return active && readyDispatched && !pauseObserved;
    }

    /** True if >= 3s elapsed since launch dispatch with neither onPause nor onStop observed. */
    boolean isDispatchWatchdogExpired(long nowMs) {
        if (!active || !readyDispatched || pauseObserved || dispatchedAtMs < 0L) return false;
        return Math.max(0L, nowMs - dispatchedAtMs) >= DISPATCH_WATCHDOG_TIMEOUT_MS;
    }

    /** Restores idle state and key responsiveness if the 3s dispatch watchdog has expired. */
    boolean expireDispatchWatchdogIfDue(long nowMs) {
        if (!isDispatchWatchdogExpired(nowMs)) return false;
        cancel();
        return true;
    }

    /**
     * Activity onPause handler: cancels an unfinished transition before launch dispatch,
     * but preserves an already-dispatched transition until onStop/onResume so the tile does
     * not snap back visibly while the launched app window is appearing.
     *
     * @return true if the transition was cancelled.
     */
    boolean onActivityPause() {
        if (!active) return false;
        if (!readyDispatched) {
            cancel();
            return true;
        }
        pauseObserved = true;
        return false;
    }

    void onActivityStop() {
        cancel();
    }

    void onActivityResume() {
        cancel();
    }

    /** Immediately restores idle state (used on launch failure fallback, 3s timeout, or onStop/onResume). */
    void cancel() {
        active = false;
        targetRow = -1;
        targetIndex = -1;
        elapsedSeconds = 0f;
        readyDispatched = false;
        dispatchedAtMs = -1L;
        pauseObserved = false;
        spring.snap(0f);
    }

    float progress() {
        return active ? clamp01(spring.value) : 0f;
    }

    float selectedScaleMultiplier(int rowIndex, int tileIndex) {
        if (!isTarget(rowIndex, tileIndex)) return 1f;
        return 1f + (SELECTED_SCALE_END - 1f) * progress();
    }

    float selectedAlphaMultiplier(int rowIndex, int tileIndex) {
        if (!isTarget(rowIndex, tileIndex)) return 1f;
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
