// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import java.io.File;
import java.util.*;

/** Builds the home shelves from installed launchers, TV inputs and the user's card settings. */
final class AppCatalog {
    private final MainActivity host;
    private volatile int loadGeneration;

    AppCatalog(MainActivity host) {
        this.host = host;
    }

    private static final class ComposeTask {
        final String packageName;
        final String cacheKey;
        final Bitmap iconBitmap;
        final String label;
        final boolean lean;

        ComposeTask(String packageName, String cacheKey, Bitmap iconBitmap, String label, boolean lean) {
            this.packageName = packageName;
            this.cacheKey = cacheKey;
            this.iconBitmap = iconBitmap;
            this.label = label;
            this.lean = lean;
        }
    }

    private Tile applicationTile(ResolveInfo resolve, boolean autoCompose, List<ComposeTask> pendingCompose) {
        PackageManager pm = host.getPackageManager();
        Tile tile = new Tile();
        tile.id = resolve.activityInfo.packageName;
        String rawLabel = resolve.loadLabel(pm).toString();
        tile.label = rawLabel;
        tile.intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(new ComponentName(tile.id, resolve.activityInfo.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

        Bitmap cachedBanner = ArtworkCache.get("pkg:" + tile.id + ":banner");
        if (cachedBanner != null) {
            tile.artwork = cachedBanner;
            tile.banner = true;
            return tile;
        }
        String coverStyle = host.cards.cover(tile.id);
        boolean hasCustomCover = !"original".equals(coverStyle);
        boolean lean = ArtworkCache.lean(host);
        Drawable bannerArt = loadHighResDrawable(pm, resolve, true);
        if (bannerArt != null) {
            int w = lean ? TileComposer.LEAN_WIDTH : TileComposer.RICH_WIDTH;
            int h = lean ? TileComposer.LEAN_HEIGHT : TileComposer.RICH_HEIGHT;
            Bitmap validatedBanner = TileComposer.renderValidatedBanner(bannerArt, w, h);
            if (validatedBanner != null) {
                tile.artwork = validatedBanner;
                tile.banner = true;
                ArtworkCache.put("pkg:" + tile.id + ":banner", tile.artwork);
                return tile;
            }
        }
        if (hasCustomCover) {
            return tile;
        }
        if (autoCompose) {
            String displayLabel = host.cards.name(tile.id, rawLabel);
            long updatedAt = packageUpdateTime(pm, tile.id);
            String composedKey = TileComposer.cacheKey(tile.id, displayLabel, updatedAt, lean);
            Bitmap composed = ArtworkCache.get(composedKey);
            if (composed == null) {
                composed = ArtworkCache.getDisk(tile.id, composedKey);
                if (composed != null) ArtworkCache.put(composedKey, composed);
            }
            if (composed != null) {
                tile.artwork = composed;
                tile.banner = true;
                return tile;
            }
            Drawable icon = (resolve.activityInfo.icon != 0 || resolve.activityInfo.applicationInfo.icon != 0)
                    ? loadHighResDrawable(pm, resolve, false) : null;
            if (icon != null) {
                Bitmap iconBitmap = TileComposer.rasterizeIcon(icon);
                if (iconBitmap != null) {
                    tile.artwork = iconBitmap;
                    tile.banner = false;
                    tile.tint = TileComposer.extractDominant(iconBitmap);
                    pendingCompose.add(new ComposeTask(tile.id, composedKey, iconBitmap, displayLabel, lean));
                }
            }
            return tile;
        }
        Bitmap legacy = ArtworkCache.get("pkg:" + tile.id + ":legacy");
        if (legacy != null) {
            tile.artwork = legacy;
            tile.banner = true;
            return tile;
        }
        Drawable icon = (resolve.activityInfo.icon != 0 || resolve.activityInfo.applicationInfo.icon != 0)
                ? loadHighResDrawable(pm, resolve, false) : null;
        if (icon != null) {
            tile.artwork = ArtworkStyle.card(icon, lean);
            tile.banner = true;
            ArtworkCache.put("pkg:" + tile.id + ":legacy", tile.artwork);
        }
        return tile;
    }

    private static long packageUpdateTime(PackageManager pm, String packageName) {
        try {
            return pm.getPackageInfo(packageName, 0).lastUpdateTime;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    static Drawable loadHighResDrawable(PackageManager pm, ResolveInfo resolve, boolean banner) {
        try {
            ActivityInfo ai = resolve.activityInfo;
            int resId = banner
                    ? (ai.banner != 0 ? ai.banner : ai.applicationInfo.banner)
                    : (ai.icon != 0 ? ai.icon : ai.applicationInfo.icon);
            if (resId != 0) {
                android.content.res.Resources res = pm.getResourcesForApplication(ai.applicationInfo);
                Drawable hi = res.getDrawableForDensity(resId, android.util.DisplayMetrics.DENSITY_XXXHIGH, null);
                if (hi != null) return hi;
            }
        } catch (Throwable ignored) {}
        try {
            return banner ? resolve.activityInfo.loadBanner(pm) : resolve.loadIcon(pm);
        } catch (Exception ignored) {
            return null;
        }
    }

    void load() {
        final int generation = ++loadGeneration;
        final Row current = host.home.row>=0&&host.home.row<host.home.rows.size()?host.home.rows.get(host.home.row):null;
        final String focusedId = current==null||current.selected<0||current.selected>=current.tiles.size()?null:current.tiles.get(current.selected).id;
        final String focusedRow = current==null?null:current.orderKey;
        final boolean autoCompose = host.appearance().getBoolean("auto_compose_tiles", true);
        host.appReads.execute(() -> {
            if(generation!=loadGeneration||Thread.currentThread().isInterrupted())return;
            ArrayList<Row> result = new ArrayList<>();
            ArrayList<ComposeTask> pendingCompose = new ArrayList<>();
            Row apps = new Row("我的应用", "\ue333");
            Row inputs = new Row("输入源", "\ue890");
            Row others = new Row("其他应用", "\ue5c3");
            PackageManager pm = host.getPackageManager();
            StorageManager storageManager = null;
            try {
                storageManager = (StorageManager) host.getSystemService(Context.STORAGE_SERVICE);
            } catch (RuntimeException ignored) {}
            HashMap<String, String> presentMemberVolumeUuids = new HashMap<>();
            HashSet<String> seen = new HashSet<>();
            HashSet<String> excluded = new HashSet<>(Arrays.asList(host.getPackageName(), "com.spocky.projengmenu", "com.mitv.tvhome"));
            boolean appDiscoverySucceeded = false;
            try {
                for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)) {
                    if(generation!=loadGeneration||Thread.currentThread().isInterrupted())return;
                    if (r == null || r.activityInfo == null) continue;
                    String id = r.activityInfo.packageName;
                    if (!excluded.contains(id) && !seen.contains(id)) {
                        try {
                            apps.tiles.add(applicationTile(r, autoCompose, pendingCompose));
                            presentMemberVolumeUuids.put(id, resolveAppVolumeUuid(storageManager, r.activityInfo.applicationInfo));
                            seen.add(id);
                        } catch (Exception | OutOfMemoryError e) {
                            Diagnostics.event("APP_TILE_FAILED");
                        }
                    }
                }
                for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
                    if(generation!=loadGeneration||Thread.currentThread().isInterrupted())return;
                    if (r == null || r.activityInfo == null) continue;
                    String id = r.activityInfo.packageName;
                    if (!excluded.contains(id) && !seen.contains(id)) {
                        try {
                            Tile t = applicationTile(r, autoCompose, pendingCompose);
                            presentMemberVolumeUuids.put(id, resolveAppVolumeUuid(storageManager, r.activityInfo.applicationInfo));
                            seen.add(id);
                            if (id.equals("com.xiaomi.mitv.tvplayer") || id.equals("com.mitv.tvplayer")) apps.tiles.add(t);
                            else others.tiles.add(t);
                        } catch (Exception | OutOfMemoryError e) {
                            Diagnostics.event("APP_TILE_FAILED");
                        }
                    }
                }
                String tvPlayer = "com.xiaomi.mitv.tvplayer";
                if (!seen.contains(tvPlayer)) {
                    for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).setPackage(tvPlayer), 0)) {
                        if (r != null && r.activityInfo != null && r.activityInfo.exported && !seen.contains(tvPlayer)) {
                            try {
                                apps.tiles.add(applicationTile(r, autoCompose, pendingCompose));
                                presentMemberVolumeUuids.put(tvPlayer, resolveAppVolumeUuid(storageManager, r.activityInfo.applicationInfo));
                                seen.add(tvPlayer);
                                break;
                            } catch (Exception | OutOfMemoryError e) {
                                Diagnostics.event("APP_TILE_FAILED");
                            }
                        }
                    }
                }
                for(String id:host.cards.set("manual_apps")) {
                    if(generation!=loadGeneration||Thread.currentThread().isInterrupted())return;
                    try {
                        ComponentName component=ComponentName.unflattenFromString(host.cards.manual(id));
                        if(component==null || !component.getPackageName().equals(id) || id.equals(host.getPackageName()))continue;
                        ActivityInfo info=pm.getActivityInfo(component,PackageManager.MATCH_DISABLED_COMPONENTS);
                        if(!AppLibrary.launchable(host,info))continue;
                        ResolveInfo resolved=new ResolveInfo();
                        resolved.activityInfo=info;
                        for(Iterator<Tile> it=apps.tiles.iterator();it.hasNext();)if(it.next().id.equals(id))it.remove();
                        for(Iterator<Tile> it=others.tiles.iterator();it.hasNext();)if(it.next().id.equals(id))it.remove();
                        apps.tiles.add(applicationTile(resolved, autoCompose, pendingCompose));
                        presentMemberVolumeUuids.put(id, resolveAppVolumeUuid(storageManager, info.applicationInfo));
                        seen.add(id);
                    } catch(PackageManager.NameNotFoundException|RuntimeException ignored) { }
                }
                final List<String> otherOrder = Arrays.asList(host.preferences.getString("order_other", "")
                        .split("\\|"));
                Collections.sort(others.tiles, (a, b) -> {
                    int ai = otherOrder.indexOf(a.id), bi = otherOrder.indexOf(b.id);
                    if (ai < 0) ai = 1000;
                    if (bi < 0) bi = 1000;
                    return ai != bi ? ai - bi : a.label.compareToIgnoreCase(b.label);
                });
                appDiscoverySucceeded = !seen.isEmpty();
            } catch (Exception ex) {
                android.util.Log.e("TVHome", "Application discovery", ex);
            }
            boolean tvInputListNonEmpty = false;
            LinkedHashMap<String, String> livePassthroughLabels = new LinkedHashMap<>();
            try {
                TvInputManager manager = (TvInputManager) host.getSystemService(Context.TV_INPUT_SERVICE);
                if (manager != null) {
                    List<TvInputInfo> tvList = manager.getTvInputList();
                    if (tvList != null && !tvList.isEmpty()) {
                        tvInputListNonEmpty = true;
                        for (TvInputInfo info : tvList) {
                            if (info.isPassthroughInput() && !info.isHidden(host)) {
                                Tile t = new Tile();
                                t.kind = 1;
                                t.id = info.getId();
                                CharSequence rawSysCs = info.loadLabel(host);
                                String rawSysLabel = rawSysCs == null ? "" : rawSysCs.toString();
                                CharSequence custom = info.loadCustomLabel(host);
                                t.label = (custom == null || custom.length() == 0) ? rawSysLabel : custom.toString();
                                t.intent = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(t.id))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                                inputs.tiles.add(t);
                                String portProbeLabel = InputSourcePolicy.extractHdmiPort(t.id, rawSysLabel) > 0
                                        ? rawSysLabel : t.label;
                                livePassthroughLabels.put(t.id, portProbeLabel);
                            }
                        }
                    }
                }
            } catch (Exception ex) {
                android.util.Log.i("TVHome", "Inputs not exposed by this device", ex);
            }
            if (!livePassthroughLabels.isEmpty()) {
                host.cards.reconcileHdmiInputs(livePassthroughLabels, host.preferences);
            }
            if (inputs.tiles.isEmpty()) {
                // F3 厂商信号源显式 Intent 兜底探测（仅在 TvInputManager 返回空列表时触发；探测失败则不显示）：
                // - 小米 / Redmi（待实测）：
                //     com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.MainActivity（待实测）
                //     com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.AtvActivity（待实测）
                //     com.mitv.tvplayer/com.mitv.tvplayer.MainActivity（待实测）
                // - 海信 / VIDAA（待实测）：
                //     com.jamdeo.tv.livetv/com.jamdeo.tv.livetv.LiveTvActivity（待实测）
                //     com.hisense.tv.source/com.hisense.tv.source.SourceActivity（待实测）
                //     com.hisense.tv.livetv/com.hisense.tv.livetv.LiveTvActivity（待实测）
                // - 海思 / TPV（待实测）：
                //     com.hisilicon.tvui/com.hisilicon.tvui.MainActivity（待实测）
                //     com.hisilicon.android.tv/com.hisilicon.android.tv.MainActivity（待实测）
                //     org.droidtv.playtv/org.droidtv.playtv.PlayTvActivity（待实测）
                //     com.tpv.source/com.tpv.source.SourceActivity（待实测）
                probeOemInputFallbacks(pm, inputs);
            }
            for (Tile t : apps.tiles) t.defaultShelf = 0;
            for (Tile t : inputs.tiles) t.defaultShelf = 1;
            for (Tile t : others.tiles) t.defaultShelf = 2;
            ArrayList<Tile> catalog = new ArrayList<>();
            catalog.addAll(apps.tiles);
            catalog.addAll(inputs.tiles);
            catalog.addAll(others.tiles);
            AutoLaunchPolicy.Target autoTarget = AutoLaunchPolicy.read(host.preferences);
            if (!autoTarget.isEmpty() && autoTarget.kind == AutoLaunchPolicy.KIND_APP) {
                String pkg = AutoLaunchPolicy.packageNameOf(autoTarget.id);
                try {
                    pm.getApplicationInfo(pkg, 0);
                } catch (PackageManager.NameNotFoundException missing) {
                    AutoLaunchPolicy.clear(host.preferences);
                    Diagnostics.event("AUTO_LAUNCH_CLEARED_MISSING");
                } catch (RuntimeException ignored) {}
            }
            Row favorites = new Row("收藏", "\ue838");
            LinkedHashMap<String, Tile> catalogById = new LinkedHashMap<>();
            for (Tile tile : catalog) {
                tile.label = host.cards.name(tile.id, tile.label);
                tile.pinned=host.cards.contains("pinned",tile.id);
                if (tile.kind == 1) tile.inputIcon = host.cards.inputIcon(tile.id);
                CardStore.Dimensions dim = host.cards.dimensions(tile.id);
                tile.customWidth = dim.width;
                tile.customHeight = dim.height;
                tile.customDepth = dim.depth;
                tile.customRadius = dim.radius;
                String style = host.cards.cover(tile.id);
                if (style.equals("image")) {
                    Bitmap custom = host.cards.loadImage(tile.id);
                    if (custom != null) {
                        tile.artwork = custom;
                        tile.banner = true;
                    }
                } else if (!style.equals("original")) {
                    tile.artwork = null;
                    tile.banner = false;
                    tile.tint = style.equals("blue") ? 0xFF183857 : style.equals("green") ? 0xFF194A43 : style.equals("amber") ? 0xFF63432C : 0xFF302D45;
                    tile.glyph = tile.kind == 1 ? "\ue333" : "\ue5c3";
                }
                if (!catalogById.containsKey(tile.id)) catalogById.put(tile.id, tile);
                if (host.cards.contains("favorites", tile.id) && !host.cards.contains("hidden", tile.id)) favorites.tiles.add(copyTile(tile));
            }
            Set<String> tvAdd = host.cards.set(ShelfGroupModel.PREF_TV_ADD);
            Set<String> tvRemove = host.cards.set(ShelfGroupModel.PREF_TV_REMOVE);
            Set<String> otherRemove = host.cards.set(ShelfGroupModel.PREF_OTHER_REMOVE);
            if (!tvRemove.isEmpty()) {
                for (Iterator<Tile> it = apps.tiles.iterator(); it.hasNext(); ) {
                    String tid = it.next().id;
                    if (tvRemove.contains(tid) && !tvAdd.contains(tid)) it.remove();
                }
            }
            if (!tvAdd.isEmpty()) {
                HashSet<String> inApps = new HashSet<>();
                for (Tile t : apps.tiles) inApps.add(t.id);
                for (String addId : tvAdd) {
                    if (!inApps.contains(addId)) {
                        Tile src = catalogById.get(addId);
                        if (src != null) {
                            apps.tiles.add(copyTile(src));
                            inApps.add(addId);
                        }
                    }
                }
            }
            if (!otherRemove.isEmpty()) {
                for (Iterator<Tile> it = others.tiles.iterator(); it.hasNext(); ) {
                    if (otherRemove.contains(it.next().id)) it.remove();
                }
            }
            for (Row r : Arrays.asList(apps, inputs, others)) {
                Iterator<Tile> iterator = r.tiles.iterator();
                while (iterator.hasNext()) if (host.cards.contains("hidden", iterator.next().id)) iterator.remove();
            }
            boolean externalStorageMounted = FolderModel.isExternalStorageMounted(
                    android.os.Environment.getExternalStorageState());
            HashSet<String> existingMemberIds = new HashSet<>(catalog.size());
            for (Tile t : catalog) {
                if (t != null && t.id != null) existingMemberIds.add(t.id);
            }
            final StorageManager smRef = storageManager;
            final HashMap<String, String> volumeStatesByUuid = new HashMap<>();
            final HashSet<String> mountedVolumeUuids = new HashSet<>();
            snapshotStorageVolumes(smRef, volumeStatesByUuid, mountedVolumeUuids);
            long nowElapsedMs = android.os.SystemClock.elapsedRealtime();
            String bootRoundKey = HomeSetup.currentBootRoundKey(host);
            host.cards.pruneUninstalledFolderMembers(existingMemberIds,
                    externalStorageMounted, appDiscoverySucceeded, tvInputListNonEmpty,
                    nowElapsedMs, bootRoundKey, presentMemberVolumeUuids,
                    (memberId, rememberedVol) -> isMemberAppVolumeMounted(
                            pm, smRef, externalStorageMounted, volumeStatesByUuid, mountedVolumeUuids,
                            memberId, rememberedVol));
            Map<String, List<String>> folders = host.cards.allFolders();
            if (!folders.isEmpty()) {
                applyFoldersToRow(apps, folders);
                applyFoldersToRow(inputs, folders);
                applyFoldersToRow(others, folders);
            }
            sortSaved(inputs);
            sortSaved(favorites);
            sortSaved(others);
            AppOrder.sort(apps.tiles,host.preferences,host.cards);
            LinkedHashMap<String, Row> rowsById = new LinkedHashMap<>();
            rowsById.put(ShelfGroupModel.GROUP_MY_APPS, apps);
            rowsById.put(ShelfGroupModel.GROUP_FAVORITES, favorites);
            rowsById.put(ShelfGroupModel.GROUP_INPUTS, inputs);
            rowsById.put(ShelfGroupModel.GROUP_OTHER, others);
            for (String gid : host.cards.customGroupIds()) {
                Row custom = new Row(host.cards.shelfGroupTitle(gid), "\ue2c7", ShelfGroupModel.rowOrderKey(gid));
                for (String memberId : host.cards.customGroupMembers(gid)) {
                    if (host.cards.contains("hidden", memberId)) continue;
                    Tile src = catalogById.get(memberId);
                    if (src != null) custom.tiles.add(copyTile(src));
                }
                sortSaved(custom);
                rowsById.put(gid, custom);
            }
            Set<String> hiddenShelves = host.cards.hiddenBuiltins();
            for (String gid : host.cards.shelfOrder()) {
                if (ShelfGroupModel.isBuiltinGroupId(gid) && hiddenShelves.contains(gid)) continue;
                Row candidate = rowsById.get(gid);
                if (candidate == null) continue;
                if (ShelfGroupModel.GROUP_MY_APPS.equals(gid)
                        || ShelfGroupModel.isCustomGroupId(gid)
                        || !candidate.tiles.isEmpty()) {
                    result.add(candidate);
                }
            }
            if (result.isEmpty()) result.add(apps);
            host.handler.post(() -> {
                if (!host.isDestroyed() && generation == loadGeneration) {
                    host.allTiles.clear();
                    host.allTiles.addAll(catalog);
                    host.home.rows = result;
                    // Pinning, hiding or uninstalling from the drawer refreshes these rows
                    // in the background. Keep the header slot the user is navigating.
                    boolean keepHeader=host.home.row==-1&&host.focusAfterLoad==null;
                    if(!keepHeader)host.home.resetToApps();
                    if (!keepHeader && focusedId != null) {
                        for (int i = 0; i < result.size(); i++) if (result.get(i).orderKey.equals(focusedRow)) {
                            Row r = result.get(i);
                            for (int j = 0; j < r.tiles.size(); j++) if (r.tiles.get(j).id.equals(focusedId)) {
                                host.home.row = i;
                                r.selected = j;
                            }
                        }
                    }
                    if(host.focusAfterLoad!=null){
                        boolean focused=false;
                        if(focusedRow!=null){
                            for(int i=0;i<result.size();i++)if(result.get(i).orderKey.equals(focusedRow))for(int j=0;j<result.get(i).tiles.size();j++)if(result.get(i).tiles.get(j).id.equals(host.focusAfterLoad)){
                                host.home.row=i;
                                result.get(i).selected=j;
                                focused=true;
                            }
                        }
                        if(!focused)for(int i=0;i<result.size();i++)if(result.get(i).orderKey.equals("order_tv"))for(int j=0;j<result.get(i).tiles.size();j++)if(result.get(i).tiles.get(j).id.equals(host.focusAfterLoad)){
                            host.home.row=i;
                            result.get(i).selected=j;
                        }
                        host.focusAfterLoad=null;
                    }
                    host.home.ensureVisible();
                    host.home.animateFocus();
                    host.home.describeFocus();
                    host.home.invalidate();
                    if(host.phone!=null)host.phone.catalogChanged();
                    for (ComposeTask task : pendingCompose) {
                        TileComposer.composeAsync(task.packageName, task.cacheKey, task.iconBitmap, task.label, task.lean,
                                composed -> host.handler.post(() -> {
                                    if (host.isDestroyed() || generation != loadGeneration) return;
                                    if (!host.appearance().getBoolean("auto_compose_tiles", true)) return;
                                    if (!"original".equals(host.cards.cover(task.packageName))) return;
                                    applyCoverImage(task.packageName, composed);
                                }));
                    }
                }
            });
        });
    }

    private static void snapshotStorageVolumes(StorageManager sm,
                                               Map<String, String> volumeStatesByUuid,
                                               Set<String> mountedVolumeUuids) {
        if (sm == null || android.os.Build.VERSION.SDK_INT < 24) return;
        try {
            List<StorageVolume> volumes = sm.getStorageVolumes();
            if (volumes == null) return;
            for (StorageVolume vol : volumes) {
                if (vol == null) continue;
                String uuid = vol.getUuid();
                String state = vol.getState();
                if (uuid != null && !uuid.isEmpty()) {
                    volumeStatesByUuid.put(uuid.toLowerCase(Locale.ROOT), state == null ? "" : state);
                    if (FolderModel.isVolumeStateMounted(state)) {
                        mountedVolumeUuids.add(uuid);
                    }
                }
            }
        } catch (Exception | NoSuchMethodError ignored) {}
    }

    private static String resolveAppVolumeUuid(StorageManager sm, ApplicationInfo ai) {
        if (ai == null) return "";
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            try {
                UUID storageUuid = ai.storageUuid;
                if (storageUuid != null) {
                    return StorageManager.UUID_DEFAULT.equals(storageUuid) ? "" : storageUuid.toString();
                }
            } catch (Exception | NoSuchFieldError ignored) {}
        }
        if (android.os.Build.VERSION.SDK_INT >= 24 && sm != null && ai.sourceDir != null && !ai.sourceDir.isEmpty()) {
            try {
                StorageVolume vol = sm.getStorageVolume(new File(ai.sourceDir));
                if (vol != null && !vol.isPrimary() && vol.getUuid() != null && !vol.getUuid().isEmpty()) {
                    return vol.getUuid();
                }
            } catch (Exception | NoSuchMethodError ignored) {}
        }
        return "";
    }

    private static boolean isMemberAppVolumeMounted(PackageManager pm,
                                                    StorageManager sm,
                                                    boolean primaryStorageMounted,
                                                    Map<String, String> volumeStatesByUuid,
                                                    Set<String> mountedVolumeUuids,
                                                    String memberId,
                                                    String rememberedVolumeUuid) {
        if (!primaryStorageMounted) return false;
        ApplicationInfo ai = null;
        try {
            int flags = android.os.Build.VERSION.SDK_INT >= 24
                    ? PackageManager.MATCH_UNINSTALLED_PACKAGES
                    : PackageManager.GET_UNINSTALLED_PACKAGES;
            ai = pm.getApplicationInfo(memberId, flags);
        } catch (Exception ignored) {}

        String defaultUuid = null;
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            try {
                defaultUuid = StorageManager.UUID_DEFAULT.toString();
            } catch (Exception | NoSuchFieldError ignored) {}
        }

        String targetUuid = null;
        String directState = null;
        if (ai != null) {
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                try {
                    if (ai.storageUuid != null && !StorageManager.UUID_DEFAULT.equals(ai.storageUuid)) {
                        targetUuid = ai.storageUuid.toString();
                    }
                } catch (Exception | NoSuchFieldError ignored) {}
            }
            if (ai.sourceDir != null && !ai.sourceDir.isEmpty()) {
                File srcFile = new File(ai.sourceDir);
                if (android.os.Build.VERSION.SDK_INT >= 24 && sm != null) {
                    try {
                        StorageVolume sv = sm.getStorageVolume(srcFile);
                        if (sv != null) {
                            directState = sv.getState();
                            if ((targetUuid == null || targetUuid.isEmpty())
                                    && !sv.isPrimary() && sv.getUuid() != null && !sv.getUuid().isEmpty()) {
                                targetUuid = sv.getUuid();
                            }
                        }
                    } catch (Exception | NoSuchMethodError ignored) {}
                } else if ((ai.flags & ApplicationInfo.FLAG_EXTERNAL_STORAGE) != 0) {
                    try {
                        String envState = android.os.Environment.getExternalStorageState(srcFile);
                        if (envState != null && !android.os.Environment.MEDIA_UNKNOWN.equals(envState)) {
                            directState = envState;
                        }
                    } catch (Exception ignored) {}
                }
            }
            if ((targetUuid == null || targetUuid.isEmpty())
                    && (ai.flags & ApplicationInfo.FLAG_EXTERNAL_STORAGE) != 0
                    && rememberedVolumeUuid != null && !rememberedVolumeUuid.isEmpty()) {
                targetUuid = rememberedVolumeUuid;
            }
        } else if (rememberedVolumeUuid != null && !rememberedVolumeUuid.isEmpty()) {
            targetUuid = rememberedVolumeUuid;
        }

        if (targetUuid != null && !targetUuid.isEmpty()
                && (defaultUuid == null || !targetUuid.equalsIgnoreCase(defaultUuid))) {
            if (directState == null) {
                String mapped = volumeStatesByUuid.get(targetUuid.toLowerCase(Locale.ROOT));
                if (mapped != null && !mapped.isEmpty()) {
                    directState = mapped;
                }
            }
            if (directState == null && android.os.Build.VERSION.SDK_INT >= 26 && sm != null) {
                try {
                    File expandRoot = new File("/mnt/expand/" + targetUuid);
                    if (expandRoot.isDirectory()) {
                        UUID resolved = sm.getUuidForPath(expandRoot);
                        if (resolved != null && targetUuid.equalsIgnoreCase(resolved.toString())) {
                            directState = FolderModel.MEDIA_MOUNTED;
                        }
                    }
                } catch (Exception | NoSuchMethodError ignored) {}
            }
        }

        return FolderModel.isMemberVolumeMounted(
                targetUuid, defaultUuid, primaryStorageMounted, directState, mountedVolumeUuids);
    }

    private void probeOemInputFallbacks(PackageManager pm, Row inputs) {
        List<InputSourcePolicy.FallbackCandidate> candidates = InputSourcePolicy.candidatesForDevice(
                android.os.Build.MANUFACTURER, android.os.Build.BRAND,
                android.os.Build.HARDWARE, android.os.Build.BOARD);
        for (InputSourcePolicy.FallbackCandidate c : candidates) {
            try {
                Intent intent = new Intent(Intent.ACTION_MAIN)
                        .setComponent(new ComponentName(c.packageName, c.className))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ResolveInfo resolved = pm.resolveActivity(intent, 0);
                if (resolved == null || resolved.activityInfo == null) continue;
                ActivityInfo ai = resolved.activityInfo;
                if (!AppEntries.launchable(host, ai)) continue;
                Tile t = new Tile();
                t.kind = 1;
                t.id = c.cardId();
                CharSequence resolvedLabel = resolved.loadLabel(pm);
                t.label = (resolvedLabel != null && resolvedLabel.length() > 0)
                        ? resolvedLabel.toString() : c.defaultLabel;
                t.intent = intent;
                inputs.tiles.add(t);
            } catch (Exception ignored) { }
        }
    }

    private void applyFoldersToRow(Row row, Map<String, List<String>> folders) {
        if (row == null || row.tiles.isEmpty() || folders == null || folders.isEmpty()) return;
        LinkedHashMap<String, Tile> byId = new LinkedHashMap<>();
        for (Tile t : row.tiles) {
            if (t != null && t.id != null) byId.put(t.id, t);
        }
        HashSet<String> foldedMemberIds = new HashSet<>();
        LinkedHashMap<String, Tile> insertAtFirstMember = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : folders.entrySet()) {
            String folderId = entry.getKey();
            ArrayList<Tile> children = new ArrayList<>();
            String firstMemberId = null;
            for (String memberId : entry.getValue()) {
                Tile child = byId.get(memberId);
                if (child != null) {
                    children.add(child);
                    if (firstMemberId == null) firstMemberId = memberId;
                }
            }
            if (!FolderModel.shouldDisplayAsFolder(children.size()) || firstMemberId == null) continue;
            Tile folderTile = new Tile();
            folderTile.id = folderId;
            folderTile.kind = Tile.KIND_FOLDER;
            folderTile.label = host.cards.name(folderId, FolderModel.DEFAULT_TITLE);
            folderTile.pinned = host.cards.contains("pinned", folderId);
            CardStore.Dimensions dim = host.cards.dimensions(folderId);
            folderTile.customWidth = dim.width;
            folderTile.customHeight = dim.height;
            folderTile.customDepth = dim.depth;
            folderTile.customRadius = dim.radius;
            folderTile.folderChildren.addAll(children);
            insertAtFirstMember.put(firstMemberId, folderTile);
            for (Tile child : children) foldedMemberIds.add(child.id);
        }
        if (foldedMemberIds.isEmpty()) return;
        ArrayList<Tile> next = new ArrayList<>(row.tiles.size());
        for (Tile t : row.tiles) {
            Tile folderTile = insertAtFirstMember.get(t.id);
            if (folderTile != null) next.add(folderTile);
            if (!foldedMemberIds.contains(t.id)) next.add(t);
        }
        row.tiles = next;
    }

    private Tile copyTile(Tile source) {
        Tile t = new Tile();
        t.id = source.id;
        t.label = source.label;
        t.intent = source.intent;
        t.pinned = source.pinned;
        t.artwork = source.artwork;
        t.banner = source.banner;
        t.kind = source.kind;
        t.defaultShelf = source.defaultShelf;
        t.tint = source.tint;
        t.glyph = source.glyph;
        t.inputIcon = source.inputIcon;
        t.customWidth = source.customWidth;
        t.customHeight = source.customHeight;
        t.customDepth = source.customDepth;
        t.customRadius = source.customRadius;
        return t;
    }

    void applyDimensions(String id, CardStore.Dimensions dim) {
        if (id == null || dim == null) return;
        for (Tile t : host.allTiles) if (id.equals(t.id)) copyDimensions(t, dim);
        for (Row r : host.home.rows) {
            for (Tile t : r.tiles) {
                if (id.equals(t.id)) copyDimensions(t, dim);
                if (t.isFolder()) {
                    for (Tile child : t.folderChildren) if (id.equals(child.id)) copyDimensions(child, dim);
                }
            }
        }
        host.home.ensureVisible();
        host.home.animateFocus();
        host.home.invalidate();
    }

    private static void copyDimensions(Tile t, CardStore.Dimensions dim) {
        t.customWidth = dim.width;
        t.customHeight = dim.height;
        t.customDepth = dim.depth;
        t.customRadius = dim.radius;
        t.displayLabel = null;
        t.coverLabel = null;
    }

    void applyCoverImage(String id, Bitmap bmp) {
        if (id == null || bmp == null) return;
        for (Tile t : host.allTiles) if (id.equals(t.id)) assignCoverImage(t, bmp);
        for (Row r : host.home.rows) {
            for (Tile t : r.tiles) {
                if (id.equals(t.id)) assignCoverImage(t, bmp);
                if (t.isFolder()) {
                    for (Tile child : t.folderChildren) if (id.equals(child.id)) assignCoverImage(child, bmp);
                }
            }
        }
        host.home.invalidate();
    }

    private static void assignCoverImage(Tile t, Bitmap bmp) {
        t.artwork = bmp;
        t.banner = true;
        t.shader = null;
        t.tint = 0;
    }
    private void sortSaved(Row row) {
        final List<String> order = Arrays.asList(host.preferences.getString(row.orderKey, "").split("\\|"));
        final List<String> pinOrder = host.cards.pinOrder();
        Collections.sort(row.tiles, (a, b) -> {
            if(a.pinned!=b.pinned)return a.pinned?-1:1;
            if(a.pinned){
                int ap=pinOrder.indexOf(a.id),bp=pinOrder.indexOf(b.id);
                if(ap<0)ap=Integer.MAX_VALUE;
                if(bp<0)bp=Integer.MAX_VALUE;
                if(ap!=bp)return Integer.compare(ap,bp);
            }
            int ai = order.indexOf(a.id), bi = order.indexOf(b.id);
            if (ai < 0) ai = 1000;
            if (bi < 0) bi = 1000;
            return ai == bi ? a.label.compareToIgnoreCase(b.label) : ai-bi;
        });
    }

    void sortCurrent() {
        for(Row r:host.home.rows)if(r.orderKey.equals("order_tv")&&!r.tiles.isEmpty()) {
            String focused=r.tiles.get(r.selected).id;
            AppOrder.sort(r.tiles,host.preferences,host.cards);
            for(int i=0;i<r.tiles.size();i++)if(r.tiles.get(i).id.equals(focused))r.selected=i;
        }
        host.home.ensureVisible();
        host.home.animateFocus();
        host.home.describeFocus();
    }
}
