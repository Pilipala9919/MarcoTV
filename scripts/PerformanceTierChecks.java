// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Host-side offline checks for M3 PerformanceTier detection table, override priority, features, and backup rules. */
public final class PerformanceTierChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    private static final class MemoryPrefs implements SharedPreferences {
        final HashMap<String, Object> data = new HashMap<>();

        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String k, String d) { Object v = data.get(k); return v instanceof String ? (String) v : d; }
        @Override @SuppressWarnings("unchecked") public Set<String> getStringSet(String k, Set<String> d) { Object v = data.get(k); return v instanceof Set ? (Set<String>) v : d; }
        @Override public int getInt(String k, int d) { Object v = data.get(k); return v instanceof Integer ? (Integer) v : d; }
        @Override public long getLong(String k, long d) { Object v = data.get(k); return v instanceof Long ? (Long) v : d; }
        @Override public float getFloat(String k, float d) { Object v = data.get(k); return v instanceof Float ? (Float) v : d; }
        @Override public boolean getBoolean(String k, boolean d) { Object v = data.get(k); return v instanceof Boolean ? (Boolean) v : d; }
        @Override public boolean contains(String k) { return data.containsKey(k); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public Editor edit() {
            return new Editor() {
                final HashMap<String, Object> pending = new HashMap<>();
                final java.util.HashSet<String> removals = new java.util.HashSet<>();
                boolean cleared;

                @Override public Editor putString(String k, String v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putStringSet(String k, Set<String> v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putInt(String k, int v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putLong(String k, long v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putFloat(String k, float v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putBoolean(String k, boolean v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor remove(String k) { removals.add(k); pending.remove(k); return this; }
                @Override public Editor clear() { cleared = true; pending.clear(); removals.clear(); return this; }
                @Override public boolean commit() { apply(); return true; }
                @Override public void apply() {
                    if (cleared) data.clear();
                    for (String k : removals) data.remove(k);
                    data.putAll(pending);
                }
            };
        }
    }

    public static void main(String[] args) {
        // 1. Auto-detection table: low RAM, Mali-4xx / Mali-T7xx, memoryClass, resolution
        check("low_ram_device_forces_smooth_tier",
                PerformanceTier.detectTier(true, 512, 1920, 1080, "Mali-G57") == PerformanceTier.TIER_SMOOTH
                        && "low_ram".equals(PerformanceTier.detectReason(true, 512, 1920, 1080, "Mali-G57")));

        check("mali_4xx_and_t7xx_classified_as_smooth",
                PerformanceTier.isLowEndRenderer("Mali-400 MP")
                        && PerformanceTier.isLowEndRenderer("Mali-450 MP")
                        && PerformanceTier.isLowEndRenderer("ARM Mali 450")
                        && PerformanceTier.isLowEndRenderer("Mali-T720")
                        && PerformanceTier.isLowEndRenderer("Mali-T760 MP8")
                        && PerformanceTier.detectTier(false, 256, 1920, 1080, "Mali-450 MP") == PerformanceTier.TIER_SMOOTH
                        && PerformanceTier.detectTier(false, 256, 1920, 1080, "Mali-T720") == PerformanceTier.TIER_SMOOTH);

        check("modern_and_mid_gpus_not_false_matched_as_low_end",
                !PerformanceTier.isLowEndRenderer("Mali-G52 MC1")
                        && !PerformanceTier.isLowEndRenderer("Mali-G57")
                        && !PerformanceTier.isLowEndRenderer("Mali-T820")
                        && !PerformanceTier.isLowEndRenderer("Mali-4000")
                        && !PerformanceTier.isLowEndRenderer("Adreno (TM) 650")
                        && !PerformanceTier.isLowEndRenderer("")
                        && !PerformanceTier.isLowEndRenderer(null));

        check("low_memory_class_128mb_classified_as_smooth",
                PerformanceTier.detectTier(false, 128, 1920, 1080, "Mali-G52") == PerformanceTier.TIER_SMOOTH
                        && PerformanceTier.detectTier(false, 96, 1280, 720, "") == PerformanceTier.TIER_SMOOTH);

        check("4k_with_192mb_classified_as_smooth",
                PerformanceTier.detectTier(false, 192, 3840, 2160, "Mali-G52") == PerformanceTier.TIER_SMOOTH);

        check("mid_memory_or_mid_gpu_or_4k_256mb_classified_as_balanced",
                PerformanceTier.detectTier(false, 192, 1920, 1080, "Mali-G52") == PerformanceTier.TIER_BALANCED
                        && PerformanceTier.detectTier(false, 256, 1920, 1080, "Mali-T820") == PerformanceTier.TIER_BALANCED
                        && PerformanceTier.detectTier(false, 256, 1920, 1080, "Mali-G31") == PerformanceTier.TIER_BALANCED
                        && PerformanceTier.detectTier(false, 256, 3840, 2160, "Mali-G52") == PerformanceTier.TIER_BALANCED
                        && PerformanceTier.detectTier(false, 0, 1920, 1080, "") == PerformanceTier.TIER_BALANCED);

        check("capable_hardware_classified_as_quality",
                PerformanceTier.detectTier(false, 256, 1920, 1080, "Mali-G52") == PerformanceTier.TIER_QUALITY
                        && PerformanceTier.detectTier(false, 512, 3840, 2160, "Mali-G57") == PerformanceTier.TIER_QUALITY
                        && PerformanceTier.detectTier(false, 256, 1920, 1080, "") == PerformanceTier.TIER_QUALITY);

        // 2. First-launch one-shot persistence & upgrade vs fresh install policy
        MemoryPrefs existingHome = new MemoryPrefs();
        existingHome.edit().putInt("card_radius", 32).apply();
        MemoryPrefs emptyHome = new MemoryPrefs();
        check("fresh_vs_upgrade_install_detection",
                PerformanceTier.isFreshInstall(emptyHome)
                        && !PerformanceTier.isFreshInstall(existingHome));

        MemoryPrefs upgradeAutoPrefs = new MemoryPrefs();
        check("upgrade_install_defaults_to_quality_without_hardware_probe",
                !PerformanceTier.shouldProbeHardwareAutoTier(upgradeAutoPrefs, false)
                        && PerformanceTier.saveUpgradeInstallDefault(upgradeAutoPrefs) == PerformanceTier.TIER_QUALITY
                        && !PerformanceTier.shouldRunFirstLaunchDetection(upgradeAutoPrefs)
                        && PerformanceTier.readAutoTier(upgradeAutoPrefs) == PerformanceTier.TIER_QUALITY
                        && PerformanceTier.REASON_UPGRADE_DEFAULT.equals(upgradeAutoPrefs.getString(PerformanceTier.KEY_AUTO_REASON, ""))
                        && PerformanceTier.saveFirstLaunchDetection(upgradeAutoPrefs, true, 64, 3840, 2160, "Mali-450 MP") == PerformanceTier.TIER_QUALITY);

        MemoryPrefs autoPrefs = new MemoryPrefs();
        check("fresh_install_runs_hardware_detection_once_and_persists",
                PerformanceTier.shouldProbeHardwareAutoTier(autoPrefs, true)
                        && PerformanceTier.shouldRunFirstLaunchDetection(autoPrefs)
                        && PerformanceTier.saveFirstLaunchDetection(autoPrefs, false, 192, 1920, 1080, "Mali-G52") == PerformanceTier.TIER_BALANCED
                        && !PerformanceTier.shouldRunFirstLaunchDetection(autoPrefs)
                        && !PerformanceTier.shouldProbeHardwareAutoTier(autoPrefs, true)
                        && PerformanceTier.saveUpgradeInstallDefault(autoPrefs) == PerformanceTier.TIER_BALANCED
                        && PerformanceTier.saveFirstLaunchDetection(autoPrefs, true, 64, 3840, 2160, "Mali-450 MP") == PerformanceTier.TIER_BALANCED
                        && PerformanceTier.readAutoTier(autoPrefs) == PerformanceTier.TIER_BALANCED);

        // 2b. Cold-start watchdog recreate() on fresh install MUST NOT misclassify as upgrade install
        MemoryPrefs recreateHome = new MemoryPrefs();
        MemoryPrefs recreateAuto = new MemoryPrefs();
        // First onCreate: "home" is empty -> marker persists KEY_INSTALL_FRESH=true before migrations write "home"
        boolean firstOnCreateFresh = PerformanceTier.resolveAndPersistFreshInstall(recreateAuto, recreateHome);
        recreateHome.edit()
                .putBoolean("identity_v06", true)
                .putBoolean("clock_style_v06", true)
                .putInt("card_radius", 32)
                .apply();
        // Watchdog fires recreate() before first frame drawn (KEY_AUTO_DETECTED is still false, "home" is now non-empty!)
        boolean afterRecreateFresh = PerformanceTier.resolveAndPersistFreshInstall(recreateAuto, recreateHome);
        boolean stillProbesAfterRecreate = PerformanceTier.shouldProbeHardwareAutoTier(recreateAuto, afterRecreateFresh);
        int downgradedAfterRecreate = PerformanceTier.saveFirstLaunchDetection(
                recreateAuto, false, 128, 1920, 1080, "Mali-450 MP");
        check("watchdog_recreate_on_fresh_install_preserves_fresh_flag_and_completes_gl_downgrade",
                firstOnCreateFresh
                        && afterRecreateFresh
                        && !PerformanceTier.isFreshInstall(recreateHome)
                        && stillProbesAfterRecreate
                        && downgradedAfterRecreate == PerformanceTier.TIER_SMOOTH
                        && PerformanceTier.readAutoTier(recreateAuto) == PerformanceTier.TIER_SMOOTH
                        && !PerformanceTier.shouldProbeHardwareAutoTier(recreateAuto, afterRecreateFresh));

        // Upgrade install persists KEY_INSTALL_FRESH=false and keeps Quality-first across recreate()
        MemoryPrefs upgradeHome2 = new MemoryPrefs();
        upgradeHome2.edit().putInt("card_radius", 32).apply();
        MemoryPrefs upgradeAuto2 = new MemoryPrefs();
        boolean upgradeFirst = PerformanceTier.resolveAndPersistFreshInstall(upgradeAuto2, upgradeHome2);
        boolean upgradeAfterRecreate = PerformanceTier.resolveAndPersistFreshInstall(upgradeAuto2, new MemoryPrefs());
        check("upgrade_install_persists_false_fresh_flag_and_excludes_from_backup",
                !upgradeFirst
                        && !upgradeAfterRecreate
                        && !PerformanceTier.shouldProbeHardwareAutoTier(upgradeAuto2, upgradeAfterRecreate)
                        && !SettingsCatalog.allowed("home", PerformanceTier.KEY_INSTALL_FRESH)
                        && !SettingsCatalog.allowed(PerformanceTier.AUTO_PREFS_NAME, PerformanceTier.KEY_INSTALL_FRESH));

        // 3. Manual override takes precedence over auto-detection
        MemoryPrefs homePrefs = new MemoryPrefs();
        check("auto_tier_used_when_no_manual_override",
                !PerformanceTier.hasManualOverride(homePrefs)
                        && PerformanceTier.resolveFromPreferences(homePrefs, autoPrefs) == PerformanceTier.TIER_BALANCED
                        && PerformanceTier.settingsSummary(homePrefs, autoPrefs).equals("自动 · 均衡"));

        PerformanceTier.setManualOverride(homePrefs, PerformanceTier.OVERRIDE_QUALITY);
        check("manual_quality_overrides_auto_balanced",
                PerformanceTier.hasManualOverride(homePrefs)
                        && PerformanceTier.resolveFromPreferences(homePrefs, autoPrefs) == PerformanceTier.TIER_QUALITY
                        && PerformanceTier.settingsSummary(homePrefs, autoPrefs).equals("手动 · 效果优先"));

        PerformanceTier.setManualOverride(homePrefs, PerformanceTier.OVERRIDE_SMOOTH);
        check("manual_smooth_overrides_auto_quality",
                PerformanceTier.resolveTier(PerformanceTier.TIER_QUALITY, PerformanceTier.OVERRIDE_SMOOTH) == PerformanceTier.TIER_SMOOTH
                        && PerformanceTier.resolveFromPreferences(homePrefs, autoPrefs) == PerformanceTier.TIER_SMOOTH
                        && PerformanceTier.settingsSummary(homePrefs, autoPrefs).equals("手动 · 流畅优先"));

        PerformanceTier.setManualOverride(homePrefs, PerformanceTier.OVERRIDE_AUTO);
        check("resetting_override_to_auto_removes_home_key_and_restores_auto",
                !homePrefs.contains(PerformanceTier.PREF_OVERRIDE)
                        && !PerformanceTier.hasManualOverride(homePrefs)
                        && PerformanceTier.resolveFromPreferences(homePrefs, autoPrefs) == PerformanceTier.TIER_BALANCED);

        // 4. Exact feature flags for all 3 tiers
        PerformanceTier.Features q = PerformanceTier.featuresFor(PerformanceTier.TIER_QUALITY);
        PerformanceTier.Features b = PerformanceTier.featuresFor(PerformanceTier.TIER_BALANCED);
        PerformanceTier.Features s = PerformanceTier.featuresFor(PerformanceTier.TIER_SMOOTH);
        check("quality_tier_enables_all_effects",
                q.shadowLayers == 2 && q.shadowBitmapsEnabled() && q.sheenEnabled && q.depthLayerEnabled
                        && q.parallaxEnabled && q.launchTransitionAllowed && !q.snapFocusScale);
        check("balanced_tier_disables_sheen_and_keeps_single_shadow_layer",
                b.shadowLayers == 1 && b.shadowBitmapsEnabled() && !b.sheenEnabled && b.depthLayerEnabled
                        && b.parallaxEnabled && b.launchTransitionAllowed && !b.snapFocusScale);
        check("smooth_tier_disables_shadows_depth_parallax_launch_and_snaps_focus",
                s.shadowLayers == 0 && !s.shadowBitmapsEnabled() && !s.sheenEnabled && !s.depthLayerEnabled
                        && !s.parallaxEnabled && !s.launchTransitionAllowed && s.snapFocusScale);

        // 5. Backup allowlist: ONLY manual override backed up, NEVER auto-detection result
        check("backup_allowlist_includes_manual_override_only",
                SettingsCatalog.allowed("home", PerformanceTier.PREF_OVERRIDE)
                        && "i".equals(SettingsCatalog.expectedType("home", PerformanceTier.PREF_OVERRIDE))
                        && Arrays.equals(SettingsCatalog.range(PerformanceTier.PREF_OVERRIDE), new int[]{0, 3})
                        && SettingsCatalog.defaultValue(PerformanceTier.PREF_OVERRIDE, -1) == PerformanceTier.OVERRIDE_AUTO
                        && !SettingsCatalog.allowed("home", "performance_tier_auto")
                        && !SettingsCatalog.allowed("home", PerformanceTier.KEY_AUTO_TIER)
                        && !SettingsCatalog.allowed(PerformanceTier.AUTO_PREFS_NAME, PerformanceTier.KEY_AUTO_TIER));

        // 6. HomeAppearanceCache & PreviewPreferences integration
        HomeAppearanceCache cache = new HomeAppearanceCache();
        cache.setPerformanceAutoTier(PerformanceTier.TIER_QUALITY);
        homePrefs.edit().putBoolean("launch_transition_enabled", true).apply();
        cache.reload(homePrefs, homePrefs);
        check("cache_follows_quality_when_auto",
                cache.effectivePerformanceTier == PerformanceTier.TIER_QUALITY
                        && cache.shadowLayers == 2 && cache.sheenEnabled && cache.depthLayerEnabled
                        && cache.parallaxEnabled && cache.effectiveLaunchTransitionEnabled() && !cache.snapFocusScale);

        PreviewPreferences preview = new PreviewPreferences(homePrefs);
        preview.values.put(PerformanceTier.PREF_OVERRIDE, PerformanceTier.OVERRIDE_SMOOTH);
        cache.reload(preview, homePrefs);
        check("cache_respects_smooth_override_via_preview_without_mutating_saved_prefs",
                cache.effectivePerformanceTier == PerformanceTier.TIER_SMOOTH
                        && cache.shadowLayers == 0 && !cache.sheenEnabled && !cache.depthLayerEnabled
                        && !cache.parallaxEnabled && !cache.effectiveLaunchTransitionEnabled() && cache.snapFocusScale
                        && !homePrefs.contains(PerformanceTier.PREF_OVERRIDE));

        cache.setPerformanceAutoTier(PerformanceTier.TIER_BALANCED);
        cache.reload(homePrefs, homePrefs);
        check("cache_follows_balanced_auto_tier",
                cache.effectivePerformanceTier == PerformanceTier.TIER_BALANCED
                        && cache.shadowLayers == 1 && !cache.sheenEnabled && cache.depthLayerEnabled
                        && cache.parallaxEnabled && cache.effectiveLaunchTransitionEnabled() && !cache.snapFocusScale);

        // 7. SettingsTaxonomy registration under GENERAL
        SettingsTaxonomy.Item item = SettingsTaxonomy.findItem("performance_tier");
        boolean inGeneral = false;
        for (SettingsTaxonomy.Section sec : SettingsTaxonomy.CATEGORIES[SettingsTaxonomy.GENERAL].sections) {
            for (SettingsTaxonomy.Item candidate : sec.items) {
                if ("performance_tier".equals(candidate.key)) inGeneral = true;
            }
        }
        check("settings_taxonomy_registers_performance_tier_under_general",
                item != null && inGeneral && "性能档位".equals(item.title));

        System.out.println("OK " + passed + " performance tier checks");
    }
}
