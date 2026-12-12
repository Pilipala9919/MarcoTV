// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import java.util.*;

/**
 * Pure folder state, 600ms hover-to-merge state machine, in-place overlay layout math,
 * and backward-compatible backup migration/sanitization for F4 Home Folders.
 */
final class FolderModel {
    static final String PREF_FOLDERS = "folders";
    static final String KEY_PREFIX = "folder:";
    static final String DEFAULT_TITLE = "文件夹";
    static final long MERGE_HOLD_MS = 600L;
    static final long MERGE_CONFIRM_MS = 800L;
    static final long MERGE_TOTAL_MS = MERGE_HOLD_MS + MERGE_CONFIRM_MS;
    static final int MAX_FOLDERS = 40;
    static final int MAX_ITEMS_PER_FOLDER = 36;
    static final int MIN_VISIBLE_MEMBERS = 2;
    /** Shared monitor serializing all folder reads/writes across AppCatalog, CardMover, CardStore, and BackupStore. */
    static final Object FOLDER_LOCK = new Object();

    private FolderModel() {}

    static boolean shouldDisplayAsFolder(int visibleMemberCount) {
        return visibleMemberCount >= MIN_VISIBLE_MEMBERS;
    }

    static boolean isFolderId(String id) {
        return SettingsCatalog.validFolderId(id);
    }

    static String makeFolderId(long timestampMs, int sequence) {
        long safeTime = Math.max(0L, timestampMs);
        int safeSeq = Math.max(0, sequence);
        return KEY_PREFIX + Long.toString(safeTime, 36) + "_" + safeSeq;
    }

