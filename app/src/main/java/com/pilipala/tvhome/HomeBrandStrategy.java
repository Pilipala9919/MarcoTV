// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Pure brand + runtime-capability planner powering the rebuilt fullscreen Default Home setup page.
 *
 * <p>Inspired by Aerial / HaloTV's streamlined diagnostic-and-repair approach:
 * identifies the current TV brand and probed capabilities once, renders a live 4-step progress
 * checklist, and exposes a single advancing primary action instead of nested popup loops.
 * Never claims unverified zero-flash, Bluetooth repeat, or black-screen immunity guarantees.
 */
final class HomeBrandStrategy {
    enum Approach {
        NATIVE_FIRST,
        GUARD_FIRST,
        HYBRID_PROBE
    }

    enum StepStatus {
        DONE,
        ACTION,
        WARNING,
        PENDING
    }

    enum HeroAction {
        ENABLE_NATIVE_PICKER,
        REBIND_GUARD_LOCAL,
        OPEN_ACCESSIBILITY,
        RUN_AUTO_SETUP,
        TEST_HOME_NOW,
        RESUME_SETUP,
        RELEASE_STUCK_FILTER
    }

    static final class Step {
        final String title;
        final String detail;
        final StepStatus status;

        Step(String title, String detail, StepStatus status) {
            this.title = title;
            this.detail = detail;
            this.status = status;
        }
    }

    static final class Plan {
        final String brandFamily;
        final String deviceTag;
        final String approachBadge;
        final String overallStatusLabel;
        final StepStatus overallStatus;
        final Approach approach;
        final HeroAction heroAction;
        final String heroTitle;
        final String heroSubtitle;
        final String brandTipTitle;
        final String brandTipBody;
        final String modeNote;
        final Step[] steps;
        final boolean ready;
        final boolean serviceUnbound;
        final boolean canDirectRebindLocal;

        Plan(String brandFamily, String deviceTag, String approachBadge,
             String overallStatusLabel, StepStatus overallStatus, Approach approach,
             HeroAction heroAction, String heroTitle, String heroSubtitle,
             String brandTipTitle, String brandTipBody, String modeNote,
             Step[] steps, boolean ready, boolean serviceUnbound, boolean canDirectRebindLocal) {
            this.brandFamily = brandFamily;
            this.deviceTag = deviceTag;
            this.approachBadge = approachBadge;
            this.overallStatusLabel = overallStatusLabel;
            this.overallStatus = overallStatus;
            this.approach = approach;
            this.heroAction = heroAction;
            this.heroTitle = heroTitle;
            this.heroSubtitle = heroSubtitle;
            this.brandTipTitle = brandTipTitle;
            this.brandTipBody = brandTipBody;
            this.modeNote = modeNote;
            this.steps = steps;
            this.ready = ready;
            this.serviceUnbound = serviceUnbound;
            this.canDirectRebindLocal = canDirectRebindLocal;
        }
    }

    private HomeBrandStrategy() {}

    static Approach approachForBrand(String family, boolean restricted) {
        if (restricted) return Approach.GUARD_FIRST;
        if ("小米 / Redmi".equals(family) || "创维 / 酷开".equals(family)) {
            return Approach.GUARD_FIRST;
        }
        if ("索尼".equals(family) || "NVIDIA".equals(family) || "飞利浦".equals(family)) {
            return Approach.NATIVE_FIRST;
        }
        return Approach.HYBRID_PROBE;
    }

    static String approachBadge(Approach approach, boolean restricted, boolean hasPicker, boolean hasAccessibility) {
        if (restricted) return "受限兼容版 · 推荐桌面守护";
        if (hasPicker && approach != Approach.GUARD_FIRST) return "支持原生默认桌面 · 免调试";
        if (approach == Approach.GUARD_FIRST) return "固件锁定原厂桌面 · 推荐桌面守护";
        if (hasAccessibility) return "开放无障碍入口 · 推荐桌面守护";
        if (approach == Approach.NATIVE_FIRST) return "标准 Android TV · 优先原生桌面";
        return "按本机能力自动分流 · 优先原生/守护";
    }

