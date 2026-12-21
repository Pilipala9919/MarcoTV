// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure state machine and backend coordinator for Marco Control Center.
 *
 * <p>Independent of Android Views so focus grid navigation, focus restoration, brightness
 * permission gating, volume readback verification, and status formatting can be tested offline.
 */
final class ControlCenterModel {
    static final int ROW_VOLUME = 0;
    static final int ROW_BRIGHTNESS = 1;
    static final int ROW_SHORTCUTS = 2;
    static final int ROW_CARDS = 3;
    static final int ROW_UPDATE = 4;

    static final int SHORTCUT_INPUTS = 0;
    static final int SHORTCUT_CAST = 1;
    static final int SHORTCUT_CONNECT = 2;
    static final int SHORTCUT_RECENTS = 3;
    static final int SHORTCUT_AMBIENT = 4;
    static final String[] SHORTCUT_LABELS = {"信号源", "无线投屏", "Marco 互联", "最近任务", "屏保"};

    static final int CARD_WIFI = 0;
    static final int CARD_MAGIC = 1;
    static final int CARD_SETTINGS = 2;
    static final String[] CARD_LABELS = {"Wi-Fi 与网络", "Magic Desktop", "全部设置"};

    static final int BRIGHTNESS_MAX = 255;
    static final int BRIGHTNESS_STEP = 13;

    enum NavResult { NONE, MOVED, ADJUSTED, CLOSE, ACTIVATE }

    static final class FocusSnapshot {
        final int row;
        final int tileSelected;
        final int headerSlot;
        final boolean headerExpanded;

        FocusSnapshot(int row, int tileSelected, int headerSlot, boolean headerExpanded) {
            this.row = row;
            this.tileSelected = tileSelected;
            this.headerSlot = headerSlot;
            this.headerExpanded = headerExpanded;
        }
    }

    /**
     * Tracks HomeView wake-from-screensaver and long-press flags so the key that wakes screensaver
     * ignores all auto-repeat/long-press events until released (MENU cannot open ControlCenter,
     * OK cannot open card menu) and clears wakingKey cleanly on release or overlay open.
     */
    static final class HomeKeyWakeState {
        boolean wakingKey;
        int wakingKeyCode;
        boolean longPressed;
        boolean confirmDownTracking;
        boolean menuLongPressed;
        boolean menuDownTracking;

        void onWakeFromIdle() {
            onWakeFromIdle(0);
        }

        void onWakeFromIdle(int keyCode) {
            wakingKey = true;
            wakingKeyCode = keyCode;
            longPressed = false;
            confirmDownTracking = false;
            menuLongPressed = false;
            menuDownTracking = false;
        }

        void onConfirmKeyDown() {
            longPressed = false;
            confirmDownTracking = true;
        }

        void onConfirmLongPress() {
            longPressed = true;
            confirmDownTracking = false;
        }

        boolean consumeConfirmKeyUp(boolean canceled) {
            boolean allow = confirmDownTracking && !longPressed && !canceled;
            confirmDownTracking = false;
            longPressed = false;
            return allow;
        }

        boolean shouldIgnoreKeyDown(int keyCode, int repeatCount) {
            if (!wakingKey) return false;
            if (repeatCount > 0 && (wakingKeyCode == 0 || wakingKeyCode == keyCode)) {
                return true;
            }
            if (repeatCount == 0) {
                wakingKey = false;
                wakingKeyCode = 0;
                longPressed = false;
                confirmDownTracking = false;
                menuLongPressed = false;
                menuDownTracking = false;
            }
            return false;
        }

        boolean shouldIgnoreKeyLongPress(int keyCode) {
            return wakingKey && (wakingKeyCode == 0 || wakingKeyCode == keyCode);
        }

        boolean consumeWakingKeyUp() {
            return consumeWakingKeyUp(0);
        }

        boolean consumeWakingKeyUp(int keyCode) {
            if (!wakingKey) return false;
            if (wakingKeyCode != 0 && keyCode != 0 && wakingKeyCode != keyCode) {
                return false;
            }
            wakingKey = false;
            wakingKeyCode = 0;
            longPressed = false;
            confirmDownTracking = false;
            menuLongPressed = false;
            menuDownTracking = false;
            return true;
        }

