// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.os.SystemClock;
import android.view.Choreographer;
import android.view.KeyEvent;
import java.util.ArrayList;
import java.util.Collections;

/**
 * Reorders one home shelf with the remote and supports F4 folder creation by hovering
 * a moving tile over another tile for 600ms.
 */
final class CardMover {
    private final MainActivity host;
    private final HomeView view;
    Row movingRow;
    private ArrayList<Tile> moveOriginal;
    private int moveOriginalIndex;
    private boolean swallowMoveKey;
    private final FolderModel.HoverMergeState hoverMerge = new FolderModel.HoverMergeState();
    private boolean hoverTickScheduled;
    private final Runnable mergeTimeout = this::checkHoverMerge;
    private final Choreographer.FrameCallback hoverFrame = this::tickHoverFrame;

    CardMover(MainActivity host, HomeView view) {
        this.host = host;
        this.view = view;
    }

    boolean active() {
        return movingRow != null;
    }

    boolean isHovering() {
        return active() && hoverMerge.isActive();
    }

    int hoverTargetIndex() {
        return hoverMerge.isActive() ? hoverMerge.targetIndex() : -1;
    }

    int movingIndex() {
        return movingRow == null ? -1 : movingRow.selected;
    }

    float hoverProgress() {
        return hoverMerge.isActive() ? hoverMerge.progress(SystemClock.uptimeMillis()) : 0f;
    }

    void begin() {
        if (view.row < 0 || view.rows.isEmpty() || view.rows.get(view.row).tiles.isEmpty()) return;
        cancelHover();
        movingRow = view.rows.get(view.row);
        moveOriginal = new ArrayList<>(movingRow.tiles);
        moveOriginalIndex = movingRow.selected;
        view.describeFocus();
        boolean canFolderHere = !"order_favorites".equals(movingRow.orderKey)
                && !movingRow.tiles.get(movingRow.selected).isFolder();
        host.toast(canFolderHere
                ? "左右移动 · 停留 0.6 秒合并文件夹 · 确定放下 · 返回取消"
                : "左右移动 · 确定放下 · 返回取消");
        view.invalidate();
    }

    void finish(boolean save) {
        if (movingRow == null) return;
        if (save && hoverMerge.isActive()) {
            int target = hoverMerge.targetIndex();
            cancelHover();
            if (target >= 0 && target < movingRow.tiles.size() && target != movingRow.selected) {
                Collections.swap(movingRow.tiles, movingRow.selected, target);
                movingRow.selected = target;
            }
        } else {
            cancelHover();
        }
        if (save) {
            persistRowOrder(movingRow);
        } else {
            movingRow.tiles = moveOriginal;
            movingRow.selected = moveOriginalIndex;
        }
        movingRow = null;
        moveOriginal = null;
        view.ensureVisible();
        view.animateFocus();
        view.describeFocus();
        view.invalidate();
    }

    private void persistRowOrder(Row targetRow) {
        StringBuilder order = new StringBuilder();
        for (Tile t : targetRow.tiles) {
            if (order.length() > 0) order.append('|');
            order.append(t.id);
        }
        android.content.SharedPreferences.Editor edit = host.preferences.edit()
                .putString(targetRow.orderKey, order.toString());
        if (targetRow.orderKey.equals("order_tv")) edit.putString("tv_sort", "custom");
        edit.apply();
        host.cards.syncPinOrder(targetRow.tiles);
    }

    /** Cancels an unfinished move and forgets a pending key release. */
    void reset() {
        finish(false);
        swallowMoveKey = false;
    }

    private void startHover(int targetIndex, int direction) {
        cancelHover();
        hoverMerge.start(targetIndex, direction, SystemClock.uptimeMillis());
        host.handler.postDelayed(mergeTimeout, FolderModel.MERGE_HOLD_MS);
        if (!hoverTickScheduled && view.isAttachedToWindow()) {
            hoverTickScheduled = true;
            Choreographer.getInstance().postFrameCallback(hoverFrame);
        }
        view.describeFocus();
        view.invalidate();
    }

    private void cancelHover() {
        hoverMerge.cancel();
        host.handler.removeCallbacks(mergeTimeout);
        if (hoverTickScheduled) {
            Choreographer.getInstance().removeFrameCallback(hoverFrame);
            hoverTickScheduled = false;
        }
    }

    private void tickHoverFrame(long frameNanos) {
        if (!active() || !hoverMerge.isActive() || !view.isAttachedToWindow()) {
            hoverTickScheduled = false;
            return;
        }
        view.invalidate();
        if (hoverMerge.isReadyToMerge(SystemClock.uptimeMillis())) {
            hoverTickScheduled = false;
            checkHoverMerge();
            return;
        }
        Choreographer.getInstance().postFrameCallback(hoverFrame);
    }

