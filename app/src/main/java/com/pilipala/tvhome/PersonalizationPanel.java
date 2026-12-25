// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ArgbEvaluator;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Magic Desktop live editor: collapsible parameter cards with instant auto-save,
 * GPU-accelerated 3D preview on the left, and a guarded Reset Defaults action.
 */
final class PersonalizationPanel extends LinearLayout {
    private static final ArgbEvaluator COLORS = new ArgbEvaluator();
    private final MainActivity host;
    private final Map<String, ParameterCard> controls = new LinkedHashMap<>();
    private final Map<String, Integer> defaults = new LinkedHashMap<>();
    private final Map<String, Boolean> boolDefaults = new LinkedHashMap<>();
    private final List<Runnable> toggleRefreshes = new ArrayList<>();
    private final Map<String, View> groups = new LinkedHashMap<>();
    private TvDialog page;
    private ChoiceMenu focusDamping;
    private ChoiceMenu festiveDress;
    private ChoiceMenu clockStyle;
    private ChoiceMenu clockColorMode;
    private ChoiceMenu weatherSource;
    private ChoiceMenu weatherPrecipMode;
    private ImageView pureToggleIcon;
    private TextView pureToggleValue;
    private ImageView labelPresetIcon;
    private TextView labelPresetValue;
    private String scene = "personalization";
    private boolean recentPreviewLoaded;

    PersonalizationPanel(MainActivity host) {
        super(host);
        this.host = host;
        setOrientation(VERTICAL);
        setPadding(dp(4), dp(4), dp(4), dp(8));
        TvFocusGuards.allowFocusOverflow(this);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);

        section("cards", "桌面卡片与动效");
        slider("卡片行上下位置", "card_row_position", 0, 100, 75, "%", "0% 靠上 · 100% 靠下；默认 75%");
        slider("卡片宽度", "card_width", 60, 160, 100, "%", "60% 紧凑 · 100% 标准 · 160% 宽幅");
        slider("卡片高度", "card_height", 70, 130, 100, "%", null);
        slider("卡片厚度", "card_depth", 0, 100, 0, "%", "立体厚度与悬浮阴影深度");
        slider("卡片圆角", "card_radius", 0, 90, 32, "", null);
        slider("选中放大", "focus_scale", 0, 30, 16, "%", null);
        slider("未选中名称亮度", "label_opacity", 0, 100, 0, "%", null);
        labelAlwaysShowPreset();
        booleanToggle("自动生成磁贴", "auto_compose_tiles", true,
                "已开启 · 无横幅应用自动合成 16:9 横幅磁贴",
                "已关闭 · 退回默认图标卡片样式",
                () -> host.loadApplications());
        slider("卡片质感", "card_surface", 0, 100, 55, "%", null);
        slider("界面动效时长", "motion_duration", 120, 500, 260, " ms", null);
        focusDamping = new ChoiceMenu(host, "焦点弹性", MotionSpring.DAMPING_LABELS,
                Math.max(0, Math.min(1, host.preferences.getInt("focus_damping_mode", MotionSpring.MODE_STEADY))), value -> {
            host.preferences.edit().putInt("focus_damping_mode", value).apply();
            host.home.refreshAppearance();
            host.home.invalidate();
        }, () -> selectScene("focus_damping_mode"));
        focusDamping.setOnBeforeOpen(() -> collapseAllExcept(null));
        LinearLayout.LayoutParams dampingParams = new LinearLayout.LayoutParams(-1, -2);
        dampingParams.bottomMargin = dp(6);
        addView(focusDamping, dampingParams);
        booleanToggle("应用启动转场", LaunchTransitionModel.PREF_KEY, true,
                "已开启 · 打开应用时磁贴放大 1.15 倍淡出",
                "已关闭 · 立即直接启动应用", null);
        festiveDress = new ChoiceMenu(host, "节日限定桌面装扮", FestiveDressPolicy.LABELS,
                FestiveDressPolicy.clampMode(host.preferences.getInt(
                        FestiveDressPolicy.PREF_KEY, FestiveDressPolicy.MODE_AUTO_CHRISTMAS)), value -> {
            host.preferences.edit().putInt(FestiveDressPolicy.PREF_KEY, FestiveDressPolicy.clampMode(value)).apply();
            host.home.refreshAppearance();
            host.home.invalidate();
        }, () -> selectScene("festive_dress_mode"));
        festiveDress.setOnBeforeOpen(() -> collapseAllExcept(null));
        LinearLayout.LayoutParams festiveParams = new LinearLayout.LayoutParams(-1, -2);
        festiveParams.bottomMargin = dp(6);
        addView(festiveDress, festiveParams);