        void resetForOverlayOrPause() {
            wakingKey = false;
            wakingKeyCode = 0;
            longPressed = false;
            confirmDownTracking = false;
            menuLongPressed = false;
            menuDownTracking = false;
        }
    }

    interface VolumeBackend {
        int readVolume();
        int readMinVolume();
        int readMaxVolume();
        boolean writeVolume(int value);
        boolean adjustVolume(int direction);
    }

    interface BrightnessBackend {
        int readBrightness();
        boolean writeBrightness(int value);
    }

    private final List<Integer> rows = new ArrayList<>(5);
    private int focusedRowIndex;
    private int focusedCol;
    private int preferredGridCol;

    private boolean open;
    private FocusSnapshot savedFocus;

    private boolean brightnessWritable;
    private String updateVersion = "";

    private int volume;
    private int minVolume;
    private int maxVolume = 15;
    private boolean volumeReadbackUnchanged;

    private int brightness = 128;
    private boolean brightnessReadbackUnchanged;

    private VolumeBackend volumeBackend;
    private BrightnessBackend brightnessBackend;

    ControlCenterModel() {
        rebuildRows();
    }

    void bindBackends(VolumeBackend volumeBackend, BrightnessBackend brightnessBackend) {
        this.volumeBackend = volumeBackend;
        this.brightnessBackend = brightnessBackend;
    }

    static boolean canWriteBrightness(boolean canWriteSystemSettings, boolean hasWriteSecureSettings) {
        return canWriteSystemSettings || hasWriteSecureSettings;
    }

    static boolean shouldOpenFromTopBarUp(boolean controlCenterEnabled, int currentRow, int repeatCount) {
        return controlCenterEnabled && currentRow == -1 && repeatCount == 0;
    }

    static boolean shouldOpenFromTopBarUp(boolean controlCenterEnabled, int currentRow) {
        return shouldOpenFromTopBarUp(controlCenterEnabled, currentRow, 0);
    }

    static boolean shouldOpenFromWifiConfirm(boolean controlCenterEnabled, int currentRow, int headerSlot) {
        return controlCenterEnabled && currentRow == -1 && headerSlot == HomeHeaderMenu.SLOT_WIFI;
    }

    /**
     * Hardware volume/mute and media transport keys must pass through to Android's system handler
     * instead of being swallowed by ControlCenter's catch-all key handler.
     */
    static boolean shouldPassThroughToSystem(int keyCode) {
        switch (keyCode) {
            case 24:  // KEYCODE_VOLUME_UP
            case 25:  // KEYCODE_VOLUME_DOWN
            case 164: // KEYCODE_VOLUME_MUTE
            case 91:  // KEYCODE_MUTE
            case 85:  // KEYCODE_MEDIA_PLAY_PAUSE
            case 86:  // KEYCODE_MEDIA_STOP
            case 87:  // KEYCODE_MEDIA_NEXT
            case 88:  // KEYCODE_MEDIA_PREVIOUS
            case 89:  // KEYCODE_MEDIA_REWIND
            case 90:  // KEYCODE_MEDIA_FAST_FORWARD
            case 126: // KEYCODE_MEDIA_PLAY
            case 127: // KEYCODE_MEDIA_PAUSE
            case 128: // KEYCODE_MEDIA_CLOSE
            case 129: // KEYCODE_MEDIA_EJECT
            case 130: // KEYCODE_MEDIA_RECORD
            case 222: // KEYCODE_MEDIA_AUDIO_TRACK
            case 226: // KEYCODE_MEDIA_TOP_MENU
            case 272: // KEYCODE_MEDIA_SKIP_FORWARD
            case 273: // KEYCODE_MEDIA_SKIP_BACKWARD
            case 274: // KEYCODE_MEDIA_STEP_FORWARD
            case 275: // KEYCODE_MEDIA_STEP_BACKWARD
                return true;
            default:
                return false;
        }
    }

