// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.SoundEffectConstants;
import android.view.View;

/**
 * Optional TV remote key sound policy (default OFF) for F6.
 *
 * <p>Uses standard Android {@link View#playSoundEffect(int)} with {@code NAVIGATION_*} on focus
 * movement and {@code CLICK} on confirm, while respecting both the user toggle and Android's
 * system touch-sound setting ({@link Settings.System#SOUND_EFFECTS_ENABLED}).
 */
final class KeySoundPolicy {
    static final String PREF_KEY = "key_sound_enabled";
    static final boolean DEFAULT_ENABLED = false;

    private KeySoundPolicy() {}

    /** Maps D-pad key codes to SoundEffectConstants.NAVIGATION_* or -1 for non-directional keys. */
    static int navigationSoundForKeyCode(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                return SoundEffectConstants.NAVIGATION_LEFT;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return SoundEffectConstants.NAVIGATION_RIGHT;
            case KeyEvent.KEYCODE_DPAD_UP:
                return SoundEffectConstants.NAVIGATION_UP;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return SoundEffectConstants.NAVIGATION_DOWN;
            default:
                return -1;
        }
    }

    /** Plays only when both Marco TV's opt-in toggle and system touch sounds are enabled. */
    static boolean shouldPlay(boolean userToggleEnabled, boolean systemTouchSoundsEnabled) {
        return userToggleEnabled && systemTouchSoundsEnabled;
    }

    static boolean isSystemTouchSoundEnabled(Context context) {
        if (context == null) return false;
        try {
            return Settings.System.getInt(context.getContentResolver(), Settings.System.SOUND_EFFECTS_ENABLED, 1) != 0;
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    static void playNavigation(View view, boolean userToggleEnabled, int keyCode) {
        if (view == null || !userToggleEnabled) return;
        int effect = navigationSoundForKeyCode(keyCode);
        if (effect < 0) return;
        if (!shouldPlay(true, isSystemTouchSoundEnabled(view.getContext()))) return;
        view.playSoundEffect(effect);
    }

    static void playClick(View view, boolean userToggleEnabled) {
        if (view == null || !userToggleEnabled) return;
        if (!shouldPlay(true, isSystemTouchSoundEnabled(view.getContext()))) return;
        view.playSoundEffect(SoundEffectConstants.CLICK);
    }
}
