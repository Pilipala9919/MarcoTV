// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/** Offline checks for Marco Control Center focus grid, focus restore, brightness hiding, and volume readback. */
public final class ControlCenterChecks {
    static int passed;

    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    static final class FakeVolume implements ControlCenterModel.VolumeBackend {
        int cur = 5;
        int min = 0;
        int max = 15;
        boolean ignoreWrite;
        boolean ignoreAdjust;
        int writeCalls;
        int adjustCalls;
        int readCalls;

        @Override public int readVolume() { readCalls++; return cur; }
        @Override public int readMinVolume() { return min; }
        @Override public int readMaxVolume() { return max; }
        @Override public boolean writeVolume(int value) {
            writeCalls++;
            if (!ignoreWrite) cur = Math.max(min, Math.min(max, value));
            return !ignoreWrite;
        }
        @Override public boolean adjustVolume(int direction) {
            adjustCalls++;
            if (!ignoreAdjust) cur = Math.max(min, Math.min(max, cur + direction));
            return !ignoreAdjust;
        }
    }

    static final class FakeBrightness implements ControlCenterModel.BrightnessBackend {
        int cur = 128;
        boolean refuseWrite;

        @Override public int readBrightness() { return cur; }
        @Override public boolean writeBrightness(int value) {
            if (!refuseWrite) cur = Math.max(0, Math.min(255, value));
            return !refuseWrite;
        }
    }

