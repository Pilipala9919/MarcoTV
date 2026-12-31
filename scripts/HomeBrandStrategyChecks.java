// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.ArrayList;
import java.util.List;

/** Pure offline checks for brand-aware Default Home setup strategy and Android 10+ HOME Role command probing. */
public final class HomeBrandStrategyChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) throws Exception {
        // 1. Expanded brand families & exact token matching
        check("brand_xiaomi", "小米 / Redmi".equals(HomeDeviceGuide.family("Xiaomi", "Redmi")));
        check("brand_tcl", "TCL / 雷鸟".equals(HomeDeviceGuide.family("TCL", "FFALCON")));
        check("brand_hisense", "海信 / Vidda".equals(HomeDeviceGuide.family("Hisense", "Vidda")));
        check("brand_skyworth", "创维 / 酷开".equals(HomeDeviceGuide.family("Skyworth", "Coocaa")));
        check("brand_changhong", "长虹 / CHiQ".equals(HomeDeviceGuide.family("ChangHong", "")));
        check("brand_dangbei", "当贝".equals(HomeDeviceGuide.family("Dangbei", "")));
        check("brand_xgimi", "极米".equals(HomeDeviceGuide.family("", "XGIMI")));
        check("brand_nvidia", "NVIDIA".equals(HomeDeviceGuide.family("NVIDIA", "")));
        check("brand_no_substring_injection", "其他品牌".equals(HomeDeviceGuide.family("xiaomi;id", "sony_evil")));

        // 2. Xiaomi locked OEM with WRITE_SECURE_SETTINGS & DEAD unbound service & old/missing bridge -> routes to RUN_AUTO_SETUP to launch Shell Bridge Guard (no reboot loop!)
        HomeBrandStrategy.Plan miDead = HomeBrandStrategy.evaluate(
                "Xiaomi", "Xiaomi", "MiTV-ASTP0", "9", 28,
                false, false, false, false, false, "com.mitv.tvhome/.MainActivityUserMode",
                true, true, true, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                true, false, false, true, false, false, false, false);
        check("xiaomi_dead_service_without_v4_bridge_routes_auto_setup_for_bridge_guard",
                miDead.approach == HomeBrandStrategy.Approach.GUARD_FIRST
                && !miDead.canDirectRebindLocal
                && miDead.serviceUnbound
                && miDead.heroAction == HomeBrandStrategy.HeroAction.RUN_AUTO_SETUP
                && miDead.steps.length == 4
                && miDead.steps[1].status == HomeBrandStrategy.StepStatus.ACTION
                && miDead.steps[2].status == HomeBrandStrategy.StepStatus.WARNING);

        // 2b. Xiaomi with v4 Shell Bridge already ready (not yet active) -> instant local activation (zero ADB!)
        HomeBrandStrategy.Plan miBridgeReady = HomeBrandStrategy.evaluate(
                "Xiaomi", "Xiaomi", "MiTV-ASTP0", "9", 28,
                false, false, false, false, false, "com.mitv.tvhome/.MainActivityUserMode",
                true, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                true, false, false, true, false, false, false, true);
        check("xiaomi_v4_bridge_ready_activates_locally",
                miBridgeReady.canDirectRebindLocal
                && miBridgeReady.heroAction == HomeBrandStrategy.HeroAction.REBIND_GUARD_LOCAL);

        // 2c. Xiaomi with Shell Bridge Home Guard ACTIVE (even while Accessibility serviceConnected=false!) -> READY & ALL GREEN!
        HomeBrandStrategy.Plan miBridgeActive = HomeBrandStrategy.evaluate(
                "Xiaomi", "Xiaomi", "MiTV-ASTP0", "9", 28,
                false, false, false, false, false, "com.mitv.tvhome/.MainActivityUserMode",
                true, true, true, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                true, false, false, true, false, false, true, true);
        check("xiaomi_bridge_home_guard_active_is_ready_even_when_accessibility_dead",
                miBridgeActive.ready
                && !miBridgeActive.serviceUnbound
                && miBridgeActive.overallStatus == HomeBrandStrategy.StepStatus.DONE
                && "实时守护运行中".equals(miBridgeActive.overallStatusLabel)
                && miBridgeActive.steps[1].status == HomeBrandStrategy.StepStatus.DONE
                && miBridgeActive.steps[2].status == HomeBrandStrategy.StepStatus.DONE
                && miBridgeActive.heroAction == HomeBrandStrategy.HeroAction.TEST_HOME_NOW);

