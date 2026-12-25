// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.view.WindowManager;

/** Starts the idle clock after inactivity and hands sleep back to the TV after a while on it. */
final class IdleController {
    static final int DEFAULT_SLEEP_MINUTES = 30;
    private final MainActivity host;
    private final Runnable idle;
    /** After this long on the idle clock, let the TV follow its own sleep timer again. */
    private final Runnable releaseScreen;
    boolean sleepReleased;

    IdleController(MainActivity host) {
        this.host = host;
        idle = new Runnable() {
            @Override public void run() {
                if (!host.foreground || host.dialogs.open() || (host.cast != null && host.cast.isPlaying())) {
                    return;
                }
                if (host.home.isMoving() || host.recents.visible
                        || (host.phone != null && host.phone.busyForIdle())) {
                    if (idleClockEnabled()) {
                        int retrySec = Math.max(5, host.preferences.getInt("idle_seconds", 30));
                        host.handler.postDelayed(this, retrySec * 1000L);
                    }
                    return;
                }
                host.home.setIdle(true);
            }
        };
        releaseScreen = () -> {
            if (!host.foreground) return;
            sleepReleased = true;
            host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            host.syncLiveWallpaper();
            Diagnostics.event("IDLE_SCREEN_RELEASED");
        };
    }

    private boolean idleClockEnabled() {
        return host.preferences.getInt("idle_seconds", 30) > 0 && AmbientIntegration.enabled(host);
    }

    /** Restarts the inactivity countdown when the desktop is the only thing on screen. */
    void arm() {
        host.handler.removeCallbacks(idle);
        int seconds = host.preferences.getInt("idle_seconds", 30);
        if (!idleClockEnabled()) {
            host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            return;
        }
        if (host.foreground && !host.dialogs.open()
                && (host.cast == null || !host.cast.isPlaying())) {
            host.handler.postDelayed(idle, seconds * 1000L);
        }
    }

    void cancel() {
        host.handler.removeCallbacks(idle);
    }

    /** Called by HomeView whenever the idle clock starts or stops. */
    void changed(boolean idle) {
        host.handler.removeCallbacks(releaseScreen);
        if (!idle && sleepReleased) {
            sleepReleased = false;
            host.syncLiveWallpaper();
        }
        if (!host.foreground || !idleClockEnabled()) {
            host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            return;
        }
        host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int minutes = host.preferences.getInt("ambient_sleep_minutes", DEFAULT_SLEEP_MINUTES);
        if (idle && minutes > 0) host.handler.postDelayed(releaseScreen, minutes * 60000L);
    }

    void resume() {
        sleepReleased = false;
        if (idleClockEnabled()) host.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void pause() {
        host.handler.removeCallbacks(idle);
        host.handler.removeCallbacks(releaseScreen);
        host.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
