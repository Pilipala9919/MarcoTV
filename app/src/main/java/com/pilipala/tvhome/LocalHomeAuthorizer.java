// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.*;

/** Explicit local-only setup. No arbitrary commands, boot ADB reconnect or OEM guesses. */
final class LocalHomeAuthorizer {
    interface Result { void complete(String text); }
    interface ProgressListener { void onProgress(int step, int total, String message); }
    interface Sleeper { void sleep(long millis) throws InterruptedException; }
    static volatile Sleeper testSleeper;
    private static final java.util.concurrent.atomic.AtomicBoolean silentReviveInFlight = new java.util.concurrent.atomic.AtomicBoolean(false);
    private static volatile long lastSilentReviveAttemptMs = -60000L;
    private static final ExecutorService silentReviveWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Marco-bridge-revive");
        t.setDaemon(true);
        return t;
    });

    /**
     * Silently starts or upgrades the local Shell TaskBridge after a cold reboot or app update
     * ONLY when an already-trusted local ADB key exists and local ADB was previously authorized
     * by the user. Never generates keys or triggers a system authorization dialog.
     */
    static void ensureBridgeSilentAsync(Context context) {
        ensureBridgeSilentAsync(context, false);
    }

    static void ensureBridgeSilentAsync(Context context, final boolean fromBoot) {
        if (context == null) return;
        final Context app = context.getApplicationContext();
        if (SystemIntegration.bridgeHomeGuardActive() || HomeSetup.paused(app) || SystemIntegration.homeIsOurs(app)) return;
        if (!HomeSetup.prefs(app).getBoolean("home_compat", false)
                || HomeSetup.prefs(app).getBoolean("setup_accessibility_pending", false)) return;
        if (SystemIntegration.guardMode(app) == HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY) return;
        if (HomeKeyService.connected) return;
        final File folder = new File(app.getNoBackupFilesDir(), "home-setup");
        if (!LocalAdbWire.hasKey(folder) || !AotCompiler.isLocalAdbAuthorized(app)) return;
        final String apkPath = SystemIntegration.apkPath(app);
        if (!HomeShellSetup.validApkPath(apkPath)) return;
        long now = SystemClock.elapsedRealtime();
        if (!fromBoot && now - lastSilentReviveAttemptMs < 30000L) return;
        if (!silentReviveInFlight.compareAndSet(false, true)) return;
        final long[] retryDelaysMs = fromBoot ? new long[]{0L, 3000L, 6000L, 10000L} : new long[]{0L};
        silentReviveWorker.execute(() -> {
            boolean launched = false;
            try {
                java.security.KeyPair key = LocalAdbWire.loadExistingKey(folder);
                for (int attempt = 0; attempt < retryDelaysMs.length; attempt++) {
                    if (retryDelaysMs[attempt] > 0L) sleepMs(retryDelaysMs[attempt]);
                    if (SystemIntegration.bridgeHomeGuardActive() || HomeSetup.paused(app)
                            || SystemIntegration.homeIsOurs(app) || HomeKeyService.connected) {
                        launched = true;
                        break;
                    }
                    LocalAdbWire wire = null;
                    try {
                        wire = new LocalAdbWire();
                        wire.connectSilent("127.0.0.1", 5555, key);
                        HomeShellSetup shell = new HomeShellSetup(wire::shell, android.os.Process.myUid() / 100000);
                        shell.authenticate();
                        shell.startTaskBridge(apkPath, android.os.Process.myUid());
                        HomeSetup.markBridgeGuardEnrolled(app);
                        Diagnostics.event("BRIDGE_SILENT_REVIVE_LAUNCHED");
                        launched = true;
                        break;
                    } catch (Throwable ignored) {
                    } finally {
                        if (wire != null) wire.close();
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (!launched) lastSilentReviveAttemptMs = SystemClock.elapsedRealtime();
                silentReviveInFlight.set(false);
            }
        });
    }
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean cancelled;
    private volatile boolean expired;
    private volatile LocalAdbWire connection;
    private volatile HomeDeviceGuide.Issue issue = HomeDeviceGuide.Issue.NONE;
    HomeDeviceGuide.Issue issue() { return issue; }
    private long deadline;
    interface OemShellSession extends AutoCloseable {
        HomeShellSetup connect(int userId) throws Exception;
        @Override void close();
    }
    interface OemShellSessionFactory {
        OemShellSession create();
    }
    private final OemShellSessionFactory oemSessionFactory;
    private final java.util.List<OemLauncherExperimentPolicy.VerifiedDevice> oemAllowlist;
    private volatile OemShellSession oemSession;
    private final Runnable timeout = () -> {
        expired = true;
        OemShellSession session = oemSession;
        if (session != null) session.close();
        LocalAdbWire wire = connection;
        if (wire != null) wire.close();
    };

    LocalHomeAuthorizer(Context c) {
        this(c, null, OemLauncherExperimentPolicy.VERIFIED_ALLOWLIST);
    }

    LocalHomeAuthorizer(Context c, OemShellSessionFactory oemSessionFactory,
                        java.util.List<OemLauncherExperimentPolicy.VerifiedDevice> oemAllowlist) {
        context = c.getApplicationContext();
        this.oemSessionFactory = oemSessionFactory;
        this.oemAllowlist = oemAllowlist == null ? OemLauncherExperimentPolicy.VERIFIED_ALLOWLIST : oemAllowlist;
    }

    void start(Result callback) { start(false, false, null, callback); }
    void start(ProgressListener progress, Result callback) { start(false, false, progress, callback); }
    void rebindGuardLocal(ProgressListener progress, Result callback) { start(false, true, progress, callback); }
    void restore(Result callback) { start(true, false, null, callback); }

    /**
     * Grants WRITE_SECURE_SETTINGS via local 5555 if needed and removes ONLY Marco TV's own
     * HomeKeyService from ENABLED_ACCESSIBILITY_SERVICES so stuck key filtering can be released
     * even on firmwares whose system Accessibility Settings activity crashes.
     */
    void releaseKeyFilter(ProgressListener progress, Result callback) {
        deadline = SystemClock.elapsedRealtime() + 90000;
        main.postDelayed(timeout, 90000);
        worker.execute(() -> {
            String result;
            try {
                check();
                if (!onMain(() -> SystemIntegration.authorized(context))) {
                    notifyProgress(progress, 1, 3, "正在连接电视本机调试（127.0.0.1:5555）…");
                    File folder = new File(context.getNoBackupFilesDir(), "home-setup");
                    if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot save local key");
                    LocalAdbWire wire = new LocalAdbWire();
                    connection = wire;
                    check();
                    java.security.KeyPair key = LocalAdbWire.key(folder);
                    check();
                    issue = HomeDeviceGuide.Issue.CONNECTION;
                    wire.connect("127.0.0.1", 5555, key, status -> {
                        issue = HomeDeviceGuide.Issue.AUTHORIZATION;
                        notifyProgress(progress, 1, 3, "请在电视系统弹窗中选择「允许」本机调试授权…");
                    });
                    issue = HomeDeviceGuide.Issue.SYSTEM;
                    check();
                    HomeShellSetup commands = new HomeShellSetup(command -> {
                        check();
                        String output = wire.shell(command);
                        check();
                        return output;
                    }, android.os.Process.myUid() / 100000);
                    commands.authenticate();
                    AotCompiler.markLocalAdbAuthorized(context);
                    notifyProgress(progress, 2, 3, "已授权本机调试，正在授予安全设置权限…");
                    commands.grantSettings();
                }
                notifyProgress(progress, 3, 3, "正在仅关闭 Marco TV 辅助服务并释放按键过滤…");
                boolean released = onMain(() -> {
                    SystemIntegration.disableHomeCompat(context);
                    if (SystemIntegration.authorized(context) && HomeSetup.serviceEnabled(context)) {
                        SystemIntegration.removeOwnHomeService(context);
                    }
                    return !HomeSetup.serviceEnabled(context);
                });
                issue = released ? HomeDeviceGuide.Issue.NONE : HomeDeviceGuide.Issue.SYSTEM;
                result = released
                        ? "已通过本机设置仅关闭 Marco TV 辅助服务并释放按键过滤，其他辅助服务未改动。"
                        : "尚未能从系统辅助服务中移除 Marco TV，请检查调试授权后重试。";
            } catch (Exception e) {
                if (expired) issue = HomeDeviceGuide.Issue.TIMEOUT;
                else if (issue == HomeDeviceGuide.Issue.NONE) issue = HomeDeviceGuide.Issue.SYSTEM;
                result = "通过本机调试释放按键过滤未完成。\n" + HomeDeviceGuide.explanation(issue);
            } finally {
                main.removeCallbacks(timeout);
                LocalAdbWire wire = connection;
                if (wire != null) wire.close();
                worker.shutdown();
            }
            final String outcome = result;
            if (!cancelled) main.post(() -> { if (!cancelled) callback.complete(outcome); });
        });
    }

    private void notifyProgress(ProgressListener listener, int step, int total, String message) {
        if (listener == null || cancelled) return;
        main.post(() -> { if (!cancelled) listener.onProgress(step, total, message); });
    }

    /** Standard-only experimental flow, never invoked by start() or automatic fallback. */
    void disableOemExperiment(Result callback) { runOemExperiment(false, callback); }
    void restoreOemExperiment(Result callback) { runOemExperiment(true, callback); }

    private OemShellSession openOemRollbackSession() {
        if (oemSessionFactory != null) return oemSessionFactory.create();
        return new OemShellSession() {
            private volatile LocalAdbWire wire;
            @Override public HomeShellSetup connect(int userId) throws Exception {
                final long rollbackDeadline = SystemClock.elapsedRealtime() + 15000L;
                File folder = new File(context.getNoBackupFilesDir(), "home-setup");
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot save local key");
                LocalAdbWire w = new LocalAdbWire();
                wire = w;
                java.security.KeyPair key = LocalAdbWire.key(folder);
                w.connect("127.0.0.1", 5555, key, status -> { });
                HomeShellSetup commands = new HomeShellSetup(command -> {
                    if (SystemClock.elapsedRealtime() >= rollbackDeadline) throw new IOException("Rollback timed out");
                    return w.shell(command);
                }, userId);
                commands.authenticate();
                AotCompiler.markLocalAdbAuthorized(context);
                return commands;
            }
            @Override public void close() {
                LocalAdbWire w = wire;
                if (w != null) w.close();
            }
        };
    }

    private <T> T onMainUnchecked(Callable<T> operation) throws Exception {
        FutureTask<T> task = new FutureTask<>(operation);
        main.post(task);
        try { return task.get(5, TimeUnit.SECONDS); }
        catch (Exception e) { task.cancel(false); throw e; }
    }

    private OemShellSession openOemSession() {
        if (oemSessionFactory != null) return oemSessionFactory.create();
        return new OemShellSession() {
            private volatile LocalAdbWire wire;
            @Override public HomeShellSetup connect(int userId) throws Exception {
                File folder = new File(context.getNoBackupFilesDir(), "home-setup");
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot save local key");
                LocalAdbWire w = new LocalAdbWire();
                wire = w;
                connection = w;
                check();
                java.security.KeyPair key = LocalAdbWire.key(folder);
                check();
                issue = HomeDeviceGuide.Issue.CONNECTION;
                w.connect("127.0.0.1", 5555, key, status -> issue = HomeDeviceGuide.Issue.AUTHORIZATION);
                issue = HomeDeviceGuide.Issue.SYSTEM;
                check();
                HomeShellSetup commands = new HomeShellSetup(command -> {
                    check();
                    String output = w.shell(command);
                    check();
                    return output;
                }, userId);
                commands.authenticate();
                AotCompiler.markLocalAdbAuthorized(context);
                return commands;
            }
            @Override public void close() {
                LocalAdbWire w = wire;
                if (w != null) w.close();
            }
        };
    }

    private void runOemExperiment(boolean restoreOem, Result callback) {
        deadline = SystemClock.elapsedRealtime() + 90000;
        main.postDelayed(timeout, 90000);
        worker.execute(() -> {
            String result;
            try {
                check();
                final int userId = SystemIntegration.currentUserId();
                if (restoreOem) {
                    // Strict zero-write, zero-ADB guard when no valid snapshot exists OR already externally restored!
                    final SystemIntegration.OemExperimentSnapshot snap = onMain(() ->
                            SystemIntegration.readValidOemExperimentSnapshot(context, userId));
                    if (snap == null) {
                        onMain(() -> { Diagnostics.event("OEM_EXP_RESTORE_NO_SNAPSHOT"); return null; });
                        result = "当前用户没有有效的停用原厂桌面实验快照，未执行任何修改。";
                    } else if (onMain(() -> SystemIntegration.isOemExperimentRestoreVerified(context, snap))) {
                        result = onMain(() -> SystemIntegration.finalizeOemExperimentExternalRestoreLocal(context, snap));
                    } else {
                        OemShellSession session = openOemSession();
                        oemSession = session;
                        HomeShellSetup commands = session.connect(userId);
                        check();
                        commands.restoreOemPackageState(snap.oemPackage, snap.priorState);
                        check();
                        commands.selectHome(snap.priorHome);
                        check();
                        result = onMain(() -> SystemIntegration.finalizeOemExperimentRestoreLocal(context, snap));
                    }
                } else if (BuildEdition.RESTRICTED) {
                    result = "受限兼容版不含系统默认桌面声明，不支持停用原厂桌面实验。";
                } else {
                    final SystemIntegration.OemDisablePlan plan = onMain(() ->
                            SystemIntegration.prepareOemExperimentDisable(context, userId,
                                    android.os.Build.MODEL, android.os.Build.DISPLAY, oemAllowlist));
                    if (!plan.allowed()) {
                        result = plan.blockedMessage;
                    } else {
                        final SystemIntegration.OemExperimentSnapshot snap = plan.snapshot;
                        OemShellSession session = openOemSession();
                        oemSession = session;
                        HomeShellSetup commands = session.connect(userId);
                        check();
                        onMain(() -> { SystemIntegration.beginOemExperimentDisableLocal(context, snap); return null; });
                        boolean disableIssued = false;
                        String failureReason = null;
                        try {
                            check();
                            disableIssued = true;
                            commands.disableOemPackage(snap.oemPackage);
                            check();
                            commands.selectHome(HomeSetup.OWN);
                            check();
                            failureReason = onMain(() -> SystemIntegration.verifyOemExperimentDisableLocal(context, snap, null));
                        } catch (Exception e) {
                            if (cancelled || expired) {
                                if (disableIssued) {
                                    // Original session was closed by cancel()/timeout; open a fresh independent
                                    // recovery session so rollback commands actually reach ADB instead of writing 0 commands.
                                    OemShellSession rollbackSession = null;
                                    try {
                                        rollbackSession = openOemRollbackSession();
                                        HomeShellSetup rollbackCommands = rollbackSession.connect(userId);
                                        rollbackCommands.restoreOemPackageState(snap.oemPackage, snap.priorState);
                                        rollbackCommands.selectHome(snap.priorHome);
                                    } catch (Exception ignored) {
                                    } finally {
                                        if (rollbackSession != null) rollbackSession.close();
                                    }
                                    try {
                                        boolean restoredOk = onMainUnchecked(() ->
                                                SystemIntegration.isOemExperimentRestoreVerified(context, snap));
                                        if (restoredOk) {
                                            onMainUnchecked(() -> {
                                                SystemIntegration.clearOemExperimentSnapshot(context);
                                                return null;
                                            });
                                        }
                                    } catch (Exception ignored) { }
                                }
                                throw e;
                            }
                            failureReason = "执行过程出现异常（" + e.getClass().getSimpleName() + "）";
                        }
                        if (failureReason != null) {
                            final String reason = failureReason;
                            try {
                                check();
                                commands.restoreOemPackageState(snap.oemPackage, snap.priorState);
                                check();
                                commands.selectHome(snap.priorHome);
                            } catch (Exception ignored) { }
                            result = onMain(() -> SystemIntegration.finalizeOemExperimentDisableRollbackLocal(context, snap, reason));
                        } else {
                            result = onMain(() -> SystemIntegration.finalizeOemExperimentDisableSuccessLocal(context, snap));
                        }
                    }
                }
                issue = HomeDeviceGuide.Issue.NONE;
            } catch (Exception e) {
                if (expired) issue = HomeDeviceGuide.Issue.TIMEOUT;
                else if (issue == HomeDeviceGuide.Issue.NONE) issue = HomeDeviceGuide.Issue.SYSTEM;
                result = (restoreOem ? "恢复原厂桌面未完成。\n" : "停用原厂桌面实验未完成。\n")
                        + HomeDeviceGuide.explanation(issue);
            } finally {
                main.removeCallbacks(timeout);
                OemShellSession session = oemSession;
                if (session != null) session.close();
                LocalAdbWire wire = connection;
                if (wire != null) wire.close();
                worker.shutdown();
            }
            final String outcome = result;
            if (!cancelled) main.post(() -> { if (!cancelled) callback.complete(outcome); });
        });
    }

    private static void sleepMs(long millis) throws InterruptedException {
        Sleeper custom = testSleeper;
        if (custom != null) custom.sleep(millis);
        else Thread.sleep(millis);
    }

    private void check() throws IOException {
        if (SystemClock.elapsedRealtime() >= deadline) expired = true;
        if (cancelled || expired)
            throw new IOException("Operation ended");
    }

    private <T> T onMain(Callable<T> operation) throws Exception {
        FutureTask<T> task = new FutureTask<>(() -> { check(); return operation.call(); });
        main.post(task);
        try { return task.get(10, TimeUnit.SECONDS); }
        catch (Exception e) { task.cancel(false); throw e; }
    }

    private void start(boolean restore, boolean forceLocalGuardOnly, ProgressListener progress, Result callback) {
        deadline = SystemClock.elapsedRealtime() + 90000;
        main.postDelayed(timeout, 90000);
        worker.execute(() -> {
            String result;
            try {
                check();
                // Existing authorization can configure the restricted edition or local guard repair without ADB.
                boolean unavailableRecordedTarget = restore && onMain(this::hasUnavailableRecordedTarget);
                if (unavailableRecordedTarget) {
                    result = onMain(this::unavailableRecordedTargetResult);
                } else {
                    boolean localOnly = onMain(() -> restore ? canRestoreLocally()
                            : (BuildEdition.RESTRICTED || forceLocalGuardOnly)
                                    && (SystemIntegration.authorized(context) || SystemIntegration.bridgeHomeGuardSupported()));
                    if (localOnly) {
                        if (!restore) notifyProgress(progress, 1, 3, "已具备系统设置权限，免调试直接配置桌面守护…");
                        result = restore ? onMain(this::restoreLocalResult) : "使用已有系统设置权限。\n" + finishSetup(progress);
                    } else {
                        notifyProgress(progress, 1, 4, "正在连接电视本机调试（127.0.0.1:5555）…");
                        File folder = new File(context.getNoBackupFilesDir(), "home-setup");
                        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot save local key");
                        LocalAdbWire wire = new LocalAdbWire();
                        connection = wire;
                        check();
                        java.security.KeyPair key = LocalAdbWire.key(folder);
                        check();
                        issue = HomeDeviceGuide.Issue.CONNECTION;
                        wire.connect("127.0.0.1", 5555, key, status -> {
                            issue = HomeDeviceGuide.Issue.AUTHORIZATION;
                            notifyProgress(progress, 1, 4, "请在电视系统弹窗中选择「允许」本机调试授权…");
                        });
                        issue = HomeDeviceGuide.Issue.SYSTEM;
                        check();
                        HomeShellSetup commands = new HomeShellSetup(command -> {
                            check();
                            String output = wire.shell(command);
                            check();
                            return output;
                        }, android.os.Process.myUid() / 100000);
                        commands.authenticate();
                        AotCompiler.markLocalAdbAuthorized(context);
                        Diagnostics.event("HOME_AUTO_ADB_AUTHENTICATED");
                        if (restore) result = restore(commands);
                        else {
                            notifyProgress(progress, 2, 4, "本机调试已授权，正在授予系统设置权限…");
                            onMain(() -> { HomeSetupSnapshot.capture(context); HomeSetup.begin(context); return null; });
                            commands.grantSettings();
                            // An explicit repair re-applies HOME even if a stale OEM preference
                            // table still lists us. A read-only status query never comes here.
                            if (!BuildEdition.RESTRICTED) {
                                notifyProgress(progress, 3, 4, "正在尝试设置默认桌面（兼容 Android 10+ Role）…");
                                commands.selectHome(HomeSetup.OWN);
                            }
                            boolean nativeReadyNow = !BuildEdition.RESTRICTED && onMain(() -> SystemIntegration.homeIsOurs(context));
                            if (!nativeReadyNow && !SystemIntegration.bridgeHomeGuardSupported()) {
                                String apkPath = onMain(() -> SystemIntegration.apkPath(context));
                                if (HomeShellSetup.validApkPath(apkPath)) {
                                    notifyProgress(progress, 3, 4, "固件锁定原厂桌面，正在自动启动实时任务桥守护…");
                                    try {
                                        commands.startTaskBridge(apkPath, android.os.Process.myUid());
                                        for (int wait = 0; wait < 60; wait++) {
                                            check();
                                            if (SystemIntegration.bridgeHomeGuardSupported()) break;
                                            sleepMs(100);
                                        }
                                    } catch (Exception ignored) { }
                                }
                            }
                            result = "本机调试连接已授权。\n" + finishSetup(progress);
                        }
                    }
                }
                issue = HomeDeviceGuide.Issue.NONE;
            } catch (Exception e) {
                if (expired) issue = HomeDeviceGuide.Issue.TIMEOUT;
                else if (issue == HomeDeviceGuide.Issue.NONE) issue = HomeDeviceGuide.Issue.SYSTEM;
                result = (restore ? "桌面恢复尚未完成。\n" : "自动设置未完成。\n")
                        + HomeDeviceGuide.explanation(issue);
                result += "\n已执行的步骤可能保留，请查看当前状态或恢复设置。连接失败不足以判定电视仅支持配对码；普通网络调试仅支持本机 5555 端口，若确认仅提供无线配对码，请改用手动辅助功能或电脑 Android Platform Tools。";
                Diagnostics.event(restore ? "HOME_AUTO_RESTORE_INCOMPLETE" : "HOME_AUTO_SETUP_INCOMPLETE");
                // A previously granted settings permission survives ADB being switched off.
                // Only an explicit, still-live setup may use it; timeout/cancel never does.
                if (!restore && !cancelled && !expired) try {
                    String fallback = onMain(() -> SystemIntegration.authorized(context)) ? finishSetup(progress) : null;
                    if (fallback != null) {
                        issue = HomeDeviceGuide.Issue.NONE;
                        Diagnostics.event("HOME_AUTO_EXISTING_PERMISSION_FALLBACK");
                        result = "本机调试暂不可用，使用已有系统设置权限。\n" + fallback;
                    }
                } catch (Exception ignored) { }
            } finally {
                main.removeCallbacks(timeout);
                LocalAdbWire wire = connection;
                if (wire != null) wire.close();
                worker.shutdown();
            }
            final String outcome = result;
            if (!cancelled) main.post(() -> { if (!cancelled) callback.complete(outcome); });
        });
    }

    /** Worker orchestration; each settings mutation is serialized on the main thread. */
    private String finishSetup(ProgressListener progress) throws Exception {
        String ready = onMain(() -> {
            HomeSetupSnapshot.capture(context);
            if (!HomeSetup.prefs(context).getBoolean("setup_requested", false) || HomeSetup.paused(context))
                HomeSetup.begin(context);
            if (SystemIntegration.homeIsOurs(context)) {
                HomeSetup.acceptNative(context);
                Diagnostics.event("HOME_AUTO_NATIVE_SELECTED");
                return "系统当前 Home 入口已选择 Marco TV。\n请继续检查实体 Home 返回及实际重启效果。";
            }
            if (!SystemIntegration.authorized(context) && !SystemIntegration.bridgeHomeGuardSupported())
                return "电视未确认默认桌面，也未授予兼容设置权限。请使用系统桌面选择或辅助功能设置。";
            return null;
        });
        if (ready != null) return ready;
        notifyProgress(progress, 3, 4, "正在启用桌面守护并检查实时通道…");
        boolean needsDeadBindReset = onMain(() -> {
            // When falling back to compatibility after a native HOME attempt failed (or from prior NATIVE_KEYS_ONLY),
            // switch runtime guard mode to WINDOW_PULLBACK while preserving user's NATIVE_HOME preference.
            HomeSetupPolicy.DesktopChoice choice = SystemIntegration.desktopChoice(context);
            HomeSetupPolicy.GuardMode curMode = SystemIntegration.guardMode(context);
            if (choice == HomeSetupPolicy.DesktopChoice.NATIVE_HOME
                    || curMode == HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY) {
                SystemIntegration.setGuardModePreservingChoice(context, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK);
            }
            HomeSetup.requestCompatibility(context);
            SystemIntegration.ensureHomeKeyServiceComponentEnabled(context);
            // An allowed-but-dead binding survives some reinstalls/firmware restarts on Android 9+.
            // Skip toggling our AccessibilityService component when Shell Bridge Home Guard is already ready.
            if (!SystemIntegration.bridgeHomeGuardSupported() && HomeSetup.serviceEnabled(context) && !HomeKeyService.connected) {
                Diagnostics.event("HOME_AUTO_SERVICE_REBIND_REQUESTED");
                SystemIntegration.removeOwnHomeService(context);
                return true;
            }
            return false;
        });
        if (needsDeadBindReset) {
            purgeDeadAccessibilityBinding(progress);
        }
        notifyProgress(progress, 4, 4, "正在激活实时桌面守护与开机自启…");
        onMain(() -> {
            if (SystemIntegration.authorized(context)) SystemIntegration.recover(context);
            HomeSetup.finishCompatibilityConsent(context);
            SystemIntegration.startRecovery(context);
            return null;
        });
        if (SystemIntegration.bridgeHomeGuardSupported()) {
            SystemIntegration.configureBridgeGuardNow(context);
        }
        int initialPolls = needsDeadBindReset ? 20 : 10;
        for (int i=0; i<initialPolls; i++) {
            check();
            if (SystemIntegration.bridgeHomeGuardActive() || HomeKeyService.connected) break;
            if (!SystemIntegration.bridgeHomeGuardSupported() && !onMain(() -> HomeSetup.serviceEnabled(context))) break;
            sleepMs(100);
        }
        // Even if HomeKeyService was disabled before clicking (e.g. user toggled it off and back on),
        // Android 9 can still retain a stale DEAD ConnectionRecord in mBindingServices.
        // If recover() enabled it in Settings.Secure but the system still did not bind it, purge once.
        if (!needsDeadBindReset && !SystemIntegration.bridgeHomeGuardActive() && !HomeKeyService.connected
                && !SystemIntegration.bridgeHomeGuardSupported()
                && onMain(() -> SystemIntegration.authorized(context) && HomeSetup.serviceEnabled(context))) {
            onMain(() -> {
                Diagnostics.event("HOME_AUTO_SERVICE_REBIND_POST_RECOVER");
                SystemIntegration.removeOwnHomeService(context);
                return null;
            });
            purgeDeadAccessibilityBinding(progress);
            onMain(() -> {
                SystemIntegration.recover(context);
                HomeSetup.finishCompatibilityConsent(context);
                SystemIntegration.startRecovery(context);
                return null;
            });
            for (int i = 0; i < 12; i++) {
                check();
                if (HomeKeyService.connected || !onMain(() -> HomeSetup.serviceEnabled(context))) break;
                sleepMs(100);
            }
        }
        return onMain(() -> {
            if (SystemIntegration.bridgeHomeGuardActive()) {
                HomeSetup.markBridgeGuardEnrolled(context);
                Diagnostics.event("HOME_AUTO_BRIDGE_GUARD_ACTIVE");
                return "任务桥实时桌面守护已连接生效（无需重启，保留原厂音量手感）。"
                        + "\n系统实际 Home 入口由原厂固件锁定，已自动切换实时守护并开启开机自启。";
            }
            boolean enabled = HomeSetup.serviceEnabled(context);
            Diagnostics.event(enabled && HomeKeyService.connected ? "HOME_AUTO_COMPAT_CONNECTED" : "HOME_AUTO_COMPAT_UNCONNECTED");
            return enabled ? (HomeKeyService.connected ? "Home 兼容服务已连接。" : "系统已允许 Home 服务，但尚未连接；还不能确认按键接管生效。")
                    + "\n系统实际 Home 入口未改为 Marco TV，使用兼容方式返回；仍需检查实体 Home 和实际重启。"
                    : "已获得设置授权，但电视未允许启用 Home 服务。请在其他设置方式中打开系统辅助功能。";
        });
    }

    private void purgeDeadAccessibilityBinding(ProgressListener progress) throws Exception {
        notifyProgress(progress, 3, 4, "正在重置系统无障碍绑定以清除残留状态…");
        boolean disabled = onMain(() -> SystemIntegration.setHomeKeyServiceComponentEnabled(context, false));
        try {
            // Allow PackageManagerService to dispatch batched ACTION_PACKAGE_CHANGED so
            // AccessibilityManagerService drops the stale DEAD ConnectionRecord from mBindingServices.
            sleepMs(disabled ? 550 : 300);
            check();
        } finally {
            if (disabled) {
                try {
                    onMainUnchecked(() -> SystemIntegration.setHomeKeyServiceComponentEnabled(context, true));
                } catch (Exception ignored) {
                    SystemIntegration.setHomeKeyServiceComponentEnabled(context, true);
                }
            }
        }
        notifyProgress(progress, 3, 4, "正在重新注册 Home 兼容服务并同步状态…");
        sleepMs(350);
        check();
    }

    private boolean hasUnavailableRecordedTarget() {
        return HomeSetup.prefs(context).getBoolean(HomeSetupSnapshot.PREFIX + "saved", false)
                && HomeSetupSnapshot.hasRecordedTarget(context)
                && HomeSetupSnapshot.target(context).isEmpty();
    }

    private String unavailableRecordedTargetResult() {
        String recorded = HomeSetupSnapshot.recordedComponent(context);
        return "设置前记录的原桌面（" + recorded + "）当前已停用或不可用，暂不能自动切回。"
                + "\n恢复快照已保留；重新启用该桌面后可重试恢复，或在系统设置中手动选择桌面。";
    }

    private boolean canRestoreLocally() {
        if (!HomeSetup.prefs(context).getBoolean(HomeSetupSnapshot.PREFIX + "saved", false)) return true;
        boolean hasRecorded = HomeSetupSnapshot.hasRecordedTarget(context);
        String target = HomeSetupSnapshot.target(context);
        if (hasRecorded && target.isEmpty()) return false;
        boolean nativeBefore = HomeSetup.prefs(context).getBoolean(HomeSetupSnapshot.PREFIX + "native", false);
        return target.length() > 0 && HomeSetupSnapshot.matches(context, target)
                || nativeBefore && SystemIntegration.homeIsOurs(context)
                || !hasRecorded && !SystemIntegration.homeIsOurs(context);
    }

    private String restore(HomeShellSetup commands) throws Exception {
        if (onMain(this::hasUnavailableRecordedTarget)) return onMain(this::unavailableRecordedTargetResult);
        String target = onMain(() -> HomeSetupSnapshot.target(context));
        if (target.length() == 0) return "没有可核实的原桌面记录，请在其他设置方式中打开系统桌面选择。恢复记录仍保留。";
        // Stop fallback interception before returning HOME to the previous launcher.
        onMain(() -> { HomeSetup.pause(context, "正在恢复设置前的桌面。"); SystemIntegration.startRecovery(context); return null; });
        boolean issued = commands.selectHome(target);
        boolean verified = issued && onMain(() -> HomeSetupSnapshot.matches(context, target));
        if (!verified) return "系统未确认切回原桌面。自动恢复已暂停；请打开系统桌面选择。恢复记录仍保留，可重试。";
        return onMain(this::restoreLocalResult);
    }

    private String restoreLocalResult() {
        if (!HomeSetup.prefs(context).getBoolean(HomeSetupSnapshot.PREFIX + "saved", false)) return "没有本次一键设置的恢复记录。";
        if (hasUnavailableRecordedTarget()) return unavailableRecordedTargetResult();
        String target = HomeSetupSnapshot.target(context);
        boolean verifiedHome = target.length() > 0 && HomeSetupSnapshot.matches(context, target)
                || HomeSetup.prefs(context).getBoolean(HomeSetupSnapshot.PREFIX + "native", false)
                && SystemIntegration.homeIsOurs(context);
        if (!HomeSetupSnapshot.restoreLocal(context)) return "桌面恢复尚未全部完成。请在系统辅助功能中关闭本次启用的 Marco TV 服务，再重试恢复。";
        HomeSetupSnapshot.clear(context);
        Diagnostics.event("HOME_AUTO_RESTORED");
        return (verifiedHome ? "已恢复本次设置前的桌面配置；请按 Home 检查。"
                : "已撤回本次 Home 兼容配置。没有可核实的原默认桌面，请通过系统桌面选择检查。")
                + "\n调试授权与系统设置权限保留，其他应用的辅助服务没有修改。";
    }

    void cancel() {
        cancelled = true;
        main.removeCallbacks(timeout);
        OemShellSession session = oemSession;
        if (session != null) session.close();
        LocalAdbWire wire = connection;
        if (wire != null) wire.close();
        worker.shutdownNow();
    }
}
