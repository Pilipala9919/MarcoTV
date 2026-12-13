// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.Bitmap;
import java.util.*;

/** Host-side offline checks for V4 fullscreen 6-column 16:9 All Apps drawer model, low-memory byte cache, and eviction sync. */
public final class AllAppsDrawerChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        check("five_columns_and_16_9_aspect",
                AllAppsDrawerModel.COLUMNS == 5
                        && AllAppsDrawerModel.tileHeightForWidth(320) == 180
                        && AllAppsDrawerModel.tileHeightForWidth(160) == 90);

        check("frosted_glass_sheet_and_wide_card_radius_match_0223_design",
                AllAppsDrawerModel.GLASS_SHEET_RADIUS_PX == 48
                        && Math.abs(AllAppsDrawerModel.cardCornerRadius(100) - 24f) < 0.001f
                        && DesignTokens.DRAWER_GLASS_GLAZE.length == 3
                        && DesignTokens.DRAWER_GLASS_STROKE != 0
                        && DesignTokens.DRAWER_CARD_RIM != 0);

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
        check("title_format_matches_spec", "4 个应用".equals(AllAppsDrawerModel.titleText(all.size()))
                && "0 个应用".equals(AllAppsDrawerModel.titleText(0)));

        // 5-column focus navigation neighbors
        check("five_column_horizontal_neighbors",
                AllAppsDrawerModel.leftNeighbor(0) == -1
                        && AllAppsDrawerModel.rightNeighbor(0, 10) == 1
                        && AllAppsDrawerModel.rightNeighbor(4, 10) == -1
                        && AllAppsDrawerModel.leftNeighbor(5) == -1
                        && AllAppsDrawerModel.rightNeighbor(5, 10) == 6);
        check("five_column_vertical_neighbors",
                AllAppsDrawerModel.upNeighbor(0) == -1
                        && AllAppsDrawerModel.upNeighbor(4) == -1
                        && AllAppsDrawerModel.upNeighbor(5) == 0
                        && AllAppsDrawerModel.downNeighbor(0, 10) == 5
                        && AllAppsDrawerModel.downNeighbor(4, 9) == -1);

        // Low-memory tile sizing: matches actual display size (~300x169), never 512x288 (even on 4K screens)
        check("low_memory_tile_size_matches_display_size_around_300x169",
                AllAppsDrawerModel.lowMemoryTileWidth(0) == 300
                        && AllAppsDrawerModel.lowMemoryTileHeight(0) == 169
                        && AllAppsDrawerModel.lowMemoryTileWidth(297) == 297
                        && AllAppsDrawerModel.lowMemoryTileHeight(297) == 167
                        && AllAppsDrawerModel.lowMemoryTileWidth(274) == 274
                        && AllAppsDrawerModel.lowMemoryTileHeight(274) == 154
                        && AllAppsDrawerModel.lowMemoryTileWidth(549) == 300
                        && AllAppsDrawerModel.lowMemoryTileHeight(549) == 169
                        && AllAppsDrawerModel.lowMemoryTileWidth(120) == 160
                        && AllAppsDrawerModel.lowMemoryTileHeight(120) == 90
                        && AllAppsDrawerModel.tileByteSize(300, 169) == 300 * 169 * 4);

        // Byte cap formula: min(4MB + visibleSlots * singleTileBytes, appHeapMaxMemory / 8)
        int tileBytes300 = AllAppsDrawerModel.tileByteSize(300, 169); // 202,800 bytes
        int visibleSlots1080 = AllAppsDrawerModel.visibleSlotCount(900, 230); // 4 * 5 = 20
        long heap64MB = 64L * 1024 * 1024;
        long heap128MB = 128L * 1024 * 1024;
        long heap48MB = 48L * 1024 * 1024;
        int cap64MB = AllAppsDrawerModel.lowMemoryFallbackCacheMaxBytes(900, 230, 300, 169, heap64MB);
        int cap128MB = AllAppsDrawerModel.lowMemoryFallbackCacheMaxBytes(900, 230, 300, 169, heap128MB);
        int cap48MB = AllAppsDrawerModel.lowMemoryFallbackCacheMaxBytes(900, 230, 300, 169, heap48MB);
        int cap720p64MB = AllAppsDrawerModel.lowMemoryFallbackCacheMaxBytes(560, 190, 183, 103, heap64MB);
        int expectedFormula1080 = 4 * 1024 * 1024 + visibleSlots1080 * tileBytes300; // 8,250,304
        int expectedFormula720 = 4 * 1024 * 1024 + (3 * 5) * (183 * 103 * 4); // 5,325,244
        check("low_memory_cache_cap_equals_min_of_4mb_plus_visible_and_eighth_heap",
                visibleSlots1080 == 20
                        && cap64MB == expectedFormula1080 // min(8.25MB, 8MB) -> wait: 8MB = 8,388,608 > 8,250,304!
                        && cap128MB == expectedFormula1080
                        && cap48MB == (int) (heap48MB / 8) // min(8.25MB, 6MB) == 6MB
                        && cap720p64MB == expectedFormula720);

        // Runtime simulation: 1GB RAM + 64MB heap device -> total cache bytes (ArtworkCache + fallback) NEVER exceed cap
        long ram1GB = 1024L * 1024 * 1024;
        ArtworkCache.configure(ram1GB, heap64MB, true, null);
        check("1gb_64mb_heap_disables_artwork_cache_memory_retention",
                !ArtworkCache.retainsMemory() && ArtworkCache.currentMemoryBytes() == 0);

        DrawerFallbackCache fallback1GB = new DrawerFallbackCache(cap64MB);
        boolean neverExceeded = true;
        int peakBytes = 0;
        // Pump 120 tiles at actual low-memory display size (300x169, ~202KB each = ~24.3MB total) + 20 icons (192x192)
        for (int i = 0; i < 120; i++) {
            Bitmap tile = Bitmap.createBitmap(300, 169, Bitmap.Config.ARGB_8888);
            fallback1GB.put("pkg:com.demo.app" + i + ":composed:v1:300x169:1:App" + i, tile);
            if (i < 20) {
                Bitmap icon = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
                fallback1GB.put("pkg:com.demo.app" + i + ":icon", icon);
            }
            int totalBytes = ArtworkCache.currentMemoryBytes() + fallback1GB.currentBytes();
            if (totalBytes > cap64MB || totalBytes > (int) (heap64MB / 8)) {
                neverExceeded = false;
            }
            if (totalBytes > peakBytes) peakBytes = totalBytes;
        }
        // Also test allocating oversized bitmap (> cap) and resizing down to 720p budget
        Bitmap oversized = Bitmap.createBitmap(2048, 2048, Bitmap.Config.ARGB_8888); // 16MB > 8MB cap
        fallback1GB.put("pkg:com.demo.huge:banner:300x169", oversized);
        boolean rejectedOversized = fallback1GB.get("pkg:com.demo.huge:banner:300x169") == null
                && fallback1GB.currentBytes() <= cap64MB;
        fallback1GB.resize(cap720p64MB);
        boolean trimmedOnResize = fallback1GB.currentBytes() <= cap720p64MB
                && fallback1GB.maxBytes() == cap720p64MB;
        check("1gb_64mb_heap_total_cache_never_exceeds_byte_cap_and_holds_visible_tiles",
                neverExceeded
                        && peakBytes > visibleSlots1080 * tileBytes300
                        && peakBytes <= cap64MB
                        && ArtworkCache.currentMemoryBytes() == 0
                        && rejectedOversized
                        && trimmedOnResize);

        // ArtworkCache invalidation/clear/remove immediately evicts matching entries from fallback cache
        fallback1GB.put("pkg:com.demo.evict:composed:v1:300x169:1:Evict", Bitmap.createBitmap(300, 169, Bitmap.Config.ARGB_8888));
        fallback1GB.put("cover:com.demo.cover:300", Bitmap.createBitmap(300, 169, Bitmap.Config.ARGB_8888));
        fallback1GB.put("pkg:com.demo.stay:composed:v1:300x169:1:Stay", Bitmap.createBitmap(300, 169, Bitmap.Config.ARGB_8888));
        ArtworkCache.invalidatePackage("com.demo.evict");
        ArtworkCache.remove("cover:com.demo.cover");
        boolean evictedSelective = fallback1GB.get("pkg:com.demo.evict:composed:v1:300x169:1:Evict") == null
                && fallback1GB.get("cover:com.demo.cover:300") == null
                && fallback1GB.get("pkg:com.demo.stay:composed:v1:300x169:1:Stay") != null;
        ArtworkCache.clear();
        boolean clearedAll = fallback1GB.currentBytes() == 0
                && fallback1GB.get("pkg:com.demo.stay:composed:v1:300x169:1:Stay") == null;
        fallback1GB.clear();
        check("artwork_cache_remove_invalidate_clear_purges_fallback_entries",
                evictedSelective && clearedAll);

        // When ArtworkCache retains memory (e.g. 2GB lean device with 9MB LRU), fallback cache holds 0 bytes
        // and never pins bitmaps after ArtworkCache evicts them via LRU
        long ram2GB = 2L * 1024 * 1024 * 1024;
        ArtworkCache.configure(ram2GB, heap128MB, false, null);
        DrawerFallbackCache fallback2GB = new DrawerFallbackCache(cap128MB);
        String firstKey = "pkg:com.lean.app0:composed:v1:300x169:1:App0";
        for (int i = 0; i < 65; i++) {
            // 65 * 202,800B = 13.18MB > 9MB lean ArtworkCache -> forces LRU eviction of early keys
            fallback2GB.put("pkg:com.lean.app" + i + ":composed:v1:300x169:1:App" + i,
                    Bitmap.createBitmap(300, 169, Bitmap.Config.ARGB_8888));
        }
        check("artwork_cache_evicted_bitmaps_are_never_retained_in_fallback_cache",
                ArtworkCache.retainsMemory()
                        && fallback2GB.currentBytes() == 0
                        && ArtworkCache.get(firstKey) == null
                        && fallback2GB.get(firstKey) == null
                        && ArtworkCache.currentMemoryBytes() <= 9 * 1024 * 1024);
        fallback2GB.clear();
        ArtworkCache.clear();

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