        // 3. Fresh Xiaomi without permission or picker/accessibility -> inline 5555 auto setup + Xiaomi ADB tip
        HomeBrandStrategy.Plan miFresh = HomeBrandStrategy.evaluate(
                "Xiaomi", "Redmi", "MiTV-ASTP0", "9", 28,
                false, false, false, false, false, "com.mitv.tvhome/.MainActivityUserMode",
                false, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                false, false, false, false, false, false);
        check("xiaomi_fresh_routes_inline_auto_setup_with_brand_tip",
                miFresh.heroAction == HomeBrandStrategy.HeroAction.RUN_AUTO_SETUP
                && miFresh.brandTipBody.contains("账号与安全")
                && miFresh.steps[1].status == HomeBrandStrategy.StepStatus.ACTION);

        // 4. Sony / Android TV with system picker -> direct native picker (zero ADB!)
        HomeBrandStrategy.Plan sonyPicker = HomeBrandStrategy.evaluate(
                "Sony", "Sony", "BRAVIA 4K", "11", 30,
                false, false, true, true, false, "com.google.android.tvlauncher/.MainActivity",
                false, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                false, false, false, false, false, false);
        check("sony_picker_routes_direct_native_picker",
                sonyPicker.approach == HomeBrandStrategy.Approach.NATIVE_FIRST
                && sonyPicker.heroAction == HomeBrandStrategy.HeroAction.ENABLE_NATIVE_PICKER
                && sonyPicker.brandTipBody.contains("始终"));

        // 5. Huawei with Accessibility entry -> direct accessibility guard (zero ADB!)
        HomeBrandStrategy.Plan huaweiAcc = HomeBrandStrategy.evaluate(
                "HUAWEI", "HONOR", "HD65DESA", "9", 28,
                false, false, false, true, false, "com.huawei.home/.Home",
                false, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                false, false, false, false, false, false);
        check("huawei_accessibility_routes_direct_accessibility",
                huaweiAcc.heroAction == HomeBrandStrategy.HeroAction.OPEN_ACCESSIBILITY);

        // 5b. Xiaomi HyperOS 3 (MiTV-MFTR0 / Android 14) & cross-brand fallback when accessibility crashes
        HomeBrandStrategy.Plan miHyperBefore = HomeBrandStrategy.evaluate(
                "Xiaomi", "Xiaomi", "MiTV-MFTR0", "14", 34,
                false, false, false, true, false, "com.mitv.tvhome/.MainActivity",
                false, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                false, false, false, false, false, false, false, false, false);
        check("xiaomi_hyperos3_with_unbroken_acc_initially_offers_accessibility",
                miHyperBefore.heroAction == HomeBrandStrategy.HeroAction.OPEN_ACCESSIBILITY);

        HomeBrandStrategy.Plan miHyperTripped = HomeBrandStrategy.evaluate(
                "Xiaomi", "Xiaomi", "MiTV-MFTR0", "14", 34,
                false, false, false, false, false, "com.mitv.tvhome/.MainActivity",
                false, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                false, false, false, false, false, false, false, false, true);
        check("xiaomi_hyperos3_after_acc_circuit_breaker_switches_to_auto_setup",
                miHyperTripped.heroAction == HomeBrandStrategy.HeroAction.RUN_AUTO_SETUP
                && miHyperTripped.steps[1].detail.contains("5555")
                && miHyperTripped.steps[1].detail.contains("闪退"));

        HomeBrandStrategy.Plan hisenseBrokenEvenIfStaticTrue = HomeBrandStrategy.evaluate(
                "Hisense", "Vidda", "Vidda65", "14", 34,
                false, false, false, true, false, "com.hisense.home/.Home",
                false, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                false, false, false, false, false, false, false, false, true);
        check("cross_brand_broken_acc_never_routes_open_accessibility",
                hisenseBrokenEvenIfStaticTrue.heroAction == HomeBrandStrategy.HeroAction.RUN_AUTO_SETUP);

        // 6. Ready guard -> Hero action advances straight to entity Home key test
        HomeBrandStrategy.Plan readyGuard = HomeBrandStrategy.evaluate(
                "Xiaomi", "Xiaomi", "MiTV-ASTP0", "9", 28,
                false, false, false, false, false, "com.mitv.tvhome/.MainActivityUserMode",
                true, true, true, true, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                true, false, false, false, false, false);
        check("ready_guard_advances_to_home_test",
                readyGuard.ready
                && readyGuard.overallStatus == HomeBrandStrategy.StepStatus.DONE
                && readyGuard.heroAction == HomeBrandStrategy.HeroAction.TEST_HOME_NOW
                && readyGuard.steps[2].status == HomeBrandStrategy.StepStatus.DONE);