    static Plan evaluate(String manufacturer, String brand, String model, String androidRelease, int sdkInt,
                         boolean restricted, boolean paused, boolean hasPicker, boolean hasAccessibility,
                         boolean nativeHomeOurs, String currentHomeComponent, boolean secureAuthorized,
                         boolean compatEnabled, boolean serviceEnabled, boolean serviceConnected,
                         HomeSetupPolicy.GuardMode guardMode, boolean bootHomeEnabled,
                         boolean homeVerified, boolean bootConfirmed, boolean bridgeConnected,
                         boolean bridgeVolumeReady, boolean keyFilterStuck) {
        return evaluate(manufacturer, brand, model, androidRelease, sdkInt,
                restricted, paused, hasPicker, hasAccessibility,
                nativeHomeOurs, currentHomeComponent, secureAuthorized,
                compatEnabled, serviceEnabled, serviceConnected,
                guardMode, bootHomeEnabled, homeVerified, bootConfirmed,
                bridgeConnected, bridgeVolumeReady, keyFilterStuck, false, false);
    }

    static Plan evaluate(String manufacturer, String brand, String model, String androidRelease, int sdkInt,
                         boolean restricted, boolean paused, boolean hasPicker, boolean hasAccessibility,
                         boolean nativeHomeOurs, String currentHomeComponent, boolean secureAuthorized,
                         boolean compatEnabled, boolean serviceEnabled, boolean serviceConnected,
                         HomeSetupPolicy.GuardMode guardMode, boolean bootHomeEnabled,
                         boolean homeVerified, boolean bootConfirmed, boolean bridgeConnected,
                         boolean bridgeVolumeReady, boolean keyFilterStuck,
                         boolean bridgeHomeGuardActive, boolean bridgeHomeGuardSupported) {
        return evaluate(manufacturer, brand, model, androidRelease, sdkInt,
                restricted, paused, hasPicker, hasAccessibility,
                nativeHomeOurs, currentHomeComponent, secureAuthorized,
                compatEnabled, serviceEnabled, serviceConnected,
                guardMode, bootHomeEnabled, homeVerified, bootConfirmed,
                bridgeConnected, bridgeVolumeReady, keyFilterStuck,
                bridgeHomeGuardActive, bridgeHomeGuardSupported, false);
    }

