// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import android.view.KeyEvent;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Host JVM regression suite covering Scheme A Pixar Christmas interaction state machine
 * and P1/P2 desktop upgrade plan policies (StorageBudgetPolicy, HDMI port reconciliation,
 * SystemSettingsGuard, DisplaySafetyGuard, and NowPlaying clock capsule layout).
 */
public final class UpgradePlanChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAILED: " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    private static File writeBytes(File dir, String name, int sizeBytes, long mtime) throws Exception {
        File f = new File(dir, name);
        byte[] buf = new byte[Math.max(1, Math.min(sizeBytes, 8192))];
        int remaining = sizeBytes;
        try (FileOutputStream out = new FileOutputStream(f)) {
            while (remaining > 0) {
                int chunk = Math.min(remaining, buf.length);
                out.write(buf, 0, chunk);
                remaining -= chunk;
            }
        }
        f.setLastModified(mtime);
        return f;
    }

    private static class MemPrefs implements SharedPreferences {
        final Map<String, Object> data = new HashMap<>();

        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String k, String d) { Object v = data.get(k); return v instanceof String ? (String) v : d; }
        @SuppressWarnings("unchecked")
        @Override public Set<String> getStringSet(String k, Set<String> d) { Object v = data.get(k); return v instanceof Set ? (Set<String>) v : d; }
        @Override public int getInt(String k, int d) { Object v = data.get(k); return v instanceof Integer ? (Integer) v : d; }
        @Override public long getLong(String k, long d) { Object v = data.get(k); return v instanceof Long ? (Long) v : d; }
        @Override public float getFloat(String k, float d) { Object v = data.get(k); return v instanceof Float ? (Float) v : d; }
        @Override public boolean getBoolean(String k, boolean d) { Object v = data.get(k); return v instanceof Boolean ? (Boolean) v : d; }
        @Override public boolean contains(String k) { return data.containsKey(k); }
        @Override public Editor edit() {
            return new Editor() {
                final Map<String, Object> pending = new HashMap<>();
                boolean clear;
                @Override public Editor putString(String k, String v) { pending.put(k, v); return this; }
                @Override public Editor putStringSet(String k, Set<String> v) { pending.put(k, v); return this; }
                @Override public Editor putInt(String k, int v) { pending.put(k, v); return this; }
                @Override public Editor putLong(String k, long v) { pending.put(k, v); return this; }
                @Override public Editor putFloat(String k, float v) { pending.put(k, v); return this; }
                @Override public Editor putBoolean(String k, boolean v) { pending.put(k, v); return this; }
                @Override public Editor remove(String k) { pending.put(k, null); return this; }
                @Override public Editor clear() { clear = true; return this; }
                @Override public boolean commit() { apply(); return true; }
                @Override public void apply() {
                    if (clear) data.clear();
                    for (Map.Entry<String, Object> e : pending.entrySet()) {
                        if (e.getValue() == null) data.remove(e.getKey());
                        else data.put(e.getKey(), e.getValue());
                    }
                }
            };
        }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
    }

    public static void main(String[] args) throws Exception {
        // 1. Scheme A Pixar Christmas InteractionController checks
        ChristmasThanksView.InteractionController ic = new ChristmasThanksView.InteractionController();
        check("xmas_confirm_keys_recognized",
                ChristmasThanksView.InteractionController.isConfirmKey(KeyEvent.KEYCODE_DPAD_CENTER)
                && ChristmasThanksView.InteractionController.isConfirmKey(KeyEvent.KEYCODE_ENTER)
                && !ChristmasThanksView.InteractionController.isConfirmKey(KeyEvent.KEYCODE_DPAD_LEFT));
        check("xmas_stray_keyup_ignored",
                ic.onConfirmKeyUp(false, 10.35f, 10.35f) == ChristmasThanksView.InteractionController.ACTION_NONE
                && !ic.isOpened());
        ic.onConfirmKeyDown(0);
        check("xmas_early_confirm_skips_to_hover",
                ic.onConfirmKeyUp(false, 3.2f, 3.2f) == ChristmasThanksView.InteractionController.ACTION_SKIP_TO_HOVER
                && !ic.isOpened());
        ic.onConfirmKeyDown(0);
        check("xmas_hover_confirm_opens_wax_envelope",
                ic.onConfirmKeyUp(false, 10.35f, 10.5f) == ChristmasThanksView.InteractionController.ACTION_OPEN_ENVELOPE
                && ic.isOpened());
        ic.onConfirmKeyDown(0);
        check("xmas_rapid_double_press_debounced_while_unfolding",
                ic.onConfirmKeyUp(false, 11.0f, 11.0f) == ChristmasThanksView.InteractionController.ACTION_NONE
                && !ic.isDismissing());
        ic.onConfirmKeyDown(0);
        check("xmas_confirm_after_read_starts_dismiss",
                ic.onConfirmKeyUp(false, 12.2f, 12.2f) == ChristmasThanksView.InteractionController.ACTION_START_DISMISS
                && ic.isDismissing());

        // 2. P1 StorageBudgetPolicy LRU & stale temp sweep checks
        check("storage_budget_tier_and_space_resolution",
                StorageBudgetPolicy.resolveOnlineCacheBudgetBytes(PerformanceTier.TIER_QUALITY, false, 4L * 1024 * 1024 * 1024)
                        == StorageBudgetPolicy.BUDGET_STANDARD_BYTES
                && StorageBudgetPolicy.resolveOnlineCacheBudgetBytes(PerformanceTier.TIER_SMOOTH, false, 4L * 1024 * 1024 * 1024)
                        == StorageBudgetPolicy.BUDGET_LEAN_BYTES
                && StorageBudgetPolicy.resolveOnlineCacheBudgetBytes(PerformanceTier.TIER_QUALITY, true, 4L * 1024 * 1024 * 1024)
                        == StorageBudgetPolicy.BUDGET_LEAN_BYTES
                && StorageBudgetPolicy.resolveOnlineCacheBudgetBytes(PerformanceTier.TIER_QUALITY, false, 600L * 1024 * 1024)
                        == StorageBudgetPolicy.BUDGET_LEAN_BYTES);

        File root = Files.createTempDirectory("marcotv-storage-check").toFile();
        try {
            File filesDir = new File(root, "files");
            File cacheDir = new File(root, "cache");
            File transferDir = new File(cacheDir, "phone-transfer");
            File onlineDir = new File(filesDir, "online-wallpapers");
            File tilesDir = new File(cacheDir, "composed-tiles");
            filesDir.mkdirs();
            transferDir.mkdirs();
            onlineDir.mkdirs();
            tilesDir.mkdirs();

            long now = 1_800_000_000_000L;
            File stalePart = writeBytes(transferDir, "phone-123.part", 4096, now - 20 * 60_000L);
            File freshPart = writeBytes(transferDir, "phone-live.part", 4096, now - 30_000L);
            File staleStage = writeBytes(filesDir, "wallpaper-online-old.img", 2048, now - 30 * 60_000L);
            File staleTileTmp = writeBytes(tilesDir, "tile-abc.1.tmp", 1024, now - 15 * 60_000L);

            File catalog = writeBytes(onlineDir, "catalog.json", 512, now - 100_000L);
            File activeVid = writeBytes(onlineDir, "aurora_4k.mp4", 9 * 1024 * 1024, now - 90_000L);
            File activePoster = writeBytes(onlineDir, "poster-aurora_4k.jpg", 1024 * 1024, now - 90_000L);
            File oldCached1 = writeBytes(onlineDir, "old_wave.mp4", 6 * 1024 * 1024, now - 80_000L);
            File oldCached2 = writeBytes(onlineDir, "mid_forest.jpg", 5 * 1024 * 1024, now - 50_000L);
            File recentCached = writeBytes(onlineDir, "new_mountain.jpg", 4 * 1024 * 1024, now - 10_000L);

            // Minimum effective budget in sweep is 16 MiB: active (10 MiB) + recent (4 MiB) = 14 MiB <= 16 MiB,
            // so oldCached1 (6 MiB) and oldCached2 (5 MiB) must be evicted in LRU order!
            StorageBudgetPolicy.SweepReport rep = StorageBudgetPolicy.sweep(
                    filesDir, cacheDir, onlineDir, tilesDir,
                    "online:aurora_4k", 16L * 1024 * 1024, now, StorageBudgetPolicy.STALE_TEMP_GRACE_MS);

            check("stale_temps_removed_and_fresh_transfer_kept",
                    !stalePart.exists() && !staleStage.exists() && !staleTileTmp.exists()
                    && freshPart.exists() && rep.deletedStaleTemps == 3);
            check("lru_evicts_oldest_and_protects_active_and_catalog",
                    catalog.exists() && activeVid.exists() && activePoster.exists()
                    && !oldCached1.exists() && !oldCached2.exists() && recentCached.exists()
                    && rep.onlineBytesAfter <= 16L * 1024 * 1024);
        } finally {
            deleteTree(root);
        }

        // 3. P1 TCL Android 14 HDMI port extraction & drifted ID reconciliation checks
        check("hdmi_port_extraction_ignores_hardware_hashes",
                InputSourcePolicy.extractHdmiPort("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1413744128", "HDMI 1") == 1
                && InputSourcePolicy.extractHdmiPort("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1413744129", "HDMI-2 (eARC)") == 2
                && InputSourcePolicy.extractHdmiPort("com.droidlogic.tvinput/.services.Hdmi3InputService/HDMI3", "信号源") == 3
                && InputSourcePolicy.extractHdmiPort("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1413744128", "AV 输入") == 0);

        Map<String, Integer> savedPorts = new LinkedHashMap<>();
        savedPorts.put("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1001", 1);
        savedPorts.put("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1002", 2);
        Map<String, String> currentInputs = new LinkedHashMap<>();
        currentInputs.put("com.tcl.tvinput/.passthrough.TclPassthroughService/HW2001", "HDMI 1");
        currentInputs.put("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1002", "HDMI 2");
        Map<String, String> remapped = InputSourcePolicy.reconcileChangedHdmiIds(currentInputs, savedPorts);
        check("tcl_android14_drifted_hdmi1_reconciles_uniquely",
                remapped.size() == 1
                && "com.tcl.tvinput/.passthrough.TclPassthroughService/HW2001".equals(
                        remapped.get("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1001")));

        // 4. P1 SystemSettingsGuard stub rejection checks
        check("system_settings_guard_rejects_stubs_and_disabled",
                SystemSettingsGuard.isReachableSettingsTarget(
                        "com.pilipala.tvhome", "com.android.tv.settings",
                        "com.android.tv.settings.MainSettings", true, true, true)
                && !SystemSettingsGuard.isReachableSettingsTarget(
                        "com.pilipala.tvhome", "com.android.tv.settings",
                        "com.android.tv.settings.EmptyStubActivity", true, true, true)
                && !SystemSettingsGuard.isReachableSettingsTarget(
                        "com.pilipala.tvhome", "com.android.settings",
                        "com.android.settings.FallbackHome", true, true, true)
                && !SystemSettingsGuard.isReachableSettingsTarget(
                        "com.pilipala.tvhome", "com.haier.tv.settings",
                        "com.haier.tv.settings.NetworkActivity", true, true, false));

        // 4b. SystemSettingsGuard async bounce circuit breaker & firmware fingerprint binding
        MemPrefs bouncePrefs = new MemPrefs();
        String accAction = "android.settings.ACCESSIBILITY_SETTINGS";
        String homeAction = "android.settings.HOME_SETTINGS";
        String fpV1 = SystemSettingsGuard.buildFirmwareFingerprint(
                "Xiaomi/freeguy/freeguy:14/OS3.0.101.0.UFTMATV/101:user/release-keys", "OS3.0.101.0.UFTMATV");
        String fpOta = SystemSettingsGuard.buildFirmwareFingerprint(
                "Xiaomi/freeguy/freeguy:14/OS3.0.102.0.UFTMATV/102:user/release-keys", "OS3.0.102.0.UFTMATV");

        // Normal stay > 3000ms without enabling must NOT trip circuit breaker
        SystemSettingsGuard.recordPendingLaunch(bouncePrefs, accAction, 10_000L);
        check("settings_bounce_normal_stay_over_3s_never_trips",
                SystemSettingsGuard.evaluateReturn(bouncePrefs, accAction, 13_500L, false, fpV1)
                        == SystemSettingsGuard.BounceOutcome.NORMAL_RETURN
                && !SystemSettingsGuard.isActionBroken(bouncePrefs, accAction, fpV1));

        // Suspect bounce (1200..1799ms): 1st does not trip, normal stay resets count, 2 consecutive trip
        SystemSettingsGuard.recordPendingLaunch(bouncePrefs, accAction, 20_000L);
        check("settings_bounce_single_suspect_does_not_trip_yet",
                SystemSettingsGuard.evaluateReturn(bouncePrefs, accAction, 21_400L, false, fpV1)
                        == SystemSettingsGuard.BounceOutcome.SUSPECT_BOUNCE
                && !SystemSettingsGuard.isActionBroken(bouncePrefs, accAction, fpV1));
        SystemSettingsGuard.recordPendingLaunch(bouncePrefs, accAction, 25_000L);
        check("settings_bounce_normal_return_resets_suspect_counter",
                SystemSettingsGuard.evaluateReturn(bouncePrefs, accAction, 28_500L, false, fpV1)
                        == SystemSettingsGuard.BounceOutcome.NORMAL_RETURN
                && !SystemSettingsGuard.isActionBroken(bouncePrefs, accAction, fpV1));
        SystemSettingsGuard.recordPendingLaunch(bouncePrefs, accAction, 30_000L);
        SystemSettingsGuard.evaluateReturn(bouncePrefs, accAction, 31_500L, false, fpV1);
        SystemSettingsGuard.recordPendingLaunch(bouncePrefs, accAction, 35_000L);
        check("settings_bounce_two_consecutive_suspects_trip",
                SystemSettingsGuard.evaluateReturn(bouncePrefs, accAction, 36_600L, false, fpV1)
                        == SystemSettingsGuard.BounceOutcome.TRIPPED_BROKEN
                && SystemSettingsGuard.isActionBroken(bouncePrefs, accAction, fpV1));

        // Instant crash bounce < 1200ms trips on first occurrence
        SystemSettingsGuard.recordPendingLaunch(bouncePrefs, homeAction, 40_000L);
        check("settings_bounce_instant_under_1200ms_trips_immediately",
                SystemSettingsGuard.evaluateReturn(bouncePrefs, homeAction, 40_480L, false, fpV1)
                        == SystemSettingsGuard.BounceOutcome.TRIPPED_BROKEN
                && SystemSettingsGuard.isActionBroken(bouncePrefs, homeAction, fpV1));

        // OTA firmware fingerprint change automatically unblocks probing without affecting old fingerprint
        check("settings_bounce_ota_fingerprint_change_auto_recovers",
                !SystemSettingsGuard.isActionBroken(bouncePrefs, accAction, fpOta)
                && !SystemSettingsGuard.isActionBroken(bouncePrefs, homeAction, fpOta)
                && SystemSettingsGuard.isActionBroken(bouncePrefs, accAction, fpV1));

        // Manual fallback succeeding clears broken marker for current firmware
        SystemSettingsGuard.recordPendingLaunch(bouncePrefs, accAction, 50_000L);
        check("settings_bounce_goal_achieved_clears_broken_marker",
                SystemSettingsGuard.evaluateReturn(bouncePrefs, accAction, 50_600L, true, fpV1)
                        == SystemSettingsGuard.BounceOutcome.GOAL_ACHIEVED
                && !SystemSettingsGuard.isActionBroken(bouncePrefs, accAction, fpV1));

        // 5. P2 DisplaySafetyGuard 30s countdown & boot rollback checks
        check("display_safety_confirmation_triggers_only_when_exceeding_auto_and_prior",
                !DisplaySafetyGuard.requiresSafetyConfirmation(
                        PerformanceTier.TIER_QUALITY, PerformanceTier.OVERRIDE_AUTO, PerformanceTier.OVERRIDE_QUALITY)
                && DisplaySafetyGuard.requiresSafetyConfirmation(
                        PerformanceTier.TIER_SMOOTH, PerformanceTier.OVERRIDE_AUTO, PerformanceTier.OVERRIDE_QUALITY)
                && DisplaySafetyGuard.requiresSafetyConfirmation(
                        PerformanceTier.TIER_SMOOTH, PerformanceTier.OVERRIDE_AUTO, PerformanceTier.OVERRIDE_BALANCED)
                && !DisplaySafetyGuard.requiresSafetyConfirmation(
                        PerformanceTier.TIER_SMOOTH, PerformanceTier.OVERRIDE_QUALITY, PerformanceTier.OVERRIDE_BALANCED));

        MemPrefs homePrefs = new MemPrefs();
        MemPrefs guardPrefs = new MemPrefs();
        PerformanceTier.setManualOverride(homePrefs, PerformanceTier.OVERRIDE_AUTO);
        DisplaySafetyGuard.armPending(homePrefs, guardPrefs,
                PerformanceTier.OVERRIDE_AUTO, PerformanceTier.OVERRIDE_QUALITY);
        check("display_safety_arms_candidate_immediately",
                PerformanceTier.readManualOverride(homePrefs) == PerformanceTier.OVERRIDE_QUALITY);
        int restored = DisplaySafetyGuard.rollbackPending(homePrefs, guardPrefs);
        check("display_safety_unconfirmed_rolls_back_to_prior",
                restored == PerformanceTier.OVERRIDE_AUTO
                && PerformanceTier.readManualOverride(homePrefs) == PerformanceTier.OVERRIDE_AUTO
                && DisplaySafetyGuard.rollbackPending(homePrefs, guardPrefs) == -1);

        // 6. P2 NowPlaying clock capsule layout & SettingsCatalog allowlist checks
        float[] cap = HomeHierarchyPolicy.computeClockCapsuleBounds(1540f, 304f);
        check("clock_capsule_bounds_clear_header_and_clock",
                cap[0] >= 328f && cap[2] <= 1444f && (cap[2] - cap[0]) >= 240f && cap[1] == 76f && cap[3] == 140f
                && HomeHierarchyPolicy.clockCapsuleVisibility(cap[2] - cap[0]) == 1f);
        float[] tightCap = HomeHierarchyPolicy.computeClockCapsuleBounds(1210f, 1120f);
        check("clock_capsule_hides_cleanly_when_expanded_header_and_large_clock_collide",
                tightCap[0] <= tightCap[2]
                && HomeHierarchyPolicy.clockCapsuleVisibility(tightCap[2] - tightCap[0]) == 0f);
        check("new_p1_p2_settings_keys_allowlisted",
                SettingsCatalog.allowed("home", "now_playing_style")
                && "i".equals(SettingsCatalog.expectedType("home", "now_playing_style"))
                && SettingsCatalog.allowed("home", FestiveDressPolicy.PREF_KEY)
                && "i".equals(SettingsCatalog.expectedType("home", FestiveDressPolicy.PREF_KEY))
                && SettingsCatalog.allowed("cards", "hdmi_port:com.tcl.tvinput/.passthrough/HW1")
                && "i".equals(SettingsCatalog.expectedType("cards", "hdmi_port:com.tcl.tvinput/.passthrough/HW1")));

        // 7. Red-Team regressions: HDMI 2.1 label parsing, A<->B port swap, full-disk 0L budget,
        //    download self-eviction guard, sync DisplaySafetyGuard commit, and SSRF numeric loopback
        check("hdmi_2_1_spec_version_does_not_shadow_port_4",
                InputSourcePolicy.extractHdmiPort("com.tcl.tvinput/.passthrough/HW9", "HDMI 2.1 (HDMI 4)") == 4
                && InputSourcePolicy.extractHdmiPort("com.tcl.tvinput/.passthrough/hdmi_1a", "") == 0);

        Map<String, Integer> swapSaved = new LinkedHashMap<>();
        swapSaved.put("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1001", 1);
        swapSaved.put("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1002", 2);
        Map<String, String> swapCurrent = new LinkedHashMap<>();
        swapCurrent.put("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1001", "HDMI 2");
        swapCurrent.put("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1002", "HDMI 1");
        Map<String, String> swapped = InputSourcePolicy.reconcileChangedHdmiIds(swapCurrent, swapSaved);
        check("hdmi_port_swap_reconciles_bidirectionally",
                swapped.size() == 2
                && "com.tcl.tvinput/.passthrough.TclPassthroughService/HW1002".equals(
                        swapped.get("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1001"))
                && "com.tcl.tvinput/.passthrough.TclPassthroughService/HW1001".equals(
                        swapped.get("com.tcl.tvinput/.passthrough.TclPassthroughService/HW1002")));

        check("full_disk_zero_usable_space_selects_lean_budget",
                StorageBudgetPolicy.resolveOnlineCacheBudgetBytes(PerformanceTier.TIER_QUALITY, false, 0L)
                        == StorageBudgetPolicy.BUDGET_LEAN_BYTES
                && StorageBudgetPolicy.resolveOnlineCacheBudgetBytes(PerformanceTier.TIER_QUALITY, false, -1L)
                        == StorageBudgetPolicy.BUDGET_STANDARD_BYTES);

        check("extra_protected_online_ids_prevent_self_eviction",
                StorageBudgetPolicy.isProtectedOnlineFile("newly_dl.mp4", Collections.singleton("newly_dl"))
                && StorageBudgetPolicy.isProtectedOnlineFile("poster-newly_dl.jpg", Collections.singleton("newly_dl"))
                && StorageBudgetPolicy.isStaleTempFileName("files", "wallpaper-lib-123.img")
                && StorageBudgetPolicy.isStaleTempFileName("files", "bing-daily.jpg.part")
                && StorageBudgetPolicy.isStaleTempFileName("cache", "phone-backup-99.zip"));

        // Crash-simulation prefs where async apply() is lost and only synchronous commit() persists
        SharedPreferences crashSimHome = new MemPrefs() {
            @Override public Editor edit() {
                final Editor base = super.edit();
                return new Editor() {
                    @Override public Editor putString(String k, String v) { base.putString(k, v); return this; }
                    @Override public Editor putStringSet(String k, Set<String> v) { base.putStringSet(k, v); return this; }
                    @Override public Editor putInt(String k, int v) { base.putInt(k, v); return this; }
                    @Override public Editor putLong(String k, long v) { base.putLong(k, v); return this; }
                    @Override public Editor putFloat(String k, float v) { base.putFloat(k, v); return this; }
                    @Override public Editor putBoolean(String k, boolean v) { base.putBoolean(k, v); return this; }
                    @Override public Editor remove(String k) { base.remove(k); return this; }
                    @Override public Editor clear() { base.clear(); return this; }
                    @Override public boolean commit() { return base.commit(); }
                    @Override public void apply() { /* simulated crash before async disk flush */ }
                };
            }
        };
        MemPrefs nestedGuard = new MemPrefs();
        DisplaySafetyGuard.armPending(crashSimHome, nestedGuard,
                PerformanceTier.OVERRIDE_SMOOTH, PerformanceTier.OVERRIDE_BALANCED);
        DisplaySafetyGuard.armPending(crashSimHome, nestedGuard,
                PerformanceTier.OVERRIDE_BALANCED, PerformanceTier.OVERRIDE_QUALITY);
        check("display_safety_sync_commit_and_nested_prior_preserved",
                PerformanceTier.readManualOverride(crashSimHome) == PerformanceTier.OVERRIDE_QUALITY
                && DisplaySafetyGuard.rollbackPending(crashSimHome, nestedGuard) == PerformanceTier.OVERRIDE_SMOOTH
                && PerformanceTier.readManualOverride(crashSimHome) == PerformanceTier.OVERRIDE_SMOOTH);

        check("ssrf_numeric_and_ipv6_loopback_variants_rejected",
                !WallpaperCatalogPolicy.userVideoImportUrl("http://2130706433/v.mp4")
                && !WallpaperCatalogPolicy.userVideoImportUrl("http://0x7f000001/v.mp4")
                && !WallpaperCatalogPolicy.userVideoImportUrl("http://0177.0.0.1/v.mp4")
                && !WallpaperCatalogPolicy.userVideoImportUrl("http://localhost./v.mp4")
                && !WallpaperCatalogPolicy.userVideoImportUrl("http://[0:0:0:0:0:0:0:1]/v.mp4")
                && !WallpaperCatalogPolicy.userVideoImportUrl("http://[::ffff:7f00:1]/v.mp4")
                && !WallpaperCatalogPolicy.userVideoImportUrl("http://[0000:0000:0000:0000:0000:ffff:127.0.0.1]/v.mp4")
                && !WallpaperCatalogPolicy.userVideoImportUrl("http://[::ffff:0:0]/v.mp4")
                && !WallpaperCatalogPolicy.userVideoImportUrl("http://0.1.2.3/v.mp4")
                && WallpaperCatalogPolicy.userVideoImportUrl("https://[1000::]/v.mp4")
                && WallpaperCatalogPolicy.userVideoImportUrl("https://cdn.example.com/snow.mp4"));

        // 120Hz 100-hour double timeline precision check (no FP32 ULP stall at >72.8h)
        ChristmasThanksView.InteractionController longIc = new ChristmasThanksView.InteractionController();
        double hundredHoursSec = 360_000.0;
        longIc.onConfirmKeyDown(0);
        check("xmas_100h_120hz_double_timeline_never_stalls_dismiss",
                longIc.onConfirmKeyUp(false, 10.35, hundredHoursSec) == ChristmasThanksView.InteractionController.ACTION_OPEN_ENVELOPE
                && longIc.triggerBack(hundredHoursSec + (1.0 / 120.0)) == ChristmasThanksView.InteractionController.ACTION_START_DISMISS
                && longIc.dismissElapsed(hundredHoursSec + (1.0 / 120.0) + 0.50) >= 0.49f);

        // 8. Christmas Desktop Dress-Up (FestiveDressPolicy) checks
        check("festive_dress_auto_window_dec_24_to_27_only",
                !FestiveDressPolicy.isActive(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 23)
                && FestiveDressPolicy.isActive(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 24)
                && FestiveDressPolicy.isActive(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 25)
                && FestiveDressPolicy.isActive(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 27)
                && !FestiveDressPolicy.isActive(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 28)
                && FestiveDressPolicy.isActive(FestiveDressPolicy.MODE_ALWAYS_ON, 7, 15)
                && !FestiveDressPolicy.isActive(FestiveDressPolicy.MODE_OFF, 12, 25));
        check("festive_dress_date_suffix_and_inertial_wiggle",
                " · 平安夜".equals(FestiveDressPolicy.festiveDateSuffix(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 24))
                && " · 圣诞快乐".equals(FestiveDressPolicy.festiveDateSuffix(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 25))
                && " · 圣诞季".equals(FestiveDressPolicy.festiveDateSuffix(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 26))
                && "".equals(FestiveDressPolicy.festiveDateSuffix(FestiveDressPolicy.MODE_AUTO_CHRISTMAS, 12, 28))
                && FestiveDressPolicy.hatWiggleDegrees(0f, 0f) == 0f
                && FestiveDressPolicy.hatWiggleDegrees(1f, 1f) == 0f
                && FestiveDressPolicy.hatWiggleDegrees(0.24f, 0.24f) < -4.0f
                && FestiveDressPolicy.hatWiggleDegrees(0.75f, 0.75f) > 2.5f
                && FestiveDressPolicy.hatWiggleDegrees(Float.NaN, 0.5f) == 0f
                && FestiveDressPolicy.focusHatOpacity(0f) == 0f
                && FestiveDressPolicy.focusHatOpacity(0.38f) == 0f
                && FestiveDressPolicy.focusHatOpacity(0.65f) > 0.45f
                && FestiveDressPolicy.focusHatOpacity(1f) == 1f
                && FestiveDressPolicy.focusHatDropOffsetPx(0.42f, 0.42f, 60f) < -10f
                && FestiveDressPolicy.focusHatDropOffsetPx(1f, 1f, 60f) == 0f);

        System.out.println("OK " + passed + " upgrade plan checks");
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        f.delete();
    }
}
