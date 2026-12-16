// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Main-thread bridge between RemoteSessionServer and MarcoTV's HomeView / MainActivity.
 * Every state-mutating command re-verifies foreground visibility, window focus, absence of
 * blocking overlays/dialogs/screensaver/move-mode, and revision counters at execution time.
 */
final class RemoteTvFocusAdapter {
    private final MainActivity host;
    private final RemoteTvStateModel model = new RemoteTvStateModel();
    private final RemoteSessionServer.Clock clock;
    private volatile RemoteSessionServer server;

    private String lastPushedSurface = "";
    private int lastPushedFocusRev = -1;
    private int lastPushedLayoutRev = -1;
    private int lastPushedStateRev = -1;
    private boolean dispatchingRemoteKey = false;

    RemoteTvFocusAdapter(MainActivity host, RemoteSessionServer.Clock clock) {
        this.host = host;
        this.clock = clock;
    }

    void attachServer(RemoteSessionServer server) {
        this.server = server;
    }

    int focusRevision() {
        return model.focusRevision();
    }

    int layoutRevision() {
        return model.layoutRevision();
    }

    int stateRevision() {
        return model.stateRevision();
    }

    /** Called on UI thread when physical remote moves focus on HomeView. */
    void onLocalFocusChanged() {
        if (dispatchingRemoteKey) return;
        syncFromHomeUiThread(true, false);
        pushStateIfChangedUiThread();
    }

    /** Called on UI thread when app catalog, shelf groups, or card order changes. */
    void onLayoutChanged() {
        syncFromHomeUiThread(true, true);
        pushStateIfChangedUiThread();
    }

    /** Called on UI thread when dialogs, overlays, screensaver, or activity focus changes. */
    void onSurfaceChanged() {
        syncFromHomeUiThread(false, false);
        pushStateIfChangedUiThread();
    }

    Map<String, Object> readStatePayloadThreadSafe() {
        return runOnMainSync(500, () -> {
            syncFromHomeUiThread(false, false);
            return buildEnrichedStatePayloadUiThread();
        }, model.statePayload());
    }

    RemoteSessionServer.CommandResult executeCommandFromServerThread(
            final String cmdType,
            final Map<String, Object> payload,
            final long recvMonoMs,
            final int deadlineMs) {
        long remaining = Math.max(50L, deadlineMs - Math.max(0L, clock.monoMs() - recvMonoMs));
        RemoteSessionServer.CommandResult fallbackExpired = new RemoteSessionServer.CommandResult(
                "rejected", "expired",
                model.focusRevision(), model.layoutRevision(), model.stateRevision(), null);

        return runOnMainSync(remaining, () -> {
            if (clock.monoMs() - recvMonoMs >= deadlineMs) {
                return new RemoteSessionServer.CommandResult(
                        "rejected", "expired",
                        model.focusRevision(), model.layoutRevision(), model.stateRevision(), null);
            }
            syncFromHomeUiThread(false, false);
            return executeOnUiThread(cmdType, payload);
        }, fallbackExpired);
    }