    static Plan evaluate(String manufacturer, String brand, String model, String androidRelease, int sdkInt,
                         boolean restricted, boolean paused, boolean hasPicker, boolean hasAccessibility,
                         boolean nativeHomeOurs, String currentHomeComponent, boolean secureAuthorized,
                         boolean compatEnabled, boolean serviceEnabled, boolean serviceConnected,
                         HomeSetupPolicy.GuardMode guardMode, boolean bootHomeEnabled,
                         boolean homeVerified, boolean bootConfirmed, boolean bridgeConnected,
                         boolean bridgeVolumeReady, boolean keyFilterStuck,
                         boolean bridgeHomeGuardActive, boolean bridgeHomeGuardSupported,
                         boolean accessibilityBroken) {
        boolean effectiveAccessibility = hasAccessibility && !accessibilityBroken;
        String family = HomeDeviceGuide.family(manufacturer, brand);
        String safeModel = (model == null || model.trim().isEmpty()) ? "Android TV" : model.trim();
        String safeRel = (androidRelease == null || androidRelease.trim().isEmpty()) ? String.valueOf(sdkInt) : androidRelease.trim();
        String deviceTag = family + " · " + safeModel + " · Android " + safeRel;
        Approach approach = approachForBrand(family, restricted);
        HomeSetupPolicy.GuardMode mode = guardMode == null ? HomeSetupPolicy.GuardMode.WINDOW_PULLBACK : guardMode;

        boolean nativeActive = !restricted && nativeHomeOurs;
        boolean accessibilityGuardActive = !paused && !nativeActive && compatEnabled && serviceEnabled && serviceConnected
                && mode != HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY;
        boolean shellGuardActive = !paused && !nativeActive && compatEnabled && bridgeHomeGuardActive
                && mode != HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY;
        boolean guardActive = accessibilityGuardActive || shellGuardActive;
        boolean nativeKeysOnly = !paused && !nativeActive && mode == HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY;
        boolean ready = !paused && (nativeActive || guardActive);
        boolean serviceUnbound = !paused && !nativeActive && !shellGuardActive
                && compatEnabled && serviceEnabled && !serviceConnected;
        // Only take the local-only (no-ADB) path when Shell Bridge Guard is already supported in-memory,
        // or when accessibility hasn't hit a dead unbound state on a secure-authorized non-picker TV.
        // If accessibility is stuck unbound and Shell Bridge Guard isn't running yet, route to RUN_AUTO_SETUP
        // so one click connects local 5555 ADB and immediately activates the Shell Bridge Home Guard!
        boolean canDirectRebindLocal = !paused && !nativeActive
                && (bridgeHomeGuardSupported
                        || (secureAuthorized && !serviceUnbound && (restricted || !hasPicker || approach == Approach.GUARD_FIRST)));

        // Step 1: Brand & capability identification
        String step1Detail;
        if (restricted) {
            step1Detail = family + "（受限兼容版），不申请系统默认桌面，自动匹配实时桌面守护";
        } else if (hasPicker && approach != Approach.GUARD_FIRST) {
            step1Detail = family + " 开放系统默认桌面入口，可直接切换为原生默认桌面";
        } else if (approach == Approach.GUARD_FIRST && !hasPicker) {
            step1Detail = family + " 锁定原厂桌面，自动匹配「任务桥实时守护 ＋ 开机自启」";
        } else if (effectiveAccessibility) {
            step1Detail = family + " 开放无障碍入口，支持无障碍或任务桥实时守护";
        } else if (accessibilityBroken) {
            step1Detail = family + " 系统无障碍设置页异常闪退，已自动切换为本机调试（5555）实时守护方案";
        } else {
            step1Detail = family + " 未开放默认桌面/无障碍直达入口，支持本机 5555 一键匹配最优方案";
        }
        Step step1 = new Step("1. 识别电视品牌与系统能力", step1Detail, StepStatus.DONE);

        // Step 2: Permission / channel readiness
        Step step2;
        if (nativeActive) {
            step2 = new Step("2. 授权与实时通道", "系统原生默认桌面已生效，无需后台守护或调试", StepStatus.DONE);
        } else if (shellGuardActive) {
            step2 = new Step("2. 授权与实时通道", "任务桥实时守护通道已连接（免无障碍、断电重启可静默自启）", StepStatus.DONE);
        } else if (bridgeHomeGuardSupported) {
            step2 = new Step("2. 授权与实时通道", "实时任务桥已就绪，点右侧主按钮即可立即激活守护", StepStatus.DONE);
        } else if (secureAuthorized && !serviceUnbound) {
            step2 = new Step("2. 授权与实时通道", "已具备系统设置权限，点右侧即可直接启用守护或升级任务桥", StepStatus.DONE);
        } else if (secureAuthorized && serviceUnbound) {
            step2 = new Step("2. 授权与实时通道", "系统辅助服务未绑定；点右侧自动通过本机 5555 启动实时任务桥接管（无需重启）", StepStatus.ACTION);
        } else if (hasPicker && !restricted && approach != Approach.GUARD_FIRST) {
            step2 = new Step("2. 授权与实时通道", "已检测到系统默认桌面选择器，无需开启 ADB 调试", StepStatus.DONE);
        } else if (effectiveAccessibility) {
            step2 = new Step("2. 授权与实时通道", "已检测到系统无障碍入口，打开 Marco TV 开关即可（无需 ADB）", StepStatus.ACTION);
        } else if (accessibilityBroken) {
            step2 = new Step("2. 授权与实时通道", "系统无障碍设置页异常闪退，已自动切至本机调试（5555）一键激活实时守护", StepStatus.ACTION);
        } else {
            step2 = new Step("2. 授权与实时通道", "需开启本机普通网络调试（5555），再点右侧一键完成授权与实时守护", StepStatus.ACTION);
        }

        // Step 3: Active takeover / guard binding
        Step step3;
        if (keyFilterStuck) {
            step3 = new Step("3. 默认桌面与守护状态", "系统未释放旧按键过滤位，请先点右侧释放 Marco 辅助服务", StepStatus.WARNING);
        } else if (paused) {
            step3 = new Step("3. 默认桌面与守护状态", "自动恢复守护已暂停（系统当前桌面保持不变）", StepStatus.WARNING);
        } else if (nativeActive) {
            step3 = new Step("3. 默认桌面与守护状态", "系统原生默认桌面已生效，已停止额外 Home 拦截", StepStatus.DONE);
        } else if (shellGuardActive && accessibilityGuardActive) {
            step3 = new Step("3. 默认桌面与守护状态", "双引擎守护运行中 · 任务桥实时直控 ＋ 辅助服务兜底", StepStatus.DONE);
        } else if (shellGuardActive) {
            step3 = new Step("3. 默认桌面与守护状态", "实时桌面守护已生效 · 任务桥直控 Home（音量和方向键交由系统处理）", StepStatus.DONE);
        } else if (accessibilityGuardActive) {
            String modeDesc = mode == HomeSetupPolicy.GuardMode.KEY_FILTER
                    ? (bridgeVolumeReady ? "快速 Home ＋ 任务桥（音量辅助已就绪）" : "快速 Home（无桥临时让渡模式）")
                    : "窗口回拉（兼容模式，音量和方向键交由系统处理）";
            step3 = new Step("3. 默认桌面与守护状态", "桌面守护已连接运行 · " + modeDesc, StepStatus.DONE);
        } else if (nativeKeysOnly) {
            step3 = new Step("3. 默认桌面与守护状态", "已选择原厂按键（不自动回拉，保留全部原厂按键手感）", StepStatus.DONE);
        } else if (serviceUnbound) {
            step3 = new Step("3. 默认桌面与守护状态", "本机辅助服务被系统挂起未绑定，点右侧一键启动任务桥即可立即生效", StepStatus.WARNING);
        } else {
            String currentShort = shortComponentName(currentHomeComponent);
            step3 = new Step("3. 默认桌面与守护状态", "尚未接管（当前原厂桌面：" + currentShort + "）", StepStatus.ACTION);
        }

        // Step 4: Boot autostart & Home key verification
        Step step4;
        if (paused || nativeKeysOnly) {
            step4 = new Step("4. 开机自启与 Home 实测", "当前未启用自动接管，按需恢复即可重新开启开机自启", StepStatus.PENDING);
        } else if (!ready) {
            step4 = new Step("4. 开机自启与 Home 实测", bootHomeEnabled ? "开机自启已勾选，点右侧一键激活实时守护后即可实测实体 Home" : "完成第 3 步后自动开启开机自启并进入 Home 实测", StepStatus.PENDING);
        } else if (homeVerified && bootConfirmed) {
            step4 = new Step("4. 开机自启与 Home 实测", "开机自启已开 · 实体 Home 与重启效果均已验证", StepStatus.DONE);
        } else if (homeVerified) {
            step4 = new Step("4. 开机自启与 Home 实测", "开机自启已开 · 实体 Home 已实测通过！", StepStatus.DONE);
        } else {
            step4 = new Step("4. 开机自启与 Home 实测", "开机自启已开 · 点右侧立即实测实体 Home 键返回效果", StepStatus.ACTION);
        }

        // Hero action: ONE clear advancing action that genuinely executes the best brand strategy
        HeroAction heroAction;
        String heroTitle;
        String heroSubtitle;
        if (keyFilterStuck) {
            heroAction = HeroAction.RELEASE_STUCK_FILTER;
            heroTitle = "立即释放异常按键过滤";
            heroSubtitle = "仅关闭 Marco 自身辅助服务以恢复原厂按键，不改动其他应用服务";
        } else if (paused) {
            heroAction = HeroAction.RESUME_SETUP;
            heroTitle = "一键恢复「" + family + "」推荐方案";
            heroSubtitle = "按当前电视型号自动恢复原生桌面或任务桥实时守护并开启开机自启";
        } else if (ready) {
            heroAction = HeroAction.TEST_HOME_NOW;
            heroTitle = homeVerified ? "再次测试实体 Home 键" : "立即测试实体 Home 键返回";
            heroSubtitle = "返回桌面后打开任意应用再按 Home 键，90 秒内自动记录实测结果";
        } else if (canDirectRebindLocal) {
            heroAction = HeroAction.REBIND_GUARD_LOCAL;
            heroTitle = bridgeHomeGuardSupported ? "立即激活任务桥实时守护" : "一键启用桌面守护与开机自启";
            heroSubtitle = bridgeHomeGuardSupported
                    ? "实时任务桥已就绪，点击立即生效（无需重启、保留原厂音量手感）"
                    : "已具备系统权限，在本页直接启用桌面守护与开机自启";
        } else if (!restricted && hasPicker && approach != Approach.GUARD_FIRST) {
            heroAction = HeroAction.ENABLE_NATIVE_PICKER;
            heroTitle = "一键设为系统原生默认桌面";
            heroSubtitle = "直接调起系统默认桌面选择页，选择 Marco TV 并设为「始终」即可";
        } else if (effectiveAccessibility && !serviceUnbound) {
            heroAction = HeroAction.OPEN_ACCESSIBILITY;
            heroTitle = "前往无障碍开启桌面守护";
            heroSubtitle = "无需 ADB 调试；在系统无障碍列表中打开 Marco TV，返回即自动完成";
        } else {
            heroAction = HeroAction.RUN_AUTO_SETUP;
            heroTitle = serviceUnbound
                    ? "一键启动实时任务桥守护（无需重启）"
                    : "一键匹配「" + family + "」方案并生效";
            heroSubtitle = serviceUnbound
                    ? "自动通过本机 5555 启动任务桥直控 Home 与防退回，绕过系统辅助服务挂起"
                    : "自动连接本机 5555：支持原生直设则设默认桌面，锁桌面则自动启动实时任务桥守护";
        }

        // Overall status badge
        String overallLabel;
        StepStatus overallStatus;
        if (keyFilterStuck) {
            overallLabel = "需释放按键过滤";
            overallStatus = StepStatus.WARNING;
        } else if (ready) {
            overallLabel = nativeActive ? "原生桌面已生效" : (shellGuardActive ? "实时守护运行中" : "桌面守护运行中");
            overallStatus = StepStatus.DONE;
        } else if (nativeKeysOnly) {
            overallLabel = "原厂按键模式";
            overallStatus = StepStatus.DONE;
        } else if (serviceUnbound) {
            overallLabel = "可一键启动任务桥";
            overallStatus = StepStatus.ACTION;
        } else if (paused) {
            overallLabel = "已暂停守护";
            overallStatus = StepStatus.WARNING;
        } else {
            overallLabel = "待完成配置";
            overallStatus = StepStatus.ACTION;
        }

        String modeNote;
        if (nativeActive) {
            modeNote = "当前由系统原生 HOME 直接生效，额外守护拦截已自动停止。";
        } else if (shellGuardActive && !accessibilityGuardActive) {
            modeNote = "当前由任务桥实时守护直控 Home 与防退回（无需无障碍、无需重启），音量和方向键交由系统处理。";
        } else if (mode == HomeSetupPolicy.GuardMode.KEY_FILTER) {
            modeNote = bridgeVolumeReady
                    ? "快速 Home ＋ 任务桥：直接拦截实体 Home，音量长按辅助已验证就绪。"
                    : "快速 Home（无桥）：直接拦截实体 Home；调音量请先点一下松手后再长按，或切回「窗口回拉」。";
        } else if (mode == HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY) {
            modeNote = "原厂按键：不拦截按键也不自动回拉，保留全部原厂遥控手感。";
        } else {
            modeNote = bridgeConnected
                    ? "窗口回拉：音量和方向键交由系统处理；任务桥已连接，可直控 Home 与开机/唤醒恢复。"
                    : "窗口回拉（无桥推荐）：音量和方向键交由系统处理，开机与返回自动拉回 Marco TV。";
        }

        return new Plan(
                family,
                deviceTag,
                approachBadge(approach, restricted, hasPicker, effectiveAccessibility),
                overallLabel,
                overallStatus,
                approach,
                heroAction,
                heroTitle,
                heroSubtitle,
                family + " 实操提示",
                HomeDeviceGuide.quickTip(manufacturer, brand, secureAuthorized, hasPicker, effectiveAccessibility),
                modeNote,
                new Step[]{step1, step2, step3, step4},
                ready,
                serviceUnbound,
                canDirectRebindLocal
        );
    }

    private static String shortComponentName(String component) {
        if (component == null || component.trim().isEmpty()) return "原厂桌面";
        String trimmed = component.trim();
        int slash = trimmed.indexOf('/');
        return slash > 0 ? trimmed.substring(0, slash) : trimmed;
    }
}
