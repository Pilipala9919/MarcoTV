// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.util.DisplayMetrics;
import java.util.Locale;

/**
 * Automatic and user-overridable performance tiers for low-spec to high-spec Android TV devices.
 *
 * <p>First-launch auto-detection uses {@link ActivityManager#isLowRamDevice()}, {@code memoryClass},
 * screen resolution, and the GLES renderer string (Mali-4xx / Mali-T7xx are classified as smooth-first)
 * and stores its result in device-local {@link #AUTO_PREFS_NAME} (never backed up). Only an explicit
 * user manual override ({@link #PREF_OVERRIDE} in {@code "home"}) is included in {@link BackupStore}.
 */
final class PerformanceTier {
    static final int TIER_QUALITY = 0;
    static final int TIER_BALANCED = 1;
    static final int TIER_SMOOTH = 2;

    static final int OVERRIDE_AUTO = 0;
    static final int OVERRIDE_QUALITY = 1;
    static final int OVERRIDE_BALANCED = 2;
    static final int OVERRIDE_SMOOTH = 3;

    /** Stored in "home" preferences and allowlisted in BackupStore (manual override only). */
    static final String PREF_OVERRIDE = "performance_tier_override";

    /** Device-local preferences for first-launch auto-detection (excluded from BackupStore). */
    static final String AUTO_PREFS_NAME = "performance_tier_auto";
    static final String KEY_AUTO_DETECTED = "detected";
    static final String KEY_INSTALL_FRESH = "install_fresh";
    static final String KEY_AUTO_TIER = "auto_tier";
    static final String KEY_AUTO_REASON = "auto_reason";
    static final String KEY_AUTO_RENDERER = "gles_renderer";
    static final String REASON_UPGRADE_DEFAULT = "upgrade_default";

    static final String[] TIER_LABELS = {"效果优先", "均衡", "流畅优先"};
    static final String[] OVERRIDE_LABELS = {"自动（按设备推荐）", "效果优先", "均衡", "流畅优先"};

    private static final long PIXELS_1080P = 1920L * 1080L;

    static final class Features {
        final int tier;
        final int shadowLayers;
        final boolean sheenEnabled;
        final boolean depthLayerEnabled;
        final boolean parallaxEnabled;
        final boolean launchTransitionAllowed;
        final boolean snapFocusScale;

        private Features(int tier, int shadowLayers, boolean sheenEnabled,
                         boolean depthLayerEnabled, boolean parallaxEnabled,
                         boolean launchTransitionAllowed, boolean snapFocusScale) {
            this.tier = tier;
            this.shadowLayers = shadowLayers;
            this.sheenEnabled = sheenEnabled;
            this.depthLayerEnabled = depthLayerEnabled;
            this.parallaxEnabled = parallaxEnabled;
            this.launchTransitionAllowed = launchTransitionAllowed;
            this.snapFocusScale = snapFocusScale;
        }

        boolean shadowBitmapsEnabled() {
            return shadowLayers > 0;
        }
    }

    private static final Features QUALITY_FEATURES = new Features(
            TIER_QUALITY, 2, true, true, true, true, false);
    private static final Features BALANCED_FEATURES = new Features(
            TIER_BALANCED, 1, false, true, true, true, false);
    private static final Features SMOOTH_FEATURES = new Features(
            TIER_SMOOTH, 0, false, false, false, false, true);

    private PerformanceTier() {}

    static int clampTier(int tier) {
        return Math.max(TIER_QUALITY, Math.min(TIER_SMOOTH, tier));
    }

    static int clampOverride(int override) {
        return Math.max(OVERRIDE_AUTO, Math.min(OVERRIDE_SMOOTH, override));
    }

    static Features featuresFor(int tier) {
        int clamped = clampTier(tier);
        if (clamped == TIER_SMOOTH) return SMOOTH_FEATURES;
        if (clamped == TIER_BALANCED) return BALANCED_FEATURES;
        return QUALITY_FEATURES;
    }

    static String tierLabel(int tier) {
        return TIER_LABELS[clampTier(tier)];
    }

    static String overrideLabel(int override) {
        return OVERRIDE_LABELS[clampOverride(override)];
    }

    /** Returns true for legacy Mali-4xx / Mali-T7xx GPUs that must default to Smooth-first. */
    static boolean isLowEndRenderer(String glesRenderer) {
        if (glesRenderer == null || glesRenderer.isEmpty()) return false;
        String s = glesRenderer.toLowerCase(Locale.ROOT);
        return containsMaliSeries(s, false, '4') || containsMaliSeries(s, true, '7');
    }

