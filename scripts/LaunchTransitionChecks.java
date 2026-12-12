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
                        && !model.isDispatched()
                        && model.selectedScaleMultiplier(0, 2) == 1f
                        && model.selectedAlphaMultiplier(0, 2) == 1f
                        && model.otherContentAlphaMultiplier() == 1f);

        // 2. Start & reject duplicate or invalid starts while active
        check("invalid_row_or_index_rejected", !model.start(-1, 0) && !model.start(0, -1) && !model.isActive());
        check("start_activates_transition_by_row_and_index",
                model.start(0, 2) && model.isActive() && model.targetRow() == 0 && model.targetIndex() == 2);
        check("duplicate_start_rejected_while_active",
                !model.start(1, 0) && model.isTarget(0, 2) && !model.isTarget(1, 0));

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
            float scale = model.selectedScaleMultiplier(0, 2);
            float alpha = model.selectedAlphaMultiplier(0, 2);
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
                        && Math.abs(model.selectedScaleMultiplier(0, 2) - 1.15f) < 0.001f
                        && Math.abs(model.selectedAlphaMultiplier(0, 2)) < 0.001f);
        // Same app duplicated in another row (e.g. Favorites row 1, index 2 or 0) MUST NOT scale/fade as target!
        check("same_app_in_other_row_or_index_does_not_animate_as_target",
                monotonicFade
                        && Math.abs(model.otherContentAlphaMultiplier() - 0.70f) < 0.001f
                        && !model.isTarget(1, 2)
                        && !model.isTarget(1, 0)
                        && !model.isTarget(0, 1)
                        && model.selectedScaleMultiplier(1, 2) == 1f
                        && model.selectedAlphaMultiplier(1, 2) == 1f
                        && model.selectedScaleMultiplier(0, 1) == 1f);
        check("ready_callback_consumed_once", model.consumeReady() && !model.consumeReady() && model.isDispatched());

        // 4. Dispatched transition MUST NOT cancel on onPause; restores on onStop / onResume
        check("dispatched_transition_preserved_across_onPause",
                !model.onActivityPause()
                        && model.isActive()
                        && model.isDispatched()
                        && Math.abs(model.selectedScaleMultiplier(0, 2) - 1.15f) < 0.001f
                        && Math.abs(model.selectedAlphaMultiplier(0, 2)) < 0.001f);
        model.onActivityStop();
        check("onStop_restores_dispatched_transition",
                !model.isActive()
                        && !model.isDispatched()
                        && model.selectedScaleMultiplier(0, 2) == 1f
                        && model.selectedAlphaMultiplier(0, 2) == 1f
                        && model.otherContentAlphaMultiplier() == 1f);

        // Also verify onResume restores a dispatched transition (e.g. translucent/dialog activity where onStop didn't fire)
        model.start(0, 1);
        for (int i = 0; i < 12; i++) model.step(dt);
        model.consumeReady();
        model.onActivityPause();
        boolean stillActiveAfterPause = model.isActive() && model.isDispatched();
        model.onActivityResume();
        check("onResume_restores_dispatched_transition",
                stillActiveAfterPause && !model.isActive() && model.otherContentAlphaMultiplier() == 1f);

        // Unfinished (pre-dispatch) transition DOES cancel on onPause
        model.start(0, 0);
        model.step(dt);
        check("pre_dispatch_transition_cancels_on_onPause",
                !model.isDispatched()
                        && model.onActivityPause()
                        && !model.isActive()
                        && model.otherContentAlphaMultiplier() == 1f);

        // 5. Launch failure fallback immediately restores tile & content to 1.0 even after dispatch
        model.start(0, 2);
        for (int i = 0; i < 12; i++) model.step(dt);
        model.consumeReady(5000L);
        model.cancel();
        check("failure_cancel_restores_original_state_immediately",
                !model.isActive()
                        && !model.isDispatched()
                        && !model.shouldArmDispatchWatchdog()
                        && model.selectedScaleMultiplier(0, 2) == 1f
                        && model.selectedAlphaMultiplier(0, 2) == 1f
                        && model.otherContentAlphaMultiplier() == 1f);

        // 5b. 3s dispatch watchdog auto-restores if neither onPause nor onStop arrives after dispatch
        model.start(0, 2);
        for (int i = 0; i < 12; i++) model.step(dt);
        boolean dispatchedWithClock = model.consumeReady(10_000L);
        boolean armedBeforeTimeout = model.shouldArmDispatchWatchdog()
                && !model.isDispatchWatchdogExpired(12_999L)
                && !model.expireDispatchWatchdogIfDue(12_999L)
                && model.isActive();
        boolean recoveredAt3s = model.isDispatchWatchdogExpired(13_000L)
                && model.expireDispatchWatchdogIfDue(13_000L)
                && !model.isActive()
                && !model.isDispatched()
                && !model.shouldArmDispatchWatchdog()
                && model.selectedScaleMultiplier(0, 2) == 1f
                && model.selectedAlphaMultiplier(0, 2) == 1f
                && model.otherContentAlphaMultiplier() == 1f;
        check("dispatch_watchdog_auto_restores_after_3s_without_pause_or_stop",
                LaunchTransitionModel.DISPATCH_WATCHDOG_TIMEOUT_MS == 3000L
                        && dispatchedWithClock
                        && armedBeforeTimeout
                        && recoveredAt3s);

        // 5c. Once onPause is observed after dispatch, 3s watchdog disarms (normal app switch stays smooth until onStop/onResume)
        model.start(0, 1);
        for (int i = 0; i < 12; i++) model.step(dt);
        model.consumeReady(20_000L);
        model.onActivityPause();
        check("onPause_after_dispatch_disarms_3s_watchdog_until_stop_or_resume",
                model.isActive()
                        && model.isDispatched()
                        && model.isPauseObserved()
                        && !model.shouldArmDispatchWatchdog()
                        && !model.isDispatchWatchdogExpired(30_000L)
                        && !model.expireDispatchWatchdogIfDue(30_000L));
        model.onActivityStop();
        check("onStop_clears_pause_observed_and_restores_cleanly",
                !model.isActive() && !model.isPauseObserved() && model.otherContentAlphaMultiplier() == 1f);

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