    public static void main(String[] args) {
        // 1. Brightness permission gating
        check("brightness_hidden_when_unwritable",
                !ControlCenterModel.canWriteBrightness(false, false)
                && ControlCenterModel.canWriteBrightness(true, false)
                && ControlCenterModel.canWriteBrightness(false, true)
                && ControlCenterModel.canWriteBrightness(true, true));

        // 2. Focus grid without brightness and without update capsule: [VOLUME, SHORTCUTS(5), CARDS(3)]
        ControlCenterModel model = new ControlCenterModel();
        FakeVolume vol = new FakeVolume();
        FakeBrightness bright = new FakeBrightness();
        model.bindBackends(vol, bright);

        ControlCenterModel.FocusSnapshot before = new ControlCenterModel.FocusSnapshot(0, 3, HomeHeaderMenu.SLOT_WIFI, false);
        model.open(before, false, "");
        check("rows_omit_brightness_and_update_when_unavailable",
                model.isOpen()
                && !model.isBrightnessVisible()
                && !model.isUpdateVisible()
                && model.visibleRowCount() == 3
                && model.rowTypeAt(0) == ControlCenterModel.ROW_VOLUME
                && model.rowTypeAt(1) == ControlCenterModel.ROW_SHORTCUTS
                && model.rowTypeAt(2) == ControlCenterModel.ROW_CARDS
                && model.focusedRowType() == ControlCenterModel.ROW_VOLUME);

        // Down skips hidden brightness directly to shortcuts
        check("down_from_volume_skips_hidden_brightness_to_shortcuts",
                model.onDown() == ControlCenterModel.NavResult.MOVED
                && model.focusedRowType() == ControlCenterModel.ROW_SHORTCUTS
                && model.focusedCol() == 0);

        // Navigate across 5 shortcuts
        check("shortcuts_horizontal_navigation",
                model.onRight() == ControlCenterModel.NavResult.MOVED && model.focusedCol() == 1
                && model.onRight() == ControlCenterModel.NavResult.MOVED && model.focusedCol() == 2
                && model.onRight() == ControlCenterModel.NavResult.MOVED && model.focusedCol() == 3
                && model.onRight() == ControlCenterModel.NavResult.MOVED && model.focusedCol() == 4
                && model.onRight() == ControlCenterModel.NavResult.NONE && model.focusedCol() == 4);

        // Moving down from shortcut col 4 to 3-column cards clamps col to 2
        check("down_to_cards_clamps_column",
                model.onDown() == ControlCenterModel.NavResult.MOVED
                && model.focusedRowType() == ControlCenterModel.ROW_CARDS
                && model.focusedCol() == 2
                && model.onDown() == ControlCenterModel.NavResult.NONE);

        // Left through cards until leftmost edge -> closes panel
        check("left_across_cards_and_left_edge_closes",
                model.onLeft() == ControlCenterModel.NavResult.MOVED && model.focusedCol() == 1
                && model.onLeft() == ControlCenterModel.NavResult.MOVED && model.focusedCol() == 0
                && model.onLeft() == ControlCenterModel.NavResult.CLOSE);

        // Close returns exact saved FocusSnapshot for focus restoration
        ControlCenterModel.FocusSnapshot restored = model.close();
        check("close_restores_saved_focus_snapshot",
                !model.isOpen()
                && restored != null
                && restored.row == 0
                && restored.tileSelected == 3
                && restored.headerSlot == HomeHeaderMenu.SLOT_WIFI
                && !restored.headerExpanded);

        // 3. Full grid with brightness writable AND update available: [VOLUME, BRIGHTNESS, SHORTCUTS, CARDS, UPDATE]
        ControlCenterModel.FocusSnapshot topBarSnap = new ControlCenterModel.FocusSnapshot(-1, 0, HomeHeaderMenu.SLOT_BRAND, false);
        model.open(topBarSnap, true, "0.23.0");
        check("rows_include_brightness_and_update_when_available",
                model.isBrightnessVisible()
                && model.isUpdateVisible()
                && "0.23.0".equals(model.updateVersion())
                && model.visibleRowCount() == 5
                && model.rowTypeAt(1) == ControlCenterModel.ROW_BRIGHTNESS
                && model.rowTypeAt(4) == ControlCenterModel.ROW_UPDATE);

        // Brightness slider adjustment via Right/Left with readback
        model.onDown(); // ROW_BRIGHTNESS
        int brightBefore = model.brightness();
        check("brightness_slider_adjusts_and_reads_back",
                model.focusedRowType() == ControlCenterModel.ROW_BRIGHTNESS
                && model.onRight() == ControlCenterModel.NavResult.ADJUSTED
                && model.brightness() == brightBefore + ControlCenterModel.BRIGHTNESS_STEP
                && model.onLeft() == ControlCenterModel.NavResult.ADJUSTED
                && model.brightness() == brightBefore);

        // Navigate down to update capsule -> confirm activates -> left closes -> back closes
        model.onDown(); // SHORTCUTS
        model.onDown(); // CARDS
        model.onDown(); // UPDATE
        check("update_capsule_confirm_and_close_paths",
                model.focusedRowType() == ControlCenterModel.ROW_UPDATE
                && model.onConfirm() == ControlCenterModel.NavResult.ACTIVATE
                && model.onLeft() == ControlCenterModel.NavResult.CLOSE
                && model.onBack() == ControlCenterModel.NavResult.CLOSE);

        // HomeHeaderMenu restore check
        HomeHeaderMenu header = new HomeHeaderMenu();
        header.restore(HomeHeaderMenu.SLOT_WIFI, false);
        check("header_restore_preserves_wifi_and_expanded_slots",
                header.selected() == HomeHeaderMenu.SLOT_WIFI && !header.isExpanded());
        header.restore(HomeHeaderMenu.SLOT_MAGIC, true);
        check("header_restore_preserves_expanded_slot",
                header.selected() == HomeHeaderMenu.SLOT_MAGIC && header.isExpanded());

        // 4. Volume readback: normal step, adjust fallback, and firmware refusal (no fake UI movement!)
        model.open(topBarSnap, false, "");
        vol.cur = 5;
        vol.ignoreWrite = false;
        vol.ignoreAdjust = false;
        model.syncVolumeFromBackend();
        check("volume_normal_step_updates_via_readback",
                model.onRight() == ControlCenterModel.NavResult.ADJUSTED
                && model.volume() == 6
                && !model.isVolumeReadbackUnchanged());

        // Write ignored, adjust works -> falls back cleanly and reads back real value
        vol.ignoreWrite = true;
        vol.ignoreAdjust = false;
        vol.adjustCalls = 0;
        check("volume_falls_back_to_adjust_and_reads_back",
                model.onRight() == ControlCenterModel.NavResult.ADJUSTED
                && vol.adjustCalls == 1
                && model.volume() == 7
                && !model.isVolumeReadbackUnchanged());

        // Both write AND adjust ignored by OEM firmware (Hisense MT9653 style bug) -> UI stays at real value 7!
        vol.ignoreWrite = true;
        vol.ignoreAdjust = true;
        check("volume_refusal_never_fakes_ui_number",
                model.onRight() == ControlCenterModel.NavResult.ADJUSTED
                && model.volume() == 7
                && model.isVolumeReadbackUnchanged());

        // Boundary clamp does not falsely flag refusal
        vol.ignoreWrite = false;
        vol.ignoreAdjust = false;
        vol.cur = 15;
        model.syncVolumeFromBackend();
        check("volume_max_boundary_clamped_cleanly",
                model.onRight() == ControlCenterModel.NavResult.ADJUSTED
                && model.volume() == 15
                && !model.isVolumeReadbackUnchanged()
                && model.volumePercent() == 100);

        // External volume change reflected by polling syncVolumeFromBackend (and clears stale refusal flag)
        vol.ignoreWrite = true;
        vol.ignoreAdjust = true;
        vol.cur = 7;
        model.syncVolumeFromBackend();
        model.onRight(); // triggers volumeReadbackUnchanged = true
        vol.cur = 11;    // external system volume change (hardware remote or another app)
        model.syncVolumeFromBackend();
        check("external_volume_change_refreshes_slider_and_clears_refusal_flag",
                model.volume() == 11
                && model.volumePercent() == 73
                && !model.isVolumeReadbackUnchanged());

        // Hardware volume/mute and MEDIA_* keys pass through to system; D-pad/Back/Confirm/Menu stay handled
        int[] passKeys = {24, 25, 164, 91, 85, 86, 87, 88, 89, 90, 126, 127, 128, 129, 130, 222, 226, 272, 273, 274, 275};
        boolean allPass = true;
        for (int k : passKeys) {
            if (!ControlCenterModel.shouldPassThroughToSystem(k)) allPass = false;
        }
        int[] handledKeys = {4, 19, 20, 21, 22, 23, 66, 82}; // BACK, DPAD_*, CENTER, ENTER, MENU
        boolean nonePass = true;
        for (int k : handledKeys) {
            if (ControlCenterModel.shouldPassThroughToSystem(k)) nonePass = false;
        }
        check("volume_mute_and_media_keys_pass_through_to_system",
                allPass && nonePass);

        // Screensaver wake: auto-repeats & long-press of the waking key are ignored until key-up clears wakingKey
        ControlCenterModel.HomeKeyWakeState wake = new ControlCenterModel.HomeKeyWakeState();
        final int keyMenu = 82; // KEYCODE_MENU
        final int keyOk = 23;   // KEYCODE_DPAD_CENTER
        wake.onWakeFromIdle(keyMenu);
        check("waking_menu_key_ignores_all_repeats_and_long_press_until_release",
                wake.wakingKey
                && wake.shouldIgnoreKeyDown(keyMenu, 1)
                && wake.shouldIgnoreKeyDown(keyMenu, 3)
                && wake.shouldIgnoreKeyDown(keyMenu, 8)
                && wake.shouldIgnoreKeyLongPress(keyMenu)
                && !wake.consumeWakingKeyUp(keyOk)
                && wake.wakingKey
                && wake.consumeWakingKeyUp(keyMenu)
                && !wake.wakingKey
                && !wake.shouldIgnoreKeyDown(keyMenu, 0)
                && !wake.shouldIgnoreKeyDown(keyMenu, 3)
                && !wake.shouldIgnoreKeyLongPress(keyMenu)
                && !wake.consumeWakingKeyUp(keyMenu));

        wake.onWakeFromIdle(keyOk);
        check("waking_ok_key_ignores_repeats_so_card_menu_never_opens_before_release",
                wake.wakingKey
                && wake.shouldIgnoreKeyDown(keyOk, 1)
                && wake.shouldIgnoreKeyDown(keyOk, 3)
                && wake.shouldIgnoreKeyLongPress(keyOk)
                && wake.consumeWakingKeyUp(keyOk)
                && !wake.wakingKey
                && !wake.shouldIgnoreKeyDown(keyOk, 3)
                && !wake.consumeWakingKeyUp(keyOk));

        wake.onWakeFromIdle(keyMenu);
        check("fresh_non_repeat_key_down_recovers_if_waking_key_up_was_dropped",
                !wake.shouldIgnoreKeyDown(keyOk, 0)
                && !wake.wakingKey
                && !wake.consumeWakingKeyUp(keyOk));

        wake.onWakeFromIdle(keyMenu);
        wake.menuLongPressed = true;
        wake.menuDownTracking = true;
        wake.longPressed = true;
        boolean consumedWake = wake.consumeWakingKeyUp(keyMenu);
        check("waking_key_up_clears_menu_and_long_press_flags",
                consumedWake
                && !wake.wakingKey
                && !wake.menuLongPressed
                && !wake.menuDownTracking
                && !wake.longPressed
                && !wake.consumeWakingKeyUp(keyMenu));

        wake.onWakeFromIdle(keyMenu);
        wake.menuLongPressed = true;
        wake.longPressed = true;
        wake.confirmDownTracking = true;
        wake.resetForOverlayOrPause();
        check("opening_control_center_resets_waking_and_long_press_so_next_ok_works",
                !wake.wakingKey
                && !wake.longPressed
                && !wake.confirmDownTracking
                && !wake.menuLongPressed
                && !wake.menuDownTracking
                && !wake.consumeWakingKeyUp(keyMenu));

        // Issue #19: orphaned confirm ACTION_UP (from third-party app finishing on ACTION_DOWN) must never launch!
        ControlCenterModel.HomeKeyWakeState confirmState = new ControlCenterModel.HomeKeyWakeState();
        check("orphaned_confirm_key_up_without_down_is_rejected",
                !confirmState.consumeConfirmKeyUp(false)
                && !confirmState.confirmDownTracking);
        confirmState.onConfirmKeyDown();
        check("paired_confirm_down_then_up_activates_once",
                confirmState.confirmDownTracking
                && confirmState.consumeConfirmKeyUp(false)
                && !confirmState.confirmDownTracking
                && !confirmState.consumeConfirmKeyUp(false));
        confirmState.onConfirmKeyDown();
        confirmState.resetForOverlayOrPause();
        check("confirm_down_cleared_on_pause_or_focus_loss_blocks_orphaned_up",
                !confirmState.confirmDownTracking
                && !confirmState.consumeConfirmKeyUp(false));
        confirmState.onConfirmKeyDown();
        check("canceled_confirm_key_up_is_rejected",
                !confirmState.consumeConfirmKeyUp(true)
                && !confirmState.confirmDownTracking);
        confirmState.onConfirmKeyDown();
        confirmState.onConfirmLongPress();
        check("confirm_long_press_suppresses_subsequent_key_up",
                !confirmState.confirmDownTracking
                && confirmState.longPressed
                && !confirmState.consumeConfirmKeyUp(false)
                && !confirmState.longPressed);

        // 5. Trigger rules & formatters
        check("invocation_rules_respect_toggle",
                ControlCenterModel.shouldOpenFromTopBarUp(true, -1, 0)
                && !ControlCenterModel.shouldOpenFromTopBarUp(true, -1, 1)
                && !ControlCenterModel.shouldOpenFromTopBarUp(true, -1, 3)
                && !ControlCenterModel.shouldOpenFromTopBarUp(false, -1, 0)
                && !ControlCenterModel.shouldOpenFromTopBarUp(true, 0, 0)
                && ControlCenterModel.shouldOpenFromWifiConfirm(true, -1, HomeHeaderMenu.SLOT_WIFI)
                && !ControlCenterModel.shouldOpenFromWifiConfirm(true, -1, HomeHeaderMenu.SLOT_BRAND)
                && !ControlCenterModel.shouldOpenFromWifiConfirm(false, -1, HomeHeaderMenu.SLOT_WIFI));

        check("speed_and_memory_formatters",
                "0 B/s".equals(ControlCenterModel.formatSpeed(0))
                && "512 B/s".equals(ControlCenterModel.formatSpeed(512))
                && "2.0 KB/s".equals(ControlCenterModel.formatSpeed(2048))
                && "1.5 MB/s".equals(ControlCenterModel.formatSpeed(1572864))
                && "可用 512 MB".equals(ControlCenterModel.formatMemory(512L * 1024 * 1024, 2048L * 1024 * 1024))
                && "可用 1.5 GB".equals(ControlCenterModel.formatMemory(1536L * 1024 * 1024, 2048L * 1024 * 1024)));

        // 6. Backup allowlist & SettingsTaxonomy integration
        SettingsTaxonomy.Item ccItem = SettingsTaxonomy.findItem("control_center_enabled");
        check("settings_taxonomy_and_backup_allowlist_synced",
                SettingsCatalog.allowed("home", "control_center_enabled")
                && "b".equals(SettingsCatalog.expectedType("home", "control_center_enabled"))
                && ccItem != null
                && ccItem.kind == SettingsTaxonomy.Item.TOGGLE
                && ccItem.hint.contains("长按菜单键")
                && ccItem.hint.contains("单击菜单键"));

        // 7. iPhoneDuo-style top-right dynamic status icon resolution
        check("duo_status_icon_priority_matches_all_states",
                "off".equals(ControlCenterModel.resolveStatusIconName("off", 50, true, true, true, true, true, true))
                && "recv".equals(ControlCenterModel.resolveStatusIconName("wifi", 42, true, true, true, true, true, true))
                && "lan-recv".equals(ControlCenterModel.resolveStatusIconName("limited", 0, false, false, false, false, false, false))
                && "fail".equals(ControlCenterModel.resolveStatusIconName("wifi", -1, true, true, true, true, true, true))
                && "limited".equals(ControlCenterModel.resolveStatusIconName("limited", -1, false, true, true, true, true, true))
                && "pair".equals(ControlCenterModel.resolveStatusIconName("wifi", -1, false, true, true, true, true, true))
                && "wired-pair".equals(ControlCenterModel.resolveStatusIconName("wired", -1, false, true, true, true, true, true))
                && "saved".equals(ControlCenterModel.resolveStatusIconName("wifi", -1, false, false, true, true, true, true))
                && "cast".equals(ControlCenterModel.resolveStatusIconName("wifi", -1, false, false, false, true, true, true))
                && "update".equals(ControlCenterModel.resolveStatusIconName("wifi", -1, false, false, false, false, true, true))
                && "auth".equals(ControlCenterModel.resolveStatusIconName("wifi", -1, false, false, false, false, false, true))
                && "wired-auth".equals(ControlCenterModel.resolveStatusIconName("wired", -1, false, false, true, true, true, true))
                && "wifi".equals(ControlCenterModel.resolveStatusIconName("wifi", -1, false, false, false, false, false, false))
                && "wired".equals(ControlCenterModel.resolveStatusIconName("wired", -1, false, false, false, false, false, false))
                && "pending".equals(ControlCenterModel.resolveStatusIconName("", -1, false, false, false, false, false, false)));

        System.out.println("OK " + passed + " control center checks");
    }
}