    void open(FocusSnapshot previousFocus, boolean brightnessWritable, String availableUpdateVersion) {
        this.savedFocus = previousFocus;
        this.brightnessWritable = brightnessWritable;
        this.updateVersion = availableUpdateVersion == null ? "" : availableUpdateVersion.trim();
        this.open = true;
        this.volumeReadbackUnchanged = false;
        this.brightnessReadbackUnchanged = false;
        rebuildRows();
        this.focusedRowIndex = 0;
        this.focusedCol = 0;
        this.preferredGridCol = 0;
        syncVolumeFromBackend();
        if (brightnessWritable) syncBrightnessFromBackend();
    }

    FocusSnapshot close() {
        open = false;
        FocusSnapshot restore = savedFocus;
        savedFocus = null;
        return restore;
    }

    boolean isOpen() {
        return open;
    }

    FocusSnapshot savedFocus() {
        return savedFocus;
    }

    boolean isBrightnessVisible() {
        return brightnessWritable;
    }

    boolean isUpdateVisible() {
        return updateVersion != null && !updateVersion.isEmpty();
    }

    String updateVersion() {
        return updateVersion;
    }

    void setUpdateVersion(String version) {
        String next = version == null ? "" : version.trim();
        if (!next.equals(this.updateVersion)) {
            int currentType = focusedRowType();
            this.updateVersion = next;
            rebuildRows();
            restoreRowFocus(currentType);
        }
    }

    void setBrightnessWritable(boolean writable) {
        if (this.brightnessWritable != writable) {
            int currentType = focusedRowType();
            this.brightnessWritable = writable;
            rebuildRows();
            restoreRowFocus(currentType);
        }
    }

    private void rebuildRows() {
        rows.clear();
        rows.add(ROW_VOLUME);
        if (brightnessWritable) rows.add(ROW_BRIGHTNESS);
        rows.add(ROW_SHORTCUTS);
        rows.add(ROW_CARDS);
        if (isUpdateVisible()) rows.add(ROW_UPDATE);
    }

    private void restoreRowFocus(int targetRowType) {
        int idx = rows.indexOf(targetRowType);
        if (idx >= 0) {
            focusedRowIndex = idx;
        } else {
            focusedRowIndex = Math.max(0, Math.min(focusedRowIndex, rows.size() - 1));
        }
        focusedCol = Math.max(0, Math.min(focusedCol, columnCountForRow(focusedRowType()) - 1));
    }

    int visibleRowCount() {
        return rows.size();
    }

    int rowTypeAt(int index) {
        return rows.get(index);
    }

    int focusedRowIndex() {
        return focusedRowIndex;
    }

    int focusedRowType() {
        return rows.isEmpty() ? ROW_VOLUME : rows.get(Math.max(0, Math.min(focusedRowIndex, rows.size() - 1)));
    }

    int focusedCol() {
        return focusedCol;
    }

    static int columnCountForRow(int rowType) {
        if (rowType == ROW_SHORTCUTS) return SHORTCUT_LABELS.length;
        if (rowType == ROW_CARDS) return CARD_LABELS.length;
        return 1;
    }

    boolean isFocused(int rowType, int col) {
        return focusedRowType() == rowType && focusedCol == col;
    }

    boolean focusCell(int rowType, int col) {
        int idx = rows.indexOf(rowType);
        if (idx < 0) return false;
        int cols = columnCountForRow(rowType);
        focusedRowIndex = idx;
        focusedCol = Math.max(0, Math.min(col, cols - 1));
        if (cols > 1) preferredGridCol = focusedCol;
        return true;
    }

    NavResult onUp() {
        if (focusedRowIndex <= 0) return NavResult.NONE;
        focusedRowIndex--;
        int cols = columnCountForRow(focusedRowType());
        focusedCol = cols <= 1 ? 0 : Math.min(preferredGridCol, cols - 1);
        return NavResult.MOVED;
    }

    NavResult onDown() {
        if (focusedRowIndex + 1 >= rows.size()) return NavResult.NONE;
        focusedRowIndex++;
        int cols = columnCountForRow(focusedRowType());
        focusedCol = cols <= 1 ? 0 : Math.min(preferredGridCol, cols - 1);
        return NavResult.MOVED;
    }

