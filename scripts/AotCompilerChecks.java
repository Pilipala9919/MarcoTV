// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline checks for per-versionCode AOT compilation, silent-only gating, timeout handling, and status labels. */
public final class AotCompilerChecks {
    static int passed;

    static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    static final class MemoryStore implements AotCompiler.Store {
        int attempted = -1;
        int statusCode = -1;
        String status = "";
        boolean authorized;

        MemoryStore() {}
        MemoryStore(boolean authorized) { this.authorized = authorized; }

        @Override public int attemptedCode() { return attempted; }
        @Override public void markAttempted(int versionCode) { attempted = versionCode; }
        @Override public int statusCode() { return statusCode; }
        @Override public String status() { return status; }
        @Override public void saveOutcome(int versionCode, String st) { statusCode = versionCode; status = st; }
        @Override public boolean localAdbAuthorized() { return authorized; }
        @Override public void markLocalAdbAuthorized() { authorized = true; }
    }

    public static void main(String[] args) throws Exception {
        // 1. Fresh state on Android 9 (API 28) reports "未执行"
        MemoryStore store = new MemoryStore(true);
        List<String> events = new ArrayList<>();
        check("fresh_status_is_not_run",
                AotCompiler.LABEL_NOT_RUN.equals(AotCompiler.statusLabel(store, 48, 28)));

        // 2. Auto-trigger requires BOTH existing home-setup key AND prior local ADB authorization
        MemoryStore unauthStore = new MemoryStore(false);
        AtomicInteger gatedCalls = new AtomicInteger();
        boolean noKeyNoAuth = AotCompiler.runOnce(unauthStore, 48, 28, false, onStart -> {
            gatedCalls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        boolean keyOnly = AotCompiler.runOnce(unauthStore, 48, 28, true, onStart -> {
            gatedCalls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        unauthStore.markLocalAdbAuthorized();
        boolean authOnlyNoKey = AotCompiler.runOnce(unauthStore, 48, 28, false, onStart -> {
            gatedCalls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        check("auto_trigger_requires_existing_key_and_prior_local_adb_auth",
                !AotCompiler.canAutoTrigger(false, false)
                        && !AotCompiler.canAutoTrigger(true, false)
                        && !AotCompiler.canAutoTrigger(false, true)
                        && AotCompiler.canAutoTrigger(true, true)
                        && !noKeyNoAuth && !keyOnly && !authOnlyNoKey
                        && gatedCalls.get() == 0
                        && unauthStore.attemptedCode() == -1
                        && events.isEmpty());

        // 3. Connection / signature rejection BEFORE compile command does NOT write attempted marker
        MemoryStore connFailStore = new MemoryStore(true);
        List<String> connEvents = new ArrayList<>();
        AtomicInteger connAttempts = new AtomicInteger();
        boolean failedConnect = AotCompiler.runOnce(connFailStore, 48, 28, true, onStart -> {
            connAttempts.incrementAndGet();
            throw new IOException("ADB signature rejected without prompting");
        }, connEvents::add);
        boolean retryAfterReconnect = AotCompiler.runOnce(connFailStore, 48, 28, true, onStart -> {
            connAttempts.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, connEvents::add);
        check("connection_failure_does_not_burn_attempted_marker",
                !failedConnect
                        && retryAfterReconnect
                        && connAttempts.get() == 2
                        && connFailStore.attemptedCode() == 48
                        && connEvents.contains("AOT_COMPILE_CONNECT_FAILED")
                        && connEvents.contains("AOT_COMPILE_COMPLETED")
                        && AotCompiler.LABEL_COMPLETED.equals(AotCompiler.statusLabel(connFailStore, 48, 28)));

        // 4. Runs exactly once for the same versionCode once compile command actually executed
        AtomicInteger calls = new AtomicInteger();
        boolean first = AotCompiler.runOnce(store, 48, 28, true, onStart -> {
            calls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        boolean second = AotCompiler.runOnce(store, 48, 28, true, onStart -> {
            calls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        check("runs_only_once_for_same_version_code",
                first && !second && calls.get() == 1
                        && AotCompiler.LABEL_COMPLETED.equals(AotCompiler.statusLabel(store, 48, 28))
                        && events.contains("AOT_COMPILE_COMPLETED"));

        // 5. Version bump (48 -> 49) resets status to 未执行 and allows exactly one new run
        check("version_bump_status_resets_before_run",
                AotCompiler.LABEL_NOT_RUN.equals(AotCompiler.statusLabel(store, 49, 28)));

        // 6. Failure AFTER compile command starts writes attempted and does NOT retry-storm
        events.clear();
        AtomicInteger failCalls = new AtomicInteger();
        boolean failRun1 = AotCompiler.runOnce(store, 49, 28, true, onStart -> {
            failCalls.incrementAndGet();
            onStart.run();
            throw new IOException("Compile interrupted");
        }, events::add);
        boolean failRun2 = AotCompiler.runOnce(store, 49, 28, true, onStart -> {
            failCalls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        check("compile_failure_writes_attempted_and_blocks_retry_storm",
                failRun1 && !failRun2 && failCalls.get() == 1
                        && store.attemptedCode() == 49
                        && events.size() == 1 && "AOT_COMPILE_FAILED".equals(events.get(0))
                        && AotCompiler.LABEL_NOT_RUN.equals(AotCompiler.statusLabel(store, 49, 28)));

        // 7. Returned FAILED outcome after compile starts also blocks retries within the same versionCode
        MemoryStore failOutcomeStore = new MemoryStore(true);
        List<String> failEvents = new ArrayList<>();
        AtomicInteger outcomeCalls = new AtomicInteger();
        AotCompiler.runOnce(failOutcomeStore, 50, 28, true, onStart -> {
            outcomeCalls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.FAILED;
        }, failEvents::add);
        AotCompiler.runOnce(failOutcomeStore, 50, 28, true, onStart -> {
            outcomeCalls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, failEvents::add);
        check("failed_outcome_blocks_retry_storm",
                outcomeCalls.get() == 1
                        && failEvents.size() == 1 && "AOT_COMPILE_FAILED".equals(failEvents.get(0))
                        && AotCompiler.LABEL_NOT_RUN.equals(AotCompiler.statusLabel(failOutcomeStore, 50, 28)));

        // 8. 45s SocketTimeoutException during compileSpeed records UNCONFIRMED ("未确认") rather than FAILED
        HomeShellSetup timeoutShell = new HomeShellSetup(cmd -> {
            if ("id -u".equals(cmd)) return "2000\n";
            throw new SocketTimeoutException("Read timed out after 45000ms");
        }, 0);
        timeoutShell.authenticate();
        HomeShellSetup.CompileOutcome timeoutOutcome = timeoutShell.compileSpeed(28);
        MemoryStore timeoutStore = new MemoryStore(true);
        List<String> timeoutEvents = new ArrayList<>();
        boolean timeoutRan = AotCompiler.runOnce(timeoutStore, 52, 28, true, onStart -> {
            onStart.run();
            return timeoutOutcome;
        }, timeoutEvents::add);
        boolean timeoutRetry = AotCompiler.runOnce(timeoutStore, 52, 28, true, onStart -> {
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, timeoutEvents::add);
        check("read_timeout_records_unconfirmed_not_failed",
                timeoutOutcome == HomeShellSetup.CompileOutcome.UNCONFIRMED
                        && timeoutRan && !timeoutRetry
                        && timeoutStore.attemptedCode() == 52
                        && AotCompiler.STATUS_UNCONFIRMED.equals(timeoutStore.status())
                        && AotCompiler.LABEL_UNCONFIRMED.equals(AotCompiler.statusLabel(timeoutStore, 52, 28))
                        && timeoutEvents.size() == 1
                        && "AOT_COMPILE_UNCONFIRMED".equals(timeoutEvents.get(0)));

        // 9. Android 6.0 (API 23) is marked unsupported without invoking shell
        MemoryStore api23Store = new MemoryStore(true);
        List<String> api23Events = new ArrayList<>();
        AtomicInteger api23Calls = new AtomicInteger();
        boolean ranApi23 = AotCompiler.runOnce(api23Store, 48, 23, true, onStart -> {
            api23Calls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, api23Events::add);
        check("api23_reports_unsupported_without_invoking_runner",
                !ranApi23 && api23Calls.get() == 0
                        && AotCompiler.LABEL_UNSUPPORTED.equals(AotCompiler.statusLabel(api23Store, 48, 23))
                        && api23Events.contains("AOT_COMPILE_UNSUPPORTED"));

        // 10. Firmware returning unsupported command output reports 不支持 and does not retry
        MemoryStore unsupStore = new MemoryStore(true);
        AtomicInteger unsupCalls = new AtomicInteger();
        AotCompiler.runOnce(unsupStore, 51, 28, true, onStart -> {
            unsupCalls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.classifyCompileOutput(28, "Unknown command: compile");
        }, null);
        AotCompiler.runOnce(unsupStore, 51, 28, true, onStart -> {
            unsupCalls.incrementAndGet();
            onStart.run();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, null);
        check("firmware_unsupported_output_persists_and_blocks_retries",
                unsupCalls.get() == 1
                        && AotCompiler.LABEL_UNSUPPORTED.equals(AotCompiler.statusLabel(unsupStore, 51, 28)));

        // 11. HomeShellSetup.compileSpeed issues exact command; empty output MUST NOT be COMPLETED
        List<String> commands = new ArrayList<>();
        HomeShellSetup shell = new HomeShellSetup(cmd -> {
            commands.add(cmd);
            if ("id -u".equals(cmd)) return "2000\n";
            return "Success\n";
        }, 0);
        shell.authenticate();
        HomeShellSetup.CompileOutcome out = shell.compileSpeed(28);
        check("shell_compile_speed_issues_exact_command",
                out == HomeShellSetup.CompileOutcome.COMPLETED
                        && commands.contains("cmd package compile -m speed -f com.pilipala.tvhome"));

        check("classify_compile_outputs_rejects_empty_as_not_completed",
                HomeShellSetup.classifyCompileOutput(28, "Success\n") == HomeShellSetup.CompileOutcome.COMPLETED
                        && HomeShellSetup.classifyCompileOutput(28, "") == HomeShellSetup.CompileOutcome.FAILED
                        && HomeShellSetup.classifyCompileOutput(28, "   \n") == HomeShellSetup.CompileOutcome.FAILED
                        && HomeShellSetup.classifyCompileOutput(28, null) == HomeShellSetup.CompileOutcome.FAILED
                        && HomeShellSetup.classifyCompileOutput(28, "Failure\n") == HomeShellSetup.CompileOutcome.FAILED
                        && HomeShellSetup.classifyCompileOutput(28, "Error: package not found") == HomeShellSetup.CompileOutcome.FAILED
                        && HomeShellSetup.classifyCompileOutput(28, "/system/bin/sh: cmd: not found") == HomeShellSetup.CompileOutcome.UNSUPPORTED
                        && HomeShellSetup.classifyCompileOutput(23, "Success") == HomeShellSetup.CompileOutcome.UNSUPPORTED);

        // 12. Unauthenticated shell refuses to run compileSpeed
        HomeShellSetup unauth = new HomeShellSetup(cmd -> "Success", 0);
        check("unauthenticated_shell_refuses_compile",
                unauth.compileSpeed(28) == HomeShellSetup.CompileOutcome.FAILED);

        // 13. Invalid versionCode (<=0) never executes
        MemoryStore badVer = new MemoryStore(true);
        AtomicInteger badCalls = new AtomicInteger();
        check("invalid_version_code_skips",
                !AotCompiler.runOnce(badVer, 0, 28, true, onStart -> { badCalls.incrementAndGet(); onStart.run(); return HomeShellSetup.CompileOutcome.COMPLETED; }, null)
                        && !AotCompiler.runOnce(badVer, -1, 28, true, onStart -> { badCalls.incrementAndGet(); onStart.run(); return HomeShellSetup.CompileOutcome.COMPLETED; }, null)
                        && badCalls.get() == 0);

        System.out.println("OK " + passed + " AOT compiler checks");
    }
}
