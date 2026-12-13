// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure filtering, grid layout, and menu contract for the V4 fullscreen All Apps drawer.
 * Zero Android runtime dependencies so host-side offline checks can verify behavior directly.
 */
final class AllAppsDrawerModel {
    private AllAppsDrawerModel() {}

    static final int COLUMNS = 5;
    static final float ASPECT_W = 16f;
    static final float ASPECT_H = 9f;
    static final float CARD_CORNER_RADIUS_RATIO = 0.24f;
    static final int GLASS_SHEET_RADIUS_PX = 48;
    /** Low-memory tile cache keeps at least one full screen plus 1 buffer row above and 1 below. */
    static final int CACHE_BUFFER_ROWS_EACH_SIDE = 1;
    /** Default visible row estimate before initial viewport measurement. */
    static final int DEFAULT_VISIBLE_ROWS = 4;
    /** Base headroom bytes added to visible tile bytes for the low-memory fallback cache (4 MB). */
    static final int LOW_MEMORY_CACHE_BASE_BYTES = 4 * 1024 * 1024;
    /** Low-memory fallback cache may never exceed 1/8 of the app Java heap maxMemory(). */
    static final int LOW_MEMORY_CACHE_HEAP_DIVISOR = 8;
    /** Default and maximum low-memory drawer tile width (~300x169 actual TV display size, never 512x288). */
    static final int LOW_MEMORY_DEFAULT_TILE_WIDTH = 300;
    static final int LOW_MEMORY_DEFAULT_TILE_HEIGHT = 169;
    static final int LOW_MEMORY_MIN_TILE_WIDTH = 160;
    static final int LOW_MEMORY_MAX_TILE_WIDTH = 300;
    /** Upper bound on concurrent artwork load/compose jobs triggered by drawer scrolling. */
    static final int MAX_CONCURRENT_ARTWORK_REQUESTS = 4;

    static final int FILTER_ALL = 0;
    static final int FILTER_TV = 1;
    static final int FILTER_PHONE = 2;
    static final int FILTER_HIDDEN = 3;

    static final String[] FILTER_LABELS = {"全部", "TV", "手机", "已隐藏"};
    static final String MENU_HINT = "菜单键：更多";
    static final String[] MENU_OPTIONS = {"查找其他入口", "应用管理与卸载"};
    static final int MENU_OPTION_OTHER_ENTRIES = 0;
    static final int MENU_OPTION_APP_MANAGER = 1;

    static final class AppRecord {
        final String id;
        final String label;
        final boolean tvApp;
        final boolean hidden;

        AppRecord(String id, String label, boolean tvApp, boolean hidden) {
            this.id = id;
            this.label = label;
            this.tvApp = tvApp;
            this.hidden = hidden;
        }
    }

    static int clampFilter(int filter) {
        return Math.max(FILTER_ALL, Math.min(FILTER_HIDDEN, filter));
    }

    static boolean matchesFilter(boolean tvApp, boolean hidden, int filter) {
        switch (clampFilter(filter)) {
            case FILTER_TV:
                return tvApp;
            case FILTER_PHONE:
                return !tvApp;
            case FILTER_HIDDEN:
                return hidden;
            default:
                return true;
        }
    }

    static List<AppRecord> filter(List<AppRecord> all, int filter) {
        ArrayList<AppRecord> out = new ArrayList<>();
        if (all == null) return out;
        int mode = clampFilter(filter);
        for (AppRecord r : all) {
            if (r != null && matchesFilter(r.tvApp, r.hidden, mode)) {
                out.add(r);
            }
        }
        return out;
    }

    static String titleText(int visibleCount) {
        return Math.max(0, visibleCount) + " 个应用";
    }

    static float cardCornerRadius(int artHeightPx) {
        return Math.max(1f, artHeightPx * CARD_CORNER_RADIUS_RATIO);
    }

    static int tileHeightForWidth(int tileWidth) {
        return Math.max(1, Math.round(tileWidth * ASPECT_H / ASPECT_W));
    }

    static int leftNeighbor(int index) {
        return index > 0 && (index % COLUMNS) > 0 ? index - 1 : -1;
    }

    static int rightNeighbor(int index, int total) {
        return index >= 0 && (index % COLUMNS) < (COLUMNS - 1) && index + 1 < total ? index + 1 : -1;
    }