        section("clock", "时间与屏保");
        clockStyle = new ChoiceMenu(host, "时钟字体", ClockScene.STYLES, host.preferences.getInt("clock_style", 0), value -> {
            host.preferences.edit().putInt("clock_style", value).apply();
            updateClockControls();
            host.home.refreshAppearance();
            host.home.invalidate();
        }, () -> selectScene("clock_style"));
        clockStyle.setOnBeforeOpen(() -> collapseAllExcept(null));
        LinearLayout.LayoutParams fontParams = new LinearLayout.LayoutParams(-1, -2);
        fontParams.bottomMargin = dp(6);
        addView(clockStyle, fontParams);

        slider("圆体倾斜幅度", "clock_tilt", 0, 14, 10, "°", "倾斜幅度仅用于「柔圆错倾」字体");
        slider("桌面时间大小", "clock_size", HomeHierarchyPolicy.CLOCK_SIZE_MIN, HomeHierarchyPolicy.CLOCK_SIZE_MAX, HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE, "", null);
        clockColorMode = new ChoiceMenu(host, "时间字体颜色", DesktopContrast.COLOR_MODE_NAMES,
                DesktopContrast.clampMode(host.preferences.getInt("clock_color_mode", 0)), value -> {
            host.preferences.edit().putInt("clock_color_mode", value).apply();
            updateClockControls();
            host.home.refreshAppearance();
            host.home.invalidate();
        }, () -> selectScene("clock_color_mode"));
        clockColorMode.setOnBeforeOpen(() -> collapseAllExcept(null));
        LinearLayout.LayoutParams colorParams = new LinearLayout.LayoutParams(-1, -2);
        colorParams.bottomMargin = dp(6);
        addView(clockColorMode, colorParams);

        slider("自定义色相", "clock_hue", 0, 360, 210, "°", "仅在「自定义颜色」模式下生效");
        slider("自定义明度", "clock_lightness", 15, 95, 82, "%", "仅在「自定义颜色」模式下生效");
        slider("文字对比阴影", "clock_shadow", 0, 100, 35, "%", "浅色字加深底影 · 深色墨字加亮描边");
        slider("进入屏保等待", "idle_seconds", 0, 600, 30, " 秒", null);
        pureWallpaperToggle();
        slider("屏保时间大小", "ambient_clock_size", 100, 280, 176, "", null);
        slider("屏保时间亮度", "ambient_clock_brightness", 40, 100, 100, "%", null);
        slider("屏保背景压暗", "ambient_dim", 0, 100, 72, "%", null);
        slider("屏保渐变时长", "ambient_transition", 1, 30, 3, " 秒", null);
        action("屏保开关与系统接管…", () -> host.navigator.ambientSettings(), "personalization");

        section("weather", "桌面天气");
        booleanToggle("首页显示天气", "weather_enabled", true, "已开启 · 在日期下方显示天气", "已关闭 · 隐藏首页天气", () -> {
            if (host.weather != null) {
                host.home.setWeather(host.weather.current());
                if (host.preferences.getBoolean("weather_enabled", true)) host.weather.refresh(true);
            }
        });
        weatherSource = new ChoiceMenu(host, "天气数据来源", WeatherSnapshot.SOURCE_MODES,
                Math.max(0, Math.min(2, host.preferences.getInt("weather_source", 0))), value -> {
            host.preferences.edit().putInt("weather_source", value).apply();
            if (host.weather != null) host.weather.refresh(true);
            host.home.invalidate();
        }, () -> selectScene("weather_source"));
        weatherSource.setOnBeforeOpen(() -> collapseAllExcept(null));
        LinearLayout.LayoutParams srcParams = new LinearLayout.LayoutParams(-1, -2);
        srcParams.bottomMargin = dp(6);
        addView(weatherSource, srcParams);

