// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Pure platform-free model for customizable Home screen shelf groups:
 * creating/deleting/renaming custom groups, configuring group membership (both custom and
 * built-in shelves), hiding/restoring built-in shelves, and reordering all shelves.
 */
final class ShelfGroupModel {
    static final String GROUP_MY_APPS = "order_tv";
    static final String GROUP_FAVORITES = "order_favorites";
    static final String GROUP_INPUTS = "order_inputs";
    static final String GROUP_OTHER = "order_other";

    static final List<String> DEFAULT_ORDER = Collections.unmodifiableList(Arrays.asList(
            GROUP_MY_APPS, GROUP_FAVORITES, GROUP_INPUTS, GROUP_OTHER));

    static final String CUSTOM_PREFIX = "group:";
    static final String NAME_PREFIX = "gname:";
    static final String ORDER_PREFIX = "order_";

    static final String PREF_ORDER = "shelf_order";
    static final String PREF_HIDDEN = "shelf_hidden";
    static final String PREF_CUSTOM_IDS = "shelf_custom_ids";
    static final String PREF_TV_ADD = "shelf_tv_add";
    static final String PREF_TV_REMOVE = "shelf_tv_remove";
    static final String PREF_OTHER_REMOVE = "shelf_other_remove";

    static final int MAX_CUSTOM_GROUPS = 12;
    static final int MAX_MEMBERS = 64;

    static final String[] PRESET_NAMES = {
            "影音追剧", "游戏大厅", "常用工具", "儿童专区", "直播电视", "学习健身"
    };

    static final Object SHELF_LOCK = new Object();

    private ShelfGroupModel() {}

    static boolean isBuiltinGroupId(String id) {
        return GROUP_MY_APPS.equals(id)
                || GROUP_FAVORITES.equals(id)
                || GROUP_INPUTS.equals(id)
                || GROUP_OTHER.equals(id);
    }

    static boolean isCustomGroupId(String id) {
        return id != null && id.matches("group:[a-z0-9_-]{1,64}");
    }

    static boolean isValidGroupId(String id) {
        return isBuiltinGroupId(id) || isCustomGroupId(id);
    }

    static String makeCustomGroupId(long nowMs, int seq) {
        return CUSTOM_PREFIX + "g" + Math.max(0L, nowMs) + "_" + Math.max(0, seq);
    }

    static String nameKey(String customGroupId) {
        return NAME_PREFIX + customGroupId;
    }

    static String rowOrderKey(String groupId) {
        if (isBuiltinGroupId(groupId)) return groupId;
        return ORDER_PREFIX + groupId;
    }

    static String defaultTitle(String groupId) {
        if (GROUP_MY_APPS.equals(groupId)) return "我的应用";
        if (GROUP_FAVORITES.equals(groupId)) return "收藏";
        if (GROUP_INPUTS.equals(groupId)) return "输入源";
        if (GROUP_OTHER.equals(groupId)) return "其他应用";
        return "自定义分组";
    }

    static String sanitizeTitle(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replace('\n', ' ').replace('\r', ' ').trim();
        if (cleaned.length() > 24) cleaned = cleaned.substring(0, 24).trim();
        return cleaned;
    }

    static boolean validMembers(String raw) {
        if (raw == null || raw.length() > 32768) return false;
        if (raw.isEmpty()) return true;
        String[] parts = raw.split("\\|", -1);
        if (parts.length > MAX_MEMBERS) return false;
        HashSet<String> seen = new HashSet<>();
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 500 || isCustomGroupId(p)) return false;
            if (!seen.add(p)) return false;
        }
        return true;
    }

    static boolean validOrder(String raw) {
        if (raw == null || raw.length() > 4096) return false;
        if (raw.isEmpty()) return true;
        String[] parts = raw.split("\\|", -1);
        if (parts.length > DEFAULT_ORDER.size() + MAX_CUSTOM_GROUPS + 4) return false;
        HashSet<String> seen = new HashSet<>();
        for (String p : parts) {
            if (!isValidGroupId(p) || !seen.add(p)) return false;
        }
        return true;
    }

    static String encodeList(List<String> items) {
        if (items == null || items.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String item : items) {
            if (item == null || item.isEmpty() || !seen.add(item)) continue;
            if (sb.length() > 0) sb.append('|');
            sb.append(item);
        }
        return sb.toString();
    }

    static List<String> decodeMembers(String raw) {
        ArrayList<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String part : raw.split("\\|")) {
            if (part == null || part.isEmpty() || isCustomGroupId(part)) continue;
            if (seen.add(part)) {
                out.add(part);
                if (out.size() >= MAX_MEMBERS) break;
            }
        }
        return out;
    }

    /**
     * Resolves a deterministic, deduplicated full order of all built-in + active custom groups.
     * Drops stale/deleted custom group IDs and appends any unlisted built-in or newly created group.
     */
    static List<String> resolveOrder(String rawOrder, Set<String> activeCustomIds) {
        LinkedHashSet<String> validCustom = new LinkedHashSet<>();
        if (activeCustomIds != null) {
            for (String id : activeCustomIds) {
                if (isCustomGroupId(id)) validCustom.add(id);
            }
        }
        LinkedHashSet<String> ordered = new LinkedHashSet<>();
        if (rawOrder != null && !rawOrder.isEmpty()) {
            for (String token : rawOrder.split("\\|")) {
                if (isBuiltinGroupId(token) || validCustom.contains(token)) {
                    ordered.add(token);
                }
            }
        }
        for (String builtin : DEFAULT_ORDER) ordered.add(builtin);
        for (String custom : validCustom) ordered.add(custom);
        return new ArrayList<>(ordered);
    }

    /** Moves {@code groupId} by {@code delta} (-1 up, +1 down); returns a new ordered list. */
    static List<String> moveGroup(List<String> currentOrder, String groupId, int delta) {
        ArrayList<String> out = new ArrayList<>(currentOrder == null ? DEFAULT_ORDER : currentOrder);
        int idx = out.indexOf(groupId);
        if (idx < 0 || delta == 0) return out;
        int target = idx + (delta < 0 ? -1 : 1);
        if (target < 0 || target >= out.size()) return out;
        String moved = out.remove(idx);
        out.add(target, moved);
        return out;
    }

    /** Prevents hiding every shelf on Home; at least one built-in or custom shelf must remain visible. */
    static boolean canHideBuiltin(Set<String> hiddenBuiltins, Set<String> activeCustomIds, String targetId) {
        if (!isBuiltinGroupId(targetId)) return false;
        int visible = 0;
        if (activeCustomIds != null) {
            for (String id : activeCustomIds) if (isCustomGroupId(id)) visible++;
        }
        for (String b : DEFAULT_ORDER) {
            boolean willHide = b.equals(targetId) || (hiddenBuiltins != null && hiddenBuiltins.contains(b));
            if (!willHide) visible++;
        }
        return visible >= 1;
    }
}