    /** Returns true for mid-tier legacy TV GPUs that benefit from Balanced defaults. */
    static boolean isMidTierRenderer(String glesRenderer) {
        if (glesRenderer == null || glesRenderer.isEmpty()) return false;
        String s = glesRenderer.toLowerCase(Locale.ROOT);
        if (containsMaliSeries(s, true, '8')) return true;
        if (containsToken(s, "mali-g31") || containsToken(s, "mali g31")) return true;
        if (s.contains("powervr") && (s.contains("ge8100") || s.contains("ge8300") || s.contains("ge8320"))) {
            return true;
        }
        return false;
    }

    private static boolean containsMaliSeries(String lower, boolean withT, char firstDigit) {
        int pos = 0;
        while ((pos = lower.indexOf("mali", pos)) >= 0) {
            int i = pos + 4;
            while (i < lower.length() && (lower.charAt(i) == '-' || lower.charAt(i) == ' ' || lower.charAt(i) == '_')) {
                i++;
            }
            if (withT) {
                if (i >= lower.length() || lower.charAt(i) != 't') {
                    pos += 4;
                    continue;
                }
                i++;
            }
            if (i + 2 < lower.length()
                    && lower.charAt(i) == firstDigit
                    && isDigit(lower.charAt(i + 1))
                    && isDigit(lower.charAt(i + 2))
                    && (i + 3 >= lower.length() || !isDigit(lower.charAt(i + 3)))) {
                return true;
            }
            pos += 4;
        }
        return false;
    }