    NavResult onLeft() {
        int type = focusedRowType();
        if (type == ROW_VOLUME) {
            stepVolume(-1);
            return NavResult.ADJUSTED;
        }
        if (type == ROW_BRIGHTNESS) {
            stepBrightness(-BRIGHTNESS_STEP);
            return NavResult.ADJUSTED;
        }
        if (focusedCol > 0) {
            focusedCol--;
            preferredGridCol = focusedCol;
            return NavResult.MOVED;
        }
        return NavResult.CLOSE;
    }

    NavResult onRight() {
        int type = focusedRowType();
        if (type == ROW_VOLUME) {
            stepVolume(1);
            return NavResult.ADJUSTED;
        }
        if (type == ROW_BRIGHTNESS) {
            stepBrightness(BRIGHTNESS_STEP);
            return NavResult.ADJUSTED;
        }
        int cols = columnCountForRow(type);
        if (focusedCol + 1 < cols) {
            focusedCol++;
            preferredGridCol = focusedCol;
            return NavResult.MOVED;
        }
        return NavResult.NONE;
    }

    NavResult onBack() {
        return NavResult.CLOSE;
    }

    NavResult onConfirm() {
        int type = focusedRowType();
        if (type == ROW_VOLUME || type == ROW_BRIGHTNESS) return NavResult.NONE;
        return NavResult.ACTIVATE;
    }

    void syncVolumeFromBackend() {
        if (volumeBackend == null) return;
        int min = Math.max(0, volumeBackend.readMinVolume());
        int max = Math.max(min + 1, volumeBackend.readMaxVolume());
        int cur = Math.max(min, Math.min(max, volumeBackend.readVolume()));
        if (cur != this.volume) {
            this.volumeReadbackUnchanged = false;
        }
        this.minVolume = min;
        this.maxVolume = max;
        this.volume = cur;
    }

    /**
     * Writes target media volume and ALWAYS reads back the real system value so the UI never
     * drifts ahead of firmware that blocks or clamps stream volume changes.
     */
    int stepVolume(int delta) {
        if (volumeBackend == null) return volume;
        int min = Math.max(0, volumeBackend.readMinVolume());
        int max = Math.max(min + 1, volumeBackend.readMaxVolume());
        int before = Math.max(min, Math.min(max, volumeBackend.readVolume()));
        int target = Math.max(min, Math.min(max, before + delta));
        this.minVolume = min;
        this.maxVolume = max;
        if (target == before) {
            this.volume = before;
            this.volumeReadbackUnchanged = false;
            return this.volume;
        }
        boolean wrote = false;
        try {
            wrote = volumeBackend.writeVolume(target);
        } catch (RuntimeException ignored) {
            wrote = false;
        }
        int after = Math.max(min, Math.min(max, volumeBackend.readVolume()));
        if ((!wrote || after == before) && delta != 0) {
            try {
                volumeBackend.adjustVolume(delta > 0 ? 1 : -1);
            } catch (RuntimeException ignored) { }
            after = Math.max(min, Math.min(max, volumeBackend.readVolume()));
        }
        this.volume = after;
        this.volumeReadbackUnchanged = (after == before);
        return this.volume;
    }

    void setVolumeExact(int target) {
        if (volumeBackend == null) return;
        int min = Math.max(0, volumeBackend.readMinVolume());
        int max = Math.max(min + 1, volumeBackend.readMaxVolume());
        int before = Math.max(min, Math.min(max, volumeBackend.readVolume()));
        int clamped = Math.max(min, Math.min(max, target));
        this.minVolume = min;
        this.maxVolume = max;
        if (clamped == before) {
            this.volume = before;
            this.volumeReadbackUnchanged = false;
            return;
        }
        try {
            volumeBackend.writeVolume(clamped);
        } catch (RuntimeException ignored) { }
        int after = Math.max(min, Math.min(max, volumeBackend.readVolume()));
        this.volume = after;
        this.volumeReadbackUnchanged = (after == before);
    }

    int volume() { return volume; }
    int minVolume() { return minVolume; }
    int maxVolume() { return maxVolume; }
    boolean isVolumeReadbackUnchanged() { return volumeReadbackUnchanged; }

    int volumePercent() {
        int span = Math.max(1, maxVolume - minVolume);
        return Math.max(0, Math.min(100, Math.round((volume - minVolume) * 100f / span)));
    }

