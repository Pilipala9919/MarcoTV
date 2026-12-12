// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.HashMap;
import java.util.Map;

/** Pure Java offline checks for V1 home visual hierarchy, clock migration, and brand pill rules. */
public final class HomeHierarchyChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        int[] clockRange = SettingsCatalog.range("clock_size");
        int[] ambientRange = SettingsCatalog.range("ambient_clock_size");
        check("clock_default_lowered_to_68_and_keeps_max_160",
                HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE == 68
                        && SettingsCatalog.defaultValue("clock_size", -1) == 68
                        && clockRange[0] == 36 && clockRange[1] == 160
                        && SettingsCatalog.defaultValue("ambient_clock_size", -1) == 176
                        && ambientRange[0] == 100 && ambientRange[1] == 280);

        Map<String, Object> fresh = new HashMap<>();
        boolean freshChanged = HomeHierarchyPolicy.applyClockSizeMigration(fresh);
        check("fresh_install_migration_sets_68_and_marks_done",
                freshChanged
                        && Integer.valueOf(68).equals(fresh.get("clock_size"))
                        && Boolean.TRUE.equals(fresh.get(HomeHierarchyPolicy.CLOCK_SIZE_MIGRATION_KEY)));

        Map<String, Object> legacyDefault = new HashMap<>();
        legacyDefault.put("clock_style_v06", Boolean.TRUE);
        legacyDefault.put("clock_size", 96);
        boolean legacyChanged = HomeHierarchyPolicy.applyClockSizeMigration(legacyDefault);
        check("legacy_default_96_migrates_once_to_68",
                legacyChanged
                        && Integer.valueOf(68).equals(legacyDefault.get("clock_size"))
                        && Boolean.TRUE.equals(legacyDefault.get(HomeHierarchyPolicy.CLOCK_SIZE_MIGRATION_KEY)));

        int[] customSizes = {40, 68, 72, 120, 160};
        boolean customPreserved = true;
        for (int size : customSizes) {
            Map<String, Object> custom = new HashMap<>();
            custom.put("clock_style_v06", Boolean.TRUE);
            custom.put("clock_size", size);
            boolean changed = HomeHierarchyPolicy.applyClockSizeMigration(custom);
            customPreserved &= !changed
                    && Integer.valueOf(size).equals(custom.get("clock_size"))
                    && Boolean.TRUE.equals(custom.get(HomeHierarchyPolicy.CLOCK_SIZE_MIGRATION_KEY));
        }
        check("legacy_custom_clock_sizes_are_preserved", customPreserved);

        legacyDefault.put("clock_size", 96);
        boolean remigrated = HomeHierarchyPolicy.applyClockSizeMigration(legacyDefault);
        check("manual_96_after_migration_is_never_overwritten",
                !remigrated && Integer.valueOf(96).equals(legacyDefault.get("clock_size")));

        check("clock_size_backed_up_and_migration_marker_local_only",
                SettingsCatalog.allowed("home", "clock_size")
                        && !SettingsCatalog.allowed("home", HomeHierarchyPolicy.CLOCK_SIZE_MIGRATION_KEY));

        check("row_title_and_focus_label_typography_constants",
                HomeHierarchyPolicy.ROW_TITLE_SIZE == 30f
                        && DesignTokens.TEXT_ROW_TITLE == 30f
                        && Math.abs(HomeHierarchyPolicy.ROW_TITLE_OPACITY - 0.85f) < 0.0001f
                        && HomeHierarchyPolicy.FOCUS_TILE_LABEL_SIZE == 36f
                        && DesignTokens.TEXT_TILE_LABEL == 36f
                        && SettingsCatalog.defaultValue("label_opacity", -1) == 0);

        check("always_show_label_preset_toggles_55_and_0",
                HomeHierarchyPolicy.toggleAlwaysShowLabelPreset(0) == 55
                        && HomeHierarchyPolicy.toggleAlwaysShowLabelPreset(25) == 55
                        && HomeHierarchyPolicy.toggleAlwaysShowLabelPreset(55) == 0
                        && HomeHierarchyPolicy.isAlwaysShowLabelPresetActive(55)
                        && !HomeHierarchyPolicy.isAlwaysShowLabelPresetActive(0)
                        && !HomeHierarchyPolicy.isAlwaysShowLabelPresetActive(54));

        check("collapsed_brand_header_stays_transparent_until_expanded",
                !HomeHierarchyPolicy.shouldDrawHeaderContainer(0f)
                        && !HomeHierarchyPolicy.shouldDrawHeaderContainer(0.004f)
                        && HomeHierarchyPolicy.shouldDrawHeaderContainer(0.01f)
                        && HomeHierarchyPolicy.shouldDrawHeaderContainer(1f));

        check("collapsed_brand_ink_adapts_on_bright_wallpapers_and_resets_when_expanded",
                HomeHierarchyPolicy.collapsedBrandDarkInkWeight(false, 0f) == 0f
                        && HomeHierarchyPolicy.collapsedBrandDarkInkWeight(false, 0.5f) == 0f
                        && HomeHierarchyPolicy.collapsedBrandDarkInkWeight(true, 0f) == 1f
                        && Math.abs(HomeHierarchyPolicy.collapsedBrandDarkInkWeight(true, 0.4f) - 0.6f) < 0.0001f
                        && HomeHierarchyPolicy.collapsedBrandDarkInkWeight(true, 1f) == 0f);

        check("header_focus_pill_uses_subtle_adaptive_highlight_only_when_focused",
                HomeHierarchyPolicy.headerFocusPillColor(false, false) == DesignTokens.GLASS_PILL_LIGHT
                        && HomeHierarchyPolicy.headerFocusPillColor(false, true) == DesignTokens.GLASS_PILL_DARK
                        && HomeHierarchyPolicy.headerFocusPillColor(true, false) == DesignTokens.GLASS_PILL_EXPANDED
                        && HomeHierarchyPolicy.headerFocusPillColor(true, true) == DesignTokens.GLASS_PILL_EXPANDED);

        System.out.println("OK " + passed + " home hierarchy checks");
    }
}
