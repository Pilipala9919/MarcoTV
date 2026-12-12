// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import java.util.*;

/** Offline checks for F2 boot / wake auto-launch policy, uninstall auto-clear, and recent_wake gating. */
public final class AutoLaunchChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        MemPrefs prefs = new MemPrefs();
        MemPrefs statePrefs = new MemPrefs();

        // 1. Default empty state & 1.5s delay constant
        check("default_target_is_empty_and_delay_is_1500ms",
                !AutoLaunchPolicy.hasTarget(prefs)
                        && AutoLaunchPolicy.DELAY_MS == 1500L
                        && "设为开机打开".equals(AutoLaunchPolicy.menuLabel(false))
                        && "取消开机打开".equals(AutoLaunchPolicy.menuLabel(true)));

        // 2. Single global target & repeated / replacement setting (app -> input -> app)
        AutoLaunchPolicy.set(prefs, "com.video.player", "播放器", AutoLaunchPolicy.KIND_APP);
        AutoLaunchPolicy.Target t1 = AutoLaunchPolicy.read(prefs);
        check("set_app_target_stores_single_slot",
                t1.id.equals("com.video.player") && t1.label.equals("播放器")
                        && t1.kind == AutoLaunchPolicy.KIND_APP
                        && AutoLaunchPolicy.isCurrentTarget(prefs, "com.video.player"));

        // Repeated setting of same target stays idempotent
        AutoLaunchPolicy.set(prefs, "com.video.player", "播放器", AutoLaunchPolicy.KIND_APP);
        check("repeated_set_same_target_is_idempotent",
                AutoLaunchPolicy.isCurrentTarget(prefs, "com.video.player")
                        && AutoLaunchPolicy.read(prefs).label.equals("播放器"));

        // Replacing with an HDMI input overwrites previous app globally
        AutoLaunchPolicy.set(prefs, "com.droidlogic.tvinput/.Hdmi1/HW5", "HDMI 1", AutoLaunchPolicy.KIND_INPUT);
        AutoLaunchPolicy.Target t2 = AutoLaunchPolicy.read(prefs);
        check("setting_new_input_replaces_previous_app_globally",
                !AutoLaunchPolicy.isCurrentTarget(prefs, "com.video.player")
                        && AutoLaunchPolicy.isCurrentTarget(prefs, "com.droidlogic.tvinput/.Hdmi1/HW5")
                        && t2.kind == AutoLaunchPolicy.KIND_INPUT);

        // 3. Uninstall auto-clear behavior
        // Uninstalling a package while target is an HDMI input must NOT clear the input target
        check("uninstall_does_not_clear_input_target",
                !AutoLaunchPolicy.clearIfPackageUninstalled(prefs, "com.droidlogic.tvinput", false)
                        && AutoLaunchPolicy.hasTarget(prefs));

        // Switch back to an app target (including manual pkg/activity format)
        AutoLaunchPolicy.set(prefs, "com.media.app/com.media.app.Main", "媒体应用", AutoLaunchPolicy.KIND_APP);
        // Uninstalling unrelated package must NOT clear
        check("uninstall_unrelated_package_preserves_target",
                !AutoLaunchPolicy.clearIfPackageUninstalled(prefs, "com.other.app", false)
                        && AutoLaunchPolicy.isCurrentTarget(prefs, "com.media.app/com.media.app.Main"));
        // Upgrading/replacing the target package (replacing == true) must NOT clear
        check("package_upgrade_replacing_preserves_target",
                !AutoLaunchPolicy.clearIfPackageUninstalled(prefs, "com.media.app", true)
                        && AutoLaunchPolicy.isCurrentTarget(prefs, "com.media.app/com.media.app.Main"));
        // True uninstall of target package auto-clears
        check("uninstall_target_package_auto_clears",
                AutoLaunchPolicy.clearIfPackageUninstalled(prefs, "com.media.app", false)
                        && !AutoLaunchPolicy.hasTarget(prefs));

        // Catalog missing sweep clears missing app target, preserves present app & input targets
        AutoLaunchPolicy.set(prefs, "com.gone.app", "已卸载应用", AutoLaunchPolicy.KIND_APP);
        Set<String> installed = new HashSet<>(Arrays.asList("com.stay.app", "com.other.app"));
        check("catalog_sweep_clears_missing_app_target",
                AutoLaunchPolicy.clearIfAppMissing(prefs, installed) && !AutoLaunchPolicy.hasTarget(prefs));

        AutoLaunchPolicy.set(prefs, "com.stay.app", "保留应用", AutoLaunchPolicy.KIND_APP);
        check("catalog_sweep_keeps_installed_app_target",
                !AutoLaunchPolicy.clearIfAppMissing(prefs, installed) && AutoLaunchPolicy.hasTarget(prefs));

        AutoLaunchPolicy.set(prefs, "hdmi/HW1", "PS5", AutoLaunchPolicy.KIND_INPUT);
        check("catalog_sweep_keeps_input_target",
                !AutoLaunchPolicy.clearIfAppMissing(prefs, installed) && AutoLaunchPolicy.hasTarget(prefs));

        // 4. Combination logic with "唤醒后恢复桌面" (recent_wake) ON vs OFF
        AutoLaunchPolicy.Target active = AutoLaunchPolicy.read(prefs);
        check("wake_trigger_allowed_when_recent_wake_on",
                AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.WAKE, true, true, false, false, false, false));
        check("wake_trigger_blocked_when_recent_wake_off",
                !AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.WAKE, false, true, false, false, false, false));
        check("boot_trigger_allowed_even_when_recent_wake_off",
                AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.BOOT, false, true, false, false, false, false));
        check("boot_trigger_allowed_when_recent_wake_on",
                AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.BOOT, true, true, false, false, false, false));
        check("normal_home_trigger_never_auto_launches",
                !AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.NONE, true, true, false, false, false, false));
        check("overlay_or_background_blocks_auto_launch",
                !AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.BOOT, true, false, false, false, false, false)
                        && !AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.BOOT, true, true, true, false, false, false)
                        && !AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.BOOT, true, true, false, true, false, false)
                        && !AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.BOOT, true, true, false, false, true, false)
                        && !AutoLaunchPolicy.shouldLaunch(active, AutoLaunchPolicy.Trigger.BOOT, true, true, false, false, false, true));

        // 5. One-shot per-boot-round pending/consume semantics with 120s TTL and ordinary-home block
        check("boot_window_constant_is_120s",
                AutoLaunchPolicy.BOOT_PENDING_WINDOW_MS == 120_000L
                        && AutoLaunchPolicy.isWithinBootWindow(0L)
                        && AutoLaunchPolicy.isWithinBootWindow(120_000L)
                        && !AutoLaunchPolicy.isWithinBootWindow(120_001L)
                        && !AutoLaunchPolicy.isWithinBootWindow(-1L));

        AutoLaunchPolicy.markBootPending(statePrefs, "bc:12", 15_000L);
        check("pending_boot_round_consumed_once_within_120s",
                AutoLaunchPolicy.consumePendingBoot(statePrefs, "bc:12", 30_000L, false)
                        && !AutoLaunchPolicy.consumePendingBoot(statePrefs, "bc:12", 31_000L, false));
        AutoLaunchPolicy.markBootPending(statePrefs, "bc:12", 32_000L);
        check("same_boot_round_cannot_rearm_after_consume",
                !AutoLaunchPolicy.consumePendingBoot(statePrefs, "bc:12", 35_000L, false));

        // Expired boot pending (>120s since boot) is voided and never triggers
        AutoLaunchPolicy.markBootPending(statePrefs, "bc:13", 10_000L);
        check("expired_boot_pending_after_120s_is_voided",
                !AutoLaunchPolicy.consumePendingBoot(statePrefs, "bc:13", 120_001L, false)
                        && !statePrefs.contains(AutoLaunchPolicy.PREF_PENDING_BOOT_ROUND)
                        && !AutoLaunchPolicy.consumePendingBoot(statePrefs, "bc:13", 50_000L, false));

        // Ordinary Home return never triggers even within 120s of boot, and clears lingering pending
        AutoLaunchPolicy.markBootPending(statePrefs, "bc:14", 10_000L);
        check("ordinary_home_return_never_triggers_auto_launch",
                !AutoLaunchPolicy.consumePendingBoot(statePrefs, "bc:14", 25_000L, true)
                        && !statePrefs.contains(AutoLaunchPolicy.PREF_PENDING_BOOT_ROUND));

        // Late BootReceiver broadcast (>120s) never arms pending
        AutoLaunchPolicy.markBootPending(statePrefs, "bc:15", 130_000L);
        check("late_boot_receiver_after_120s_does_not_arm_pending",
                !statePrefs.contains(AutoLaunchPolicy.PREF_PENDING_BOOT_ROUND)
                        && !AutoLaunchPolicy.consumePendingBoot(statePrefs, "bc:15", 131_000L, false));

        // EXTRA_BOOT_LAUNCH checks CONSUMED_BOOT_ROUND first so Activity recreate() never repeats
        AutoLaunchPolicy.markBootPending(statePrefs, "bc:16", 8_000L);
        check("extra_boot_launch_checks_consumed_round_and_prevents_recreate_duplicate",
                AutoLaunchPolicy.consumeBootLaunchExtra(statePrefs, "bc:16", 12_000L)
                        && !AutoLaunchPolicy.consumeBootLaunchExtra(statePrefs, "bc:16", 13_000L)
                        && !AutoLaunchPolicy.consumePendingBoot(statePrefs, "bc:16", 14_000L, false));

        // EXTRA_BOOT_LAUNCH expired (>120s) also refuses and consumes round
        check("extra_boot_launch_expired_after_120s_rejected",
                !AutoLaunchPolicy.consumeBootLaunchExtra(statePrefs, "bc:17", 125_000L)
                        && !AutoLaunchPolicy.consumeBootLaunchExtra(statePrefs, "bc:17", 20_000L));

        // 6. Backup rules: KIND_INPUT excluded from backup; restore validates target existence
        AutoLaunchPolicy.set(prefs, "com.droidlogic.tvinput/.Hdmi1/HW5", "HDMI 1", AutoLaunchPolicy.KIND_INPUT);
        check("input_target_excluded_from_backup_export",
                AutoLaunchPolicy.shouldExcludeFromBackup(prefs, AutoLaunchPolicy.PREF_ID)
                        && AutoLaunchPolicy.shouldExcludeFromBackup(prefs, AutoLaunchPolicy.PREF_LABEL)
                        && AutoLaunchPolicy.shouldExcludeFromBackup(prefs, AutoLaunchPolicy.PREF_KIND)
                        && !AutoLaunchPolicy.shouldExcludeFromBackup(prefs, "card_radius"));

        AutoLaunchPolicy.set(prefs, "com.stay.app", "保留应用", AutoLaunchPolicy.KIND_APP);
        check("app_target_included_in_backup_export",
                !AutoLaunchPolicy.shouldExcludeFromBackup(prefs, AutoLaunchPolicy.PREF_ID)
                        && !AutoLaunchPolicy.shouldExcludeFromBackup(prefs, AutoLaunchPolicy.PREF_LABEL)
                        && !AutoLaunchPolicy.shouldExcludeFromBackup(prefs, AutoLaunchPolicy.PREF_KIND));

        // Restore validation: missing app cleared, existing app kept, missing input cleared, existing input kept
        Set<String> availableInputs = new HashSet<>(Collections.singletonList("hdmi/HW1"));
        AutoLaunchPolicy.set(prefs, "com.missing.app", "不存在", AutoLaunchPolicy.KIND_APP);
        check("restore_clears_missing_app_target",
                AutoLaunchPolicy.sanitizeRestoredTarget(prefs, installed, availableInputs)
                        && !AutoLaunchPolicy.hasTarget(prefs));

        AutoLaunchPolicy.set(prefs, "com.stay.app", "保留应用", AutoLaunchPolicy.KIND_APP);
        check("restore_keeps_existing_app_target",
                !AutoLaunchPolicy.sanitizeRestoredTarget(prefs, installed, availableInputs)
                        && AutoLaunchPolicy.isCurrentTarget(prefs, "com.stay.app"));

        AutoLaunchPolicy.set(prefs, "hdmi/FOREIGN_HW9", "外部信号源", AutoLaunchPolicy.KIND_INPUT);
        check("restore_clears_missing_input_target",
                AutoLaunchPolicy.sanitizeRestoredTarget(prefs, installed, availableInputs)
                        && !AutoLaunchPolicy.hasTarget(prefs));

        AutoLaunchPolicy.set(prefs, "hdmi/HW1", "HDMI 1", AutoLaunchPolicy.KIND_INPUT);
        check("restore_keeps_existing_input_target",
                !AutoLaunchPolicy.sanitizeRestoredTarget(prefs, installed, availableInputs)
                        && AutoLaunchPolicy.isCurrentTarget(prefs, "hdmi/HW1"));

        // 7. Cancel in settings clears cleanly; backup allowlist & SettingsTaxonomy synced
        AutoLaunchPolicy.clear(prefs);
        check("manual_cancel_clears_target", !AutoLaunchPolicy.hasTarget(prefs));
        check("backup_allowlist_and_taxonomy_synced",
                SettingsCatalog.allowed("home", AutoLaunchPolicy.PREF_ID)
                        && "s".equals(SettingsCatalog.expectedType("home", AutoLaunchPolicy.PREF_ID))
                        && SettingsCatalog.allowed("home", AutoLaunchPolicy.PREF_LABEL)
                        && "s".equals(SettingsCatalog.expectedType("home", AutoLaunchPolicy.PREF_LABEL))
                        && SettingsCatalog.allowed("home", AutoLaunchPolicy.PREF_KIND)
                        && "i".equals(SettingsCatalog.expectedType("home", AutoLaunchPolicy.PREF_KIND))
                        && SettingsTaxonomy.findItem("auto_launch_target") != null);

        System.out.println("OK " + passed + " auto launch checks");
    }

    private static final class MemPrefs implements SharedPreferences {
        final Map<String, Object> map = new HashMap<>();
        @Override public Map<String, ?> getAll() { return new HashMap<>(map); }
        @Override public String getString(String k, String d) { return map.containsKey(k) ? (String) map.get(k) : d; }
        @Override public Set<String> getStringSet(String k, Set<String> d) { return d; }
        @Override public int getInt(String k, int d) { return map.containsKey(k) ? (Integer) map.get(k) : d; }
        @Override public long getLong(String k, long d) { return d; }
        @Override public float getFloat(String k, float d) { return d; }
        @Override public boolean getBoolean(String k, boolean d) { return map.containsKey(k) ? (Boolean) map.get(k) : d; }
        @Override public boolean contains(String k) { return map.containsKey(k); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public Editor edit() {
            return new Editor() {
                final Map<String, Object> pending = new HashMap<>();
                final Set<String> removed = new HashSet<>();
                boolean clear;
                @Override public Editor putString(String k, String v) { pending.put(k, v); removed.remove(k); return this; }
                @Override public Editor putStringSet(String k, Set<String> v) { pending.put(k, v); removed.remove(k); return this; }
                @Override public Editor putInt(String k, int v) { pending.put(k, v); removed.remove(k); return this; }
                @Override public Editor putLong(String k, long v) { pending.put(k, v); removed.remove(k); return this; }
                @Override public Editor putFloat(String k, float v) { pending.put(k, v); removed.remove(k); return this; }
                @Override public Editor putBoolean(String k, boolean v) { pending.put(k, v); removed.remove(k); return this; }
                @Override public Editor remove(String k) { removed.add(k); pending.remove(k); return this; }
                @Override public Editor clear() { clear = true; pending.clear(); return this; }
                @Override public boolean commit() {
                    if (clear) map.clear();
                    for (String k : removed) map.remove(k);
                    map.putAll(pending);
                    return true;
                }
                @Override public void apply() { commit(); }
            };
        }
    }
}
