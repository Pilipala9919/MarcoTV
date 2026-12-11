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
}