    private static boolean containsToken(String lower, String token) {
        int idx = lower.indexOf(token);
        if (idx < 0) return false;
        int end = idx + token.length();
        return end >= lower.length() || !isDigit(lower.charAt(end));
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    /** Pure deterministic auto-detection table across RAM, memoryClass, resolution, and GPU. */
    static int detectTier(boolean lowRamDevice, int memoryClassMb,
                          int screenWidthPx, int screenHeightPx, String glesRenderer) {
        if (lowRamDevice) return TIER_SMOOTH;
        if (isLowEndRenderer(glesRenderer)) return TIER_SMOOTH;
        if (memoryClassMb > 0 && memoryClassMb <= 128) return TIER_SMOOTH;
        long pixels = (long) Math.max(0, screenWidthPx) * (long) Math.max(0, screenHeightPx);
        boolean highRes = pixels > PIXELS_1080P;
        if (highRes && memoryClassMb > 0 && memoryClassMb <= 192) return TIER_SMOOTH;
        if (memoryClassMb > 0 && memoryClassMb < 256) return TIER_BALANCED;
        if (isMidTierRenderer(glesRenderer)) return TIER_BALANCED;
        if (highRes && memoryClassMb > 0 && memoryClassMb < 384) return TIER_BALANCED;
        if (memoryClassMb <= 0) return TIER_BALANCED;
        return TIER_QUALITY;
    }

    static String detectReason(boolean lowRamDevice, int memoryClassMb,
                               int screenWidthPx, int screenHeightPx, String glesRenderer) {
        if (lowRamDevice) return "low_ram";
        if (isLowEndRenderer(glesRenderer)) return "legacy_gpu";
        if (memoryClassMb > 0 && memoryClassMb <= 128) return "low_memory_class";
        long pixels = (long) Math.max(0, screenWidthPx) * (long) Math.max(0, screenHeightPx);
        boolean highRes = pixels > PIXELS_1080P;
        if (highRes && memoryClassMb > 0 && memoryClassMb <= 192) return "high_res_low_memory";
        if (memoryClassMb > 0 && memoryClassMb < 256) return "mid_memory_class";
        if (isMidTierRenderer(glesRenderer)) return "mid_gpu";
        if (highRes && memoryClassMb > 0 && memoryClassMb < 384) return "high_res_mid_memory";
        if (memoryClassMb <= 0) return "unknown_memory_class";
        return "capable";
    }

    /** User manual override strictly takes precedence over auto-detection. */
    static int resolveTier(int autoTier, int manualOverride) {
        int clampedOverride = clampOverride(manualOverride);
        if (clampedOverride != OVERRIDE_AUTO) {
            return clampedOverride - 1;
        }
        return clampTier(autoTier);
    }

    static int readManualOverride(SharedPreferences homePrefs) {
        if (homePrefs == null) return OVERRIDE_AUTO;
        return clampOverride(homePrefs.getInt(PREF_OVERRIDE, OVERRIDE_AUTO));
    }

    static boolean hasManualOverride(SharedPreferences homePrefs) {
        return readManualOverride(homePrefs) != OVERRIDE_AUTO;
    }

    static void setManualOverride(SharedPreferences homePrefs, int override) {
        if (homePrefs == null) return;
        int clamped = clampOverride(override);
        if (clamped == OVERRIDE_AUTO) {
            homePrefs.edit().remove(PREF_OVERRIDE).apply();
        } else {
            homePrefs.edit().putInt(PREF_OVERRIDE, clamped).apply();
        }
    }

    static int readAutoTier(SharedPreferences autoPrefs) {
        if (autoPrefs == null) return TIER_QUALITY;
        return clampTier(autoPrefs.getInt(KEY_AUTO_TIER, TIER_QUALITY));
    }

    static boolean isFreshInstall(SharedPreferences homePrefs) {
        return homePrefs == null || homePrefs.getAll().isEmpty();
    }

    /**
     * Evaluates and persists whether this installation started as a fresh install at the beginning
     * of the very first onCreate (before any migration writes to "home"). Subsequent onCreate calls
     * — including a cold-start watchdog recreate() before the first frame draws — reuse the
     * persisted flag so fresh installs are never misclassified as upgrade installs.
     */
    static boolean resolveAndPersistFreshInstall(SharedPreferences autoPrefs, SharedPreferences homePrefs) {
        if (autoPrefs != null && autoPrefs.contains(KEY_INSTALL_FRESH)) {
            return autoPrefs.getBoolean(KEY_INSTALL_FRESH, false);
        }
        boolean fresh = isFreshInstall(homePrefs);
        if (autoPrefs != null) {
            autoPrefs.edit().putBoolean(KEY_INSTALL_FRESH, fresh).apply();
        }
        return fresh;
    }

    static boolean shouldRunFirstLaunchDetection(SharedPreferences autoPrefs) {
        return autoPrefs == null || !autoPrefs.getBoolean(KEY_AUTO_DETECTED, false);
    }

    /** Hardware auto-downgrade + GLES probe run strictly on fresh installs, never upgrade installs. */
    static boolean shouldProbeHardwareAutoTier(SharedPreferences autoPrefs, boolean freshInstall) {
        return freshInstall && shouldRunFirstLaunchDetection(autoPrefs);
    }

    /**
     * Upgrade installs (existing "home" preferences) default their automatic tier to Quality-first
     * so existing users are never silently downgraded upon upgrading.
     */
    static int saveUpgradeInstallDefault(SharedPreferences autoPrefs) {
        if (autoPrefs == null) return TIER_QUALITY;
        if (autoPrefs.getBoolean(KEY_AUTO_DETECTED, false)) {
            return readAutoTier(autoPrefs);
        }
        autoPrefs.edit()
                .putBoolean(KEY_AUTO_DETECTED, true)
                .putInt(KEY_AUTO_TIER, TIER_QUALITY)
                .putString(KEY_AUTO_REASON, REASON_UPGRADE_DEFAULT)
                .putString(KEY_AUTO_RENDERER, "")
                .apply();
        return TIER_QUALITY;
    }

    /** Runs once on first launch; subsequent calls preserve the recorded auto tier. */
    static int saveFirstLaunchDetection(SharedPreferences autoPrefs, boolean lowRamDevice,
                                        int memoryClassMb, int screenWidthPx, int screenHeightPx,
                                        String glesRenderer) {
        if (autoPrefs == null) {
            return detectTier(lowRamDevice, memoryClassMb, screenWidthPx, screenHeightPx, glesRenderer);
        }
        if (autoPrefs.getBoolean(KEY_AUTO_DETECTED, false)) {
            return readAutoTier(autoPrefs);
        }
        int tier = detectTier(lowRamDevice, memoryClassMb, screenWidthPx, screenHeightPx, glesRenderer);
        String reason = detectReason(lowRamDevice, memoryClassMb, screenWidthPx, screenHeightPx, glesRenderer);
        String cleanRenderer = sanitizeRenderer(glesRenderer);
        autoPrefs.edit()
                .putBoolean(KEY_AUTO_DETECTED, true)
                .putInt(KEY_AUTO_TIER, tier)
                .putString(KEY_AUTO_REASON, reason)
                .putString(KEY_AUTO_RENDERER, cleanRenderer)
                .apply();
        return tier;
    }

    static int resolveFromPreferences(SharedPreferences homePrefs, SharedPreferences autoPrefs) {
        return resolveTier(readAutoTier(autoPrefs), readManualOverride(homePrefs));
    }

    static String settingsSummary(SharedPreferences homePrefs, SharedPreferences autoPrefs) {
        int override = readManualOverride(homePrefs);
        if (override != OVERRIDE_AUTO) {
            return "手动 · " + tierLabel(override - 1);
        }
        return "自动 · " + tierLabel(readAutoTier(autoPrefs));
    }

    static String sanitizeRenderer(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replace('\n', ' ').replace('\r', ' ').trim();
        return cleaned.length() > 96 ? cleaned.substring(0, 96) : cleaned;
    }

    static SharedPreferences autoPrefs(Context context) {
        return context.getSharedPreferences(AUTO_PREFS_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Returns saved auto tier, persists Quality-first default for upgrade installs, or returns a
     * fast non-GL hardware fallback for fresh installs before the post-first-frame GLES probe runs.
     */
    static int readCachedOrInitialFallback(Context context, boolean freshInstall) {
        SharedPreferences auto = autoPrefs(context);
        if (auto.getBoolean(KEY_AUTO_DETECTED, false)) {
            return readAutoTier(auto);
        }
        if (!freshInstall) {
            return saveUpgradeInstallDefault(auto);
        }
        DeviceHardware hw = readDeviceHardware(context);
        return detectTier(hw.lowRam, hw.memoryClassMb, hw.widthPx, hw.heightPx, "");
    }

    /** Returns saved first-launch auto tier, or a fast non-GL fallback before background probe finishes. */
    static int readCachedOrImmediateFallback(Context context) {
        return readCachedOrInitialFallback(context, true);
    }

    /** Persists first-launch auto-detection using hardware metrics and GLES renderer string. */
    static int detectAndPersistFirstLaunch(Context context, String glesRenderer) {
        SharedPreferences auto = autoPrefs(context);
        if (auto.getBoolean(KEY_AUTO_DETECTED, false)) {
            return readAutoTier(auto);
        }
        DeviceHardware hw = readDeviceHardware(context);
        return saveFirstLaunchDetection(auto, hw.lowRam, hw.memoryClassMb, hw.widthPx, hw.heightPx, glesRenderer);
    }

    private static final class DeviceHardware {
        final boolean lowRam;
        final int memoryClassMb;
        final int widthPx;
        final int heightPx;

        DeviceHardware(boolean lowRam, int memoryClassMb, int widthPx, int heightPx) {
            this.lowRam = lowRam;
            this.memoryClassMb = memoryClassMb;
            this.widthPx = widthPx;
            this.heightPx = heightPx;
        }
    }

    private static DeviceHardware readDeviceHardware(Context context) {
        boolean lowRam = false;
        int memClass = 256;
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                lowRam = am.isLowRamDevice();
                memClass = am.getMemoryClass();
            }
        } catch (RuntimeException ignored) {}
        int width = 1920;
        int height = 1080;
        try {
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            if (dm != null && dm.widthPixels > 0 && dm.heightPixels > 0) {
                width = dm.widthPixels;
                height = dm.heightPixels;
            }
        } catch (RuntimeException ignored) {}
        return new DeviceHardware(lowRam, memClass, width, height);
    }

    /**
     * Queries GLES20.GL_RENDERER safely via a temporary 1x1 EGL14 pbuffer context on a worker thread.
     * Returns empty string on headless or driver-restricted environments without throwing.
     */
    static String probeGlesRenderer() {
        EGLDisplay display = EGL14.EGL_NO_DISPLAY;
        EGLContext context = EGL14.EGL_NO_CONTEXT;
        EGLSurface surface = EGL14.EGL_NO_SURFACE;
        EGLDisplay prevDisplay = EGL14.EGL_NO_DISPLAY;
        EGLContext prevContext = EGL14.EGL_NO_CONTEXT;
        EGLSurface prevDraw = EGL14.EGL_NO_SURFACE;
        EGLSurface prevRead = EGL14.EGL_NO_SURFACE;
        try {
            prevDisplay = EGL14.eglGetCurrentDisplay();
            prevContext = EGL14.eglGetCurrentContext();
            prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW);
            prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ);

            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (display == EGL14.EGL_NO_DISPLAY) return "";
            int[] version = new int[2];
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return "";

            int[] configAttribs = {
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RED_SIZE, 8,
                    EGL14.EGL_GREEN_SIZE, 8,
                    EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE
            };
            EGLConfig[] configs = new EGLConfig[1];
            int[] numConfigs = new int[1];
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)
                    || numConfigs[0] <= 0 || configs[0] == null) {
                return "";
            }
            int[] ctxAttribs = {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE};
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0);
            if (context == EGL14.EGL_NO_CONTEXT) return "";

            int[] surfAttribs = {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE};
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0);
            if (surface == EGL14.EGL_NO_SURFACE) return "";

            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return "";
            return sanitizeRenderer(GLES20.glGetString(GLES20.GL_RENDERER));
        } catch (Throwable ignored) {
            return "";
        } finally {
            try {
                if (display != EGL14.EGL_NO_DISPLAY) {
                    if (prevDisplay != EGL14.EGL_NO_DISPLAY && prevContext != EGL14.EGL_NO_CONTEXT) {
                        EGL14.eglMakeCurrent(prevDisplay, prevDraw, prevRead, prevContext);
                    } else {
                        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    }
                    if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
                    if (prevDisplay == EGL14.EGL_NO_DISPLAY) EGL14.eglTerminate(display);
                }
            } catch (Throwable ignored) {}
        }
    }
}
