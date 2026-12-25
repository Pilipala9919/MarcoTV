// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * Pure platform-free seasonal schedule, settings modes, and focus-wiggle kinematics for MarcoTV's
 * 2026 Christmas desktop dress-up (3D plush Santa hats on cards + festive top-right clock accents).
 *
 * <p>Zero Android framework dependencies so every date boundary, mode toggle, and spring-driven
 * inertial wiggle curve can be verified directly in offline JVM unit suites.
 */
final class FestiveDressPolicy {
    static final String PREF_KEY = "festive_dress_mode";

    /** Active automatically from Dec 24 00:00 through Dec 27 23:59:59 in local device time. */
    static final int MODE_AUTO_CHRISTMAS = 0;
    /** Always show festive Santa hats and clock accents regardless of date. */
    static final int MODE_ALWAYS_ON = 1;
    /** Never show festive desktop dress-up. */
    static final int MODE_OFF = 2;

    static final String[] LABELS = {
            "节日期间自动（12.24–12.27）",
            "始终开启",
            "关闭"
    };

    static final String[] SHORT_LABELS = {
            "节日自动（12.24–12.27）",
            "始终开启",
            "已关闭"
    };

    private FestiveDressPolicy() {}

    static int clampMode(int mode) {
        return Math.max(MODE_AUTO_CHRISTMAS, Math.min(MODE_OFF, mode));
    }

    static int cycleMode(int currentMode) {
        return (clampMode(currentMode) + 1) % LABELS.length;
    }

    static String label(int mode) {
        return LABELS[clampMode(mode)];
    }

    static String shortLabel(int mode) {
        return SHORT_LABELS[clampMode(mode)];
    }

    static boolean isChristmasWindow(int month1Based, int dayOfMonth) {
        return month1Based == 12 && dayOfMonth >= 24 && dayOfMonth <= 27;
    }

    static boolean isActive(int mode, int month1Based, int dayOfMonth) {
        int clamped = clampMode(mode);
        if (clamped == MODE_OFF) return false;
        if (clamped == MODE_ALWAYS_ON) return true;
        return isChristmasWindow(month1Based, dayOfMonth);
    }

    static boolean isActiveAtMillis(int mode, long epochMillis, TimeZone zone) {
        int clamped = clampMode(mode);
        if (clamped == MODE_OFF) return false;
        if (clamped == MODE_ALWAYS_ON) return true;
        Calendar cal = Calendar.getInstance(zone != null ? zone : TimeZone.getDefault());
        cal.setTimeInMillis(epochMillis);
        int month1Based = cal.get(Calendar.MONTH) + 1;
        int day = cal.get(Calendar.DAY_OF_MONTH);
        return isChristmasWindow(month1Based, day);
    }

    /**
     * Holiday greeting suffix appended beside the top-right date line when festive dress is active.
     */
    static String festiveDateSuffix(int mode, int month1Based, int dayOfMonth) {
        if (!isActive(mode, month1Based, dayOfMonth)) {
            return "";
        }
        if (month1Based == 12 && dayOfMonth == 24) {
            return " · 平安夜";
        }
        if (month1Based == 12 && dayOfMonth == 25) {
            return " · 圣诞快乐";
        }
        if (isChristmasWindow(month1Based, dayOfMonth)) {
            return " · 圣诞季";
        }
        return " · 圣诞快乐";
    }

    static String festiveDateSuffixAtMillis(int mode, long epochMillis, TimeZone zone) {
        Calendar cal = Calendar.getInstance(zone != null ? zone : TimeZone.getDefault());
        cal.setTimeInMillis(epochMillis);
        return festiveDateSuffix(mode, cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
    }

    /**
     * Returns the opacity ({@code 0..1}) of the focus-following card Santa hat.
     *
     * <p>Unfocused cards ({@code clampedEmphasis <= 0.38f}) return strictly {@code 0f} so the
     * desktop keeps its clean minimalist grid without repetitive cloned hats; only the currently
     * focused card smoothly reveals its 3D plush Santa hat as focus arrives.
     */
    static float focusHatOpacity(float clampedEmphasis) {
        if (!Float.isFinite(clampedEmphasis)) {
            return 0f;
        }
        float e = Math.max(0f, Math.min(1f, clampedEmphasis));
        if (e <= 0.38f) {
            return 0f;
        }
        if (e >= 0.92f) {
            return 1f;
        }
        float t = (e - 0.38f) / (0.92f - 0.38f);
        return t * t * (3f - 2f * t);
    }

    /**
     * Vertical landing offset (in pixels, {@code <= 0} while descending, subtle {@code > 0}
     * plush cushion on spring overshoot, {@code 0f} when settled) as the Santa hat lands onto
     * the newly focused card's top-right corner.
     */
    static float focusHatDropOffsetPx(float clampedEmphasis, float rawEmphasis, float hatHeight) {
        if (!Float.isFinite(clampedEmphasis) || !Float.isFinite(rawEmphasis)
                || !Float.isFinite(hatHeight) || hatHeight <= 0f) {
            return 0f;
        }
        float e = Math.max(0f, Math.min(1f, clampedEmphasis));
        float overshoot = Math.max(-0.15f, Math.min(0.15f, rawEmphasis - e));
        if (e >= 0.998f && Math.abs(overshoot) <= 0.001f) {
            return 0f;
        }
        float vis = focusHatOpacity(e);
        float airborneLift = -(1f - vis) * hatHeight * 0.22f;
        float cushionDip = overshoot * hatHeight * 0.14f;
        return airborneLift + cushionDip;
    }

    /**
     * Computes a damped inertial hat-tip wiggle in degrees ({@code ~ -5.0° -> +3.4° -> 0°}) driven
     * purely by the card's focus emphasis progress and spring overshoot—zero extra timers, zero
     * background redraws when settled at {@code emphasis == 0} or {@code emphasis == 1}.
     */
    static float hatWiggleDegrees(float clampedEmphasis, float rawEmphasis) {
        if (!Float.isFinite(clampedEmphasis) || !Float.isFinite(rawEmphasis)) {
            return 0f;
        }
        float e = Math.max(0f, Math.min(1f, clampedEmphasis));
        float overshoot = Math.max(-0.15f, Math.min(0.15f, rawEmphasis - e));
        if ((e <= 0.002f || e >= 0.998f) && Math.abs(overshoot) <= 0.001f) {
            return 0f;
        }
        float wave = (float) Math.sin(e * Math.PI * 2.0) * (1f - 0.55f * e) * (-5.8f);
        float total = wave + overshoot * 24f;
        return Math.max(-8.5f, Math.min(8.5f, total));
    }

    /**
     * Computes the display width (in pixels) for a card's corner Santa hat so wide 16:9 banners,
     * custom-proportioned cards, and compact drawer cards all keep balanced proportions.
     */
    static float cardHatWidth(float cardWidth, float cardHeight) {
        if (!Float.isFinite(cardWidth) || !Float.isFinite(cardHeight) || cardWidth <= 0f || cardHeight <= 0f) {
            return 0f;
        }
        return Math.max(28f, Math.min(cardWidth * 0.335f, cardHeight * 0.585f));
    }
}
