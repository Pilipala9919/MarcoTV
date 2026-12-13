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
        String family = HomeDeviceGuide.family(manufacturer, brand);
        String safeModel = (model == null || model.trim().isEmpty()) ? "Android TV" : model.trim();
        String safeRel = (androidRelease == null || androidRelease.trim().isEmpty()) ? String.valueOf(sdkInt) : androidRelease.trim();
        String deviceTag = family + " · " + safeModel + " · Android " + safeRel;
        Approach approach = approachForBrand(family, restricted);
        HomeSetupPolicy.GuardMode mode = guardMode == null ? HomeSetupPolicy.GuardMode.WINDOW_PULLBACK : guardMode;

        boolean nativeActive = !restricted && nativeHomeOurs;
        boolean guardActive = !paused && !nativeActive && compatEnabled && serviceEnabled && serviceConnected
                && mode != HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY;
        boolean nativeKeysOnly = !paused && !nativeActive && mode == HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY;
        boolean ready = !paused && (nativeActive || guardActive);
        boolean serviceUnbound = !paused && !nativeActive && compatEnabled && serviceEnabled && !serviceConnected;
        boolean canDirectRebindLocal = !paused && !nativeActive && secureAuthorized
                && (restricted || !hasPicker || approach == Approach.GUARD_FIRST || serviceUnbound);

        // Step 1: Brand & capability identification
        String step1Detail;
        if (restricted) {
            step1Detail = family + "（受限兼容版），不申请系统默认桌面，自动走桌面守护路线";
        } else if (hasPicker && approach != Approach.GUARD_FIRST) {
            step1Detail = family + " 开放系统默认桌面入口，可直接切换为原生默认桌面";
        } else if (approach == Approach.GUARD_FIRST && !hasPicker) {
            step1Detail = family + " 系统锁定原厂桌面，自动匹配「桌面守护 + 开机自启」";
        } else if (hasAccessibility) {
            step1Detail = family + " 开放无障碍入口，可直接启用「桌面守护 + 开机自启」";
        } else {
            step1Detail = family + " 未开放默认桌面/无障碍直达入口，支持本机 5555 自动授权";
        }
        Step step1 = new Step("1. 识别电视品牌与系统能力", step1Detail, StepStatus.DONE);

        // Step 2: Permission / channel readiness
        Step step2;
        if (nativeActive) {
            step2 = new Step("2. 授权与设置通道", "系统原生默认桌面已授权生效，无需额外调试", StepStatus.DONE);
        } else if (secureAuthorized) {
            step2 = new Step("2. 授权与设置通道", "已具备系统设置权限，免连电脑可直接启用与重绑守护", StepStatus.DONE);
        } else if (hasPicker && !restricted && approach != Approach.GUARD_FIRST) {
            step2 = new Step("2. 授权与设置通道", "已检测到系统默认桌面选择器，无需开启 ADB 调试", StepStatus.DONE);
        } else if (hasAccessibility) {
            step2 = new Step("2. 授权与设置通道", "已检测到系统无障碍入口，打开 Marco TV 开关即可（无需 ADB）", StepStatus.ACTION);
        } else {
            step2 = new Step("2. 授权与设置通道", "需在本机开启普通网络调试（5555 端口），再一键自动授权", StepStatus.ACTION);
        }

        // Step 3: Active takeover / guard binding
        Step step3;
        if (keyFilterStuck) {
            step3 = new Step("3. 默认桌面与守护状态", "系统未释放旧按键过滤位，请先点右侧释放 Marco 辅助服务", StepStatus.WARNING);
        } else if (paused) {
            step3 = new Step("3. 默认桌面与守护状态", "自动恢复守护已暂停（系统当前桌面保持不变）", StepStatus.WARNING);
        } else if (nativeActive) {
            step3 = new Step("3. 默认桌面与守护状态", "系统默认桌面已生效，已停止额外 Home 拦截", StepStatus.DONE);
        } else if (guardActive) {
            String modeDesc = mode == HomeSetupPolicy.GuardMode.KEY_FILTER
                    ? (bridgeVolumeReady ? "快速 Home ＋ 任务桥（音量辅助已就绪）" : "快速 Home（无桥临时让渡模式）")
                    : "窗口回拉（兼容模式，音量和方向键交由系统处理）";
            step3 = new Step("3. 默认桌面与守护状态", "桌面守护已连接运行 · " + modeDesc, StepStatus.DONE);
        } else if (nativeKeysOnly) {
            step3 = new Step("3. 默认桌面与守护状态", "已选择原厂按键（不自动回拉，保留全部原厂按键手感）", StepStatus.DONE);
        } else if (serviceUnbound) {
            step3 = new Step("3. 默认桌面与守护状态", "系统已写入允许列表但尚未绑定连接（点右侧一键重绑；小米覆盖安装后若仍未连可重启一次）", StepStatus.WARNING);
        } else {
            String currentShort = shortComponentName(currentHomeComponent);
            step3 = new Step("3. 默认桌面与守护状态", "尚未接管（当前原厂桌面：" + currentShort + "）", StepStatus.ACTION);
        }

        // Step 4: Boot autostart & Home key verification
        Step step4;
        if (paused || nativeKeysOnly) {
            step4 = new Step("4. 开机自启与 Home 实测", "当前未启用自动接管，按需恢复即可重新开启开机自启", StepStatus.PENDING);
        } else if (!ready) {
            step4 = new Step("4. 开机自启与 Home 实测", bootHomeEnabled ? "开机自启已勾选，等待第 3 步生效后实测实体 Home 与重启" : "完成第 3 步后自动开启开机自启并进入 Home 验证", StepStatus.PENDING);
        } else if (homeVerified && bootConfirmed) {
            step4 = new Step("4. 开机自启与 Home 实测", "开机自启已开 · 实体 Home 与重启效果均已验证", StepStatus.DONE);
        } else if (homeVerified) {
            step4 = new Step("4. 开机自启与 Home 实测", "开机自启已开 · 实体 Home 已通过，方便时重启电视确认开机进入", StepStatus.DONE);
        } else {
            step4 = new Step("4. 开机自启与 Home 实测", "开机自启已开 · 请点右侧测试实体 Home 键返回效果", StepStatus.ACTION);
        }

        // Hero action: ONE clear advancing action, zero spinning popups
        HeroAction heroAction;
        String heroTitle;
        String heroSubtitle;
        if (keyFilterStuck) {
            heroAction = HeroAction.RELEASE_STUCK_FILTER;
            heroTitle = "立即释放异常按键过滤";
            heroSubtitle = "仅关闭 Marco 自身辅助服务以恢复原厂按键，不改动其他应用服务";
        } else if (paused) {
            heroAction = HeroAction.RESUME_SETUP;
            heroTitle = "恢复推荐桌面守护与开机自启";
            heroSubtitle = "按当前设备能力立即恢复，无需重新翻找菜单";
        } else if (ready) {
            heroAction = HeroAction.TEST_HOME_NOW;
            heroTitle = homeVerified ? "再次测试实体 Home 键" : "立即测试实体 Home 键返回";
            heroSubtitle = "返回桌面后打开任意应用再按 Home 键，90 秒内自动记录实测结果";
        } else if (canDirectRebindLocal) {
            heroAction = HeroAction.REBIND_GUARD_LOCAL;
            heroTitle = serviceUnbound ? "一键重绑并激活桌面守护" : "一键启用桌面守护与开机自启";
            heroSubtitle = "已具备系统权限，免连调试直接在本页完成重绑、守护启用与开机自启";
        } else if (!restricted && hasPicker && approach != Approach.GUARD_FIRST) {
            heroAction = HeroAction.ENABLE_NATIVE_PICKER;
            heroTitle = "一键设为系统默认桌面";
            heroSubtitle = "直接调起系统默认桌面选择页，选择 Marco TV 并设为「始终」即可";
        } else if (hasAccessibility) {
            heroAction = HeroAction.OPEN_ACCESSIBILITY;
            heroTitle = "前往无障碍开启桌面守护";
            heroSubtitle = "无需 ADB 调试；在系统无障碍列表中打开 Marco TV，返回即自动完成";
        } else {
            heroAction = HeroAction.RUN_AUTO_SETUP;
            heroTitle = "一键自动配置默认启动";
            heroSubtitle = "在本页实时连接本机 5555 调试，自动授权并配置默认桌面 / 守护与开机自启";
        }

        // Overall status badge
        String overallLabel;
        StepStatus overallStatus;
        if (keyFilterStuck) {
            overallLabel = "需释放按键过滤";
            overallStatus = StepStatus.WARNING;
        } else if (ready) {
            overallLabel = nativeActive ? "原生桌面已生效" : "桌面守护运行中";
            overallStatus = StepStatus.DONE;
        } else if (serviceUnbound) {
            overallLabel = "待绑定连接";
            overallStatus = StepStatus.WARNING;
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
        } else if (mode == HomeSetupPolicy.GuardMode.KEY_FILTER) {
            modeNote = bridgeVolumeReady
                    ? "快速 Home ＋ 任务桥：直接拦截实体 Home，音量长按辅助已验证就绪。"
                    : "快速 Home（无桥）：直接拦截实体 Home；调音量请先点一下松手后再长按，或切回「窗口回拉」。";
        } else if (mode == HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY) {
            modeNote = "原厂按键：不拦截按键也不自动回拉，保留全部原厂遥控手感。";
        } else {
            modeNote = bridgeConnected
                    ? "窗口回拉：音量和方向键交由系统处理；任务桥已连接，也可切换「快速 Home」验证直接拦截。"
                    : "窗口回拉（无桥推荐）：音量和方向键交由系统处理，开机与返回自动拉回 Marco TV。";
        }

        return new Plan(
                family,
                deviceTag,
                approachBadge(approach, restricted, hasPicker, hasAccessibility),
                overallLabel,
                overallStatus,
                approach,
                heroAction,
                heroTitle,
                heroSubtitle,
                family + " 实操提示",
                HomeDeviceGuide.quickTip(manufacturer, brand, secureAuthorized, hasPicker, hasAccessibility),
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