    void syncBrightnessFromBackend() {
        if (!brightnessWritable || brightnessBackend == null) return;
        int cur = Math.max(0, Math.min(BRIGHTNESS_MAX, brightnessBackend.readBrightness()));
        if (cur != this.brightness) {
            this.brightnessReadbackUnchanged = false;
        }
        this.brightness = cur;
    }

    int stepBrightness(int delta) {
        if (!brightnessWritable || brightnessBackend == null) return brightness;
        int before = Math.max(0, Math.min(BRIGHTNESS_MAX, brightnessBackend.readBrightness()));
        int target = Math.max(0, Math.min(BRIGHTNESS_MAX, before + delta));
        if (target == before) {
            this.brightness = before;
            this.brightnessReadbackUnchanged = false;
            return this.brightness;
        }
        try {
            brightnessBackend.writeBrightness(target);
        } catch (RuntimeException ignored) { }
        int after = Math.max(0, Math.min(BRIGHTNESS_MAX, brightnessBackend.readBrightness()));
        this.brightness = after;
        this.brightnessReadbackUnchanged = (after == before);
        return this.brightness;
    }

    void setBrightnessExact(int target) {
        if (!brightnessWritable || brightnessBackend == null) return;
        int before = Math.max(0, Math.min(BRIGHTNESS_MAX, brightnessBackend.readBrightness()));
        int clamped = Math.max(0, Math.min(BRIGHTNESS_MAX, target));
        try {
            brightnessBackend.writeBrightness(clamped);
        } catch (RuntimeException ignored) { }
        int after = Math.max(0, Math.min(BRIGHTNESS_MAX, brightnessBackend.readBrightness()));
        this.brightness = after;
        this.brightnessReadbackUnchanged = (clamped != before && after == before);
    }

    int brightness() { return brightness; }
    boolean isBrightnessReadbackUnchanged() { return brightnessReadbackUnchanged; }

    int brightnessPercent() {
        return Math.max(0, Math.min(100, Math.round(brightness * 100f / BRIGHTNESS_MAX)));
    }

    static String formatSpeed(long bytesPerSecond) {
        if (bytesPerSecond <= 0L) return "0 B/s";
        if (bytesPerSecond < 1024L) return bytesPerSecond + " B/s";
        if (bytesPerSecond < 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f KB/s", bytesPerSecond / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB/s", bytesPerSecond / (1024.0 * 1024.0));
    }

    static String formatMemory(long availBytes, long totalBytes) {
        if (availBytes <= 0L) return "内存未知";
        double availMb = availBytes / (1024.0 * 1024.0);
        if (availMb >= 1024.0) {
            return String.format(Locale.ROOT, "可用 %.1f GB", availMb / 1024.0);
        }
        return String.format(Locale.ROOT, "可用 %d MB", Math.round(availMb));
    }

    static final String[] DUO_STATUS_ASSETS = {
            "auth", "cast", "fail", "lan-recv", "limited", "off", "pair",
            "pending", "recv", "saved", "update", "wifi", "wired-auth", "wired-pair", "wired"
    };

    /** Resolves which assets/duo/<name>.png status badge renders next to the top-right clock. */
    static String resolveStatusIconName(String networkIcon, int receivePercent, boolean receiveFailed,
                                        boolean awaitingConfirmation, boolean recentlySaved,
                                        boolean castPlaying, boolean updateReady, boolean paired) {
        if ("off".equals(networkIcon)) return "off";
        if (receivePercent >= 0) return "limited".equals(networkIcon) ? "lan-recv" : "recv";
        if (receiveFailed) return "fail";
        if ("limited".equals(networkIcon)) return "limited";
        boolean wired = "wired".equals(networkIcon);
        if (awaitingConfirmation) return wired ? "wired-pair" : "pair";
        if (!wired && recentlySaved) return "saved";
        if (!wired && castPlaying) return "cast";
        if (!wired && updateReady) return "update";
        if (paired) return wired ? "wired-auth" : "auth";
        return (networkIcon == null || networkIcon.isEmpty()) ? "pending" : networkIcon;
    }
}
