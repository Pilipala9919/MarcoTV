// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;

/**
 * Experimental opt-in policy for C3: reusing PlaybackListenerService rebind callbacks to trigger
 * Marco TV's existing RecoveryService when Home compatibility is enabled and HomeKeyService is
 * offline. Default OFF; adds zero permissions and never touches third-party services.
 */
final class NotificationRevivePolicy {
    static final String PREF_KEY = "notification_quick_revive";
    static final boolean DEFAULT_ENABLED = false;
    static final long QUICK_REVIVE_DELAY_MS = 500L;
    static final long COOLDOWN_MS = 15_000L;

    private NotificationRevivePolicy() {}

    static boolean isEnabled(SharedPreferences sysPrefs) {
        return sysPrefs != null && sysPrefs.getBoolean(PREF_KEY, DEFAULT_ENABLED);
    }

    static void setEnabled(SharedPreferences sysPrefs, boolean enabled) {
        if (sysPrefs == null) return;
        sysPrefs.edit().putBoolean(PREF_KEY, enabled).apply();
    }

    /**
     * Strict gate for triggering existing {@link RecoveryService} from
     * {@link PlaybackListenerService#onListenerConnected()}.
     *
     * <p>Requires {@code serviceEnabled == true} while {@code homeServiceConnected == false} so
     * that: (1) standby force-stop with cleared accessibility still falls through to the existing
     * 1500ms {@code restoreCompatAfterStandbyKill} path instead of being paused prematurely by
     * {@code respectExternalHomeServiceOff}; and (2) external interactive disabling of Marco TV's
     * accessibility service continues to pause and require explicit user confirmation rather than
     * silently re-enabling.
     */
    static boolean shouldTriggerQuickRevive(
            boolean optInEnabled,
            boolean unlocked,
            boolean compatEnabled,
            boolean paused,
            boolean compatResetPending,
            boolean serviceEnabled,
            boolean homeServiceConnected,
            boolean recoveryRunning,
            boolean authorized,
            boolean ownRebindInProgress,
            long nowElapsedMs,
            long lastTriggerElapsedMs) {
        if (!optInEnabled) return false;
        if (!unlocked || !compatEnabled || paused || compatResetPending) return false;
        if (!serviceEnabled || homeServiceConnected) return false;
        if (recoveryRunning || !authorized || ownRebindInProgress) return false;
        if (lastTriggerElapsedMs >= 0L) {
            long elapsed = nowElapsedMs - lastTriggerElapsedMs;
            if (elapsed < 0L || elapsed < COOLDOWN_MS) return false;
        }
        return true;
    }
}
