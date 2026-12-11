// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.*;

/** Offline checks for M1 focus parallax (1:1.6 layered shift, +/-6px, <=300ms recenter) and damping prefs. */
public final class FocusParallaxChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        FocusParallax parallax = new FocusParallax();

        // 1. Directional +/-6px impulse & exact 1:1.6 background-to-content layer ratio
        parallax.impulse(1, 0);
        float bgX = parallax.backgroundOffsetX(1f);
        float contentX = parallax.contentOffsetX(1f);
        check("right_impulse_shifts_content_plus_6px", Math.abs(contentX - 6f) < 0.001f);
        check("parallax_bg_to_content_ratio_is_1_to_1_6", Math.abs((contentX / bgX) - 1.6f) < 0.001f);
        check("relative_content_shift_equals_content_minus_bg",
                Math.abs((bgX + parallax.relativeContentOffsetX(1f)) - contentX) < 0.001f);

        parallax.impulse(-1, 0);
        check("left_impulse_shifts_content_minus_6px", Math.abs(parallax.contentOffsetX(1f) + 6f) < 0.001f);

        parallax.reset();
        parallax.impulse(0, -1);
        float bgY = parallax.backgroundOffsetY(1f);
        float contentY = parallax.contentOffsetY(1f);
        check("up_impulse_shifts_y_minus_6px_with_ratio",
                Math.abs(contentY + 6f) < 0.001f && Math.abs((contentY / bgY) - 1.6f) < 0.001f);

        // 2. Unfocused tile (emphasis == 0) gets zero parallax offset
        check("unfocused_tile_receives_zero_parallax",
                parallax.backgroundOffsetX(0f) == 0f
                        && parallax.backgroundOffsetY(0f) == 0f
                        && parallax.contentOffsetX(0f) == 0f
                        && parallax.contentOffsetY(0f) == 0f);

        // 3. Independent MotionSpring re-centers within 300ms
        parallax.reset();
        parallax.impulse(1, 1);
        int framesToSettle = 0;
        for (int f = 1; f <= 60; f++) {
            boolean moving = parallax.step(1f / 60f);
            if (!moving) {
                framesToSettle = f;
                break;
            }
        }
        float recenterSeconds = framesToSettle / 60f;
        check("parallax_recenters_within_300ms",
                framesToSettle > 0 && recenterSeconds <= 0.30f
                        && parallax.axisX.value == 0f && parallax.axisY.value == 0f);

        // 4. BackupStore / SettingsCatalog / PreviewPreferences / HomeAppearanceCache sync
        check("focus_damping_mode_in_backup_allowlist_default_steady",
                SettingsCatalog.allowed("home", "focus_damping_mode")
                        && "i".equals(SettingsCatalog.expectedType("home", "focus_damping_mode"))
                        && Arrays.equals(SettingsCatalog.range("focus_damping_mode"), new int[]{0, 1})
                        && SettingsCatalog.defaultValue("focus_damping_mode", -1) == MotionSpring.MODE_STEADY);

        MockPrefs base = new MockPrefs();
        PreviewPreferences draft = new PreviewPreferences(base);
        HomeAppearanceCache cache = new HomeAppearanceCache();
        cache.reload(draft, base);
        check("appearance_cache_defaults_to_damping_1_0",
                cache.focusDampingMode == MotionSpring.MODE_STEADY && cache.focusDampingRatio == 1.0f);

        draft.values.put("focus_damping_mode", MotionSpring.MODE_LIVELY);
        cache.invalidate();
        cache.reload(draft, base);
        check("appearance_cache_reads_draft_damping_0_78_without_mutating_formal",
                cache.focusDampingMode == MotionSpring.MODE_LIVELY
                        && Math.abs(cache.focusDampingRatio - 0.78f) < 0.0001f
                        && base.getInt("focus_damping_mode", 0) == 0);

        System.out.println("OK " + passed + " focus parallax checks");
    }

    private static final class MockPrefs implements android.content.SharedPreferences {
        final Map<String, Object> map = new HashMap<>();
        @Override public Map<String, ?> getAll() { return map; }
        @Override public String getString(String k, String d) { return map.containsKey(k) ? (String) map.get(k) : d; }
        @Override public Set<String> getStringSet(String k, Set<String> d) { return d; }
        @Override public int getInt(String k, int d) { return map.containsKey(k) ? (Integer) map.get(k) : d; }
        @Override public long getLong(String k, long d) { return d; }
        @Override public float getFloat(String k, float d) { return d; }
        @Override public boolean getBoolean(String k, boolean d) { return map.containsKey(k) ? (Boolean) map.get(k) : d; }
        @Override public boolean contains(String k) { return map.containsKey(k); }
        @Override public Editor edit() { throw new UnsupportedOperationException(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
    }
}
