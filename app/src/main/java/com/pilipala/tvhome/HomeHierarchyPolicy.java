// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.Map;

/**
 * Pure visual hierarchy and upgrade-migration rules for Marco TV's home screen (V1).
 * Independent of Android runtime so offline tests can verify every branch directly.
 */
final class HomeHierarchyPolicy {
    private HomeHierarchyPolicy() {}

    static final int LEGACY_CLOCK_SIZE = 96;
    static final int DEFAULT_CLOCK_SIZE = 68;
    static final int CLOCK_SIZE_MIN = 36;
    static final int CLOCK_SIZE_MAX = 160;
    static final int DEFAULT_AMBIENT_CLOCK_SIZE = 176;
    static final String CLOCK_SIZE_MIGRATION_KEY = "clock_size_v023";

    static final float ROW_TITLE_SIZE = DesignTokens.TEXT_ROW_TITLE;
    static final float ROW_TITLE_OPACITY = 0.85f;
    static final float FOCUS_TILE_LABEL_SIZE = DesignTokens.TEXT_TILE_LABEL;
    static final int LABEL_DEFAULT_OPACITY = 0;
    static final int LABEL_ALWAYS_SHOW_PRESET = 55;
    static final float HEADER_CONTAINER_EXPAND_THRESHOLD = 0.005f;

    /**
     * Returns true when a one-time v0.23.0 migration should update clock_size to DEFAULT_CLOCK_SIZE:
     * only when not yet migrated and clock_size is either absent or still at the legacy default (96).
     * Any customized value (!= 96) is preserved untouched.
     */
    static boolean shouldMigrateClockSize(boolean migratedV023, boolean hasClockSize, int currentClockSize) {
        if (migratedV023) return false;
        return !hasClockSize || currentClockSize == LEGACY_CLOCK_SIZE;
    }

    /** Pure map helper exercising the same one-time clock_size migration as MainActivity. */
    static boolean applyClockSizeMigration(Map<String, Object> prefs) {
        Object flag = prefs.get(CLOCK_SIZE_MIGRATION_KEY);
        boolean migrated = Boolean.TRUE.equals(flag);
        if (migrated) return false;
        boolean hasClockSize = prefs.containsKey("clock_size");
        int current = LEGACY_CLOCK_SIZE;
        Object raw = prefs.get("clock_size");
        if (raw instanceof Number) current = ((Number) raw).intValue();
        boolean changed = shouldMigrateClockSize(false, hasClockSize, current);
        prefs.put(CLOCK_SIZE_MIGRATION_KEY, Boolean.TRUE);
        if (changed) {
            prefs.put("clock_size", DEFAULT_CLOCK_SIZE);
        }
        return changed;
    }

    /** Toggles the Magic Desktop "始终显示名称（55%）" quick preset against label_opacity. */
    static int toggleAlwaysShowLabelPreset(int currentLabelOpacity) {
        return currentLabelOpacity == LABEL_ALWAYS_SHOW_PRESET
                ? LABEL_DEFAULT_OPACITY
                : LABEL_ALWAYS_SHOW_PRESET;
    }

    static boolean isAlwaysShowLabelPresetActive(int currentLabelOpacity) {
        return currentLabelOpacity == LABEL_ALWAYS_SHOW_PRESET;
    }

    /**
     * The top-left brand button stays transparent when collapsed and unfocused;
     * the frosted dark container bar only renders while expanding or expanded.
     */
    static boolean shouldDrawHeaderContainer(float expand) {
        return expand > HEADER_CONTAINER_EXPAND_THRESHOLD;
    }

    /**
     * On bright wallpapers, collapsed transparent brand text adapts to dark ink
     * and smoothly blends back to white as the frosted glass bar expands.
     */
    static float collapsedBrandDarkInkWeight(boolean brightHeader, float expand) {
        if (!brightHeader) return 0f;
        return Math.max(0f, Math.min(1f, 1f - expand));
    }

    /** Focus highlight fill shown ONLY while the top header bar actually holds focus. */
    static int headerFocusPillColor(boolean inExpandedBar, boolean brightFocusedSlot) {
        if (inExpandedBar) return DesignTokens.GLASS_PILL_EXPANDED;
        return brightFocusedSlot ? DesignTokens.GLASS_PILL_DARK : DesignTokens.GLASS_PILL_LIGHT;
    }

    static final float CLOCK_CAPSULE_FADE_OUT_WIDTH = 204f;
    static final float CLOCK_CAPSULE_FULL_WIDTH = 236f;

    /**
     * Computes {left, top, right, bottom} in 1920x1080 virtual coordinates for the Now Playing
     * Clock Capsule so it sits cleanly to the left of the top-right clock & Wi-Fi icon without
     * colliding with the top-left brand header pill (even when expanded at large clock sizes).
     */
    static float[] computeClockCapsuleBounds(float clockLeftX, float headerRightEdgeX) {
        float rightEdge = Math.max(540f, clockLeftX - 96f);
        float minLeft = Math.max(330f, headerRightEdgeX + 24f);
        float availW = Math.max(0f, Math.min(410f, rightEdge - minLeft));
        float leftEdge = rightEdge - availW;
        return new float[]{leftEdge, 76f, rightEdge, 140f};
    }

    /**
     * Smoothly fades out the top-right Clock Capsule when an expanded header bar and oversized
     * desktop clock leave less than {@link #CLOCK_CAPSULE_FULL_WIDTH} of horizontal room.
     */
    static float clockCapsuleVisibility(float capsuleWidth) {
        if (!Float.isFinite(capsuleWidth) || capsuleWidth <= CLOCK_CAPSULE_FADE_OUT_WIDTH) {
            return 0f;
        }
        if (capsuleWidth >= CLOCK_CAPSULE_FULL_WIDTH) {
            return 1f;
        }
        return (capsuleWidth - CLOCK_CAPSULE_FADE_OUT_WIDTH)
                / (CLOCK_CAPSULE_FULL_WIDTH - CLOCK_CAPSULE_FADE_OUT_WIDTH);
    }
}
