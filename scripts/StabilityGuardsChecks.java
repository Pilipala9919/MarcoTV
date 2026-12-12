// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Offline checks for C2 preventive stability guards:
 * 1) Cold-start 5s first-frame watchdog (log + max one recreate per boot round).
 * 2) Live-wallpaper transition poster cover gating & even-aligned Surface dimensions.
 * 3) Frosted-glass wallpaperGeneration invalidation tracker.
 */
public final class StabilityGuardsChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        // 1. Cold-start first-frame watchdog
        check("first_frame_timeout_is_5_seconds",
                StabilityGuards.FIRST_FRAME_TIMEOUT_MS == 5000L);
        check("diagnostic_event_codes_match_strict_format",
                StabilityGuards.DIAG_COLD_START_FIRST_FRAME_TIMEOUT.matches("[A-Z_]{1,60}")
                        && StabilityGuards.DIAG_COLD_START_RECREATE.matches("[A-Z_]{1,60}"));

        StabilityGuards.FirstFrameGuard firstBoot = new StabilityGuards.FirstFrameGuard();
        StabilityGuards.TimeoutAction firstAction = firstBoot.evaluateTimeout(true, false, false, "bc:12", "");
        check("first_timeout_in_boot_logs_and_recreates",
                firstAction == StabilityGuards.TimeoutAction.LOG_AND_RECREATE);
        check("same_instance_second_timeout_is_noop",
                firstBoot.evaluateTimeout(true, false, false, "bc:12", "bc:12")
                        == StabilityGuards.TimeoutAction.NONE);

        StabilityGuards.FirstFrameGuard recreatedSameBoot = new StabilityGuards.FirstFrameGuard();
        check("second_timeout_same_boot_logs_only_never_recreates_twice",
                recreatedSameBoot.evaluateTimeout(true, false, false, "bc:12", "bc:12")
                        == StabilityGuards.TimeoutAction.LOG_ONLY);

        StabilityGuards.FirstFrameGuard nextBoot = new StabilityGuards.FirstFrameGuard();
        check("next_boot_round_allows_one_recreate_again",
                nextBoot.evaluateTimeout(true, false, false, "bc:13", "bc:12")
                        == StabilityGuards.TimeoutAction.LOG_AND_RECREATE);

        StabilityGuards.FirstFrameGuard drawnGuard = new StabilityGuards.FirstFrameGuard();
        drawnGuard.markFirstFrameDrawn();
        check("drawn_first_frame_cancels_timeout_action",
                drawnGuard.isFirstFrameDrawn()
                        && drawnGuard.evaluateTimeout(true, false, false, "bc:14", "")
                                == StabilityGuards.TimeoutAction.NONE);

        StabilityGuards.FirstFrameGuard bgGuard = new StabilityGuards.FirstFrameGuard();
        check("background_finishing_or_destroyed_never_recreates",
                bgGuard.evaluateTimeout(false, true, false, false, "bc:14", "") == StabilityGuards.TimeoutAction.NONE
                        && bgGuard.evaluateTimeout(true, true, true, false, "bc:14", "") == StabilityGuards.TimeoutAction.NONE
                        && bgGuard.evaluateTimeout(true, true, false, true, "bc:14", "") == StabilityGuards.TimeoutAction.NONE);

        StabilityGuards.FirstFrameGuard sleepGuard = new StabilityGuards.FirstFrameGuard();
        check("non_interactive_screen_off_does_not_arm_or_recreate_or_consume_guard",
                !sleepGuard.shouldArmWatchdog(false)
                        && sleepGuard.shouldArmWatchdog(true)
                        && sleepGuard.evaluateTimeout(true, false, false, false, "bc:15", "") == StabilityGuards.TimeoutAction.NONE
                        // Still armed & active once screen becomes interactive later
                        && sleepGuard.shouldArmWatchdog(true)
                        && sleepGuard.evaluateTimeout(true, true, false, false, "bc:15", "") == StabilityGuards.TimeoutAction.LOG_AND_RECREATE);

        StabilityGuards.FirstFrameGuard blankBoot1 = new StabilityGuards.FirstFrameGuard();
        StabilityGuards.FirstFrameGuard blankBoot2 = new StabilityGuards.FirstFrameGuard();
        check("blank_boot_key_normalizes_and_still_caps_recreate",
                "unknown".equals(StabilityGuards.normalizeBootKey("  "))
                        && "unknown".equals(StabilityGuards.normalizeBootKey(null))
                        && blankBoot1.evaluateTimeout(true, false, false, "", "")
                                == StabilityGuards.TimeoutAction.LOG_AND_RECREATE
                        && blankBoot2.evaluateTimeout(true, false, false, null, "unknown")
                                == StabilityGuards.TimeoutAction.LOG_ONLY);

        // 2. Video wallpaper poster transition & even-aligned Surface size
        check("poster_covers_on_leave_and_before_ready_on_resume",
                StabilityGuards.shouldCoverWithPosterOnTransition(true, true, true)
                        && StabilityGuards.shouldCoverWithPosterOnTransition(true, false, false)
                        && !StabilityGuards.shouldCoverWithPosterOnTransition(true, false, true)
                        && !StabilityGuards.shouldCoverWithPosterOnTransition(false, true, false));

        check("poster_waits_for_decoder_first_frame_before_reveal",
                !LiveWallpaperPolicy.shouldReveal(LiveWallpaperPolicy.Backend.TEXTURE, true, true, false, 0, 0)
                        && !LiveWallpaperPolicy.shouldReveal(LiveWallpaperPolicy.Backend.TEXTURE, true, true, false, 1, 0)
                        && LiveWallpaperPolicy.shouldReveal(LiveWallpaperPolicy.Backend.TEXTURE, true, true, true, 1, 0)
                        && !LiveWallpaperPolicy.shouldReveal(LiveWallpaperPolicy.Backend.SURFACE, true, true, true, 0, 1)
                        && LiveWallpaperPolicy.shouldReveal(LiveWallpaperPolicy.Backend.SURFACE, true, true, false, 0, 2));

        check("align_even_rounds_positive_odds_up_and_preserves_evens",
                LiveWallpaperPolicy.alignEven(0) == 0
                        && LiveWallpaperPolicy.alignEven(-5) == 0
                        && LiveWallpaperPolicy.alignEven(1) == 2
                        && LiveWallpaperPolicy.alignEven(2) == 2
                        && LiveWallpaperPolicy.alignEven(1365) == 1366
                        && LiveWallpaperPolicy.alignEven(3413) == 3414
                        && LiveWallpaperPolicy.alignEven(1920) == 1920);

        int[][] cases = {
                {1920, 1080, 1920, 1080},
                {1920, 1080, 2560, 1080},
                {1920, 1080, 1080, 1920},
                {1366, 768, 1920, 1080},
                {1365, 767, 1920, 1080},
                {1920, 1080, 1920, 801},
                {1920, 1080, 1001, 1000},
                {1920, 1080, 1000, 1001},
        };
        boolean allEvenAndCovering = true;
        for (int[] c : cases) {
            int[] sz = LiveWallpaperPolicy.evenAlignedSurfaceSize(c[0], c[1], c[2], c[3]);
            if (sz[0] <= 0 || sz[1] <= 0 || (sz[0] & 1) != 0 || (sz[1] & 1) != 0
                    || sz[0] < c[0] || sz[1] < c[1]) {
                allEvenAndCovering = false;
                break;
            }
            float targetAspect = c[2] / (float) c[3];
            float actualAspect = sz[0] / (float) sz[1];
            if (Math.abs(actualAspect - targetAspect) / targetAspect > 0.01f) {
                allEvenAndCovering = false;
                break;
            }
        }
        int[] portraitEven = LiveWallpaperPolicy.evenAlignedSurfaceSize(1920, 1080, 1080, 1920);
        int[] cinemaOdd = LiveWallpaperPolicy.evenAlignedSurfaceSize(1920, 1080, 1920, 801);
        check("even_aligned_surface_size_preserves_aspect_cover_and_even_stride",
                allEvenAndCovering
                        && portraitEven[0] == 1920 && portraitEven[1] == 3414
                        && cinemaOdd[0] == 2590 && cinemaOdd[1] == 1080);

        // 3. Frosted-glass wallpaperGeneration tracker
        StabilityGuards.BackdropVersionTracker tracker = new StabilityGuards.BackdropVersionTracker();
        check("backdrop_tracker_starts_dirty_and_caches_same_generation",
                tracker.needsRegeneration(1, 1920, 1080)
                        && tracker.lastGeneration() == -1);
        tracker.markGenerated(1, 1920, 1080);
        check("backdrop_tracker_hits_cache_for_matching_generation_and_size",
                !tracker.needsRegeneration(1, 1920, 1080)
                        && !tracker.onGenerationChanged(1)
                        && tracker.lastGeneration() == 1);
        check("backdrop_tracker_invalidates_on_generation_bump_and_size_change",
                tracker.needsRegeneration(2, 1920, 1080)
                        && tracker.needsRegeneration(1, 1280, 720)
                        && tracker.onGenerationChanged(2)
                        && tracker.lastGeneration() == -1
                        && tracker.needsRegeneration(2, 1920, 1080));
        tracker.markGenerated(2, 1920, 1080);
        tracker.reset();
        check("backdrop_tracker_reset_forces_regeneration",
                tracker.lastGeneration() == -1 && tracker.needsRegeneration(2, 1920, 1080));

        System.out.println("OK " + passed + " stability guard checks");
    }
}
