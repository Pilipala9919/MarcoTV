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
        // 1. Clip & narrowed 30px bottom fade band [1050, 1080] (per-row Y attenuation, zero saveLayer)
        check("clip_bounds_extended_to_1080_with_30px_fade_band",
                HomeShelfScrollPolicy.CLIP_TOP == 285f
                        && HomeShelfScrollPolicy.CLIP_BOTTOM == 1080f
                        && HomeShelfScrollPolicy.BOTTOM_FADE_HEIGHT == 30f
                        && HomeShelfScrollPolicy.BOTTOM_FADE_TOP == 1050f);

        // 2. Default shelfCenterY (card_row_position=75, card_height=180) exposes ~96px of next row at 45% opacity, no labels
        HomeAppearanceCache cache = new HomeAppearanceCache();
        float defaultY = cache.shelfCenterY();
        check("default_shelf_center_preserved", Math.abs(defaultY - 773.75f) < 0.01f);
        float exposedPx = HomeShelfScrollPolicy.exposedNextRowPx(defaultY, cache.cardHeightPx);
        float exposed = HomeShelfScrollPolicy.exposedNextRowRatio(defaultY, cache.cardHeightPx);
        check("next_row_exposes_96px_at_default",
                Math.abs(exposedPx - 96f) < 1.5f
                        && Math.abs(exposed - (96f / 180f)) < 0.01f);
        check("next_row_opacity_is_45_percent", Math.abs(HomeShelfScrollPolicy.rowOpacity(1f) - 0.45f) < 0.0001f);
        check("next_row_suppresses_tile_labels", HomeShelfScrollPolicy.tileLabelAlphaScale(1f) == 0f
                && HomeShelfScrollPolicy.tileLabelAlphaScale(0f) == 1f);
        check("next_row_suppresses_shadows_and_heavy_shaders_with_smooth_transition",
                HomeShelfScrollPolicy.tileShadowAlphaScale(0f) == 1f
                        && HomeShelfScrollPolicy.tileShadowAlphaScale(1f) == 0f
                        && HomeShelfScrollPolicy.tileShadowAlphaScale(-1f) == 0f
                        && HomeShelfScrollPolicy.tileShadowAlphaScale(0.325f) > 0.45f
                        && HomeShelfScrollPolicy.tileShadowAlphaScale(0.325f) < 0.55f
                        && HomeShelfScrollPolicy.tileDetailAlphaScale(0f) == 1f
                        && HomeShelfScrollPolicy.tileDetailAlphaScale(1f) == 0f
                        && HomeShelfScrollPolicy.tileDetailAlphaScale(-1f) == 0f
                        && HomeShelfScrollPolicy.tileDetailAlphaScale(0.35f) > 0.45f
                        && HomeShelfScrollPolicy.tileDetailAlphaScale(0.35f) < 0.55f);

        // 3. No hard cutoff at 0.96 rows; per-row Y bottom fade leaves active & next preview intact and fades [1050, 1080]
        float pitch = HomeShelfScrollPolicy.rowPitch(defaultY, cache.cardHeightPx);
        float yAt000 = HomeShelfScrollPolicy.rowCenterY(defaultY, 0.00f, pitch);
        float yAt096 = HomeShelfScrollPolicy.rowCenterY(defaultY, 0.96f, pitch);
        float yAt100 = HomeShelfScrollPolicy.rowCenterY(defaultY, 1.00f, pitch);
        float yAt110 = HomeShelfScrollPolicy.rowCenterY(defaultY, 1.10f, pitch);
        check("visible_beyond_legacy_096_cutoff",
                HomeShelfScrollPolicy.isRowVisible(yAt096, cache.cardHeightPx, 0.96f)
                        && HomeShelfScrollPolicy.isRowVisible(yAt100, cache.cardHeightPx, 1.00f)
                        && HomeShelfScrollPolicy.isRowVisible(yAt110, cache.cardHeightPx, 1.10f));
        check("per_row_y_bottom_fade_preserves_active_and_next_preview_and_attenuates_1050_to_1080",
                HomeShelfScrollPolicy.bottomFadeAlpha(yAt000, cache.cardHeightPx) == 1f
                        && HomeShelfScrollPolicy.bottomFadeAlpha(yAt100, cache.cardHeightPx) == 1f
                        && Math.abs(HomeShelfScrollPolicy.effectiveRowOpacity(yAt100, cache.cardHeightPx, 1f) - 0.45f) < 0.001f
                        && Math.abs(HomeShelfScrollPolicy.bottomFadeAlpha(1065f + cache.cardHeightPx * 0.5f, cache.cardHeightPx) - 0.5f) < 0.001f
                        && HomeShelfScrollPolicy.bottomFadeAlpha(1080f + cache.cardHeightPx * 0.5f, cache.cardHeightPx) == 0f);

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
