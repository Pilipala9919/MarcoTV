// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Guards jumps into OEM Android TV system settings against empty/unexported/disabled stub shells
 * and async cross-process crashes (e.g. Android 14 OEM TV settings throwing in onCreatePreferences
 * and immediately bouncing back to the launcher).
 */
final class SystemSettingsGuard {
    static final long INSTANT_BOUNCE_MS = 1200L;
    static final long SUSPECT_BOUNCE_MS = 1800L;
    static final int SUSPECT_BOUNCE_LIMIT = 2;

    private static final String PREF_PENDING_ACTION = "settings_pending_action";
    private static final String PREF_PENDING_ELAPSED = "settings_pending_elapsed";
    private static final String PREF_BROKEN_FP_PREFIX = "settings_broken_fp:";
    private static final String PREF_SUSPECT_COUNT_PREFIX = "settings_bounce_cnt:";
    private static final String PREF_SUSPECT_FP_PREFIX = "settings_bounce_fp:";

    enum BounceOutcome {
        NONE,
        GOAL_ACHIEVED,
        NORMAL_RETURN,
        SUSPECT_BOUNCE,
        TRIPPED_BROKEN
    }
    private static final String[] KNOWN_OEM_TV_SETTINGS_PACKAGES = {
            "com.android.tv.settings",
            "com.google.android.tv.settings",
            "com.xiaomi.mitv.settings",
            "com.tcl.settings",
            "com.hisense.tv.settings",
            "com.skyworth.tvos.settings",
            "com.haier.tv.settings",
            "com.changhong.easysetting",
            "com.konka.settings",
            "com.android.settings"
    };

    private SystemSettingsGuard() {}

    static String buildFirmwareFingerprint(String fingerprint, String incremental) {
        String fp = fingerprint == null ? "" : fingerprint.trim();
        String inc = incremental == null ? "" : incremental.trim();
        return fp + "|" + inc;
    }

    static String currentFirmwareFingerprint() {
        return buildFirmwareFingerprint(Build.FINGERPRINT, Build.VERSION.INCREMENTAL);
    }

    static boolean isActionBroken(SharedPreferences prefs, String action, String currentFingerprint) {
        if (prefs == null || action == null || action.isEmpty()) return false;
        String fp = currentFingerprint == null ? "" : currentFingerprint;
        if (fp.isEmpty()) return false;
        String stored = prefs.getString(PREF_BROKEN_FP_PREFIX + action, "");
        return !stored.isEmpty() && stored.equals(fp);
    }

    static boolean isActionBroken(Context context, String action) {
        if (context == null || action == null || action.isEmpty()) return false;
        return isActionBroken(HomeSetup.prefs(context), action, currentFirmwareFingerprint());
    }

    static void markActionBroken(SharedPreferences prefs, String action, String currentFingerprint) {
        if (prefs == null || action == null || action.isEmpty()) return;
        String fp = currentFingerprint == null ? "" : currentFingerprint;
        if (fp.isEmpty()) return;
        prefs.edit()
                .putString(PREF_BROKEN_FP_PREFIX + action, fp)
                .remove(PREF_SUSPECT_COUNT_PREFIX + action)
                .remove(PREF_SUSPECT_FP_PREFIX + action)
                .commit();
    }

    static void recordPendingLaunch(SharedPreferences prefs, String action, long launchElapsedMs) {
        if (prefs == null || action == null || action.isEmpty()) return;
        prefs.edit()
                .putString(PREF_PENDING_ACTION, action)
                .putLong(PREF_PENDING_ELAPSED, launchElapsedMs)
                .commit();
    }

    static void clearPendingLaunch(SharedPreferences prefs) {
        if (prefs == null) return;
        if (!prefs.contains(PREF_PENDING_ACTION) && !prefs.contains(PREF_PENDING_ELAPSED)) return;
        prefs.edit().remove(PREF_PENDING_ACTION).remove(PREF_PENDING_ELAPSED).commit();
    }

    static void clearPendingLaunch(Context context) {
        if (context == null) return;
        clearPendingLaunch(HomeSetup.prefs(context));
    }

