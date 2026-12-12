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

    static final int COLUMNS = 6;
    static final float ASPECT_W = 16f;
    static final float ASPECT_H = 9f;
    static final int BACKDROP_DIM_PERCENT = 60;
    /** Low-memory tile cache keeps at least one full screen plus 1 buffer row above and 1 below. */
    static final int CACHE_BUFFER_ROWS_EACH_SIDE = 1;
    /** Default visible row estimate before initial viewport measurement. */
    static final int DEFAULT_VISIBLE_ROWS = 4;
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
        return "全部应用 · " + Math.max(0, visibleCount);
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

    /**
     * Low-memory drawer cache capacity in tile slots: at least one full visible screen plus one
     * row above and one row below so visible cells never thrash each other out of cache.
     */
    static int lowMemoryTileCacheCapacity(int viewportHeightPx, int rowHeightPx) {
        int visibleRows = visibleRowCount(viewportHeightPx, rowHeightPx);
        int totalRows = visibleRows + CACHE_BUFFER_ROWS_EACH_SIDE * 2;
        return totalRows * COLUMNS;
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