        action("选择天气城市 / 本机探测报告…", () -> new WeatherPanel(host).show(), "weather_city");
        booleanToggle("显示天气图标", "weather_show_icon", true, "已开启 · 显示矢量天气图标", "已关闭 · 仅显示文字", null);
        booleanToggle("彩色天气图标", "weather_icon_colorful", true, "已开启 · 太阳暖金/云雨层次配色", "已关闭 · 纯单色跟随时间颜色", null);
        booleanToggle("显示实时温度", "weather_show_current", true, "已开启 · 例如 24°", "已关闭", null);
        booleanToggle("显示温度范围", "weather_show_range", true, "已开启 · 例如 18°~27°", "已关闭", null);
        weatherPrecipMode = new ChoiceMenu(host, "降雨概率显示", WeatherSnapshot.PRECIP_MODES,
                Math.max(0, Math.min(2, host.preferences.getInt("weather_precip_mode", 1))), value -> {
            host.preferences.edit().putInt("weather_precip_mode", value).apply();
            host.home.invalidate();
        }, () -> selectScene("weather_precip_mode"));
        weatherPrecipMode.setOnBeforeOpen(() -> collapseAllExcept(null));
        LinearLayout.LayoutParams precipParams = new LinearLayout.LayoutParams(-1, -2);
        precipParams.bottomMargin = dp(6);
        addView(weatherPrecipMode, precipParams);

        booleanToggle("显示城市名称", "weather_show_city", false, "已开启 · 在天气前显示城市", "已关闭 · 保持精简", null);
        booleanToggle("屏保显示天气", "ambient_weather", true, "已开启 · 屏保时跟随时间显示", "已关闭 · 屏保仅显示时间日期", null);
        slider("天气模块大小", "weather_size", 75, 135, 100, "%", null);

        section("wallpaper", "壁纸");
        slider("桌面壁纸压暗", "wallpaper_dim", 0, 100, 10, "%", null);

        section("recent", "最近任务卡片");
        slider("任务卡片大小", "recent_size", 60, 120, 100, "%", null);
        slider("任务卡片间距", "recent_spacing", 80, 360, 210, "", null);
        slider("任务卡片倾斜", "recent_tilt", 0, 18, 7, "°", null);
        slider("任务卡片圆角", "recent_radius", 8, 80, 36, "", null);
        slider("任务背景压暗", "recent_dim", 0, 90, 65, "%", null);
        slider("任务动画时长", "recent_duration", 120, 700, host.preferences.getInt("motion_duration", 260), " ms", null);
        slider("任务显示数量", "recent_limit", 3, 20, 10, " 个", null);
        slider("Home 双击间隔", "recent_double_ms", 200, 700, 400, " ms", null);