        // 7. Paused state -> Resume hero action; Stuck key filter -> Release hero action
        HomeBrandStrategy.Plan pausedPlan = HomeBrandStrategy.evaluate(
                "TCL", "TCL", "Q10G", "11", 30,
                false, true, false, true, false, "com.tcl.home/.Home",
                false, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                false, false, false, false, false, false);
        check("paused_plan_offers_resume", pausedPlan.heroAction == HomeBrandStrategy.HeroAction.RESUME_SETUP);

        HomeBrandStrategy.Plan stuckPlan = HomeBrandStrategy.evaluate(
                "Xiaomi", "Xiaomi", "MiTV-ASTP0", "9", 28,
                false, false, false, false, false, "com.mitv.tvhome/.MainActivityUserMode",
                true, true, true, true, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                true, false, false, false, false, true);
        check("stuck_key_filter_prioritizes_release",
                stuckPlan.heroAction == HomeBrandStrategy.HeroAction.RELEASE_STUCK_FILTER
                && stuckPlan.overallStatus == HomeBrandStrategy.StepStatus.WARNING);

        // 8. Restricted edition never offers native picker
        HomeBrandStrategy.Plan restrictedPlan = HomeBrandStrategy.evaluate(
                "Sony", "Sony", "BRAVIA", "12", 31,
                true, false, true, true, false, "com.google.android.tvlauncher/.MainActivity",
                false, false, false, false, HomeSetupPolicy.GuardMode.WINDOW_PULLBACK,
                false, false, false, false, false, false);
        check("restricted_never_offers_native_picker",
                restrictedPlan.approach == HomeBrandStrategy.Approach.GUARD_FIRST
                && restrictedPlan.heroAction == HomeBrandStrategy.HeroAction.OPEN_ACCESSIBILITY);

        // 9. HomeShellSetup Android 10+ cmd role add-role-holder support (Aerial / HaloTV method)
        check("role_help_detected", HomeShellSetup.supportsRoleAddHolder("Role manager commands:\n  add-role-holder [--user USER_ID] ROLE PACKAGE"));
        check("role_help_absent_rejected", !HomeShellSetup.supportsRoleAddHolder("Unknown command: role"));
        check("package_from_component_valid", "com.pilipala.tvhome".equals(HomeShellSetup.packageFromComponent("com.pilipala.tvhome/.HomeActivity")));
        check("package_from_component_rejects_bad", "".equals(HomeShellSetup.packageFromComponent("bad;rm -rf /")));

        List<String> ran = new ArrayList<>();
        HomeShellSetup shell = new HomeShellSetup(cmd -> {
            ran.add(cmd);
            if ("id -u".equals(cmd)) return "2000";
            if ("cmd role help".equals(cmd)) return "  add-role-holder [--user USER_ID] ROLE PACKAGE";
            if ("cmd package help".equals(cmd)) return "  set-home-activity [--user USER_ID] TARGET";
            return "";
        }, 0);
        shell.authenticate();
        boolean issued = shell.selectHome("com.pilipala.tvhome/.HomeActivity");
        check("select_home_issues_role_and_set_home_activity",
                issued
                && ran.contains("cmd role add-role-holder --user 0 android.app.role.HOME 'com.pilipala.tvhome'")
                && ran.contains("cmd package set-home-activity --user 0 'com.pilipala.tvhome/.HomeActivity'"));

        // Role-only firmware (no set-home-activity) still succeeds via cmd role
        List<String> roleOnlyRan = new ArrayList<>();
        HomeShellSetup roleOnly = new HomeShellSetup(cmd -> {
            roleOnlyRan.add(cmd);
            if ("id -u".equals(cmd)) return "2000";
            if ("cmd role help".equals(cmd)) return "  add-role-holder [--user USER_ID] ROLE PACKAGE";
            return "";
        }, 10);
        roleOnly.authenticate();
        boolean roleIssued = roleOnly.selectHome("com.pilipala.tvhome/.HomeActivity");
        check("select_home_works_on_role_only_android14",
                roleIssued && roleOnlyRan.contains("cmd role add-role-holder --user 10 android.app.role.HOME 'com.pilipala.tvhome'"));

        System.out.println("OK " + passed + " home brand strategy & cmd-role checks");
    }
}
