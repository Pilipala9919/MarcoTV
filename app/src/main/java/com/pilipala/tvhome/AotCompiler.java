// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One-shot per-versionCode background ART speed-profile AOT compiler over local ADB shell.
 *
 * <p>Failures stay silent to UI (recorded only in Diagnostics) and never trigger retry storms
 * within the same versionCode.
 */
final class AotCompiler {
    static final String PREFS_NAME = "aot_compile";
    static final String KEY_ATTEMPTED_CODE = "aot_attempted_code";
    static final String KEY_STATUS_CODE = "aot_status_code";
    static final String KEY_STATUS = "aot_status";

    static final String STATUS_COMPLETED = "completed";
    static final String STATUS_UNSUPPORTED = "unsupported";
    static final String STATUS_FAILED = "failed";

    static final String LABEL_COMPLETED = "已完成";
    static final String LABEL_NOT_RUN = "未执行";
    static final String LABEL_UNSUPPORTED = "不支持";

    interface Store {
        int attemptedCode();
        void markAttempted(int versionCode);
        int statusCode();
        String status();
        void saveOutcome(int versionCode, String status);
    }

    interface Runner {
        HomeShellSetup.CompileOutcome execute() throws Exception;
    }

    interface EventSink {
        void record(String event);
    }

    private static final Object LOCK = new Object();
    private static int inFlightVersionCode = -1;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Marco-aot-compile");
        t.setDaemon(true);
        return t;
    });

    private AotCompiler() {}

    static final class PrefsStore implements Store {
        private final SharedPreferences prefs;

        PrefsStore(SharedPreferences prefs) {
            this.prefs = prefs;
        }

        @Override public int attemptedCode() {
            return prefs.getInt(KEY_ATTEMPTED_CODE, -1);
        }

        @Override public void markAttempted(int versionCode) {
            prefs.edit().putInt(KEY_ATTEMPTED_CODE, versionCode).commit();
        }

        @Override public int statusCode() {
            return prefs.getInt(KEY_STATUS_CODE, -1);
        }

        @Override public String status() {
            String value = prefs.getString(KEY_STATUS, "");
            return value == null ? "" : value;
        }

        @Override public void saveOutcome(int versionCode, String status) {
            prefs.edit()
                    .putInt(KEY_STATUS_CODE, versionCode)
                    .putString(KEY_STATUS, status == null ? "" : status)
                    .commit();
        }
    }

    static boolean shouldRun(Store store, int versionCode, int sdkInt) {
        if (store == null || versionCode <= 0) return false;
        synchronized (LOCK) {
            if (inFlightVersionCode == versionCode) return false;
            return store.attemptedCode() != versionCode;
        }
    }

    /**
     * Runs AOT compilation at most once per versionCode.
     * Returns true only when the runner was actually invoked for this versionCode.
     */
    static boolean runOnce(Store store, int versionCode, int sdkInt, Runner runner, EventSink events) {
        if (store == null || versionCode <= 0) return false;
        synchronized (LOCK) {
            if (inFlightVersionCode == versionCode || store.attemptedCode() == versionCode) {
                return false;
            }
            // Persist attempted marker before running so failures or interruptions never retry-storm.
            store.markAttempted(versionCode);
            if (sdkInt > 0 && sdkInt < 24) {
                store.saveOutcome(versionCode, STATUS_UNSUPPORTED);
                if (events != null) events.record("AOT_COMPILE_UNSUPPORTED");
                return false;
            }
            inFlightVersionCode = versionCode;
        }
        HomeShellSetup.CompileOutcome outcome = HomeShellSetup.CompileOutcome.FAILED;
        try {
            if (runner != null) {
                HomeShellSetup.CompileOutcome result = runner.execute();
                if (result != null) outcome = result;
            }
        } catch (Throwable ignored) {
            outcome = HomeShellSetup.CompileOutcome.FAILED;
        } finally {
            String statusValue;
            String eventName;
            if (outcome == HomeShellSetup.CompileOutcome.COMPLETED) {
                statusValue = STATUS_COMPLETED;
                eventName = "AOT_COMPILE_COMPLETED";
            } else if (outcome == HomeShellSetup.CompileOutcome.UNSUPPORTED) {
                statusValue = STATUS_UNSUPPORTED;
                eventName = "AOT_COMPILE_UNSUPPORTED";
            } else {
                statusValue = STATUS_FAILED;
                eventName = "AOT_COMPILE_FAILED";
            }
            synchronized (LOCK) {
                store.saveOutcome(versionCode, statusValue);
                if (inFlightVersionCode == versionCode) inFlightVersionCode = -1;
            }
            if (events != null) events.record(eventName);
        }
        return true;
    }

    static String statusLabel(Store store, int versionCode, int sdkInt) {
        if (sdkInt > 0 && sdkInt < 24) return LABEL_UNSUPPORTED;
        if (store != null && versionCode > 0 && store.statusCode() == versionCode) {
            String st = store.status();
            if (STATUS_COMPLETED.equals(st)) return LABEL_COMPLETED;
            if (STATUS_UNSUPPORTED.equals(st)) return LABEL_UNSUPPORTED;
        }
        return LABEL_NOT_RUN;
    }

    static String statusLabel(Context context) {
        if (context == null) return LABEL_NOT_RUN;
        Context app = context.getApplicationContext();
        int sdk = Build.VERSION.SDK_INT;
        if (sdk > 0 && sdk < 24) return LABEL_UNSUPPORTED;
        int code = installedVersionCode(app);
        SharedPreferences prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return statusLabel(new PrefsStore(prefs), code, sdk);
    }

    /** Schedules a non-blocking, silent background AOT compilation if not yet attempted for this versionCode. */
    static void triggerAsync(Context context) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        final int versionCode = installedVersionCode(app);
        final int sdkInt = Build.VERSION.SDK_INT;
        if (versionCode <= 0) return;
        final Store store = new PrefsStore(app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE));
        if (!shouldRun(store, versionCode, sdkInt)) return;
        WORKER.execute(() -> runOnce(store, versionCode, sdkInt, () -> {
            File folder = new File(app.getNoBackupFilesDir(), "home-setup");
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("No ADB key directory");
            java.security.KeyPair key = LocalAdbWire.key(folder);
            LocalAdbWire wire = new LocalAdbWire();
            try {
                wire.connect("127.0.0.1", 5555, key, status -> { });
                HomeShellSetup shell = new HomeShellSetup(wire::shell, android.os.Process.myUid() / 100000);
                shell.authenticate();
                return shell.compileSpeed(sdkInt);
            } finally {
                wire.close();
            }
        }, Diagnostics::event));
    }

    static int installedVersionCode(Context context) {
        if (context == null) return -1;
        try {
            Object pm = context.getPackageManager();
            if (pm == null) return -1;
            Method getInfo = pm.getClass().getMethod("getPackageInfo", String.class, int.class);
            Object info = getInfo.invoke(pm, context.getPackageName(), 0);
            if (info == null) return -1;
            Field f = info.getClass().getField("versionCode");
            return f.getInt(info);
        } catch (Throwable ignored) {
            return -1;
        }
    }
}
