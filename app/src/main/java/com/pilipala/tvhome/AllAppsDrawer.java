// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ArgbEvaluator;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.text.Collator;
import java.util.*;

/**
 * Fullscreen blurred-backdrop All Apps drawer with 6-column 16:9 tiles reusing ArtworkCache and
 * V2 TileComposer caches (never retaining per-Entry 640x360 Bitmap copies) and HomeView-consistent
 * focus effects, top filter capsules, and Menu-key ChoiceMenu.
 */
final class AllAppsDrawer {
    final MainActivity host;
    int generation;
    private int activeFilter = AllAppsDrawerModel.FILTER_ALL;
    private DrawerRootView activeRoot;
    private View activeLoadingView;
    private final StabilityGuards.BackdropVersionTracker backdropTracker = new StabilityGuards.BackdropVersionTracker();
    /** Byte-bounded fallback cache used only when ArtworkCache disables memory retention. */
    private int lowMemoryTileWidth = AllAppsDrawerModel.LOW_MEMORY_DEFAULT_TILE_WIDTH;
    private int lowMemoryTileHeight = AllAppsDrawerModel.LOW_MEMORY_DEFAULT_TILE_HEIGHT;
    private final DrawerFallbackCache fallbackCache = new DrawerFallbackCache(
            AllAppsDrawerModel.lowMemoryFallbackCacheMaxBytes(
                    0, 0,
                    AllAppsDrawerModel.LOW_MEMORY_DEFAULT_TILE_WIDTH,
                    AllAppsDrawerModel.LOW_MEMORY_DEFAULT_TILE_HEIGHT,
                    Runtime.getRuntime().maxMemory()));

    AllAppsDrawer(MainActivity h) {
        host = h;
    }

    static final class Entry {
        String label, id;
        Intent intent;
        ResolveInfo resolveInfo;
        String coverStyle;
        boolean declaredBanner;
        long packageUpdateTime;
        String artworkKey;
        String iconKey;
        boolean banner;
        boolean tvApp;
        boolean hidden;
        int tint;
        String glyph;
        String composedKey;
        boolean lean;
        boolean autoCompose;
    }

    int dp(float n) {
        return Math.round(n * host.getResources().getDisplayMetrics().density);
    }

    void notifyWallpaperChanged(int wallpaperGeneration) {
        if (backdropTracker.onGenerationChanged(wallpaperGeneration)) {
            if (activeRoot != null && activeRoot.isAttachedToWindow()) {
                activeRoot.invalidate();
            }
            if (activeLoadingView != null && activeLoadingView.isAttachedToWindow()) {
                activeLoadingView.invalidate();
            }
        }
    }

    void show() {
        activeFilter = AllAppsDrawerModel.FILTER_ALL;
        final int request = ++generation;
        final int epoch = host.menuEpoch;
        FrameLayout loadingView = new FrameLayout(host) {
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                drawBlurredBackdrop(canvas);
            }
        };
        activeLoadingView = loadingView;
        loadingView.setWillNotDraw(false);
        TextView loadingText = new TextView(host);
        loadingText.setText("全部应用 · 正在读取…");
        loadingText.setTextColor(DesignTokens.TEXT_PRIMARY_DRAWER);
        loadingText.setTextSize(18f);
        loadingText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        loadingView.addView(loadingText, lp);
        TvDialog loadingDialog = new TvDialog.Builder(host)
                .setPageId("all_apps")
                .fullscreen()
                .setTitle("全部应用")
                .setView(loadingView)
                .create();
        loadingDialog.onLeave(() -> {
            if (activeLoadingView == loadingView) activeLoadingView = null;
        });
        host.showDialog(loadingDialog);

