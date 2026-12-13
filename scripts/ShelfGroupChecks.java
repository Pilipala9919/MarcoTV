// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.*;

/** Offline host-side checks for custom & built-in Home shelf group management. */
final class ShelfGroupChecks {
    private static int passed = 0;

    private static void check(String name, boolean ok) {
        if (!ok) {
            System.out.println("FAIL " + name);
            throw new AssertionError("Failed check: " + name);
        }
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        // 1. Group ID validation & naming
        check("builtin_ids_recognized",
                ShelfGroupModel.isBuiltinGroupId(ShelfGroupModel.GROUP_MY_APPS)
                        && ShelfGroupModel.isBuiltinGroupId(ShelfGroupModel.GROUP_FAVORITES)
                        && ShelfGroupModel.isBuiltinGroupId(ShelfGroupModel.GROUP_INPUTS)
                        && ShelfGroupModel.isBuiltinGroupId(ShelfGroupModel.GROUP_OTHER)
                        && !ShelfGroupModel.isBuiltinGroupId("group:g1_0"));

        String customId = ShelfGroupModel.makeCustomGroupId(1700000000000L, 2);
        check("custom_id_format_and_validation",
                ShelfGroupModel.isCustomGroupId(customId)
                        && ShelfGroupModel.isValidGroupId(customId)
                        && !ShelfGroupModel.isCustomGroupId("group:")
                        && !ShelfGroupModel.isCustomGroupId("group:../escape")
                        && !ShelfGroupModel.isCustomGroupId("group:UPPER")
                        && !ShelfGroupModel.isCustomGroupId("folder:f1"));

        check("keys_and_titles_sanitized",
                ("gname:" + customId).equals(ShelfGroupModel.nameKey(customId))
                        && ("order_" + customId).equals(ShelfGroupModel.rowOrderKey(customId))
                        && ShelfGroupModel.GROUP_MY_APPS.equals(ShelfGroupModel.rowOrderKey(ShelfGroupModel.GROUP_MY_APPS))
                        && "我的应用".equals(ShelfGroupModel.defaultTitle(ShelfGroupModel.GROUP_MY_APPS))
                        && "影音 追剧".equals(ShelfGroupModel.sanitizeTitle("  影音\n追剧  "))
                        && ShelfGroupModel.sanitizeTitle("123456789012345678901234567890").length() == 24);

        // 2. Member list encoding, decoding & validation
        check("members_roundtrip_and_dedup",
                "com.a|com.b".equals(ShelfGroupModel.encodeList(Arrays.asList("com.a", "", "com.b", "com.a", null)))
                        && Arrays.asList("com.a", "com.b").equals(ShelfGroupModel.decodeMembers("com.a|com.b|com.a|group:g1_0"))
                        && ShelfGroupModel.validMembers("")
                        && ShelfGroupModel.validMembers("com.a|com.b")
                        && !ShelfGroupModel.validMembers("com.a|com.a")
                        && !ShelfGroupModel.validMembers("com.a|group:g1_0")
                        && !ShelfGroupModel.validMembers("com.a|"));

        // 3. Order resolution: custom order, stale drop, append new
        LinkedHashSet<String> activeCustom = new LinkedHashSet<>(Arrays.asList("group:g1_0", "group:g2_0"));
        List<String> resolved = ShelfGroupModel.resolveOrder(
                "group:g2_0|order_favorites|group:deleted_9|order_tv", activeCustom);
        check("resolve_order_keeps_user_order_drops_stale_appends_missing",
                Arrays.asList("group:g2_0", "order_favorites", "order_tv", "order_inputs", "order_other", "group:g1_0")
                        .equals(resolved));

        check("valid_order_accepts_valid_and_rejects_bad",
                ShelfGroupModel.validOrder("")
                        && ShelfGroupModel.validOrder("order_tv|group:g1_0|order_favorites")
                        && !ShelfGroupModel.validOrder("order_tv|order_tv")
                        && !ShelfGroupModel.validOrder("order_tv|bogus_key")
                        && !ShelfGroupModel.validOrder("order_tv|group:BAD"));

        // 4. Reordering up & down with boundary clamping
        List<String> movedUp = ShelfGroupModel.moveGroup(resolved, "order_tv", -1);
        check("move_group_up_swaps_with_previous",
                Arrays.asList("group:g2_0", "order_tv", "order_favorites", "order_inputs", "order_other", "group:g1_0")
                        .equals(movedUp));
        List<String> movedDown = ShelfGroupModel.moveGroup(resolved, "order_tv", 1);
        check("move_group_down_swaps_with_next",
                Arrays.asList("group:g2_0", "order_favorites", "order_inputs", "order_tv", "order_other", "group:g1_0")
                        .equals(movedDown));
        check("move_group_clamps_at_bounds",
                resolved.equals(ShelfGroupModel.moveGroup(resolved, "group:g2_0", -1))
                        && resolved.equals(ShelfGroupModel.moveGroup(resolved, "group:g1_0", 1))
                        && resolved.equals(ShelfGroupModel.moveGroup(resolved, "missing", 1)));

        // 5. Built-in shelf hiding guard
        HashSet<String> hidden3 = new HashSet<>(Arrays.asList(
                ShelfGroupModel.GROUP_FAVORITES, ShelfGroupModel.GROUP_INPUTS, ShelfGroupModel.GROUP_OTHER));
        check("can_hide_builtin_preserves_last_visible_shelf",
                !ShelfGroupModel.canHideBuiltin(hidden3, Collections.emptySet(), ShelfGroupModel.GROUP_MY_APPS)
                        && ShelfGroupModel.canHideBuiltin(hidden3, Collections.singleton("group:g1_0"), ShelfGroupModel.GROUP_MY_APPS)
                        && ShelfGroupModel.canHideBuiltin(Collections.emptySet(), Collections.emptySet(), ShelfGroupModel.GROUP_OTHER)
                        && !ShelfGroupModel.canHideBuiltin(Collections.emptySet(), Collections.singleton("group:g1_0"), "group:g1_0"));

        // 6. SettingsCatalog & SettingsTaxonomy sync
        check("settings_catalog_allows_all_shelf_group_keys",
                SettingsCatalog.allowed("home", "order_group:g1_0")
                        && "s".equals(SettingsCatalog.expectedType("home", "order_group:g1_0"))
                        && SettingsCatalog.allowed("cards", ShelfGroupModel.PREF_ORDER)
                        && "s".equals(SettingsCatalog.expectedType("cards", ShelfGroupModel.PREF_ORDER))
                        && SettingsCatalog.allowed("cards", ShelfGroupModel.PREF_HIDDEN)
                        && "set".equals(SettingsCatalog.expectedType("cards", ShelfGroupModel.PREF_HIDDEN))
                        && SettingsCatalog.allowed("cards", ShelfGroupModel.PREF_CUSTOM_IDS)
                        && "set".equals(SettingsCatalog.expectedType("cards", ShelfGroupModel.PREF_CUSTOM_IDS))
                        && SettingsCatalog.allowed("cards", ShelfGroupModel.PREF_TV_ADD)
                        && "set".equals(SettingsCatalog.expectedType("cards", ShelfGroupModel.PREF_TV_ADD))
                        && SettingsCatalog.allowed("cards", ShelfGroupModel.PREF_TV_REMOVE)
                        && "set".equals(SettingsCatalog.expectedType("cards", ShelfGroupModel.PREF_TV_REMOVE))
                        && SettingsCatalog.allowed("cards", ShelfGroupModel.PREF_OTHER_REMOVE)
                        && "set".equals(SettingsCatalog.expectedType("cards", ShelfGroupModel.PREF_OTHER_REMOVE))
                        && SettingsCatalog.allowed("cards", customId)
                        && "s".equals(SettingsCatalog.expectedType("cards", customId))
                        && SettingsCatalog.allowed("cards", ShelfGroupModel.nameKey(customId))
                        && "s".equals(SettingsCatalog.expectedType("cards", ShelfGroupModel.nameKey(customId))));

        check("settings_catalog_rejects_malformed_group_keys",
                !SettingsCatalog.allowed("home", "order_group:../bad")
                        && !SettingsCatalog.allowed("home", "order_group:UPPER")
                        && !SettingsCatalog.allowed("cards", "group:../bad")
                        && !SettingsCatalog.allowed("cards", "gname:group:bad/path"));

        SettingsTaxonomy.Item item = SettingsTaxonomy.findItem("shelf_groups");
        check("settings_taxonomy_exposes_shelf_groups",
                item != null && item.kind == SettingsTaxonomy.Item.DRILL && "桌面分组管理".equals(item.title));

        System.out.println("ALL " + passed + " SHELF GROUP CHECKS PASSED");
    }
}
