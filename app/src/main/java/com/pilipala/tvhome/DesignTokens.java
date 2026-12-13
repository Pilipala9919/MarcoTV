// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Centralized visual design tokens and canonical brand naming for Marco TV.
 * Pure Java constants (no Android runtime dependency) so host-side checks can verify directly.
 */
final class DesignTokens {
    private DesignTokens() {}

    // Canonical brand naming
    static final String BRAND_APP = "Marco TV";
    static final String BRAND_MAGIC_DESKTOP = "Magic Desktop";
    static final String BRAND_CONNECT = "Marco 互联";

    // Typography scale (1920x1080 design px)
    static final float TEXT_DISPLAY = 96f;
    static final float TEXT_TITLE = 40f;
    static final float TEXT_TILE_LABEL = 36f;
    static final float TEXT_HEADLINE = 34f;
    static final float TEXT_ROW_TITLE = 30f;
    static final float TEXT_BODY = 28f;
    static final float TEXT_CAPTION = 23f;

    // Corner radii (dp / design px)
    static final int RADIUS_S = 12;
    static final int RADIUS_M = 22;
    static final int RADIUS_L = 32;

    // Spacing (8pt grid)
    static final int SPACE_1 = 8;
    static final int SPACE_2 = 16;
    static final int SPACE_3 = 24;
    static final int SPACE_4 = 32;
    static final int SPACE_5 = 40;
    static final int SPACE_6 = 48;
    static final int SPACE_8 = 64;

    // Background layers 0-3
    static final int BG_LAYER_0 = 0xFF0A0D13;
    static final int BG_LAYER_1 = 0xFF0E121A;
    static final int BG_LAYER_1_MID = 0xFF121722;
    static final int BG_LAYER_1_END = 0xFF0C1018;
    static final int BG_LAYER_2 = 0xFF161B24;
    static final int BG_LAYER_2_INFO = 0xFF141923;
    static final int BG_LAYER_2_DIALOG = 0xFF171B23;
    static final int BG_LAYER_3 = 0xFF212835;
    static final int BG_LAYER_3_TRANSPARENT = 0x00212835;
    static final int BG_LAYER_3_ROW = 0xFF222733;
    static final int BG_LAYER_3_INPUT = 0xFF303642;

    // PanelWindow shade RGB channels
    static final int SHADE_SETTINGS_R = 11;
    static final int SHADE_SETTINGS_G = 14;
    static final int SHADE_SETTINGS_B = 20;
    static final int SHADE_CENTERED_R = 5;
    static final int SHADE_CENTERED_G = 7;
    static final int SHADE_CENTERED_B = 11;

    // Text hierarchy: primary / secondary / muted
    static final int TEXT_WHITE = 0xFFFFFFFF;
    static final int TEXT_PRIMARY = 0xFFEEF2F7;
    static final int TEXT_PRIMARY_SOFT = 0xFFE8EEF5;
    static final int TEXT_PRIMARY_DRAWER = 0xFFE5EDF4;
    static final int TEXT_PRIMARY_INFO = 0xFFE3EAF4;
    static final int TEXT_SECONDARY = 0xFFAAB4C4;
    static final int TEXT_SECONDARY_TAB = 0xFFB6C0D0;
    static final int TEXT_SECONDARY_BADGE = 0xFFB8C5D8;
    static final int TEXT_SECONDARY_BADGE_INIT = 0xFFB9C6D8;
    static final int TEXT_SECONDARY_SUB = 0xFF8A96A8;
    static final int TEXT_SECONDARY_INFO = 0xFF8C98AA;
    static final int TEXT_SECONDARY_HINT = 0xFF919BAD;
    static final int TEXT_MUTED = 0xFF7D899C;
    static final int TEXT_MUTED_SECTION = 0xFF818EA2;
    static final int TEXT_MUTED_BRAND = 0xFF8390A3;
    static final int TEXT_MUTED_HINT = 0xFF8993A4;
    static final int TEXT_MUTED_CHEVRON = 0xFF7B889C;
    static final int TEXT_MUTED_ROW_CHEVRON = 0xFF637085;
    static final int TEXT_MUTED_REMOTE = 0xFF697588;

