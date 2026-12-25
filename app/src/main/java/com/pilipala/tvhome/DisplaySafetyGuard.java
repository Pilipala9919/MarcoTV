// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 30-second countdown confirmation & crash-safe auto-rollback guard for heavy display/rendering
 * overrides on mid-tier or low-spec Android TV hardware (P2 Display Safety Valve).
 *
 * <p>When a device whose hardware auto-tier is {@link PerformanceTier#TIER_BALANCED} or
 * {@link PerformanceTier#TIER_SMOOTH} is manually forced to a heavier rendering tier (e.g. full
 * multi-layer shadows, 3D depth extrusions, sheen, parallax, and TextureView video compositing),
 * the new tier is applied immediately for live evaluation while a 30-second confirmation gate is
 * armed. If the user does not confirm within 30 seconds—or presses Back, or the TV process exits
 * before confirmation—the previous safe override is automatically restored.
 */
final class DisplaySafetyGuard {
    static final String GUARD_PREFS_NAME = "display_safety_guard";
    static final String KEY_PENDING = "pending_confirm";
    static final String KEY_PRIOR_OVERRIDE = "prior_override";
    static final String KEY_CANDIDATE_OVERRIDE = "candidate_override";
    static final int COUNTDOWN_SECONDS = 30;

    private DisplaySafetyGuard() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(GUARD_PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Resolves the effective tier (0=Quality, 1=Balanced, 2=Smooth) for a given manual override.
     */
    static int effectiveTierForOverride(int autoTier, int manualOverride) {
        int clampedAuto = PerformanceTier.clampTier(autoTier);
        int clampedOverride = PerformanceTier.clampOverride(manualOverride);
        if (clampedOverride == PerformanceTier.OVERRIDE_AUTO) {
            return clampedAuto;
        }
        return PerformanceTier.clampTier(clampedOverride - 1);
    }

    /**
     * Returns true when switching from {@code priorOverride} to {@code candidateOverride} pushes
     * rendering load heavier than BOTH the device's hardware recommendation ({@code autoTier})
     * and the previously active tier.
     */
    static boolean requiresSafetyConfirmation(int autoTier, int priorOverride, int candidateOverride) {
        int clampedAuto = PerformanceTier.clampTier(autoTier);
        if (clampedAuto <= PerformanceTier.TIER_QUALITY) {
            return false;
        }
        int priorEffective = effectiveTierForOverride(clampedAuto, priorOverride);
        int nextEffective = effectiveTierForOverride(clampedAuto, candidateOverride);
        return nextEffective < clampedAuto && nextEffective < priorEffective;
    }

    private static void commitManualOverrideSync(SharedPreferences homePrefs, int override) {
        int clamped = PerformanceTier.clampOverride(override);
        if (clamped == PerformanceTier.OVERRIDE_AUTO) {
            homePrefs.edit().remove(PerformanceTier.PREF_OVERRIDE).commit();
        } else {
            homePrefs.edit().putInt(PerformanceTier.PREF_OVERRIDE, clamped).commit();
        }
    }

    /**
     * Arms persistent crash-safe rollback metadata right as the candidate override is applied.
     * Preserves the original confirmed {@code KEY_PRIOR_OVERRIDE} if another safety confirmation
     * was already pending.
     */
    static void armPending(SharedPreferences homePrefs, SharedPreferences guardPrefs,
                           int priorOverride, int candidateOverride) {
        if (homePrefs == null || guardPrefs == null) return;
        int safePrior = guardPrefs.getBoolean(KEY_PENDING, false)
                ? PerformanceTier.clampOverride(guardPrefs.getInt(KEY_PRIOR_OVERRIDE, priorOverride))
                : PerformanceTier.clampOverride(priorOverride);
        int safeCandidate = PerformanceTier.clampOverride(candidateOverride);
        guardPrefs.edit()
                .putBoolean(KEY_PENDING, true)
                .putInt(KEY_PRIOR_OVERRIDE, safePrior)
                .putInt(KEY_CANDIDATE_OVERRIDE, safeCandidate)
                .commit();
        commitManualOverrideSync(homePrefs, safeCandidate);
    }

    /**
     * Marks the active candidate override as confirmed by the user and clears rollback metadata.
     */
    static void confirmPending(SharedPreferences guardPrefs) {
        if (guardPrefs == null) return;
        guardPrefs.edit()
                .remove(KEY_PENDING)
                .remove(KEY_PRIOR_OVERRIDE)
                .remove(KEY_CANDIDATE_OVERRIDE)
                .commit();
    }

    /**
     * Rolls back an unconfirmed candidate override to the prior safe setting, committing
     * {@code homePrefs} synchronously before clearing {@code guardPrefs} so an abrupt process exit
     * can never lose the rollback state.
     *
     * @return the restored manual override value, or {@code -1} if no rollback was pending.
     */
    static int rollbackPending(SharedPreferences homePrefs, SharedPreferences guardPrefs) {
        if (homePrefs == null || guardPrefs == null) return -1;
        if (!guardPrefs.getBoolean(KEY_PENDING, false)) return -1;
        int prior = PerformanceTier.clampOverride(
                guardPrefs.getInt(KEY_PRIOR_OVERRIDE, PerformanceTier.OVERRIDE_AUTO));
        commitManualOverrideSync(homePrefs, prior);
        confirmPending(guardPrefs);
        return prior;
    }

    /**
     * formatting helper for the 30s countdown dialog button label.
     */
    static String rollbackButtonLabel(int remainingSeconds) {
        int clamped = Math.max(0, Math.min(COUNTDOWN_SECONDS, remainingSeconds));
        return "恢复原设置（" + clamped + " 秒）";
    }
}