    /**
     * Evaluates a return to the host Activity after launching an external system settings action.
     * A single unmet round-trip under {@link #INSTANT_BOUNCE_MS} (or {@link #SUSPECT_BOUNCE_LIMIT}
     * consecutive bounces under {@link #SUSPECT_BOUNCE_MS}) trips the firmware-bound circuit breaker
     * so broken OEM settings components stop looping; OTA firmware changes auto-reset detection.
     */
    static BounceOutcome evaluateReturn(SharedPreferences prefs, String expectedAction,
                                        long resumeElapsedMs, boolean goalAchieved,
                                        String currentFingerprint) {
        if (prefs == null || expectedAction == null || expectedAction.isEmpty()) {
            return BounceOutcome.NONE;
        }
        String pendingAction = prefs.getString(PREF_PENDING_ACTION, "");
        if (!expectedAction.equals(pendingAction)) {
            return BounceOutcome.NONE;
        }
        long launchElapsedMs = prefs.getLong(PREF_PENDING_ELAPSED, -1L);
        prefs.edit().remove(PREF_PENDING_ACTION).remove(PREF_PENDING_ELAPSED).commit();
        if (goalAchieved) {
            prefs.edit()
                    .remove(PREF_BROKEN_FP_PREFIX + expectedAction)
                    .remove(PREF_SUSPECT_COUNT_PREFIX + expectedAction)
                    .remove(PREF_SUSPECT_FP_PREFIX + expectedAction)
                    .commit();
            return BounceOutcome.GOAL_ACHIEVED;
        }
        if (launchElapsedMs < 0L || resumeElapsedMs < launchElapsedMs) {
            return BounceOutcome.NORMAL_RETURN;
        }
        String fp = currentFingerprint == null ? "" : currentFingerprint;
        long elapsedMs = resumeElapsedMs - launchElapsedMs;
        if (elapsedMs < INSTANT_BOUNCE_MS) {
            markActionBroken(prefs, expectedAction, fp);
            return BounceOutcome.TRIPPED_BROKEN;
        }
        if (elapsedMs < SUSPECT_BOUNCE_MS) {
            String prevFp = prefs.getString(PREF_SUSPECT_FP_PREFIX + expectedAction, "");
            int prevCount = !fp.isEmpty() && fp.equals(prevFp)
                    ? prefs.getInt(PREF_SUSPECT_COUNT_PREFIX + expectedAction, 0) : 0;
            int nextCount = prevCount + 1;
            if (nextCount >= SUSPECT_BOUNCE_LIMIT) {
                markActionBroken(prefs, expectedAction, fp);
                return BounceOutcome.TRIPPED_BROKEN;
            }
            prefs.edit()
                    .putInt(PREF_SUSPECT_COUNT_PREFIX + expectedAction, nextCount)
                    .putString(PREF_SUSPECT_FP_PREFIX + expectedAction, fp)
                    .commit();
            return BounceOutcome.SUSPECT_BOUNCE;
        }
        prefs.edit()
                .remove(PREF_SUSPECT_COUNT_PREFIX + expectedAction)
                .remove(PREF_SUSPECT_FP_PREFIX + expectedAction)
                .commit();
        return BounceOutcome.NORMAL_RETURN;
    }

    static BounceOutcome consumePendingReturn(Context context, String expectedAction, boolean goalAchieved) {
        if (context == null) return BounceOutcome.NONE;
        BounceOutcome outcome = evaluateReturn(
                HomeSetup.prefs(context), expectedAction,
                SystemClock.elapsedRealtime(), goalAchieved, currentFirmwareFingerprint());
        if (outcome == BounceOutcome.TRIPPED_BROKEN) {
            Diagnostics.event("SYSTEM_SETTINGS_BOUNCE_TRIPPED");
        } else if (outcome == BounceOutcome.SUSPECT_BOUNCE) {
            Diagnostics.event("SYSTEM_SETTINGS_BOUNCE_SUSPECT");
        }
        return outcome;
    }

    /**
     * Launches a specific system settings action after verifying reachability and arms async
     * quick-bounce crash tracking. Synchronous launch exceptions trip the circuit breaker at once.
     */
    static boolean openTrackedAction(Activity host, String action) {
        if (host == null || host.isFinishing() || host.isDestroyed() || action == null || action.isEmpty()) {
            return false;
        }
        Intent intent = new Intent(action);
        if (!canResolveReachable(host, intent)) return false;
        SharedPreferences prefs = HomeSetup.prefs(host);
        recordPendingLaunch(prefs, action, SystemClock.elapsedRealtime());
        try {
            host.startActivity(intent);
            return true;
        } catch (RuntimeException ignored) {
            clearPendingLaunch(prefs);
            markActionBroken(prefs, action, currentFirmwareFingerprint());
            Diagnostics.event("SYSTEM_SETTINGS_LAUNCH_FAILED");
            return false;
        }
    }

