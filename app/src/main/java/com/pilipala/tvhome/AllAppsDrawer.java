// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.text.Collator;
import java.util.*;

/**
 * Wallpaper-backed fullscreen All Apps drawer matching the 0.22.3 frosted-glass sheet design:
 * sharp full-screen wallpaper behind a floating rounded frosted-glass sheet containing 5-column
 * wide 16:9 cards, while reusing ArtworkCache, TileComposer, and the byte-bounded DrawerFallbackCache.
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
        LoadingSheetView loadingView = new LoadingSheetView();
        activeLoadingView = loadingView;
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

    private float layoutUnit() {
        android.util.DisplayMetrics dm = host.getResources().getDisplayMetrics();
        return Math.min(dm.widthPixels / 1920f, dm.heightPixels / 1080f);
    }

    private int computeDisplayedTileWidthPx() {
        android.util.DisplayMetrics dm = host.getResources().getDisplayMetrics();
        float unit = layoutUnit();
        int outerPad = Math.round(unit * 82f) * 2;
        int gridPad = Math.round(unit * 29f) * 2;
        int usable = Math.max(Math.round(unit * 640f), dm.widthPixels - outerPad - gridPad);
        int slotW = usable / AllAppsDrawerModel.COLUMNS;
        return Math.max(Math.round(unit * 120f), slotW - Math.round(unit * 23f) * 2);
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

    /** Draws the sharp full-screen wallpaper + subtle veil + floating frosted-glass sheet mask. */
    private void drawFrostedGlassSheet(Canvas c, int w, int h, Path glassMask, LinearGradient glaze,
                                       Paint paint, RectF imageRect, float unit) {
        c.drawColor(DesignTokens.DRAWER_BG_BASE);
        Bitmap wall = host.home != null ? host.home.wallpaper : null;
        if (wall != null && !wall.isRecycled() && w > 0 && h > 0) {
            float fit = Math.max(w / (float) wall.getWidth(), h / (float) wall.getHeight());
            float x = (w - wall.getWidth() * fit) * 0.5f;
            float y = (h - wall.getHeight() * fit) * 0.5f;
            imageRect.set(x, y, w - x, h - y);
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(DesignTokens.TEXT_WHITE);
            c.drawBitmap(wall, null, imageRect, paint);
        }
        c.drawColor(DesignTokens.DRAWER_WALLPAPER_VEIL);
        if (host.home != null && glassMask != null && !glassMask.isEmpty() && w > 0 && h > 0) {
            int gen = host.wallpaperGeneration();
            if (backdropTracker.needsRegeneration(gen, w, h)) {
                host.home.overviewRenderer.syncWallpaperGeneration(gen);
                backdropTracker.markGenerated(gen, w, h);
            }
            host.home.overviewRenderer.drawGlassMask(c, glassMask, w, h);
            if (glaze != null) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(DesignTokens.TEXT_WHITE);
                paint.setShader(glaze);
                c.drawPath(glassMask, paint);
                paint.setShader(null);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, unit * 1.5f));
            paint.setColor(DesignTokens.DRAWER_GLASS_STROKE);
            c.drawPath(glassMask, paint);
            paint.setStyle(Paint.Style.FILL);
        }
    }

    void present(ArrayList<Entry> entries, final int request, final int epoch) {
        final DrawerRootView root = new DrawerRootView(entries, request, epoch);
        activeRoot = root;
        activeLoadingView = null;

        TvDialog dialog = new TvDialog.Builder(host)
                .setPageId("all_apps")
                .fullscreen()
                .setTitle("全部应用")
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

    /** Instant placeholder reusing the exact same 0.22.3 frosted-glass sheet frame while apps scan. */
    private final class LoadingSheetView extends LinearLayout {
        private final float unit;
        private final FrameLayout viewport;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF image = new RectF();
        private final RectF glass = new RectF();
        private final Path glassMask = new Path();
        private LinearGradient glaze;

        private int px(float value) {
            return Math.round(unit * value);
        }

        LoadingSheetView() {
            super(host);
            unit = layoutUnit();
            setOrientation(VERTICAL);
            setWillNotDraw(false);
            setPadding(px(82), px(40), px(82), px(28));

            LinearLayout header = new LinearLayout(host);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(px(16), 0, px(16), 0);
            TextView title = new TextView(host);
            title.setText("全部应用");
            title.setTextColor(DesignTokens.TEXT_WHITE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(54));
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setIncludeFontPadding(false);
            title.setShadowLayer(px(5), 0, px(2), DesignTokens.DRAWER_TITLE_SHADOW);
            header.addView(title, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            addView(header, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(98)));

            viewport = new FrameLayout(host);
            LayoutParams shelf = new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            shelf.topMargin = px(16);
            addView(viewport, shelf);

            TextView status = new TextView(host);
            status.setText("正在读取应用…");
            status.setTextColor(DesignTokens.DRAWER_STATUS_TEXT);
            status.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(30));
            status.setIncludeFontPadding(false);
            status.setGravity(Gravity.CENTER);
            viewport.addView(status, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            View footerSpacer = new View(host);
            addView(footerSpacer, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(84)));
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            glass.set(viewport.getLeft(), viewport.getTop(), viewport.getRight(), viewport.getBottom());
            glassMask.reset();
            glassMask.addRoundRect(glass, px(AllAppsDrawerModel.GLASS_SHEET_RADIUS_PX),
                    px(AllAppsDrawerModel.GLASS_SHEET_RADIUS_PX), Path.Direction.CW);
            glaze = new LinearGradient(glass.left, glass.top, glass.right, glass.bottom,
                    DesignTokens.DRAWER_GLASS_GLAZE, null, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            drawFrostedGlassSheet(c, getWidth(), getHeight(), glassMask, glaze, paint, image, unit);
        }
    }

    final class DrawerRootView extends FrameLayout {
        private final float unit;
        private final ArrayList<Entry> allEntries;
        private final TextView countView;
        private final FrameLayout viewport;
        private final MotionScrollView scrollView;
        final GridLayout grid;
        private final TextView emptyView;
        private final TextView filterButton;
        private final FrameLayout menuOverlay;
        private final ChoiceMenu moreMenu;
        private final HashMap<String, TileCellView> visibleCells = new HashMap<>();
        private final HashSet<String> loadingArtworkIds = new HashSet<>();
        private final HashSet<String> missingArtworkIds = new HashSet<>();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF image = new RectF();
        private final RectF glass = new RectF();
        private final Path glassMask = new Path();
        private LinearGradient glaze;
        private final int requestId;
        private final int requestEpoch;
        private int rowHeightPx;
        private int displayedTileWidthPx;
        private View focusBeforeMenu;

        private int px(float value) {
            return Math.round(unit * value);
        }

        DrawerRootView(ArrayList<Entry> entries, int requestId, int requestEpoch) {
            super(host);
            this.unit = layoutUnit();
            this.allEntries = entries;
            this.requestId = requestId;
            this.requestEpoch = requestEpoch;
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
            setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);

            LinearLayout page = new LinearLayout(host);
            page.setOrientation(LinearLayout.VERTICAL);
            page.setClipChildren(false);
            page.setClipToPadding(false);
            page.setPadding(px(82), px(40), px(82), px(28));
            addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            // Top header matching 0.22.3 AllAppsPage: crisp 54px title left + count right
            LinearLayout header = new LinearLayout(host);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(px(16), 0, px(16), 0);
            TextView title = labelText("全部应用", 54, DesignTokens.TEXT_WHITE);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setShadowLayer(px(5), 0, px(2), DesignTokens.DRAWER_TITLE_SHADOW);
            header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            countView = labelText("", 24, DesignTokens.DRAWER_COUNT_TEXT);
            countView.setShadowLayer(px(4), 0, px(1), DesignTokens.DRAWER_SUBTITLE_SHADOW);
            header.addView(countView);
            page.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(98)));

            // Central frosted-glass sheet viewport with 5-column wide 16:9 Apple TV cards
            viewport = new FrameLayout(host);
            TvFocusGuards.allowFocusOverflow(viewport);
            LinearLayout.LayoutParams shelfLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            shelfLp.topMargin = px(16);
            page.addView(viewport, shelfLp);

            scrollView = new MotionScrollView(host, 20f, false);
            scrollView.setVerticalScrollBarEnabled(false);
            scrollView.setFocusable(false);
            scrollView.setOverScrollMode(OVER_SCROLL_NEVER);
            viewport.addView(scrollView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            grid = new GridLayout(host) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    int usable = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
                    int cols = AllAppsDrawerModel.COLUMNS;
                    for (int i = 0; i < getChildCount(); i++) {
                        int col = i % cols;
                        // Preserve 5 equal slots even when a filtered result has fewer than 5 apps.
                        getChildAt(i).getLayoutParams().width = usable * (col + 1) / cols - usable * col / cols;
                    }
                    super.onMeasure(widthSpec, heightSpec);
                }
            };
            grid.setColumnCount(AllAppsDrawerModel.COLUMNS);
            grid.setOrientation(GridLayout.HORIZONTAL);
            grid.setFocusable(false);
            grid.setPadding(px(29), px(22), px(29), px(22));
            TvFocusGuards.configureScrollViewport(scrollView, grid, px(29), px(22));
            scrollView.addView(grid, new ScrollView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            scrollView.setScrollListener(this::scheduleVisibleArtworkLoads);
            scrollView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int viewportH = b - t;
                if (viewportH > 0 && rowHeightPx > 0) {
                    ensureLowRamFallbackCacheCapacity(viewportH, rowHeightPx, displayedTileWidthPx);
                    scheduleVisibleArtworkLoads();
                }
            });

            emptyView = labelText("没有符合此筛选条件的应用", 30, DesignTokens.DRAWER_STATUS_TEXT);
            emptyView.setGravity(Gravity.CENTER);
            emptyView.setVisibility(GONE);
            viewport.addView(emptyView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            // Bottom action bar matching 0.22.3 AllAppsPage
            LinearLayout footer = new LinearLayout(host);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            footer.setPadding(px(16), px(6), px(12), px(6));
            TvFocusGuards.allowFocusOverflow(footer);
            TextView help = labelText("确定打开   ·   长按管理", 23, DesignTokens.DRAWER_HELP_TEXT);
            help.setShadowLayer(px(4), 0, px(2), DesignTokens.DRAWER_HELP_SHADOW);
            footer.addView(help, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            filterButton = actionButton(footer, "筛选 · " + AllAppsDrawerModel.FILTER_LABELS[activeFilter], this::showFilters);
            actionButton(footer, "查找其他入口", () -> host.library.show());
            actionButton(footer, "返回", () -> host.panelWindow().onBackPressed());
            page.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(84)));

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
            cardLp.rightMargin = dp(42);
            menuOverlay.addView(menuCard, cardLp);
            addView(menuOverlay, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            rebuildGrid(true);
        }

        private TextView labelText(String value, int sizePx, int color) {
            TextView v = new TextView(host);
            v.setText(value);
            v.setTextColor(color);
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(sizePx));
            v.setIncludeFontPadding(false);
            return v;
        }

        private TextView actionButton(LinearLayout row, String label, Runnable callback) {
            final TextView button = labelText(label, 22, DesignTokens.TEXT_WHITE);
            button.setGravity(Gravity.CENTER);
            button.setPadding(px(24), 0, px(24), 0);
            button.setId(View.generateViewId());
            button.setFocusable(true);
            button.setFocusableInTouchMode(true);
            button.setOnClickListener(v -> callback.run());
            final GradientDrawable bg = TvDialog.background(DesignTokens.DRAWER_ACTION_BG_REST, px(27));
            button.setBackground(bg);
            final android.animation.ArgbEvaluator eval = new android.animation.ArgbEvaluator();
            final UiMotion motion = new UiMotion(button, 0f, 32f, p -> {
                bg.setColor((Integer) eval.evaluate(p, DesignTokens.DRAWER_ACTION_BG_REST, DesignTokens.DRAWER_ACTION_BG_FOCUS));
                float s = 1f + 0.035f * p;
                button.setScaleX(s);
                button.setScaleY(s);
            });
            button.setOnFocusChangeListener((v, focused) -> motion.to(focused ? 1f : 0f));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(52));
            lp.leftMargin = px(14);
            row.addView(button, lp);
            return button;
        }

        private void showFilters() {
            host.showDialog(new TvDialog.Builder(host)
                    .setPageId("all_apps_filter")
                    .setTitle("筛选应用")
                    .setSingleChoiceItems(AllAppsDrawerModel.FILTER_LABELS, activeFilter, (d, index) -> {
                        activeFilter = AllAppsDrawerModel.clampFilter(index);
                        host.dialogs.popTo("all_apps");
                        rebuildGrid(true);
                    })
                    .setNegativeButton("返回", null)
                    .create());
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
            if (changed) {
                rebuildGrid(false);
            }
        }

        void invalidateArtworkForPackage(String packageName) {
            TileCellView cell = visibleCells.get(packageName);
            if (cell != null) {
                cell.refreshArtwork();
            }
        }

        private int effectiveViewportHeight() {
            int measured = scrollView.getHeight();
            if (measured > 0) return measured;
            return Math.max(Math.max(1, rowHeightPx), host.getResources().getDisplayMetrics().heightPixels - px(266));
        }

        boolean isCellVisible(TileCellView cell) {
            if (cell == null || cell.getParent() != grid) return false;
            int viewportH = effectiveViewportHeight();
            int baseOffset = grid.getTop();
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
                                    Bitmap bmp = TileComposer.renderValidatedBanner(bannerArt, targetW, targetH);
                                    if (bmp != null) {
                                        storeCachedTile(resolvedArtworkKey, bmp);
                                        resolved = bmp;
                                    }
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
            filterButton.setText("筛选 · " + AllAppsDrawerModel.FILTER_LABELS[AllAppsDrawerModel.clampFilter(activeFilter)]);
            countView.setText(AllAppsDrawerModel.titleText(filtered.size()));
            emptyView.setText(activeFilter == AllAppsDrawerModel.FILTER_ALL
                    ? "没有可启动的应用，可选择「查找其他入口」。"
                    : "没有符合此筛选条件的应用");
            emptyView.setVisibility(filtered.isEmpty() ? VISIBLE : GONE);

            int tileW = computeDisplayedTileWidthPx();
            int artH = AllAppsDrawerModel.tileHeightForWidth(tileW);
            displayedTileWidthPx = tileW;
            rowHeightPx = px(42) + artH + px(41) + px(9);
            ensureLowRamFallbackCacheCapacity(effectiveViewportHeight(), rowHeightPx, tileW);

            int[] ids = new int[filtered.size()];
            for (int i = 0; i < ids.length; i++) ids[i] = View.generateViewId();

            int cols = AllAppsDrawerModel.COLUMNS;
            for (int i = 0; i < filtered.size(); i++) {
                final Entry e = filtered.get(i);
                TileCellView cell = new TileCellView(this, e, unit);
                cell.setId(ids[i]);
                visibleCells.put(e.id, cell);

                GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                        GridLayout.spec(i / cols), GridLayout.spec(i % cols));
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                grid.addView(cell, lp);

                int leftIdx = AllAppsDrawerModel.leftNeighbor(i);
                int rightIdx = AllAppsDrawerModel.rightNeighbor(i, ids.length);
                int upIdx = AllAppsDrawerModel.upNeighbor(i);
                int downIdx = AllAppsDrawerModel.downNeighbor(i, ids.length);
                cell.setNextFocusLeftId(leftIdx >= 0 ? ids[leftIdx] : ids[i]);
                cell.setNextFocusRightId(rightIdx >= 0 ? ids[rightIdx] : ids[i]);
                cell.setNextFocusUpId(upIdx >= 0 ? ids[upIdx] : ids[i]);
                if (downIdx >= 0) {
                    cell.setNextFocusDownId(ids[downIdx]);
                } else {
                    int nextRowStart = ((i / cols) + 1) * cols;
                    cell.setNextFocusDownId(nextRowStart < ids.length ? ids[ids.length - 1] : filterButton.getId());
                }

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
                filterButton.requestFocus();
            }
            scrollView.snapTop();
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
                filterButton.requestFocus();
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

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            glass.set(viewport.getLeft(), viewport.getTop(), viewport.getRight(), viewport.getBottom());
            glassMask.reset();
            glassMask.addRoundRect(glass, px(AllAppsDrawerModel.GLASS_SHEET_RADIUS_PX),
                    px(AllAppsDrawerModel.GLASS_SHEET_RADIUS_PX), Path.Direction.CW);
            glaze = new LinearGradient(glass.left, glass.top, glass.right, glass.bottom,
                    DesignTokens.DRAWER_GLASS_GLAZE, null, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            drawFrostedGlassSheet(canvas, getWidth(), getHeight(), glassMask, glaze, paint, image, unit);
        }
    }

    /**
     * Wide 16:9 rounded drawer card faithfully matching 0.22.3 DrawerCard:
     * hardware outline clipping (zero per-cell BitmapShader/Bitmap retention), ice-white focus rim,
     * desktop focus zoom + lift + elevation, and clean focus-revealed centered caption.
     */
    final class TileCellView extends ViewGroup {
        private final DrawerRootView owner;
        final Entry entry;
        private final float unit;
        private final CardFaceView face;
        private final HatBadgeView hatOverlay;
        private final TextView caption;
        private final GradientDrawable rim = new GradientDrawable();
        private final UiMotion focusMotion;
        private final UiMotion pressMotion;
        private float emphasis;
        private float compression;
        private boolean pressedTarget;

        private int px(float n) {
            return Math.round(n * unit);
        }

        TileCellView(DrawerRootView owner, Entry entry, float unit) {
            super(host);
            this.owner = owner;
            this.entry = entry;
            this.unit = unit;
            setTag(entry.id);
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
            setLongClickable(true);
            setClipChildren(false);
            setClipToPadding(false);

            String state = (host.cards.contains("pinned", entry.id) ? " · 已置顶" : "")
                    + (host.cards.contains("hidden", entry.id) ? " · 已隐藏" : "");
            setContentDescription(entry.label + state + "，确定打开，长按管理");

            face = new CardFaceView();
            face.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            face.setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline outline) {
                    outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(),
                            AllAppsDrawerModel.cardCornerRadius(v.getHeight()));
                }
            });
            face.setClipToOutline(true);
            rim.setColor(Color.TRANSPARENT);
            rim.setStroke(Math.max(1, px(2)), DesignTokens.DRAWER_CARD_RIM);
            face.setForeground(rim);
            addView(face, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            caption = new TextView(host);
            caption.setGravity(Gravity.CENTER);
            caption.setText(entry.label + state);
            caption.setTextColor(DesignTokens.TEXT_WHITE);
            caption.setSingleLine(true);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            caption.setIncludeFontPadding(false);
            caption.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(24));
            caption.setShadowLayer(px(3), 0, px(1), DesignTokens.DRAWER_CAPTION_SHADOW);
            caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(caption, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

            hatOverlay = new HatBadgeView();
            hatOverlay.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            hatOverlay.setFocusable(false);
            hatOverlay.setClickable(false);
            addView(hatOverlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            focusMotion = new UiMotion(this, 0f, 22f, value -> {
                emphasis = value;
                applyMotion();
            });
            pressMotion = new UiMotion(this, 0f, 32f, value -> {
                compression = value;
                applyMotion();
            });
            applyMotion();

            setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    v.requestFocus();
                }
                return false;
            });
        }

        String labelText() {
            return entry.label == null ? "" : entry.label;
        }

        void refreshArtwork() {
            face.invalidate();
            if (hatOverlay != null) hatOverlay.invalidate();
            applyMotion();
        }

        private boolean hasVisibleArtwork() {
            return lookupCachedBitmap(entry.artworkKey, false) != null
                    || lookupCachedBitmap(entry.iconKey, true) != null;
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int artWidth = Math.max(1, width - 2 * px(23));
            int artHeight = Math.max(1, AllAppsDrawerModel.tileHeightForWidth(artWidth));
            int titleHeight = px(41);
            face.measure(MeasureSpec.makeMeasureSpec(artWidth, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(artHeight, MeasureSpec.EXACTLY));
            caption.measure(MeasureSpec.makeMeasureSpec(Math.max(1, width - px(8)), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(titleHeight, MeasureSpec.EXACTLY));
            int totalH = px(42) + artHeight + titleHeight + px(9);
            hatOverlay.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(totalH, MeasureSpec.EXACTLY));
            setMeasuredDimension(width, totalH);
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int w = getWidth();
            int h = getHeight();
            int fw = face.getMeasuredWidth();
            int fh = face.getMeasuredHeight();
            int y = px(42);
            face.layout((w - fw) / 2, y, (w + fw) / 2, y + fh);
            rim.setCornerRadius(AllAppsDrawerModel.cardCornerRadius(fh));
            face.invalidateOutline();
            int cw = caption.getMeasuredWidth();
            caption.layout((w - cw) / 2, y + fh + px(6), (w + cw) / 2, y + fh + px(6) + caption.getMeasuredHeight());
            hatOverlay.layout(0, 0, w, h);
        }

        @Override protected void onFocusChanged(boolean gained, int direction, Rect previous) {
            super.onFocusChanged(gained, direction, previous);
            if (focusMotion != null) {
                if (host.home != null && host.home.appearanceCache.snapFocusScale) {
                    focusMotion.snap(gained ? 1f : 0f);
                } else {
                    focusMotion.to(gained ? 1f : 0f);
                }
            }
            if (gained) {
                requestRectangleOnScreen(new Rect(0, 0, getWidth(), getHeight()));
            }
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            if (pressMotion != null && pressedTarget != isPressed()) {
                pressedTarget = isPressed();
                pressMotion.to(pressedTarget ? 1f : 0f);
            }
        }

        @Override protected void onDetachedFromWindow() {
            if (focusMotion != null) focusMotion.dispose();
            if (pressMotion != null) pressMotion.dispose();
            super.onDetachedFromWindow();
        }

        void applyMotion() {
            float e = Math.max(0f, Math.min(1f, emphasis));
            float p = Math.max(0f, Math.min(1f, compression));
            float scaleBoost = host.home != null ? host.home.appearanceCache.focusScale : 0.16f;
            float zoom = (1f + scaleBoost * e) * (1f - 0.035f * p);
            face.setScaleX(zoom);
            face.setScaleY(zoom);
            face.setTranslationY(-16f * e * unit);
            float elev = px(4) + unit * 12f * e;
            face.setElevation(elev);
            if (hatOverlay != null) {
                hatOverlay.setElevation(elev + Math.max(1f, unit));
                hatOverlay.invalidate();
            }
            setTranslationZ(unit * e);
            rim.setAlpha(Math.round(38f + 172f * e));
            caption.setAlpha(hasVisibleArtwork() ? e : 1f);
        }

        /** Unclipped elevated festive hat layer riding above CardFaceView's outline-clipped RenderNode. */
        private final class HatBadgeView extends View {
            private final Paint hatPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            private final RectF hatRect = new RectF();

            HatBadgeView() {
                super(host);
                setLayerType(LAYER_TYPE_NONE, null);
            }

            @Override protected void onDraw(Canvas canvas) {
                if (emphasis <= 0.38f || host.home == null
                        || !host.home.appearanceCache.isFestiveDressActive(System.currentTimeMillis())) {
                    return;
                }
                int fw = face.getWidth();
                int fh = face.getHeight();
                if (fw <= 0 || fh <= 0) return;
                float zoom = face.getScaleX();
                float cx = face.getLeft() + fw * 0.5f + face.getTranslationX();
                float cy = face.getTop() + fh * 0.5f + face.getTranslationY();
                float scaledW = fw * zoom;
                float scaledH = fh * zoom;
                float cardRight = cx + scaledW * 0.5f;
                float cardTop = cy - scaledH * 0.5f;
                float clampedE = Math.max(0f, Math.min(1f, emphasis));
                FestiveHatRenderer.drawCardCornerHat(
                        canvas, host, cardRight, cardTop, scaledW, scaledH,
                        clampedE, emphasis, 1f, hatPaint, hatRect);
            }
        }

        /** Hardware outline-clipped card surface resolving artwork on demand from shared caches. */
        private final class CardFaceView extends View {
            private final Paint drawPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            private final RectF drawRect = new RectF();
            private final RectF iconRect = new RectF();
            private final GradientDrawable fallbackBg = new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{DesignTokens.DRAWER_CARD_FALLBACK_TOP, DesignTokens.DRAWER_CARD_FALLBACK_BOTTOM});
            private final Typeface letterFace = Typeface.create("sans-serif-medium", Typeface.NORMAL);

            CardFaceView() {
                super(host);
                setLayerType(LAYER_TYPE_NONE, null);
            }

            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                int vw = getWidth();
                int vh = getHeight();
                if (vw <= 0 || vh <= 0) return;

                Bitmap bannerBmp = lookupCachedBitmap(entry.artworkKey, false);
                if (bannerBmp == null && entry.artworkKey != null && owner.isCellVisible(TileCellView.this)) {
                    owner.requestArtworkIfNeeded(TileCellView.this, entry);
                }
                if (bannerBmp != null && !bannerBmp.isRecycled() && entry.banner) {
                    if (bannerBmp.hasAlpha()) {
                        canvas.drawColor(Color.BLACK);
                    }
                    float fit = Math.max(vw / (float) bannerBmp.getWidth(), vh / (float) bannerBmp.getHeight());
                    float dw = bannerBmp.getWidth() * fit;
                    float dh = bannerBmp.getHeight() * fit;
                    drawRect.set((vw - dw) * 0.5f, (vh - dh) * 0.5f, (vw + dw) * 0.5f, (vh + dh) * 0.5f);
                    drawPaint.setAlpha(255);
                    canvas.drawBitmap(bannerBmp, null, drawRect, drawPaint);
                    return;
                }

                if (entry.tint != 0) {
                    canvas.drawColor(entry.tint);
                } else {
                    fallbackBg.setBounds(0, 0, vw, vh);
                    fallbackBg.draw(canvas);
                }

                Bitmap iconBmp = lookupCachedBitmap(entry.iconKey, true);
                if (iconBmp != null && !iconBmp.isRecycled()) {
                    float side = Math.min(vw, vh) * 0.54f;
                    iconRect.set((vw - side) * 0.5f, (vh - side) * 0.5f, (vw + side) * 0.5f, (vh + side) * 0.5f);
                    drawPaint.setAlpha(255);
                    canvas.drawBitmap(iconBmp, null, iconRect, drawPaint);
                } else if (entry.label != null && !entry.label.isEmpty()) {
                    String initial = entry.label.substring(0, entry.label.offsetByCodePoints(0, 1));
                    drawPaint.setColor(DesignTokens.TEXT_WHITE);
                    drawPaint.setTypeface(letterFace);
                    drawPaint.setTextSize(px(58));
                    drawPaint.setTextAlign(Paint.Align.CENTER);
                    Paint.FontMetrics fm = drawPaint.getFontMetrics();
                    float baseline = vh * 0.5f - (fm.ascent + fm.descent) * 0.5f;
                    canvas.drawText(initial, vw * 0.5f, baseline, drawPaint);
                }
            }
        }
    }
}
