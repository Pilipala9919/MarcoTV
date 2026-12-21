// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import java.util.*;

/** Offline behavior checks for HomeAppearanceCache invalidation and WallpaperLayerView redraw gating. */
public final class RenderCacheChecks {
    static int passed;

    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    /** Counting in-memory SharedPreferences double to prove per-frame reads never hit SharedPreferences. */
    static final class CountingPrefs implements SharedPreferences {
        final Map<String, Object> map = new HashMap<>();
        int readOps;

        @Override public Map<String, ?> getAll() { readOps++; return new HashMap<>(map); }
        @Override public String getString(String k, String d) { readOps++; return map.containsKey(k) ? (String) map.get(k) : d; }
        @Override public Set<String> getStringSet(String k, Set<String> d) { readOps++; return d; }
        @Override public int getInt(String k, int d) { readOps++; return map.containsKey(k) ? (Integer) map.get(k) : d; }
        @Override public long getLong(String k, long d) { readOps++; return map.containsKey(k) ? (Long) map.get(k) : d; }
        @Override public float getFloat(String k, float d) { readOps++; return map.containsKey(k) ? (Float) map.get(k) : d; }
        @Override public boolean getBoolean(String k, boolean d) { readOps++; return map.containsKey(k) ? (Boolean) map.get(k) : d; }
        @Override public boolean contains(String k) { readOps++; return map.containsKey(k); }
        @Override public Editor edit() { throw new UnsupportedOperationException(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) { }
    }