    private void checkHoverMerge() {
        if (!active() || !hoverMerge.isActive()) return;
        int targetIndex = hoverMerge.targetIndex();
        if (!hoverMerge.consumeMerge(SystemClock.uptimeMillis())) {
            long remaining = Math.max(16L, FolderModel.MERGE_HOLD_MS - Math.round(hoverMerge.progress(SystemClock.uptimeMillis()) * FolderModel.MERGE_HOLD_MS));
            host.handler.postDelayed(mergeTimeout, remaining);
            return;
        }
        if (hoverTickScheduled) {
            Choreographer.getInstance().removeFrameCallback(hoverFrame);
            hoverTickScheduled = false;
        }
        host.handler.removeCallbacks(mergeTimeout);
        Row rowRef = movingRow;
        int from = rowRef.selected;
        if (from < 0 || from >= rowRef.tiles.size() || targetIndex < 0 || targetIndex >= rowRef.tiles.size() || from == targetIndex) {
            finish(false);
            return;
        }
        Tile moving = rowRef.tiles.get(from);
        Tile target = rowRef.tiles.get(targetIndex);
        if (!FolderModel.canMerge(moving.id, moving.isFolder(), moving.pinned,
                target.id, target.isFolder(), target.pinned, rowRef.orderKey)) {
            finish(false);
            return;
        }

        String focusFolderId;
        if (target.isFolder()) {
            if (!host.cards.addToFolder(target.id, moving.id)) {
                host.toast("文件夹已满或包含重复应用");
                finish(false);
                return;
            }
            focusFolderId = target.id;
            ArrayList<Tile> nextOrder = new ArrayList<>();
            for (int i = 0; i < rowRef.tiles.size(); i++) {
                if (i != from) nextOrder.add(rowRef.tiles.get(i));
            }
            rowRef.tiles = nextOrder;
            persistRowOrder(rowRef);
            host.toast("已加入文件夹「" + target.label + "」");
        } else {
            String newFolderId = host.cards.createFolder(target.id, moving.id, FolderModel.DEFAULT_TITLE);
            if (newFolderId == null) {
                host.toast("无法创建文件夹");
                finish(false);
                return;
            }
            if (target.pinned) {
                host.cards.pinFirst(newFolderId);
                host.cards.unpin(target.id);
                host.cards.unpin(moving.id);
            }
            focusFolderId = newFolderId;
            Tile placeholder = new Tile();
            placeholder.id = newFolderId;
            placeholder.kind = Tile.KIND_FOLDER;
            placeholder.label = FolderModel.DEFAULT_TITLE;
            placeholder.pinned = target.pinned;
            ArrayList<Tile> nextOrder = new ArrayList<>();
            for (int i = 0; i < rowRef.tiles.size(); i++) {
                if (i == from) continue;
                if (i == targetIndex) nextOrder.add(placeholder);
                else nextOrder.add(rowRef.tiles.get(i));
            }
            rowRef.tiles = nextOrder;
            persistRowOrder(rowRef);
            host.toast("已创建文件夹「" + FolderModel.DEFAULT_TITLE + "」");
        }

        movingRow = null;
        moveOriginal = null;
        host.focusAfterLoad = focusFolderId;
        host.loadApplications();
    }

    /** Handles a key press while moving; the matching key release is swallowed. */
    boolean keyDown(int code) {
        swallowMoveKey = true;
        if (code == KeyEvent.KEYCODE_BACK) {
            finish(false);
        } else if (HomeView.isConfirmKey(code)) {
            finish(true);
        } else if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            int dir = code == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
            if (hoverMerge.isActive()) {
                int target = hoverMerge.targetIndex();
                int hoverDir = hoverMerge.direction();
                cancelHover();
                if (dir == hoverDir && target >= 0 && target < movingRow.tiles.size()) {
                    Collections.swap(movingRow.tiles, movingRow.selected, target);
                    movingRow.selected = target;
                    view.ensureVisible();
                    view.animateFocus();
                }
                view.describeFocus();
            } else {
                int from = movingRow.selected;
                int to = from + dir;
                if (to >= 0 && to < movingRow.tiles.size()) {
                    Tile moving = movingRow.tiles.get(from);
                    Tile target = movingRow.tiles.get(to);
                    if (moving.pinned != target.pinned) {
                        host.toast("置顶卡片优先，请先调整置顶状态");
                    } else if (FolderModel.canMerge(moving.id, moving.isFolder(), moving.pinned,
                            target.id, target.isFolder(), target.pinned, movingRow.orderKey)) {
                        startHover(to, dir);
                    } else {
                        Collections.swap(movingRow.tiles, from, to);
                        movingRow.selected = to;
                        view.ensureVisible();
                        view.animateFocus();
                        view.describeFocus();
                    }
                }
            }
        }
        view.invalidate();
        return true;
    }

    boolean swallowKeyUp() {
        if (!swallowMoveKey) return false;
        swallowMoveKey = false;
        return true;
    }
}