    private RemoteSessionServer.CommandResult executeOnUiThread(String cmdType, Map<String, Object> payload) {
        if ("tv.focus.snapshot".equals(cmdType)) {
            if ("blocked".equals(model.surface())) {
                return new RemoteSessionServer.CommandResult(
                        "rejected", "unsupported_surface",
                        model.focusRevision(), model.layoutRevision(), model.stateRevision(), null);
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("tvState", enrichedTvStateUiThread());
            return new RemoteSessionServer.CommandResult(
                    "applied", null,
                    model.focusRevision(), model.layoutRevision(), model.stateRevision(), data);
        }
        if ("media.snapshot".equals(cmdType)
                || "media.command".equals(cmdType)
                || "media.selectEpisode".equals(cmdType)
                || "media.switchChannel".equals(cmdType)
                || "media.searchCommit".equals(cmdType)) {
            return model.execute(cmdType, payload);
        }
        if ("blocked".equals(model.surface()) || host.home == null) {
            return new RemoteSessionServer.CommandResult(
                    "rejected", "unsupported_surface",
                    model.focusRevision(), model.layoutRevision(), model.stateRevision(), null);
        }

        host.armIdle();

        if ("tv.catalog".equals(cmdType)) {
            return executeTvCatalogUiThread(payload);
        }

        if ("tv.card.launch".equals(cmdType)) {
            return executeTvCardLaunchUiThread(payload);
        }

        if ("tv.action".equals(cmdType)) {
            return executeTvActionUiThread(payload);
        }

        if ("browse".equals(model.surface())) {
            return executeBrowseOnUiThread(cmdType, payload);
        }

        if ("nav.step".equals(cmdType)) {
            RemoteSessionServer.CommandResult res = model.execute(cmdType, payload);
            if ("applied".equals(res.result)) {
                applyModelPositionToHomeUiThread(RemoteProtocolV1Codec.asString(payload, "dir"));
                syncFromHomeUiThread(false, false);
                recordPushedRevisions();
                return new RemoteSessionServer.CommandResult(
                        "applied", null,
                        model.focusRevision(), model.layoutRevision(), model.stateRevision(),
                        enrichedTvStateUiThread());
            }
            return res;
        }

        if ("tv.card.activate".equals(cmdType)) {
            RemoteSessionServer.CommandResult res = model.execute(cmdType, payload);
            if ("applied".equals(res.result)) {
                Tile target = currentSelectedTileUiThread();
                if (target != null) {
                    KeySoundPolicy.playClick(host.home, host.home.appearanceCache.keySoundEnabled);
                    host.launch(target);
                }
                recordPushedRevisions();
                scheduleSurfaceSyncUiThread();
            }
            return res;
        }

        if ("tv.group.switch".equals(cmdType)) {
            Map<String, Object> normalized = normalizeGroupSwitchPayloadUiThread(payload);
            RemoteSessionServer.CommandResult res = model.execute(cmdType, normalized);
            if ("applied".equals(res.result)) {
                int targetRow = model.groupIndex();
                if (targetRow >= 0 && targetRow < host.home.rows.size()) {
                    host.home.headerMenu.onLeaveTopRow();
                    host.home.row = targetRow;
                    Row r = host.home.rows.get(targetRow);
                    r.selected = 0;
                    host.home.ensureVisible();
                    host.home.animateFocus();
                    host.home.describeFocus();
                    host.home.invalidate();
                    KeySoundPolicy.playNavigation(
                            host.home, host.home.appearanceCache.keySoundEnabled, android.view.KeyEvent.KEYCODE_DPAD_DOWN);
                }
                syncFromHomeUiThread(false, false);
                recordPushedRevisions();
                return new RemoteSessionServer.CommandResult(
                        "applied", null,
                        model.focusRevision(), model.layoutRevision(), model.stateRevision(),
                        enrichedTvStateUiThread());
            }
            return res;
        }

        if ("nav.action".equals(cmdType)) {
            String action = RemoteProtocolV1Codec.asString(payload, "action");
            RemoteSessionServer.CommandResult res = model.execute(cmdType, payload);
            if ("applied".equals(res.result)) {
                if ("confirm".equals(action)) {
                    Tile target = currentSelectedTileUiThread();
                    if (target != null) {
                        KeySoundPolicy.playClick(host.home, host.home.appearanceCache.keySoundEnabled);
                        host.launch(target);
                    }
                } else if ("home".equals(action)) {
                    host.home.resetToApps();
                    syncFromHomeUiThread(true, false);
                } else if ("back".equals(action)) {
                    if (host.home.row != 0 || (host.home.row == 0 && !host.home.rows.isEmpty() && host.home.rows.get(0).selected != 0)) {
                        host.home.resetToApps();
                        syncFromHomeUiThread(true, false);
                    }
                } else if ("menu".equals(action)) {
                    host.settings();
                }
                syncFromHomeUiThread(false, false);
                pushStateIfChangedUiThread();
                scheduleSurfaceSyncUiThread();
                return new RemoteSessionServer.CommandResult(
                        "applied", null,
                        model.focusRevision(), model.layoutRevision(), model.stateRevision(),
                        res.data);
            }
            return res;
        }

        return model.execute(cmdType, payload);
    }

    private RemoteSessionServer.CommandResult executeBrowseOnUiThread(String cmdType, Map<String, Object> payload) {
        if ("nav.step".equals(cmdType)) {
            RemoteSessionServer.CommandResult res = model.execute(cmdType, payload);
            if ("applied".equals(res.result)) {
                String dir = RemoteProtocolV1Codec.asString(payload, "dir");
                dispatchingRemoteKey = true;
                try {
                    dispatchBrowseStepUiThread(dir);
                } finally {
                    dispatchingRemoteKey = false;
                }
                recordPushedRevisions();
                scheduleSurfaceSyncUiThread();
                return new RemoteSessionServer.CommandResult(
                        "applied", null,
                        model.focusRevision(), model.layoutRevision(), model.stateRevision(),
                        res.data);
            }
            return res;
        }
        if ("nav.action".equals(cmdType)) {
            String action = RemoteProtocolV1Codec.asString(payload, "action");
            RemoteSessionServer.CommandResult res = model.execute(cmdType, payload);
            if ("applied".equals(res.result)) {
                dispatchingRemoteKey = true;
                try {
                    dispatchBrowseActionUiThread(action);
                } finally {
                    dispatchingRemoteKey = false;
                }
                syncFromHomeUiThread(false, false);
                pushStateIfChangedUiThread();
                scheduleSurfaceSyncUiThread();
                return new RemoteSessionServer.CommandResult(
                        "applied", null,
                        model.focusRevision(), model.layoutRevision(), model.stateRevision(),
                        res.data);
            }
            return res;
        }
        return model.execute(cmdType, payload);
    }

    private RemoteSessionServer.CommandResult executeTvCatalogUiThread(Map<String, Object> payload) {
        String filterGroup = payload != null ? RemoteProtocolV1Codec.asString(payload, "group") : null;
        String rawQuery = payload != null ? RemoteProtocolV1Codec.asString(payload, "query") : null;
        String query = rawQuery != null ? rawQuery.trim().toLowerCase(java.util.Locale.ROOT) : "";
        Integer rawOffset = payload != null ? RemoteProtocolV1Codec.asExactInt(payload, "offset") : null;
        Integer rawLimit = payload != null ? RemoteProtocolV1Codec.asExactInt(payload, "limit") : null;
        int offset = rawOffset != null && rawOffset >= 0 ? rawOffset : 0;
        int limit = rawLimit != null ? Math.max(1, Math.min(60, rawLimit)) : 60;

        List<String> groups = new ArrayList<>();
        List<Map<String, Object>> matched = new ArrayList<>();
        java.util.Set<String> seenOpaqueIds = new java.util.HashSet<>();

        if (host.home != null && host.home.rows != null) {
            for (int rIdx = 0; rIdx < host.home.rows.size(); rIdx++) {
                Row r = host.home.rows.get(rIdx);
                String gName = groupLabelForRow(r, rIdx);
                if (!groups.contains(gName) && groups.size() < 24) {
                    groups.add(gName);
                }
                if (filterGroup != null && !filterGroup.isEmpty() && !filterGroup.equals(gName)) {
                    continue;
                }
                for (int cIdx = 0; cIdx < r.tiles.size(); cIdx++) {
                    Tile t = r.tiles.get(cIdx);
                    addCatalogTileIfMatched(t, gName, rIdx, cIdx, query, seenOpaqueIds, matched);
                }
            }
        }
        if ((filterGroup == null || filterGroup.isEmpty() || "全部应用".equals(filterGroup))
                && host.allTiles != null) {
            for (Tile t : host.allTiles) {
                addCatalogTileIfMatched(t, "全部应用", -1, -1, query, seenOpaqueIds, matched);
            }
        }

        int total = matched.size();
        int from = Math.min(offset, total);
        int maxEnd = Math.min(from + Math.min(48, limit), total);
        List<Map<String, Object>> page = new ArrayList<>();
        int byteBudget = 11000;
        for (int i = from; i < maxEnd; i++) {
            Map<String, Object> item = matched.get(i);
            int est = 96
                    + utf8Len((String) item.get("opaqueId"))
                    + utf8Len((String) item.get("label"))
                    + utf8Len((String) item.get("group"));
            if (!page.isEmpty() && byteBudget - est < 0) break;
            byteBudget -= est;
            page.add(item);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("groups", groups);
        data.put("total", total);
        data.put("offset", from);
        data.put("items", page);
        return new RemoteSessionServer.CommandResult(
                "applied", null,
                model.focusRevision(), model.layoutRevision(), model.stateRevision(), data);
    }

    private static int utf8Len(String s) {
        return s == null ? 0 : s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    private static void addCatalogTileIfMatched(
            Tile t,
            String groupName,
            int rowIdx,
            int colIdx,
            String query,
            java.util.Set<String> seenOpaqueIds,
            List<Map<String, Object>> out) {
        if (t == null) return;
        String oid = opaqueCardId(t);
        if (oid.isEmpty() || !seenOpaqueIds.add(oid)) return;
        String label = t.label != null ? t.label.trim() : "";
        if (label.isEmpty()) label = "应用";
        if (label.length() > 36) label = label.substring(0, 36);
        if (!query.isEmpty()
                && !label.toLowerCase(java.util.Locale.ROOT).contains(query)
                && !groupName.toLowerCase(java.util.Locale.ROOT).contains(query)) {
            return;
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("opaqueId", oid);
        item.put("label", label);
        item.put("group", groupName);
        item.put("kind", t.kind == Tile.KIND_INPUT ? "input" : (t.kind == Tile.KIND_FOLDER ? "folder" : "app"));
        item.put("row", rowIdx);
        item.put("col", colIdx);
        out.add(item);
    }

    private RemoteSessionServer.CommandResult executeTvCardLaunchUiThread(Map<String, Object> payload) {
        String targetOid = payload != null ? RemoteProtocolV1Codec.asString(payload, "opaqueId") : null;
        if (targetOid == null || targetOid.isEmpty()) {
            return new RemoteSessionServer.CommandResult(
                    "rejected", "invalid_payload",
                    model.focusRevision(), model.layoutRevision(), model.stateRevision(), null);
        }
        Tile found = null;
        int foundRow = -1;
        int foundCol = -1;
        if (host.home != null && host.home.rows != null) {
            for (int rIdx = 0; rIdx < host.home.rows.size() && found == null; rIdx++) {
                Row r = host.home.rows.get(rIdx);
                for (int cIdx = 0; cIdx < r.tiles.size(); cIdx++) {
                    Tile t = r.tiles.get(cIdx);
                    if (targetOid.equals(opaqueCardId(t))) {
                        found = t;
                        foundRow = rIdx;
                        foundCol = cIdx;
                        break;
                    }
                }
            }
        }
        if (found == null && host.allTiles != null) {
            for (Tile t : host.allTiles) {
                if (targetOid.equals(opaqueCardId(t))) {
                    found = t;
                    break;
                }
            }
        }
        if (found == null) {
            return new RemoteSessionServer.CommandResult(
                    "rejected", "stale_state",
                    model.focusRevision(), model.layoutRevision(), model.stateRevision(),
                    enrichedTvStateUiThread());
        }
        host.exitMenus();
        if (foundRow >= 0 && foundCol >= 0 && host.home != null && foundRow < host.home.rows.size()) {
            host.home.headerMenu.onLeaveTopRow();
            host.home.row = foundRow;
            Row r = host.home.rows.get(foundRow);
            if (foundCol < r.tiles.size()) r.selected = foundCol;
            host.home.ensureVisible();
            host.home.animateFocus();
            host.home.invalidate();
        }
        if (host.home != null) {
            KeySoundPolicy.playClick(host.home, host.home.appearanceCache.keySoundEnabled);
        }
        host.launch(found);
        syncFromHomeUiThread(true, false);
        recordPushedRevisions();
        scheduleSurfaceSyncUiThread();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("launchedOpaqueId", targetOid);
        data.put("label", found.label != null ? found.label : "");
        return new RemoteSessionServer.CommandResult(
                "applied", null,
                model.focusRevision(), model.layoutRevision(), model.stateRevision(), data);
    }

    private RemoteSessionServer.CommandResult executeTvActionUiThread(Map<String, Object> payload) {
        String action = payload != null ? RemoteProtocolV1Codec.asString(payload, "action") : null;
        if (action == null) {
            return new RemoteSessionServer.CommandResult(
                    "rejected", "invalid_payload",
                    model.focusRevision(), model.layoutRevision(), model.stateRevision(), null);
        }
        if ("controlCenter".equals(action)) {
            host.exitMenus();
            host.openControlCenter();
        } else if ("recents".equals(action)) {
            host.exitMenus();
            if (host.recents != null) host.recents.show();
        } else if ("allApps".equals(action)) {
            host.exitMenus();
            if (host.drawer != null) host.drawer.show();
        } else if ("settings".equals(action)) {
            host.exitMenus();
            host.settings();
        } else if ("screensaver".equals(action)) {
            host.exitMenus();
            if (host.home != null) host.home.setIdle(true);
        } else if ("home".equals(action)) {
            host.exitMenus();
            if (host.home != null) host.home.resetToApps();
        } else if ("volumeUp".equals(action) || "volumeDown".equals(action) || "toggleMute".equals(action)) {
            adjustTvVolumeUiThread(action);
        } else {
            return new RemoteSessionServer.CommandResult(
                    "rejected", "invalid_payload",
                    model.focusRevision(), model.layoutRevision(), model.stateRevision(), null);
        }
        syncFromHomeUiThread(false, false);
        pushStateIfChangedUiThread();
        scheduleSurfaceSyncUiThread();
        return new RemoteSessionServer.CommandResult(
                "applied", null,
                model.focusRevision(), model.layoutRevision(), model.stateRevision(),
                enrichedTvStateUiThread());
    }

    private void adjustTvVolumeUiThread(String action) {
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) host.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am == null) return;
            if ("volumeUp".equals(action)) {
                am.adjustStreamVolume(
                        android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.ADJUST_RAISE,
                        android.media.AudioManager.FLAG_SHOW_UI);
            } else if ("volumeDown".equals(action)) {
                am.adjustStreamVolume(
                        android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.ADJUST_LOWER,
                        android.media.AudioManager.FLAG_SHOW_UI);
            } else if ("toggleMute".equals(action)) {
                if (android.os.Build.VERSION.SDK_INT >= 23) {
                    am.adjustStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            android.media.AudioManager.ADJUST_TOGGLE_MUTE,
                            android.media.AudioManager.FLAG_SHOW_UI);
                } else {
                    int cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                    am.setStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            cur > 0 ? 0 : Math.max(1, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) / 3),
                            android.media.AudioManager.FLAG_SHOW_UI);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private Map<String, Object> enrichedTvStateUiThread() {
        Map<String, Object> snap = new LinkedHashMap<>(model.tvStateSnapshot());
        Tile cur = currentSelectedTileUiThread();
        String label = cur != null && cur.label != null ? cur.label.trim() : "";
        if (label.length() > 40) label = label.substring(0, 40);
        snap.put("selectedLabel", label);
        List<String> groups = new ArrayList<>();
        if (host.home != null && host.home.rows != null) {
            for (int i = 0; i < host.home.rows.size() && groups.size() < 16; i++) {
                groups.add(groupLabelForRow(host.home.rows.get(i), i));
            }
        }
        snap.put("groups", groups);
        appendVolumeFieldsUiThread(snap);
        return snap;
    }

    private void appendVolumeFieldsUiThread(Map<String, Object> target) {
        int vol = 0;
        int maxVol = 15;
        boolean muted = false;
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) host.getSystemService(android.content.Context.AUDIO_SERVICE);
            if (am != null) {
                vol = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
                maxVol = Math.max(1, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
                muted = (vol == 0)
                        || (android.os.Build.VERSION.SDK_INT >= 23
                                && am.isStreamMute(android.media.AudioManager.STREAM_MUSIC));
            }
        } catch (Throwable ignored) {
        }
        target.put("volume", vol);
        target.put("maxVolume", maxVol);
        target.put("muted", muted);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> buildEnrichedStatePayloadUiThread() {
        Map<String, Object> state = new LinkedHashMap<>(model.statePayload());
        state.put("tvState", enrichedTvStateUiThread());
        Object rawCaps = state.get("capabilities");
        if (rawCaps instanceof Map && !"blocked".equals(model.surface())) {
            Map<String, Object> caps = new LinkedHashMap<>((Map<String, Object>) rawCaps);
            caps.put(
                    "tvActions",
                    java.util.Arrays.asList(
                            "catalog",
                            "launch",
                            "controlCenter",
                            "recents",
                            "allApps",
                            "settings",
                            "screensaver",
                            "volume"));
            state.put("capabilities", caps);
        }
        return state;
    }

    private void dispatchBrowseStepUiThread(String dir) {
        int keyCode = "left".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_LEFT
                : "right".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                : "up".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_UP
                : android.view.KeyEvent.KEYCODE_DPAD_DOWN;
        int focusDir = "left".equals(dir) ? android.view.View.FOCUS_LEFT
                : "right".equals(dir) ? android.view.View.FOCUS_RIGHT
                : "up".equals(dir) ? android.view.View.FOCUS_UP
                : android.view.View.FOCUS_DOWN;
        TvDialog dlg = activeInteractiveDialogUiThread();
        if (dlg != null) {
            if (dlg.getCurrentFocus() == null) {
                dlg.restoreFocus();
            }
            dispatchKeyWithFocusFallback(dlg, null, keyCode, focusDir);
            return;
        }
        dispatchKeyWithFocusFallback(null, host, keyCode, focusDir);
    }

    private void dispatchBrowseActionUiThread(String action) {
        TvDialog dlg = activeInteractiveDialogUiThread();
        if ("home".equals(action)) {
            host.exitMenus();
            if (host.home != null) host.home.resetToApps();
            return;
        }
        if ("back".equals(action)) {
            if (dlg != null) {
                dlg.onBackPressed();
            } else {
                dispatchKeyPair(null, host, android.view.KeyEvent.KEYCODE_BACK);
            }
            return;
        }
        if ("confirm".equals(action)) {
            if (dlg != null) {
                if (dlg.getCurrentFocus() == null) {
                    dlg.restoreFocus();
                }
                dispatchKeyPair(dlg, null, android.view.KeyEvent.KEYCODE_DPAD_CENTER);
            } else {
                dispatchKeyPair(null, host, android.view.KeyEvent.KEYCODE_DPAD_CENTER);
            }
            return;
        }
        if ("menu".equals(action)) {
            if (dlg != null) {
                dispatchKeyPair(dlg, null, android.view.KeyEvent.KEYCODE_MENU);
            } else {
                dispatchKeyPair(null, host, android.view.KeyEvent.KEYCODE_MENU);
            }
        }
    }

    private void dispatchKeyWithFocusFallback(
            TvDialog dlg, MainActivity activity, int keyCode, int focusDir) {
        long now = android.os.SystemClock.uptimeMillis();
        android.view.KeyEvent down = new android.view.KeyEvent(
                now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0);
        android.view.KeyEvent up = new android.view.KeyEvent(
                now, now + 10L, android.view.KeyEvent.ACTION_UP, keyCode, 0);
        boolean handled = dlg != null ? dlg.dispatchKeyEvent(down) : activity.dispatchKeyEvent(down);
        if (handled) {
            if (dlg != null) dlg.dispatchKeyEvent(up);
            else activity.dispatchKeyEvent(up);
            return;
        }
        // Synthetic dispatchKeyEvent bypasses ViewRootImpl's default DPAD focus traversal,
        // so move focus across focusable views in the active window just like ViewRootImpl.
        android.view.Window w = dlg != null ? dlg.getWindow() : activity.getWindow();
        android.view.View decor = w != null ? w.getDecorView() : null;
        if (decor instanceof android.view.ViewGroup) {
            android.view.ViewGroup root = (android.view.ViewGroup) decor;
            android.view.View focused = root.findFocus();
            android.view.View next = focused != null
                    ? focused.focusSearch(focusDir)
                    : android.view.FocusFinder.getInstance().findNextFocus(root, null, focusDir);
            if (next != null && next != focused && next.requestFocus(focusDir)) {
                if (host.home != null) {
                    KeySoundPolicy.playNavigation(
                            next, host.home.appearanceCache.keySoundEnabled, keyCode);
                }
            } else if (focused == null && dlg != null) {
                dlg.restoreFocus();
            }
        }
    }

    private void dispatchKeyPair(TvDialog dlg, MainActivity activity, int keyCode) {
        long now = android.os.SystemClock.uptimeMillis();
        android.view.KeyEvent down = new android.view.KeyEvent(
                now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0);
        android.view.KeyEvent up = new android.view.KeyEvent(
                now, now + 10L, android.view.KeyEvent.ACTION_UP, keyCode, 0);
        boolean handled = false;
        if (dlg != null) {
            handled = dlg.dispatchKeyEvent(down);
            dlg.dispatchKeyEvent(up);
        } else if (activity != null) {
            handled = activity.dispatchKeyEvent(down);
            activity.dispatchKeyEvent(up);
        }
        if (!handled && keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER) {
            android.view.View focused = dlg != null ? dlg.getCurrentFocus()
                    : (activity != null ? activity.getCurrentFocus() : null);
            if (focused != null && focused.isClickable()) {
                focused.performClick();
            }
        }
    }

    private TvDialog activeInteractiveDialogUiThread() {
        if (!host.dialogs.open()) return null;
        TvDialog dlg = host.dialogs.active();
        if (dlg == null || !dlg.isShowing()) return null;
        if (isSecurityRemoteDialogPage(dlg.pageKey())) return null;
        return dlg;
    }

    private static boolean isSecurityRemoteDialogPage(String pageKey) {
        if (pageKey == null) return false;
        return "remote_control_approve".equals(pageKey)
                || "remote_control_qr".equals(pageKey)
                || "remote_control_manual_uri".equals(pageKey)
                || "remote_control_revoke_one".equals(pageKey)
                || "remote_control_clear_all".equals(pageKey);
    }

    private void scheduleSurfaceSyncUiThread() {
        host.handler.postDelayed(() -> {
            if (!host.isDestroyed()) {
                onSurfaceChanged();
            }
        }, 140L);
    }

    private Map<String, Object> normalizeGroupSwitchPayloadUiThread(Map<String, Object> payload) {
        if (payload == null || !payload.containsKey("groupId")) return payload;
        String requested = RemoteProtocolV1Codec.asString(payload, "groupId");
        if (requested == null || host.home == null) return payload;
        // Allow clients to pass either Row.title (displayed label) or Row.orderKey / ShelfGroupModel id.
        for (int i = 0; i < host.home.rows.size(); i++) {
            Row r = host.home.rows.get(i);
            String title = groupLabelForRow(r, i);
            String orderKey = r.orderKey == null ? "" : r.orderKey;
            String rawGroupId = orderKey.startsWith(ShelfGroupModel.ORDER_PREFIX + ShelfGroupModel.CUSTOM_PREFIX)
                    ? orderKey.substring(ShelfGroupModel.ORDER_PREFIX.length())
                    : orderKey;
            if (requested.equals(title) || requested.equals(orderKey) || requested.equals(rawGroupId)) {
                Map<String, Object> mapped = new LinkedHashMap<>(payload);
                mapped.put("groupId", title);
                return mapped;
            }
        }
        return payload;
    }

    private void applyModelPositionToHomeUiThread(String dir) {
        if (host.home == null || host.home.rows.isEmpty()) return;
        int targetRow = Math.max(0, Math.min(model.row(), host.home.rows.size() - 1));
        Row r = host.home.rows.get(targetRow);
        int targetCol = r.tiles.isEmpty() ? 0 : Math.max(0, Math.min(model.col(), r.tiles.size() - 1));
        host.home.headerMenu.onLeaveTopRow();
        host.home.row = targetRow;
        r.selected = targetCol;
        if (host.home.appearanceCache.parallaxEnabled) {
            if ("left".equals(dir)) host.home.focusParallax.impulse(-1, 0);
            else if ("right".equals(dir)) host.home.focusParallax.impulse(1, 0);
            else if ("up".equals(dir)) host.home.focusParallax.impulse(0, -1);
            else if ("down".equals(dir)) host.home.focusParallax.impulse(0, 1);
        }
        int keyCode = "left".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_LEFT
                : "right".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_RIGHT
                : "up".equals(dir) ? android.view.KeyEvent.KEYCODE_DPAD_UP
                : android.view.KeyEvent.KEYCODE_DPAD_DOWN;
        KeySoundPolicy.playNavigation(host.home, host.home.appearanceCache.keySoundEnabled, keyCode);
        host.home.ensureVisible();
        host.home.animateFocus();
        host.home.describeFocus();
        host.home.invalidate();
    }

    private Tile currentSelectedTileUiThread() {
        if (host.home == null || host.home.rows.isEmpty()) return null;
        int rIdx = host.home.row;
        if (rIdx < 0 || rIdx >= host.home.rows.size()) return null;
        Row r = host.home.rows.get(rIdx);
        if (r.tiles.isEmpty() || r.selected < 0 || r.selected >= r.tiles.size()) return null;
        return r.tiles.get(r.selected);
    }

    private void syncFromHomeUiThread(boolean bumpFocus, boolean bumpLayout) {
        String surface = computeSurfaceUiThread();
        List<String> groupLabels = new ArrayList<>();
        List<List<String>> grid = new ArrayList<>();
        int activeRow = 0;
        int activeCol = 0;
        if (host.home != null && !host.home.rows.isEmpty()) {
            for (int i = 0; i < host.home.rows.size(); i++) {
                Row r = host.home.rows.get(i);
                groupLabels.add(groupLabelForRow(r, i));
                ArrayList<String> cols = new ArrayList<>(r.tiles.size());
                for (Tile t : r.tiles) {
                    cols.add(opaqueCardId(t));
                }
                grid.add(cols);
            }
            activeRow = Math.max(0, Math.min(host.home.row, host.home.rows.size() - 1));
            Row cur = host.home.rows.get(activeRow);
            activeCol = cur.tiles.isEmpty() ? 0 : Math.max(0, Math.min(cur.selected, cur.tiles.size() - 1));
        }
        model.syncSnapshot(surface, groupLabels, activeRow, grid, activeRow, activeCol, bumpFocus, bumpLayout);
    }

    private String computeSurfaceUiThread() {
        if (host.isFinishing() || host.isDestroyed() || !host.foreground || host.home == null) {
            return "blocked";
        }
        boolean ownDialogOpen = host.dialogs.open()
                && host.dialogs.active() != null
                && host.dialogs.active().isShowing();
        boolean ownWindowFocused = host.hasWindowFocus() || host.isPanelWindowFocused();
        if (!ownWindowFocused) {
            // System permission prompt, external overlay, or background transition.
            return "blocked";
        }
        if (host.home.idleMode || host.home.launchTransition.isActive()) {
            return "blocked";
        }
        if (host.cast != null && host.cast.isPlaying()) {
            return "blocked";
        }
        if (ownDialogOpen) {
            if (isSecurityRemoteDialogPage(host.dialogs.active().pageKey())) {
                return "blocked";
            }
            return "browse";
        }
        if (host.recents != null && host.recents.visible) return "browse";
        if (host.folderOverlay != null && host.folderOverlay.isOpen()) return "browse";
        if (host.controlCenter != null && host.controlCenter.isOpen()) return "browse";
        if (host.home.isMoving() || host.home.isEdgeOpen()) return "browse";
        return "cards";
    }

    private static String groupLabelForRow(Row r, int idx) {
        if (r != null && r.title != null && !r.title.trim().isEmpty()) {
            return r.title.trim();
        }
        if (r != null && r.orderKey != null && !r.orderKey.isEmpty()) {
            return r.orderKey;
        }
        return "分组 " + (idx + 1);
    }

    /** Produces a stable opaque card token without leaking raw Android package names or paths. */
    static String opaqueCardId(Tile tile) {
        if (tile == null || tile.id == null || tile.id.isEmpty()) return "";
        String digest = RemoteProtocolV1Codec.sha256Hex(tile.id.getBytes(StandardCharsets.UTF_8));
        return "card-" + digest.substring(0, 12);
    }

    private void recordPushedRevisions() {
        lastPushedSurface = model.surface();
        lastPushedFocusRev = model.focusRevision();
        lastPushedLayoutRev = model.layoutRevision();
        lastPushedStateRev = model.stateRevision();
    }

    private void pushStateIfChangedUiThread() {
        RemoteSessionServer s = server;
        if (s == null || !s.isRunning()) return;
        if (model.surface().equals(lastPushedSurface)
                && model.focusRevision() == lastPushedFocusRev
                && model.layoutRevision() == lastPushedLayoutRev
                && model.stateRevision() == lastPushedStateRev) {
            return;
        }
        recordPushedRevisions();
        s.pushStateUpdate(buildEnrichedStatePayloadUiThread());
    }

    private interface MainTask<T> {
        T run();
    }

    private <T> T runOnMainSync(long timeoutMs, final MainTask<T> task, T fallback) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            return task.run();
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<T> result = new AtomicReference<>(fallback);
        if (!host.handler.post(() -> {
            try {
                if (!host.isDestroyed()) {
                    result.set(task.run());
                }
            } finally {
                latch.countDown();
            }
        })) {
            return fallback;
        }
        try {
            if (!latch.await(Math.max(10L, timeoutMs), TimeUnit.MILLISECONDS)) {
                return fallback;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return fallback;
        }
        return result.get();
    }
}
