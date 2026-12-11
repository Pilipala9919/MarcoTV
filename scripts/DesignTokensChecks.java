// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.Arrays;

/** Pure host-side assertions for DesignTokens and canonical brand spelling in HomeHeaderMenu. */
public final class DesignTokensChecks {
    static int passed;

    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        check("brand_constants_canonical",
                "Marco TV".equals(DesignTokens.BRAND_APP)
                && "Magic Desktop".equals(DesignTokens.BRAND_MAGIC_DESKTOP)
                && "Marco 互联".equals(DesignTokens.BRAND_CONNECT));

        check("header_brand_label_unified",
                DesignTokens.BRAND_APP.equals(HomeHeaderMenu.BRAND_LABEL));

        check("header_expanded_labels_unified",
                Arrays.equals(HomeHeaderMenu.EXPANDED_LABELS,
                        new String[]{"桌面设置", "Marco 互联", "Magic Desktop", "应用管理"}));

        HomeHeaderMenu menu = new HomeHeaderMenu();
        check("header_a11y_collapsed_brand",
                menu.describeSelected().contains("Marco TV") && !menu.describeSelected().contains("MarcoTV"));
        menu.expand();
        menu.onLeft();
        check("header_a11y_expanded_brand",
                menu.describeSelected().contains("Marco TV") && !menu.describeSelected().contains("MarcoTV"));
        menu.onRight(); // settings
        menu.onRight(); // connect
        check("header_a11y_connect",
                menu.describeSelected().contains("Marco 互联") && !menu.describeSelected().contains("Marco互联"));
        menu.onRight(); // magic desktop
        check("header_a11y_magic_desktop",
                menu.describeSelected().contains("Magic Desktop") && !menu.describeSelected().contains("MagicDesktop"));

        check("typography_scale_matches_spec",
                DesignTokens.TEXT_DISPLAY == 96f
                && DesignTokens.TEXT_TITLE == 40f
                && DesignTokens.TEXT_HEADLINE == 34f
                && DesignTokens.TEXT_BODY == 28f
                && DesignTokens.TEXT_CAPTION == 23f);

        check("corner_radii_match_spec",
                DesignTokens.RADIUS_S == 12
                && DesignTokens.RADIUS_M == 22
                && DesignTokens.RADIUS_L == 32);

        check("spacing_8pt_grid",
                DesignTokens.SPACE_1 == 8
                && DesignTokens.SPACE_2 == 16
                && DesignTokens.SPACE_3 == 24
                && DesignTokens.SPACE_4 == 32
                && DesignTokens.SPACE_5 == 40
                && DesignTokens.SPACE_6 == 48
                && DesignTokens.SPACE_8 == 64);

        check("semantic_colors_distinct_and_purple_accent",
                DesignTokens.ACCENT == 0xFF9E7DF3
                && DesignTokens.SUCCESS == 0xFF34C759
                && DesignTokens.DANGER == 0xFFFF453A
                && DesignTokens.FOCUS_WHITE == 0xFFF4F6FA
                && DesignTokens.GLASS_PANEL_FILL == 0xB3101722
                && DesignTokens.BG_LAYER_0 != DesignTokens.BG_LAYER_1
                && DesignTokens.BG_LAYER_1 != DesignTokens.BG_LAYER_2
                && DesignTokens.BG_LAYER_2 != DesignTokens.BG_LAYER_3);

        // Verify accent badge and general icon top/bottom moved into purple family (blue channel >= red/green balance)
        int badgeFgR = (DesignTokens.ACCENT_BADGE_FG >> 16) & 0xFF;
        int badgeFgB = DesignTokens.ACCENT_BADGE_FG & 0xFF;
        int iconTopR = (DesignTokens.ACCENT_ICON_TOP >> 16) & 0xFF;
        int iconTopG = (DesignTokens.ACCENT_ICON_TOP >> 8) & 0xFF;
        int iconTopB = DesignTokens.ACCENT_ICON_TOP & 0xFF;
        check("accent_icon_and_badge_are_brand_purple",
                badgeFgR > 180 && badgeFgB > 220
                && iconTopR > iconTopG && iconTopB > iconTopR);

        System.out.println("OK " + passed + " design token & brand checks");
    }
}