        final boolean autoCompose = host.appearance().getBoolean("auto_compose_tiles", true);
        final boolean lean = !ArtworkCache.retainsMemory() || ArtworkCache.lean(host);
        host.loader.execute(() -> {
            ArrayList<Entry> entries = new ArrayList<>();
            HashSet<String> seen = new HashSet<>();
            PackageManager pm = host.getPackageManager();
            try {
                for (String category : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
                    boolean leanbackCategory = Intent.CATEGORY_LEANBACK_LAUNCHER.equals(category);
                    for (ResolveInfo info : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
                        if (request != generation || epoch != host.menuEpoch || host.isDestroyed()) break;
                        ActivityInfo a = info.activityInfo;
                        if (a == null || !AppEntries.launchable(host, a)
                                || a.packageName.equals(host.getPackageName())
                                || !seen.add(a.packageName)) {
                            continue;
                        }
                        Entry e = new Entry();
                        e.id = a.packageName;
                        e.resolveInfo = info;
                        String rawLabel = String.valueOf(info.loadLabel(pm));
                        e.label = host.cards.name(e.id, rawLabel);
                        e.intent = new Intent(Intent.ACTION_MAIN)
                                .setComponent(new ComponentName(a.packageName, a.name))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                        e.tvApp = leanbackCategory
                                || "com.xiaomi.mitv.tvplayer".equals(e.id)
                                || "com.mitv.tvplayer".equals(e.id);
                        e.hidden = host.cards.contains("hidden", e.id);
                        e.lean = lean;
                        e.autoCompose = autoCompose;
                        prepareEntryScanMetadata(pm, info, e, autoCompose);
                        entries.add(e);
                    }
                }
                Collator order = Collator.getInstance(Locale.CHINA);
                Collections.sort(entries, (a, b) -> order.compare(a.label, b.label));
            } catch (RuntimeException failure) {
                host.handler.post(() -> {
                    if (request == generation && epoch == host.menuEpoch && host.isPage("all_apps")) {
                        host.showDialog(new TvDialog.Builder(host)
                                .setPageId("all_apps")
                                .centered()
                                .setTitle("全部应用")
                                .setMessage("读取失败，请返回后重新打开。")
                                .create());
                    }
                });
                return;
            }
            host.handler.post(() -> {
                if (request != generation || host.isDestroyed() || epoch != host.menuEpoch || !host.isPage("all_apps")) {
                    return;
                }
                int tileW = computeDisplayedTileWidthPx();
                lowMemoryTileWidth = AllAppsDrawerModel.lowMemoryTileWidth(tileW);
                lowMemoryTileHeight = AllAppsDrawerModel.lowMemoryTileHeight(tileW);
                resolveEntryArtworkKeysOnMainThread(entries);
                present(entries, request, epoch);
            });
        });
    }

    private static boolean hasDeclaredBanner(ResolveInfo info) {
        if (info == null || info.activityInfo == null) return false;
        ActivityInfo ai = info.activityInfo;
        return ai.banner != 0 || (ai.applicationInfo != null && ai.applicationInfo.banner != 0);
    }

    /** Collects lightweight scan metadata on background thread without writing artworkKey off the main thread. */
    private void prepareEntryScanMetadata(PackageManager pm, ResolveInfo info, Entry e, boolean autoCompose) {
        String coverStyle = host.cards.cover(e.id);
        e.coverStyle = coverStyle;
        if ("image".equals(coverStyle)) {
            e.banner = true;
            return;
        }
        if (!"original".equals(coverStyle)) {
            e.banner = false;
            e.tint = coverTint(coverStyle);
            e.glyph = "\ue5c3";
            return;
        }
        e.declaredBanner = hasDeclaredBanner(info);
        e.banner = true;
        if (autoCompose) {
            e.packageUpdateTime = packageUpdateTime(pm, e.id);
        }
    }

    private int computeDisplayedTileWidthPx() {
        int screenW = host.getResources().getDisplayMetrics().widthPixels;
        int usableW = Math.max(dp(480), screenW - dp(76));
        int colGap = dp(10);
        return Math.max(dp(96), (usableW - colGap * AllAppsDrawerModel.COLUMNS) / AllAppsDrawerModel.COLUMNS);
    }

    /** Resolves and assigns artworkKey/composedKey/iconKey strictly on the main thread. */
    private void resolveEntryArtworkKeysOnMainThread(List<Entry> entries) {
        int lowW = lowMemoryTileWidth;
        int lowH = lowMemoryTileHeight;
        for (Entry e : entries) {
            if ("image".equals(e.coverStyle)) {
                String baseCoverKey = "cover:" + e.id;
                if (e.lean && !(ArtworkCache.retainsMemory() && ArtworkCache.get(baseCoverKey) != null)) {
                    e.artworkKey = baseCoverKey + ":" + lowW;
                } else {
                    e.artworkKey = baseCoverKey;
                }
                e.composedKey = null;
                e.iconKey = null;
            } else if (!"original".equals(e.coverStyle)) {
                e.artworkKey = null;
                e.composedKey = null;
                e.iconKey = null;
            } else {
                String sharedBannerKey = "pkg:" + e.id + ":banner";
                if (ArtworkCache.retainsMemory() && ArtworkCache.get(sharedBannerKey) != null) {
                    e.artworkKey = sharedBannerKey;
                    e.composedKey = null;
                    e.iconKey = null;
                } else if (e.declaredBanner) {
                    e.artworkKey = e.lean ? (sharedBannerKey + ":" + lowW + "x" + lowH) : sharedBannerKey;
                    e.composedKey = null;
                    e.iconKey = null;
                } else if (e.autoCompose) {
                    e.composedKey = e.lean
                            ? TileComposer.cacheKey(e.id, e.label, e.packageUpdateTime, lowW, lowH)
                            : TileComposer.cacheKey(e.id, e.label, e.packageUpdateTime, false);
                    e.artworkKey = e.composedKey;
                    e.iconKey = "pkg:" + e.id + ":icon";
                } else {
                    e.artworkKey = e.lean
                            ? ("pkg:" + e.id + ":legacy:" + lowW + "x" + lowH)
                            : ("pkg:" + e.id + ":legacy");
                    e.composedKey = null;
                    e.iconKey = null;
                }
            }
        }
    }

    private void ensureLowRamFallbackCacheCapacity(int viewportHeightPx, int rowHeightPx, int displayedTileW) {
        int targetW = AllAppsDrawerModel.lowMemoryTileWidth(displayedTileW);
        int targetH = AllAppsDrawerModel.lowMemoryTileHeight(displayedTileW);
        lowMemoryTileWidth = targetW;
        lowMemoryTileHeight = targetH;
        int maxBytes = AllAppsDrawerModel.lowMemoryFallbackCacheMaxBytes(
                viewportHeightPx, rowHeightPx, targetW, targetH, Runtime.getRuntime().maxMemory());
        fallbackCache.resize(maxBytes);
    }

    private Bitmap lookupCachedBitmap(String key, boolean isIcon) {
        return fallbackCache.get(key);
    }

    private void storeCachedTile(String key, Bitmap bmp) {
        fallbackCache.put(key, bmp);
    }

    private void storeCachedIcon(String key, Bitmap bmp) {
        fallbackCache.put(key, bmp);
    }

    private void evictTransientIcon(String key) {
        fallbackCache.remove(key);
    }

    void clearLowRamFallback() {
        fallbackCache.clear();
    }

    private static int coverTint(String style) {
        if ("blue".equals(style)) return DesignTokens.COVER_BLUE;
        if ("green".equals(style)) return DesignTokens.COVER_GREEN;
        if ("amber".equals(style)) return DesignTokens.COVER_AMBER;
        return DesignTokens.COVER_PURPLE;
    }

    private static long packageUpdateTime(PackageManager pm, String packageName) {
        try {
            return pm.getPackageInfo(packageName, 0).lastUpdateTime;
        } catch (Exception ignored) {
            return 0L;
        }
    }

    private static Drawable loadHighResDrawable(PackageManager pm, ResolveInfo resolve, boolean banner) {
        try {
            ActivityInfo ai = resolve.activityInfo;
            int resId = banner
                    ? (ai.banner != 0 ? ai.banner : ai.applicationInfo.banner)
                    : (ai.icon != 0 ? ai.icon : ai.applicationInfo.icon);
            if (resId != 0) {
                android.content.res.Resources res = pm.getResourcesForApplication(ai.applicationInfo);
                Drawable hi = res.getDrawableForDensity(resId, android.util.DisplayMetrics.DENSITY_XXXHIGH, null);
                if (hi != null) return hi;
            }
        } catch (Throwable ignored) {}
        try {
            return banner ? resolve.activityInfo.loadBanner(pm) : resolve.loadIcon(pm);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void drawBlurredBackdrop(Canvas canvas) {
        if (host.home != null) {
            int gen = host.wallpaperGeneration();
            int w = canvas.getWidth();
            int h = canvas.getHeight();
            if (backdropTracker.needsRegeneration(gen, w, h)) {
                host.home.overviewRenderer.syncWallpaperGeneration(gen);
                backdropTracker.markGenerated(gen, w, h);
            }
            host.home.overviewRenderer.drawBackdrop(canvas, DesignTokens.DRAWER_BACKDROP_DIM);
        } else {
            canvas.drawColor(DesignTokens.BG_LAYER_0);
        }
    }

    void present(ArrayList<Entry> entries, final int request, final int epoch) {
        final DrawerRootView root = new DrawerRootView(entries, request, epoch);
        activeRoot = root;
        activeLoadingView = null;

        TvDialog dialog = new TvDialog.Builder(host)
                .setPageId("all_apps")
                .fullscreen()
                .setTitle(AllAppsDrawerModel.titleText(entries.size()))
                .setView(root)
                .setBackHandler(root::handleBack)
                .setKeyHandler(root::handleKey)
                .create();
        dialog.onReturn(() -> {
            root.refreshHiddenFlags();
            root.invalidate();
        });
        dialog.onLeave(() -> {
            if (!host.dialogs.hasPage("all_apps")) {
                if (activeRoot == root) activeRoot = null;
                clearLowRamFallback();
            }
        });
        host.showDialog(dialog);
    }

    final class DrawerRootView extends FrameLayout {
        private final ArgbEvaluator colors = new ArgbEvaluator();
        private final ArrayList<Entry> allEntries;
        private final TextView titleView;
        private final TextView[] filterChips = new TextView[AllAppsDrawerModel.FILTER_LABELS.length];
        private final GradientDrawable[] chipBgs = new GradientDrawable[AllAppsDrawerModel.FILTER_LABELS.length];
        private final int[] chipIds = new int[AllAppsDrawerModel.FILTER_LABELS.length];
        private final MotionScrollView scrollView;
        private final FrameLayout gridHost;
        final GridLayout grid;
        private final TextView emptyView;
        private final FrameLayout menuOverlay;
        private final ChoiceMenu moreMenu;
        private final HashMap<String, TileCellView> visibleCells = new HashMap<>();
        private final HashSet<String> loadingArtworkIds = new HashSet<>();
        private final HashSet<String> missingArtworkIds = new HashSet<>();
        private final int requestId;
        private final int requestEpoch;
        private int rowHeightPx;
        private int displayedTileWidthPx;
        private View focusBeforeMenu;

        DrawerRootView(ArrayList<Entry> entries, int requestId, int requestEpoch) {
            super(host);
            this.allEntries = entries;
            this.requestId = requestId;
            this.requestEpoch = requestEpoch;
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
            setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);

            LinearLayout content = new LinearLayout(host);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setClipChildren(false);
            content.setClipToPadding(false);
            content.setPadding(dp(34), dp(22), dp(34), dp(22));
            addView(content, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            // Top header bar: Title ("全部应用 · N") + Filter capsules + top-right hint ("菜单键：更多")
            LinearLayout topBar = new LinearLayout(host);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);
            topBar.setClipChildren(false);
            topBar.setClipToPadding(false);
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            barLp.bottomMargin = dp(16);
            content.addView(topBar, barLp);

            titleView = new TextView(host);
            titleView.setTextColor(DesignTokens.TEXT_WHITE);
            titleView.setTextSize(21f);
            titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            titleView.setIncludeFontPadding(false);
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            titleLp.rightMargin = dp(22);
            topBar.addView(titleView, titleLp);

            LinearLayout chipsRow = new LinearLayout(host);
            chipsRow.setOrientation(LinearLayout.HORIZONTAL);
            chipsRow.setGravity(Gravity.CENTER_VERTICAL);
            chipsRow.setClipChildren(false);
            for (int i = 0; i < AllAppsDrawerModel.FILTER_LABELS.length; i++) {
                final int filterIndex = i;
                chipIds[i] = View.generateViewId();
                TextView chip = new TextView(host);
                chip.setId(chipIds[i]);
                chip.setText(AllAppsDrawerModel.FILTER_LABELS[i]);
                chip.setTextSize(13f);
                chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                chip.setIncludeFontPadding(false);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(14), dp(7), dp(14), dp(7));
                chip.setFocusable(true);
                chip.setFocusableInTouchMode(true);
                chip.setClickable(true);
                chip.setContentDescription("筛选：" + AllAppsDrawerModel.FILTER_LABELS[i]);
                GradientDrawable bg = TvDialog.background(DesignTokens.DRAWER_CHIP_BG, dp(18));
                bg.setStroke(dp(1), DesignTokens.DRAWER_CHIP_STROKE);
                chip.setBackground(bg);
                chipBgs[i] = bg;
                filterChips[i] = chip;
                UiMotion focusMotion = new UiMotion(chip, 0, 28, progress -> updateChipStyle(filterIndex, progress));
                chip.setOnFocusChangeListener((v, focused) -> focusMotion.to(focused ? 1f : 0f));
                chip.setOnClickListener(v -> {
                    if (activeFilter != filterIndex) {
                        activeFilter = filterIndex;
                        refreshChips();
                        rebuildGrid(false);
                    }
                });
                chip.setOnTouchListener((v, event) -> {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) { v.requestFocus(); return true; }
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) { v.performClick(); return true; }
                    return true;
                });
                LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cLp.rightMargin = dp(8);
                chipsRow.addView(chip, cLp);
            }
            for (int i = 0; i < filterChips.length; i++) {
                if (i > 0) filterChips[i].setNextFocusLeftId(chipIds[i - 1]);
                if (i + 1 < filterChips.length) filterChips[i].setNextFocusRightId(chipIds[i + 1]);
            }
            topBar.addView(chipsRow, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView menuHint = new TextView(host);
            menuHint.setText(AllAppsDrawerModel.MENU_HINT);
            menuHint.setTextColor(DesignTokens.TEXT_SECONDARY_HINT);
            menuHint.setTextSize(12.5f);
            menuHint.setIncludeFontPadding(false);
            topBar.addView(menuHint, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            // Scrollable 6-column 16:9 tile grid
            scrollView = new MotionScrollView(host);
            scrollView.setVerticalScrollBarEnabled(false);
            scrollView.setFillViewport(true);
            scrollView.setClipChildren(false);
            scrollView.setClipToPadding(false);
            scrollView.setPadding(dp(4), dp(8), dp(4), dp(14));

            gridHost = new FrameLayout(host);
            gridHost.setClipChildren(false);
            gridHost.setClipToPadding(false);

            grid = new GridLayout(host);
            grid.setColumnCount(AllAppsDrawerModel.COLUMNS);
            grid.setOrientation(GridLayout.HORIZONTAL);
            grid.setFocusable(false);
            grid.setClipChildren(false);
            grid.setClipToPadding(false);
            gridHost.addView(grid, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            emptyView = new TextView(host);
            emptyView.setText("当前筛选下暂无应用");
            emptyView.setTextColor(DesignTokens.TEXT_SECONDARY);
            emptyView.setTextSize(15f);
            emptyView.setGravity(Gravity.CENTER);
            emptyView.setVisibility(GONE);
            gridHost.addView(emptyView, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(180), Gravity.CENTER));

            scrollView.addView(gridHost, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            scrollView.setScrollListener(this::scheduleVisibleArtworkLoads);
            scrollView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int viewportH = b - t;
                if (viewportH > 0 && rowHeightPx > 0) {
                    ensureLowRamFallbackCacheCapacity(viewportH, rowHeightPx, displayedTileWidthPx);
                    scheduleVisibleArtworkLoads();
                }
            });
            content.addView(scrollView, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            // Menu-key ChoiceMenu overlay anchored top-right
            menuOverlay = new FrameLayout(host);
            menuOverlay.setVisibility(GONE);
            menuOverlay.setClickable(true);
            menuOverlay.setOnClickListener(v -> closeMoreMenu());

            LinearLayout menuCard = new LinearLayout(host);
            menuCard.setOrientation(LinearLayout.VERTICAL);
            menuCard.setPadding(dp(12), dp(12), dp(12), dp(12));
            GradientDrawable menuBg = TvDialog.background(DesignTokens.DRAWER_MENU_BG, dp(DesignTokens.RADIUS_M));
            menuBg.setStroke(dp(1), DesignTokens.DRAWER_MENU_STROKE);
            menuCard.setBackground(menuBg);

            moreMenu = new ChoiceMenu(host, "更多操作", AllAppsDrawerModel.MENU_OPTIONS, 0, v -> {}, () -> {});
            moreMenu.setOnOptionConfirmed(index -> {
                closeMoreMenu();
                if (index == AllAppsDrawerModel.MENU_OPTION_OTHER_ENTRIES) {
                    host.library.show();
                } else if (index == AllAppsDrawerModel.MENU_OPTION_APP_MANAGER) {
                    host.navigator.appManager();
                }
            });
            menuCard.addView(moreMenu, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            LayoutParams cardLp = new LayoutParams(dp(250), ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.RIGHT);
            cardLp.topMargin = dp(64);
            cardLp.rightMargin = dp(34);
            menuOverlay.addView(menuCard, cardLp);
            addView(menuOverlay, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            refreshChips();
            rebuildGrid(true);
        }

        private void updateChipStyle(int index, float focusProgress) {
            boolean active = index == activeFilter;
            int restBg = active ? DesignTokens.DRAWER_CHIP_ACTIVE_BG : DesignTokens.DRAWER_CHIP_BG;
            int restStroke = active ? DesignTokens.DRAWER_CHIP_ACTIVE_STROKE : DesignTokens.DRAWER_CHIP_STROKE;
            int restText = active ? DesignTokens.TEXT_WHITE : DesignTokens.TEXT_PRIMARY_DRAWER;
            chipBgs[index].setColor((Integer) colors.evaluate(focusProgress, restBg, DesignTokens.FOCUS_WHITE));
            chipBgs[index].setStroke(dp(1), (Integer) colors.evaluate(focusProgress, restStroke, DesignTokens.FOCUS_STROKE));
            filterChips[index].setTextColor((Integer) colors.evaluate(focusProgress, restText, DesignTokens.FOCUS_INK));
        }

        private void refreshChips() {
            for (int i = 0; i < filterChips.length; i++) {
                updateChipStyle(i, filterChips[i].hasFocus() ? 1f : 0f);
            }
        }

        void refreshHiddenFlags() {
            boolean changed = false;
            for (Entry e : allEntries) {
                boolean nowHidden = host.cards.contains("hidden", e.id);
                if (nowHidden != e.hidden) {
                    e.hidden = nowHidden;
                    changed = true;
                }
            }
            if (changed && activeFilter == AllAppsDrawerModel.FILTER_HIDDEN) {
                rebuildGrid(false);
            }
        }

        void invalidateArtworkForPackage(String packageName) {
            TileCellView cell = visibleCells.get(packageName);
            if (cell != null) {
                cell.invalidate();
            }
        }

        private int effectiveViewportHeight() {
            int measured = scrollView.getHeight();
            if (measured > 0) return measured;
            return Math.max(Math.max(1, rowHeightPx), host.getResources().getDisplayMetrics().heightPixels - dp(96));
        }

        boolean isCellVisible(TileCellView cell) {
            if (cell == null || cell.getParent() != grid) return false;
            int viewportH = effectiveViewportHeight();
            int baseOffset = gridHost.getTop() + grid.getTop();
            int cellTop = baseOffset + cell.getTop();
            int cellBottom = baseOffset + cell.getBottom();
            if (cellBottom <= cellTop) return false;
            return AllAppsDrawerModel.isCellVisibleInViewport(cellTop, cellBottom, scrollView.getScrollY(), viewportH);
        }

        void scheduleVisibleArtworkLoads() {
            if (!AllAppsDrawerModel.canDispatchArtworkRequest(loadingArtworkIds.size())) return;
            int count = grid.getChildCount();
            for (int i = 0; i < count; i++) {
                if (!AllAppsDrawerModel.canDispatchArtworkRequest(loadingArtworkIds.size())) break;
                View child = grid.getChildAt(i);
                if (child instanceof TileCellView) {
                    TileCellView cell = (TileCellView) child;
                    if (isCellVisible(cell)) {
                        requestArtworkIfNeeded(cell, cell.entry);
                    }
                }
            }
        }

        private void applyEntryKeysOnMainThread(Entry e, String artworkKey, String composedKey, String iconKey, int tint) {
            e.artworkKey = artworkKey;
            e.composedKey = composedKey;
            e.iconKey = iconKey;
            if (tint != 0) e.tint = tint;
        }

        void requestArtworkIfNeeded(final TileCellView cell, final Entry e) {
            if (cell == null || e == null || e.artworkKey == null) return;
            if (!isCellVisible(cell)) return;
            if (lookupCachedBitmap(e.artworkKey, false) != null) return;
            if (!AllAppsDrawerModel.canDispatchArtworkRequest(loadingArtworkIds.size())) return;
            if (missingArtworkIds.contains(e.id) || !loadingArtworkIds.add(e.id)) return;

            final String pkgId = e.id;
            final String label = e.label;
            final String coverStyle = e.coverStyle;
            final ResolveInfo resolveInfo = e.resolveInfo;
            final boolean autoCompose = e.autoCompose;
            final boolean lean = e.lean;
            final int targetW = lean ? lowMemoryTileWidth : TileComposer.RICH_WIDTH;
            final int targetH = lean ? lowMemoryTileHeight : TileComposer.RICH_HEIGHT;
            final long knownUpdateTime = e.packageUpdateTime;
            final String startArtworkKey = e.artworkKey;
            final String startComposedKey = e.composedKey;
            final String startIconKey = e.iconKey;

            host.loader.execute(() -> {
                if (host.isDestroyed() || requestId != generation || requestEpoch != host.menuEpoch) {
                    host.handler.post(() -> {
                        loadingArtworkIds.remove(pkgId);
                        scheduleVisibleArtworkLoads();
                    });
                    return;
                }
                Bitmap resolved = null;
                boolean composePending = false;
                String resolvedArtworkKey = startArtworkKey;
                String resolvedComposedKey = startComposedKey;
                String resolvedIconKey = startIconKey;
                int resolvedTint = 0;
                try {
                    PackageManager pm = host.getPackageManager();
                    if ("image".equals(coverStyle)) {
                        resolved = lean ? host.cards.loadImage(pkgId, targetW) : host.cards.loadImage(pkgId);
                        if (resolved != null) storeCachedTile(resolvedArtworkKey, resolved);
                    } else if ("original".equals(coverStyle)) {
                        if (resolvedArtworkKey.startsWith("pkg:" + pkgId + ":banner")) {
                            resolved = ArtworkCache.get(resolvedArtworkKey);
                            if (resolved == null && resolveInfo != null) {
                                Drawable bannerArt = loadHighResDrawable(pm, resolveInfo, true);
                                if (bannerArt != null) {
                                    Bitmap bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
                                    bmp.setHasMipMap(true);
                                    Canvas c = new Canvas(bmp);
                                    bannerArt.setBounds(0, 0, targetW, targetH);
                                    bannerArt.draw(c);
                                    storeCachedTile(resolvedArtworkKey, bmp);
                                    resolved = bmp;
                                }
                            }
                            if (resolved == null) {
                                // Declared banner failed to load: compute fallback keys locally; write to Entry ONLY on main thread.
                                if (autoCompose) {
                                    long updatedAt = knownUpdateTime != 0L ? knownUpdateTime : packageUpdateTime(pm, pkgId);
                                    resolvedComposedKey = lean
                                            ? TileComposer.cacheKey(pkgId, label, updatedAt, targetW, targetH)
                                            : TileComposer.cacheKey(pkgId, label, updatedAt, false);
                                    resolvedArtworkKey = resolvedComposedKey;
                                    resolvedIconKey = "pkg:" + pkgId + ":icon";
                                } else {
                                    resolvedComposedKey = null;
                                    resolvedArtworkKey = lean
                                            ? ("pkg:" + pkgId + ":legacy:" + targetW + "x" + targetH)
                                            : ("pkg:" + pkgId + ":legacy");
                                    resolvedIconKey = null;
                                }
                            }
                        }
                        if (resolved == null && autoCompose && resolvedComposedKey != null) {
                            Bitmap composed = ArtworkCache.get(resolvedComposedKey);
                            if (composed == null) composed = ArtworkCache.getDisk(pkgId, resolvedComposedKey);
                            if (composed != null) {
                                storeCachedTile(resolvedComposedKey, composed);
                                resolved = composed;
                            } else if (resolveInfo != null) {
                                Drawable icon = loadHighResDrawable(pm, resolveInfo, false);
                                if (icon != null) {
                                    Bitmap iconBitmap = TileComposer.rasterizeIcon(icon);
                                    if (iconBitmap != null) {
                                        resolvedTint = TileComposer.extractDominant(iconBitmap);
                                        if (resolvedIconKey != null) storeCachedIcon(resolvedIconKey, iconBitmap);
                                        composePending = true;
                                        final String targetArtworkKey = resolvedArtworkKey;
                                        final String targetComposedKey = resolvedComposedKey;
                                        final String targetIconKey = resolvedIconKey;
                                        final int targetTint = resolvedTint;
                                        host.handler.post(() -> {
                                            if (host.isDestroyed() || requestId != generation || requestEpoch != host.menuEpoch) return;
                                            applyEntryKeysOnMainThread(e, targetArtworkKey, targetComposedKey, targetIconKey, targetTint);
                                            invalidateArtworkForPackage(pkgId);
                                        });
                                        TileComposer.composeAsync(pkgId, targetComposedKey, iconBitmap, label, targetW, targetH,
                                                finished -> host.handler.post(() -> {
                                                    loadingArtworkIds.remove(pkgId);
                                                    evictTransientIcon(targetIconKey);
                                                    if (host.isDestroyed() || requestId != generation || requestEpoch != host.menuEpoch) return;
                                                    applyEntryKeysOnMainThread(e, targetArtworkKey, targetComposedKey, targetIconKey, targetTint);
                                                    if (finished != null) storeCachedTile(targetComposedKey, finished);
                                                    else missingArtworkIds.add(pkgId);
                                                    invalidateArtworkForPackage(pkgId);
                                                    scheduleVisibleArtworkLoads();
                                                }));
                                    }
                                }
                            }
                        } else if (resolved == null && !autoCompose) {
                            Bitmap legacy = ArtworkCache.get(resolvedArtworkKey);
                            if (legacy == null && resolveInfo != null) {
                                Drawable icon = loadHighResDrawable(pm, resolveInfo, false);
                                if (icon != null) {
                                    legacy = ArtworkStyle.card(icon, targetW, targetH);
                                    if (legacy != null) storeCachedTile(resolvedArtworkKey, legacy);
                                }
                            }
                            resolved = legacy;
                        }
                    }
                } catch (Exception | OutOfMemoryError ignored) {
                    resolved = null;
                }
                if (!composePending) {
                    final boolean loaded = resolved != null;
                    final String finalArtworkKey = resolvedArtworkKey;
                    final String finalComposedKey = resolvedComposedKey;
                    final String finalIconKey = resolvedIconKey;
                    final int finalTint = resolvedTint;
                    host.handler.post(() -> {
                        loadingArtworkIds.remove(pkgId);
                        if (!loaded) missingArtworkIds.add(pkgId);
                        if (!host.isDestroyed() && requestId == generation && requestEpoch == host.menuEpoch) {
                            applyEntryKeysOnMainThread(e, finalArtworkKey, finalComposedKey, finalIconKey, finalTint);
                            invalidateArtworkForPackage(pkgId);
                            scheduleVisibleArtworkLoads();
                        }
                    });
                }
            });
        }

        private void rebuildGrid(boolean focusFirstTile) {
            grid.removeAllViews();
            visibleCells.clear();

            ArrayList<Entry> filtered = new ArrayList<>();
            for (Entry e : allEntries) {
                if (AllAppsDrawerModel.matchesFilter(e.tvApp, e.hidden, activeFilter)) {
                    filtered.add(e);
                }
            }
            titleView.setText(AllAppsDrawerModel.titleText(filtered.size()));
            emptyView.setVisibility(filtered.isEmpty() ? VISIBLE : GONE);

            int tileW = computeDisplayedTileWidthPx();
            int artH = AllAppsDrawerModel.tileHeightForWidth(tileW);
            int labelH = dp(24);
            int cellH = artH + labelH + dp(10);
            displayedTileWidthPx = tileW;
            rowHeightPx = cellH + dp(10);
            ensureLowRamFallbackCacheCapacity(effectiveViewportHeight(), rowHeightPx, tileW);

            int[] ids = new int[filtered.size()];
            for (int i = 0; i < ids.length; i++) ids[i] = View.generateViewId();

            int activeChipId = chipIds[AllAppsDrawerModel.clampFilter(activeFilter)];
            for (int i = 0; i < filterChips.length; i++) {
                filterChips[i].setNextFocusDownId(ids.length > 0 ? ids[0] : View.NO_ID);
            }

            float focusScale = Math.min(0.10f, Math.max(0.04f, host.home.appearanceCache.focusScale * 0.55f));
            float surfaceStrength = host.home.appearanceCache.surfaceStrength;
            float baseRadius = Math.max(dp(6), Math.min(dp(16), host.home.appearanceCache.cardRadius * 0.42f * host.getResources().getDisplayMetrics().density / 2f));

            for (int i = 0; i < filtered.size(); i++) {
                final Entry e = filtered.get(i);
                TileCellView cell = new TileCellView(this, e, artH, baseRadius, focusScale, surfaceStrength);
                cell.setId(ids[i]);
                cell.setTag(e.id);
                cell.setContentDescription(e.label + "，确定打开，长按管理或卸载");
                visibleCells.put(e.id, cell);

                GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
                lp.width = 0;
                lp.height = cellH;
                lp.columnSpec = GridLayout.spec(i % AllAppsDrawerModel.COLUMNS, 1f);
                lp.rowSpec = GridLayout.spec(i / AllAppsDrawerModel.COLUMNS);
                lp.setMargins(dp(5), dp(5), dp(5), dp(5));
                grid.addView(cell, lp);

                int leftIdx = AllAppsDrawerModel.leftNeighbor(i);
                int rightIdx = AllAppsDrawerModel.rightNeighbor(i, ids.length);
                int upIdx = AllAppsDrawerModel.upNeighbor(i);
                int downIdx = AllAppsDrawerModel.downNeighbor(i, ids.length);
                if (leftIdx >= 0) cell.setNextFocusLeftId(ids[leftIdx]);
                if (rightIdx >= 0) cell.setNextFocusRightId(ids[rightIdx]);
                cell.setNextFocusUpId(upIdx >= 0 ? ids[upIdx] : activeChipId);
                if (downIdx >= 0) cell.setNextFocusDownId(ids[downIdx]);

                cell.setOnClickListener(v -> {
                    Tile tile = new Tile();
                    tile.id = e.id;
                    tile.label = e.label;
                    tile.intent = e.intent;
                    host.launch(tile);
                });
                cell.setOnLongClickListener(v -> {
                    host.navigator.managePackage(e.id, e.label, e.intent);
                    return true;
                });
            }

            if (focusFirstTile && grid.getChildCount() > 0) {
                grid.getChildAt(0).requestFocus();
            } else if (filtered.isEmpty()) {
                filterChips[AllAppsDrawerModel.clampFilter(activeFilter)].requestFocus();
            }
            scrollView.post(this::scheduleVisibleArtworkLoads);
        }

        private void openMoreMenu() {
            if (menuOverlay.getVisibility() == VISIBLE) return;
            focusBeforeMenu = findFocus();
            menuOverlay.setVisibility(VISIBLE);
            menuOverlay.bringToFront();
            moreMenu.openMenu();
        }

        private void closeMoreMenu() {
            if (menuOverlay.getVisibility() != VISIBLE) return;
            moreMenu.closeMenu(false);
            menuOverlay.setVisibility(GONE);
            if (focusBeforeMenu != null && focusBeforeMenu.isAttachedToWindow()) {
                focusBeforeMenu.requestFocus();
            } else if (grid.getChildCount() > 0) {
                grid.getChildAt(0).requestFocus();
            } else {
                filterChips[AllAppsDrawerModel.clampFilter(activeFilter)].requestFocus();
            }
            focusBeforeMenu = null;
        }

        boolean handleBack() {
            if (menuOverlay.getVisibility() == VISIBLE) {
                closeMoreMenu();
                return true;
            }
            return false;
        }

        boolean handleKey(KeyEvent event) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
                if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                    if (menuOverlay.getVisibility() == VISIBLE) closeMoreMenu();
                    else openMoreMenu();
                }
                return true;
            }
            return false;
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            drawBlurredBackdrop(canvas);
        }
    }

    /**
     * 16:9 tile cell drawn with HomeView.drawTile-consistent floating shadow, specular surface
     * gradient, sheen, inner rim bevel, and MotionSpring/UiMotion focus lift.
     */
    final class TileCellView extends View {
        private final DrawerRootView owner;
        private final Entry entry;
        private final int artworkHeight;
        private final float cornerRadius;
        private final float focusScale;
        private final float surfaceStrength;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final Paint surfacePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final android.text.TextPaint textPaint = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private CharSequence cachedClippedLabel;
        private float cachedLabelWidth = -1f;
        private boolean cachedLabelBold;
        private final RectF cardRect = new RectF();
        private final RectF drawRect = new RectF();
        private final RectF iconRect = new RectF();
        private final RectF rimRect = new RectF();
        private final Path cardClipPath = new Path();
        private final Matrix surfaceMatrix = new Matrix();
        private final LinearGradient surfaceGradient = new LinearGradient(0, 0, 0, 1,
                DesignTokens.TILE_SURFACE_GRADIENT, new float[]{0f, .14f, .28f, .62f, 1f}, Shader.TileMode.CLAMP);
        private final LinearGradient sheenGradient = new LinearGradient(0, 0, .78f, .56f,
                DesignTokens.TILE_SHEEN_GRADIENT, new float[]{0f, .34f, 1f}, Shader.TileMode.CLAMP);
        private final LinearGradient rimGradient = new LinearGradient(0, 0, 0, 1,
                DesignTokens.TILE_RIM_GRADIENT, new float[]{0f, .45f, 1f}, Shader.TileMode.CLAMP);
        private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
        private float emphasis;
        private UiMotion focusMotion;

        TileCellView(DrawerRootView owner, Entry entry, int artworkHeight, float cornerRadius, float focusScale, float surfaceStrength) {
            super(host);
            this.owner = owner;
            this.entry = entry;
            this.artworkHeight = artworkHeight;
            this.cornerRadius = cornerRadius;
            this.focusScale = focusScale;
            this.surfaceStrength = surfaceStrength;
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
            setLongClickable(true);
            setLayerType(LAYER_TYPE_NONE, null);

            focusMotion = new UiMotion(this, 0f, 22f, value -> {
                emphasis = Math.max(0f, Math.min(1f, value));
                float zoom = 1f + focusScale * emphasis;
                setScaleX(zoom);
                setScaleY(zoom);
                setTranslationY(-dp(4) * emphasis);
                setZ(dp(8) * emphasis);
                invalidate();
            });
            setOnFocusChangeListener((v, focused) -> {
                if (host.home.appearanceCache.snapFocusScale) {
                    focusMotion.snap(focused ? 1f : 0f);
                } else {
                    focusMotion.to(focused ? 1f : 0f);
                }
                if (focused) {
                    v.requestRectangleOnScreen(new Rect(0, 0, v.getWidth(), v.getHeight()));
                }
            });
            setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    v.requestFocus();
                    return false;
                }
                return false;
            });
        }

        String labelText() {
            return entry.label == null ? "" : entry.label;
        }

        @Override protected void onDetachedFromWindow() {
            if (focusMotion != null) focusMotion.dispose();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int vw = getWidth();
            int vh = getHeight();
            if (vw <= 0 || vh <= 0) return;

            float padX = dp(4);
            float padTop = dp(4);
            float artW = Math.max(1f, vw - padX * 2f);
            float artH = Math.min(artworkHeight, Math.max(1f, vh - dp(24)));
            cardRect.set(padX, padTop, padX + artW, padTop + artH);
            float rad = Math.min(cornerRadius, Math.min(artW, artH) * 0.45f);

            // Soft floating elevation shadow (skipped on Smooth-first performance tier)
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            if (host.home.appearanceCache.shadowLayers > 0) {
                float shadowDy = dp(3) + dp(5) * emphasis;
                rimRect.set(cardRect.left + dp(2), cardRect.top + shadowDy, cardRect.right - dp(2), cardRect.bottom + shadowDy);
                paint.setColor(withAlpha(DesignTokens.TILE_SHADOW_AMBIENT, 0.35f + 0.45f * emphasis));
                canvas.drawRoundRect(rimRect, rad, rad, paint);
            }

            // Base fill
            int baseColor = entry.tint != 0 ? entry.tint : (entry.banner ? Color.BLACK : DesignTokens.DRAWER_TILE_BG);
            paint.setColor(baseColor);
            canvas.drawRoundRect(cardRect, rad, rad, paint);

            // 16:9 artwork resolved directly from shared ArtworkCache/TileComposer caches (no per-Entry/per-Cell copy)
            Bitmap bannerBmp = lookupCachedBitmap(entry.artworkKey, false);
            if (bannerBmp == null && entry.artworkKey != null && owner.isCellVisible(this)) {
                owner.requestArtworkIfNeeded(this, entry);
            }
            if (bannerBmp != null && entry.banner) {
                float fit = Math.max(artW / bannerBmp.getWidth(), artH / bannerBmp.getHeight()) * (1f + 0.028f * emphasis);
                float dw = bannerBmp.getWidth() * fit;
                float dh = bannerBmp.getHeight() * fit;
                drawRect.set(
                        cardRect.centerX() - dw * 0.5f,
                        cardRect.centerY() - dh * 0.5f,
                        cardRect.centerX() + dw * 0.5f,
                        cardRect.centerY() + dh * 0.5f);
                int clipSave = canvas.save();
                cardClipPath.reset();
                cardClipPath.addRoundRect(cardRect, rad, rad, Path.Direction.CW);
                canvas.clipPath(cardClipPath);
                paint.setShader(null);
                paint.setAlpha(255);
                canvas.drawBitmap(bannerBmp, null, drawRect, paint);
                canvas.restoreToCount(clipSave);
            } else {
                Bitmap iconBmp = lookupCachedBitmap(entry.iconKey, true);
                if (iconBmp != null) {
                    float iconSide = Math.min(artW, artH) * 0.54f;
                    iconRect.set(cardRect.centerX() - iconSide * 0.5f, cardRect.centerY() - iconSide * 0.5f,
                            cardRect.centerX() + iconSide * 0.5f, cardRect.centerY() + iconSide * 0.5f);
                    paint.setShader(null);
                    paint.setAlpha(255);
                    canvas.drawBitmap(iconBmp, null, iconRect, paint);
                }
            }

            // Specular surface + focus sheen + crisp tvOS inner rim matching HomeView.drawTile
            if (surfaceStrength > 0f) {
                surfaceMatrix.setScale(cardRect.width(), cardRect.height());
                surfaceMatrix.postTranslate(cardRect.left, cardRect.top);
                surfaceGradient.setLocalMatrix(surfaceMatrix);
                surfacePaint.setStyle(Paint.Style.FILL);
                surfacePaint.setShader(surfaceGradient);
                surfacePaint.setAlpha(Math.round(255f * surfaceStrength));
                canvas.drawRoundRect(cardRect, rad, rad, surfacePaint);

                if (host.home.appearanceCache.sheenEnabled && emphasis > 0.01f) {
                    sheenGradient.setLocalMatrix(surfaceMatrix);
                    surfacePaint.setShader(sheenGradient);
                    surfacePaint.setAlpha(Math.round(255f * surfaceStrength * emphasis));
                    canvas.drawRoundRect(cardRect, rad, rad, surfacePaint);
                }
                surfacePaint.setShader(null);

                float stroke = dp(1) + dp(1.2f) * emphasis;
                float inset = stroke * 0.5f;
                rimRect.set(cardRect);
                rimRect.inset(inset, inset);
                rimGradient.setLocalMatrix(surfaceMatrix);
                surfacePaint.setShader(rimGradient);
                surfacePaint.setStyle(Paint.Style.STROKE);
                surfacePaint.setStrokeWidth(stroke);
                surfacePaint.setAlpha(Math.round(255f * Math.max(0.26f, surfaceStrength * (0.28f + 0.72f * emphasis))));
                canvas.drawRoundRect(rimRect, Math.max(0f, rad - inset), Math.max(0f, rad - inset), surfacePaint);
                surfacePaint.setShader(null);
                surfacePaint.setStyle(Paint.Style.FILL);
            } else if (emphasis > 0.01f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2));
                paint.setColor(withAlpha(DesignTokens.FOCUS_STROKE, emphasis));
                canvas.drawRoundRect(cardRect, rad, rad, paint);
                paint.setStyle(Paint.Style.FILL);
            }

            // Tile title below card
            String name = labelText();
            if (!name.isEmpty()) {
                boolean isBold = emphasis > 0.5f;
                textPaint.setTypeface(isBold ? bold : medium);
                textPaint.setTextSize(dp(11.5f));
                textPaint.setColor(isBold ? DesignTokens.TEXT_WHITE : DesignTokens.TEXT_PRIMARY_DRAWER);
                textPaint.setAlpha(Math.round(255f * (0.76f + 0.24f * emphasis)));
                float availW = Math.max(dp(24), artW - dp(4));
                if (cachedClippedLabel == null || Math.abs(cachedLabelWidth - availW) > 1f || cachedLabelBold != isBold) {
                    cachedLabelWidth = availW;
                    cachedLabelBold = isBold;
                    cachedClippedLabel = TextUtils.ellipsize(name, textPaint, availW, TextUtils.TruncateAt.END);
                }
                float textX = cardRect.left + dp(2);
                float textY = cardRect.bottom + dp(16);
                canvas.drawText(cachedClippedLabel, 0, cachedClippedLabel.length(), textX, textY, textPaint);
            }
        }

        private int withAlpha(int color, float alpha) {
            float c = Math.max(0f, Math.min(1f, alpha));
            return (color & DesignTokens.RGB_MASK) | (Math.round(Color.alpha(color) * c) << 24);
        }
    }
}
