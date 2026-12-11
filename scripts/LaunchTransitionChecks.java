// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.*;

/** Offline checks for M2 180ms app launch transition, failure restore, toggle, and persistence sync. */
public final class LaunchTransitionChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        LaunchTransitionModel model = new LaunchTransitionModel();

        // 1. Idle state has unit scale & alpha
        check("idle_state_is_neutral",
                !model.isActive()
                        && model.selectedScaleMultiplier("com.demo.app") == 1f
                        && model.selectedAlphaMultiplier("com.demo.app") == 1f
                        && model.otherContentAlphaMultiplier() == 1f);

        // 2. Start & reject duplicate starts while active
        check("start_activates_transition", model.start("com.demo.app") && model.isActive());
        check("duplicate_start_rejected_while_active", !model.start("com.other.app") && model.isTarget("com.demo.app"));

        // 3. Step at 60Hz through 180ms: scales smoothly to 1.15, fades out to 0, other content fades 30% (to 0.70)
        float dt = 1f / 60f;
        int frames = 0;
        boolean monotonicScale = true;
        boolean monotonicFade = true;
        float prevScale = 1f;
        float prevOther = 1f;
        while (frames < 30) {
            frames++;
            boolean moving = model.step(dt);
            float scale = model.selectedScaleMultiplier("com.demo.app");
            float alpha = model.selectedAlphaMultiplier("com.demo.app");
            float other = model.otherContentAlphaMultiplier();
            monotonicScale &= scale >= prevScale - 0.0001f && scale <= 1.1501f;
            monotonicFade &= other <= prevOther + 0.0001f && other >= 0.6999f && alpha >= -0.0001f && alpha <= 1.0001f;
            prevScale = scale;
            prevOther = other;
            if (!moving) break;
        }
        check("completes_within_180ms", frames > 0 && frames <= 11);
        check("selected_tile_reaches_1_15_and_fades_out",
                monotonicScale
                        && Math.abs(model.selectedScaleMultiplier("com.demo.app") - 1.15f) < 0.001f
                        && Math.abs(model.selectedAlphaMultiplier("com.demo.app")) < 0.001f);
        check("other_content_fades_30_percent",
                monotonicFade
                        && Math.abs(model.otherContentAlphaMultiplier() - 0.70f) < 0.001f
                        && model.selectedScaleMultiplier("com.other.app") == 1f);
        check("ready_callback_consumed_once", model.consumeReady() && !model.consumeReady());

        // 4. Failure fallback immediately restores tile & content to 1.0
        model.cancel();
        check("failure_cancel_restores_original_state_immediately",
                !model.isActive()
                        && model.selectedScaleMultiplier("com.demo.app") == 1f
                        && model.selectedAlphaMultiplier("com.demo.app") == 1f
                        && model.otherContentAlphaMultiplier() == 1f);

        // 5. Persistence allowlist + PreviewPreferences / HomeAppearanceCache + SettingsTaxonomy sync
        check("launch_transition_enabled_in_backup_allowlist",
                SettingsCatalog.allowed("home", LaunchTransitionModel.PREF_KEY)
                        && "b".equals(SettingsCatalog.expectedType("home", LaunchTransitionModel.PREF_KEY)));
        check("launch_transition_registered_in_settings_taxonomy",
                SettingsTaxonomy.findItem(LaunchTransitionModel.PREF_KEY) != null
                        && SettingsTaxonomy.findItem(LaunchTransitionModel.PREF_KEY).kind == SettingsTaxonomy.Item.TOGGLE);

        MockPrefs base = new MockPrefs();
        PreviewPreferences draft = new PreviewPreferences(base);
        HomeAppearanceCache cache = new HomeAppearanceCache();
        cache.reload(draft, base);
        check("appearance_cache_defaults_launch_transition_enabled", cache.launchTransitionEnabled);
        draft.booleans.put(LaunchTransitionModel.PREF_KEY, false);
        cache.invalidate();
        cache.reload(draft, base);
        check("appearance_cache_reads_draft_toggle_off", !cache.launchTransitionEnabled && base.getBoolean(LaunchTransitionModel.PREF_KEY, true));

        System.out.println("OK " + passed + " launch transition checks");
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
