// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Fullscreen frosted-glass brand-driven Default Home & Boot Autostart setup dashboard.
 *
 * <p>Replaces the old nested popup maze with a single two-column tvOS/Aerial/Halo-inspired
 * progression screen:
 * <ul>
 *   <li>Left column: live 4-step capability/permission/guard/verification checklist + concise
 *       brand-specific shortcut tip.</li>
 *   <li>Right column: single advancing Hero CTA with inline real-time progress banner, direct
 *       2x2 takeover mode pills, and 2x2 direct tool shortcuts.</li>
 * </ul>
 */
final class DefaultHomeSetupView extends FrameLayout implements DefaultHomePanel.DashboardSurface {
    private static final int GLASS_RADIUS_PX = 44;

    private final MainActivity host;
    private final DefaultHomePanel panel;
    private final float unit;
    private final StabilityGuards.BackdropVersionTracker backdropTracker = new StabilityGuards.BackdropVersionTracker();

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF imageRect = new RectF();
    private final RectF glassRect = new RectF();
    private final Path glassMask = new Path();
    private LinearGradient glassGlaze;

    private final LinearLayout glassSheet;
    private final TextView deviceBadgeView;
    private final TextView overallBadgeView;
    private final TextView approachBadgeView;

    private final TextView[] stepBadgeViews = new TextView[4];
    private final TextView[] stepTitleViews = new TextView[4];
    private final TextView[] stepDetailViews = new TextView[4];

    private final TextView brandTipTitleView;
    private final TextView brandTipBodyView;

    private final LinearLayout heroCard;
    private final TextView heroTitleView;
    private final TextView heroSubtitleView;

    private final LinearLayout progressBanner;
    private final TextView progressTextView;

    private final TextView[] modeButtons = new TextView[4];
    private final TextView modeNoteView;
    private final TextView[] toolButtons = new TextView[4];

    private final TextView footerRightView;

    private boolean runningInline;
    private boolean hasInlineBanner;
    private HomeBrandStrategy.StepStatus inlineBannerStatus = HomeBrandStrategy.StepStatus.ACTION;
    private String inlineBannerMessage = "";
    private int activeModeIndex = 1;

    private int px(float v) {
        return Math.max(1, Math.round(v * unit));
    }

    private int px0(float v) {
        return Math.round(v * unit);
    }

