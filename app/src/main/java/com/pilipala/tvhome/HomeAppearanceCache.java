// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Per-frame appearance cache for HomeView and WallpaperLayerView.
 *
 * <p>Reads SharedPreferences once on load or preference invalidation so drawScene() never performs
 * synchronized SharedPreferences lookups on every animation frame.
 */
final class HomeAppearanceCache {
    private static final String[] INT_KEYS = {
            "card_radius", "focus_scale", "label_opacity", "label_mode", "card_surface",
            "motion_duration", "focus_damping_mode", "performance_tier_override", "card_width", "card_height", "card_depth", "card_row_position",
            "wallpaper_dim", "ambient_dim", "ambient_transition", "ambient_source",
            "clock_size", "ambient_clock_size", "ambient_clock_brightness",
            "clock_style", "clock_tilt", "clock_color_mode", "clock_hue", "clock_lightness",
            "clock_shadow", "weather_precip_mode", "weather_size", "now_playing_style", "festive_dress_mode"
    };
    private static final String[] BOOL_KEYS = {
            "auto_compose_tiles", "left_edge_menu_enabled", "launch_transition_enabled", "key_sound_enabled", "ambient_pure_wallpaper", "ambient_weather", "weather_enabled",
            "weather_show_icon", "weather_show_current", "weather_show_range",
            "weather_show_city", "weather_icon_colorful"
    };

    float cardRadius = DesignTokens.RADIUS_L;
    float focusScale = 0.16f;
    float labelOpacity = 0f;
    float surfaceStrength = 0.55f;
    float motionSpeed = 1f;
    int focusDampingMode = 0;
    float focusDampingRatio = 1.0f;
    float cardWidthPx = 320f;
    float cardHeightPx = 180f;
    int cardDepth = 0;
    int cardRowPosition = 75;
    int wallpaperDim = 10;
    int ambientDim = 72;
    boolean ambientPureWallpaper = false;
    boolean leftEdgeMenuEnabled = true;
    boolean launchTransitionEnabled = true;
    boolean keySoundEnabled = false;
    int nowPlayingStyle = 0;
    int festiveDressMode = 0;
    int ambientTransitionSeconds = 3;
    int ambientSource = 0;
    int performanceAutoTier = 0;
    int performanceTierOverride = 0;
    int effectivePerformanceTier = 0;
    int shadowLayers = 2;
    boolean sheenEnabled = true;
    boolean depthLayerEnabled = true;
    boolean parallaxEnabled = true;
    boolean tierAllowsLaunchTransition = true;
    boolean snapFocusScale = false;

    private final SnapshotPreferences snapshot = new SnapshotPreferences();
    private SharedPreferences lastSource;
    private boolean dirty = true;
    private int loadCount;
    private long cachedFestiveLocalDay = Long.MIN_VALUE;
    private int cachedFestiveEvalMode = -1;
    private boolean cachedFestiveActive;

    void invalidate() {
        dirty = true;
    }

    void setPerformanceAutoTier(int tier) {
        int clamped = Math.max(0, Math.min(2, tier));
        if (performanceAutoTier != clamped) {
            performanceAutoTier = clamped;
            dirty = true;
        }
    }

    boolean effectiveLaunchTransitionEnabled() {
        return launchTransitionEnabled && tierAllowsLaunchTransition;
    }

    boolean isDirty() {
        return dirty;
    }

    int loadCount() {
        return loadCount;
    }

    void reload(SharedPreferences appearance, SharedPreferences base) {
        if (appearance == null) return;
        SharedPreferences fallbackBase = base != null ? base : appearance;
        cardRadius = appearance.getInt("card_radius", DesignTokens.RADIUS_L);
        focusScale = appearance.getInt("focus_scale", 16) / 100f;
        int defaultLabel = fallbackBase.getInt("label_mode", 0) == 1 ? 55 : 0;
        labelOpacity = appearance.getInt("label_opacity", defaultLabel) / 100f;
        surfaceStrength = Math.max(0, Math.min(100, appearance.getInt("card_surface", 55))) / 100f;
        motionSpeed = 260f / Math.max(120, Math.min(500, appearance.getInt("motion_duration", 260)));
        focusDampingMode = Math.max(0, Math.min(1, appearance.getInt("focus_damping_mode", 0)));
        focusDampingRatio = focusDampingMode == 1 ? 0.78f : 1.0f;
        cardWidthPx = 3.2f * Math.max(60, Math.min(160, appearance.getInt("card_width", 100)));
        cardHeightPx = 1.8f * Math.max(70, Math.min(130, appearance.getInt("card_height", 100)));
        cardDepth = Math.max(0, Math.min(100, appearance.getInt("card_depth", 0)));
        cardRowPosition = Math.max(0, Math.min(100, appearance.getInt("card_row_position", 75)));
        wallpaperDim = Math.max(0, Math.min(100, appearance.getInt("wallpaper_dim", 10)));
        ambientDim = Math.max(0, Math.min(100, appearance.getInt("ambient_dim", 72)));
        ambientPureWallpaper = readBool(appearance, "ambient_pure_wallpaper", false);
        leftEdgeMenuEnabled = readBool(appearance, "left_edge_menu_enabled", true);
        launchTransitionEnabled = readBool(appearance, "launch_transition_enabled", true);
        keySoundEnabled = readBool(appearance, "key_sound_enabled", false);
        nowPlayingStyle = Math.max(0, Math.min(1, appearance.getInt("now_playing_style", 0)));
        festiveDressMode = Math.max(0, Math.min(2, appearance.getInt("festive_dress_mode", 0)));
        cachedFestiveEvalMode = -1;
        ambientTransitionSeconds = Math.max(1, Math.min(30, appearance.getInt("ambient_transition", 3)));
        ambientSource = appearance.getInt("ambient_source", 0) == 1 ? 1 : 0;
        performanceTierOverride = Math.max(0, Math.min(3, appearance.getInt("performance_tier_override", 0)));
        effectivePerformanceTier = performanceTierOverride >= 1
                ? performanceTierOverride - 1
                : Math.max(0, Math.min(2, performanceAutoTier));
        shadowLayers = effectivePerformanceTier == 0 ? 2 : (effectivePerformanceTier == 1 ? 1 : 0);
        sheenEnabled = effectivePerformanceTier == 0;
        depthLayerEnabled = effectivePerformanceTier != 2;
        parallaxEnabled = effectivePerformanceTier != 2;
        tierAllowsLaunchTransition = effectivePerformanceTier != 2;
        snapFocusScale = effectivePerformanceTier == 2;

        snapshot.capture(appearance);
        lastSource = appearance;
        dirty = false;
        loadCount++;
    }

