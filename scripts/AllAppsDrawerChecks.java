// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.*;

/** Host-side offline checks for V4 fullscreen 6-column 16:9 All Apps drawer model and contracts. */
public final class AllAppsDrawerChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        check("six_columns_and_16_9_aspect",
                AllAppsDrawerModel.COLUMNS == 6
                        && AllAppsDrawerModel.tileHeightForWidth(320) == 180
                        && AllAppsDrawerModel.tileHeightForWidth(160) == 90);

        check("backdrop_dim_is_60_percent",
                AllAppsDrawerModel.BACKDROP_DIM_PERCENT == 60
                        && ((DesignTokens.DRAWER_BACKDROP_DIM >>> 24) & 0xFF) == 0x99);

        check("filter_capsules_match_spec",
                Arrays.equals(AllAppsDrawerModel.FILTER_LABELS, new String[]{"全部", "TV", "手机", "已隐藏"}));

        check("menu_hint_and_choice_menu_options_match_spec",
                "菜单键：更多".equals(AllAppsDrawerModel.MENU_HINT)
                        && AllAppsDrawerModel.MENU_OPTIONS.length >= 1
                        && "查找其他入口".equals(AllAppsDrawerModel.MENU_OPTIONS[AllAppsDrawerModel.MENU_OPTION_OTHER_ENTRIES]));

        List<AllAppsDrawerModel.AppRecord> sample = Arrays.asList(
                new AllAppsDrawerModel.AppRecord("com.tv.one", "TV One", true, false),
                new AllAppsDrawerModel.AppRecord("com.tv.hidden", "TV Hidden", true, true),
                new AllAppsDrawerModel.AppRecord("com.phone.one", "Phone One", false, false),
                new AllAppsDrawerModel.AppRecord("com.phone.hidden", "Phone Hidden", false, true)
        );

        List<AllAppsDrawerModel.AppRecord> all = AllAppsDrawerModel.filter(sample, AllAppsDrawerModel.FILTER_ALL);
        List<AllAppsDrawerModel.AppRecord> tv = AllAppsDrawerModel.filter(sample, AllAppsDrawerModel.FILTER_TV);
        List<AllAppsDrawerModel.AppRecord> phone = AllAppsDrawerModel.filter(sample, AllAppsDrawerModel.FILTER_PHONE);
        List<AllAppsDrawerModel.AppRecord> hidden = AllAppsDrawerModel.filter(sample, AllAppsDrawerModel.FILTER_HIDDEN);

        check("filter_all_returns_every_launchable_app", all.size() == 4);
        check("filter_tv_returns_only_tv_apps", tv.size() == 2 && tv.get(0).tvApp && tv.get(1).tvApp);
        check("filter_phone_returns_only_phone_apps", phone.size() == 2 && !phone.get(0).tvApp && !phone.get(1).tvApp);
        check("filter_hidden_returns_only_hidden_apps", hidden.size() == 2 && hidden.get(0).hidden && hidden.get(1).hidden);
        check("title_format_matches_spec", "全部应用 · 4".equals(AllAppsDrawerModel.titleText(all.size()))
                && "全部应用 · 0".equals(AllAppsDrawerModel.titleText(0)));

        // 6-column focus navigation neighbors
        check("six_column_horizontal_neighbors",
                AllAppsDrawerModel.leftNeighbor(0) == -1
                        && AllAppsDrawerModel.rightNeighbor(0, 10) == 1
                        && AllAppsDrawerModel.rightNeighbor(5, 10) == -1
                        && AllAppsDrawerModel.leftNeighbor(6) == -1
                        && AllAppsDrawerModel.rightNeighbor(6, 10) == 7);
        check("six_column_vertical_neighbors",
                AllAppsDrawerModel.upNeighbor(0) == -1
                        && AllAppsDrawerModel.upNeighbor(5) == -1
                        && AllAppsDrawerModel.upNeighbor(6) == 0
                        && AllAppsDrawerModel.downNeighbor(0, 10) == 6
                        && AllAppsDrawerModel.downNeighbor(4, 10) == -1);

        // Low-memory cache budget (by tile slot count): >= 1 full screen + 1 row above + 1 row below
        int rows1080p = AllAppsDrawerModel.visibleRowCount(900, 230); // ceil(900/230) = 4 visible rows
        int slots1080p = AllAppsDrawerModel.lowMemoryTileCacheCapacity(900, 230); // (4 + 2) * 6 = 36 tiles
        int slots720p = AllAppsDrawerModel.lowMemoryTileCacheCapacity(560, 190);  // ceil(560/190)=3 -> (3 + 2) * 6 = 30 tiles
        int slotsDefault = AllAppsDrawerModel.lowMemoryTileCacheCapacity(0, 0);   // (4 + 2) * 6 = 36 tiles
        check("low_memory_tile_cache_capacity_covers_screen_plus_prev_and_next_row_by_slots",
                rows1080p == 4
                        && slots1080p == (rows1080p + 2) * AllAppsDrawerModel.COLUMNS
                        && slots1080p == 36
                        && slots720p == 30
                        && slotsDefault == (AllAppsDrawerModel.DEFAULT_VISIBLE_ROWS + 2) * AllAppsDrawerModel.COLUMNS);

        // Scroll viewport visibility check: only cells intersecting [scrollY, scrollY + viewportH) request artwork
        check("cell_visibility_filters_offscreen_tiles_during_scrolling",
                AllAppsDrawerModel.isCellVisibleInViewport(0, 200, 0, 800)
                        && AllAppsDrawerModel.isCellVisibleInViewport(750, 950, 0, 800)
                        && !AllAppsDrawerModel.isCellVisibleInViewport(800, 1000, 0, 800)
                        && !AllAppsDrawerModel.isCellVisibleInViewport(0, 200, 200, 800)
                        && AllAppsDrawerModel.isCellVisibleInViewport(180, 380, 200, 800)
                        && !AllAppsDrawerModel.isCellVisibleInViewport(1200, 1400, 200, 800)
                        && !AllAppsDrawerModel.isCellVisibleInViewport(0, 200, 0, 0));

        // Concurrency gate limits simultaneous artwork load/compose jobs
        check("artwork_request_concurrency_cap_enforced",
                AllAppsDrawerModel.MAX_CONCURRENT_ARTWORK_REQUESTS >= 2
                        && AllAppsDrawerModel.canDispatchArtworkRequest(0)
                        && AllAppsDrawerModel.canDispatchArtworkRequest(AllAppsDrawerModel.MAX_CONCURRENT_ARTWORK_REQUESTS - 1)
                        && !AllAppsDrawerModel.canDispatchArtworkRequest(AllAppsDrawerModel.MAX_CONCURRENT_ARTWORK_REQUESTS)
                        && !AllAppsDrawerModel.canDispatchArtworkRequest(AllAppsDrawerModel.MAX_CONCURRENT_ARTWORK_REQUESTS + 5)
                        && !AllAppsDrawerModel.canDispatchArtworkRequest(-1));

        System.out.println("OK " + passed + " all apps drawer checks");
    }
}
