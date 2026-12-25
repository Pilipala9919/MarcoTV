// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.util.AtomicFile;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

/** MarcoTV's own card preferences; no third-party config or code is imported. */
final class CardStore {
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final java.util.concurrent.ConcurrentHashMap<String, String> FILE_NAMES = new java.util.concurrent.ConcurrentHashMap<>();
    private final Context context;
    private final SharedPreferences prefs;
    private final SharedPreferences missingPrefs;
    CardStore(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("cards", Context.MODE_PRIVATE);
        missingPrefs = context.getSharedPreferences(FolderModel.MISSING_STATE_PREFS, Context.MODE_PRIVATE);
    }
    String name(String id, String fallback) {
        return prefs.getString("name:" + id, fallback);
    }
    void setName(String id, String value) {
        if (value.trim().isEmpty()) prefs.edit().remove("name:" + id).apply();
        else prefs.edit().putString("name:" + id, value.trim()).apply();
    }
    String cover(String id) {
        return prefs.getString("cover:" + id, "original");
    }
    String inputIcon(String id) {
        return InputSourcePolicy.normalizeIconKey(prefs.getString("icon:" + id, InputSourcePolicy.ICON_HDMI));
    }
    void setInputIcon(String id, String iconKey) {
        prefs.edit().putString("icon:" + id, InputSourcePolicy.normalizeIconKey(iconKey)).apply();
    }

