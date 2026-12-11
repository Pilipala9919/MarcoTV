// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import java.util.Set;

/**
 * Policy and storage contract for F2 boot / wake auto-launch target (app or TV input source).
 * Enforces a single global target, 1.5s first-frame grace delay, uninstall auto-clear, and
 * strict gating when "唤醒后恢复桌面" (recent_wake) is turned off.
 */
final class AutoLaunchPolicy {
    static final String PREF_ID = "auto_launch_id";
    static final String PREF_LABEL = "auto_launch_label";
    static final String PREF_KIND = "auto_launch_kind";
    static final String PREF_PENDING_BOOT_ROUND = "auto_launch_pending_boot_round";
    static final String PREF_CONSUMED_BOOT_ROUND = "auto_launch_consumed_boot_round";
    static final String EXTRA_BOOT_LAUNCH = "auto_launch_boot";
    static final String EXTRA_WAKE_LAUNCH = "wake_recovery";

    static final int KIND_APP = 0;
    static final int KIND_INPUT = 1;
    static final long DELAY_MS = 1500L;
    static final int MAX_ID_LENGTH = 500;

    enum Trigger {
        NONE,
        BOOT,
        WAKE
    }

    static final class Target {
        final String id;
        final String label;
        final int kind;

        Target(String id, String label, int kind) {
            this.id = id == null ? "" : id.trim();
            this.label = label == null ? "" : label.trim();
            this.kind = kind == KIND_INPUT ? KIND_INPUT : KIND_APP;
        }

        boolean isEmpty() {
            return id.isEmpty();
        }

        String displayLabel() {
            return label.isEmpty() ? id : label;
        }
    }

    private AutoLaunchPolicy() {}

    static Target read(SharedPreferences prefs) {
        if (prefs == null) return new Target("", "", KIND_APP);
        String id = prefs.getString(PREF_ID, "");
        String label = prefs.getString(PREF_LABEL, "");
        int kind = prefs.getInt(PREF_KIND, KIND_APP);
        return new Target(id, label, kind);
    }

    static boolean hasTarget(SharedPreferences prefs) {
        return !read(prefs).isEmpty();
    }

    static boolean isCurrentTarget(SharedPreferences prefs, String tileId) {
        if (tileId == null || tileId.trim().isEmpty()) return false;
        Target current = read(prefs);
        return !current.isEmpty() && current.id.equals(tileId.trim());
    }

    /** Atomically replaces the single global auto-launch target (app or input source). */
    static void set(SharedPreferences prefs, String id, String label, int kind) {
        if (prefs == null) return;
        String cleanId = id == null ? "" : id.trim();
        if (cleanId.isEmpty() || cleanId.length() > MAX_ID_LENGTH) {
            clear(prefs);
            return;
        }
        String cleanLabel = label == null ? "" : label.trim();
        if (cleanLabel.length() > 120) cleanLabel = cleanLabel.substring(0, 120);
        int cleanKind = kind == KIND_INPUT ? KIND_INPUT : KIND_APP;
        prefs.edit()
                .putString(PREF_ID, cleanId)
                .putString(PREF_LABEL, cleanLabel.isEmpty() ? cleanId : cleanLabel)
                .putInt(PREF_KIND, cleanKind)
                .apply();
    }

    static void clear(SharedPreferences prefs) {
        if (prefs == null) return;
        prefs.edit()
                .remove(PREF_ID)
                .remove(PREF_LABEL)
                .remove(PREF_KIND)
                .apply();
    }

    static String packageNameOf(String id) {
        if (id == null) return "";
        String trimmed = id.trim();
        int slash = trimmed.indexOf('/');
        return slash > 0 ? trimmed.substring(0, slash) : trimmed;
    }

    /**
     * Auto-clears the stored target when its backing application package is uninstalled
     * (ignored for in-place package upgrades where replacing == true, and ignored for TV input targets).
     */
    static boolean clearIfPackageUninstalled(SharedPreferences prefs, String removedPackage, boolean replacing) {
        if (prefs == null || replacing || removedPackage == null || removedPackage.isEmpty()) return false;
        Target current = read(prefs);
        if (current.isEmpty() || current.kind != KIND_APP) return false;
        if (removedPackage.equals(packageNameOf(current.id))) {
            clear(prefs);
            return true;
        }
        return false;
    }

    /** Clears an app target if its package is no longer among installed packages. */
    static boolean clearIfAppMissing(SharedPreferences prefs, Set<String> installedPackages) {
        if (prefs == null || installedPackages == null) return false;
        Target current = read(prefs);
        if (current.isEmpty() || current.kind != KIND_APP) return false;
        String pkg = packageNameOf(current.id);
        if (!installedPackages.contains(pkg)) {
            clear(prefs);
            return true;
        }
        return false;
    }

    static String menuLabel(boolean isCurrent) {
        return isCurrent ? "取消开机打开" : "设为开机打开";
    }

    /**
     * Decides whether a pending boot or wake trigger may launch the configured target after the 1.5s delay.
     * - WAKE requires "唤醒后恢复桌面" (recent_wake) to be enabled.
     * - BOOT is allowed whenever BootReceiver / boot round brings up Marco TV, even if recent_wake is off.
     * - Ordinary home returns (Trigger.NONE) never auto-launch.
     */
    static boolean shouldLaunch(Target target, Trigger trigger, boolean recentWakeEnabled,
                                boolean foreground, boolean dialogsOpen, boolean controlCenterOpen,
                                boolean recentsVisible, boolean ambientRequested) {
        if (target == null || target.isEmpty()) return false;
        if (trigger == null || trigger == Trigger.NONE) return false;
        if (trigger == Trigger.WAKE && !recentWakeEnabled) return false;
        if (!foreground || dialogsOpen || controlCenterOpen || recentsVisible || ambientRequested) return false;
        return true;
    }

    /** Records a boot round so native-HOME boot arrival also triggers auto-launch once per boot. */
    static void markBootPending(SharedPreferences statePrefs, String bootRoundKey) {
        if (statePrefs == null || bootRoundKey == null || bootRoundKey.isEmpty()) return;
        String consumed = statePrefs.getString(PREF_CONSUMED_BOOT_ROUND, "");
        if (bootRoundKey.equals(consumed)) return;
        statePrefs.edit().putString(PREF_PENDING_BOOT_ROUND, bootRoundKey).apply();
    }

    /** Consumes a pending boot round at most once per boot. */
    static boolean consumePendingBoot(SharedPreferences statePrefs, String bootRoundKey) {
        if (statePrefs == null || bootRoundKey == null || bootRoundKey.isEmpty()) return false;
        String pending = statePrefs.getString(PREF_PENDING_BOOT_ROUND, "");
        String consumed = statePrefs.getString(PREF_CONSUMED_BOOT_ROUND, "");
        if (!bootRoundKey.equals(pending) || bootRoundKey.equals(consumed)) return false;
        statePrefs.edit()
                .remove(PREF_PENDING_BOOT_ROUND)
                .putString(PREF_CONSUMED_BOOT_ROUND, bootRoundKey)
                .apply();
        return true;
    }

    static void markBootConsumed(SharedPreferences statePrefs, String bootRoundKey) {
        if (statePrefs == null || bootRoundKey == null || bootRoundKey.isEmpty()) return;
        statePrefs.edit()
                .remove(PREF_PENDING_BOOT_ROUND)
                .putString(PREF_CONSUMED_BOOT_ROUND, bootRoundKey)
                .apply();
    }
}
