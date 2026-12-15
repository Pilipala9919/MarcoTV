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
            return model.statePayload();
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
            return model.execute(cmdType, payload);
        }
        if ("media.snapshot".equals(cmdType)
                || "media.command".equals(cmdType)
                || "media.selectEpisode".equals(cmdType)
                || "media.switchChannel".equals(cmdType)
                || "media.searchCommit".equals(cmdType)) {
            return model.execute(cmdType, payload);
        }
        if (!"cards".equals(model.surface()) || host.home == null) {
            return new RemoteSessionServer.CommandResult(
                    "rejected", "unsupported_surface",
                    model.focusRevision(), model.layoutRevision(), model.stateRevision(), null);
        }

        host.armIdle();

        if ("nav.step".equals(cmdType)) {
            RemoteSessionServer.CommandResult res = model.execute(cmdType, payload);
            if ("applied".equals(res.result)) {
                applyModelPositionToHomeUiThread(RemoteProtocolV1Codec.asString(payload, "dir"));
                syncFromHomeUiThread(false, false);
                recordPushedRevisions();
                return new RemoteSessionServer.CommandResult(
                        "applied", null,
                        model.focusRevision(), model.layoutRevision(), model.stateRevision(),
                        model.tvStateSnapshot());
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
                        model.tvStateSnapshot());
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
                pushStateIfChangedUiThread();
            }
            return res;
        }

        return model.execute(cmdType, payload);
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
        if (host.isFinishing() || host.isDestroyed() || !host.foreground || !host.hasWindowFocus()) {
            return "blocked";
        }
        if (host.dialogs.open()) return "blocked";
        if (host.recents != null && host.recents.visible) return "blocked";
        if (host.folderOverlay != null && host.folderOverlay.isOpen()) return "blocked";
        if (host.controlCenter != null && host.controlCenter.isOpen()) return "blocked";
        if (host.cast != null && host.cast.isPlaying()) return "blocked";
        if (host.home == null) return "blocked";
        if (host.home.idleMode || host.home.isMoving() || host.home.isEdgeOpen() || host.home.launchTransition.isActive()) {
            return "blocked";
        }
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
        s.pushStateUpdate(model.statePayload());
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