        updateClockControls();
    }

    private void updateClockControls() {
        ParameterCard tilt = controls.get("clock_tilt");
        int visibility = host.preferences.getInt("clock_style", 0) == 2 ? VISIBLE : GONE;
        if (tilt != null) {
            if (visibility != VISIBLE && tilt.isExpanded()) tilt.collapse(false);
            tilt.setVisibility(visibility);
        }
        int customVis = DesktopContrast.clampMode(host.preferences.getInt("clock_color_mode", 0)) == DesktopContrast.MODE_CUSTOM ? VISIBLE : GONE;
        for (String key : new String[]{"clock_hue", "clock_lightness"}) {
            ParameterCard card = controls.get(key);
            if (card != null) {
                if (customVis != VISIBLE && card.isExpanded()) card.collapse(false);
                card.setVisibility(customVis);
            }
        }
    }

    private void collapseAllExcept(ParameterCard keep) {
        if (focusDamping != null && focusDamping.isExpanded()) focusDamping.closeMenu(false);
        if (festiveDress != null && festiveDress.isExpanded()) festiveDress.closeMenu(false);
        if (clockStyle != null && clockStyle.isExpanded()) clockStyle.closeMenu(false);
        if (clockColorMode != null && clockColorMode.isExpanded()) clockColorMode.closeMenu(false);
        if (weatherSource != null && weatherSource.isExpanded()) weatherSource.closeMenu(false);
        if (weatherPrecipMode != null && weatherPrecipMode.isExpanded()) weatherPrecipMode.closeMenu(false);
        for (ParameterCard card : controls.values()) {
            if (card != keep && card.isExpanded()) card.collapse(false);
        }
    }

    private boolean handleBack() {
        if (focusDamping != null && focusDamping.isExpanded()) {
            focusDamping.closeMenu(true);
            return true;
        }
        if (festiveDress != null && festiveDress.isExpanded()) {
            festiveDress.closeMenu(true);
            return true;
        }
        if (clockStyle != null && clockStyle.isExpanded()) {
            clockStyle.closeMenu(true);
            return true;
        }
        if (clockColorMode != null && clockColorMode.isExpanded()) {
            clockColorMode.closeMenu(true);
            return true;
        }
        if (weatherSource != null && weatherSource.isExpanded()) {
            weatherSource.closeMenu(true);
            return true;
        }
        if (weatherPrecipMode != null && weatherPrecipMode.isExpanded()) {
            weatherPrecipMode.closeMenu(true);
            return true;
        }
        for (ParameterCard card : controls.values()) {
            if (card.isExpanded()) {
                card.collapse(true);
                return true;
            }
        }
        return false;
    }

    private int dp(float n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private void section(String id, String title) {
        TextView label = new TextView(host);
        label.setText(title);
        label.setTextColor(0xFFB7CDD9);
        label.setTextSize(13);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setPadding(dp(4), dp(14), 0, dp(7));
        addView(label);
        groups.put(id, label);
    }

    private void slider(String title, String key, int min, int max, int fallback, String unit, String hint) {
        final ParameterCard[] ref = {null};
        ParameterCard card = new ParameterCard(
                host, title, unit, min, max,
                host.preferences.getInt(key, fallback),
                hint,
                value -> {
                    host.preferences.edit().putInt(key, value).apply();
                    if (key.equals("clock_style")) updateClockControls();
                    if (key.equals("label_opacity")) refreshLabelPreset();
                    host.home.refreshAppearance();
                    if (key.equals("card_width")) {
                        host.home.ensureVisible();
                        host.home.animateFocus();
                    }
                    host.home.invalidate();
                    if (key.equals("ambient_transition")) host.home.replayPreview();
                    if (key.equals("idle_seconds")) host.screensaver.resume();
                },
                () -> selectScene(key),
                () -> collapseAllExcept(ref[0])
        );
        ref[0] = card;
        controls.put(key, card);
        defaults.put(key, fallback);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(6);
        addView(card, params);
    }

    private void labelAlwaysShowPreset() {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setClickable(true);
        GradientDrawable bg = TvDialog.background(0xFF232C37, dp(12));
        bg.setStroke(dp(1), 0x14FFFFFF);
        row.setBackground(bg);

        LinearLayout texts = new LinearLayout(host);
        texts.setOrientation(VERTICAL);
        TextView title = new TextView(host);
        title.setText("始终显示名称（55%）");
        title.setTextColor(0xFFF0F4F8);
        title.setTextSize(13.5f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setIncludeFontPadding(false);
        texts.addView(title);

        labelPresetValue = new TextView(host);
        labelPresetValue.setTextSize(10.5f);
        labelPresetValue.setTextColor(0xFF9AB2C0);
        labelPresetValue.setIncludeFontPadding(false);
        labelPresetValue.setPadding(0, dp(3), 0, 0);
        texts.addView(labelPresetValue);
        row.addView(texts, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        labelPresetIcon = new ImageView(host);
        labelPresetIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LayoutParams tLp = new LayoutParams(dp(40), dp(24));
        tLp.leftMargin = dp(8);
        row.addView(labelPresetIcon, tLp);

        UiMotion focus = new UiMotion(row, 0, 30, value -> {
            bg.setColor((Integer) COLORS.evaluate(value, 0xFF232C37, 0xFF334A5E));
            bg.setStroke(dp(1), (Integer) COLORS.evaluate(value, 0x14FFFFFF, 0x55FFFFFF));
        });
        row.setOnFocusChangeListener((v, focused) -> {
            focus.to(focused ? 1 : 0);
            if (focused) selectScene("label_opacity");
        });
        row.setOnClickListener(v -> {
            collapseAllExcept(null);
            int current = host.preferences.getInt("label_opacity", HomeHierarchyPolicy.LABEL_DEFAULT_OPACITY);
            int next = HomeHierarchyPolicy.toggleAlwaysShowLabelPreset(current);
            host.preferences.edit().putInt("label_opacity", next).apply();
            ParameterCard card = controls.get("label_opacity");
            if (card != null) card.setValue(next, false);
            refreshLabelPreset();
            host.home.refreshAppearance();
            host.home.invalidate();
        });
        row.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) { v.requestFocus(); return true; }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) { v.performClick(); return true; }
            return true;
        });
        refreshLabelPreset();
        LayoutParams lp = new LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);
        addView(row, lp);
    }

    private void refreshLabelPreset() {
        int current = host.preferences.getInt("label_opacity", HomeHierarchyPolicy.LABEL_DEFAULT_OPACITY);
        boolean active = HomeHierarchyPolicy.isAlwaysShowLabelPresetActive(current);
        if (labelPresetValue != null) {
            labelPresetValue.setText(active
                    ? "已套用 55% · 点击恢复默认隐藏（0%）"
                    : (current > 0 ? "当前 " + current + "% · 点击一键设为 55%" : "快捷预设 · 点击将未选中名称亮度设为 55%"));
        }
        if (labelPresetIcon != null) {
            ToggleDrawable td = new ToggleDrawable(active);
            td.setBounds(0, 0, dp(40), dp(24));
            labelPresetIcon.setImageDrawable(td);
        }
    }

    private void pureWallpaperToggle() {
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setClickable(true);
        GradientDrawable bg = TvDialog.background(0xFF232C37, dp(12));
        bg.setStroke(dp(1), 0x14FFFFFF);
        row.setBackground(bg);

        LinearLayout texts = new LinearLayout(host);
        texts.setOrientation(VERTICAL);
        TextView title = new TextView(host);
        title.setText("闲置纯净壁纸模式");
        title.setTextColor(0xFFF0F4F8);
        title.setTextSize(13.5f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setIncludeFontPadding(false);
        texts.addView(title);

        pureToggleValue = new TextView(host);
        pureToggleValue.setTextSize(10.5f);
        pureToggleValue.setTextColor(0xFF9AB2C0);
        pureToggleValue.setIncludeFontPadding(false);
        pureToggleValue.setPadding(0, dp(3), 0, 0);
        texts.addView(pureToggleValue);
        row.addView(texts, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        pureToggleIcon = new ImageView(host);
        pureToggleIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LayoutParams tLp = new LayoutParams(dp(40), dp(24));
        tLp.leftMargin = dp(8);
        row.addView(pureToggleIcon, tLp);

        UiMotion focus = new UiMotion(row, 0, 30, value -> {
            bg.setColor((Integer) COLORS.evaluate(value, 0xFF232C37, 0xFF334A5E));
            bg.setStroke(dp(1), (Integer) COLORS.evaluate(value, 0x14FFFFFF, 0x55FFFFFF));
        });
        row.setOnFocusChangeListener((v, focused) -> {
            focus.to(focused ? 1 : 0);
            if (focused) selectScene("ambient_pure_wallpaper");
        });
        row.setOnClickListener(v -> {
            collapseAllExcept(null);
            boolean next = !host.preferences.getBoolean("ambient_pure_wallpaper", false);
            host.preferences.edit().putBoolean("ambient_pure_wallpaper", next).apply();
            refreshPureToggle();
            host.home.invalidate();
        });
        row.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) { v.requestFocus(); return true; }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) { v.performClick(); return true; }
            return true;
        });
        refreshPureToggle();
        LayoutParams lp = new LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);
        addView(row, lp);
    }

    private void booleanToggle(String titleText, String key, boolean defaultVal, String onSummary, String offSummary, Runnable afterToggle) {
        boolDefaults.put(key, defaultVal);
        LinearLayout row = new LinearLayout(host);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(46));
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        row.setClickable(true);
        GradientDrawable bg = TvDialog.background(0xFF232C37, dp(12));
        bg.setStroke(dp(1), 0x14FFFFFF);
        row.setBackground(bg);

        LinearLayout texts = new LinearLayout(host);
        texts.setOrientation(VERTICAL);
        TextView title = new TextView(host);
        title.setText(titleText);
        title.setTextColor(0xFFF0F4F8);
        title.setTextSize(13.5f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setIncludeFontPadding(false);
        texts.addView(title);

        final TextView valueText = new TextView(host);
        valueText.setTextSize(10.5f);
        valueText.setTextColor(0xFF9AB2C0);
        valueText.setIncludeFontPadding(false);
        valueText.setPadding(0, dp(3), 0, 0);
        texts.addView(valueText);
        row.addView(texts, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        final ImageView icon = new ImageView(host);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LayoutParams tLp = new LayoutParams(dp(40), dp(24));
        tLp.leftMargin = dp(8);
        row.addView(icon, tLp);

        final Runnable refresh = () -> {
            boolean on = host.preferences.getBoolean(key, defaultVal);
            valueText.setText(on ? onSummary : offSummary);
            ToggleDrawable td = new ToggleDrawable(on);
            td.setBounds(0, 0, dp(40), dp(24));
            icon.setImageDrawable(td);
        };
        toggleRefreshes.add(refresh);

        UiMotion focus = new UiMotion(row, 0, 30, value -> {
            bg.setColor((Integer) COLORS.evaluate(value, 0xFF232C37, 0xFF334A5E));
            bg.setStroke(dp(1), (Integer) COLORS.evaluate(value, 0x14FFFFFF, 0x55FFFFFF));
        });
        row.setOnFocusChangeListener((v, focused) -> {
            focus.to(focused ? 1 : 0);
            if (focused) selectScene(key);
        });
        row.setOnClickListener(v -> {
            collapseAllExcept(null);
            boolean next = !host.preferences.getBoolean(key, defaultVal);
            host.preferences.edit().putBoolean(key, next).apply();
            refresh.run();
            if (afterToggle != null) afterToggle.run();
            host.home.invalidate();
        });
        row.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) { v.requestFocus(); return true; }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) { v.performClick(); return true; }
            return true;
        });
        refresh.run();
        LayoutParams lp = new LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);
        addView(row, lp);
    }

    private void refreshPureToggle() {
        boolean on = host.preferences.getBoolean("ambient_pure_wallpaper", false);
        if (pureToggleValue != null) {
            pureToggleValue.setText(on ? "已开启 · 屏保隐藏时钟且不压暗" : "已关闭 · 屏保显示时钟");
        }
        if (pureToggleIcon != null) {
            ToggleDrawable td = new ToggleDrawable(on);
            td.setBounds(0, 0, dp(40), dp(24));
            pureToggleIcon.setImageDrawable(td);
        }
    }

    private void selectScene(String key) {
        scene = key;
        if (page != null) page.setPreviewScene(key);
        if (key.startsWith("recent_") && !recentPreviewLoaded) {
            recentPreviewLoaded = true;
            host.recents.load();
        }
    }

    private void action(String label, Runnable action, String key) {
        TextView row = new TextView(host);
        row.setText(label);
        row.setTextColor(Color.WHITE);
        row.setTextSize(13.5f);
        row.setPadding(dp(12), dp(12), dp(12), dp(12));
        row.setFocusable(true);
        row.setFocusableInTouchMode(true);
        GradientDrawable surface = TvDialog.background(0xFF232C37, dp(12));
        surface.setStroke(dp(1), 0x14FFFFFF);
        row.setBackground(surface);
        UiMotion focus = new UiMotion(row, 0, 30, value -> {
            surface.setColor((Integer) COLORS.evaluate(value, 0xFF232C37, 0xFF334A5E));
            surface.setStroke(dp(1), (Integer) COLORS.evaluate(value, 0x14FFFFFF, 0x55FFFFFF));
        });
        row.setOnFocusChangeListener((v, focused) -> {
            focus.to(focused ? 1 : 0);
            if (focused) selectScene(key);
        });
        row.setOnClickListener(v -> {
            collapseAllExcept(null);
            action.run();
        });
        LayoutParams lp = new LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);
        addView(row, lp);
    }

    private void confirmResetDefaults() {
        collapseAllExcept(null);
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("personalization_reset")
                .setTitle("恢复默认值？")
                .setPreview(scene)
                .setMessage("将恢复所有桌面卡片、时钟与屏保、壁纸压暗及最近任务参数为默认值，不影响已导入的壁纸和桌面应用顺序。")
                .setPositiveButton("恢复默认", (d, w) -> applyDefaults())
                .setNegativeButton("取消", null)
                .create());
    }

    private void applyDefaults() {
        boolean autoComposeWasOff = !host.preferences.getBoolean("auto_compose_tiles", true);
        SharedPreferences.Editor editor = host.preferences.edit();
        editor.putInt("focus_damping_mode", MotionSpring.MODE_STEADY);
        editor.putInt(FestiveDressPolicy.PREF_KEY, FestiveDressPolicy.MODE_AUTO_CHRISTMAS);
        editor.putInt("clock_style", 0);
        editor.putInt("clock_color_mode", 0);
        editor.putInt("weather_source", 0);
        editor.putInt("weather_precip_mode", 1);
        editor.putBoolean("ambient_pure_wallpaper", false);
        for (Map.Entry<String, Boolean> entry : boolDefaults.entrySet()) {
            editor.putBoolean(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<String, Integer> entry : defaults.entrySet()) {
            int def = "recent_duration".equals(entry.getKey()) ? 260 : entry.getValue();
            editor.putInt(entry.getKey(), def);
        }
        editor.apply();
        focusDamping.setValue(MotionSpring.MODE_STEADY);
        focusDamping.closeMenu(false);
        if (festiveDress != null) {
            festiveDress.setValue(FestiveDressPolicy.MODE_AUTO_CHRISTMAS);
            festiveDress.closeMenu(false);
        }
        clockStyle.setValue(0);
        clockStyle.closeMenu(false);
        clockColorMode.setValue(0);
        clockColorMode.closeMenu(false);
        weatherSource.setValue(0);
        weatherSource.closeMenu(false);
        weatherPrecipMode.setValue(1);
        weatherPrecipMode.closeMenu(false);
        refreshPureToggle();
        refreshLabelPreset();
        for (Runnable r : toggleRefreshes) r.run();
        for (Map.Entry<String, ParameterCard> entry : controls.entrySet()) {
            int def = "recent_duration".equals(entry.getKey()) ? 260 : defaults.get(entry.getKey());
            entry.getValue().setValue(def, false);
        }
        updateClockControls();
        if (host.weather != null) {
            host.home.setWeather(host.weather.current());
        }
        host.home.refreshAppearance();
        host.home.invalidate();
        if (autoComposeWasOff) host.loadApplications();
        host.screensaver.resume();
        host.toast("已恢复默认值");
    }

    void show(String group) {
        if (host.phone != null) host.phone.clearPreview();
        if (host.recents.visible) host.recents.close();
        if (host.appearanceSession != null) host.appearanceSession.finish(false);
        page = new TvDialog.Builder(host)
                .setPageId("personalization")
                .setTitle("Magic Desktop")
                .setPreview(scene)
                .setView(this)
                .setBackHandler(this::handleBack)
                .setInlineButton("恢复默认值", (d, w) -> confirmResetDefaults())
                .create();
        page.onReturn(() -> {
            refreshPureToggle();
            refreshLabelPreset();
            for (Runnable r : toggleRefreshes) r.run();
            updateClockControls();
        });
        page.onLeave(() -> {
            if (recentPreviewLoaded && !host.recents.visible) host.recents.cancelLoads();
        });
        host.showDialog(page);
        post(() -> {
            if (controls.containsKey(group)) {
                controls.get(group).focusHeader();
                return;
            }
            if ("clock".equals(group)) {
                clockStyle.focusHeading();
                return;
            }
            View heading = groups.get(group);
            int at = heading == null ? 0 : indexOfChild(heading) + 1;
            if (at < getChildCount()) {
                View target = getChildAt(at);
                if (target instanceof ParameterCard) ((ParameterCard) target).focusHeader();
                else target.requestFocus();
            }
        });
    }
}
