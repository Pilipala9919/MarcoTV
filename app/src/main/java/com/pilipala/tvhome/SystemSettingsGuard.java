// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Guards jumps into OEM Android TV system settings against empty/unexported/disabled stub shells
 * (e.g. Android 14 TV firmwares that ship stripped AOSP SubSettings or FallbackHome placeholders
 * causing black-screen hangs or SecurityExceptions).
 */
final class SystemSettingsGuard {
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
