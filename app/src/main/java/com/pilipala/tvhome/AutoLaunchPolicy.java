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
    static final long BOOT_PENDING_WINDOW_MS = 120_000L;
    static final int MAX_ID_LENGTH = 500;

    interface TargetChecker {
        boolean appExists(String targetId);
        boolean inputExists(String targetId);
    }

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

    static boolean isWithinBootWindow(long elapsedRealtimeMs) {
        return elapsedRealtimeMs >= 0L && elapsedRealtimeMs <= BOOT_PENDING_WINDOW_MS;
    }

    static boolean isBackupKey(String key) {
        return PREF_ID.equals(key) || PREF_LABEL.equals(key) || PREF_KIND.equals(key);
    }

    /**
     * Device-specific TV input sources (KIND_INPUT) must never be exported into cross-device backups.
     * Empty targets are also omitted cleanly.
     */
    static boolean shouldExcludeFromBackup(SharedPreferences homePrefs, String key) {
        if (!isBackupKey(key)) return false;
        Target current = read(homePrefs);
        return current.isEmpty() || current.kind == KIND_INPUT;
    }

    /** Validates a restored auto-launch target exists on this device; clears it if missing. */
    static boolean sanitizeRestoredTarget(SharedPreferences homePrefs, TargetChecker checker) {
        if (homePrefs == null) return false;
        Target current = read(homePrefs);
        if (current.isEmpty()) {
            if (homePrefs.contains(PREF_ID) || homePrefs.contains(PREF_LABEL) || homePrefs.contains(PREF_KIND)) {
                clear(homePrefs);
                return true;
            }
            return false;
        }
        boolean exists = false;
        if (checker != null) {
            exists = current.kind == KIND_INPUT
                    ? checker.inputExists(current.id)
                    : checker.appExists(current.id);
        }
        if (!exists) {
            clear(homePrefs);
            return true;
        }
        return false;
    }

    static boolean sanitizeRestoredTarget(SharedPreferences homePrefs,
                                          Set<String> installedPackages,
                                          Set<String> availableInputIds) {
        return sanitizeRestoredTarget(homePrefs, new TargetChecker() {
            @Override public boolean appExists(String targetId) {
                return installedPackages != null && installedPackages.contains(packageNameOf(targetId));
            }
            @Override public boolean inputExists(String targetId) {
                return availableInputIds != null && availableInputIds.contains(targetId);
            }
        });
    }

    /** Records a boot round only within the 120s post-boot window so native-HOME boot arrival triggers once. */
    static void markBootPending(SharedPreferences statePrefs, String bootRoundKey, long elapsedRealtimeMs) {
        if (statePrefs == null || bootRoundKey == null || bootRoundKey.isEmpty()) return;
        if (!isWithinBootWindow(elapsedRealtimeMs)) {
            if (statePrefs.contains(PREF_PENDING_BOOT_ROUND)) {
                statePrefs.edit().remove(PREF_PENDING_BOOT_ROUND).apply();
            }
            return;
        }
        String consumed = statePrefs.getString(PREF_CONSUMED_BOOT_ROUND, "");
        if (bootRoundKey.equals(consumed)) return;
        statePrefs.edit().putString(PREF_PENDING_BOOT_ROUND, bootRoundKey).apply();
    }

    /**
     * Checks CONSUMED_BOOT_ROUND before honoring EXTRA_BOOT_LAUNCH so Activity recreate() never
     * triggers boot auto-launch a second time in the same boot round.
     */
    static boolean consumeBootLaunchExtra(SharedPreferences statePrefs, String bootRoundKey, long elapsedRealtimeMs) {
        if (statePrefs == null || bootRoundKey == null || bootRoundKey.isEmpty()) return false;
        String consumed = statePrefs.getString(PREF_CONSUMED_BOOT_ROUND, "");
        if (bootRoundKey.equals(consumed)) {
            if (statePrefs.contains(PREF_PENDING_BOOT_ROUND)) {
                statePrefs.edit().remove(PREF_PENDING_BOOT_ROUND).apply();
            }
            return false;
        }
        statePrefs.edit()
                .remove(PREF_PENDING_BOOT_ROUND)
                .putString(PREF_CONSUMED_BOOT_ROUND, bootRoundKey)
                .apply();
        return isWithinBootWindow(elapsedRealtimeMs);
    }

    /**
     * Consumes a pending boot round at most once per boot, strictly within 120s after boot.
     * Ordinary Home returns never trigger boot auto-launch and clear any lingering pending marker.
     */
    static boolean consumePendingBoot(SharedPreferences statePrefs, String bootRoundKey,
                                      long elapsedRealtimeMs, boolean ordinaryHomeReturn) {
        if (statePrefs == null || bootRoundKey == null || bootRoundKey.isEmpty()) return false;
        if (ordinaryHomeReturn) {
            if (statePrefs.contains(PREF_PENDING_BOOT_ROUND)) {
                statePrefs.edit().remove(PREF_PENDING_BOOT_ROUND).apply();
            }
            return false;
        }
        if (!isWithinBootWindow(elapsedRealtimeMs)) {
            statePrefs.edit()
                    .remove(PREF_PENDING_BOOT_ROUND)
                    .putString(PREF_CONSUMED_BOOT_ROUND, bootRoundKey)
                    .apply();
            return false;
        }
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