    public static void main(String[] args) {
        CountingPrefs prefs = new CountingPrefs();
        prefs.map.put("wallpaper_dim", 25);
        prefs.map.put("ambient_dim", 80);
        prefs.map.put("card_width", 120);
        prefs.map.put("card_height", 110);
        prefs.map.put("card_depth", 40);
        prefs.map.put("card_radius", 24);
        prefs.map.put("focus_scale", 20);
        prefs.map.put("card_row_position", 60);
        prefs.map.put("ambient_pure_wallpaper", false);

        HomeAppearanceCache cache = new HomeAppearanceCache();
        check("cache_starts_dirty", cache.isDirty() && cache.loadCount() == 0);

        cache.ensureFresh(prefs, prefs);
        check("cache_loads_all_fields_once",
                !cache.isDirty()
                && cache.loadCount() == 1
                && cache.wallpaperDim == 25
                && cache.ambientDim == 80
                && Math.abs(cache.cardWidthPx - 384f) < 0.01f
                && Math.abs(cache.cardHeightPx - 198f) < 0.01f
                && cache.cardDepth == 40
                && Math.abs(cache.cardRadius - 24f) < 0.01f
                && Math.abs(cache.focusScale - 0.20f) < 0.001f
                && cache.cardRowPosition == 60);

        // Simulate 100 frames reading cached values + snapshot without touching CountingPrefs
        int readsAfterLoad = prefs.readOps;
        for (int frame = 0; frame < 100; frame++) {
            cache.ensureFresh(prefs, prefs);
            int dim = cache.dimAlpha(0f);
            int snapDim = cache.snapshot().getInt("wallpaper_dim", 10);
            if (dim != Math.round(255f * 0.25f) || snapDim != 25) {
                throw new AssertionError("unexpected cached dim");
            }
        }
        check("zero_shared_preferences_reads_during_frame_loop",
                prefs.readOps == readsAfterLoad && cache.loadCount() == 1);

        // Mutate preference and invalidate -> cache reloads fresh values
        prefs.map.put("wallpaper_dim", 50);
        prefs.map.put("ambient_pure_wallpaper", true);
        cache.invalidate();
        check("invalidation_marks_cache_dirty", cache.isDirty());
        cache.ensureFresh(prefs, prefs);
        check("invalidation_reloads_updated_preferences",
                !cache.isDirty()
                && cache.loadCount() == 2
                && cache.wallpaperDim == 50
                && cache.ambientPureWallpaper
                && cache.leftEdgeMenuEnabled
                && cache.snapshot().getInt("wallpaper_dim", 10) == 50
                && cache.snapshot().getBoolean("ambient_pure_wallpaper", false)
                && cache.dimAlpha(0f) == Math.round(255f * 0.50f)
                && cache.dimAlpha(1f) == 0);

        // Switching to PreviewPreferences overlay invalidates automatically via source change
        PreviewPreferences preview = new PreviewPreferences(prefs);
        preview.values.put("wallpaper_dim", 15);
        preview.booleans.put("ambient_pure_wallpaper", false);
        cache.ensureFresh(preview, prefs);
        check("source_switch_to_preview_reloads_cache",
                cache.loadCount() == 3
                && cache.wallpaperDim == 15
                && !cache.ambientPureWallpaper
                && cache.snapshot().getInt("wallpaper_dim", 10) == 15);

        // Explicit reload on same PreviewPreferences picks up in-place slider mutations
        preview.values.put("wallpaper_dim", 42);
        cache.reload(preview, prefs);
        check("explicit_reload_reflects_preview_slider_mutation",
                cache.loadCount() == 4
                && cache.wallpaperDim == 42
                && cache.snapshot().getInt("wallpaper_dim", 10) == 42);

        // Switching back to formal prefs restores formal values
        cache.ensureFresh(prefs, prefs);
        check("source_switch_back_restores_formal_prefs",
                cache.loadCount() == 5
                && cache.wallpaperDim == 50
                && cache.ambientPureWallpaper);

        // Verify pure-wallpaper vs normal screensaver dim math matches ClockScene.dim()
        check("normal_ambient_dim_interpolates_correctly",
                cache.dimAlpha(0f) == Math.round(255f * 0.50f) && cache.dimAlpha(1f) == 0);
        prefs.map.put("ambient_pure_wallpaper", false);
        cache.reload(prefs, prefs);
        check("non_pure_ambient_dim_reaches_ambient_dim",
                cache.dimAlpha(0f) == Math.round(255f * 0.50f)
                && cache.dimAlpha(1f) == Math.round(255f * 0.80f));
        prefs.map.put("left_edge_menu_enabled", false);
        cache.invalidate();
        cache.ensureFresh(prefs, prefs);
        check("left_edge_menu_toggle_cached_in_appearance_cache",
                !cache.leftEdgeMenuEnabled
                && !cache.snapshot().getBoolean("left_edge_menu_enabled", true));
        prefs.map.put("left_edge_menu_enabled", true);
        cache.reload(prefs, prefs);

        // WallpaperLayerView.LayerState redraw gating checks
        WallpaperLayerView.LayerState layer = new WallpaperLayerView.LayerState();
        check("wallpaper_layer_first_update_invalidates",
                layer.update(101, false, 1f, 26));
        check("wallpaper_layer_identical_frame_skips_redraw",
                !layer.update(101, false, 1f, 26));
        check("wallpaper_layer_dim_change_triggers_redraw",
                layer.update(101, false, 1f, 64));
        check("wallpaper_layer_wallpaper_change_triggers_redraw",
                layer.update(202, false, 1f, 64));
        check("wallpaper_layer_live_video_reveal_triggers_redraw",
                layer.update(202, true, 0.5f, 64)
                && !layer.update(202, true, 0.5f, 64)
                && layer.update(202, true, 0f, 64));

        // Single-pass inline dim filter avoids blending a second 1080p black quad over static wallpapers
        check("wallpaper_layer_inline_dim_gating_and_multiplier",
                WallpaperLayerView.canApplyInlineDim(false, 255, 0f, true, 26)
                && WallpaperLayerView.canApplyInlineDim(true, 255, 0f, true, 26)
                && !WallpaperLayerView.canApplyInlineDim(true, 128, 0f, true, 26)
                && !WallpaperLayerView.canApplyInlineDim(false, 255, 0.5f, true, 26)
                && !WallpaperLayerView.canApplyInlineDim(false, 255, 0f, false, 26)
                && !WallpaperLayerView.canApplyInlineDim(false, 255, 0f, true, 0)
                && WallpaperLayerView.dimFilterMultiplier(0) == 255
                && WallpaperLayerView.dimFilterMultiplier(26) == 229
                && WallpaperLayerView.dimFilterMultiplier(255) == 0);

        System.out.println("OK " + passed + " render cache & wallpaper layer checks");
    }
}
