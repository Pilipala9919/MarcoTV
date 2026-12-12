// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Preventive stability guards for known TV-launcher failure modes (C2):
 * 1) Cold-start black-screen watchdog: logs diagnostics and recreates MainActivity at most once
 *    per boot round if the first frame does not draw within 5 seconds.
 * 2) Live-wallpaper transition poster cover rule: always keeps the static poster opaque on exit
 *    or re-entry until the video decoder confirms its first rendered frame.
 * 3) Frosted-glass backdrop version tracker: detects wallpaperGeneration changes so ControlCenter
 *    and AllAppsDrawer regenerate their blurred backdrop immediately.
 */
final class StabilityGuards {
    static final long FIRST_FRAME_TIMEOUT_MS = 5000L;
    static final String PREFS_NAME = "stability_guards";
    static final String KEY_LAST_RECREATE_BOOT = "first_frame_recreate_boot";
    static final String DIAG_COLD_START_FIRST_FRAME_TIMEOUT = "COLD_START_FIRST_FRAME_TIMEOUT";
    static final String DIAG_COLD_START_RECREATE = "COLD_START_RECREATE";

    enum TimeoutAction {
        NONE,
        LOG_ONLY,
        LOG_AND_RECREATE
    }

    private StabilityGuards() {}

    static String normalizeBootKey(String raw) {
        if (raw == null) return "unknown";
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? "unknown" : trimmed;
    }

    /** Tracks whether MainActivity drew its first frame and caps auto-recreate to once per boot. */
    static final class FirstFrameGuard {
        private boolean firstFrameDrawn;
        private boolean timeoutHandled;

        void markFirstFrameDrawn() {
            firstFrameDrawn = true;
        }

        boolean isFirstFrameDrawn() {
            return firstFrameDrawn;
        }

        boolean shouldArmWatchdog(boolean interactive) {
            return !firstFrameDrawn && !timeoutHandled && interactive;
        }

        TimeoutAction evaluateTimeout(boolean foreground, boolean interactive, boolean finishing, boolean destroyed,
                                      String currentBootKey, String lastRecreateBootKey) {
            if (firstFrameDrawn || timeoutHandled || !foreground || !interactive || finishing || destroyed) {
                return TimeoutAction.NONE;
            }
            timeoutHandled = true;
            String current = normalizeBootKey(currentBootKey);
            String recorded = lastRecreateBootKey == null ? "" : lastRecreateBootKey.trim();
            if (current.equals(recorded)) {
                return TimeoutAction.LOG_ONLY;
            }
            return TimeoutAction.LOG_AND_RECREATE;
        }

        TimeoutAction evaluateTimeout(boolean foreground, boolean finishing, boolean destroyed,
                                      String currentBootKey, String lastRecreateBootKey) {
            return evaluateTimeout(foreground, true, finishing, destroyed, currentBootKey, lastRecreateBootKey);
        }
    }

    /**
     * Returns true when the static poster overlay should be snapped opaque immediately:
     * whenever leaving the launcher with a live video wallpaper active, or whenever the
     * video decoder has not yet confirmed its first rendered frame.
     */
    static boolean shouldCoverWithPosterOnTransition(boolean hasVideo, boolean leavingApp, boolean videoReady) {
        if (!hasVideo) return false;
        return leavingApp || !videoReady;
    }

    /** Tracks wallpaperGeneration and viewport size for blurred frosted-glass surfaces. */
    static final class BackdropVersionTracker {
        private int lastGeneration = -1;
        private int lastWidth;
        private int lastHeight;

        boolean needsRegeneration(int wallpaperGeneration, int width, int height) {
            return lastGeneration != wallpaperGeneration
                    || lastWidth != width
                    || lastHeight != height;
        }

        void markGenerated(int wallpaperGeneration, int width, int height) {
            lastGeneration = wallpaperGeneration;
            lastWidth = width;
            lastHeight = height;
        }

        /** Marks the cached backdrop dirty when wallpaperGeneration changes; returns true if changed. */
        boolean onGenerationChanged(int wallpaperGeneration) {
            if (lastGeneration == wallpaperGeneration) return false;
            lastGeneration = -1;
            return true;
        }

        int lastGeneration() {
            return lastGeneration;
        }

        void reset() {
            lastGeneration = -1;
            lastWidth = 0;
            lastHeight = 0;
        }
    }
}