    // Brand purple accent family (Marco TV Purple Stacked Cards)
    static final int ACCENT = 0xFF9E7DF3;
    static final int ACCENT_REAR_REST = 0xAA9E7DF3;
    static final int ACCENT_LIGHT = 0xFFB694F6;
    static final int ACCENT_LIGHT_GLOW = 0x38B694F6;
    static final int ACCENT_LILAC = 0xFFE5D2FF;
    static final int ACCENT_LILAC_STROKE = 0x99E5D2FF;
    static final int ACCENT_MID_REST = 0xC8C7A9FF;
    static final int ACCENT_MID_FOCUS = 0xE8D4BAFF;
    static final int ACCENT_IVORY_STROKE = 0xCCFFF8FF;
    static final int ACCENT_IVORY_REST = 0xF0FCF7FE;
    static final int ACCENT_DEEP = 0xFF8057D5;
    static final int ACCENT_DARK_INK = 0xFF6B46C1;
    static final int ACCENT_GLOW = 0xFFC4A8FF;
    static final int ACCENT_GLOW_SOFT = 0x30C4A8FF;
    static final int ACCENT_WAVE = 0xFFD2BCFF;
    static final int ACCENT_ICON_TOP = 0xFFB694F6;
    static final int ACCENT_ICON_BOTTOM = 0xFF8057D5;
    static final int ACCENT_BADGE_FG = 0xFFE2D0FF;
    static final int ACCENT_BADGE_BG = 0x269E7DF3;
    static final int ACCENT_BADGE_STROKE = 0x5E9E7DF3;
    static final int ACCENT_APPS_BADGE_FG = 0xFFB5B4FF;
    static final int ACCENT_APPS_BADGE_BG = 0x245E5CE6;
    static final int ACCENT_APPS_BADGE_STROKE = 0x555E5CE6;

    // Focus white & focus ink
    static final int FOCUS_WHITE = 0xFFF4F6FA;
    static final int FOCUS_WHITE_TRANSPARENT = 0x00F4F6FA;
    static final int FOCUS_INK = 0xFF101318;
    static final int FOCUS_SUB = 0xFF3E4857;
    static final int FOCUS_STROKE = 0xFFFFFFFF;
    static final int TRANSPARENT_WHITE = 0x00FFFFFF;

    // Semantic status colors: danger red, warning amber, caution gold, success green
    static final int DANGER = 0xFFFF453A;
    static final int DANGER_BG = 0x22FF453A;
    static final int DANGER_STROKE = 0x66FF453A;
    static final int WARNING = 0xFFFFB86C;
    static final int WARNING_BG = 0x22FFB86C;
    static final int WARNING_STROKE = 0x66FFB86C;
    static final int CAUTION = 0xFFFFD166;
    static final int CAUTION_BG = 0x22FFD166;
    static final int CAUTION_STROKE = 0x66FFD166;
    static final int SUCCESS = 0xFF34C759;
    static final int SUCCESS_FG = 0xFF63E69A;
    static final int SUCCESS_BG = 0x2234C759;
    static final int SUCCESS_STROKE = 0x6634C759;
    static final int ONLINE_DOT = 0xFF9FE0C4;
    static final int DUO_PROGRESS_LIMITED = 0xFFFFC078;
    static final int DUO_PROGRESS_TRACK = 0xFF8DE0BA;
    static final int DUO_PROGRESS_FILL = 0xFFABCFFF;

    // Neutral badge & sidebar selection stroke
    static final int BADGE_NEUTRAL_BG = 0x227D8CA3;
    static final int BADGE_NEUTRAL_STROKE = 0x447D8CA3;
    static final int SIDEBAR_SELECTED_STROKE = 0x3A667892;