    /**
     * Records physical HDMI port numbers for live passthrough inputs and automatically migrates
     * user card customizations, shelf memberships, and auto-launch bindings when an OEM firmware
     * (e.g. TCL Android 14) rotates the hardware suffix of a passthrough {@code TvInputInfo} ID.
     */
    void reconcileHdmiInputs(Map<String, String> currentIdToRawLabel, SharedPreferences homePrefs) {
        if (currentIdToRawLabel == null || currentIdToRawLabel.isEmpty()) return;
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            synchronized (FolderModel.FOLDER_LOCK) {
                Map<String, ?> snapshot = prefs.getAll();
                Map<String, Integer> savedPorts = new LinkedHashMap<>();
                for (Map.Entry<String, ?> entry : snapshot.entrySet()) {
                    String k = entry.getKey();
                    if (k.startsWith("hdmi_port:")) {
                        String id = k.substring("hdmi_port:".length());
                        if (entry.getValue() instanceof Integer) {
                            int p = (Integer) entry.getValue();
                            if (p > 0) savedPorts.put(id, p);
                        }
                    }
                }
                // Only infer fallback port from immutable input ID tail when hdmi_port:<id> was never recorded;
                // never infer from user-editable card names or auto-launch labels.
                for (String k : snapshot.keySet()) {
                    if (k.startsWith("name:") || k.startsWith("icon:") || k.startsWith("size:") || k.startsWith("cover:")) {
                        String id = k.substring(k.indexOf(':') + 1);
                        if (!savedPorts.containsKey(id) && !InputSourcePolicy.servicePackageOfInputId(id).isEmpty()) {
                            int inferred = InputSourcePolicy.extractHdmiPort(id, "");
                            if (inferred > 0) savedPorts.put(id, inferred);
                        }
                    }
                }
                if (homePrefs != null) {
                    AutoLaunchPolicy.Target auto = AutoLaunchPolicy.read(homePrefs);
                    if (!auto.isEmpty() && auto.kind == AutoLaunchPolicy.KIND_INPUT && !savedPorts.containsKey(auto.id)) {
                        int inferred = InputSourcePolicy.extractHdmiPort(auto.id, "");
                        if (inferred > 0) savedPorts.put(auto.id, inferred);
                    }
                }

                Map<String, String> rawRemap = InputSourcePolicy.reconcileChangedHdmiIds(currentIdToRawLabel, savedPorts);
                Map<String, String> remapped = new LinkedHashMap<>();
                for (Map.Entry<String, String> e : rawRemap.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null && !e.getKey().equals(e.getValue())) {
                        remapped.put(e.getKey(), e.getValue());
                    }
                }

                SharedPreferences.Editor edit = prefs.edit();
                boolean dirty = false;

                if (!remapped.isEmpty()) {
                    dirty = true;
                    migrateInputsBatchLocked(edit, snapshot, remapped, homePrefs);
                    for (int i = 0; i < remapped.size(); i++) {
                        Diagnostics.event("HDMI_PORT_ID_RECONCILED");
                    }
                }

                for (Map.Entry<String, String> cur : currentIdToRawLabel.entrySet()) {
                    int port = InputSourcePolicy.extractHdmiPort(cur.getKey(), cur.getValue());
                    if (port > 0) {
                        Object prev = snapshot.get("hdmi_port:" + cur.getKey());
                        if (!(prev instanceof Integer) || ((Integer) prev) != port || remapped.containsKey(cur.getKey())) {
                            edit.putInt("hdmi_port:" + cur.getKey(), port);
                            dirty = true;
                        }
                    }
                }
                if (dirty) {
                    edit.apply();
                }
            }
        }
    }

    private void migrateInputsBatchLocked(SharedPreferences.Editor edit,
                                          Map<String, ?> snapshot,
                                          Map<String, String> remapped,
                                          SharedPreferences homePrefs) {
        String[] prefixes = new String[]{"name:", "icon:", "size:", "cover:"};
        // 1. Snapshot all per-card attributes from pre-migration state so swaps (A <-> B) and chains
        //    (A -> B, B -> C) never overwrite or lose attributes.
        Map<String, String> stagedAttrs = new LinkedHashMap<>();
        for (Map.Entry<String, String> move : remapped.entrySet()) {
            String oldId = move.getKey();
            String newId = move.getValue();
            for (String prefix : prefixes) {
                Object val = snapshot.get(prefix + oldId);
                if (val instanceof String && !((String) val).isEmpty()) {
                    stagedAttrs.put(prefix + newId, (String) val);
                }
                edit.remove(prefix + oldId);
            }
            edit.remove("hdmi_port:" + oldId);
        }
        for (Map.Entry<String, String> attr : stagedAttrs.entrySet()) {
            String targetKey = attr.getKey();
            String targetId = targetKey.substring(targetKey.indexOf(':') + 1);
            // Write staged attribute if target had no prior value or target itself was vacated in this batch.
            if (!snapshot.containsKey(targetKey) || remapped.containsKey(targetId)) {
                edit.putString(targetKey, attr.getValue());
            }
        }

        // 2. Stage custom cover files via temporary files so A <-> B cover swaps never collide.
        Map<String, File> stagedCovers = new LinkedHashMap<>();
        int idx = 0;
        for (Map.Entry<String, String> move : remapped.entrySet()) {
            String oldId = move.getKey();
            File oldImg = imageFile(oldId);
            if (oldImg.isFile()) {
                File tmp = new File(context.getFilesDir(), "hdmi-cover-swap-" + (idx++) + ".tmp");
                tmp.delete();
                if (oldImg.renameTo(tmp)) {
                    stagedCovers.put(move.getValue(), tmp);
                }
                ArtworkCache.remove("cover:" + oldId);
            }
        }
        for (Map.Entry<String, File> cov : stagedCovers.entrySet()) {
            String newId = cov.getKey();
            File tmp = cov.getValue();
            File dst = imageFile(newId);
            ArtworkCache.remove("cover:" + newId);
            if (!dst.isFile() || remapped.containsKey(newId)) {
                dst.delete();
                if (!tmp.renameTo(dst)) tmp.delete();
            } else {
                tmp.delete();
            }
        }

        // 3. Batch-remap all membership sets in cards preferences in single passes.
        for (String setKey : new String[]{
                "favorites", "hidden", "pinned",
                ShelfGroupModel.PREF_TV_ADD, ShelfGroupModel.PREF_TV_REMOVE, ShelfGroupModel.PREF_OTHER_REMOVE}) {
            Set<String> orig = set(setKey);
            Set<String> updated = remapSetBatch(orig, remapped);
            if (!updated.equals(orig)) {
                edit.putStringSet(setKey, updated);
            }
        }

        // 4. Batch-remap pin_order, custom shelf groups, and folders.
        List<String> origPins = FolderModel.readPinOrder(prefs);
        List<String> nextPins = remapListBatch(origPins, remapped);
        if (!nextPins.equals(origPins)) {
            edit.putString("pin_order", joinOrder(nextPins));
        }

        for (String groupId : customGroupIds()) {
            List<String> origMembers = customGroupMembers(groupId);
            List<String> nextMembers = remapListBatch(origMembers, remapped);
            if (!nextMembers.equals(origMembers)) {
                edit.putString(groupId, ShelfGroupModel.encodeList(nextMembers));
            }
        }

        for (String folderId : folderIds()) {
            List<String> origMembers = folderMembers(folderId);
            List<String> nextMembers = remapListBatch(origMembers, remapped);
            if (!nextMembers.equals(origMembers)) {
                edit.putString(folderId, FolderModel.encodeMembers(nextMembers));
            }
        }

        // 5. Batch-remap all shelf order strings & AutoLaunch target in home preferences.
        if (homePrefs != null) {
            SharedPreferences.Editor homeEdit = homePrefs.edit();
            boolean homeDirty = false;
            Map<String, ?> homeSnap = homePrefs.getAll();
            for (Map.Entry<String, ?> he : homeSnap.entrySet()) {
                String hk = he.getKey();
                if (("order_inputs".equals(hk) || "order_favorites".equals(hk)
                        || "order_tv".equals(hk) || "order_other".equals(hk)
                        || hk.startsWith("order_group:"))
                        && he.getValue() instanceof String) {
                    String rawOrder = (String) he.getValue();
                    if (!rawOrder.isEmpty()) {
                        List<String> origOrder = Arrays.asList(rawOrder.split("\\|"));
                        List<String> nextOrder = remapListBatch(origOrder, remapped);
                        if (!nextOrder.equals(origOrder)) {
                            homeEdit.putString(hk, joinOrder(nextOrder));
                            homeDirty = true;
                        }
                    }
                }
            }
            AutoLaunchPolicy.Target auto = AutoLaunchPolicy.read(homePrefs);
            if (!auto.isEmpty() && auto.kind == AutoLaunchPolicy.KIND_INPUT && remapped.containsKey(auto.id)) {
                homeEdit.putString(AutoLaunchPolicy.PREF_ID, remapped.get(auto.id));
                homeDirty = true;
            }
            if (homeDirty) homeEdit.apply();
        }

        // 6. Batch-remap parental AppLock locked IDs if any input source was PIN-protected.
        SharedPreferences lockPrefs = context.getSharedPreferences(AppLockPolicy.PREFS_NAME, Context.MODE_PRIVATE);
        Set<String> rawLocked = lockPrefs.getStringSet(AppLockPolicy.KEY_LOCKED_IDS, null);
        if (rawLocked != null && !rawLocked.isEmpty()) {
            Set<String> nextLocked = remapSetBatch(rawLocked, remapped);
            if (!nextLocked.equals(rawLocked)) {
                lockPrefs.edit().putStringSet(AppLockPolicy.KEY_LOCKED_IDS, nextLocked).apply();
            }
        }
    }

    private static Set<String> remapSetBatch(Set<String> input, Map<String, String> remapped) {
        LinkedHashSet<String> out = new LinkedHashSet<>(input.size());
        for (String item : input) {
            String mapped = remapped.get(item);
            out.add(mapped != null ? mapped : item);
        }
        return out;
    }

    private static List<String> remapListBatch(List<String> input, Map<String, String> remapped) {
        LinkedHashSet<String> dedup = new LinkedHashSet<>(input.size());
        for (String item : input) {
            if (item == null || item.isEmpty()) continue;
            String mapped = remapped.get(item);
            dedup.add(mapped != null ? mapped : item);
        }
        return new ArrayList<>(dedup);
    }
    String manual(String id) {
        return prefs.getString("manual:"+id, "");
    }
    void manual(String id,String component) {
        prefs.edit().putString("manual:"+id,component).apply();
        toggle("manual_apps",id,true);
    }
    void cover(String id, String style) {
        prefs.edit().putString("cover:" + id, style).apply();
        if (!"image".equals(style)) {
            ArtworkCache.remove("cover:" + id);
            new AtomicFile(imageFile(id)).delete();
        }
    }
    static void pruneOrphanCovers(Context context) {
        SharedPreferences p = context.getSharedPreferences("cards", Context.MODE_PRIVATE);
        Set<String> active = new HashSet<>();
        CardStore store = new CardStore(context);
        for (Map.Entry<String, ?> entry : p.getAll().entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("cover:") && "image".equals(entry.getValue())) {
                active.add(store.imageFile(key.substring(6)).getName());
            }
        }
        File[] files = context.getFilesDir().listFiles(f -> f.getName().matches("cover-[a-f0-9]{64}\\.jpg"));
        if (files != null) {
            for (File f : files) {
                if (!active.contains(f.getName())) new AtomicFile(f).delete();
            }
        }
    }
    Set<String> set(String key) {
        return new LinkedHashSet<>(prefs.getStringSet(key, Collections.emptySet()));
    }
    boolean contains(String key, String id) {
        return prefs.getStringSet(key, Collections.emptySet()).contains(id);
    }
    void toggle(String key, String id, boolean enabled) {
        if ("pinned".equals(key)) {
            synchronized (FolderModel.FOLDER_LOCK) {
                if (enabled) {
                    Set<String> values = set(key);
                    values.add(id);
                    prefs.edit().putStringSet(key, values).apply();
                } else {
                    FolderModel.unpin(prefs, id);
                }
            }
            return;
        }
        Set<String> values = set(key);
        if (enabled) values.add(id);
        else values.remove(id);
        prefs.edit().putStringSet(key, values).apply();
    }
    List<String> pinOrder() {
        synchronized (FolderModel.FOLDER_LOCK) {
            return FolderModel.readPinOrder(prefs);
        }
    }
    void pinFirst(String id) {
        synchronized (FolderModel.FOLDER_LOCK) {
            FolderModel.pinFirst(prefs, id);
        }
    }
    void unpin(String id) {
        synchronized (FolderModel.FOLDER_LOCK) {
            FolderModel.unpin(prefs, id);
        }
    }
    void syncPinOrder(List<Tile> tiles) {
        ArrayList<String> ids = new ArrayList<>(tiles == null ? 0 : tiles.size());
        if (tiles != null) {
            for (Tile t : tiles) if (t != null && t.id != null) ids.add(t.id);
        }
        synchronized (FolderModel.FOLDER_LOCK) {
            FolderModel.syncPinOrder(prefs, ids);
        }
    }
    private static String removeOrder(List<String> list, String id) {
        list.remove(id);
        return joinOrder(list);
    }
    private static String joinOrder(List<String> list) {
        StringBuilder out = new StringBuilder();
        for (String item : list) {
            if (item == null || item.isEmpty()) continue;
            if (out.length() > 0) out.append('|');
            out.append(item);
        }
        return out.toString();
    }
    static final int MIN_WIDTH = 60, MAX_WIDTH = 160;
    static final int MIN_HEIGHT = 60, MAX_HEIGHT = 150;
    static final int MIN_DEPTH = 0, MAX_DEPTH = 100;
    static final int MIN_RADIUS = 0, MAX_RADIUS = 90;

    static final class Dimensions {
        int width;
        int height;
        int depth = -1;
        int radius = -1;
        boolean isDefault() {
            return width == 0 && height == 0 && depth < 0 && radius < 0;
        }
        String encode() {
            return width + "," + height + "," + depth + "," + radius;
        }
        static Dimensions parse(String raw) {
            Dimensions d = new Dimensions();
            if (!SettingsCatalog.validCardSize(raw)) return d;
            String[] parts = raw.split(",", -1);
            d.width = Integer.parseInt(parts[0]);
            d.height = Integer.parseInt(parts[1]);
            d.depth = Integer.parseInt(parts[2]);
            d.radius = Integer.parseInt(parts[3]);
            return d;
        }
    }

    private interface StreamOpener {
        InputStream open() throws IOException;
    }

    Dimensions dimensions(String id) {
        return Dimensions.parse(prefs.getString("size:" + id, ""));
    }

    void setDimensions(String id, Dimensions d) {
        if (d == null) {
            prefs.edit().remove("size:" + id).apply();
            return;
        }
        Dimensions clean = new Dimensions();
        clean.width = d.width == 0 ? 0 : Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, d.width));
        clean.height = d.height == 0 ? 0 : Math.max(MIN_HEIGHT, Math.min(MAX_HEIGHT, d.height));
        clean.depth = d.depth < 0 ? -1 : Math.max(MIN_DEPTH, Math.min(MAX_DEPTH, d.depth));
        clean.radius = d.radius < 0 ? -1 : Math.max(MIN_RADIUS, Math.min(MAX_RADIUS, d.radius));
        if (clean.isDefault()) prefs.edit().remove("size:" + id).apply();
        else prefs.edit().putString("size:" + id, clean.encode()).apply();
    }

    void resetDimensions(String id) {
        prefs.edit().remove("size:" + id).apply();
    }

    void reset(String id) {
        prefs.edit().remove("name:" + id).remove("cover:" + id).remove("size:" + id).remove("icon:" + id).apply();
        ArtworkCache.remove("cover:" + id);
        new AtomicFile(imageFile(id)).delete();
    }
    void sanitizeFolders() {
        FolderModel.migrateAndSanitize(prefs);
    }

    // ── Custom & Built-in Shelf Group Management ────────────────────────────────
    Set<String> customGroupIds() {
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            LinkedHashSet<String> out = new LinkedHashSet<>();
            for (String id : set(ShelfGroupModel.PREF_CUSTOM_IDS)) {
                if (ShelfGroupModel.isCustomGroupId(id)) out.add(id);
            }
            return out;
        }
    }

    List<String> shelfOrder() {
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            return ShelfGroupModel.resolveOrder(prefs.getString(ShelfGroupModel.PREF_ORDER, ""), customGroupIds());
        }
    }

    void setShelfOrder(List<String> order) {
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            List<String> normalized = ShelfGroupModel.resolveOrder(ShelfGroupModel.encodeList(order), customGroupIds());
            prefs.edit().putString(ShelfGroupModel.PREF_ORDER, ShelfGroupModel.encodeList(normalized)).apply();
        }
    }

    boolean moveShelfGroup(String groupId, int delta) {
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            List<String> before = shelfOrder();
            List<String> after = ShelfGroupModel.moveGroup(before, groupId, delta);
            if (before.equals(after)) return false;
            prefs.edit().putString(ShelfGroupModel.PREF_ORDER, ShelfGroupModel.encodeList(after)).apply();
            return true;
        }
    }

    Set<String> hiddenBuiltins() {
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            LinkedHashSet<String> out = new LinkedHashSet<>();
            for (String id : set(ShelfGroupModel.PREF_HIDDEN)) {
                if (ShelfGroupModel.isBuiltinGroupId(id)) out.add(id);
            }
            return out;
        }
    }

    boolean isShelfHidden(String groupId) {
        return ShelfGroupModel.isBuiltinGroupId(groupId) && hiddenBuiltins().contains(groupId);
    }

    boolean setShelfHidden(String groupId, boolean hidden) {
        if (!ShelfGroupModel.isBuiltinGroupId(groupId)) return false;
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            Set<String> hiddenSet = hiddenBuiltins();
            if (hidden) {
                if (!ShelfGroupModel.canHideBuiltin(hiddenSet, customGroupIds(), groupId)) return false;
                hiddenSet.add(groupId);
            } else {
                hiddenSet.remove(groupId);
            }
            prefs.edit().putStringSet(ShelfGroupModel.PREF_HIDDEN, hiddenSet).apply();
            return true;
        }
    }

    String shelfGroupTitle(String groupId) {
        if (ShelfGroupModel.isCustomGroupId(groupId)) {
            String saved = ShelfGroupModel.sanitizeTitle(prefs.getString(ShelfGroupModel.nameKey(groupId), ""));
            return saved.isEmpty() ? ShelfGroupModel.defaultTitle(groupId) : saved;
        }
        return ShelfGroupModel.defaultTitle(groupId);
    }

    String createCustomGroup(String rawTitle, List<String> initialMembers) {
        String title = ShelfGroupModel.sanitizeTitle(rawTitle);
        if (title.isEmpty()) title = ShelfGroupModel.defaultTitle("");
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            Set<String> ids = customGroupIds();
            if (ids.size() >= ShelfGroupModel.MAX_CUSTOM_GROUPS) return null;
            long now = System.currentTimeMillis();
            int seq = 0;
            String id = ShelfGroupModel.makeCustomGroupId(now, seq);
            while (ids.contains(id) || prefs.contains(id)) {
                id = ShelfGroupModel.makeCustomGroupId(now, ++seq);
            }
            ids.add(id);
            List<String> order = ShelfGroupModel.resolveOrder(prefs.getString(ShelfGroupModel.PREF_ORDER, ""), ids);
            // Place newly created custom group right after "我的应用" if currently at tail, so user sees it immediately.
            int myAppsIdx = order.indexOf(ShelfGroupModel.GROUP_MY_APPS);
            if (myAppsIdx >= 0 && order.indexOf(id) > myAppsIdx + 1) {
                order.remove(id);
                order.add(myAppsIdx + 1, id);
            }
            prefs.edit()
                    .putStringSet(ShelfGroupModel.PREF_CUSTOM_IDS, ids)
                    .putString(ShelfGroupModel.nameKey(id), title)
                    .putString(id, ShelfGroupModel.encodeList(initialMembers))
                    .putString(ShelfGroupModel.PREF_ORDER, ShelfGroupModel.encodeList(order))
                    .apply();
            return id;
        }
    }

    boolean renameCustomGroup(String groupId, String rawTitle) {
        if (!ShelfGroupModel.isCustomGroupId(groupId)) return false;
        String title = ShelfGroupModel.sanitizeTitle(rawTitle);
        if (title.isEmpty()) return false;
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            if (!customGroupIds().contains(groupId)) return false;
            prefs.edit().putString(ShelfGroupModel.nameKey(groupId), title).apply();
            return true;
        }
    }

    boolean deleteCustomGroup(String groupId) {
        if (!ShelfGroupModel.isCustomGroupId(groupId)) return false;
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            Set<String> ids = customGroupIds();
            if (!ids.remove(groupId)) return false;
            List<String> order = ShelfGroupModel.resolveOrder(prefs.getString(ShelfGroupModel.PREF_ORDER, ""), ids);
            prefs.edit()
                    .putStringSet(ShelfGroupModel.PREF_CUSTOM_IDS, ids)
                    .remove(groupId)
                    .remove(ShelfGroupModel.nameKey(groupId))
                    .putString(ShelfGroupModel.PREF_ORDER, ShelfGroupModel.encodeList(order))
                    .apply();
            return true;
        }
    }

    List<String> customGroupMembers(String groupId) {
        if (!ShelfGroupModel.isCustomGroupId(groupId)) return Collections.emptyList();
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            return ShelfGroupModel.decodeMembers(prefs.getString(groupId, ""));
        }
    }

    void setCustomGroupMembers(String groupId, List<String> members) {
        if (!ShelfGroupModel.isCustomGroupId(groupId)) return;
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            if (!customGroupIds().contains(groupId)) return;
            prefs.edit().putString(groupId, ShelfGroupModel.encodeList(members)).apply();
        }
    }

    boolean toggleCustomGroupMember(String groupId, String tileId) {
        if (!ShelfGroupModel.isCustomGroupId(groupId) || tileId == null || tileId.isEmpty()) return false;
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            if (!customGroupIds().contains(groupId)) return false;
            List<String> members = customGroupMembers(groupId);
            boolean added;
            if (members.contains(tileId)) {
                members.remove(tileId);
                added = false;
            } else {
                if (members.size() >= ShelfGroupModel.MAX_MEMBERS) return false;
                members.add(tileId);
                added = true;
            }
            prefs.edit().putString(groupId, ShelfGroupModel.encodeList(members)).apply();
            return added;
        }
    }

    boolean toggleMyAppsMember(String tileId, boolean currentlyInMyApps) {
        if (tileId == null || tileId.isEmpty()) return false;
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            Set<String> added = set(ShelfGroupModel.PREF_TV_ADD);
            Set<String> removed = set(ShelfGroupModel.PREF_TV_REMOVE);
            boolean nextIn = !currentlyInMyApps;
            if (nextIn) {
                removed.remove(tileId);
                added.add(tileId);
            } else {
                added.remove(tileId);
                removed.add(tileId);
            }
            prefs.edit()
                    .putStringSet(ShelfGroupModel.PREF_TV_ADD, added)
                    .putStringSet(ShelfGroupModel.PREF_TV_REMOVE, removed)
                    .apply();
            return nextIn;
        }
    }

    boolean toggleOtherAppsMember(String tileId, boolean currentlyInOther) {
        if (tileId == null || tileId.isEmpty()) return false;
        synchronized (ShelfGroupModel.SHELF_LOCK) {
            Set<String> removed = set(ShelfGroupModel.PREF_OTHER_REMOVE);
            boolean nextIn = !currentlyInOther;
            if (nextIn) removed.remove(tileId);
            else removed.add(tileId);
            prefs.edit().putStringSet(ShelfGroupModel.PREF_OTHER_REMOVE, removed).apply();
            return nextIn;
        }
    }
    boolean pruneUninstalledFolderMembers(Set<String> existingMemberIds,
                                          boolean externalStorageMounted,
                                          boolean appDiscoverySucceeded,
                                          boolean tvInputListNonEmpty,
                                          long nowElapsedMs,
                                          String bootRoundKey,
                                          Map<String, String> presentMemberVolumeUuids,
                                          FolderModel.MemberVolumeProbe memberVolumeProbe) {
        return FolderModel.pruneMissingMembers(prefs, missingPrefs, existingMemberIds,
                externalStorageMounted, appDiscoverySucceeded, tvInputListNonEmpty,
                nowElapsedMs, bootRoundKey, presentMemberVolumeUuids, memberVolumeProbe);
    }
    void removeUninstalledMember(String memberId) {
        if (memberId == null || memberId.isEmpty()) return;
        synchronized (FolderModel.FOLDER_LOCK) {
            FolderModel.clearMissingCount(missingPrefs, memberId);
            stripMemberFromFolders(memberId);
        }
    }
    Set<String> folderIds() {
        synchronized (FolderModel.FOLDER_LOCK) {
            LinkedHashSet<String> out = new LinkedHashSet<>();
            for (String id : set(FolderModel.PREF_FOLDERS)) {
                if (FolderModel.isFolderId(id)) out.add(id);
            }
            return out;
        }
    }
    List<String> folderMembers(String folderId) {
        if (!FolderModel.isFolderId(folderId)) return Collections.emptyList();
        synchronized (FolderModel.FOLDER_LOCK) {
            return FolderModel.decodeMembers(prefs.getString(folderId, ""));
        }
    }
    Map<String, List<String>> allFolders() {
        synchronized (FolderModel.FOLDER_LOCK) {
            LinkedHashMap<String, List<String>> out = new LinkedHashMap<>();
            for (String id : folderIds()) {
                List<String> members = folderMembers(id);
                if (FolderModel.shouldDisplayAsFolder(members.size())) out.put(id, members);
            }
            return out;
        }
    }
    String createFolder(String firstId, String secondId, String title) {
        if (firstId == null || secondId == null || firstId.isEmpty() || secondId.isEmpty()
                || firstId.equals(secondId) || FolderModel.isFolderId(firstId) || FolderModel.isFolderId(secondId)) {
            return null;
        }
        synchronized (FolderModel.FOLDER_LOCK) {
            Set<String> folders = folderIds();
            if (folders.size() >= FolderModel.MAX_FOLDERS) return null;
            stripMemberFromFolders(firstId);
            stripMemberFromFolders(secondId);
            folders = folderIds();
            long now = System.currentTimeMillis();
            int seq = 0;
            String folderId = FolderModel.makeFolderId(now, seq);
            while (folders.contains(folderId) || prefs.contains(folderId)) {
                folderId = FolderModel.makeFolderId(now, ++seq);
            }
            folders.add(folderId);
            String cleanTitle = (title == null || title.trim().isEmpty()) ? FolderModel.DEFAULT_TITLE : title.trim();
            SharedPreferences.Editor edit = prefs.edit()
                    .putStringSet(FolderModel.PREF_FOLDERS, folders)
                    .putString(folderId, FolderModel.encodeMembers(Arrays.asList(firstId, secondId)))
                    .putString("name:" + folderId, cleanTitle);
            edit.apply();
            return folderId;
        }
    }
    boolean addToFolder(String folderId, String memberId) {
        if (!FolderModel.isFolderId(folderId) || memberId == null || memberId.isEmpty()
                || FolderModel.isFolderId(memberId)) {
            return false;
        }
        synchronized (FolderModel.FOLDER_LOCK) {
            List<String> members = new ArrayList<>(folderMembers(folderId));
            if (members.contains(memberId) || members.size() >= FolderModel.MAX_ITEMS_PER_FOLDER) return false;
            stripMemberFromFolders(memberId);
            members = new ArrayList<>(folderMembers(folderId));
            if (members.contains(memberId) || members.size() >= FolderModel.MAX_ITEMS_PER_FOLDER) return false;
            members.add(memberId);
            Set<String> folders = folderIds();
            folders.add(folderId);
            prefs.edit()
                    .putStringSet(FolderModel.PREF_FOLDERS, folders)
                    .putString(folderId, FolderModel.encodeMembers(members))
                    .apply();
            return true;
        }
    }
    boolean removeFromFolder(String folderId, String memberId) {
        if (!FolderModel.isFolderId(folderId) || memberId == null || memberId.isEmpty()) return false;
        synchronized (FolderModel.FOLDER_LOCK) {
            List<String> members = new ArrayList<>(folderMembers(folderId));
            if (!members.remove(memberId)) return false;
            if (members.size() < FolderModel.MIN_VISIBLE_MEMBERS) {
                dissolveFolder(folderId);
                return true;
            }
            prefs.edit().putString(folderId, FolderModel.encodeMembers(members)).apply();
            return true;
        }
    }
    void dissolveFolder(String folderId) {
        if (!FolderModel.isFolderId(folderId)) return;
        synchronized (FolderModel.FOLDER_LOCK) {
            Set<String> folders = folderIds();
            folders.remove(folderId);
            Set<String> pinned = set("pinned");
            boolean wasPinned = pinned.remove(folderId);
            SharedPreferences.Editor edit = prefs.edit()
                    .remove(folderId)
                    .remove("name:" + folderId)
                    .remove("size:" + folderId);
            if (folders.isEmpty()) edit.remove(FolderModel.PREF_FOLDERS);
            else edit.putStringSet(FolderModel.PREF_FOLDERS, folders);
            if (wasPinned) {
                edit.putStringSet("pinned", pinned);
                edit.putString("pin_order", removeOrder(pinOrder(), folderId));
            }
            edit.apply();
        }
    }
    private void stripMemberFromFolders(String memberId) {
        synchronized (FolderModel.FOLDER_LOCK) {
            for (String existing : new ArrayList<>(folderIds())) {
                List<String> members = new ArrayList<>(folderMembers(existing));
                if (members.remove(memberId)) {
                    if (members.size() < FolderModel.MIN_VISIBLE_MEMBERS) dissolveFolder(existing);
                    else prefs.edit().putString(existing, FolderModel.encodeMembers(members)).apply();
                }
            }
        }
    }
    File imageFile(String id) {
        String name = FILE_NAMES.get(id);
        if (name == null) {
            try {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(id.getBytes("UTF-8"));
                char[] chars = new char[hash.length * 2];
                for (int i = 0; i < hash.length; i++) {
                    int v = hash[i] & 0xFF;
                    chars[i * 2] = HEX[v >>> 4];
                    chars[i * 2 + 1] = HEX[v & 0x0F];
                }
                name = "cover-" + new String(chars) + ".jpg";
                if (FILE_NAMES.size() < 512) FILE_NAMES.put(id, name);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
        return new File(context.getFilesDir(), name);
    }
    Bitmap loadImage(String id) {
        return loadImage(id, 0);
    }
    Bitmap loadImage(String id, int maxSideOverride) {
        if (!cover(id).equals("image")) return null;
        String baseKey = "cover:" + id;
        String key = maxSideOverride > 0 ? (baseKey + ":" + maxSideOverride) : baseKey;
        Bitmap cached = ArtworkCache.get(key);
        if (cached != null) return cached;
        if (maxSideOverride > 0 && ArtworkCache.retainsMemory()) {
            Bitmap shared = ArtworkCache.get(baseKey);
            if (shared != null) return shared;
        }
        File file = imageFile(id);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = new AtomicFile(file).openRead()) {
            BitmapFactory.decodeStream(in, null, bounds);
        } catch (IOException e) {
            return null;
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
        // Imported covers are stored as JPEG, so they never carry alpha; RGB_565 halves the cost.
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        int maxSide = maxSideOverride > 0 ? maxSideOverride : (ArtworkCache.lean(context) ? 640 : 960);
        while (bounds.outWidth / options.inSampleSize > maxSide || bounds.outHeight / options.inSampleSize > maxSide) options.inSampleSize *= 2;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        Bitmap decoded;
        try (InputStream in = new AtomicFile(file).openRead()) {
            decoded = BitmapFactory.decodeStream(in, null, options);
        }
        catch (IOException e) {
            return null;
        }
        if (decoded == null) return null;
        if (maxSideOverride > 0 && (decoded.getWidth() > maxSideOverride || decoded.getHeight() > maxSideOverride)) {
            float fit = (float) maxSideOverride / Math.max(decoded.getWidth(), decoded.getHeight());
            int scaledW = Math.max(1, Math.round(decoded.getWidth() * fit));
            int scaledH = Math.max(1, Math.round(decoded.getHeight() * fit));
            Bitmap scaled = Bitmap.createScaledBitmap(decoded, scaledW, scaledH, true);
            if (scaled != decoded) {
                decoded.recycle();
                decoded = scaled;
            }
        }
        decoded.setHasMipMap(true);
        ArtworkCache.put(key, decoded);
        return decoded;
    }
    void importImage(String id, Uri uri) throws IOException {
        Bitmap output = writeCoverStream(id, () -> {
            InputStream in = context.getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("无法打开图片");
            return in;
        });
        markImageCover(id, output);
    }
    Bitmap saveImageFileOnly(String id, File source) throws IOException {
        return writeCoverStream(id, () -> new FileInputStream(source));
    }
    void markImageCover(String id, Bitmap bitmap) {
        if (bitmap != null) {
            bitmap.setHasMipMap(true);
            ArtworkCache.put("cover:" + id, bitmap);
        } else {
            ArtworkCache.remove("cover:" + id);
        }
        cover(id, "image");
    }
    private Bitmap writeCoverStream(String id, StreamOpener opener) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = opener.open()) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth > 16384 || bounds.outHeight > 16384
                || (long) bounds.outWidth * bounds.outHeight > 100000000L) throw new IOException("不是可读取的图片");
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 1;
        while (bounds.outWidth / options.inSampleSize > 1920 || bounds.outHeight / options.inSampleSize > 1920) options.inSampleSize *= 2;
        Bitmap decoded;
        try (InputStream in = opener.open()) {
            decoded = BitmapFactory.decodeStream(in, null, options);
        }
        if (decoded == null) throw new IOException("无法解码图片");
        int srcW = Math.max(1, decoded.getWidth());
        int srcH = Math.max(1, decoded.getHeight());
        float maxSide = ArtworkCache.lean(context) ? 640f : 960f;
        float fit = Math.min(1f, maxSide / Math.max(srcW, srcH));
        int outW = Math.max(1, Math.round(srcW * fit));
        int outH = Math.max(1, Math.round(srcH * fit));
        Bitmap output = Bitmap.createBitmap(outW, outH, Bitmap.Config.RGB_565);
        Canvas canvas = new Canvas(output);
        canvas.drawColor(0xFF1A2534);
        canvas.drawBitmap(decoded, null, new RectF(0, 0, outW, outH), new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
        decoded.recycle();
        AtomicFile target = new AtomicFile(imageFile(id));
        FileOutputStream stream = null;
        boolean saved = false;
        try {
            stream = target.startWrite();
            if (!output.compress(Bitmap.CompressFormat.JPEG, 90, stream)) throw new IOException("保存封面失败");
            target.finishWrite(stream);
            stream = null;
            saved = true;
            output.setHasMipMap(true);
            return output;
        } finally {
            if (stream != null) target.failWrite(stream);
            if (!saved) output.recycle();
        }
    }
}
