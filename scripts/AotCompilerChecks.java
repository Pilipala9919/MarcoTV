// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Offline checks for per-versionCode AOT compilation, no retry storms, and read-only status labels. */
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

        @Override public int attemptedCode() { return attempted; }
        @Override public void markAttempted(int versionCode) { attempted = versionCode; }
        @Override public int statusCode() { return statusCode; }
        @Override public String status() { return status; }
        @Override public void saveOutcome(int versionCode, String st) { statusCode = versionCode; status = st; }
    }

    public static void main(String[] args) throws Exception {
        // 1. Fresh state on Android 9 (API 28) reports "未执行"
        MemoryStore store = new MemoryStore();
        List<String> events = new ArrayList<>();
        check("fresh_status_is_not_run",
                AotCompiler.LABEL_NOT_RUN.equals(AotCompiler.statusLabel(store, 48, 28)));

        // 2. Runs exactly once for the same versionCode on success
        AtomicInteger calls = new AtomicInteger();
        boolean first = AotCompiler.runOnce(store, 48, 28, () -> {
            calls.incrementAndGet();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        boolean second = AotCompiler.runOnce(store, 48, 28, () -> {
            calls.incrementAndGet();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        check("runs_only_once_for_same_version_code",
                first && !second && calls.get() == 1
                && AotCompiler.LABEL_COMPLETED.equals(AotCompiler.statusLabel(store, 48, 28))
                && events.contains("AOT_COMPILE_COMPLETED"));

        // 3. Version bump (48 -> 49) resets status to 未执行 and allows exactly one new run
        check("version_bump_status_resets_before_run",
                AotCompiler.LABEL_NOT_RUN.equals(AotCompiler.statusLabel(store, 49, 28)));

        // 4. Failure on version 49 is silent, logs once to Diagnostics, and does NOT retry-storm
        events.clear();
        AtomicInteger failCalls = new AtomicInteger();
        boolean failRun1 = AotCompiler.runOnce(store, 49, 28, () -> {
            failCalls.incrementAndGet();
            throw new IOException("ADB refused");
        }, events::add);
        boolean failRun2 = AotCompiler.runOnce(store, 49, 28, () -> {
            failCalls.incrementAndGet();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        boolean failRun3 = AotCompiler.runOnce(store, 49, 28, () -> {
            failCalls.incrementAndGet();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, events::add);
        check("failure_does_not_retry_storm_same_version",
                failRun1 && !failRun2 && !failRun3 && failCalls.get() == 1
                && events.size() == 1 && "AOT_COMPILE_FAILED".equals(events.get(0))
                && AotCompiler.LABEL_NOT_RUN.equals(AotCompiler.statusLabel(store, 49, 28)));

        // 5. Returned FAILED outcome also blocks retries within the same versionCode
        MemoryStore failOutcomeStore = new MemoryStore();
        List<String> failEvents = new ArrayList<>();
        AtomicInteger outcomeCalls = new AtomicInteger();
        AotCompiler.runOnce(failOutcomeStore, 50, 28, () -> {
            outcomeCalls.incrementAndGet();
            return HomeShellSetup.CompileOutcome.FAILED;
        }, failEvents::add);
        AotCompiler.runOnce(failOutcomeStore, 50, 28, () -> {
            outcomeCalls.incrementAndGet();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, failEvents::add);
        check("failed_outcome_blocks_retry_storm",
                outcomeCalls.get() == 1
                && failEvents.size() == 1 && "AOT_COMPILE_FAILED".equals(failEvents.get(0))
                && AotCompiler.LABEL_NOT_RUN.equals(AotCompiler.statusLabel(failOutcomeStore, 50, 28)));

        // 6. Android 6.0 (API 23) is marked unsupported without invoking shell
        MemoryStore api23Store = new MemoryStore();
        List<String> api23Events = new ArrayList<>();
        AtomicInteger api23Calls = new AtomicInteger();
        boolean ranApi23 = AotCompiler.runOnce(api23Store, 48, 23, () -> {
            api23Calls.incrementAndGet();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, api23Events::add);
        check("api23_reports_unsupported_without_invoking_runner",
                !ranApi23 && api23Calls.get() == 0
                && AotCompiler.LABEL_UNSUPPORTED.equals(AotCompiler.statusLabel(api23Store, 48, 23))
                && api23Events.contains("AOT_COMPILE_UNSUPPORTED"));

        // 7. Firmware returning unsupported command output reports 不支持 and does not retry
        MemoryStore unsupStore = new MemoryStore();
        AtomicInteger unsupCalls = new AtomicInteger();
        AotCompiler.runOnce(unsupStore, 51, 28, () -> {
            unsupCalls.incrementAndGet();
            return HomeShellSetup.classifyCompileOutput(28, "Unknown command: compile");
        }, null);
        AotCompiler.runOnce(unsupStore, 51, 28, () -> {
            unsupCalls.incrementAndGet();
            return HomeShellSetup.CompileOutcome.COMPLETED;
        }, null);
        check("firmware_unsupported_output_persists_and_blocks_retries",
                unsupCalls.get() == 1
                && AotCompiler.LABEL_UNSUPPORTED.equals(AotCompiler.statusLabel(unsupStore, 51, 28)));

        // 8. HomeShellSetup.compileSpeed issues the exact command and classifies responses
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

        check("classify_compile_outputs",
                HomeShellSetup.classifyCompileOutput(28, "Success\n") == HomeShellSetup.CompileOutcome.COMPLETED
                && HomeShellSetup.classifyCompileOutput(28, "") == HomeShellSetup.CompileOutcome.COMPLETED
                && HomeShellSetup.classifyCompileOutput(28, "Failure\n") == HomeShellSetup.CompileOutcome.FAILED
                && HomeShellSetup.classifyCompileOutput(28, "Error: package not found") == HomeShellSetup.CompileOutcome.FAILED
                && HomeShellSetup.classifyCompileOutput(28, "/system/bin/sh: cmd: not found") == HomeShellSetup.CompileOutcome.UNSUPPORTED
                && HomeShellSetup.classifyCompileOutput(23, "Success") == HomeShellSetup.CompileOutcome.UNSUPPORTED);

        // 9. Unauthenticated shell refuses to run compileSpeed
        HomeShellSetup unauth = new HomeShellSetup(cmd -> "Success", 0);
        check("unauthenticated_shell_refuses_compile",
                unauth.compileSpeed(28) == HomeShellSetup.CompileOutcome.FAILED);

        // 10. Invalid versionCode (<=0) never executes
        MemoryStore badVer = new MemoryStore();
        AtomicInteger badCalls = new AtomicInteger();
        check("invalid_version_code_skips",
                !AotCompiler.runOnce(badVer, 0, 28, () -> { badCalls.incrementAndGet(); return HomeShellSetup.CompileOutcome.COMPLETED; }, null)
                && !AotCompiler.runOnce(badVer, -1, 28, () -> { badCalls.incrementAndGet(); return HomeShellSetup.CompileOutcome.COMPLETED; }, null)
                && badCalls.get() == 0);

        System.out.println("OK " + passed + " AOT compiler checks");
    }
}