    // Glass fills, strokes & dividers
    static final int GLASS_FILL = 0xCC141D29;
    static final int GLASS_PANEL_FILL = 0xB3101722;
    static final int GLASS_STROKE = 0x36FFFFFF;
    static final int GLASS_PANEL_STROKE = 0x38FFFFFF;
    static final int GLASS_GROUP_STROKE = 0x1AFFFFFF;
    static final int GLASS_DIALOG_STROKE = 0x22FFFFFF;
    static final int GLASS_DIVIDER = 0x14FFFFFF;
    static final int GLASS_DIVIDER_STRONG = 0x2EFFFFFF;
    static final int GLASS_PILL_LIGHT = 0x28FFFFFF;
    static final int GLASS_PILL_EXPANDED = 0x36FFFFFF;
    static final int GLASS_PILL_EXPANDED_STROKE = 0x4CFFFFFF;
    static final int GLASS_PILL_DARK = 0x22141A24;
    static final int GLASS_SHELF_STROKE_LIGHT = 0x4EFFFFFF;
    static final int GLASS_SHELF_STROKE_DARK = 0x42141A24;
    static final int GLASS_BRAND_DARK_STROKE = 0x44141A24;

    // Checked radio row in TvDialog
    static final int DIALOG_CHECKED_BG = 0xFF25354A;
    static final int DIALOG_CHECKED_TEXT = 0xFF8CCBFF;
    static final int DIALOG_CHECKED_FOCUSED_TEXT = 0xFF0A5FD1;
    static final int DIALOG_CHECKED_STROKE = 0x405AC8FA;

    // HomeView surface, card, playback, edge & shelf tokens
    static final int RGB_MASK = 0x00FFFFFF;
    static final int HOME_HEADER_MUTED_LIGHT = 0xC0FFFFFF;
    static final int HOME_HEADER_MUTED_DARK = 0xC8141A24;
    static final int HOME_ICON_BACK_LIGHT = 0xBBFFFFFF;
    static final int HOME_ICON_BACK_DARK = 0x9C141A24;
    static final int HOME_ICON_TV_LIGHT = 0xDDFFFFFF;
    static final int HOME_ICON_TV_DARK = 0xDD141A24;
    static final int HOME_EMPTY_LIGHT = 0xD6FFFFFF;
    static final int HOME_EMPTY_DARK = 0xCC141A24;
    static final int HOME_TEXT_SHADOW_LIGHT_BG = 0xB8FFFFFF;
    static final int HOME_TEXT_SHADOW_DARK_BG = 0x88000000;
    static final int HOME_SHELF_APPS_ACCENT_LIGHT = 0xFF7AD8FF;
    static final int HOME_SHELF_APPS_ACCENT_DARK = 0xFF1688D8;
    static final int HOME_SHELF_STAR_LIGHT = 0xFFFFE082;
    static final int HOME_SHELF_STAR_DARK = 0xFFD98800;

    static final int PLAYBACK_BG_REST = 0xDD182430;
    static final int PLAYBACK_BG_FOCUS = 0xF2DCE8EF;
    static final int PLAYBACK_FG_REST = 0xFFF1F5F8;
    static final int PLAYBACK_FG_FOCUS = 0xFF17232D;
    static final int PLAYBACK_SUB_REST = 0xB0F1F5F8;
    static final int PLAYBACK_SUB_FOCUS = 0xB017232D;

    static final int EDGE_PANEL_BG = 0xEE17222E;
    static final int EDGE_TITLE = 0xFFDCE8EE;
    static final int EDGE_FOCUS_BG = 0xFFE4F0F5;
    static final int EDGE_FOCUS_TEXT = 0xFF152331;
    static final int EDGE_REST_TEXT = 0xFFCDD7E0;
    static final int EDGE_HINT = 0xFFA1B3C3;

    static final int TILE_FALLBACK_BG = 0xFF243541;
    static final int TILE_EDGE_DARK_MIX = 0xFF060B12;
    static final int TILE_EDGE_DEFAULT = 0xFF0D1521;
    static final int TILE_EDGE_STROKE = 0x46FFFFFF;
    static final int TILE_COVER_GLYPH = 0xB8FFFFFF;
    static final int TILE_SHADOW_AMBIENT = 0x9A030712;
    static final int TILE_SHADOW_CONTACT = 0x78030712;

