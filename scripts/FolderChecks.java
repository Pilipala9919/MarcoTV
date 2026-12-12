// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import java.util.*;

/** Host-side offline checks for F4 Home Folders: 600ms hover-merge, CardStore backup allowlist, old-backup migration, and overlay layout. */
public final class FolderChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    private static final class MemoryPrefs implements SharedPreferences {
        final HashMap<String, Object> data = new HashMap<>();

        @Override public synchronized Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public synchronized String getString(String k, String d) { Object v = data.get(k); return v instanceof String ? (String) v : d; }
        @Override @SuppressWarnings("unchecked") public synchronized Set<String> getStringSet(String k, Set<String> d) { Object v = data.get(k); return v instanceof Set ? new LinkedHashSet<>((Set<String>) v) : d; }
        @Override public synchronized int getInt(String k, int d) { Object v = data.get(k); return v instanceof Integer ? (Integer) v : d; }
        @Override public synchronized long getLong(String k, long d) { Object v = data.get(k); return v instanceof Long ? (Long) v : d; }
        @Override public synchronized float getFloat(String k, float d) { Object v = data.get(k); return v instanceof Float ? (Float) v : d; }
        @Override public synchronized boolean getBoolean(String k, boolean d) { Object v = data.get(k); return v instanceof Boolean ? (Boolean) v : d; }
        @Override public synchronized boolean contains(String k) { return data.containsKey(k); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public Editor edit() {
            return new Editor() {
                final HashMap<String, Object> pending = new HashMap<>();
                final HashSet<String> removals = new HashSet<>();
                boolean cleared;

                @Override public Editor putString(String k, String v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putStringSet(String k, Set<String> v) { pending.put(k, v == null ? null : new LinkedHashSet<>(v)); removals.remove(k); return this; }
                @Override public Editor putInt(String k, int v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putLong(String k, long v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putFloat(String k, float v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor putBoolean(String k, boolean v) { pending.put(k, v); removals.remove(k); return this; }
                @Override public Editor remove(String k) { removals.add(k); pending.remove(k); return this; }
                @Override public Editor clear() { cleared = true; pending.clear(); removals.clear(); return this; }
                @Override public boolean commit() { apply(); return true; }
                @Override public void apply() {
                    synchronized (MemoryPrefs.this) {
                        if (cleared) data.clear();
                        for (String k : removals) data.remove(k);
                        data.putAll(pending);
                    }
                }
            };
        }
    }

    public static void main(String[] args) {
        // 1. Dwell (600ms silent) -> manual-confirm merge-ready state machine (NEVER auto-merges)
        FolderModel.HoverMergeState hover = new FolderModel.HoverMergeState();
        check("hover_merge_starts_inactive",
                !hover.isActive() && !hover.isDwelling(1000L) && !hover.isMergeReady(1000L) && hover.progress(1000L) == 0f);
        hover.start(2, 1, 1000L);
        check("hover_merge_stays_silent_during_600ms_dwell",
                hover.isActive()
                        && hover.targetIndex() == 2
                        && hover.direction() == 1
                        && hover.isDwelling(1000L)
                        && hover.isDwelling(1599L)
                        && !hover.isMergeReady(1599L)
                        && hover.progress(1000L) == 0f
                        && hover.progress(1599L) == 0f
                        && !hover.confirmMerge(1599L)
                        && !hover.cancelMergeReady(1599L));
        check("hover_merge_enters_merge_ready_at_600ms_and_never_auto_merges",
                !hover.isDwelling(1600L)
                        && hover.isMergeReady(1600L)
                        && Math.abs(hover.progress(1600L) - 1f) < 0.001f
                        // Dwelling indefinitely without pressing OK must NEVER auto-merge or deactivate
                        && hover.isActive()
                        && hover.isMergeReady(2400L)
                        && hover.isMergeReady(10_000L)
                        && hover.isMergeReady(600_000L)
                        && Math.abs(hover.progress(600_000L) - 1f) < 0.001f
                        && hover.targetIndex() == 2);
        check("hover_merge_triggers_only_on_explicit_confirm_and_once",
                hover.confirmMerge(600_000L)
                        && !hover.isActive()
                        && !hover.isMergeReady(600_001L)
                        && !hover.confirmMerge(600_001L));

        hover.start(1, -1, 3000L);
        check("back_cancels_merge_ready_only_after_600ms",
                !hover.cancelMergeReady(3599L)
                        && hover.isActive()
                        && hover.cancelMergeReady(3600L)
                        && !hover.isActive()
                        && !hover.isMergeReady(5000L)
                        && !hover.confirmMerge(5000L));

        hover.start(1, -1, 6000L);
        hover.cancel();
        check("hover_cancel_during_dwell_prevents_merge_ready",
                !hover.isActive() && !hover.isMergeReady(10_000L) && !hover.confirmMerge(10_000L));

        // 2. Merge eligibility rules
        check("merge_rules_allow_cards_and_adding_to_folder_but_forbid_nesting_or_favorites",
                FolderModel.canMerge("com.a", false, false, "com.b", false, false, "order_tv")
                        && FolderModel.canMerge("com.a", false, false, "folder:f1", true, false, "order_tv")
                        && !FolderModel.canMerge("folder:f1", true, false, "com.b", false, false, "order_tv")
                        && !FolderModel.canMerge("folder:f1", true, false, "folder:f2", true, false, "order_tv")
                        && !FolderModel.canMerge("com.a", false, true, "com.b", false, false, "order_tv")
                        && !FolderModel.canMerge("com.a", false, false, "com.b", false, false, "order_favorites")
                        && !FolderModel.canMerge("com.a", false, false, "com.a", false, false, "order_tv"));

        // 3. Encoding/decoding strips duplicates and nested folder IDs
        List<String> decoded = FolderModel.decodeMembers("com.a|com.b|com.a|folder:bad||com.c");
        check("decode_strips_duplicates_empty_and_nested_folders",
                decoded.equals(Arrays.asList("com.a", "com.b", "com.c"))
                        && "com.a|com.b|com.c".equals(FolderModel.encodeMembers(decoded)));

        // 4. Backup allowlist & validation
        check("backup_allowlist_covers_folders_members_and_names",
                SettingsCatalog.allowed("cards", FolderModel.PREF_FOLDERS)
                        && "set".equals(SettingsCatalog.expectedType("cards", FolderModel.PREF_FOLDERS))
                        && SettingsCatalog.allowed("cards", "folder:tv_1")
                        && "s".equals(SettingsCatalog.expectedType("cards", "folder:tv_1"))
                        && SettingsCatalog.allowed("cards", "name:folder:tv_1")
                        && "s".equals(SettingsCatalog.expectedType("cards", "name:folder:tv_1"))
                        && !SettingsCatalog.allowed("cards", "folder:invalid/path")
                        && !SettingsCatalog.validFolderMembers("com.a|folder:inner")
                        && !SettingsCatalog.validFolderMembers("com.a|com.a")
                        && SettingsCatalog.validFolderMembers("com.a|com.b"));

        // 5. Legacy pre-F4 backup restore & migration check
        MemoryPrefs deviceCards = new MemoryPrefs();
        deviceCards.edit()
                .putStringSet("favorites", new LinkedHashSet<>(Arrays.asList("com.old")))
                .putStringSet(FolderModel.PREF_FOLDERS, new LinkedHashSet<>(Arrays.asList("folder:cur_1")))
                .putString("folder:cur_1", "com.x|com.y")
                .putString("name:folder:cur_1", "影音")
                .apply();
        // Simulate BackupStore.apply() clearing allowlisted card keys before applying a pre-F4 backup (no folders keys)
        SharedPreferences.Editor restoreEdit = deviceCards.edit();
        for (String existingKey : new ArrayList<>(deviceCards.getAll().keySet())) {
            if (SettingsCatalog.allowed("cards", existingKey)) restoreEdit.remove(existingKey);
        }
        restoreEdit.putStringSet("favorites", new LinkedHashSet<>(Arrays.asList("com.legacy.a")))
                .putString("name:com.legacy.a", "老应用")
                .apply();
        boolean legacyMutated = FolderModel.migrateAndSanitize(deviceCards);
        check("legacy_backup_without_folders_restores_cleanly_and_clears_stale_folders",
                !legacyMutated
                        && !deviceCards.contains(FolderModel.PREF_FOLDERS)
                        && !deviceCards.contains("folder:cur_1")
                        && !deviceCards.contains("name:folder:cur_1")
                        && deviceCards.getStringSet("favorites", Collections.emptySet()).contains("com.legacy.a")
                        && "老应用".equals(deviceCards.getString("name:com.legacy.a", "")));

        // 6. Orphan, duplicate-member, <2-member, and invalid-folder migration repair is idempotent
        MemoryPrefs messy = new MemoryPrefs();
        messy.edit()
                .putStringSet(FolderModel.PREF_FOLDERS, new LinkedHashSet<>(Arrays.asList("folder:a", "folder:missing", "folder:BAD!")))
                .putString("folder:a", "com.one|com.two|folder:nested")
                .putString("folder:orphan_single", "com.two|com.three")
                .putString("name:folder:orphan_single", "单成员应解散")
                .putString("folder:orphan_valid", "com.two|com.four|com.five")
                .putString("folder:empty", "folder:nested")
                .putString("folder:../bad", "com.six")
                .apply();
        boolean repaired = FolderModel.migrateAndSanitize(messy);
        boolean secondPass = FolderModel.migrateAndSanitize(messy);
        Set<String> cleanIds = messy.getStringSet(FolderModel.PREF_FOLDERS, Collections.emptySet());
        check("migration_repairs_orphans_duplicates_and_dissolves_sub2_idempotently",
                repaired
                        && !secondPass
                        && cleanIds.equals(new LinkedHashSet<>(Arrays.asList("folder:a", "folder:orphan_valid")))
                        && "com.one|com.two".equals(messy.getString("folder:a", ""))
                        && "com.four|com.five".equals(messy.getString("folder:orphan_valid", ""))
                        && !messy.contains("folder:orphan_single")
                        && !messy.contains("name:folder:orphan_single")
                        && !messy.contains("folder:empty")
                        && !messy.contains("folder:../bad"));

        // 6b. Visible member < 2 display rule + pruning uninstalled members
        check("folders_require_at_least_two_visible_members",
                !FolderModel.shouldDisplayAsFolder(0)
                        && !FolderModel.shouldDisplayAsFolder(1)
                        && FolderModel.shouldDisplayAsFolder(2)
                        && FolderModel.shouldDisplayAsFolder(5));

        // 6c. Guarded member pruning: SD unmounted skip, empty TvInputManager skip, 3 consecutive missing threshold, local-only counts
        check("missing_count_prefs_excluded_from_backup_allowlist",
                !SettingsCatalog.allowed(FolderModel.MISSING_STATE_PREFS, "miss:com.a")
                        && !SettingsCatalog.allowed("cards", "miss:com.a")
                        && FolderModel.isExternalStorageMounted("mounted")
                        && !FolderModel.isExternalStorageMounted("unmounted")
                        && !FolderModel.isExternalStorageMounted("removed")
                        && !FolderModel.isExternalStorageMounted(null)
                        && FolderModel.isInputMemberId("com.mediatek.tvinput/.hdmi.HDMIInputService/HW5")
                        && FolderModel.isInputMemberId("oem_input:xiaomi:com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.MainActivity")
                        && !FolderModel.isInputMemberId("com.netflix.ninja"));

        // 6d. Boot scenario: TvInputManager returns empty list -> input members never counted or pruned
        MemoryPrefs bootInputCards = new MemoryPrefs();
        MemoryPrefs bootInputMissing = new MemoryPrefs();
        String hdmi1 = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW5";
        String hdmi2 = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW6";
        bootInputCards.edit()
                .putStringSet(FolderModel.PREF_FOLDERS, new LinkedHashSet<>(Arrays.asList("folder:inputs")))
                .putString("folder:inputs", hdmi1 + "|" + hdmi2)
                .apply();
        Set<String> appsOnly = new LinkedHashSet<>(Arrays.asList("com.a", "com.b"));
        boolean bootPruned = false;
        for (int round = 0; round < 5; round++) {
            bootPruned |= FolderModel.pruneMissingMembers(bootInputCards, bootInputMissing, appsOnly, true, true, false);
        }
        check("empty_tv_input_list_at_boot_never_counts_or_prunes_input_members",
                !bootPruned
                        && (hdmi1 + "|" + hdmi2).equals(bootInputCards.getString("folder:inputs", ""))
                        && FolderModel.missingCount(bootInputMissing, hdmi1) == 0
                        && FolderModel.missingCount(bootInputMissing, hdmi2) == 0);

        // Once TvInputManager returns non-empty list with only hdmi1 present, hdmi2 counts 1 -> 2 -> 3 and dissolves on 3rd
        Set<String> appsAndHdmi1 = new LinkedHashSet<>(Arrays.asList("com.a", "com.b", hdmi1));
        boolean inp1 = FolderModel.pruneMissingMembers(bootInputCards, bootInputMissing, appsAndHdmi1, true, true, true);
        boolean inp2 = FolderModel.pruneMissingMembers(bootInputCards, bootInputMissing, appsAndHdmi1, true, true, true);
        boolean inpStillKeptAfter2 = (hdmi1 + "|" + hdmi2).equals(bootInputCards.getString("folder:inputs", ""))
                && FolderModel.missingCount(bootInputMissing, hdmi2) == 2;
        boolean inp3 = FolderModel.pruneMissingMembers(bootInputCards, bootInputMissing, appsAndHdmi1, true, true, true);
        check("non_empty_tv_input_list_prunes_missing_input_only_on_third_consecutive_load",
                !inp1 && !inp2 && inpStillKeptAfter2
                        && inp3
                        && !bootInputCards.contains("folder:inputs")
                        && FolderModel.missingCount(bootInputMissing, hdmi2) == 0);

        // 6e. SD card unmounted (external storage != MOUNTED) skips entire pruning round without incrementing counts
        MemoryPrefs sdCards = new MemoryPrefs();
        MemoryPrefs sdMissing = new MemoryPrefs();
        sdCards.edit()
                .putStringSet(FolderModel.PREF_FOLDERS, new LinkedHashSet<>(Arrays.asList("folder:sd")))
                .putString("folder:sd", "com.a|com.sd.app")
                .apply();
        // Pre-miss twice while mounted, then unmount SD card -> must NOT delete or advance on 3rd/4th unmounted rounds
        Set<String> withoutSdApp = new LinkedHashSet<>(Arrays.asList("com.a"));
        FolderModel.pruneMissingMembers(sdCards, sdMissing, withoutSdApp, true, true, true);
        FolderModel.pruneMissingMembers(sdCards, sdMissing, withoutSdApp, true, true, true);
        boolean unmountedRound1 = FolderModel.pruneMissingMembers(sdCards, sdMissing, withoutSdApp, false, true, true);
        boolean unmountedRound2 = FolderModel.pruneMissingMembers(sdCards, sdMissing, withoutSdApp, false, true, true);
        check("sd_card_unmounted_skips_entire_pruning_round_and_preserves_data",
                !unmountedRound1 && !unmountedRound2
                        && "com.a|com.sd.app".equals(sdCards.getString("folder:sd", ""))
                        && FolderModel.missingCount(sdMissing, "com.sd.app") == 2);

        // App discovery failed must also not count or prune app members
        boolean discoveryFailedRound = FolderModel.pruneMissingMembers(sdCards, sdMissing, withoutSdApp, true, false, true);
        check("failed_app_discovery_does_not_count_or_prune_app_members",
                !discoveryFailedRound
                        && "com.a|com.sd.app".equals(sdCards.getString("folder:sd", ""))
                        && FolderModel.missingCount(sdMissing, "com.sd.app") == 2);

        // When SD mounts and app reappears, missing count resets to 0 and data remains intact
        Set<String> withSdApp = new LinkedHashSet<>(Arrays.asList("com.a", "com.sd.app"));
        boolean reappearedRound = FolderModel.pruneMissingMembers(sdCards, sdMissing, withSdApp, true, true, true);
        check("reappearing_member_resets_missing_count_to_zero",
                !reappearedRound
                        && "com.a|com.sd.app".equals(sdCards.getString("folder:sd", ""))
                        && FolderModel.missingCount(sdMissing, "com.sd.app") == 0);

        // 6f. App member deleted only on 3rd consecutive missing load; single-leftover folder dissolved cleanly
        MemoryPrefs prunePrefs = new MemoryPrefs();
        MemoryPrefs pruneMissing = new MemoryPrefs();
        prunePrefs.edit()
                .putStringSet(FolderModel.PREF_FOLDERS, new LinkedHashSet<>(Arrays.asList("folder:keep", "folder:dissolve")))
                .putString("folder:keep", "com.a|com.b|com.gone1")
                .putString("folder:dissolve", "com.c|com.gone2")
                .putString("name:folder:dissolve", "即将解散")
                .putStringSet("pinned", new LinkedHashSet<>(Arrays.asList("folder:dissolve", "com.a")))
                .putString("pin_order", "folder:dissolve|com.a")
                .apply();
        Set<String> installed = new LinkedHashSet<>(Arrays.asList("com.a", "com.b", "com.c"));
        boolean miss1 = FolderModel.pruneMissingMembers(prunePrefs, pruneMissing, installed, true, true, false);
        boolean keptAfter1 = "com.a|com.b|com.gone1".equals(prunePrefs.getString("folder:keep", ""))
                && "com.c|com.gone2".equals(prunePrefs.getString("folder:dissolve", ""))
                && FolderModel.missingCount(pruneMissing, "com.gone1") == 1
                && FolderModel.missingCount(pruneMissing, "com.gone2") == 1;
        boolean miss2 = FolderModel.pruneMissingMembers(prunePrefs, pruneMissing, installed, true, true, false);
        boolean keptAfter2 = "com.a|com.b|com.gone1".equals(prunePrefs.getString("folder:keep", ""))
                && "com.c|com.gone2".equals(prunePrefs.getString("folder:dissolve", ""))
                && FolderModel.missingCount(pruneMissing, "com.gone1") == 2
                && FolderModel.missingCount(pruneMissing, "com.gone2") == 2;
        boolean pruned = FolderModel.pruneMissingMembers(prunePrefs, pruneMissing, installed, true, true, false);
        boolean prunedAgain = FolderModel.pruneMissingMembers(prunePrefs, pruneMissing, installed, true, true, false);
        check("prune_missing_members_deletes_only_after_3_consecutive_misses_and_dissolves_single_leftover",
                !miss1 && keptAfter1
                        && !miss2 && keptAfter2
                        && pruned
                        && !prunedAgain
                        && prunePrefs.getStringSet(FolderModel.PREF_FOLDERS, Collections.emptySet())
                                .equals(new LinkedHashSet<>(Arrays.asList("folder:keep")))
                        && "com.a|com.b".equals(prunePrefs.getString("folder:keep", ""))
                        && !prunePrefs.contains("folder:dissolve")
                        && !prunePrefs.contains("name:folder:dissolve")
                        && !prunePrefs.getStringSet("pinned", Collections.emptySet()).contains("folder:dissolve")
                        && "com.a".equals(prunePrefs.getString("pin_order", ""))
                        && FolderModel.missingCount(pruneMissing, "com.gone1") == 0
                        && FolderModel.missingCount(pruneMissing, "com.gone2") == 0);

        // 6g. Pin operations (pinFirst/unpin/syncPinOrder) share FOLDER_LOCK cleanly with concurrent folder sanitization
        MemoryPrefs pinPrefs = new MemoryPrefs();
        FolderModel.pinFirst(pinPrefs, "com.b");
        FolderModel.pinFirst(pinPrefs, "com.a");
        FolderModel.pinFirst(pinPrefs, "folder:f1");
        FolderModel.syncPinOrder(pinPrefs, Arrays.asList("com.a", "folder:f1", "com.unpinned"));
        List<String> syncedOrder = FolderModel.readPinOrder(pinPrefs);
        FolderModel.unpin(pinPrefs, "folder:f1");
        List<String> afterUnpin = FolderModel.readPinOrder(pinPrefs);
        check("pin_first_unpin_and_sync_pin_order_preserve_exact_order",
                syncedOrder.equals(Arrays.asList("com.a", "folder:f1", "com.b"))
                        && afterUnpin.equals(Arrays.asList("com.a", "com.b"))
                        && !pinPrefs.getStringSet("pinned", Collections.emptySet()).contains("folder:f1"));

        MemoryPrefs concurrentCards = new MemoryPrefs();
        MemoryPrefs concurrentMissing = new MemoryPrefs();
        concurrentCards.edit()
                .putStringSet(FolderModel.PREF_FOLDERS, new LinkedHashSet<>(Arrays.asList("folder:live", "folder:dead")))
                .putString("folder:live", "com.x|com.y")
                .putString("folder:dead", "com.p|com.q")
                .apply();
        FolderModel.pinFirst(concurrentCards, "com.x");
        FolderModel.pinFirst(concurrentCards, "folder:dead");
        final Throwable[] workerError = {null};
        Thread pinner = new Thread(() -> {
            try {
                for (int i = 0; i < 60; i++) {
                    FolderModel.pinFirst(concurrentCards, "com.tmp");
                    FolderModel.syncPinOrder(concurrentCards, Arrays.asList("com.x", "com.tmp"));
                    FolderModel.unpin(concurrentCards, "com.tmp");
                }
            } catch (Throwable t) {
                workerError[0] = t;
            }
        });
        Thread pruner = new Thread(() -> {
            try {
                Set<String> present = new LinkedHashSet<>(Arrays.asList("com.x", "com.y"));
                for (int i = 0; i < 20; i++) {
                    FolderModel.pruneMissingMembers(concurrentCards, concurrentMissing, present, true, true, false);
                }
            } catch (Throwable t) {
                workerError[0] = t;
            }
        });
        pinner.start();
        pruner.start();
        try {
            pinner.join(5000);
            pruner.join(5000);
        } catch (InterruptedException ie) {
            workerError[0] = ie;
        }
        check("concurrent_pin_ops_and_folder_pruning_serialized_by_folder_lock",
                workerError[0] == null
                        && concurrentCards.getStringSet("pinned", Collections.emptySet()).contains("com.x")
                        && !concurrentCards.getStringSet("pinned", Collections.emptySet()).contains("folder:dead")
                        && !concurrentCards.getStringSet("pinned", Collections.emptySet()).contains("com.tmp")
                        && FolderModel.readPinOrder(concurrentCards).equals(Collections.singletonList("com.x")));

        // 7. In-place overlay bounds & clamping + grid navigation
        float[] centered = FolderModel.computeOverlayBounds(700f, 620f, 1020f, 800f, 600f, 400f, 1920f, 1080f, 48f);
        check("overlay_anchors_centered_over_folder_tile",
                Math.abs((centered[0] + centered[2]) * 0.5f - 860f) < 1f
                        && Math.abs((centered[1] + centered[3]) * 0.5f - 710f) < 1f
                        && Math.abs(centered[4] - 300f) < 1f
                        && Math.abs(centered[5] - 200f) < 1f);

        float[] clamped = FolderModel.computeOverlayBounds(40f, 920f, 360f, 1060f, 600f, 400f, 1920f, 1080f, 48f);
        check("overlay_clamps_to_screen_margins_with_valid_pivot",
                clamped[0] >= 48f && clamped[1] >= 48f
                        && clamped[2] <= 1920f - 48f && clamped[3] <= 1080f - 48f
                        && clamped[4] >= 0f && clamped[4] <= (clamped[2] - clamped[0])
                        && clamped[5] >= 0f && clamped[5] <= (clamped[3] - clamped[1]));

        check("grid_columns_and_neighbors_match_count",
                FolderModel.columnsForCount(2) == 2
                        && FolderModel.columnsForCount(4) == 2
                        && FolderModel.columnsForCount(5) == 3
                        && FolderModel.columnsForCount(10) == 4
                        && FolderModel.rightNeighbor(0, 4, 2) == 1
                        && FolderModel.rightNeighbor(1, 4, 2) == -1
                        && FolderModel.downNeighbor(0, 3, 2) == 2
                        && FolderModel.downNeighbor(1, 3, 2) == 2
                        && FolderModel.upNeighbor(2, 2) == 0);

        System.out.println("OK " + passed + " folder checks");
    }
}