    DefaultHomeSetupView(MainActivity host, DefaultHomePanel panel) {
        super(host);
        this.host = host;
        this.panel = panel;
        DisplayMetrics dm = host.getResources().getDisplayMetrics();
        this.unit = Math.min(dm.widthPixels / 1920f, dm.heightPixels / 1080f);

        setWillNotDraw(false);
        setClipChildren(false);
        setClipToPadding(false);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        setPadding(px(74), px(40), px(74), px(34));

        glassSheet = new LinearLayout(host);
        glassSheet.setOrientation(LinearLayout.VERTICAL);
        glassSheet.setClipChildren(false);
        glassSheet.setClipToPadding(false);
        glassSheet.setPadding(px(44), px(34), px(44), px(28));
        addView(glassSheet, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ── Header Row ──────────────────────────────────────────────────────────
        LinearLayout header = new LinearLayout(host);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout titleBox = new LinearLayout(host);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = makeText("桌面启用与开机自启", 42, DesignTokens.TEXT_WHITE, true);
        title.setShadowLayer(px(5), 0, px(2), DesignTokens.DRAWER_TITLE_SHADOW);
        TextView sub = makeText("按当前电视自动匹配方案，在本页一步推进生效", 20, DesignTokens.TEXT_PRIMARY_SOFT, false);
        sub.setShadowLayer(px(3), 0, px(1), DesignTokens.DRAWER_HELP_SHADOW);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = px(4);
        titleBox.addView(title);
        titleBox.addView(sub, subLp);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        deviceBadgeView = makeBadgeText(19, DesignTokens.TEXT_PRIMARY_SOFT);
        deviceBadgeView.setBackground(pillBg(DesignTokens.GLASS_PILL_LIGHT, DesignTokens.GLASS_STROKE, px(18)));
        LinearLayout.LayoutParams devLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        devLp.rightMargin = px(12);
        header.addView(deviceBadgeView, devLp);

        overallBadgeView = makeBadgeText(19, DesignTokens.TEXT_WHITE);
        header.addView(overallBadgeView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = px(24);
        glassSheet.addView(header, headerLp);

        // ── Main Two-Column Content ─────────────────────────────────────────────
        LinearLayout columns = new LinearLayout(host);
        columns.setOrientation(LinearLayout.HORIZONTAL);
        columns.setClipChildren(false);
        columns.setClipToPadding(false);
        glassSheet.addView(columns, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Left Column: Live 4-step checklist + brand tip card
        LinearLayout leftCol = new LinearLayout(host);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.setPadding(px(28), px(24), px(28), px(24));
        leftCol.setBackground(pillBg(DesignTokens.GLASS_PANEL_FILL, DesignTokens.GLASS_PANEL_STROKE, px(28)));
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.47f);
        leftLp.rightMargin = px(28);
        columns.addView(leftCol, leftLp);

        LinearLayout leftHead = new LinearLayout(host);
        leftHead.setOrientation(LinearLayout.HORIZONTAL);
        leftHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView leftTitle = makeText("配置进度与状态", 24, DesignTokens.TEXT_WHITE, true);
        leftHead.addView(leftTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        approachBadgeView = makeBadgeText(17, DesignTokens.ACCENT_BADGE_FG);
        approachBadgeView.setBackground(pillBg(DesignTokens.ACCENT_BADGE_BG, DesignTokens.ACCENT_BADGE_STROKE, px(14)));
        leftHead.addView(approachBadgeView);
        LinearLayout.LayoutParams leftHeadLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        leftHeadLp.bottomMargin = px(18);
        leftCol.addView(leftHead, leftHeadLp);

        LinearLayout stepsHost = new LinearLayout(host);
        stepsHost.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < 4; i++) {
            LinearLayout row = new LinearLayout(host);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);

            TextView dot = makeText(String.valueOf(i + 1), 19, DesignTokens.TEXT_WHITE, true);
            dot.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(px(36), px(36));
            dotLp.rightMargin = px(16);
            dotLp.topMargin = px(2);
            row.addView(dot, dotLp);
            stepBadgeViews[i] = dot;

            LinearLayout txt = new LinearLayout(host);
            txt.setOrientation(LinearLayout.VERTICAL);
            TextView st = makeText("", 22, DesignTokens.TEXT_PRIMARY, true);
            TextView sd = makeText("", 18, DesignTokens.TEXT_SECONDARY, false);
            sd.setMaxLines(2);
            sd.setEllipsize(TextUtils.TruncateAt.END);
            sd.setLineSpacing(px(3), 1.0f);
            LinearLayout.LayoutParams sdLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sdLp.topMargin = px(4);
            txt.addView(st);
            txt.addView(sd, sdLp);
            row.addView(txt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            stepTitleViews[i] = st;
            stepDetailViews[i] = sd;

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rowLp.topMargin = px(18);
            stepsHost.addView(row, rowLp);
        }
        leftCol.addView(stepsHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Brand shortcut tip callout pinned cleanly at bottom of left column
        LinearLayout tipBox = new LinearLayout(host);
        tipBox.setOrientation(LinearLayout.VERTICAL);
        tipBox.setPadding(px(20), px(16), px(20), px(16));
        tipBox.setBackground(pillBg(DesignTokens.ACCENT_BADGE_BG, DesignTokens.ACCENT_BADGE_STROKE, px(18)));
        brandTipTitleView = makeText("", 19, DesignTokens.ACCENT_LILAC, true);
        brandTipBodyView = makeText("", 18, DesignTokens.TEXT_PRIMARY_SOFT, false);
        brandTipBodyView.setMaxLines(3);
        brandTipBodyView.setEllipsize(TextUtils.TruncateAt.END);
        brandTipBodyView.setLineSpacing(px(4), 1.0f);
        LinearLayout.LayoutParams tipBodyLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tipBodyLp.topMargin = px(6);
        tipBox.addView(brandTipTitleView);
        tipBox.addView(brandTipBodyView, tipBodyLp);
        LinearLayout.LayoutParams tipBoxLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tipBoxLp.topMargin = px(14);
        leftCol.addView(tipBox, tipBoxLp);

        // Right Column: Hero primary action + live inline banner + 2x2 mode grid + 2x2 direct tools
        LinearLayout rightCol = new LinearLayout(host);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        rightCol.setClipChildren(false);
        rightCol.setClipToPadding(false);
        columns.addView(rightCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0.53f));

        // 1. Hero Primary CTA
        heroCard = new LinearLayout(host);
        heroCard.setId(View.generateViewId());
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setFocusable(true);
        heroCard.setFocusableInTouchMode(true);
        heroCard.setClickable(true);
        heroCard.setPadding(px(28), px(22), px(28), px(22));
        heroTitleView = makeText("", 28, DesignTokens.TEXT_WHITE, true);
        heroSubtitleView = makeText("", 19, DesignTokens.TEXT_PRIMARY_SOFT, false);
        heroSubtitleView.setMaxLines(2);
        heroSubtitleView.setEllipsize(TextUtils.TruncateAt.END);
        heroSubtitleView.setLineSpacing(px(3), 1.0f);
        LinearLayout.LayoutParams hSubLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hSubLp.topMargin = px(6);
        heroCard.addView(heroTitleView);
        heroCard.addView(heroSubtitleView, hSubLp);
        heroCard.setOnFocusChangeListener((v, hasFocus) -> styleHero(hasFocus));
        heroCard.setOnClickListener(v -> {
            if (runningInline) panel.cancelInlineOperation();
            else panel.executeHeroInline();
        });
        styleHero(false);
        rightCol.addView(heroCard, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Inline Live Progress / Feedback Banner (appears directly beneath Hero CTA, zero popups)
        progressBanner = new LinearLayout(host);
        progressBanner.setOrientation(LinearLayout.HORIZONTAL);
        progressBanner.setGravity(Gravity.CENTER_VERTICAL);
        progressBanner.setPadding(px(20), px(12), px(20), px(12));
        progressBanner.setVisibility(GONE);
        progressTextView = makeText("", 19, DesignTokens.TEXT_PRIMARY, false);
        progressTextView.setMaxLines(2);
        progressTextView.setEllipsize(TextUtils.TruncateAt.END);
        progressTextView.setLineSpacing(px(3), 1.0f);
        progressBanner.addView(progressTextView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams progLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        progLp.topMargin = px(12);
        rightCol.addView(progressBanner, progLp);

        // 2. Mode Switcher (2x2)
        TextView modeSection = makeText("接管模式（单击即时切换）", 19, DesignTokens.TEXT_PRIMARY_SOFT, true);
        modeSection.setShadowLayer(px(3), 0, px(1), DesignTokens.DRAWER_HELP_SHADOW);
        LinearLayout.LayoutParams modeSecLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        modeSecLp.topMargin = px(20);
        modeSecLp.bottomMargin = px(10);
        rightCol.addView(modeSection, modeSecLp);

        LinearLayout modeRow1 = makeButtonRow(px(12));
        LinearLayout modeRow2 = makeButtonRow(px(12));
        String[] defaultModeLabels = {"系统默认桌面", "窗口回拉（推荐）", "快速 Home", "原厂按键"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView btn = makeActionPill(defaultModeLabels[i], 21, px(64));
            btn.setOnFocusChangeListener((v, hasFocus) -> styleModeButton(idx, hasFocus));
            btn.setOnClickListener(v -> panel.selectModeInline(idx));
            modeButtons[i] = btn;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(64), 1f);
            if (i % 2 == 0) lp.rightMargin = px(12);
            (i < 2 ? modeRow1 : modeRow2).addView(btn, lp);
        }
        rightCol.addView(modeRow1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams mRow2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mRow2Lp.topMargin = px(12);
        rightCol.addView(modeRow2, mRow2Lp);

        modeNoteView = makeText("", 18, DesignTokens.TEXT_PRIMARY_SOFT, false);
        modeNoteView.setShadowLayer(px(3), 0, px(1), DesignTokens.DRAWER_HELP_SHADOW);
        modeNoteView.setMaxLines(2);
        modeNoteView.setEllipsize(TextUtils.TruncateAt.END);
        modeNoteView.setLineSpacing(px(3), 1.0f);
        LinearLayout.LayoutParams mnLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mnLp.topMargin = px(10);
        rightCol.addView(modeNoteView, mnLp);

        // 3. Direct Tools (2x2)
        TextView toolSection = makeText("快捷工具", 19, DesignTokens.TEXT_PRIMARY_SOFT, true);
        toolSection.setShadowLayer(px(3), 0, px(1), DesignTokens.DRAWER_HELP_SHADOW);
        LinearLayout.LayoutParams toolSecLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toolSecLp.topMargin = px(20);
        toolSecLp.bottomMargin = px(10);
        rightCol.addView(toolSection, toolSecLp);

        LinearLayout toolRow1 = makeButtonRow(px(12));
        LinearLayout toolRow2 = makeButtonRow(px(12));
        String[] toolLabels = {"去开调试 / 系统设置", "验证 Home / 重启状态", "手机扫码查看向导", "恢复原厂 / 更多选项"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView btn = makeActionPill(toolLabels[i], 20, px(60));
            btn.setOnFocusChangeListener((v, hasFocus) -> styleToolButton(idx, hasFocus));
            btn.setOnClickListener(v -> {
                if (idx == 0) panel.openBrandSettingsFromDashboard();
                else if (idx == 1) panel.verifyOrConfirmBootFromDashboard();
                else if (idx == 2) panel.assistant();
                else panel.help();
            });
            toolButtons[i] = btn;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, px(60), 1f);
            if (i % 2 == 0) lp.rightMargin = px(12);
            (i < 2 ? toolRow1 : toolRow2).addView(btn, lp);
        }
        rightCol.addView(toolRow1, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams tRow2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tRow2Lp.topMargin = px(12);
        rightCol.addView(toolRow2, tRow2Lp);

        // ── Footer Row ──────────────────────────────────────────────────────────
        LinearLayout footer = new LinearLayout(host);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        TextView footerLeft = makeText("方向键选择   ·   确定直接执行   ·   返回退出", 19, DesignTokens.DRAWER_HELP_TEXT, false);
        footerLeft.setShadowLayer(px(3), 0, px(1), DesignTokens.DRAWER_HELP_SHADOW);
        footer.addView(footerLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        footerRightView = makeText("", 19, DesignTokens.DRAWER_HELP_TEXT, false);
        footerRightView.setShadowLayer(px(3), 0, px(1), DesignTokens.DRAWER_HELP_SHADOW);
        footer.addView(footerRightView);
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        footerLp.topMargin = px(16);
        glassSheet.addView(footer, footerLp);

        wireFocusGraph();
        refresh();
        post(() -> heroCard.requestFocus());
    }

    private void wireFocusGraph() {
        heroCard.setNextFocusUpId(heroCard.getId());
        heroCard.setNextFocusDownId(modeButtons[0].getId());
        heroCard.setNextFocusLeftId(heroCard.getId());
        heroCard.setNextFocusRightId(heroCard.getId());

        modeButtons[0].setNextFocusUpId(heroCard.getId());
        modeButtons[0].setNextFocusRightId(modeButtons[1].getId());
        modeButtons[0].setNextFocusDownId(modeButtons[2].getId());
        modeButtons[0].setNextFocusLeftId(modeButtons[0].getId());

        modeButtons[1].setNextFocusUpId(heroCard.getId());
        modeButtons[1].setNextFocusLeftId(modeButtons[0].getId());
        modeButtons[1].setNextFocusDownId(modeButtons[3].getId());
        modeButtons[1].setNextFocusRightId(modeButtons[1].getId());

        modeButtons[2].setNextFocusUpId(modeButtons[0].getId());
        modeButtons[2].setNextFocusRightId(modeButtons[3].getId());
        modeButtons[2].setNextFocusDownId(toolButtons[0].getId());
        modeButtons[2].setNextFocusLeftId(modeButtons[2].getId());

        modeButtons[3].setNextFocusUpId(modeButtons[1].getId());
        modeButtons[3].setNextFocusLeftId(modeButtons[2].getId());
        modeButtons[3].setNextFocusDownId(toolButtons[1].getId());
        modeButtons[3].setNextFocusRightId(modeButtons[3].getId());

        toolButtons[0].setNextFocusUpId(modeButtons[2].getId());
        toolButtons[0].setNextFocusRightId(toolButtons[1].getId());
        toolButtons[0].setNextFocusDownId(toolButtons[2].getId());
        toolButtons[0].setNextFocusLeftId(toolButtons[0].getId());

        toolButtons[1].setNextFocusUpId(modeButtons[3].getId());
        toolButtons[1].setNextFocusLeftId(toolButtons[0].getId());
        toolButtons[1].setNextFocusDownId(toolButtons[3].getId());
        toolButtons[1].setNextFocusRightId(toolButtons[1].getId());

        toolButtons[2].setNextFocusUpId(toolButtons[0].getId());
        toolButtons[2].setNextFocusRightId(toolButtons[3].getId());
        toolButtons[2].setNextFocusDownId(toolButtons[2].getId());
        toolButtons[2].setNextFocusLeftId(toolButtons[2].getId());

        toolButtons[3].setNextFocusUpId(toolButtons[1].getId());
        toolButtons[3].setNextFocusLeftId(toolButtons[2].getId());
        toolButtons[3].setNextFocusDownId(toolButtons[3].getId());
        toolButtons[3].setNextFocusRightId(toolButtons[3].getId());
    }

    @Override public View asView() {
        return this;
    }

    @Override public void refresh() {
        HomeBrandStrategy.Plan plan = panel.buildBrandPlan();
        deviceBadgeView.setText(plan.deviceTag);
        overallBadgeView.setText("●  " + plan.overallStatusLabel);
        applyStatusBadgeStyle(overallBadgeView, plan.overallStatus);
        approachBadgeView.setText(plan.approachBadge);

        for (int i = 0; i < 4 && i < plan.steps.length; i++) {
            HomeBrandStrategy.Step step = plan.steps[i];
            stepTitleViews[i].setText(step.title);
            stepDetailViews[i].setText(step.detail);
            styleStepDot(stepBadgeViews[i], i + 1, step.status);
        }

        brandTipTitleView.setText(plan.brandTipTitle);
        brandTipBodyView.setText(plan.brandTipBody);

        if (!runningInline) {
            heroTitleView.setText("▶  " + plan.heroTitle);
            heroSubtitleView.setText(plan.heroSubtitle);
        }
        styleHero(heroCard.isFocused());

        boolean nativeActive = !BuildEdition.RESTRICTED && SystemIntegration.homeIsOurs(host);
        HomeSetupPolicy.GuardMode mode = SystemIntegration.guardMode(host);
        boolean paused = HomeSetup.paused(host);
        boolean compat = HomeSetup.prefs(host).getBoolean("home_compat", false);
        if (nativeActive) activeModeIndex = 0;
        else if (!paused && mode == HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY) activeModeIndex = 3;
        else if (!paused && compat && mode == HomeSetupPolicy.GuardMode.KEY_FILTER) activeModeIndex = 2;
        else if (!paused && compat && mode == HomeSetupPolicy.GuardMode.WINDOW_PULLBACK) activeModeIndex = 1;
        else activeModeIndex = -1;

        modeButtons[0].setText(BuildEdition.RESTRICTED ? "系统默认（受限版停用）" : (activeModeIndex == 0 ? "系统默认桌面  ✓" : "系统默认桌面"));
        modeButtons[1].setText(activeModeIndex == 1 ? "窗口回拉（推荐） ✓" : "窗口回拉（推荐）");
        modeButtons[2].setText(activeModeIndex == 2 ? "快速 Home  ✓" : "快速 Home");
        modeButtons[3].setText(activeModeIndex == 3 ? "原厂按键  ✓" : "原厂按键");
        for (int i = 0; i < 4; i++) styleModeButton(i, modeButtons[i].isFocused());
        modeNoteView.setText(plan.modeNote);

        boolean autoBoot = HomeSetup.canIdentifyBootAutomatically(host) || HomeSetup.hasCurrentRoundBootArrival(host);
        toolButtons[0].setText("小米 / Redmi".equals(plan.brandFamily) ? "打开小米调试 / 系统设置" : "去开调试 / 系统设置");
        toolButtons[1].setText(plan.ready
                ? (autoBoot ? "确认重启开机效果" : "记录重启开机观察")
                : "查看完整验证状态");
        for (int i = 0; i < 4; i++) styleToolButton(i, toolButtons[i].isFocused());

        boolean bootOn = HomeSetup.prefs(host).getBoolean("boot_home", false);
        String bridgeFooter = TaskBridgeClient.homeGuardActive() ? "实时守护中"
                : (TaskBridgeClient.connected() ? "已连接" : "未连接");
        footerRightView.setText("开机自启：" + (bootOn ? "已开启" : "未开启")
                + "   ·   任务桥：" + bridgeFooter);
        updateBannerView();
    }

    @Override public void setInlineRunning(boolean running, String progressMessage) {
        this.runningInline = running;
        if (running) {
            this.hasInlineBanner = true;
            this.inlineBannerStatus = HomeBrandStrategy.StepStatus.ACTION;
            this.inlineBannerMessage = progressMessage == null ? "正在执行自动配置…" : progressMessage;
            heroTitleView.setText("正在执行（按确定取消）");
            heroSubtitleView.setText("请留意电视系统弹窗，授权后将自动推进并刷新状态");
            styleHero(heroCard.isFocused());
        }
        updateBannerView();
    }

    @Override public void setInlineFeedback(HomeBrandStrategy.StepStatus status, String message, boolean focusDebugTool) {
        this.runningInline = false;
        this.hasInlineBanner = message != null && !message.isEmpty();
        this.inlineBannerStatus = status == null ? HomeBrandStrategy.StepStatus.ACTION : status;
        this.inlineBannerMessage = message == null ? "" : message;
        refresh();
        if (focusDebugTool) {
            post(() -> toolButtons[0].requestFocus());
        } else if (!hasFocus()) {
            post(() -> heroCard.requestFocus());
        }
    }

    private void updateBannerView() {
        if (!hasInlineBanner || inlineBannerMessage.isEmpty()) {
            progressBanner.setVisibility(GONE);
            return;
        }
        progressBanner.setVisibility(VISIBLE);
        progressTextView.setText(inlineBannerMessage);
        int bg, stroke, fg;
        if (inlineBannerStatus == HomeBrandStrategy.StepStatus.DONE) {
            bg = DesignTokens.SUCCESS_BG;
            stroke = DesignTokens.SUCCESS_STROKE;
            fg = DesignTokens.SUCCESS_FG;
        } else if (inlineBannerStatus == HomeBrandStrategy.StepStatus.WARNING) {
            bg = DesignTokens.WARNING_BG;
            stroke = DesignTokens.WARNING_STROKE;
            fg = DesignTokens.WARNING;
        } else {
            bg = DesignTokens.ACCENT_BADGE_BG;
            stroke = DesignTokens.ACCENT_BADGE_STROKE;
            fg = DesignTokens.ACCENT_LILAC;
        }
        progressBanner.setBackground(pillBg(bg, stroke, px(16)));
        progressTextView.setTextColor(fg);
    }

    private void styleHero(boolean focused) {
        if (focused) {
            heroCard.setBackground(pillBg(DesignTokens.FOCUS_WHITE, DesignTokens.FOCUS_STROKE, px(24)));
            heroTitleView.setTextColor(DesignTokens.FOCUS_INK);
            heroSubtitleView.setTextColor(DesignTokens.FOCUS_SUB);
            heroCard.animate().scaleX(1.02f).scaleY(1.02f).setDuration(140).start();
        } else {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{DesignTokens.ACCENT_DEEP, DesignTokens.ACCENT});
            g.setCornerRadius(px(24));
            g.setStroke(px(1.5f), DesignTokens.ACCENT_LILAC_STROKE);
            heroCard.setBackground(g);
            heroTitleView.setTextColor(DesignTokens.TEXT_WHITE);
            heroSubtitleView.setTextColor(DesignTokens.TEXT_PRIMARY_SOFT);
            heroCard.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
        }
    }

    private void styleModeButton(int index, boolean focused) {
        TextView btn = modeButtons[index];
        boolean active = index == activeModeIndex;
        if (focused) {
            btn.setBackground(pillBg(DesignTokens.FOCUS_WHITE, DesignTokens.FOCUS_STROKE, px(18)));
            btn.setTextColor(DesignTokens.FOCUS_INK);
            btn.animate().scaleX(1.025f).scaleY(1.025f).setDuration(120).start();
        } else if (active) {
            btn.setBackground(pillBg(DesignTokens.ACCENT_BADGE_BG, DesignTokens.ACCENT_BADGE_STROKE, px(18)));
            btn.setTextColor(DesignTokens.ACCENT_LILAC);
            btn.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        } else {
            btn.setBackground(pillBg(DesignTokens.GLASS_PANEL_FILL, DesignTokens.GLASS_PANEL_STROKE, px(18)));
            btn.setTextColor(DesignTokens.TEXT_PRIMARY);
            btn.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        }
    }

    private void styleToolButton(int index, boolean focused) {
        TextView btn = toolButtons[index];
        if (focused) {
            btn.setBackground(pillBg(DesignTokens.FOCUS_WHITE, DesignTokens.FOCUS_STROKE, px(16)));
            btn.setTextColor(DesignTokens.FOCUS_INK);
            btn.animate().scaleX(1.025f).scaleY(1.025f).setDuration(120).start();
        } else {
            btn.setBackground(pillBg(DesignTokens.DRAWER_ACTION_BG_REST, DesignTokens.GLASS_STROKE, px(16)));
            btn.setTextColor(DesignTokens.TEXT_PRIMARY);
            btn.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        }
    }

    private void styleStepDot(TextView dot, int number, HomeBrandStrategy.StepStatus status) {
        if (status == HomeBrandStrategy.StepStatus.DONE) {
            dot.setText("✓");
            dot.setTextColor(DesignTokens.SUCCESS_FG);
            dot.setBackground(pillBg(DesignTokens.SUCCESS_BG, DesignTokens.SUCCESS_STROKE, px(18)));
        } else if (status == HomeBrandStrategy.StepStatus.WARNING) {
            dot.setText("!");
            dot.setTextColor(DesignTokens.WARNING);
            dot.setBackground(pillBg(DesignTokens.WARNING_BG, DesignTokens.WARNING_STROKE, px(18)));
        } else if (status == HomeBrandStrategy.StepStatus.ACTION) {
            dot.setText(String.valueOf(number));
            dot.setTextColor(DesignTokens.ACCENT_LILAC);
            dot.setBackground(pillBg(DesignTokens.ACCENT_BADGE_BG, DesignTokens.ACCENT_BADGE_STROKE, px(18)));
        } else {
            dot.setText(String.valueOf(number));
            dot.setTextColor(DesignTokens.TEXT_MUTED);
            dot.setBackground(pillBg(DesignTokens.BADGE_NEUTRAL_BG, DesignTokens.BADGE_NEUTRAL_STROKE, px(18)));
        }
    }

    private void applyStatusBadgeStyle(TextView badge, HomeBrandStrategy.StepStatus status) {
        if (status == HomeBrandStrategy.StepStatus.DONE) {
            badge.setTextColor(DesignTokens.SUCCESS_FG);
            badge.setBackground(pillBg(DesignTokens.SUCCESS_BG, DesignTokens.SUCCESS_STROKE, px(18)));
        } else if (status == HomeBrandStrategy.StepStatus.WARNING) {
            badge.setTextColor(DesignTokens.WARNING);
            badge.setBackground(pillBg(DesignTokens.WARNING_BG, DesignTokens.WARNING_STROKE, px(18)));
        } else {
            badge.setTextColor(DesignTokens.ACCENT_LILAC);
            badge.setBackground(pillBg(DesignTokens.ACCENT_BADGE_BG, DesignTokens.ACCENT_BADGE_STROKE, px(18)));
        }
    }

    private LinearLayout makeButtonRow(int gapPx) {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        return row;
    }

    private TextView makeActionPill(String label, int textSizePx, int heightPx) {
        TextView btn = makeText(label, textSizePx, DesignTokens.TEXT_PRIMARY, true);
        btn.setId(View.generateViewId());
        btn.setGravity(Gravity.CENTER);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setClickable(true);
        btn.setSingleLine(true);
        btn.setEllipsize(TextUtils.TruncateAt.END);
        btn.setPadding(px(16), 0, px(16), 0);
        btn.setMinHeight(heightPx);
        return btn;
    }

    private TextView makeBadgeText(int sizePx, int color) {
        TextView tv = makeText("", sizePx, color, true);
        tv.setPadding(px(16), px(7), px(16), px(7));
        tv.setSingleLine(true);
        return tv;
    }

    private TextView makeText(String text, int sizePx, int color, boolean medium) {
        TextView tv = new TextView(host);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(sizePx));
        tv.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        tv.setIncludeFontPadding(false);
        return tv;
    }

    private GradientDrawable pillBg(int fill, int stroke, int radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radiusPx);
        d.setStroke(px(1.5f), stroke);
        return d;
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        glassRect.set(glassSheet.getLeft(), glassSheet.getTop(), glassSheet.getRight(), glassSheet.getBottom());
        glassMask.reset();
        glassMask.addRoundRect(glassRect, px(GLASS_RADIUS_PX), px(GLASS_RADIUS_PX), Path.Direction.CW);
        glassGlaze = new LinearGradient(glassRect.left, glassRect.top, glassRect.right, glassRect.bottom,
                DesignTokens.DRAWER_GLASS_GLAZE, null, Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        canvas.drawColor(DesignTokens.DRAWER_BG_BASE);
        Bitmap wall = host.home != null ? host.home.wallpaper : null;
        if (wall != null && !wall.isRecycled() && w > 0 && h > 0) {
            float fit = Math.max(w / (float) wall.getWidth(), h / (float) wall.getHeight());
            float x = (w - wall.getWidth() * fit) * 0.5f;
            float y = (h - wall.getHeight() * fit) * 0.5f;
            imageRect.set(x, y, w - x, h - y);
            bgPaint.setShader(null);
            bgPaint.setStyle(Paint.Style.FILL);
            bgPaint.setColor(Color.WHITE);
            canvas.drawBitmap(wall, null, imageRect, bgPaint);
        }
        canvas.drawColor(DesignTokens.DRAWER_WALLPAPER_VEIL);
        if (host.home != null && !glassMask.isEmpty() && w > 0 && h > 0) {
            int gen = host.wallpaperGeneration();
            if (backdropTracker.needsRegeneration(gen, w, h)) {
                host.home.overviewRenderer.syncWallpaperGeneration(gen);
                backdropTracker.markGenerated(gen, w, h);
            }
            host.home.overviewRenderer.drawGlassMask(canvas, glassMask, w, h);
            if (glassGlaze != null) {
                bgPaint.setStyle(Paint.Style.FILL);
                bgPaint.setColor(Color.WHITE);
                bgPaint.setShader(glassGlaze);
                canvas.drawPath(glassMask, bgPaint);
                bgPaint.setShader(null);
            }
            bgPaint.setStyle(Paint.Style.STROKE);
            bgPaint.setStrokeWidth(Math.max(1f, unit * 1.5f));
            bgPaint.setColor(DesignTokens.DRAWER_GLASS_STROKE);
            canvas.drawPath(glassMask, bgPaint);
            bgPaint.setStyle(Paint.Style.FILL);
        }
    }
}