    static int upNeighbor(int index) {
        return index >= COLUMNS ? index - COLUMNS : -1;
    }

    static int downNeighbor(int index, int total) {
        return index >= 0 && index + COLUMNS < total ? index + COLUMNS : -1;
    }

    /** Number of 6-column rows intersecting the viewport height (ceiling, minimum 1). */
    static int visibleRowCount(int viewportHeightPx, int rowHeightPx) {
        if (viewportHeightPx <= 0 || rowHeightPx <= 0) return DEFAULT_VISIBLE_ROWS;
        return Math.max(1, (viewportHeightPx + rowHeightPx - 1) / rowHeightPx);
    }

    /** Number of visible 6-column tile slots intersecting the viewport height. */
    static int visibleSlotCount(int viewportHeightPx, int rowHeightPx) {
        return visibleRowCount(viewportHeightPx, rowHeightPx) * COLUMNS;
    }

    /**
     * Target low-memory drawer tile width: matches actual displayed tile width (defaulting to
     * 300px before layout) and clamps to [160, 300] so low-memory tiles stay near ~300x169 instead
     * of 512x288 even on 4K low-RAM boxes.
     */
    static int lowMemoryTileWidth(int displayedTileWidthPx) {
        if (displayedTileWidthPx <= 0) return LOW_MEMORY_DEFAULT_TILE_WIDTH;
        return Math.max(LOW_MEMORY_MIN_TILE_WIDTH, Math.min(LOW_MEMORY_MAX_TILE_WIDTH, displayedTileWidthPx));
    }

    /** Target low-memory drawer tile height matching 16:9 aspect ratio for {@link #lowMemoryTileWidth(int)}. */
    static int lowMemoryTileHeight(int displayedTileWidthPx) {
        return tileHeightForWidth(lowMemoryTileWidth(displayedTileWidthPx));
    }

    /** Allocation byte count of a single ARGB_8888 tile bitmap (4 bytes per pixel). */
    static int tileByteSize(int tileWidthPx, int tileHeightPx) {
        int w = Math.max(1, tileWidthPx);
        int h = Math.max(1, tileHeightPx);
        long bytes = (long) w * (long) h * 4L;
        return (int) Math.min(Integer.MAX_VALUE, Math.max(4L, bytes));
    }

    /**
     * Byte cap for the low-memory drawer fallback LruCache:
     * {@code min(4MB + visibleSlots * singleTileBytes, appHeapMaxMemory / 8)}.
     */
    static int lowMemoryFallbackCacheMaxBytes(int viewportHeightPx, int rowHeightPx,
                                              int tileWidthPx, int tileHeightPx,
                                              long appHeapMaxMemoryBytes) {
        int visibleSlots = visibleSlotCount(viewportHeightPx, rowHeightPx);
        long singleTileBytes = tileByteSize(tileWidthPx, tileHeightPx);
        long desiredBytes = (long) LOW_MEMORY_CACHE_BASE_BYTES + (long) visibleSlots * singleTileBytes;
        long heapCapBytes = appHeapMaxMemoryBytes > 0L
                ? appHeapMaxMemoryBytes / LOW_MEMORY_CACHE_HEAP_DIVISOR
                : desiredBytes;
        long capped = Math.min(desiredBytes, heapCapBytes);
        return (int) Math.max(1L, Math.min(Integer.MAX_VALUE, capped));
    }

    /** True iff a grid cell vertical span [cellTopPx, cellBottomPx) intersects [scrollYPx, scrollYPx + viewportHeightPx). */
    static boolean isCellVisibleInViewport(int cellTopPx, int cellBottomPx, int scrollYPx, int viewportHeightPx) {
        if (viewportHeightPx <= 0 || cellBottomPx <= cellTopPx) return false;
        return cellBottomPx > scrollYPx && cellTopPx < scrollYPx + viewportHeightPx;
    }

    /** Enforces the upper bound on simultaneous in-flight artwork/compose requests while scrolling. */
    static boolean canDispatchArtworkRequest(int inFlightCount) {
        return inFlightCount >= 0 && inFlightCount < MAX_CONCURRENT_ARTWORK_REQUESTS;
    }
}
