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
    static final int MAX_FOLDERS = 40;
    static final int MAX_ITEMS_PER_FOLDER = 36;
    static final int MIN_VISIBLE_MEMBERS = 2;
    /** Device-local preferences storing consecutive missing-member counts (excluded from BackupStore). */
    static final String MISSING_STATE_PREFS = "folder_missing_state";
    static final String MISSING_COUNT_PREFIX = "miss:";
    static final String MISSING_TIME_PREFIX = "miss_at:";
    static final String MISSING_BOOT_PREFIX = "miss_boot:";
    static final String MEMBER_VOLUME_PREFIX = "vol:";
    static final int MISSING_PRUNE_THRESHOLD = 3;
    /** Minimum monotonic elapsed interval (10 min) between two missing counts within the same boot. */
    static final long MISSING_COUNT_MIN_INTERVAL_MS = 10L * 60_000L;
    static final String MEDIA_MOUNTED = "mounted";
    static final String MEDIA_MOUNTED_READ_ONLY = "mounted_ro";
    /** Shared monitor serializing all folder reads/writes across AppCatalog, CardMover, CardStore, and BackupStore. */
    static final Object FOLDER_LOCK = new Object();

    interface MemberVolumeProbe {
        /** Returns true iff the member app's storage volume is mounted (or it resides on internal storage). */
        boolean isMemberVolumeMounted(String memberId, String rememberedVolumeUuid);
    }

    private FolderModel() {}

    static boolean shouldDisplayAsFolder(int visibleMemberCount) {
        return visibleMemberCount >= MIN_VISIBLE_MEMBERS;
    }

    static boolean isExternalStorageMounted(String externalStorageState) {
        return MEDIA_MOUNTED.equals(externalStorageState);
    }

    static boolean isVolumeStateMounted(String state) {
        return MEDIA_MOUNTED.equals(state) || MEDIA_MOUNTED_READ_ONLY.equals(state);
    }

    /**
     * Pure storage-volume mount decision for a folder member app:
     * <ul>
     *   <li>Primary storage must be mounted.</li>
     *   <li>Apps on internal/default storage ({@code volumeUuid} empty or equal to {@code defaultStorageUuid})
     *       follow primary storage mount state unless a non-empty {@code directVolumeState} says otherwise.</li>
     *   <li>Apps on a non-default volume ({@code ApplicationInfo.storageUuid} or removable volume UUID)
     *       require either a mounted {@code directVolumeState} or membership in {@code mountedVolumeUuids}.</li>
     * </ul>
     */
    static boolean isMemberVolumeMounted(String volumeUuid,
                                         String defaultStorageUuid,
                                         boolean primaryStorageMounted,
                                         String directVolumeState,
                                         Set<String> mountedVolumeUuids) {
        if (!primaryStorageMounted) return false;
        if (volumeUuid == null || volumeUuid.trim().isEmpty()) {
            if (directVolumeState != null && !directVolumeState.isEmpty()) {
                return isVolumeStateMounted(directVolumeState);
            }
            return true;
        }
        String trimmed = volumeUuid.trim();
        if (defaultStorageUuid != null && trimmed.equalsIgnoreCase(defaultStorageUuid.trim())) {
            return true;
        }
        if (directVolumeState != null && !directVolumeState.isEmpty()) {
            return isVolumeStateMounted(directVolumeState);
        }
        if (mountedVolumeUuids == null || mountedVolumeUuids.isEmpty()) {
            return false;
        }
        for (String mounted : mountedVolumeUuids) {
            if (mounted != null && trimmed.equalsIgnoreCase(mounted.trim())) {
                return true;
            }
        }
        return false;
    }

    /** Returns true iff bootRoundKey changed or monotonic elapsedRealtime regressed (indicating a cold reboot). */
    static boolean hasCrossedColdBoot(long prevElapsedMs, String prevBootKey,
                                      long nowElapsedMs, String currentBootKey) {
        if (prevBootKey != null && !prevBootKey.isEmpty()
                && currentBootKey != null && !currentBootKey.isEmpty()
                && !prevBootKey.equals(currentBootKey)) {
            return true;
        }
        return prevElapsedMs >= 0L && nowElapsedMs >= 0L && nowElapsedMs < prevElapsedMs;
    }

    /**
     * Two consecutive missing counts only advance when either at least {@link #MISSING_COUNT_MIN_INTERVAL_MS}
     * (10 minutes) has elapsed since the previous count OR a cold boot has occurred between them.
     */
    static boolean canIncrementMissingCount(int prevCount, long prevElapsedMs, String prevBootKey,
                                            long nowElapsedMs, String currentBootKey) {
        if (prevCount <= 0) return true;
        if (hasCrossedColdBoot(prevElapsedMs, prevBootKey, nowElapsedMs, currentBootKey)) {
            return true;
        }
        if (prevElapsedMs < 0L || nowElapsedMs < 0L) {
            return false;
        }
        return (nowElapsedMs - prevElapsedMs) >= MISSING_COUNT_MIN_INTERVAL_MS;
    }

    /** Returns true for TV input source IDs (TvInputInfo IDs with '/' or oem_input: IDs with ':'). */
    static boolean isInputMemberId(String memberId) {
        return memberId != null && (memberId.indexOf('/') >= 0 || memberId.indexOf(':') >= 0);
    }

    static int missingCount(SharedPreferences missingPrefs, String memberId) {
        if (missingPrefs == null || memberId == null || memberId.isEmpty()) return 0;
        return Math.max(0, missingPrefs.getInt(MISSING_COUNT_PREFIX + memberId, 0));
    }

    static String rememberedMemberVolume(SharedPreferences missingPrefs, String memberId) {
        if (missingPrefs == null || memberId == null || memberId.isEmpty()) return "";
        String val = missingPrefs.getString(MEMBER_VOLUME_PREFIX + memberId, "");
        return val == null ? "" : val;
    }

    static void clearMissingCount(SharedPreferences missingPrefs, String memberId) {
        if (missingPrefs == null || memberId == null || memberId.isEmpty()) return;
        synchronized (FOLDER_LOCK) {
            String missKey = MISSING_COUNT_PREFIX + memberId;
            String timeKey = MISSING_TIME_PREFIX + memberId;
            String bootKey = MISSING_BOOT_PREFIX + memberId;
            String volKey = MEMBER_VOLUME_PREFIX + memberId;
            if (missingPrefs.contains(missKey) || missingPrefs.contains(timeKey)
                    || missingPrefs.contains(bootKey) || missingPrefs.contains(volKey)) {
                missingPrefs.edit()
                        .remove(missKey)
                        .remove(timeKey)
                        .remove(bootKey)
                        .remove(volKey)
                        .apply();
            }
        }
    }

    static void clearMissingCounts(SharedPreferences missingPrefs) {
        if (missingPrefs == null) return;
        synchronized (FOLDER_LOCK) {
            if (!missingPrefs.getAll().isEmpty()) {
                missingPrefs.edit().clear().apply();
            }
        }
    }

    static List<String> readPinOrder(SharedPreferences cardsPrefs) {
        if (cardsPrefs == null) return new ArrayList<>();
        synchronized (FOLDER_LOCK) {
            return decodePinOrder(cardsPrefs.getString("pin_order", ""));
        }
    }

    static void pinFirst(SharedPreferences cardsPrefs, String id) {
        if (cardsPrefs == null || id == null || id.isEmpty()) return;
        synchronized (FOLDER_LOCK) {
            LinkedHashSet<String> pinned = new LinkedHashSet<>(cardsPrefs.getStringSet("pinned", Collections.emptySet()));
            pinned.add(id);
            List<String> order = decodePinOrder(cardsPrefs.getString("pin_order", ""));
            order.remove(id);
            order.add(0, id);
            cardsPrefs.edit()
                    .putStringSet("pinned", pinned)
                    .putString("pin_order", joinPinOrder(order))
                    .apply();
        }
    }

    static void unpin(SharedPreferences cardsPrefs, String id) {
        if (cardsPrefs == null || id == null || id.isEmpty()) return;
        synchronized (FOLDER_LOCK) {
            LinkedHashSet<String> pinned = new LinkedHashSet<>(cardsPrefs.getStringSet("pinned", Collections.emptySet()));
            pinned.remove(id);
            List<String> order = decodePinOrder(cardsPrefs.getString("pin_order", ""));
            order.remove(id);
            cardsPrefs.edit()
                    .putStringSet("pinned", pinned)
                    .putString("pin_order", joinPinOrder(order))
                    .apply();
        }
    }

    static void syncPinOrder(SharedPreferences cardsPrefs, List<String> orderedIds) {
        if (cardsPrefs == null) return;
        synchronized (FOLDER_LOCK) {
            LinkedHashSet<String> pinned = new LinkedHashSet<>(cardsPrefs.getStringSet("pinned", Collections.emptySet()));
            ArrayList<String> next = new ArrayList<>();
            if (orderedIds != null) {
                for (String id : orderedIds) {
                    if (id != null && pinned.contains(id) && !next.contains(id)) next.add(id);
                }
            }
            for (String existing : decodePinOrder(cardsPrefs.getString("pin_order", ""))) {
                if (pinned.contains(existing) && !next.contains(existing)) next.add(existing);
            }
            cardsPrefs.edit().putString("pin_order", joinPinOrder(next)).apply();
        }
    }

    private static List<String> decodePinOrder(String raw) {
        ArrayList<String> out = new ArrayList<>();
        if (raw != null && !raw.isEmpty()) {
            for (String item : raw.split("\\|")) {
                if (!item.isEmpty() && !out.contains(item)) out.add(item);
            }
        }
        return out;
    }

    private static String joinPinOrder(List<String> list) {
        StringBuilder out = new StringBuilder();
        for (String item : list) {
            if (item == null || item.isEmpty()) continue;
            if (out.length() > 0) out.append('|');
            out.append(item);
        }
        return out.toString();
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
     * Guards folder member pruning against transient boot/storage/input glitches:
     * <ul>
     *   <li>Skips the entire pruning round when primary external storage is not {@code mounted}.</li>
     *   <li>Counts an app member as missing only when {@code appDiscoverySucceeded} is true AND
     *       the member app's own storage volume ({@code ApplicationInfo.storageUuid} / {@code StorageManager})
     *       is mounted.</li>
     *   <li>Counts an input source member as missing only when {@code tvInputListNonEmpty} is true.</li>
     *   <li>Requires at least {@link #MISSING_COUNT_MIN_INTERVAL_MS} (10 minutes) or a cold boot
     *       between two consecutive missing counts, deleting a member only after
     *       {@link #MISSING_PRUNE_THRESHOLD} (3) confirmed counts.</li>
     *   <li>Stores all counters, timestamps, boot keys, and remembered volume UUIDs in device-local
     *       {@code missingPrefs} (excluded from backup); temporarily missing members remain intact
     *       and reset to 0 as soon as they reappear.</li>
     * </ul>
     */
    static boolean pruneMissingMembers(SharedPreferences cardsPrefs,
                                       SharedPreferences missingPrefs,
                                       Set<String> existingMemberIds,
                                       boolean externalStorageMounted,
                                       boolean appDiscoverySucceeded,
                                       boolean tvInputListNonEmpty,
                                       long nowElapsedMs,
                                       String bootRoundKey,
                                       Map<String, String> presentMemberVolumeUuids,
                                       MemberVolumeProbe memberVolumeProbe) {
        if (cardsPrefs == null) return false;
        synchronized (FOLDER_LOCK) {
            boolean repaired = sanitizeLocked(cardsPrefs, null);
            if (!externalStorageMounted) {
                return repaired;
            }
            Map<String, ?> allCards = cardsPrefs.getAll();
            LinkedHashSet<String> trackedMembers = new LinkedHashSet<>();
            Object rawFolders = allCards.get(PREF_FOLDERS);
            if (rawFolders instanceof Set) {
                for (Object item : (Set<?>) rawFolders) {
                    if (item instanceof String && isFolderId((String) item)) {
                        Object rawVal = allCards.get(item);
                        if (rawVal instanceof String) {
                            trackedMembers.addAll(decodeMembers((String) rawVal));
                        }
                    }
                }
            }
            if (trackedMembers.isEmpty()) {
                clearMissingCounts(missingPrefs);
                return repaired;
            }

            Set<String> present = existingMemberIds == null ? Collections.emptySet() : existingMemberIds;
            HashSet<String> toPrune = new HashSet<>();
            SharedPreferences.Editor missEdit = missingPrefs == null ? null : missingPrefs.edit();
            boolean missChanged = false;
            String safeBoot = bootRoundKey == null ? "" : bootRoundKey;

            if (missingPrefs != null && missEdit != null) {
                for (String key : missingPrefs.getAll().keySet()) {
                    if (key == null) continue;
                    String id = extractTrackedMemberKeyId(key);
                    if (id != null && !trackedMembers.contains(id)) {
                        missEdit.remove(key);
                        missChanged = true;
                    }
                }
            }

            for (String memberId : trackedMembers) {
                String missKey = MISSING_COUNT_PREFIX + memberId;
                String timeKey = MISSING_TIME_PREFIX + memberId;
                String bootKey = MISSING_BOOT_PREFIX + memberId;
                String volKey = MEMBER_VOLUME_PREFIX + memberId;
                int prevCount = missingPrefs == null ? 0 : Math.max(0, missingPrefs.getInt(missKey, 0));
                if (present.contains(memberId)) {
                    if (missingPrefs != null && missEdit != null) {
                        if (prevCount != 0 || missingPrefs.contains(missKey)
                                || missingPrefs.contains(timeKey) || missingPrefs.contains(bootKey)) {
                            missEdit.remove(missKey).remove(timeKey).remove(bootKey);
                            missChanged = true;
                        }
                        if (presentMemberVolumeUuids != null && presentMemberVolumeUuids.containsKey(memberId)) {
                            String volUuid = presentMemberVolumeUuids.get(memberId);
                            String existingVol = missingPrefs.getString(volKey, "");
                            if (volUuid != null && !volUuid.isEmpty()) {
                                if (!volUuid.equals(existingVol)) {
                                    missEdit.putString(volKey, volUuid);
                                    missChanged = true;
                                }
                            } else if (missingPrefs.contains(volKey)) {
                                missEdit.remove(volKey);
                                missChanged = true;
                            }
                        }
                    }
                    continue;
                }
                boolean isInput = isInputMemberId(memberId);
                boolean canCountMissing = isInput ? tvInputListNonEmpty : appDiscoverySucceeded;
                if (!canCountMissing || missingPrefs == null || missEdit == null) {
                    continue;
                }
                if (!isInput && memberVolumeProbe != null) {
                    String rememberedVol = missingPrefs.getString(volKey, "");
                    if (!memberVolumeProbe.isMemberVolumeMounted(memberId, rememberedVol)) {
                        continue;
                    }
                }
                boolean hasPrevTime = missingPrefs.contains(timeKey);
                long prevElapsed = hasPrevTime ? missingPrefs.getLong(timeKey, -1L) : -1L;
                String prevBoot = missingPrefs.getString(bootKey, "");
                if (prevCount > 0 && !hasPrevTime && (prevBoot == null || prevBoot.isEmpty())) {
                    // Legacy pre-0.25.3 count without timestamp/boot marker: anchor it now without advancing.
                    missEdit.putLong(timeKey, nowElapsedMs);
                    missEdit.putString(bootKey, safeBoot);
                    missChanged = true;
                    continue;
                }
                if (!canIncrementMissingCount(prevCount, prevElapsed, prevBoot, nowElapsedMs, safeBoot)) {
                    continue;
                }
                int nextCount = prevCount + 1;
                if (nextCount >= MISSING_PRUNE_THRESHOLD) {
                    toPrune.add(memberId);
                    missEdit.remove(missKey).remove(timeKey).remove(bootKey).remove(volKey);
                    missChanged = true;
                } else {
                    missEdit.putInt(missKey, nextCount);
                    missEdit.putLong(timeKey, nowElapsedMs);
                    missEdit.putString(bootKey, safeBoot);
                    missChanged = true;
                }
            }

            if (missChanged && missEdit != null) {
                missEdit.apply();
            }
            if (toPrune.isEmpty()) {
                return repaired;
            }
            boolean pruned = sanitizeLocked(cardsPrefs, toPrune);
            return repaired || pruned;
        }
    }

    private static String extractTrackedMemberKeyId(String key) {
        if (key.startsWith(MISSING_COUNT_PREFIX)) return key.substring(MISSING_COUNT_PREFIX.length());
        if (key.startsWith(MISSING_TIME_PREFIX)) return key.substring(MISSING_TIME_PREFIX.length());
        if (key.startsWith(MISSING_BOOT_PREFIX)) return key.substring(MISSING_BOOT_PREFIX.length());
        if (key.startsWith(MEMBER_VOLUME_PREFIX)) return key.substring(MEMBER_VOLUME_PREFIX.length());
        return null;
    }

    private static boolean sanitizeLocked(SharedPreferences cardsPrefs, Set<String> membersToRemove) {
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
                if (membersToRemove != null && membersToRemove.contains(m)) continue;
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
        if ("order_favorites".equals(rowOrderKey)
                || (rowOrderKey != null && rowOrderKey.startsWith("order_group:"))) return false;
        if (movingPinned != targetPinned) return false;
        if (movingIsFolder) return false;
        if (movingId == null || movingId.isEmpty() || targetId == null || targetId.isEmpty()) return false;
        return !movingId.equals(targetId);
    }

    /**
     * Deterministic dwell-to-merge-ready state machine for folder creation while moving a tile:
     * 1. After an immediate swap, dwells silently for MERGE_HOLD_MS (600ms) with no merge visual.
     * 2. If still stationary with no other key at 600ms, enters merge-ready and displays the ready
     *    ring/hint indefinitely without ever auto-merging.
     * 3. Only an explicit confirm key press executes the merge; direction keys cancel and keep
     *    moving; BACK cancels merge-ready while staying in move mode.
     */
    static final class HoverMergeState {
        private boolean active;
        private int targetIndex = -1;
        private int direction;
        private long startedAtMs;
        private boolean confirmed;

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
            this.confirmed = false;
        }

        void cancel() {
            this.active = false;
            this.targetIndex = -1;
            this.direction = 0;
            this.startedAtMs = 0L;
            this.confirmed = false;
        }

        boolean isDwelling(long nowMs) {
            return active && !confirmed && Math.max(0L, nowMs - startedAtMs) < MERGE_HOLD_MS;
        }

        boolean isMergeReady(long nowMs) {
            return active && !confirmed && Math.max(0L, nowMs - startedAtMs) >= MERGE_HOLD_MS;
        }

        long msUntilMergeReady(long nowMs) {
            if (!active || confirmed) return 0L;
            return Math.max(0L, MERGE_HOLD_MS - Math.max(0L, nowMs - startedAtMs));
        }

        /** Ring progress in [0, 1]: 0 during silent 600ms dwell, full 1 once merge-ready. */
        float progress(long nowMs) {
            return isMergeReady(nowMs) ? 1f : 0f;
        }

        /** Never auto-merges: only an explicit user confirm press while merge-ready triggers merge once. */
        boolean confirmMerge(long nowMs) {
            if (!isMergeReady(nowMs)) return false;
            confirmed = true;
            active = false;
            return true;
        }

        /** Exits merge-ready on BACK without cancelling the overall card move; returns true if merge-ready was active. */
        boolean cancelMergeReady(long nowMs) {
            if (!isMergeReady(nowMs)) return false;
            cancel();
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