    static final int[] TILE_SURFACE_GRADIENT = {0x22FFFFFF, 0x0CFFFFFF, 0x00000000, 0x00000000, 0x28040A14};
    static final int[] TILE_SHEEN_GRADIENT = {0x24FFFFFF, 0x0AFFFFFF, 0x00000000};
    static final int[] TILE_RIM_GRADIENT = {0xF4FFFFFF, 0x76FFFFFF, 0x34FFFFFF};
    static final int[] TILE_DEPTH_GRADIENT = {0x38FFFFFF, 0x0CFFFFFF, 0x22FFFFFF, 0x08FFFFFF, 0x34FFFFFF};
    static final int[] SHELF_FADE_MASK_GRADIENT = {0x00000000, 0xFF000000};

    // AllAppsDrawer card & frosted-glass sheet tokens (0.22.3 style)
    static final int DRAWER_TILE_TOP = 0xFF304657;
    static final int DRAWER_TILE_BOTTOM = 0xFF202D3C;
    static final int DRAWER_TILE_FOCUS_STROKE = 0xFFC4E9F0;
    static final int DRAWER_BACKDROP_DIM = 0x99000000;
    static final int DRAWER_BG_BASE = 0xFF172431;
    static final int DRAWER_WALLPAPER_VEIL = 0x38080E18;
    static final int[] DRAWER_GLASS_GLAZE = {0x42FFFFFF, 0x22C9D9E8, 0x460F1F31};
    static final int DRAWER_GLASS_STROKE = 0x68F2F9FF;
    static final int DRAWER_TITLE_SHADOW = 0x98000000;
    static final int DRAWER_SUBTITLE_SHADOW = 0xCC000000;
    static final int DRAWER_HELP_SHADOW = 0xC0000000;
    static final int DRAWER_CAPTION_SHADOW = 0x90000000;
    static final int DRAWER_COUNT_TEXT = 0xFFEDF2F6;
    static final int DRAWER_STATUS_TEXT = 0xFFE6ECF1;
    static final int DRAWER_HELP_TEXT = 0xFFE6EDF2;
    static final int DRAWER_ACTION_BG_REST = 0x700D1721;
    static final int DRAWER_ACTION_BG_FOCUS = 0xFF446576;
    static final int DRAWER_CARD_RIM = 0xDDEBF6FF;
    static final int DRAWER_CARD_FALLBACK_TOP = 0xFF496678;
    static final int DRAWER_CARD_FALLBACK_BOTTOM = 0xFF293746;
    static final int DRAWER_CHIP_BG = 0x26FFFFFF;
    static final int DRAWER_CHIP_ACTIVE_BG = 0x409E7DF3;
    static final int DRAWER_CHIP_ACTIVE_STROKE = 0x99B694F6;
    static final int DRAWER_CHIP_STROKE = 0x28FFFFFF;
    static final int DRAWER_TILE_BG = 0xFF1D2836;
    static final int DRAWER_TILE_STROKE_REST = 0x24FFFFFF;
    static final int DRAWER_MENU_BG = 0xEE141C27;
    static final int DRAWER_MENU_STROKE = 0x38FFFFFF;
    static final int COVER_BLUE = 0xFF183857;
    static final int COVER_GREEN = 0xFF194A43;
    static final int COVER_AMBER = 0xFF63432C;
    static final int COVER_PURPLE = 0xFF302D45;

    // F4 Home folder tile & in-place overlay tokens
    static final int FOLDER_TILE_BG = 0xCC1B2433;
    static final int FOLDER_TILE_STROKE = 0x44FFFFFF;
    static final int FOLDER_EMPTY_SLOT = 0x22FFFFFF;
    static final int FOLDER_COUNT_BG = 0xC8101722;
    static final int FOLDER_HOVER_FILL = 0x339E7DF3;
    static final int FOLDER_HOVER_RING = 0xFF9E7DF3;
    static final int FOLDER_HOVER_RING_TRACK = 0x44FFFFFF;
    static final int FOLDER_OVERLAY_DIM = 0x8A070B12;
    static final int FOLDER_OVERLAY_BG = 0xE6141C29;
    static final int FOLDER_OVERLAY_STROKE = 0x42FFFFFF;
}