    void ensureFresh(SharedPreferences appearance, SharedPreferences base) {
        if (dirty || appearance != lastSource) {
            reload(appearance, base);
        }
    }

    /** Lock-free read-only SharedPreferences snapshot for ClockScene during onDraw. */
    SharedPreferences snapshot() {
        return snapshot;
    }

    /** Zero-allocation per-frame check for seasonal Christmas desktop dress-up. */
    boolean isFestiveDressActive(long nowMillis) {
        if (festiveDressMode == 2) return false;
        if (festiveDressMode == 1) return true;
        java.util.TimeZone tz = java.util.TimeZone.getDefault();
        long localDay = (nowMillis + tz.getOffset(nowMillis)) / 86400000L;
        if (localDay == cachedFestiveLocalDay && cachedFestiveEvalMode == festiveDressMode) {
            return cachedFestiveActive;
        }
        java.util.Calendar cal = java.util.Calendar.getInstance(tz);
        cal.setTimeInMillis(nowMillis);
        int month1 = cal.get(java.util.Calendar.MONTH) + 1;
        int day = cal.get(java.util.Calendar.DAY_OF_MONTH);
        cachedFestiveActive = (month1 == 12 && day >= 24 && day <= 27);
        cachedFestiveLocalDay = localDay;
        cachedFestiveEvalMode = festiveDressMode;
        return cachedFestiveActive;
    }

    int dimAlpha(float ambient) {
        float clampedAmbient = Math.max(0f, Math.min(1f, ambient));
        float normal = wallpaperDim / 100f;
        if (ambientPureWallpaper) {
            return Math.round(255f * normal * (1f - clampedAmbient));
        }
        float idle = Math.max(normal, ambientDim / 100f);
        return Math.round(255f * (normal + (idle - normal) * clampedAmbient));
    }

    float shelfCenterY() {
        float half = cardHeightPx / 2f;
        float position = cardRowPosition / 100f;
        float topY = 395f + half;
        float bottomY = 960f - half;
        return topY + (bottomY - topY) * position;
    }

    private static boolean readBool(SharedPreferences prefs, String key, boolean fallback) {
        try {
            return prefs.getBoolean(key, fallback);
        } catch (ClassCastException ignored) {
            return prefs.getInt(key, fallback ? 1 : 0) != 0;
        }
    }

    /** Plain unsynchronized snapshot backed by primitive-keyed HashMaps for main-thread draw calls. */
    static final class SnapshotPreferences implements SharedPreferences {
        private final HashMap<String, Integer> ints = new HashMap<>(32);
        private final HashMap<String, Boolean> bools = new HashMap<>(16);

        void capture(SharedPreferences source) {
            ints.clear();
            bools.clear();
            for (String key : INT_KEYS) {
                if (source.contains(key)) {
                    try {
                        ints.put(key, source.getInt(key, 0));
                    } catch (ClassCastException ignored) { }
                }
            }
            for (String key : BOOL_KEYS) {
                if (source.contains(key)) {
                    bools.put(key, readBool(source, key, false));
                }
            }
        }

        @Override public Map<String, ?> getAll() {
            HashMap<String, Object> all = new HashMap<>(ints);
            all.putAll(bools);
            return Collections.unmodifiableMap(all);
        }

        @Override public String getString(String key, String defValue) {
            return defValue;
        }

        @Override public Set<String> getStringSet(String key, Set<String> defValues) {
            return defValues;
        }

        @Override public int getInt(String key, int defValue) {
            Integer v = ints.get(key);
            return v != null ? v : defValue;
        }

        @Override public long getLong(String key, long defValue) {
            return defValue;
        }

        @Override public float getFloat(String key, float defValue) {
            return defValue;
        }

        @Override public boolean getBoolean(String key, boolean defValue) {
            Boolean v = bools.get(key);
            return v != null ? v : defValue;
        }

        @Override public boolean contains(String key) {
            return ints.containsKey(key) || bools.containsKey(key);
        }

        @Override public Editor edit() {
            throw new UnsupportedOperationException("HomeAppearanceCache snapshot is read-only");
        }

        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { }

        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener listener) { }
    }
}