    /**
     * Pure deterministic check verifying that a resolved Activity is a real, enabled, reachable
     * settings window rather than a disabled component or AOSP stub/FallbackHome shell.
     */
    static boolean isReachableSettingsTarget(String ownPackage, String resolvedPackage,
                                             String resolvedClass, boolean activityEnabled,
                                             boolean appEnabled, boolean exported) {
        if (resolvedPackage == null || resolvedPackage.isEmpty()
                || resolvedClass == null || resolvedClass.isEmpty()) {
            return false;
        }
        if (!activityEnabled || !appEnabled) {
            return false;
        }
        boolean sameApp = ownPackage != null && ownPackage.equals(resolvedPackage);
        if (!sameApp && !exported) {
            return false;
        }
        String lowerClass = resolvedClass.toLowerCase(Locale.ROOT);
        if (lowerClass.endsWith(".fallback")
                || lowerClass.endsWith(".fallbackhome")
                || lowerClass.contains("stubactivity")
                || lowerClass.contains("emptyactivity")
                || lowerClass.contains("dummyactivity")) {
            return false;
        }
        return true;
    }

    static boolean isSystemResolverActivity(String packageName, String className) {
        if (packageName == null || className == null) return false;
        boolean resolverPkg = "android".equals(packageName)
                || packageName.endsWith(".intentresolver");
        return resolverPkg && (className.contains("ResolverActivity")
                || className.contains("ChooserActivity"));
    }

    private static boolean isLaunchPermitted(Context context, ActivityInfo ai) {
        if (ai == null) return false;
        String ownPkg = context.getPackageName();
        boolean appEnabled = ai.applicationInfo == null || ai.applicationInfo.enabled;
        if (!isReachableSettingsTarget(ownPkg, ai.packageName, ai.name,
                ai.enabled, appEnabled, ai.exported)) {
            return false;
        }
        if (ai.permission != null && !ai.permission.isEmpty() && !ai.packageName.equals(ownPkg)) {
            try {
                if (context.checkSelfPermission(ai.permission) != PackageManager.PERMISSION_GRANTED) {
                    return false;
                }
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        return true;
    }

    static boolean canResolveReachable(Context context, Intent intent) {
        if (context == null || intent == null) return false;
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) return false;
            int flags = intent.getComponent() == null ? PackageManager.MATCH_DEFAULT_ONLY : 0;
            ResolveInfo info = pm.resolveActivity(intent, flags);
            if (info == null || info.activityInfo == null) return false;
            ActivityInfo ai = info.activityInfo;
            if (isSystemResolverActivity(ai.packageName, ai.name)) {
                List<ResolveInfo> all = pm.queryIntentActivities(intent, flags);
                if (all == null || all.isEmpty()) return false;
                for (ResolveInfo candidate : all) {
                    if (candidate != null && candidate.activityInfo != null
                            && !isSystemResolverActivity(candidate.activityInfo.packageName, candidate.activityInfo.name)
                            && isLaunchPermitted(context, candidate.activityInfo)) {
                        return true;
                    }
                }
                return false;
            }
            return isLaunchPermitted(context, ai);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Tries the provided candidate Intents in order, appending root {@link Settings#ACTION_SETTINGS}
     * and known OEM TV settings launch intents if {@code allowRootSettingsFallback} is true.
     *
     * @return true if a reachable settings window was successfully launched.
     */
    static boolean openFirstReachable(Activity host, int requestCode,
                                      boolean allowRootSettingsFallback,
                                      Intent... primaryCandidates) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return false;
        List<Intent> queue = new ArrayList<>();
        if (primaryCandidates != null) {
            for (Intent candidate : primaryCandidates) {
                if (candidate != null) queue.add(candidate);
            }
        }
        if (allowRootSettingsFallback) {
            queue.add(new Intent(Settings.ACTION_SETTINGS));
            PackageManager pm = host.getPackageManager();
            if (pm != null) {
                for (String pkg : KNOWN_OEM_TV_SETTINGS_PACKAGES) {
                    try {
                        Intent leanback = pm.getLeanbackLaunchIntentForPackage(pkg);
                        if (leanback != null) queue.add(leanback);
                        Intent normal = pm.getLaunchIntentForPackage(pkg);
                        if (normal != null) queue.add(normal);
                    } catch (RuntimeException ignored) {
                    }
                }
            }
        }
        for (Intent intent : queue) {
            if (!canResolveReachable(host, intent)) continue;
            try {
                Intent launchIntent = new Intent(intent);
                if (requestCode >= 0) {
                    launchIntent.setFlags(launchIntent.getFlags() & ~Intent.FLAG_ACTIVITY_NEW_TASK);
                    host.startActivityForResult(launchIntent, requestCode);
                } else {
                    host.startActivity(launchIntent);
                }
                return true;
            } catch (RuntimeException ignored) {
                Diagnostics.event("OEM_SETTINGS_JUMP_FALLBACK");
            }
        }
        return false;
    }
}
