// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/** Host-side offline verification for V3 next-row preview and continuous vertical shelf scrolling. */
public final class HomeShelfScrollChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        // 1. Clip & bottom fade geometry
        check("clip_bounds_extended_to_1080_with_60px_fade",
                HomeShelfScrollPolicy.CLIP_TOP == 285f
                        && HomeShelfScrollPolicy.CLIP_BOTTOM == 1080f
                        && HomeShelfScrollPolicy.BOTTOM_FADE_HEIGHT == 60f
                        && HomeShelfScrollPolicy.BOTTOM_FADE_TOP == 1020f);

        // 2. Default shelfCenterY (card_row_position=75, card_height=180) exposes 40% of next row at 45% opacity, no labels
        HomeAppearanceCache cache = new HomeAppearanceCache();
        float defaultY = cache.shelfCenterY();
        check("default_shelf_center_preserved", Math.abs(defaultY - 773.75f) < 0.01f);
        float exposed = HomeShelfScrollPolicy.exposedNextRowRatio(defaultY, cache.cardHeightPx);
        check("next_row_exposes_40_percent_at_default", Math.abs(exposed - 0.40f) < 0.01f);
        check("next_row_opacity_is_45_percent", Math.abs(HomeShelfScrollPolicy.rowOpacity(1f) - 0.45f) < 0.0001f);
        check("next_row_suppresses_tile_labels", HomeShelfScrollPolicy.tileLabelAlphaScale(1f) == 0f
                && HomeShelfScrollPolicy.tileLabelAlphaScale(0f) == 1f);

        // 3. No hard cutoff at 0.96 rows; continuous distance attenuation
        float pitch = HomeShelfScrollPolicy.rowPitch(defaultY, cache.cardHeightPx);
        float yAt096 = HomeShelfScrollPolicy.rowCenterY(defaultY, 0.96f, pitch);
        float yAt100 = HomeShelfScrollPolicy.rowCenterY(defaultY, 1.00f, pitch);
        float yAt110 = HomeShelfScrollPolicy.rowCenterY(defaultY, 1.10f, pitch);
        check("visible_beyond_legacy_096_cutoff",
                HomeShelfScrollPolicy.isRowVisible(yAt096, cache.cardHeightPx, 0.96f)
                        && HomeShelfScrollPolicy.isRowVisible(yAt100, cache.cardHeightPx, 1.00f)
                        && HomeShelfScrollPolicy.isRowVisible(yAt110, cache.cardHeightPx, 1.10f));
        check("next_row_intersects_60px_bottom_fade",
                HomeShelfScrollPolicy.intersectsBottomFade(yAt100, cache.cardHeightPx));

        boolean smoothOpacity = true;
        float prevOp = HomeShelfScrollPolicy.rowOpacity(-1.2f);
        for (int step = -119; step <= 260; step++) {
            float d = step / 100f;
            float op = HomeShelfScrollPolicy.rowOpacity(d);
            smoothOpacity &= op >= 0f && op <= 1f && Math.abs(op - prevOp) < 0.03f;
            prevOp = op;
        }
        check("opacity_attenuation_is_continuous_across_all_distances", smoothOpacity);

        // 4. Active row tile label never collides with previewed next-row title across all heights & positions
        boolean clearanceSafe = true;
        for (int heightPct : new int[]{70, 100, 130}) {
            float h = 1.8f * heightPct;
            for (int pos : new int[]{0, 25, 50, 75, 100}) {
                cache.cardHeightPx = h;
                cache.cardRowPosition = pos;
                float cy = cache.shelfCenterY();
                float p = HomeShelfScrollPolicy.rowPitch(cy, h);
                float activeLabelBottom = cy + h / 2f + 68f + 6f;
                float nextRowCenter = HomeShelfScrollPolicy.rowCenterY(cy, 1f, p);
                float nextTitleIconTop = nextRowCenter - h / 2f - HomeShelfScrollPolicy.titleLift(1f) - 18f;
                clearanceSafe &= nextTitleIconTop >= activeLabelBottom - 2f;
            }
        }
        check("next_row_heading_clears_active_tile_label_across_all_sizes", clearanceSafe);

        // 5. card_row_position parameter remains effective across 0..100
        cache.cardHeightPx = 180f;
        cache.cardRowPosition = 0;
        float pos0 = cache.shelfCenterY();
        cache.cardRowPosition = 25;
        float pos25 = cache.shelfCenterY();
        cache.cardRowPosition = 75;
        float pos75 = cache.shelfCenterY();
        cache.cardRowPosition = 100;
        float pos100 = cache.shelfCenterY();
        check("card_row_position_still_moves_shelf_monotonically",
                Math.abs(pos0 - 485f) < 0.01f
                        && Math.abs(pos25 - 581.25f) < 0.01f
                        && Math.abs(pos75 - 773.75f) < 0.01f
                        && Math.abs(pos100 - 870f) < 0.01f);

        // 6. Deterministic 60fps frame clock: rapid Up/Down presses keep section spring continuous with no frame jump
        MotionSpring section = new MotionSpring(0f, 20f, 0.001f);
        int[] keyTargets = {1, 2, 3, 2, 1, 2, 3, 0, 1, 3, 2, 0};
        boolean continuous = true;
        boolean velocityPreserved = true;
        float maxStep = 0f;
        float dt = 1f / 60f;
        for (int target : keyTargets) {
            float posBeforeTarget = section.value;
            float velBeforeTarget = section.velocity;
            section.target(target);
            velocityPreserved &= (section.value == posBeforeTarget && section.velocity == velBeforeTarget);
            for (int f = 0; f < 3; f++) {
                float prev = section.value;
                section.step(dt);
                float delta = Math.abs(section.value - prev);
                if (delta > maxStep) maxStep = delta;
                // At 60Hz with frequency=20 across max 3-row span, a single frame step must stay continuous (< 0.45 row)
                continuous &= Float.isFinite(section.value) && delta < 0.45f
                        && section.value >= -0.05f && section.value <= 3.05f;
            }
        }
        check("rapid_up_down_preserves_section_position_and_velocity", velocityPreserved);
        check("rapid_up_down_never_jumps_frames", continuous && maxStep > 0.01f);

        section.target(2f);
        for (int f = 0; f < 180; f++) section.step(dt);
        check("section_settles_cleanly_after_rapid_input",
                section.value == 2f && section.velocity == 0f && !section.step(dt));

        System.out.println("OK " + passed + " shelf scroll checks");
    }
}
