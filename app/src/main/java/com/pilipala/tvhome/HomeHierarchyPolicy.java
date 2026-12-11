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

    static final float BRAND_PILL_PADDING = 4f;
    static final float BRAND_CONTENT_TOP = 95f;
    static final float BRAND_CONTENT_BOTTOM = 131f;
    static final float BRAND_PILL_LEFT_EXTRA = 8f;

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
     * Computes {left, top, right, bottom, radius} for the collapsed top-bar brand glass capsule
     * with 4px outer padding around the brand badge content bounds.
     */
    static float[] collapsedBrandPill(float contentLeft, float contentRight) {
        float left = contentLeft - BRAND_PILL_LEFT_EXTRA - BRAND_PILL_PADDING;
        float top = BRAND_CONTENT_TOP - BRAND_PILL_PADDING;
        float right = contentRight + BRAND_PILL_PADDING;
        float bottom = BRAND_CONTENT_BOTTOM + BRAND_PILL_PADDING;
        float radius = (bottom - top) * 0.5f;
        return new float[]{left, top, right, bottom, radius};
    }
}