    static List<String> decodeMembers(String raw) {
        ArrayList<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String part : raw.split("\\|")) {
            if (part == null) continue;
            String item = part.trim();
            if (item.isEmpty() || item.length() > 500 || item.startsWith(KEY_PREFIX)) continue;
            if (seen.add(item)) {
                out.add(item);
                if (out.size() >= MAX_ITEMS_PER_FOLDER) break;
            }
        }
        return out;
    }

    static String encodeMembers(List<String> members) {
        if (members == null || members.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        int count = 0;
        for (String raw : members) {
            if (raw == null) continue;
            String item = raw.trim();
            if (item.isEmpty() || item.length() > 500 || item.startsWith(KEY_PREFIX)) continue;
            if (!seen.add(item)) continue;
            if (sb.length() > 0) sb.append('|');
            sb.append(item);
            if (++count >= MAX_ITEMS_PER_FOLDER) break;
        }
        return sb.toString();
    }

    /**
     * Pure idempotent migration & sanitization for card preferences (used on startup and after
     * restoring backups, including legacy pre-F4 backups that contain no folder keys).
     *
     * @return true if any folder key was repaired, deduplicated, or removed.
     */
    static boolean migrateAndSanitize(SharedPreferences cardsPrefs) {
        if (cardsPrefs == null) return false;
        synchronized (FOLDER_LOCK) {
            return sanitizeLocked(cardsPrefs, null);
        }
    }

    /**
     * Removes folder members that are no longer present in {@code existingMemberIds} (e.g. uninstalled apps),
     * dissolving any folder left with fewer than {@link #MIN_VISIBLE_MEMBERS} members.
     */
    static boolean pruneMissingMembers(SharedPreferences cardsPrefs, Set<String> existingMemberIds) {
        if (cardsPrefs == null || existingMemberIds == null || existingMemberIds.isEmpty()) return false;
        synchronized (FOLDER_LOCK) {
            return sanitizeLocked(cardsPrefs, existingMemberIds);
        }
    }

    private static boolean sanitizeLocked(SharedPreferences cardsPrefs, Set<String> existingMemberIds) {
        Map<String, ?> all = cardsPrefs.getAll();
        boolean hasAnyFolderData = all.containsKey(PREF_FOLDERS);
        if (!hasAnyFolderData) {
            for (String key : all.keySet()) {
                if (key != null && key.startsWith(KEY_PREFIX)) {
                    hasAnyFolderData = true;
                    break;
                }
            }
        }
        if (!hasAnyFolderData) return false;

        LinkedHashSet<String> candidateIds = new LinkedHashSet<>();
        Object rawSet = all.get(PREF_FOLDERS);
        if (rawSet instanceof Set) {
            for (Object item : (Set<?>) rawSet) {
                if (item instanceof String && isFolderId((String) item)) {
                    candidateIds.add((String) item);
                }
            }
        }
        ArrayList<String> orphanKeys = new ArrayList<>();
        for (String key : all.keySet()) {
            if (key != null && key.startsWith(KEY_PREFIX)) {
                if (isFolderId(key)) {
                    candidateIds.add(key);
                } else {
                    orphanKeys.add(key);
                }
            }
        }

        LinkedHashSet<String> assignedMembers = new LinkedHashSet<>();
        LinkedHashSet<String> cleanIds = new LinkedHashSet<>();
        LinkedHashMap<String, String> cleanEncoded = new LinkedHashMap<>();

        for (String folderId : candidateIds) {
            if (cleanIds.size() >= MAX_FOLDERS) break;
            Object rawVal = all.get(folderId);
            String rawMembers = rawVal instanceof String ? (String) rawVal : "";
            List<String> decoded = decodeMembers(rawMembers);
            ArrayList<String> unique = new ArrayList<>();
            for (String m : decoded) {
                if (existingMemberIds != null && !existingMemberIds.contains(m)) continue;
                if (assignedMembers.add(m)) unique.add(m);
            }
            if (unique.size() < MIN_VISIBLE_MEMBERS) continue;
            cleanIds.add(folderId);
            cleanEncoded.put(folderId, encodeMembers(unique));
        }

        LinkedHashSet<String> droppedIds = new LinkedHashSet<>();
        for (String folderId : candidateIds) {
            if (!cleanIds.contains(folderId)) droppedIds.add(folderId);
        }

        boolean changed = !orphanKeys.isEmpty();
        Set<?> existingSet = rawSet instanceof Set ? (Set<?>) rawSet : null;
        if (cleanIds.isEmpty()) {
            if (all.containsKey(PREF_FOLDERS)) changed = true;
        } else if (existingSet == null || existingSet.size() != cleanIds.size() || !existingSet.containsAll(cleanIds)) {
            changed = true;
        }
        for (String key : all.keySet()) {
            if (key != null && key.startsWith(KEY_PREFIX) && !cleanEncoded.containsKey(key)) {
                changed = true;
            }
        }
        for (String dropped : droppedIds) {
            if (all.containsKey("name:" + dropped) || all.containsKey("size:" + dropped)) {
                changed = true;
            }
        }
        for (Map.Entry<String, String> entry : cleanEncoded.entrySet()) {
            Object existing = all.get(entry.getKey());
            if (!(existing instanceof String) || !entry.getValue().equals(existing)) {
                changed = true;
            }
        }
        if (!changed) return false;

        SharedPreferences.Editor edit = cardsPrefs.edit();
        for (String bad : orphanKeys) edit.remove(bad);
        for (String key : all.keySet()) {
            if (key != null && key.startsWith(KEY_PREFIX) && !cleanEncoded.containsKey(key)) {
                edit.remove(key);
            }
        }
        Object rawPinned = all.get("pinned");
        LinkedHashSet<String> pinned = null;
        boolean pinnedChanged = false;
        if (rawPinned instanceof Set) {
            pinned = new LinkedHashSet<>();
            for (Object item : (Set<?>) rawPinned) {
                if (item instanceof String) pinned.add((String) item);
            }
        }
        for (String dropped : droppedIds) {
            edit.remove("name:" + dropped);
            edit.remove("size:" + dropped);
            if (pinned != null && pinned.remove(dropped)) pinnedChanged = true;
        }
        if (pinnedChanged) {
            edit.putStringSet("pinned", pinned);
            Object rawPinOrder = all.get("pin_order");
            if (rawPinOrder instanceof String && !((String) rawPinOrder).isEmpty()) {
                StringBuilder nextOrder = new StringBuilder();
                for (String part : ((String) rawPinOrder).split("\\|")) {
                    if (part.isEmpty() || droppedIds.contains(part)) continue;
                    if (nextOrder.length() > 0) nextOrder.append('|');
                    nextOrder.append(part);
                }
                edit.putString("pin_order", nextOrder.toString());
            }
        }
        if (cleanIds.isEmpty()) {
            edit.remove(PREF_FOLDERS);
        } else {
            edit.putStringSet(PREF_FOLDERS, cleanIds);
            for (Map.Entry<String, String> entry : cleanEncoded.entrySet()) {
                edit.putString(entry.getKey(), entry.getValue());
            }
        }
        edit.apply();
        return true;
    }

    /** Returns whether moving tile can hover-merge onto target tile on the given shelf. */
    static boolean canMerge(String movingId, boolean movingIsFolder, boolean movingPinned,
                            String targetId, boolean targetIsFolder, boolean targetPinned,
                            String rowOrderKey) {
        if ("order_favorites".equals(rowOrderKey)) return false;
        if (movingPinned != targetPinned) return false;
        if (movingIsFolder) return false;
        if (movingId == null || movingId.isEmpty() || targetId == null || targetId.isEmpty()) return false;
        return !movingId.equals(targetId);
    }

    /**
     * Deterministic two-stage dwell state machine for folder creation while moving a tile:
     * 1. After an immediate swap, dwells silently for MERGE_HOLD_MS (600ms) with no merge visual.
     * 2. If still stationary with no other key at 600ms, enters merge-ready and runs a clear
     *    progress countdown for MERGE_CONFIRM_MS (800ms) before triggering the merge.
     */
    static final class HoverMergeState {
        private boolean active;
        private int targetIndex = -1;
        private int direction;
        private long startedAtMs;
        private boolean consumed;

        boolean isActive() {
            return active;
        }

        int targetIndex() {
            return targetIndex;
        }

        int direction() {
            return direction;
        }

        void start(int targetIndex, int direction, long nowMs) {
            this.active = true;
            this.targetIndex = targetIndex;
            this.direction = direction;
            this.startedAtMs = nowMs;
            this.consumed = false;
        }

        void cancel() {
            this.active = false;
            this.targetIndex = -1;
            this.direction = 0;
            this.startedAtMs = 0L;
            this.consumed = false;
        }

        boolean isDwelling(long nowMs) {
            return active && !consumed && Math.max(0L, nowMs - startedAtMs) < MERGE_HOLD_MS;
        }

        boolean isMergeReady(long nowMs) {
            return active && !consumed && Math.max(0L, nowMs - startedAtMs) >= MERGE_HOLD_MS;
        }

        long msUntilMergeReady(long nowMs) {
            if (!active || consumed) return 0L;
            return Math.max(0L, MERGE_HOLD_MS - Math.max(0L, nowMs - startedAtMs));
        }

        long msUntilMerge(long nowMs) {
            if (!active || consumed) return 0L;
            return Math.max(0L, MERGE_TOTAL_MS - Math.max(0L, nowMs - startedAtMs));
        }

        /** Merge-ready confirmation progress in [0, 1]; stays 0 during the initial 600ms silent dwell. */
        float progress(long nowMs) {
            if (!active || consumed) return 0f;
            long elapsed = Math.max(0L, nowMs - startedAtMs);
            if (elapsed < MERGE_HOLD_MS) return 0f;
            return Math.min(1f, (elapsed - MERGE_HOLD_MS) / (float) MERGE_CONFIRM_MS);
        }

        boolean isReadyToMerge(long nowMs) {
            return active && !consumed && Math.max(0L, nowMs - startedAtMs) >= MERGE_TOTAL_MS;
        }

        boolean consumeMerge(long nowMs) {
            if (!isReadyToMerge(nowMs)) return false;
            consumed = true;
            active = false;
            return true;
        }
    }

    static int columnsForCount(int count) {
        if (count <= 4) return 2;
        if (count <= 9) return 3;
        return 4;
    }

    /**
     * Computes clamped in-place overlay bounds anchored over the folder tile rect.
     *
     * @return float[6]: {left, top, right, bottom, pivotX, pivotY} where pivot is panel-local.
     */
    static float[] computeOverlayBounds(float anchorLeft, float anchorTop, float anchorRight, float anchorBottom,
                                        float panelWidth, float panelHeight,
                                        float screenWidth, float screenHeight, float margin) {
        float safeW = Math.max(1f, Math.min(panelWidth, Math.max(1f, screenWidth - margin * 2f)));
        float safeH = Math.max(1f, Math.min(panelHeight, Math.max(1f, screenHeight - margin * 2f)));
        float cx = (anchorLeft + anchorRight) * 0.5f;
        float cy = (anchorTop + anchorBottom) * 0.5f;
        float left = cx - safeW * 0.5f;
        float top = cy - safeH * 0.5f;
        float maxLeft = Math.max(margin, screenWidth - margin - safeW);
        float maxTop = Math.max(margin, screenHeight - margin - safeH);
        left = Math.max(margin, Math.min(maxLeft, left));
        top = Math.max(margin, Math.min(maxTop, top));
        float pivotX = Math.max(0f, Math.min(safeW, cx - left));
        float pivotY = Math.max(0f, Math.min(safeH, cy - top));
        return new float[]{left, top, left + safeW, top + safeH, pivotX, pivotY};
    }

    static int leftNeighbor(int index, int columns) {
        return (columns > 0 && index % columns > 0) ? index - 1 : -1;
    }

    static int rightNeighbor(int index, int count, int columns) {
        return (columns > 0 && index % columns < columns - 1 && index + 1 < count) ? index + 1 : -1;
    }

    static int upNeighbor(int index, int columns) {
        return (columns > 0 && index >= columns) ? index - columns : -1;
    }

    static int downNeighbor(int index, int count, int columns) {
        if (columns <= 0) return -1;
        int next = index + columns;
        if (next < count) return next;
        int rowStart = (index / columns) * columns;
        int nextRowStart = rowStart + columns;
        return nextRowStart < count ? count - 1 : -1;
    }
}
