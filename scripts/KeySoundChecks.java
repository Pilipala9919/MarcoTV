// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java offline verification for F6 optional key sound policy, settings catalog/taxonomy,
 * and HomeAppearanceCache / PreviewPreferences draft isolation.
 */
final class KeySoundChecks {
    private static int passed;

    private static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAILED: " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        checkDefaultOff();
        checkDirectionMappings();
        checkSystemTouchSoundGating();
        checkNullGuards();
        checkSettingsCatalogAndBackup();
        checkHomeAppearanceCacheAndDraft();
        checkSettingsTaxonomy();
        System.out.println("ALL " + passed + " KeySoundChecks PASSED");
    }

    private static void checkDefaultOff() {
        check("key_sound_enabled".equals(KeySoundPolicy.PREF_KEY), "pref_key_constant");
        check(!KeySoundPolicy.DEFAULT_ENABLED, "default_disabled");
    }

    private static void checkDirectionMappings() {
        check(KeySoundPolicy.navigationSoundForKeyCode(KeyEvent.KEYCODE_DPAD_LEFT) == SoundEffectConstants.NAVIGATION_LEFT,
                "dpad_left_maps_navigation_left");
        check(KeySoundPolicy.navigationSoundForKeyCode(KeyEvent.KEYCODE_DPAD_RIGHT) == SoundEffectConstants.NAVIGATION_RIGHT,
                "dpad_right_maps_navigation_right");
        check(KeySoundPolicy.navigationSoundForKeyCode(KeyEvent.KEYCODE_DPAD_UP) == SoundEffectConstants.NAVIGATION_UP,
                "dpad_up_maps_navigation_up");
        check(KeySoundPolicy.navigationSoundForKeyCode(KeyEvent.KEYCODE_DPAD_DOWN) == SoundEffectConstants.NAVIGATION_DOWN,
                "dpad_down_maps_navigation_down");
        check(KeySoundPolicy.navigationSoundForKeyCode(KeyEvent.KEYCODE_DPAD_CENTER) == -1,
                "confirm_key_not_navigation_sound");
        check(KeySoundPolicy.navigationSoundForKeyCode(KeyEvent.KEYCODE_BACK) == -1,
                "back_key_not_navigation_sound");
    }

    private static void checkSystemTouchSoundGating() {
        check(!KeySoundPolicy.shouldPlay(false, false), "off_when_both_off");
        check(!KeySoundPolicy.shouldPlay(false, true), "off_when_user_toggle_off");
        check(!KeySoundPolicy.shouldPlay(true, false), "off_when_system_touch_sound_off");
        check(KeySoundPolicy.shouldPlay(true, true), "on_only_when_both_enabled");
    }

    private static void checkNullGuards() {
        check(!KeySoundPolicy.isSystemTouchSoundEnabled(null), "null_context_disables_sound");
        KeySoundPolicy.playNavigation(null, true, KeyEvent.KEYCODE_DPAD_RIGHT);
        KeySoundPolicy.playClick(null, true);
        check(true, "null_view_play_calls_are_safe_noops");
    }

    private static void checkSettingsCatalogAndBackup() {
        check(SettingsCatalog.allowed("home", "key_sound_enabled"), "settings_catalog_allows_key_sound");
        check("b".equals(SettingsCatalog.expectedType("home", "key_sound_enabled")), "settings_catalog_type_boolean");
        check(!SettingsCatalog.allowed("system_integration", "key_sound_enabled"), "settings_catalog_rejects_wrong_group");
    }

    private static void checkHomeAppearanceCacheAndDraft() {
        MapPrefs prefs = new MapPrefs();
        HomeAppearanceCache cache = new HomeAppearanceCache();
        cache.reload(prefs, prefs);
        check(!cache.keySoundEnabled, "cache_default_key_sound_off");

        PreviewPreferences draft = new PreviewPreferences(prefs);
        draft.booleans.put(KeySoundPolicy.PREF_KEY, true);
        cache.reload(draft, prefs);
        check(cache.keySoundEnabled, "cache_reads_draft_key_sound_on");
        check(!prefs.getBoolean(KeySoundPolicy.PREF_KEY, false), "draft_does_not_mutate_base_prefs");

        prefs.edit().putBoolean(KeySoundPolicy.PREF_KEY, true).apply();
        cache.reload(prefs, prefs);
        check(cache.keySoundEnabled, "cache_reads_persisted_key_sound_on");
    }

    private static void checkSettingsTaxonomy() {
        SettingsTaxonomy.Category net = SettingsTaxonomy.CATEGORIES[SettingsTaxonomy.NETWORK];
        boolean found = false;
        for (SettingsTaxonomy.Section s : net.sections) {
            if (!"声音".equals(s.title)) continue;
            for (SettingsTaxonomy.Item item : s.items) {
                if ("key_sound_enabled".equals(item.key)) {
                    found = item.kind == SettingsTaxonomy.Item.TOGGLE
                            && item.hint.contains("默认关闭")
                            && item.hint.contains("触摸音");
                }
            }
        }
        check(found, "taxonomy_registers_key_sound_toggle_under_sound_section");
    }

    private static final class MapPrefs implements SharedPreferences {
        final Map<String, Object> data = new HashMap<>();
        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String k, String d) { Object v = data.get(k); return v instanceof String ? (String) v : d; }
        @Override public Set<String> getStringSet(String k, Set<String> d) { return d; }
        @Override public int getInt(String k, int d) { Object v = data.get(k); return v instanceof Integer ? (Integer) v : d; }
        @Override public long getLong(String k, long d) { Object v = data.get(k); return v instanceof Long ? (Long) v : d; }
        @Override public float getFloat(String k, float d) { Object v = data.get(k); return v instanceof Float ? (Float) v : d; }
        @Override public boolean getBoolean(String k, boolean d) { Object v = data.get(k); return v instanceof Boolean ? (Boolean) v : d; }
        @Override public boolean contains(String k) { return data.containsKey(k); }
        @Override public Editor edit() { return new MapEditor(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}

        private final class MapEditor implements Editor {
            final Map<String, Object> staged = new HashMap<>();
            final Set<String> removed = new HashSet<>();
            boolean clear;
            @Override public Editor putString(String k, String v) { staged.put(k, v); return this; }
            @Override public Editor putStringSet(String k, Set<String> v) { staged.put(k, v); return this; }
            @Override public Editor putInt(String k, int v) { staged.put(k, v); return this; }
            @Override public Editor putLong(String k, long v) { staged.put(k, v); return this; }
            @Override public Editor putFloat(String k, float v) { staged.put(k, v); return this; }
            @Override public Editor putBoolean(String k, boolean v) { staged.put(k, v); return this; }
            @Override public Editor remove(String k) { removed.add(k); return this; }
            @Override public Editor clear() { clear = true; return this; }
            @Override public boolean commit() { apply(); return true; }
            @Override public void apply() {
                if (clear) data.clear();
                for (String k : removed) data.remove(k);
                data.putAll(staged);
            }
        }
    }
}
