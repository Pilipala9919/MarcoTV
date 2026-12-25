// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.view.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** A launcher card: an installed application, a TV input, or a home folder. */
final class Tile {
    static final int KIND_APP = 0;
    static final int KIND_INPUT = 1;
    static final int KIND_FOLDER = 2;

    String label, id;
    android.content.Intent intent;
    Bitmap artwork;
    BitmapShader shader;
    boolean banner, pinned;
    int tint;
    String glyph;
    String inputIcon = InputSourcePolicy.ICON_HDMI;
    final MotionSpring emphasis = new MotionSpring(0, 22, 0.001f);
    final MotionSpring press = new MotionSpring(0, 32, 0.001f);
    String displayLabel, coverLabel;
    float displayLabelWidth, coverLabelWidth;
    int customWidth;
    int customHeight;
    int customDepth = -1;
    int customRadius = -1;
    int kind;
    // 0 installed application, 1 TV input, 2 home folder
    int defaultShelf;
    // 0 default My Apps, 1 default Inputs, 2 default Other Apps
    final ArrayList<Tile> folderChildren = new ArrayList<>();

    boolean isFolder() {
        return kind == KIND_FOLDER;
    }
}

/** A horizontal shelf of tiles such as "我的应用" or "输入源". */
final class Row {
    String title, symbol, orderKey;
    ArrayList<Tile> tiles = new ArrayList<>();
    int selected;
    final MotionSpring scroll = new MotionSpring(0, 18, 0.05f);
    Row(String title, String symbol) {
        this.title = title;
        this.symbol = symbol;
        orderKey = (title.equals("我的应用") || title.equals("TV 应用")) ? "order_tv" : title.equals("输入源") ? "order_inputs"
                : title.equals("收藏") ? "order_favorites" : "order_other";
    }
    Row(String title, String symbol, String orderKey) {
        this.title = title;
        this.symbol = symbol;
        this.orderKey = orderKey;
    }
}

/** The launcher home screen, drawn by hand on a single full-screen view. */
final class HomeView extends View {
    private final MainActivity host;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Typeface normal = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface bold = Typeface.create("sans-serif", Typeface.BOLD);
    private final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.getDefault());
    ArrayList<Row> rows = new ArrayList<>();
    Bitmap wallpaper;
    int row = 0;
    final HomeHeaderMenu headerMenu = new HomeHeaderMenu();
    private float uiAlpha = 1, ambientProgress;
    private final ClockScene clockScene;
    private float wallTopLeftLum = 0.16f, wallTopRightLum = 0.16f, wallShelfLum = 0.16f;
    private boolean desktopBrightShelf;
    private boolean frameFestiveDressActive;
    private WeatherSnapshot currentWeather;
    void setWallpaperLuminance(float topLeft, float topRight, float shelf) {
        wallTopLeftLum = topLeft;
        wallTopRightLum = topRight;
        wallShelfLum = shelf;
        clockScene.setTopRightLuminance(topRight);
        invalidate();
    }
    void setWeather(WeatherSnapshot weather) {
        currentWeather = weather;
        invalidate();
    }
    boolean idleMode;
    final ControlCenterModel.HomeKeyWakeState keyWake = new ControlCenterModel.HomeKeyWakeState();
    final CardMover mover;
    void resetKeyTrackingState() {
        keyWake.resetForOverlayOrPause();
        pressSelected(false);
    }
    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (!hasWindowFocus) {
            resetKeyTrackingState();
        }
    }
    boolean isMoving(){
        return mover.active();
    }
    void beginMove(){
        mover.begin();
    }
    ValueAnimator fade;
    private final RectF rect = new RectF();
    private final RectF iconBounds = new RectF();
    private final RectF folderCellRect = new RectF();
    private final Path playbackClip = new Path();
    private final android.view.accessibility.AccessibilityManager accessibilityManager;
    private final Path iconPath = new Path();
    private final Path headerClipPath = new Path();
    private String lastPlaybackTitle, clippedPlaybackTitle = "";
    private String lastPlaybackSource, clippedPlaybackSource = "";
    private int lastPlaybackLayoutStyle = -1;
    private int lastPlaybackLayoutMaxW = -1;
    private final Matrix artworkMatrix = new Matrix();
    private final Paint artworkPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final MotionSpring section = new MotionSpring(0, 20, 0.001f);
    private final Choreographer.FrameCallback motionFrame = this::advanceMotion;
    private boolean motionScheduled;
    private long lastFrameNanos;
    private final ArrayList<String> slideshowPhotos = new ArrayList<>();
    private final PhotoSlideshowPolicy.SlideDecodeState slideshowDecode = new PhotoSlideshowPolicy.SlideDecodeState();
    private boolean slideshowRunning;
    private int slideshowGeneration;
    private long slideshowStartMs;
    private int slideshowLoadedIdx = -1;
    private int slideshowLoadingIdx = -1;
    private Bitmap slideshowCurrent;
    private Bitmap slideshowPrevious;
    private float slideshowLastScale = PhotoSlideshowPolicy.SCALE_MIN;
    private float slideshowLastPanX;
    private float slideshowLastPanY;
    private float slideshowPrevScale = PhotoSlideshowPolicy.SCALE_MIN;
    private float slideshowPrevPanX;
    private float slideshowPrevPanY;
    private boolean slideshowHasLastTransform;
    private long slideshowSwappedCycle = -1L;
    private final Choreographer.FrameCallback slideshowFrame = this::advanceSlideshow;
    private float scale = 1, offsetY;
    private float radius = 70, focusScale = .24f;
    private float labelOpacity;
    private float surfaceStrength;
    private float motionSpeed=1;
    private float focusDampingRatio=MotionSpring.DAMPING_STEADY;
    final FocusParallax focusParallax=new FocusParallax();
    final LaunchTransitionModel launchTransition=new LaunchTransitionModel();
    private Runnable pendingLaunchAction;
    private final Runnable launchDispatchWatchdog = this::onLaunchDispatchWatchdogTimeout;
    final HomeAppearanceCache appearanceCache = new HomeAppearanceCache();
    private WallpaperLayerView wallpaperLayer;
    void attachWallpaperLayer(WallpaperLayerView layer) {
        wallpaperLayer = layer;
        syncWallpaperLayer();
    }
    void setWallpaper(Bitmap next) {
        wallpaper = next;
        syncWallpaperLayer();
    }
    void syncWallpaperLayer() {
        if (wallpaperLayer == null) return;
        float ambient = previewKey == null ? ambientProgress : previewAmbient;
        if (previewKey == null && host.phone != null && host.phone.ambientPreview()) {
            ambient = 1f;
        }
        boolean recentsActive = (host.recents != null && host.recents.visible)
                || (previewKey != null && previewRecent >= 0.995f);
        float desktopVis = previewKey != null ? (1f - previewRecent) : 1f;
        int dimAlpha = recentsActive ? 0 : Math.round(appearanceCache.dimAlpha(ambient) * desktopVis);
        wallpaperLayer.update(wallpaper, liveVideoReady, posterOverlayAlpha, dimAlpha);
        if (!slideshowRunning && ambient <= 0.005f) {
            wallpaperLayer.clearKenBurns();
        }
    }

    private void startPhotoSlideshowIfConfigured() {
        if (!idleMode || appearanceCache.ambientSource != PhotoSlideshowPolicy.SOURCE_PHOTO_KEN_BURNS
                || !host.foreground || !isAttachedToWindow()) {
            stopPhotoSlideshow(true);
            return;
        }
        if (slideshowRunning) return;
        slideshowRunning = true;
        final int gen = ++slideshowGeneration;
        slideshowStartMs = android.os.SystemClock.uptimeMillis();
        slideshowLoadedIdx = -1;
        slideshowLoadingIdx = -1;
        slideshowHasLastTransform = false;
        slideshowSwappedCycle = -1L;
        slideshowPhotos.clear();
        slideshowDecode.reset(0);
        try {
            host.slideshowReads.execute(() -> {
                if (!slideshowRunning || gen != slideshowGeneration || host.isDestroyed()) return;
                ArrayList<String> uris = new ArrayList<>();
                if (host.wallpaperLibrary != null) {
                    for (WallpaperLibrary.Entry entry : host.wallpaperLibrary.list()) {
                        if (!entry.video) {
                            java.io.File f = host.wallpaperLibrary.mediaFile(entry);
                            if (f.isFile()) uris.add(android.net.Uri.fromFile(f).toString());
                        }
                    }
                    for (LocalWallpaperPolicy.ScannedFile localFile : host.wallpaperLibrary.listLocalDirFiles(host.preferences)) {
                        if (!localFile.video && localFile.file.isFile()) {
                            uris.add(android.net.Uri.fromFile(localFile.file).toString());
                        }
                    }
                }
                if (uris.isEmpty()) {
                    for (int i = 0; i < WallpaperSource.ASSETS.length; i++) {
                        uris.add("builtin:" + i);
                    }
                }
                host.handler.post(() -> {
                    if (!slideshowRunning || gen != slideshowGeneration || host.isDestroyed()) return;
                    slideshowPhotos.clear();
                    slideshowPhotos.addAll(uris);
                    slideshowDecode.reset(slideshowPhotos.size());
                    slideshowLoadingIdx = slideshowDecode.loadingIndex();
                    loadSlideAt(0, 0L);
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            slideshowRunning = false;
            slideshowLoadingIdx = -1;
            return;
        }
        Choreographer.getInstance().postFrameCallback(slideshowFrame);
    }

    private void stopPhotoSlideshow(boolean releaseBitmaps) {
        slideshowRunning = false;
        slideshowGeneration++;
        slideshowDecode.reset(0);
        slideshowLoadingIdx = -1;
        Choreographer.getInstance().removeFrameCallback(slideshowFrame);
        if (wallpaperLayer != null && releaseBitmaps) {
            wallpaperLayer.clearKenBurns();
        }
        if (releaseBitmaps) {
            if (slideshowCurrent != null && !slideshowCurrent.isRecycled()) slideshowCurrent.recycle();
            if (slideshowPrevious != null && slideshowPrevious != slideshowCurrent && !slideshowPrevious.isRecycled()) {
                slideshowPrevious.recycle();
            }
            slideshowCurrent = null;
            slideshowPrevious = null;
            slideshowLoadedIdx = -1;
            slideshowHasLastTransform = false;
            slideshowSwappedCycle = -1L;
        }
    }

    private void advanceSlideshow(long frameNanos) {
        if (!slideshowRunning || !idleMode || !host.foreground || !isAttachedToWindow()
                || (host.screensaver != null && host.screensaver.sleepReleased)
                || appearanceCache.ambientSource != PhotoSlideshowPolicy.SOURCE_PHOTO_KEN_BURNS) {
            stopPhotoSlideshow(true);
            return;
        }
        if (!slideshowPhotos.isEmpty() && wallpaperLayer != null) {
            long now = android.os.SystemClock.uptimeMillis();
            long elapsed = now - slideshowStartMs;
            PhotoSlideshowPolicy.Frame f = PhotoSlideshowPolicy.evaluate(elapsed, slideshowPhotos.size());
            loadSlideAt(f.currentIndex, f.cycleIndex);
            if (slideshowCurrent != null && !slideshowCurrent.isRecycled()) {
                int targetIdx = slideshowDecode.resolveTargetIndex(f.currentIndex, now);
                if (targetIdx >= 0 && targetIdx == slideshowDecode.loadedIndex()) {
                    slideshowLastScale = f.scale;
                    slideshowLastPanX = f.panXFraction;
                    slideshowLastPanY = f.panYFraction;
                    slideshowHasLastTransform = true;
                    boolean showCrossfade = slideshowPrevious != null && !slideshowPrevious.isRecycled()
                            && slideshowSwappedCycle == f.cycleIndex && f.crossfadeAlpha < 0.995f;
                    wallpaperLayer.setKenBurnsFrame(slideshowCurrent,
                            showCrossfade ? slideshowPrevious : null,
                            showCrossfade ? f.crossfadeAlpha : 1f,
                            f.scale, f.panXFraction, f.panYFraction,
                            slideshowPrevScale, slideshowPrevPanX, slideshowPrevPanY,
                            ambientProgress);
                } else {
                    // Hold current photo smoothly at its last transform while the next slide decodes.
                    float holdScale = slideshowHasLastTransform ? slideshowLastScale : f.prevScale;
                    float holdPanX = slideshowHasLastTransform ? slideshowLastPanX : f.prevPanXFraction;
                    float holdPanY = slideshowHasLastTransform ? slideshowLastPanY : f.prevPanYFraction;
                    wallpaperLayer.setKenBurnsFrame(slideshowCurrent, null, 1f,
                            holdScale, holdPanX, holdPanY,
                            holdScale, holdPanX, holdPanY, ambientProgress);
                }
            }
        }
        Choreographer.getInstance().postFrameCallback(slideshowFrame);
    }

    private void loadSlideAt(int desiredIndex, long cycleIndex) {
        if (slideshowPhotos.isEmpty()) return;
        long now = android.os.SystemClock.uptimeMillis();
        final int index = slideshowDecode.beginLoad(desiredIndex, now);
        if (index < 0 || index >= slideshowPhotos.size()) return;
        slideshowLoadingIdx = index;
        final int gen = slideshowGeneration;
        final String spec = slideshowPhotos.get(index);
        try {
            host.slideshowReads.execute(() -> {
                if (!slideshowRunning || gen != slideshowGeneration || host.isDestroyed()) {
                    host.handler.post(() -> {
                        slideshowDecode.onTaskDiscarded(index);
                        if (slideshowLoadingIdx == index) slideshowLoadingIdx = -1;
                    });
                    return;
                }
                Bitmap decoded = null;
                try {
                    decoded = spec.startsWith("builtin:")
                            ? WallpaperSource.load(host, "", Integer.parseInt(spec.substring(8)))
                            : WallpaperSource.load(host, spec, 0);
                } catch (Throwable ignored) {
                    decoded = null;
                }
                final Bitmap result = decoded;
                host.handler.post(() -> {
                    if (!slideshowRunning || gen != slideshowGeneration || host.isDestroyed()) {
                        if (result != null && !result.isRecycled()) result.recycle();
                        slideshowDecode.onTaskDiscarded(index);
                        if (slideshowLoadingIdx == index) slideshowLoadingIdx = -1;
                        return;
                    }
                    if (result != null) {
                        slideshowDecode.onLoadSuccess(index);
                        slideshowLoadingIdx = slideshowDecode.loadingIndex();
                        if (slideshowPrevious != null && slideshowPrevious != slideshowCurrent && !slideshowPrevious.isRecycled()) {
                            slideshowPrevious.recycle();
                        }
                        if (slideshowHasLastTransform) {
                            slideshowPrevScale = slideshowLastScale;
                            slideshowPrevPanX = slideshowLastPanX;
                            slideshowPrevPanY = slideshowLastPanY;
                        }
                        slideshowPrevious = slideshowCurrent;
                        slideshowCurrent = result;
                        slideshowLoadedIdx = index;
                        slideshowSwappedCycle = cycleIndex;
                    } else {
                        slideshowDecode.onLoadFailure(index, android.os.SystemClock.uptimeMillis());
                        slideshowLoadingIdx = slideshowDecode.loadingIndex();
                        loadSlideAt(desiredIndex, cycleIndex);
                    }
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException rejected) {
            slideshowDecode.onTaskDiscarded(index);
            if (slideshowLoadingIdx == index) slideshowLoadingIdx = -1;
        }
    }
    private final Paint surfacePaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
    private final Paint shadowPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
    private static final float SHADOW_PAD = 60f;
    private static final float CONTACT_SHADOW_PAD = 28f;
    private static final float SHADOW_SCALE = 0.5f;
    private static final Path STAR_ICON_PATH = buildStarIconPath();
    private static final Path INPUTS_ICON_PATH = buildInputsIconPath();

    private static Path buildStarIconPath() {
        Path p = new Path();
        for (int i = 0; i < 10; i++) {
            double ang = -Math.PI / 2 + i * Math.PI / 5.0;
            float r = (i % 2 == 0) ? 10.5f : 4.6f;
            float px = (float) (Math.cos(ang) * r), py = (float) (Math.sin(ang) * r) + .6f;
            if (i == 0) p.moveTo(px, py);
            else p.lineTo(px, py);
        }
        p.close();
        return p;
    }

    private static Path buildInputsIconPath() {
        Path p = new Path();
        p.moveTo(-4, -8);
        p.lineTo(7, -8);
        p.quadTo(10, -8, 10, -5);
        p.lineTo(10, 5);
        p.quadTo(10, 8, 7, 8);
        p.lineTo(-4, 8);
        return p;
    }
    private static final float CARD_GAP = 30f;
    private static final float SHELF_START_X = 112f;
    private static final int MAX_SHADOW_CACHE = 12;
    private static final int MAX_ROUNDED_BANNER_CACHE = 24;
    private static final class RoundedCardKey {
        final String id;
        final int artHash, artGen, kind, bw, bh, br, tint, surfPct;
        final boolean banner;
        final String label, glyph, inputIcon;
        RoundedCardKey(Tile tile, int bw, int bh, int br, int surfPct) {
            this.id = tile.id == null ? "" : tile.id;
            boolean hasArt = tile.artwork != null && !tile.artwork.isRecycled();
            this.artHash = hasArt ? System.identityHashCode(tile.artwork) : 0;
            this.artGen = hasArt ? tile.artwork.getGenerationId() : 0;
            this.kind = tile.kind;
            this.banner = tile.banner;
            this.bw = bw;
            this.bh = bh;
            this.br = br;
            this.tint = tile.tint;
            this.surfPct = surfPct;
            this.label = tile.label == null ? "" : tile.label;
            this.glyph = tile.glyph == null ? "" : tile.glyph;
            this.inputIcon = tile.inputIcon == null ? "" : tile.inputIcon;
        }
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof RoundedCardKey)) return false;
            RoundedCardKey k = (RoundedCardKey) o;
            return artHash == k.artHash && artGen == k.artGen && kind == k.kind && banner == k.banner
                    && bw == k.bw && bh == k.bh && br == k.br && tint == k.tint && surfPct == k.surfPct
                    && id.equals(k.id) && label.equals(k.label) && glyph.equals(k.glyph)
                    && inputIcon.equals(k.inputIcon);
        }
        @Override public int hashCode() {
            int h = id.hashCode();
            h = 31 * h + artHash;
            h = 31 * h + artGen;
            h = 31 * h + kind;
            h = 31 * h + (banner ? 1 : 0);
            h = 31 * h + bw;
            h = 31 * h + bh;
            h = 31 * h + br;
            h = 31 * h + tint;
            h = 31 * h + surfPct;
            h = 31 * h + label.hashCode();
            return h;
        }
    }
    private final LinkedHashMap<RoundedCardKey, Bitmap> roundedCardCache = new LinkedHashMap<RoundedCardKey, Bitmap>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<RoundedCardKey, Bitmap> eldest) {
            if (size() > MAX_ROUNDED_BANNER_CACHE) {
                Bitmap b = eldest.getValue();
                if (b != null && !b.isRecycled()) b.recycle();
                return true;
            }
            return false;
        }
    };
    private final LinkedHashMap<Long, Bitmap> focusedOverlayCache = new LinkedHashMap<Long, Bitmap>(12, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Bitmap> eldest) {
            if (size() > 8) {
                Bitmap b = eldest.getValue();
                if (b != null && !b.isRecycled()) b.recycle();
                return true;
            }
            return false;
        }
    };
    private final LinkedHashMap<Long, Bitmap[]> shadowCache = new LinkedHashMap<Long, Bitmap[]>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, Bitmap[]> eldest) {
            if (size() > MAX_SHADOW_CACHE) {
                Bitmap[] pair = eldest.getValue();
                if (pair != null) {
                    for (Bitmap b : pair) if (b != null && !b.isRecycled()) b.recycle();
                }
                return true;
            }
            return false;
        }
    };
    private final Matrix surfaceMatrix=new Matrix();
    private final RectF surfaceBounds=new RectF();
    private final LinearGradient surfaceGradient=new LinearGradient(0,0,0,1,
            DesignTokens.TILE_SURFACE_GRADIENT,new float[]{0,.14f,.28f,.62f,1},Shader.TileMode.CLAMP);
    private final LinearGradient sheenGradient=new LinearGradient(0,0,.78f,.56f,
            DesignTokens.TILE_SHEEN_GRADIENT,new float[]{0,.34f,1},Shader.TileMode.CLAMP);
    private final LinearGradient rimGradient=new LinearGradient(0,0,0,1,
            DesignTokens.TILE_RIM_GRADIENT,new float[]{0,.45f,1},Shader.TileMode.CLAMP);
    private final LinearGradient depthSlabGradient=new LinearGradient(0,0,1,0,
            DesignTokens.TILE_DEPTH_GRADIENT,new float[]{0f,.18f,.50f,.82f,1f},Shader.TileMode.CLAMP);
    private final MotionSpring entrance=new MotionSpring(1,15,.001f);
    private final MotionSpring edge=new MotionSpring(0,20,.001f);
    private final MotionSpring headerMenuExpand=new MotionSpring(0,22,.001f);
    private final MotionSpring[] headerFocus={
        new MotionSpring(0,20,.001f),
        new MotionSpring(0,20,.001f),
        new MotionSpring(0,20,.001f),
        new MotionSpring(0,20,.001f),
        new MotionSpring(0,20,.001f)
    };
    private final Paint magicPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
    private boolean edgeOpen;
    private int edgeSelected;
    private final String[] edgeItems={"添加应用","分组管理","编辑当前卡片","卡片外观","时钟与屏保","桌面设置"};
    void edge(boolean open){
        if(open&&headerMenu.isExpanded()){
            headerMenu.collapseToBrand();
            headerMenuExpand.target(0);
        }
        keyWake.confirmDownTracking=false;
        edgeOpen=open;
        edge.target(open?1:0);
        animateFocus();
        describeFocus();
    }
    private void edgeAction(){
        int action=edgeSelected;
        edge(false);
        if(action==0)host.library.show();
        else if(action==1)host.navigator.shelfGroups();
        else if(action==2)host.tileOptions();
        else if(action==3)host.appearanceSettings();
        else if(action==4)host.ambientSettings();
        else host.settings();
    }
    private String previewKey;
    private float overview;
    private UiMotion overviewAnimation;
    private UiMotion previewAmbientMotion, previewRecentMotion, posterRevealMotion;
    private boolean liveVideoReady;
    private float posterOverlayAlpha = 1f;
    private Runnable firstFrameListener;
    private boolean firstFrameNotified;
    boolean previewDirty=true;
    private final MotionSpring headerLeft=new MotionSpring(88,26,.05f),headerRight=new MotionSpring(302,26,.05f),headerAlpha=new MotionSpring(0,
            26,.001f);
    private static final float HEADER_ANCHOR_X=88f;
    private static final float HEADER_START_X=112f;
    private static final float HEADER_ICON_GAP=14f;
    private static final float HEADER_SUB_ICON_GAP=12f;
    private static final float HEADER_ITEM_GAP=48f;
    private static final float HEADER_PILL_PAD_X=22f;
    private final float[] headerIconX=new float[HomeHeaderMenu.LEFT_SLOT_COUNT];
    private final float[] headerTextX=new float[HomeHeaderMenu.LEFT_SLOT_COUNT];
    private final float[] headerContentLeft=new float[HomeHeaderMenu.LEFT_SLOT_COUNT];
    private final float[] headerContentRight=new float[HomeHeaderMenu.LEFT_SLOT_COUNT];
    private float headerChevronX=272f;
    private float headerCollapsedRight=304f;
    private float headerDividerX=318f;
    private float headerTotalRight=1160f;
    private void measureHeader(){
        // Slot 0: Collapsible MarcoTV brand trigger
        headerContentLeft[0]=Math.round(HEADER_START_X);
        headerIconX[0]=Math.round(headerContentLeft[0]+17f);
        headerTextX[0]=Math.round(headerIconX[0]+17f+HEADER_ICON_GAP);
        paint.setTypeface(bold);
        paint.setTextSize(DesignTokens.TEXT_CAPTION);
        float brandWidth=paint.measureText(HomeHeaderMenu.BRAND_LABEL);
        headerChevronX=Math.round(headerTextX[0]+brandWidth+15f);
        headerContentRight[0]=Math.round(headerChevronX+8f);
        headerCollapsedRight=headerContentRight[0]+HEADER_PILL_PAD_X;
        headerDividerX=Math.round(headerCollapsedRight+14f);

        // Slots 1..4: 桌面设置, Marco 互联, Magic Desktop, 应用管理
        float[] iconHalf={15f,20f,18f,14f};
        float cursor=headerDividerX+28f;
        paint.setTypeface(normal);
        paint.setTextSize(DesignTokens.TEXT_CAPTION);
        for(int i=1;i<HomeHeaderMenu.LEFT_SLOT_COUNT;i++){
            headerContentLeft[i]=Math.round(cursor);
            headerIconX[i]=Math.round(headerContentLeft[i]+iconHalf[i-1]);
            headerTextX[i]=Math.round(headerIconX[i]+iconHalf[i-1]+HEADER_SUB_ICON_GAP);
            float textWidth=paint.measureText(HomeHeaderMenu.EXPANDED_LABELS[i-1]);
            headerContentRight[i]=Math.round(headerTextX[i]+textWidth);
            cursor=headerContentRight[i]+HEADER_ITEM_GAP;
        }
        headerTotalRight=headerContentRight[HomeHeaderMenu.LEFT_SLOT_COUNT-1]+HEADER_PILL_PAD_X;
    }
    private float headerFit(){
        float available=clockScene.left(appearanceCache.snapshot())-132f-HEADER_ANCHOR_X;
        float needed=Math.max(1f,headerTotalRight-HEADER_ANCHOR_X);
        return Math.min(1f,Math.max(.72f,available/needed));
    }
    private float headerPosition(float x){
        return HEADER_ANCHOR_X+(x-HEADER_ANCHOR_X)*headerFit();
    }
    private void previewTransform(float value){
        overview=value;
        if(overviewRenderer.hasStage()){
            overviewRenderer.applyStage(value);
        }else{
            super.invalidate();
        }
    }
    void setFirstFrameListener(Runnable listener) {
        firstFrameListener = listener;
        if (firstFrameNotified && listener != null) {
            listener.run();
        }
    }
    void coverWithPosterImmediately() {
        liveVideoReady = false;
        if (posterRevealMotion != null) {
            posterRevealMotion.snap(1f);
        } else {
            posterOverlayAlpha = 1f;
        }
        syncWallpaperLayer();
    }
    void setLiveVideoReady(boolean ready){
        if(liveVideoReady==ready && (ready || posterOverlayAlpha >= 0.999f))return;
        liveVideoReady=ready;
        android.util.Log.i("MarcoTV", "HomeView poster overlay ready=" + ready + " posterAlpha=" + posterOverlayAlpha);
        if(posterRevealMotion==null){
            posterRevealMotion=new UiMotion(this,posterOverlayAlpha,18,v->{
                posterOverlayAlpha=Math.max(0f,Math.min(1f,v));
                syncWallpaperLayer();
            });
        }
        if(ready){
            posterRevealMotion.to(0f);
        }else{
            posterRevealMotion.snap(1f);
            syncWallpaperLayer();
        }
    }
    @Override public void invalidate(){
        previewDirty=true;
        super.invalidate();
    }
    final OverviewRenderer overviewRenderer=new OverviewRenderer(this);
    float wifiAnchorX(){
        return (getWidth()-1920*Math.min(getWidth()/1920f,getHeight()/1080f))/2+(clockScene.left(appearanceCache.snapshot())-70)*Math.min(getWidth()/1920f,
                getHeight()/1080f);
    }
    float wifiAnchorY(){
        float s=Math.min(getWidth()/1920f,getHeight()/1080f);
        return (getHeight()-1080*s)/2+110*s;
    }
    private float previewAmbient, previewRecent;
    ValueAnimator previewFade;
    private int previewSavedRow=-2;
    void preview(String key){
        boolean wasNull=previewKey==null;
        boolean nowNull=key==null;
        if(wasNull!=nowNull){
            if(overviewAnimation==null)overviewAnimation=new UiMotion(this,overview,26,this::previewTransform);
            if(!nowNull&&overview<=0.001f){
                // Start the 3D entrance on the next vsync so dialog inflation/layout never eats frame 1.
                postOnAnimation(()->{
                    if(previewKey!=null)overviewAnimation.to(1);
                });
            }else{
                overviewAnimation.to(nowNull?0:1);
            }
        }
        if(key!=null&&previewSavedRow==-2){
            previewSavedRow=row;
            if(headerMenu.isExpanded()){
                headerMenu.collapseToBrand();
                headerMenuExpand.snap(0);
            }
            if(row<0){
                row=0;
                animateFocus();
            }
        }
        else if(key==null&&previewSavedRow!=-2){
            int restore=previewSavedRow;
            previewSavedRow=-2;
            if(row!=restore){
                row=restore;
                animateFocus();
            }
        }
        boolean wantRecent=key!=null&&key.startsWith("recent_");
        boolean wantAmbient=key!=null&&key.startsWith("ambient_");
        boolean wantWeather=isWeatherPreviewKey(key);
        boolean changedScene=wasNull||nowNull
                ||previewKey.startsWith("recent_")!=wantRecent
                ||previewKey.startsWith("ambient_")!=wantAmbient
                ||isWeatherPreviewKey(previewKey)!=wantWeather
                ||!previewKey.equals(key);
        previewKey=key;
        if(previewFade!=null)previewFade.cancel();
        if(previewAmbientMotion==null){
            previewAmbientMotion=new UiMotion(this,previewAmbient,20,v->{
                previewAmbient=Math.max(0f,Math.min(1f,v));
                syncWallpaperLayer();
                super.invalidate();
            });
        }
        if(previewRecentMotion==null){
            previewRecentMotion=new UiMotion(this,previewRecent,22,v->{
                previewRecent=Math.max(0f,Math.min(1f,v));
                syncWallpaperLayer();
                super.invalidate();
            });
        }
        if("ambient_transition".equals(key)){
            previewAmbientMotion.cancel();
            previewRecentMotion.to(0f);
            replayPreview();
            return;
        }
        if(wasNull||nowNull){
            previewAmbientMotion.snap(wantAmbient?1f:0f);
            previewRecentMotion.snap(wantRecent?1f:0f);
        }else{
            previewAmbientMotion.to(wantAmbient?1f:0f);
            previewRecentMotion.to(wantRecent?1f:0f);
        }
        syncWallpaperLayer();
        if(changedScene)invalidate();
    }
    void replayPreview(){
        if(!"ambient_transition".equals(previewKey))return;
        if(previewFade!=null)previewFade.cancel();
        previewAmbient=0;
        syncWallpaperLayer();
        previewFade=ValueAnimator.ofFloat(0,1);
        previewFade.setDuration(appearanceCache.ambientTransitionSeconds*1000L);
        previewFade.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        previewFade.addUpdateListener(a->{
            previewAmbient=(float)a.getAnimatedValue();
            syncWallpaperLayer();
            invalidate();
        });
        previewFade.start();
    }

    HomeView(MainActivity host) {
        super(host);
        this.host = host;
        accessibilityManager = (android.view.accessibility.AccessibilityManager) host.getSystemService(android.content.Context.ACCESSIBILITY_SERVICE);
        mover=new CardMover(host,this);
        clockScene=new ClockScene(host,HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setBackgroundColor(Color.TRANSPARENT);
        setContentDescription("Marco TV。方向键选择应用，确定键打开，菜单键设置。");
        // Keep the window GPU renderer, without caching the entire animated screen
        // in an extra hardware layer on memory-constrained television GPUs.
        setLayerType(View.LAYER_TYPE_NONE, null);
        measureHeader();
        loadAppearance();
    }

    void refreshAppearance() {
        loadAppearance();
    }

    void loadAppearance() {
        appearanceCache.setPerformanceAutoTier(host.performanceAutoTier());
        appearanceCache.reload(host.appearance(), host.preferences);
        radius = appearanceCache.cardRadius;
        focusScale = appearanceCache.focusScale;
        labelOpacity = appearanceCache.labelOpacity;
        surfaceStrength = appearanceCache.surfaceStrength;
        motionSpeed = appearanceCache.motionSpeed;
        focusDampingRatio = appearanceCache.focusDampingRatio;
        if (appearanceCache.shadowLayers <= 0) recycleShadows();
        if (!appearanceCache.parallaxEnabled) focusParallax.reset();
        if (!appearanceCache.effectiveLaunchTransitionEnabled()) cancelLaunchTransition();
        if (!appearanceCache.leftEdgeMenuEnabled && edgeOpen) edge(false);
        applyFocusDamping();
        syncWallpaperLayer();
    }

    private void applyFocusDamping() {
        for (Row r : rows) {
            for (Tile t : r.tiles) {
                t.emphasis.setDampingRatio(focusDampingRatio);
            }
        }
    }

    void onPreferencesChanged() {
        appearanceCache.invalidate();
        loadAppearance();
        invalidate();
    }
    void describeFocus() {
        if(host.recents!=null&&host.recents.visible){
            host.recents.describe();
            return;
        }
        if(mover.active()){
            String movingLabel = mover.movingRow.tiles.get(mover.movingRow.selected).label;
            if (mover.isMergeReady() && mover.hoverTargetIndex() >= 0 && mover.hoverTargetIndex() < mover.movingRow.tiles.size()) {
                setContentDescription("合并预备：与" + mover.mergeTargetLabel() + "合并，确定合并为文件夹，方向键继续移动，返回取消预备");
            } else {
                setContentDescription("移动卡片，" + movingLabel + "，左右换位，停留 0.6 秒进入合并预备，确定放下，返回取消");
            }
        }
        else if(edgeOpen)setContentDescription("分类操作栏，"+edgeItems[edgeSelected]);
        else if(row==-2&&host.playback!=null&&host.playback.item!=null) setContentDescription("正在播放，"+host.playback.item.title+"，"+host.playback.item.source);
        else if(row==-1)setContentDescription(headerMenu.describeSelected());
        else if (rows.isEmpty()) setContentDescription("Marco TV，暂无可见卡片，按菜单键恢复隐藏的卡片");
        else if (row >= 0 && row < rows.size() && !rows.get(row).tiles.isEmpty())
                setContentDescription(rows.get(row).title + "，" + rows.get(row).tiles.get(rows.get(row).selected).label);
        else setContentDescription(appearanceCache.leftEdgeMenuEnabled
                ? "我的应用，暂无应用，按左键展开菜单添加应用"
                : "我的应用，暂无应用，按确定键管理应用或分组");
    }

    void resetToApps() {
        mover.reset();
        edgeOpen=false;
        edge.snap(0);
        headerMenu.collapseToBrand();
        headerMenuExpand.snap(0);
        focusParallax.reset();
        cancelLaunchTransition();
        stopMotion();
        row = 0;
        section.snap(0);
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            r.selected = Math.max(0, Math.min(r.selected, r.tiles.size() - 1));
            for (int j = 0; j < r.tiles.size(); j++) r.tiles.get(j).emphasis.snap(i == 0 && j == r.selected ? 1 : 0);
        }
        ensureVisible();
        animateFocus();
        describeFocus();
        invalidate();
    }

    void setIdle(boolean value) {
        if (value == idleMode && ((fade != null && fade.isRunning()) || ambientProgress == (value ? 1 : 0))) {
            if (value) startPhotoSlideshowIfConfigured();
        else stopPhotoSlideshow(true);
        if (!value) host.armIdle();
            return;
        }
        idleMode = value;
        if (value && headerMenu.isExpanded()) {
            headerMenu.collapseToBrand();
            headerMenuExpand.snap(0);
        }
        host.idleChanged(value);
        if (fade != null) fade.cancel();
        fade = ValueAnimator.ofFloat(ambientProgress, value ? 1 : 0);
        fade.setDuration(value ? appearanceCache.ambientTransitionSeconds * 1000L : 400);
        fade.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        fade.addUpdateListener(a -> {
            ambientProgress = (float) a.getAnimatedValue();
            uiAlpha = 1 - Math.min(1, ambientProgress * 4);
            syncWallpaperLayer();
            invalidate();
        });
        fade.start();
        if (value) startPhotoSlideshowIfConfigured();
        else stopPhotoSlideshow(true);
        if (!value) host.armIdle();
    }

    void animateFocus() {
        int sel=headerMenu.selected();
        float left=sel<HomeHeaderMenu.SLOT_WIFI?headerPosition(headerContentLeft[sel]-HEADER_PILL_PAD_X):clockScene.left(appearanceCache.snapshot())-102;
        float right=sel<HomeHeaderMenu.SLOT_WIFI?headerPosition(headerContentRight[sel]+HEADER_PILL_PAD_X):clockScene.left(appearanceCache.snapshot())-38;
        if(headerAlpha.value==0){
            headerLeft.snap(left);
            headerRight.snap(right);
        }else{
            headerLeft.target(left);
            headerRight.target(right);
        }
        headerAlpha.target(row==-1?1:0);
        headerMenuExpand.target(row==-1&&headerMenu.isExpanded()?1:0);
        section.target(Math.max(0, row));
        for(int i=0;i<headerFocus.length;i++)headerFocus[i].target(row==-1&&sel==i?1:0);
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            for (int j = 0; j < r.tiles.size(); j++) {
                Tile t = r.tiles.get(j);
                float target = i == row && j == r.selected ? 1 : 0;
                if (appearanceCache.snapFocusScale) {
                    t.emphasis.snap(target);
                } else {
                    t.emphasis.setDampingRatio(focusDampingRatio);
                    t.emphasis.target(target);
                }
            }
        }
        if (!motionScheduled && host.foreground && isAttachedToWindow()) {
            motionScheduled = true;
            lastFrameNanos = 0;
            Choreographer.getInstance().postFrameCallback(motionFrame);
        }
        invalidate();
    }

    void enter(){
        cancelLaunchTransition();
        entrance.snap(0);
        entrance.target(1);
        animateFocus();
    }

    boolean isFocusedHomeTile(Tile tile) {
        if (tile == null || row < 0 || row >= rows.size()) return false;
        Row r = rows.get(row);
        return r.selected >= 0 && r.selected < r.tiles.size() && r.tiles.get(r.selected) == tile;
    }

    boolean beginLaunchTransition(Tile tile, Runnable onReady) {
        if (tile == null || onReady == null) return false;
        if (!host.foreground || !isAttachedToWindow() || !appearanceCache.effectiveLaunchTransitionEnabled()) return false;
        if (!isFocusedHomeTile(tile)) return false;
        int targetRow = row;
        int targetIndex = rows.get(targetRow).selected;
        if (!launchTransition.start(targetRow, targetIndex)) return false;
        pendingLaunchAction = onReady;
        if (!motionScheduled) {
            motionScheduled = true;
            lastFrameNanos = 0;
            Choreographer.getInstance().postFrameCallback(motionFrame);
        }
        invalidate();
        return true;
    }

    private void cancelLaunchDispatchWatchdog() {
        host.handler.removeCallbacks(launchDispatchWatchdog);
    }

    private void armLaunchDispatchWatchdog() {
        cancelLaunchDispatchWatchdog();
        if (launchTransition.shouldArmDispatchWatchdog()) {
            host.handler.postDelayed(launchDispatchWatchdog, LaunchTransitionModel.DISPATCH_WATCHDOG_TIMEOUT_MS);
        }
    }

    private void onLaunchDispatchWatchdogTimeout() {
        if (launchTransition.expireDispatchWatchdogIfDue(android.os.SystemClock.uptimeMillis())) {
            pendingLaunchAction = null;
            Diagnostics.event("LAUNCH_TRANSITION_TIMEOUT");
            animateFocus();
            invalidate();
        }
    }

    void cancelLaunchTransition() {
        cancelLaunchDispatchWatchdog();
        pendingLaunchAction = null;
        if (launchTransition.isActive()) {
            launchTransition.cancel();
            invalidate();
        }
    }

    void onActivityPauseLaunchTransition() {
        cancelLaunchDispatchWatchdog();
        if (launchTransition.onActivityPause()) {
            pendingLaunchAction = null;
            invalidate();
        }
    }

    private void advanceMotion(long frameNanos) {
        if (!host.foreground || !isAttachedToWindow()) {
            motionScheduled = false;
            return;
        }
        float rawDt = lastFrameNanos == 0 ? 1f / 60 : Math.min(0.05f, (frameNanos - lastFrameNanos) / 1_000_000_000f);
        lastFrameNanos = frameNanos;
        float dt = rawDt * motionSpeed;
        boolean moving = section.step(dt);
        moving|=edge.step(dt);
        moving|=entrance.step(dt);
        moving|=headerMenuExpand.step(dt);
        moving|=focusParallax.step(dt);
        boolean launchMoving = launchTransition.step(rawDt);
        moving |= launchMoving;
        for(MotionSpring focus:headerFocus)moving|=focus.step(dt);
        moving|=headerLeft.step(dt);
        moving|=headerRight.step(dt);
        moving|=headerAlpha.step(dt);
        for (Row r : rows) {
            moving |= r.scroll.step(dt);
            for (Tile t : r.tiles) {
                moving |= t.emphasis.step(dt);
                moving |= t.press.step(dt);
            }
        }
        invalidate();
        if (!launchMoving && launchTransition.consumeReady(android.os.SystemClock.uptimeMillis())) {
            armLaunchDispatchWatchdog();
            Runnable action = pendingLaunchAction;
            pendingLaunchAction = null;
            if (action != null) action.run();
        }
        if (moving) Choreographer.getInstance().postFrameCallback(motionFrame);
        else {
            motionScheduled = false;
            lastFrameNanos = 0;
        }
    }

    void stopMotion() {
        stopMotion(false);
    }

    void stopMotion(boolean keepDispatchedLaunchTransition) {
        stopPhotoSlideshow(true);
        focusParallax.reset();
        if (keepDispatchedLaunchTransition) onActivityPauseLaunchTransition();
        else cancelLaunchTransition();
        for(Row r:rows)for(Tile t:r.tiles)t.press.snap(0);
        Choreographer.getInstance().removeFrameCallback(motionFrame);
        motionScheduled = false;
        lastFrameNanos = 0;
    }

    @Override protected void onDetachedFromWindow() {
        stopMotion();
        if(overviewAnimation!=null){overviewAnimation.dispose();overviewAnimation=null;}
        if(previewAmbientMotion!=null){previewAmbientMotion.dispose();previewAmbientMotion=null;}
        if(previewRecentMotion!=null){previewRecentMotion.dispose();previewRecentMotion=null;}
        if(posterRevealMotion!=null){posterRevealMotion.dispose();posterRevealMotion=null;}
        clockScene.release();
        overviewRenderer.detach();
        recycleShadows();
        clearBannerCache();
        super.onDetachedFromWindow();
    }

    private float clampedEmphasis(Tile t) {
        return Math.max(0, Math.min(1, t.emphasis.value));
    }

    void ensureVisible() {
        if (row < 0 || row >= rows.size()) return;
        Row r = rows.get(row);
        if (r.tiles.isEmpty()) {
            r.scroll.target(0);
            return;
        }
        int sel = Math.max(0, Math.min(r.selected, r.tiles.size() - 1));
        float target = 0f;
        if (sel > 0) {
            float prevLeft = tileCenterX(r, sel - 1) - tileWidth(r.tiles.get(sel - 1)) * 0.5f;
            target = Math.max(0f, prevLeft - SHELF_START_X);
        }
        float selW = tileWidth(r.tiles.get(sel));
        float selRight = tileCenterX(r, sel) + selW * 0.5f;
        if (selRight - target > 1920f - SHELF_START_X) {
            target = Math.max(target, selRight - (1920f - SHELF_START_X));
        }
        r.scroll.target(target);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        overviewRenderer.draw(canvas,overview);
        if (!firstFrameNotified && getWidth() > 0 && getHeight() > 0) {
            firstFrameNotified = true;
            Runnable listener = firstFrameListener;
            if (listener != null) listener.run();
        }
    }
    void drawScene(Canvas canvas){
        float ambient=previewKey==null?ambientProgress:previewAmbient;
        float contentAlpha=previewKey==null?uiAlpha:1-Math.min(1,ambient*4);
        if(previewKey==null&&host.phone!=null&&host.phone.ambientPreview()){
            ambient=1;
            contentAlpha=0;
        }
        scale = Math.min(getWidth() / 1920f, getHeight() / 1080f);
        offsetY = (getHeight() - 1080 * scale) / 2;
        canvas.save();
        canvas.translate((getWidth() - 1920 * scale) / 2, offsetY);
        canvas.scale(scale, scale);
        if(host.recents.visible){
            host.recents.draw(canvas,false,1f);
            canvas.restore();
            return;
        }
        if(previewKey!=null&&previewRecent>=0.995f){
            host.recents.draw(canvas,true,1f);
            canvas.restore();
            return;
        }
        float desktopVis = previewKey!=null ? (1f - previewRecent) : 1f;
        android.content.SharedPreferences appearance = appearanceCache.snapshot();
        frameFestiveDressActive = appearanceCache.isFestiveDressActive(System.currentTimeMillis());
        int dimPct = appearanceCache.wallpaperDim;
        boolean brightHeader = DesktopContrast.isBright(DesktopContrast.effectiveLuminance(wallTopLeftLum, dimPct));
        boolean brightTopRight = DesktopContrast.isBright(DesktopContrast.effectiveLuminance(wallTopRightLum, dimPct));
        desktopBrightShelf = DesktopContrast.isBright(DesktopContrast.effectiveLuminance(wallShelfLum, dimPct));
        // Only the real idle screen drifts; previews and phone previews stay put.
        float launchOtherAlpha = launchTransition.otherContentAlphaMultiplier();
        if (desktopVis > 0.05f) {
            boolean weatherPreview = isWeatherPreviewKey(previewKey);
            clockScene.setTopRightLuminance(wallTopRightLum);
            clockScene.setWeather(currentWeather, weatherPreview);
            if (launchTransition.isActive()) {
                int clockLayer = canvas.saveLayerAlpha(0, 0, 1920, 340, Math.round(255f * launchOtherAlpha));
                clockScene.draw(canvas, appearance, ambient, previewKey == null && (host.phone == null || !host.phone.ambientPreview()));
                canvas.restoreToCount(clockLayer);
            } else {
                clockScene.draw(canvas, appearance, ambient, previewKey == null && (host.phone == null || !host.phone.ambientPreview()));
            }
        }
        contentAlpha *= desktopVis;
        if (contentAlpha > 0.005f) {
            float chromeAlpha = contentAlpha * launchOtherAlpha;
            float wifiX = clockScene.left(appearance) - 70;
            int muted = alphaColor(brightTopRight ? DesignTokens.HOME_HEADER_MUTED_DARK : DesignTokens.HOME_HEADER_MUTED_LIGHT, chromeAlpha);
            float expand = clamp01(headerMenuExpand.value);
            float fit = headerFit();
            float barRight = headerCollapsedRight + (headerTotalRight - headerCollapsedRight) * expand;
            if (HomeHierarchyPolicy.shouldDrawHeaderContainer(expand)) {
                int bgSave = canvas.save();
                canvas.translate(HEADER_ANCHOR_X * (1 - fit), 0);
                canvas.scale(fit, 1);
                rect.set(HEADER_ANCHOR_X, 72, barRight, 154);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(alphaColor(DesignTokens.GLASS_FILL, chromeAlpha * expand));
                canvas.drawRoundRect(rect, 26, 26, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f);
                paint.setColor(alphaColor(DesignTokens.GLASS_STROKE, chromeAlpha * expand));
                canvas.drawRoundRect(rect, 26, 26, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.restoreToCount(bgSave);
            }
            if (headerAlpha.value > .001f) {
                boolean inExpandedBar = expand > .2f && headerMenu.selected() < HomeHeaderMenu.SLOT_WIFI;
                boolean brightFocusedSlot = !inExpandedBar
                        && ((headerMenu.selected() < HomeHeaderMenu.SLOT_WIFI && brightHeader)
                        || (headerMenu.selected() == HomeHeaderMenu.SLOT_WIFI && brightTopRight));
                int pillColor = HomeHierarchyPolicy.headerFocusPillColor(inExpandedBar, brightFocusedSlot);
                paint.setShader(null);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(alphaColor(pillColor, chromeAlpha * headerAlpha.value));
                rect.set(headerLeft.value, 76, headerRight.value, 150);
                canvas.drawRoundRect(rect, DesignTokens.RADIUS_M, DesignTokens.RADIUS_M, paint);
                if (inExpandedBar) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(1.2f);
                    paint.setColor(alphaColor(DesignTokens.GLASS_PILL_EXPANDED_STROKE, chromeAlpha * headerAlpha.value * expand));
                    canvas.drawRoundRect(rect, DesignTokens.RADIUS_M, DesignTokens.RADIUS_M, paint);
                    paint.setStyle(Paint.Style.FILL);
                }
            }
            int headerSave = canvas.save();
            canvas.translate(HEADER_ANCHOR_X * (1 - fit), 0);
            canvas.scale(fit, 1);
            paint.setTypeface(normal);
            paint.setTextSize(DesignTokens.TEXT_CAPTION);
            float labelBaseline = 113f - (paint.ascent() + paint.descent()) / 2f;
            float darkBrandWeight = HomeHierarchyPolicy.collapsedBrandDarkInkWeight(brightHeader, expand);
            int brandRgb = blendColor(DesignTokens.TEXT_WHITE, DesktopContrast.INK_COLOR, darkBrandWeight) & DesignTokens.RGB_MASK;
            float brandFocus = clamp01(headerFocus[0].value);
            int brandColor = alphaColor((Math.round(218 + 37 * brandFocus) << 24) | brandRgb, chromeAlpha);
            brandIcon(canvas, headerIconX[0], 113, brandColor, brandFocus);
            text(canvas, HomeHeaderMenu.BRAND_LABEL, headerTextX[0], labelBaseline, DesignTokens.TEXT_CAPTION, bold, brandColor, Paint.Align.LEFT);
            int chevronColor = alphaColor((Math.round(145 + 95 * Math.max(brandFocus, expand)) << 24) | brandRgb, chromeAlpha);
            chevronIcon(canvas, headerChevronX, 113, chevronColor, expand);
            if (host.phone != null && host.phone.active() && expand < 0.4f) {
                paint.setColor(alphaColor(DesignTokens.ONLINE_DOT, chromeAlpha * (1f - expand / 0.4f)));
                canvas.drawCircle(headerIconX[0] + 16f, 95f, 4.2f, paint);
            }
            if (expand > .01f) {
                float itemAlpha = chromeAlpha * clamp01((expand - 0.10f) / 0.90f);
                int clipSave = canvas.save();
                headerClipPath.reset();
                rect.set(HEADER_ANCHOR_X, 72, barRight, 154);
                headerClipPath.addRoundRect(rect, 26, 26, Path.Direction.CW);
                canvas.clipPath(headerClipPath);
                canvas.translate(-22f * (1f - expand), 0);
                paint.setShader(null);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f);
                paint.setColor(alphaColor(DesignTokens.GLASS_DIVIDER_STRONG, itemAlpha));
                canvas.drawLine(headerDividerX, 95, headerDividerX, 131, paint);
                paint.setStyle(Paint.Style.FILL);
                for (int i = 1; i < HomeHeaderMenu.LEFT_SLOT_COUNT; i++) {
                    float focus = clamp01(headerFocus[i].value);
                    int color = alphaColor((Math.round(206 + 49 * focus) << 24) | DesignTokens.RGB_MASK, itemAlpha);
                    float ix = headerIconX[i], tx = headerTextX[i];
                    if (i == HomeHeaderMenu.SLOT_SETTINGS) {
                        gearIcon(canvas, ix, 113, color, focus);
                    } else if (i == HomeHeaderMenu.SLOT_CONNECT) {
                        connectIcon(canvas, ix, 112, color, focus);
                    } else if (i == HomeHeaderMenu.SLOT_MAGIC) {
                        magicIcon(canvas, ix, 112, color, focus);
                    } else {
                        allAppsIcon(canvas, ix, 113, color, focus);
                    }
                    text(canvas, HomeHeaderMenu.EXPANDED_LABELS[i - 1], tx, labelBaseline, DesignTokens.TEXT_CAPTION, normal, color, Paint.Align.LEFT);
                }
                if (host.phone != null && host.phone.active()) {
                    float connectFocus = clamp01(headerFocus[HomeHeaderMenu.SLOT_CONNECT].value);
                    paint.setColor(alphaColor(DesignTokens.ONLINE_DOT, itemAlpha));
                    canvas.drawCircle(headerIconX[HomeHeaderMenu.SLOT_CONNECT] + 20 + 1.8f * connectFocus, 95 + 1.0f * connectFocus, 4.5f, paint);
                }
                canvas.restoreToCount(clipSave);
            }
            canvas.restoreToCount(headerSave);
            int topRightActive = alphaColor(brightTopRight ? DesktopContrast.INK_COLOR : Color.WHITE, chromeAlpha);
            wifiIcon(canvas, Math.round(wifiX), 113, row == -1 && headerMenu.selected() == HomeHeaderMenu.SLOT_WIFI ? topRightActive : muted, chromeAlpha);
            if (mover.active()) {
                if (mover.isMergeReady()) {
                    String rawTarget = mover.mergeTargetLabel();
                    String clippedTarget = rawTarget.isEmpty() ? "" : "「" + clippedLabel(rawTarget, 260f, 24f) + "」";
                    String moveHint = (clippedTarget.isEmpty() ? "" : "与" + clippedTarget + "合并 · ")
                            + "确定合并为文件夹 · 方向键继续移动 · 返回取消预备";
                    rect.set(340f, 926f, 1580f, 992f);
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(DesignTokens.GLASS_FILL);
                    canvas.drawRoundRect(rect, 33f, 33f, paint);
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(2f);
                    paint.setColor(DesignTokens.FOLDER_HOVER_RING);
                    canvas.drawRoundRect(rect, 33f, 33f, paint);
                    paint.setStyle(Paint.Style.FILL);
                    shadowText(canvas, moveHint, 960f, 967f, 24f, bold, DesignTokens.TEXT_WHITE, Paint.Align.CENTER, 1f);
                } else {
                    String moveHint = "左右换位  ·  停留 0.6 秒进入合并预备  ·  确定放下  ·  返回取消";
                    shadowText(canvas, moveHint, 960, 960, 26, bold, desktopBrightShelf ? DesktopContrast.INK_COLOR : Color.WHITE, Paint.Align.CENTER, 1f);
                }
            }
            if(host.playback!=null&&host.playback.item!=null)drawPlayback(canvas,chromeAlpha);
            if (rows.isEmpty()) shadowText(canvas, host.allTiles.isEmpty() ? "正在读取应用…" : "没有可见卡片，按菜单键恢复", 112, 480, DesignTokens.TEXT_HEADLINE, normal, alphaColor(desktopBrightShelf ? DesktopContrast.INK_COLOR : Color.WHITE,
                    chromeAlpha), Paint.Align.LEFT, chromeAlpha);
            else {
                // Keep the moving shelves inside the content area, clear of the fixed clock,
                // with continuous distance + per-row Y-coordinate bottom attenuation (zero saveLayer).
                float centerY = shelfCenterY();
                float pitch = HomeShelfScrollPolicy.rowPitch(centerY, cardHeight());
                float edgeAlpha = 1f - edge.value * .35f;
                int shelfClip = canvas.save();
                canvas.clipRect(0, HomeShelfScrollPolicy.CLIP_TOP, 1920, HomeShelfScrollPolicy.CLIP_BOTTOM);
                drawVisibleShelves(canvas, centerY, pitch, contentAlpha * edgeAlpha);
                canvas.restoreToCount(shelfClip);
            }
            if(edge.value>.002f&&previewKey==null)drawEdge(canvas,contentAlpha);
        }
        if(previewKey!=null&&previewRecent>0.005f){
            host.recents.draw(canvas,true,previewRecent);
        }
        canvas.restore();
    }

    private static boolean isWeatherPreviewKey(String key) {
        return key != null && (key.startsWith("weather") || "ambient_weather".equals(key));
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private int alphaColor(int color, float a) {
        return (color & DesignTokens.RGB_MASK) | (Math.round(Color.alpha(color) * clamp01(a)) << 24);
    }

    private static int blendColor(int from, int to, float t) {
        float k = clamp01(t);
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * k);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * k);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * k);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * k);
        return Color.argb(a, r, g, b);
    }

    private void currentPlaybackBounds(RectF out) {
        if (appearanceCache.nowPlayingStyle == NowPlaying.STYLE_CLOCK_CAPSULE) {
            float expand = clamp01(headerMenuExpand.value);
            float animBarRight = headerCollapsedRight + (headerTotalRight - headerCollapsedRight) * expand;
            float headerRight = headerPosition(animBarRight);
            float[] b = HomeHierarchyPolicy.computeClockCapsuleBounds(clockScene.left(appearanceCache.snapshot()), headerRight);
            out.set(b[0], b[1], b[2], b[3]);
        } else {
            out.set(112f, 192f, 742f, 310f);
        }
    }

    private void drawPlayback(Canvas canvas,float opacity) {
        NowPlaying.Item item=host.playback.item;
        int styleMode = appearanceCache.nowPlayingStyle;
        if (styleMode == NowPlaying.STYLE_CLOCK_CAPSULE) {
            currentPlaybackBounds(rect);
            float capVis = HomeHierarchyPolicy.clockCapsuleVisibility(rect.width());
            opacity *= capVis;
            if (opacity <= 0.01f) return;
            boolean focused = (row == -2);
            boolean brightBg = clockScene.isBrightClockArea(appearanceCache.snapshot());
            int restBg = brightBg ? 0x36101824 : 0x381A2436;
            int restFg = brightBg ? 0xEE111822 : DesignTokens.PLAYBACK_FG_REST;
            int restSub = brightBg ? 0xBB232F3E : DesignTokens.PLAYBACK_SUB_REST;
            paint.setColor(alphaColor(focused ? DesignTokens.PLAYBACK_BG_FOCUS : restBg, opacity));
            canvas.drawRoundRect(rect, 32f, 32f, paint);
            if (!focused) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.2f);
                paint.setColor(alphaColor(brightBg ? 0x26000000 : 0x2EFFFFFF, opacity));
                canvas.drawRoundRect(rect, 32f, 32f, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            int fg = alphaColor(focused ? DesignTokens.PLAYBACK_FG_FOCUS : restFg, opacity);
            int sub = alphaColor(focused ? DesignTokens.PLAYBACK_SUB_FOCUS : restSub, opacity);
            float artSize = 46f;
            float artLeft = rect.left + 10f;
            float artTop = rect.centerY() - artSize * 0.5f;
            if (item.artwork != null && !item.artwork.isRecycled()) {
                int save = canvas.save();
                playbackClip.reset();
                iconBounds.set(artLeft, artTop, artLeft + artSize, artTop + artSize);
                playbackClip.addRoundRect(iconBounds, 23f, 23f, Path.Direction.CW);
                canvas.clipPath(playbackClip);
                artworkPaint.setAlpha(Math.round(255 * opacity));
                canvas.drawBitmap(item.artwork, null, iconBounds, artworkPaint);
                canvas.restoreToCount(save);
            } else {
                icon(canvas, item.playing ? "\ue037" : "\ue034", artLeft + artSize * 0.5f, rect.centerY(), 26f, fg);
            }
            // Live status indicator dot
            paint.setColor(alphaColor(item.playing ? 0xFF56E39F : 0xFFFFC96B, opacity));
            canvas.drawCircle(rect.right - 18f, rect.centerY(), 4.5f, paint);

            int availTextW = Math.max(120, Math.round(rect.width() - 96f));
            if (!Objects.equals(item.title, lastPlaybackTitle)
                    || lastPlaybackLayoutStyle != styleMode
                    || lastPlaybackLayoutMaxW != availTextW) {
                lastPlaybackTitle = item.title;
                clippedPlaybackTitle = clippedLabel(item.title == null ? "" : item.title, availTextW, 19);
            }
            String capsuleSub = (item.playing ? "播放中 · " : "已暂停 · ") + (item.source == null ? "" : item.source);
            if (!Objects.equals(capsuleSub, lastPlaybackSource)
                    || lastPlaybackLayoutStyle != styleMode
                    || lastPlaybackLayoutMaxW != availTextW) {
                lastPlaybackSource = capsuleSub;
                clippedPlaybackSource = clippedLabel(capsuleSub, availTextW, 14);
            }
            lastPlaybackLayoutStyle = styleMode;
            lastPlaybackLayoutMaxW = availTextW;

            float textX = artLeft + artSize + 12f;
            text(canvas, clippedPlaybackTitle, textX, rect.top + 28f, 19f, bold, fg, Paint.Align.LEFT);
            text(canvas, clippedPlaybackSource, textX, rect.top + 49f, 14f, normal, sub, Paint.Align.LEFT);
            return;
        }
        rect.set(112,192,742,310);
        paint.setColor(alphaColor(row==-2?DesignTokens.PLAYBACK_BG_FOCUS:DesignTokens.PLAYBACK_BG_REST,opacity));
        canvas.drawRoundRect(rect,24,24,paint);
        int foreground=alphaColor(row==-2?DesignTokens.PLAYBACK_FG_FOCUS:DesignTokens.PLAYBACK_FG_REST,opacity);
        if(item.artwork!=null && !item.artwork.isRecycled()) {
            int save=canvas.save();
            playbackClip.reset();
            iconBounds.set(126,206,216,296);
            playbackClip.addRoundRect(iconBounds,14,14,Path.Direction.CW);
            canvas.clipPath(playbackClip);
            artworkPaint.setAlpha(Math.round(255*opacity));
            canvas.drawBitmap(item.artwork,null,iconBounds,artworkPaint);
            canvas.restoreToCount(save);
        } else icon(canvas,item.playing?"\ue037":"\ue034",171,251,44,foreground);
        if(!Objects.equals(item.title,lastPlaybackTitle) || lastPlaybackLayoutStyle != styleMode){
            lastPlaybackTitle=item.title;
            clippedPlaybackTitle=clippedLabel(item.title==null?"":item.title,440,26);
        }
        if(!Objects.equals(item.source,lastPlaybackSource) || lastPlaybackLayoutStyle != styleMode){
            lastPlaybackSource=item.source;
            clippedPlaybackSource=clippedLabel(item.source==null?"":item.source,440,18);
        }
        lastPlaybackLayoutStyle = styleMode;
        text(canvas,item.playing?"正在播放":"已暂停",238,225,18,bold,foreground,Paint.Align.LEFT);
        text(canvas,clippedPlaybackTitle,238,258,26,bold,foreground,Paint.Align.LEFT);
        text(canvas,clippedPlaybackSource,238,287,18,normal,alphaColor(row==-2?DesignTokens.PLAYBACK_SUB_FOCUS:DesignTokens.PLAYBACK_SUB_REST,opacity),Paint.Align.LEFT);
    }

    private void drawEdge(Canvas canvas,float opacity){
        float a=Math.max(0,Math.min(1,edge.value))*opacity;
        canvas.save();
        canvas.translate(-80*(1-edge.value),0);
        paint.setColor(alphaColor(DesignTokens.EDGE_PANEL_BG,a));
        rect.set(70,350,438,962);
        canvas.drawRoundRect(rect,28,28,paint);
        text(canvas,rows.get(Math.max(0,row)).title,100,398,25,bold,alphaColor(DesignTokens.EDGE_TITLE,a),Paint.Align.LEFT);
        for(int i=0;i<edgeItems.length;i++){
            float y=425+i*78;
            if(i==edgeSelected){
                paint.setColor(alphaColor(DesignTokens.EDGE_FOCUS_BG,a));
                rect.set(88,y,420,y+65);
                canvas.drawRoundRect(rect,16,16,paint);
            }
            text(canvas,edgeItems[i],110,y+42,25,normal,alphaColor(i==edgeSelected?DesignTokens.EDGE_FOCUS_TEXT:DesignTokens.EDGE_REST_TEXT,a),Paint.Align.LEFT);
        }
        text(canvas,"右键返回卡片",100,928,19,normal,alphaColor(DesignTokens.EDGE_HINT,a),Paint.Align.LEFT);
        canvas.restore();
    }

    private void text(Canvas canvas, String text, float x, float y, float size, Typeface font, int color, Paint.Align align) {
        paint.setColor(color);
        paint.setTypeface(font);
        paint.setTextSize(size);
        paint.setTextAlign(align);
        canvas.drawText(text, x, y, paint);
    }

    private void shadowText(Canvas canvas, String text, float x, float y, float size, Typeface font, int color, Paint.Align align, float shadowOpacity) {
        if (shadowOpacity > 0.01f) {
            int shadow = DesktopContrast.isDarkInk(color) ? alphaColor(DesignTokens.HOME_TEXT_SHADOW_LIGHT_BG, shadowOpacity) : alphaColor(DesignTokens.HOME_TEXT_SHADOW_DARK_BG, shadowOpacity);
            text(canvas, text, x, y + (DesktopContrast.isDarkInk(color) ? 1.5f : 2f), size, font, shadow, align);
        }
        text(canvas, text, x, y, size, font, color, align);
    }

    private void brandIcon(Canvas canvas,float x,float y,int color,float focus){
        float f=clamp01(focus);
        float alpha=Color.alpha(color)/255f;
        float spread=2.3f*f;
        canvas.save();
        canvas.translate(Math.round(x),Math.round(y));
        float zoom=1f+0.07f*f;
        canvas.scale(zoom,zoom);
        canvas.rotate(-14f+3f*f);
        paint.setShader(null);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        // Official Marco TV 3-layer Purple Stacked Cards brand mark
        // Rear card
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(alphaColor(blendColor(DesignTokens.ACCENT_REAR_REST,DesignTokens.ACCENT,f),alpha));
        rect.set(-6.5f+spread*0.8f,3.6f+spread,14.8f+spread*0.8f,13.0f+spread);
        canvas.drawRoundRect(rect,3.6f,3.6f,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.2f);
        paint.setColor(alphaColor(DesignTokens.ACCENT_LILAC_STROKE,alpha));
        canvas.drawRoundRect(rect,3.6f,3.6f,paint);
        // Middle translucent lilac card
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(alphaColor(blendColor(DesignTokens.ACCENT_MID_REST,DesignTokens.ACCENT_MID_FOCUS,f),alpha));
        rect.set(-11.4f+spread*0.25f,-2.4f+spread*0.3f,13.6f+spread*0.25f,7.8f+spread*0.3f);
        canvas.drawRoundRect(rect,4.0f,4.0f,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.3f);
        paint.setColor(alphaColor(DesignTokens.ACCENT_IVORY_STROKE,alpha));
        canvas.drawRoundRect(rect,4.0f,4.0f,paint);
        // Front ivory card
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(alphaColor(blendColor(DesignTokens.ACCENT_IVORY_REST,DesignTokens.TEXT_WHITE,f),alpha));
        rect.set(-16.2f-spread*0.6f,-12.0f-spread*0.85f,11.4f-spread*0.6f,1.2f-spread*0.85f);
        canvas.drawRoundRect(rect,4.6f,4.6f,paint);
        if(DesktopContrast.isDarkInk(color)){
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.2f);
            paint.setColor(alphaColor(DesignTokens.GLASS_BRAND_DARK_STROKE,alpha));
            canvas.drawRoundRect(rect,4.6f,4.6f,paint);
        }
        canvas.restore();
    }
    private void chevronIcon(Canvas canvas,float x,float y,int color,float expand){
        canvas.save();
        canvas.translate(Math.round(x),Math.round(y));
        canvas.rotate(180f*clamp01(expand));
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(2.4f);
        paint.setColor(color);
        canvas.drawLine(-3.2f,-5.6f,2.6f,0f,paint);
        canvas.drawLine(2.6f,0f,-3.2f,5.6f,paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }
    private void gearIcon(Canvas canvas,float x,float y,int color,float focus){
        float f=clamp01(focus);
        float alpha=Color.alpha(color)/255f;
        canvas.save();
        canvas.translate(Math.round(x),Math.round(y));
        canvas.rotate(24f*f);
        paint.setShader(null);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        // Subtle inner glow when focused
        if(f>0.01f){
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(alphaColor(DesignTokens.ACCENT_GLOW_SOFT,alpha*f));
            canvas.drawCircle(0,0,10.5f,paint);
        }
        // 8 crisp radial teeth
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3.0f);
        paint.setColor(color);
        for(int i=0;i<8;i++){
            double ang=i*Math.PI/4.0;
            float cos=(float)Math.cos(ang),sin=(float)Math.sin(ang);
            canvas.drawLine(cos*9.6f,sin*9.6f,cos*12.8f,sin*12.8f,paint);
        }
        // Outer gear ring + inner hub
        paint.setStrokeWidth(2.6f);
        canvas.drawCircle(0,0,8.2f,paint);
        paint.setStrokeWidth(2.2f);
        paint.setColor(blendColor(color,alphaColor(DesignTokens.ACCENT_GLOW,alpha),f*0.65f));
        canvas.drawCircle(0,0,3.4f,paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }
    private void magicIcon(Canvas canvas,float x,float y,int color,float focus){
        float f=clamp01(focus);
        float spread=2f*f;
        float alpha=Color.alpha(color)/255f;
        canvas.save();
        canvas.translate(Math.round(x),Math.round(y));
        magicPaint.setShader(null);
        magicPaint.setStrokeCap(Paint.Cap.ROUND);
        magicPaint.setStrokeJoin(Paint.Join.ROUND);
        // Back card (clean open stroke so it never muddies behind the front card)
        magicPaint.setStyle(Paint.Style.STROKE);
        magicPaint.setStrokeWidth(2.6f);
        magicPaint.setColor(alphaColor(DesktopContrast.isDarkInk(color)?DesignTokens.HOME_ICON_BACK_DARK:DesignTokens.HOME_ICON_BACK_LIGHT,alpha));
        float bx1=-18-spread,by1=-13-spread,bx2=10-spread,by2=7-spread;
        iconPath.reset();
        iconPath.moveTo(-10+spread,by2);
        iconPath.lineTo(bx1+4,by2);
        iconPath.quadTo(bx1,by2,bx1,by2-4);
        iconPath.lineTo(bx1,by1+4);
        iconPath.quadTo(bx1,by1,bx1+4,by1);
        iconPath.lineTo(bx2-4,by1);
        iconPath.quadTo(bx2,by1,bx2,by1+4);
        iconPath.lineTo(bx2,-7+spread);
        canvas.drawPath(iconPath,magicPaint);
        // Front glass card with crisp stroke and sharp 4-point sparkle
        rect.set(-9+spread,-6+spread,18+spread,14+spread);
        magicPaint.setStyle(Paint.Style.FILL);
        magicPaint.setColor(alphaColor(DesignTokens.ACCENT_GLOW,alpha*(0.18f+0.18f*f)));
        canvas.drawRoundRect(rect,4.5f,4.5f,magicPaint);
        magicPaint.setStyle(Paint.Style.STROKE);
        magicPaint.setStrokeWidth(2.6f);
        magicPaint.setColor(color);
        canvas.drawRoundRect(rect,4.5f,4.5f,magicPaint);
        // Crisp 4-point star sparkle centered on front card
        float sx=4.5f+spread,sy=4f+spread;
        float sr=5.2f*(1f+0.16f*f),si=1.7f*(1f+0.10f*f);
        canvas.save();
        canvas.translate(sx,sy);
        canvas.rotate(90f*f);
        iconPath.reset();
        iconPath.moveTo(0,-sr);
        iconPath.lineTo(si,-si);
        iconPath.lineTo(sr,0);
        iconPath.lineTo(si,si);
        iconPath.lineTo(0,sr);
        iconPath.lineTo(-si,si);
        iconPath.lineTo(-sr,0);
        iconPath.lineTo(-si,-si);
        iconPath.close();
        magicPaint.setStyle(Paint.Style.FILL);
        magicPaint.setColor(color);
        canvas.drawPath(iconPath,magicPaint);
        canvas.restore();
        canvas.restore();
    }
    private void connectIcon(Canvas canvas,float x,float y,int color,float focus){
        float f=clamp01(focus);
        float alpha=Color.alpha(color)/255f;
        float tvX=-1.5f*f,tvY=-1.0f*f;
        float phoneX=1.8f*f,phoneY=1.0f*f;
        float gapX=phoneX-tvX,gapY=phoneY-tvY;
        canvas.save();
        canvas.translate(Math.round(x),Math.round(y));
        paint.setShader(null);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        boolean darkHeader = DesktopContrast.isDarkInk(color);
        // Open-path TV display leaving clean space for the overlapping phone (no blurry clipRect)
        canvas.save();
        canvas.translate(tvX,tvY);
        paint.setColor(blendColor(color,alphaColor(darkHeader?DesignTokens.HOME_ICON_TV_DARK:DesignTokens.HOME_ICON_TV_LIGHT,alpha),f*0.5f));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.6f);
        iconPath.reset();
        iconPath.moveTo(Math.min(8f,2f+gapX),7);
        iconPath.lineTo(-17,7);
        iconPath.quadTo(-20,7,-20,4);
        iconPath.lineTo(-20,-10);
        iconPath.quadTo(-20,-13,-17,-13);
        iconPath.lineTo(8,-13);
        iconPath.quadTo(11,-13,11,-10);
        iconPath.lineTo(11,Math.min(4f,-8f+gapY));
        canvas.drawPath(iconPath,paint);
        // Crisp TV stand
        canvas.drawLine(-7,7,-7,12,paint);
        canvas.drawLine(-13,12,-1,12,paint);
        // Subtle link waves blooming from the phone toward the TV screen on focus
        if(f>0.02f){
            float w1=clamp01(f*1.4f);
            float w2=clamp01((f-0.22f)/0.78f);
            paint.setStrokeWidth(2.0f);
            float cx=2.5f,cy=0.5f;
            if(w1>0.01f){
                float r1=3.2f+2.4f*w1;
                paint.setColor(alphaColor(darkHeader?DesignTokens.ACCENT_DARK_INK:DesignTokens.ACCENT_WAVE,alpha*w1*0.92f));
                rect.set(cx-r1,cy-r1,cx+r1,cy+r1);
                canvas.drawArc(rect,195,60,false,paint);
            }
            if(w2>0.01f){
                float r2=6.8f+3.4f*w2;
                paint.setColor(alphaColor(darkHeader?DesignTokens.ACCENT_DARK_INK:DesignTokens.ACCENT_WAVE,alpha*w2*0.78f));
                rect.set(cx-r2,cy-r2,cx+r2,cy+r2);
                canvas.drawArc(rect,195,60,false,paint);
            }
        }
        canvas.restore();
        // Crisp phone card shifting slightly forward on focus
        canvas.translate(phoneX,phoneY);
        if(f>0.01f){
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(alphaColor(DesignTokens.ACCENT_LIGHT_GLOW,alpha*f));
            rect.set(5,-6,20,15);
            canvas.drawRoundRect(rect,3.8f,3.8f,paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.6f);
        paint.setColor(color);
        rect.set(5,-6,20,15);
        canvas.drawRoundRect(rect,3.8f,3.8f,paint);
        // Crisp speaker & home pill
        paint.setStyle(Paint.Style.FILL);
        rect.set(10,-3.2f,15,-1.4f);
        canvas.drawRoundRect(rect,1f,1f,paint);
        rect.set(9.5f,10.8f,15.5f,12.4f);
        canvas.drawRoundRect(rect,1f,1f,paint);
        canvas.restore();
    }
    private void allAppsIcon(Canvas canvas,float x,float y,int color,float focus){
        float f=clamp01(focus);
        float alpha=Color.alpha(color)/255f;
        float spacing=10f+1.8f*f;
        int accent=blendColor(color,alphaColor(DesktopContrast.isDarkInk(color)?DesignTokens.ACCENT_DARK_INK:DesignTokens.ACCENT_GLOW,alpha),f);
        canvas.save();
        canvas.translate(Math.round(x),Math.round(y));
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        for(int ry=-1;ry<=1;ry++){
            for(int rx=-1;rx<=1;rx++){
                boolean center=rx==0&&ry==0;
                float cx=rx*spacing,cy=ry*spacing;
                float half=center?3f+0.65f*f:3f;
                float corner=center?1.8f+0.5f*f:1.8f+0.3f*f;
                paint.setColor(center?accent:color);
                rect.set(cx-half,cy-half,cx+half,cy+half);
                canvas.drawRoundRect(rect,corner,corner,paint);
            }
        }
        canvas.restore();
    }
    private void wifiIcon(Canvas canvas,float x,float y,int color,float alpha){
        if(host.controlCenter!=null&&host.controlCenter.drawStatus(canvas,x,y,alpha))return;
        canvas.save();
        canvas.translate(Math.round(x),Math.round(y));
        paint.setShader(null);
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(0,9,2.8f,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.8f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for(int i=1;i<=3;i++){
            float rad=4+i*6.2f;
            rect.set(-rad,9-rad,rad,9+rad);
            canvas.drawArc(rect,228,84,false,paint);
        }
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }
    private void drawShelfIcon(Canvas canvas,String orderKey,float x,float y,float opacity){
        canvas.save();
        canvas.translate(Math.round(x),Math.round(y));
        paint.setShader(null);
        // Sleek frosted glass squircle badge aligned flush at x=112
        rect.set(-18,-18,18,18);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(alphaColor(desktopBrightShelf?DesignTokens.GLASS_PILL_DARK:DesignTokens.GLASS_PILL_LIGHT,opacity));
        canvas.drawRoundRect(rect,10,10,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f);
        paint.setColor(alphaColor(desktopBrightShelf?DesignTokens.GLASS_SHELF_STROKE_DARK:DesignTokens.GLASS_SHELF_STROKE_LIGHT,opacity));
        rect.inset(.75f,.75f);
        canvas.drawRoundRect(rect,9.5f,9.5f,paint);
        paint.setStyle(Paint.Style.FILL);
        int glyphInk=desktopBrightShelf?DesktopContrast.INK_COLOR:Color.WHITE;
        if("order_tv".equals(orderKey)){
            // Modern 2x2 rounded app deck: 3 crisp ink/white tiles + 1 bright accent tile
            int white=alphaColor(glyphInk,opacity);
            int accent=alphaColor(desktopBrightShelf?DesignTokens.HOME_SHELF_APPS_ACCENT_DARK:DesignTokens.HOME_SHELF_APPS_ACCENT_LIGHT,opacity);
            paint.setColor(white);
            rect.set(-9,-9,-1.5f,-1.5f);
            canvas.drawRoundRect(rect,2.4f,2.4f,paint);
            rect.set(-9,1.5f,-1.5f,9);
            canvas.drawRoundRect(rect,2.4f,2.4f,paint);
            rect.set(1.5f,1.5f,9,9);
            canvas.drawRoundRect(rect,2.4f,2.4f,paint);
            paint.setColor(accent);
            rect.set(1.5f,-9,9,-1.5f);
            canvas.drawRoundRect(rect,2.4f,2.4f,paint);
        }else if("order_favorites".equals(orderKey)){
            // Crisp 5-point star (immutable static Path avoids per-frame PathCache invalidation)
            paint.setColor(alphaColor(desktopBrightShelf?DesignTokens.HOME_SHELF_STAR_DARK:DesignTokens.HOME_SHELF_STAR_LIGHT,opacity));
            canvas.drawPath(STAR_ICON_PATH,paint);
        }else if("order_inputs".equals(orderKey)){
            // Clean signal-in screen icon (immutable static Path avoids per-frame PathCache invalidation)
            paint.setColor(alphaColor(glyphInk,opacity));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.4f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            canvas.drawPath(INPUTS_ICON_PATH,paint);
            canvas.drawLine(-10,0,3,0,paint);
            canvas.drawLine(-1,-4,3,0,paint);
            canvas.drawLine(-1,4,3,0,paint);
            paint.setStyle(Paint.Style.FILL);
        }else if(orderKey!=null&&orderKey.startsWith("order_group:")){
            // Rounded folder / custom group icon with subtle accent tab
            int accent=alphaColor(desktopBrightShelf?DesignTokens.ACCENT_DEEP:DesignTokens.ACCENT_LIGHT,opacity);
            paint.setColor(accent);
            rect.set(-9,-8.5f,-0.5f,-4f);
            canvas.drawRoundRect(rect,2f,2f,paint);
            paint.setColor(alphaColor(glyphInk,opacity));
            rect.set(-9,-5.5f,9,8.5f);
            canvas.drawRoundRect(rect,3f,3f,paint);
            paint.setColor(accent);
            rect.set(-5.5f,0.5f,5.5f,3.5f);
            canvas.drawRoundRect(rect,1.5f,1.5f,paint);
        }else{
            // Clean 3x3 mini grid for other apps
            paint.setColor(alphaColor(glyphInk,opacity));
            float[] p={-8.5f,-2,4.5f};
            for(float py:p)for(float px:p){
                rect.set(px,py,px+4,py+4);
                canvas.drawRoundRect(rect,1.2f,1.2f,paint);
            }
        }
        canvas.restore();
    }
    private void icon(Canvas canvas, String glyph, float x, float y, float size, int color) {
        float u = size / 24f;
        canvas.save();
        canvas.translate(x, y);
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        if ("\ue037".equals(glyph)) {
            // Play triangle
            iconPath.reset();
            iconPath.moveTo(-4.5f * u, -7.2f * u);
            iconPath.lineTo(7.5f * u, 0f);
            iconPath.lineTo(-4.5f * u, 7.2f * u);
            iconPath.close();
            canvas.drawPath(iconPath, paint);
        } else if ("\ue034".equals(glyph)) {
            // Pause bars
            iconBounds.set(-6f * u, -7f * u, -2f * u, 7f * u);
            canvas.drawRoundRect(iconBounds, 1.4f * u, 1.4f * u, paint);
            iconBounds.set(2f * u, -7f * u, 6f * u, 7f * u);
            canvas.drawRoundRect(iconBounds, 1.4f * u, 1.4f * u, paint);
        } else if ("\ue333".equals(glyph)) {
            // TV display + stand
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1.8f, 2f * u));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            iconBounds.set(-9.5f * u, -7f * u, 9.5f * u, 5f * u);
            canvas.drawRoundRect(iconBounds, 2f * u, 2f * u, paint);
            canvas.drawLine(-4.5f * u, 8.2f * u, 4.5f * u, 8.2f * u, paint);
            paint.setStyle(Paint.Style.FILL);
        } else {
            // Apps 3x3 rounded grid fallback ("\ue5c3", "\ue859", etc.)
            float[] pts = {-7.5f, -1.75f, 4f};
            for (float py : pts) {
                for (float px : pts) {
                    iconBounds.set(px * u, py * u, (px + 3.5f) * u, (py + 3.5f) * u);
                    canvas.drawRoundRect(iconBounds, 1.1f * u, 1.1f * u, paint);
                }
            }
        }
        canvas.restore();
    }

    float cardWidth(){
        return appearanceCache.cardWidthPx;
    }
    float cardHeight(){
        return appearanceCache.cardHeightPx;
    }
    int cardDepth(){
        return appearanceCache.cardDepth;
    }
    float tileWidth(Tile t){
        if(t!=null&&t.customWidth>0){
            return 3.2f*Math.max(CardStore.MIN_WIDTH,Math.min(CardStore.MAX_WIDTH,t.customWidth));
        }
        return cardWidth();
    }
    float tileHeight(Tile t){
        if(t!=null&&t.customHeight>0){
            return 1.8f*Math.max(CardStore.MIN_HEIGHT,Math.min(CardStore.MAX_HEIGHT,t.customHeight));
        }
        return cardHeight();
    }
    float tileDepth(Tile t){
        int d=t!=null&&t.customDepth>=0?Math.max(CardStore.MIN_DEPTH,Math.min(CardStore.MAX_DEPTH,t.customDepth)):cardDepth();
        return d/100f;
    }
    float tileRadius(Tile t){
        if(t!=null&&t.customRadius>=0){
            return Math.max(CardStore.MIN_RADIUS,Math.min(CardStore.MAX_RADIUS,t.customRadius));
        }
        return radius;
    }
    private float tileCenterX(Row r,int index){
        float cursor=SHELF_START_X;
        for(int i=0;i<index&&i<r.tiles.size();i++){
            cursor+=tileWidth(r.tiles.get(i))+CARD_GAP;
        }
        if(index>=0&&index<r.tiles.size()){
            cursor+=tileWidth(r.tiles.get(index))*0.5f;
        }
        return cursor;
    }
    private float rowMaxHeight(Row r){
        float maxH=cardHeight();
        if(r!=null){
            for(Tile t:r.tiles){
                float th=tileHeight(t);
                if(th>maxH)maxH=th;
            }
        }
        return maxH;
    }
    float shelfCenterY(){
        return appearanceCache.shelfCenterY();
    }
    RectF focusedTileScreenRect() {
        int vw = getWidth(), vh = getHeight();
        if (vw <= 0 || vh <= 0 || row < 0 || row >= rows.size()) return null;
        Row r = rows.get(row);
        if (r.tiles.isEmpty() || r.selected < 0 || r.selected >= r.tiles.size()) return null;
        Tile t = r.tiles.get(r.selected);
        float s = Math.min(vw / 1920f, vh / 1080f);
        float ox = (vw - 1920f * s) * 0.5f;
        float oy = (vh - 1080f * s) * 0.5f;
        float cx = tileCenterX(r, r.selected) - r.scroll.value;
        float cy = shelfCenterY();
        float hw = tileWidth(t) * 0.5f;
        float hh = tileHeight(t) * 0.5f;
        return new RectF(ox + (cx - hw) * s, oy + (cy - hh) * s, ox + (cx + hw) * s, oy + (cy + hh) * s);
    }
    boolean inShelfTouchBand(float y){
        return y>shelfCenterY()-cardHeight()/2-50&&y<shelfCenterY()+cardHeight()/2+60;
    }

    private void drawVisibleShelves(Canvas canvas, float centerY, float pitch, float baseOpacity) {
        for (int i = 0; i < rows.size(); i++) {
            float distance = i - section.value;
            Row r = rows.get(i);
            float rowH = rowMaxHeight(r);
            float rowY = HomeShelfScrollPolicy.rowCenterY(centerY, distance, pitch);
            if (!HomeShelfScrollPolicy.isRowVisible(rowY, rowH, distance)) continue;
            float opacity = baseOpacity * HomeShelfScrollPolicy.effectiveRowOpacity(rowY, rowH, distance);
            if (opacity <= HomeShelfScrollPolicy.MIN_VISIBLE_OPACITY) continue;
            canvas.save();
            canvas.translate(edge.value * 390, 0);
            drawRow(canvas, i, r, rowY, opacity, distance);
            canvas.restore();
        }
    }

    private void drawRow(Canvas canvas, int rowIndex, Row r, float y, float opacity, float distance) {
        float arrival=Math.max(0,Math.min(1,entrance.value));
        y+=30*(1-arrival);
        opacity*=.65f+.35f*arrival;
        float launchOther = launchTransition.otherContentAlphaMultiplier();
        float rowMaxH=rowMaxHeight(r);
        float titleLift=HomeShelfScrollPolicy.titleLift(distance);
        float labelScale=HomeShelfScrollPolicy.tileLabelAlphaScale(distance);
        float shadowScale=HomeShelfScrollPolicy.tileShadowAlphaScale(distance);
        float detailScale=HomeShelfScrollPolicy.tileDetailAlphaScale(distance);
        boolean activeRow = rowIndex == row;
        float rowTitleOpacity = opacity * launchOther * HomeHierarchyPolicy.ROW_TITLE_OPACITY;
        drawShelfIcon(canvas, r.orderKey, 130, y - rowMaxH/2 - titleLift, rowTitleOpacity);
        int shelfInk = desktopBrightShelf ? DesktopContrast.INK_COLOR : Color.WHITE;
        shadowText(canvas, r.title, 166, y - rowMaxH/2 - titleLift + 11f, HomeHierarchyPolicy.ROW_TITLE_SIZE, medium, alphaColor(shelfInk, rowTitleOpacity), Paint.Align.LEFT, rowTitleOpacity);
        if(r.tiles.isEmpty()){
            String emptyHint=(r.orderKey!=null&&r.orderKey.startsWith("order_group:"))
                    ?"该分组暂无应用，按确定键直接挑选应用"
                    :"暂无应用，按确定键管理应用或分组";
            shadowText(canvas,emptyHint,112,y,DesignTokens.TEXT_BODY,normal,alphaColor(desktopBrightShelf?DesignTokens.HOME_EMPTY_DARK:DesignTokens.HOME_EMPTY_LIGHT,opacity*launchOther),Paint.Align.LEFT,opacity*launchOther);
        }
        boolean rowHovering = mover.isMergeReady() && mover.movingRow == r;
        int hoverTargetIdx = rowHovering ? mover.hoverTargetIndex() : -1;
        int hoverMovingIdx = rowHovering ? mover.movingIndex() : -1;
        float hoverProg = rowHovering ? mover.hoverProgress() : 0f;
        int raised = -1;
        for (int i = 0; i < r.tiles.size(); i++) {
            if (launchTransition.isTarget(rowIndex, i)) {
                raised = i;
                break;
            }
            if (rowHovering && i == hoverMovingIdx) {
                raised = i;
                break;
            }
            if (raised < 0 || r.tiles.get(i).emphasis.value > r.tiles.get(raised).emphasis.value) raised = i;
        }
        float cursor = SHELF_START_X;
        float raisedX = 0f;
        float hoverTargetX = 0f;
        for (int i = 0; i < r.tiles.size(); i++) {
            Tile tile = r.tiles.get(i);
            float tw = tileWidth(tile);
            float cx = cursor + tw * 0.5f - r.scroll.value;
            cursor += tw + CARD_GAP;
            if (i == hoverTargetIdx) hoverTargetX = cx;
            if (i == raised) raisedX = cx;
            else drawTile(canvas, rowIndex, i, tile, cx, y, opacity, labelScale, shadowScale, detailScale,
                    activeRow && i == r.selected, rowHovering && i == hoverTargetIdx, hoverProg);
        }
        if (raised >= 0) {
            float drawX = raisedX;
            if (rowHovering && raised == hoverMovingIdx && hoverTargetIdx >= 0) {
                drawX = raisedX + (hoverTargetX - raisedX) * 0.28f;
            }
            drawTile(canvas, rowIndex, raised, r.tiles.get(raised), drawX, y, opacity, labelScale, shadowScale, detailScale,
                    activeRow && raised == r.selected, false, 0f);
        }
    }

    private void drawTile(Canvas canvas, int rowIndex, int tileIndex, Tile tile, float x, float shelfY,
                          float opacity, float labelScale, float shadowScale, float detailScale,
                          boolean isSelectedTile, boolean isFolderHoverTarget, float hoverProgress) {
        boolean isLaunchTarget = launchTransition.isTarget(rowIndex, tileIndex);
        float tileLaunchScale = isLaunchTarget ? launchTransition.selectedScaleMultiplier(rowIndex, tileIndex) : 1f;
        opacity *= isLaunchTarget ? launchTransition.selectedAlphaMultiplier(rowIndex, tileIndex) : launchTransition.otherContentAlphaMultiplier();
        if (opacity <= 0.002f) return;
        float baseWidth = tileWidth(tile);
        float baseHeight = tileHeight(tile);
        if (x + baseWidth * 0.75f < -120 || x - baseWidth * 0.75f > 2040) return;
        if (shelfY - baseHeight * 0.6f >= HomeShelfScrollPolicy.CLIP_BOTTOM
                || shelfY + baseHeight * 0.6f + 96f <= HomeShelfScrollPolicy.CLIP_TOP) return;
        float emphasis = clampedEmphasis(tile);
        float rawEmphasis = Math.max(-0.08f, Math.min(1.15f, tile.emphasis.value));
        float press = Math.max(0, Math.min(1, tile.press.value));
        float zoom = (1 + focusScale * rawEmphasis) * (1 - .035f * press) * tileLaunchScale * (isFolderHoverTarget ? (1f + 0.06f * hoverProgress) : 1f);
        float parallaxEmphasis = isSelectedTile ? emphasis : 0f;
        float bgPx = appearanceCache.parallaxEnabled ? focusParallax.backgroundOffsetX(parallaxEmphasis) : 0f;
        float bgPy = appearanceCache.parallaxEnabled ? focusParallax.backgroundOffsetY(parallaxEmphasis) : 0f;
        float relContentPx = appearanceCache.parallaxEnabled ? focusParallax.relativeContentOffsetX(parallaxEmphasis) : 0f;
        float relContentPy = appearanceCache.parallaxEnabled ? focusParallax.relativeContentOffsetY(parallaxEmphasis) : 0f;
        float cardCenterX = x + bgPx;
        float y = shelfY - 16 * rawEmphasis + bgPy;
        float contentZoom = zoom * Math.min(1f, Math.min(baseWidth / 320f, baseHeight / 180f));
        float w = baseWidth * zoom, h = baseHeight * zoom;
        boolean settled = (emphasis < 0.002f || emphasis > 0.998f) && press < 0.002f
                && !isLaunchTarget
                && Math.abs(rawEmphasis - emphasis) < 0.001f
                && Math.abs(bgPx) < 0.05f && Math.abs(bgPy) < 0.05f;
        if (settled) {
            rect.set(Math.round(cardCenterX - w / 2), Math.round(y - h / 2), Math.round(cardCenterX + w / 2), Math.round(y + h / 2));
        } else {
            rect.set(cardCenterX - w / 2, y - h / 2, cardCenterX + w / 2, y + h / 2);
        }
        float baseRad = tileRadius(tile);
        float cardRadius = Math.min(baseRad * zoom, Math.min(w, h) * 0.5f);
        float depth = (appearanceCache.depthLayerEnabled && detailScale > 0.01f) ? tileDepth(tile) : 0f;
        float thickness = (appearanceCache.depthLayerEnabled && detailScale > 0.01f) ? 18f * depth * zoom : 0f;
        int shadowLayers = appearanceCache.shadowLayers;
        if (shadowLayers > 0 && shadowScale > 0.01f && (surfaceStrength > 0 || depth > 0.005f)) {
            // Smooth Gaussian-blurred tvOS floating elevation shadow (cached at 0.5x to avoid banding and per-frame blur cost).
            float sBase = opacity * shadowScale * Math.max(surfaceStrength, depth * 0.85f);
            Bitmap[] shadows = ensureShadows(baseWidth, baseHeight, baseRad, shadowLayers);
            if (shadowLayers >= 2 && emphasis < 0.005f && depth < 0.005f && shadows.length >= 3 && shadows[2] != null && !shadows[2].isRecycled()) {
                // Single pre-merged rest shadow cuts unfocused card shadow overdraw in half with identical appearance.
                drawShadowBitmap(canvas, shadows[2], SHADOW_PAD * zoom, 0f, sBase);
            } else {
                drawShadowBitmap(canvas, shadows[0], SHADOW_PAD * zoom, (7f + 15f * emphasis + 14f * depth) * zoom + thickness * 0.65f, sBase * (0.18f + 0.62f * emphasis));
                if (shadowLayers >= 2) {
                    drawShadowBitmap(canvas, shadows[1], CONTACT_SHADOW_PAD * zoom, (3f + 4.5f * emphasis) * zoom + thickness, sBase * (0.38f + 0.32f * emphasis));
                }
            }
        }
        if (thickness > 0.5f) {
            float depthOpacity = opacity * detailScale;
            surfaceBounds.set(rect.left, rect.top + thickness, rect.right, rect.bottom + thickness);
            int baseEdge = tile.tint != 0 ? blendColor(tile.tint, DesignTokens.TILE_EDGE_DARK_MIX, 0.55f) : DesignTokens.TILE_EDGE_DEFAULT;
            paint.setColor(alphaColor(baseEdge, depthOpacity * 0.96f));
            canvas.drawRoundRect(surfaceBounds, cardRadius, cardRadius, paint);
            surfaceMatrix.setScale(surfaceBounds.width(), surfaceBounds.height());
            surfaceMatrix.postTranslate(surfaceBounds.left, surfaceBounds.top);
            depthSlabGradient.setLocalMatrix(surfaceMatrix);
            surfacePaint.setShader(depthSlabGradient);
            surfacePaint.setAlpha(Math.round(255 * depthOpacity * (0.35f + 0.45f * depth)));
            canvas.drawRoundRect(surfaceBounds, cardRadius, cardRadius, surfacePaint);
            surfacePaint.setShader(null);
            surfaceBounds.inset(0.8f * zoom, 0.8f * zoom);
            surfacePaint.setStyle(Paint.Style.STROKE);
            surfacePaint.setStrokeWidth(1.2f * zoom);
            surfacePaint.setColor(alphaColor(DesignTokens.TILE_EDGE_STROKE, depthOpacity * (0.4f + 0.6f * emphasis)));
            canvas.drawRoundRect(surfaceBounds, Math.max(0, cardRadius - 0.8f * zoom), Math.max(0, cardRadius - 0.8f * zoom), surfacePaint);
            surfacePaint.setStyle(Paint.Style.FILL);
        }
        boolean usePrebakedCard = !isFolderHoverTarget && !tile.isFolder() && detailScale > 0.01f;
        Bitmap prebakedCard = usePrebakedCard
                ? ensurePrebakedRestingCard(tile, baseWidth, baseHeight, baseRad, surfaceStrength)
                : null;
        if (prebakedCard != null) {
            artworkPaint.setShader(null);
            artworkPaint.setAlpha(Math.round(255 * opacity));
            canvas.drawBitmap(prebakedCard, null, rect, artworkPaint);
            if (surfaceStrength > 0f && emphasis > 0.01f && detailScale > 0.01f) {
                Bitmap focusOverlay = ensureFocusedOverlay(baseWidth, baseHeight, baseRad, appearanceCache.sheenEnabled);
                if (focusOverlay != null) {
                    surfacePaint.setShader(null);
                    surfacePaint.setStyle(Paint.Style.FILL);
                    surfacePaint.setAlpha(Math.round(255f * opacity * detailScale * surfaceStrength * emphasis));
                    canvas.drawBitmap(focusOverlay, null, rect, surfacePaint);
                }
            }
        } else {
        boolean isOpaqueInputTile = !tile.isFolder() && tile.tint == 0
                && (tile.artwork == null || tile.artwork.isRecycled())
                && tile.kind == 1;
        boolean skipOpaqueBannerBase = isOpaqueInputTile
                || (!tile.isFolder() && tile.tint == 0
                        && tile.artwork != null && !tile.artwork.isRecycled()
                        && tile.banner && !tile.artwork.hasAlpha());
        if (!skipOpaqueBannerBase) {
            paint.setColor(alphaColor(tile.tint != 0 ? tile.tint : tile.banner ? Color.BLACK : DesignTokens.TILE_FALLBACK_BG, opacity));
            canvas.drawRoundRect(rect, cardRadius, cardRadius, paint);
        }
        if (tile.isFolder()) {
            drawFolderTileContent(canvas, tile, cardRadius, contentZoom, opacity, relContentPx, relContentPy);
        } else if (tile.artwork != null && !tile.artwork.isRecycled()) {
            if (tile.banner) {
                if (tile.shader == null) tile.shader = new BitmapShader(tile.artwork, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                float fit = Math.max(rect.width() / tile.artwork.getWidth(), rect.height() / tile.artwork.getHeight()) * (1f + 0.045f * emphasis);
                artworkMatrix.setScale(fit, fit);
                artworkMatrix.postTranslate(rect.centerX() - tile.artwork.getWidth() * fit / 2 + relContentPx,
                        rect.centerY() - tile.artwork.getHeight() * fit / 2 + relContentPy);
                tile.shader.setLocalMatrix(artworkMatrix);
                artworkPaint.setShader(tile.shader);
                artworkPaint.setAlpha(Math.round(255 * opacity));
                canvas.drawRoundRect(rect, cardRadius, cardRadius, artworkPaint);
                artworkPaint.setShader(null);
            } else {
                float size = 116 * contentZoom;
                iconBounds.set(rect.centerX() - size / 2 + relContentPx, rect.centerY() - size / 2 + relContentPy,
                        rect.centerX() + size / 2 + relContentPx, rect.centerY() + size / 2 + relContentPy);
                artworkPaint.setAlpha(Math.round(255 * opacity));
                canvas.drawBitmap(tile.artwork, null, iconBounds, artworkPaint);
            }
        } else if (tile.tint != 0) {
            if (tile.kind == 1) {
                InputIconDrawable.drawGlyph(canvas, tile.inputIcon, rect.centerX() + relContentPx, rect.centerY() - 20 * contentZoom + relContentPy, 68 * contentZoom, alphaColor(DesignTokens.TILE_COVER_GLYPH, opacity), paint, iconBounds, iconPath);
            } else {
                icon(canvas, tile.glyph, rect.centerX() + relContentPx, rect.centerY() - 20 * contentZoom + relContentPy, 60 * contentZoom, alphaColor(DesignTokens.TILE_COVER_GLYPH, opacity));
            }
            float coverMax = Math.max(100f, baseWidth - 85f);
            if (tile.coverLabel == null || Math.abs(tile.coverLabelWidth - coverMax) > 1f) {
                tile.coverLabelWidth = coverMax;
                tile.coverLabel = clippedLabel(tile.label, coverMax, DesignTokens.TEXT_BODY);
            }
            canvas.save();
            canvas.translate(rect.centerX() + relContentPx, rect.centerY() + 48 * contentZoom + relContentPy);
            canvas.scale(contentZoom, contentZoom);
            text(canvas, tile.coverLabel, 0f, 0f, DesignTokens.TEXT_BODY, bold, alphaColor(Color.WHITE, opacity), Paint.Align.CENTER);
            canvas.restore();
        } else if (tile.kind == 1) {
            InputIconDrawable.drawInputTile(canvas, rect, cardRadius, contentZoom, tile.inputIcon, tile.label, opacity, relContentPx, relContentPy, paint, iconBounds, iconPath, bold);
        } else icon(canvas, "\ue859", rect.centerX() + relContentPx, rect.centerY() + relContentPy, 112 * contentZoom, alphaColor(Color.WHITE, opacity));
        if (surfaceStrength > 0 && detailScale > 0.01f) {
            float surfOpacity = opacity * detailScale;
            surfaceMatrix.setScale(rect.width(), rect.height());
            surfaceMatrix.postTranslate(rect.left, rect.top);
            surfaceGradient.setLocalMatrix(surfaceMatrix);
            surfacePaint.setShader(surfaceGradient);
            surfacePaint.setAlpha(Math.round(255 * surfOpacity * surfaceStrength));
            canvas.drawRoundRect(rect, cardRadius, cardRadius, surfacePaint);
            if (appearanceCache.sheenEnabled && emphasis > 0.01f) {
                sheenGradient.setLocalMatrix(surfaceMatrix);
                surfacePaint.setShader(sheenGradient);
                surfacePaint.setAlpha(Math.round(255 * surfOpacity * surfaceStrength * emphasis));
                canvas.drawRoundRect(rect, cardRadius, cardRadius, surfacePaint);
            }
            surfacePaint.setShader(null);
            // Crisp tvOS inner glass bevel (subtle hairline at rest, gleaming specular rim on focus).
            float stroke = (1.1f + 1.15f * emphasis) * zoom;
            float inset = stroke * 0.55f;
            surfaceBounds.set(rect);
            surfaceBounds.inset(inset, inset);
            rimGradient.setLocalMatrix(surfaceMatrix);
            surfacePaint.setShader(rimGradient);
            surfacePaint.setStyle(Paint.Style.STROKE);
            surfacePaint.setStrokeWidth(stroke);
            surfacePaint.setAlpha(Math.round(255 * surfOpacity * surfaceStrength * (0.28f + 0.72f * emphasis)));
            canvas.drawRoundRect(surfaceBounds, Math.max(0, cardRadius - inset), Math.max(0, cardRadius - inset), surfacePaint);
            surfacePaint.setShader(null);
            surfacePaint.setStyle(Paint.Style.FILL);
        }
        }
        if (isFolderHoverTarget) {
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(alphaColor(DesignTokens.FOLDER_HOVER_FILL, opacity));
            canvas.drawRoundRect(rect, cardRadius, cardRadius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(4.5f * zoom);
            paint.setColor(alphaColor(DesignTokens.FOLDER_HOVER_RING, opacity));
            canvas.drawRoundRect(rect, cardRadius, cardRadius, paint);
            float ringR = 26f * contentZoom;
            float ringCx = rect.centerX();
            float ringCy = rect.centerY();
            iconBounds.set(ringCx - ringR, ringCy - ringR, ringCx + ringR, ringCy + ringR);
            paint.setStrokeWidth(5f * contentZoom);
            paint.setColor(alphaColor(DesignTokens.FOLDER_HOVER_RING_TRACK, opacity));
            canvas.drawCircle(ringCx, ringCy, ringR, paint);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(alphaColor(DesignTokens.FOLDER_HOVER_RING, opacity));
            canvas.drawArc(iconBounds, -90f, 360f * clamp01(hoverProgress), false, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.save();
            canvas.translate(ringCx, ringCy + 7f * contentZoom);
            canvas.scale(contentZoom, contentZoom);
            text(canvas, "合并", 0f, 0f, 18f, bold,
                    alphaColor(DesignTokens.TEXT_WHITE, opacity), Paint.Align.CENTER);
            canvas.restore();
        }
        if (frameFestiveDressActive && emphasis > 0.38f) {
            FestiveHatRenderer.drawCardCornerHat(
                    canvas, host, rect.right, rect.top, w, h,
                    emphasis, rawEmphasis, opacity, artworkPaint, iconBounds);
        }
        if (labelScale > 0.005f && (emphasis > .005f || labelOpacity > 0)) {
            float labelMax = Math.max(120f, baseWidth - 20f);
            if (tile.displayLabel == null || Math.abs(tile.displayLabelWidth - labelMax) > 1f) {
                tile.displayLabelWidth = labelMax;
                tile.displayLabel = clippedLabel(tile.label, labelMax, HomeHierarchyPolicy.FOCUS_TILE_LABEL_SIZE);
            }
            float textAlpha = opacity * labelScale * (labelOpacity + (1 - labelOpacity) * emphasis);
            shadowText(canvas, tile.displayLabel, Math.max(112, x - baseWidth / 2f), shelfY + baseHeight / 2 + thickness * 0.85f + 68 - 4 * emphasis, HomeHierarchyPolicy.FOCUS_TILE_LABEL_SIZE, bold,
                    alphaColor(desktopBrightShelf ? DesktopContrast.INK_COLOR : Color.WHITE, textAlpha), Paint.Align.LEFT, textAlpha);
        }
    }

    private void drawFolderTileContent(Canvas canvas, Tile folder, float cardRadius, float contentZoom,
                                       float opacity, float relPx, float relPy) {
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(alphaColor(DesignTokens.FOLDER_TILE_BG, opacity));
        canvas.drawRoundRect(rect, cardRadius, cardRadius, paint);

        float padX = Math.max(10f, rect.width() * 0.065f);
        float padY = Math.max(8f, rect.height() * 0.085f);
        float gap = Math.max(6f, Math.min(rect.width(), rect.height()) * 0.055f);
        float cellW = Math.max(4f, (rect.width() - padX * 2f - gap) * 0.5f);
        float cellH = Math.max(4f, (rect.height() - padY * 2f - gap) * 0.5f);
        float cellRad = Math.min(12f * contentZoom, Math.min(cellW, cellH) * 0.28f);

        for (int idx = 0; idx < 4; idx++) {
            int col = idx % 2;
            int rIdx = idx / 2;
            float left = rect.left + padX + col * (cellW + gap) + relPx * 0.5f;
            float top = rect.top + padY + rIdx * (cellH + gap) + relPy * 0.5f;
            folderCellRect.set(left, top, left + cellW, top + cellH);

            if (idx < folder.folderChildren.size()) {
                Tile child = folder.folderChildren.get(idx);
                boolean skipChildBase = child.tint == 0 && child.artwork != null && !child.artwork.isRecycled()
                        && child.banner && !child.artwork.hasAlpha();
                if (!skipChildBase) {
                    int fill = child.tint != 0 ? child.tint : (child.banner ? Color.BLACK : DesignTokens.TILE_FALLBACK_BG);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(alphaColor(fill, opacity));
                    canvas.drawRoundRect(folderCellRect, cellRad, cellRad, paint);
                }

                if (child.artwork != null && !child.artwork.isRecycled()) {
                    artworkPaint.setAlpha(Math.round(255f * opacity));
                    if (child.banner) {
                        if (child.shader == null) {
                            child.shader = new BitmapShader(child.artwork, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                        }
                        float fit = Math.max(cellW / child.artwork.getWidth(), cellH / child.artwork.getHeight());
                        artworkMatrix.setScale(fit, fit);
                        artworkMatrix.postTranslate(folderCellRect.centerX() - child.artwork.getWidth() * fit * 0.5f,
                                folderCellRect.centerY() - child.artwork.getHeight() * fit * 0.5f);
                        child.shader.setLocalMatrix(artworkMatrix);
                        artworkPaint.setShader(child.shader);
                        canvas.drawRoundRect(folderCellRect, cellRad, cellRad, artworkPaint);
                        artworkPaint.setShader(null);
                    } else {
                        artworkPaint.setShader(null);
                        float side = Math.min(cellW, cellH) * 0.68f;
                        iconBounds.set(folderCellRect.centerX() - side * 0.5f, folderCellRect.centerY() - side * 0.5f,
                                folderCellRect.centerX() + side * 0.5f, folderCellRect.centerY() + side * 0.5f);
                        canvas.drawBitmap(child.artwork, null, iconBounds, artworkPaint);
                    }
                } else if (child.kind == Tile.KIND_INPUT) {
                    InputIconDrawable.drawGlyph(canvas, child.inputIcon, folderCellRect.centerX(), folderCellRect.centerY(),
                            Math.min(cellW, cellH) * 0.56f, alphaColor(DesignTokens.TEXT_WHITE, opacity), paint, iconBounds, iconPath);
                } else {
                    icon(canvas, child.glyph != null ? child.glyph : "\ue859", folderCellRect.centerX(), folderCellRect.centerY(),
                            Math.min(cellW, cellH) * 0.52f, alphaColor(DesignTokens.TEXT_WHITE, opacity));
                }
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(alphaColor(DesignTokens.FOLDER_EMPTY_SLOT, opacity));
                canvas.drawRoundRect(folderCellRect, cellRad, cellRad, paint);
            }
        }

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * contentZoom);
        paint.setColor(alphaColor(DesignTokens.FOLDER_TILE_STROKE, opacity));
        canvas.drawRoundRect(rect, cardRadius, cardRadius, paint);
        paint.setStyle(Paint.Style.FILL);

        if (folder.folderChildren.size() > 4) {
            String badge = "+" + (folder.folderChildren.size() - 4);
            float bw = 44f * contentZoom;
            float bh = 24f * contentZoom;
            iconBounds.set(rect.right - padX - bw, rect.bottom - padY - bh, rect.right - padX, rect.bottom - padY);
            paint.setColor(alphaColor(DesignTokens.FOLDER_COUNT_BG, opacity));
            canvas.drawRoundRect(iconBounds, bh * 0.5f, bh * 0.5f, paint);
            canvas.save();
            canvas.translate(iconBounds.centerX(), iconBounds.centerY() + 6f * contentZoom);
            canvas.scale(contentZoom, contentZoom);
            text(canvas, badge, 0f, 0f, 16f, bold, alphaColor(DesignTokens.TEXT_WHITE, opacity), Paint.Align.CENTER);
            canvas.restore();
        }
    }

    private Bitmap[] ensureShadows(float baseWidth, float baseHeight, float baseRadius, int layers) {
        int bw = Math.max(60, Math.round(baseWidth));
        int bh = Math.max(40, Math.round(baseHeight));
        int br = Math.max(0, Math.round(Math.min(baseRadius, Math.min(bw, bh) * 0.5f)));
        long key = (((long) bw) << 32) | (((long) bh) << 16) | (br & 0xFFFFL);
        Bitmap[] cached = shadowCache.get(key);
        boolean needSecond = layers >= 2;
        if (cached != null && cached[0] != null && !cached[0].isRecycled()
                && (!needSecond || (cached.length >= 3 && cached[1] != null && !cached[1].isRecycled()
                        && cached[2] != null && !cached[2].isRecycled()))) {
            return cached;
        }
        Bitmap first = (cached != null && cached[0] != null && !cached[0].isRecycled())
                ? cached[0]
                : renderShadowBitmap(bw, bh, br, SHADOW_PAD, 30f, 8f, 6f, DesignTokens.TILE_SHADOW_AMBIENT);
        Bitmap second = needSecond
                ? ((cached != null && cached.length >= 2 && cached[1] != null && !cached[1].isRecycled())
                    ? cached[1]
                    : renderShadowBitmap(bw, bh, br, CONTACT_SHADOW_PAD, 11f, 2f, 2f, DesignTokens.TILE_SHADOW_CONTACT))
                : (cached != null && cached.length >= 2 ? cached[1] : null);
        Bitmap combinedRest = needSecond
                ? ((cached != null && cached.length >= 3 && cached[2] != null && !cached[2].isRecycled())
                    ? cached[2]
                    : renderMergedRestShadow(bw, bh, first, second))
                : (cached != null && cached.length >= 3 ? cached[2] : null);
        Bitmap[] triple = new Bitmap[]{first, second, combinedRest};
        shadowCache.put(key, triple);
        return triple;
    }

    private static Bitmap renderMergedRestShadow(int baseWidth, int baseHeight, Bitmap ambient, Bitmap contact) {
        int w = Math.max(1, Math.round((baseWidth + SHADOW_PAD * 2f) * SHADOW_SCALE));
        int h = Math.max(1, Math.round((baseHeight + SHADOW_PAD * 2f) * SHADOW_SCALE));
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        p.setAlpha(Math.round(255f * 0.18f));
        c.drawBitmap(ambient, 0f, 7f * SHADOW_SCALE, p);
        p.setAlpha(Math.round(255f * 0.38f));
        float padDiff = (SHADOW_PAD - CONTACT_SHADOW_PAD) * SHADOW_SCALE;
        c.drawBitmap(contact, padDiff, padDiff + 3f * SHADOW_SCALE, p);
        return bmp;
    }

    private static Bitmap renderShadowBitmap(int baseWidth, int baseHeight, int baseRadius, float pad, float blurRadius,
            float insetX, float insetY, int color) {
        int bw = Math.max(1, Math.round((baseWidth + pad * 2f) * SHADOW_SCALE));
        int bh = Math.max(1, Math.round((baseHeight + pad * 2f) * SHADOW_SCALE));
        Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        p.setColor(color);
        p.setMaskFilter(new BlurMaskFilter(Math.max(1f, blurRadius * SHADOW_SCALE), BlurMaskFilter.Blur.NORMAL));
        RectF shape = new RectF(
                (pad + insetX) * SHADOW_SCALE,
                (pad + insetY) * SHADOW_SCALE,
                (pad + baseWidth - insetX) * SHADOW_SCALE,
                (pad + baseHeight - insetY) * SHADOW_SCALE);
        float r = Math.max(1f, (baseRadius - Math.min(insetX, insetY) * 0.5f) * SHADOW_SCALE);
        c.drawRoundRect(shape, r, r, p);
        return bmp;
    }

    private void drawShadowBitmap(Canvas canvas, Bitmap bmp, float pad, float dy, float alpha) {
        if (bmp == null || bmp.isRecycled() || alpha <= 0.005f) return;
        surfaceBounds.set(rect.left - pad, rect.top - pad + dy, rect.right + pad, rect.bottom + pad + dy);
        shadowPaint.setAlpha(Math.max(0, Math.min(255, Math.round(255f * alpha))));
        canvas.drawBitmap(bmp, null, surfaceBounds, shadowPaint);
    }

    private Bitmap ensurePrebakedRestingCard(Tile tile, float baseWidth, float baseHeight, float baseRadius, float surfStrength) {
        if (tile == null || tile.isFolder()) return null;
        int bw = Math.max(60, Math.round(baseWidth));
        int bh = Math.max(40, Math.round(baseHeight));
        if (bw > 640 || bh > 420) return null;
        int br = Math.max(0, Math.round(Math.min(baseRadius, Math.min(bw, bh) * 0.5f)));
        int surfPct = Math.max(0, Math.min(100, Math.round(surfStrength * 100f)));
        RoundedCardKey key = new RoundedCardKey(tile, bw, bh, br, surfPct);
        Bitmap cached = roundedCardCache.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        try {
            Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            RectF r = new RectF(0f, 0f, bw, bh);
            RectF ib = new RectF();
            Path ip = new Path();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
            float contentScale = Math.min(1f, Math.min(bw / 320f, bh / 180f));
            boolean hasArt = tile.artwork != null && !tile.artwork.isRecycled();
            boolean isOpaqueInputTile = tile.tint == 0 && !hasArt && tile.kind == 1;
            boolean skipOpaqueBase = isOpaqueInputTile || (tile.tint == 0 && hasArt && tile.banner && !tile.artwork.hasAlpha());
            if (!skipOpaqueBase) {
                p.setColor(tile.tint != 0 ? tile.tint : tile.banner ? Color.BLACK : DesignTokens.TILE_FALLBACK_BG);
                c.drawRoundRect(r, br, br, p);
            }
            if (hasArt) {
                if (tile.banner) {
                    if (tile.shader == null) {
                        tile.shader = new BitmapShader(tile.artwork, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    }
                    float fit = Math.max(bw / (float) tile.artwork.getWidth(), bh / (float) tile.artwork.getHeight());
                    Matrix m = new Matrix();
                    m.setScale(fit, fit);
                    m.postTranslate((bw - tile.artwork.getWidth() * fit) * 0.5f, (bh - tile.artwork.getHeight() * fit) * 0.5f);
                    tile.shader.setLocalMatrix(m);
                    p.setShader(tile.shader);
                    p.setAlpha(255);
                    c.drawRoundRect(r, br, br, p);
                    p.setShader(null);
                } else {
                    float size = 116f * contentScale;
                    ib.set(r.centerX() - size * 0.5f, r.centerY() - size * 0.5f,
                            r.centerX() + size * 0.5f, r.centerY() + size * 0.5f);
                    p.setAlpha(255);
                    c.drawBitmap(tile.artwork, null, ib, p);
                }
            } else if (tile.tint != 0) {
                if (tile.kind == 1) {
                    InputIconDrawable.drawGlyph(c, tile.inputIcon, r.centerX(), r.centerY() - 20f * contentScale,
                            68f * contentScale, DesignTokens.TILE_COVER_GLYPH, p, ib, ip);
                } else {
                    icon(c, tile.glyph, r.centerX(), r.centerY() - 20f * contentScale, 60f * contentScale, DesignTokens.TILE_COVER_GLYPH);
                }
                float coverMax = Math.max(100f, bw - 85f);
                if (tile.coverLabel == null || Math.abs(tile.coverLabelWidth - coverMax) > 1f) {
                    tile.coverLabelWidth = coverMax;
                    tile.coverLabel = clippedLabel(tile.label, coverMax, DesignTokens.TEXT_BODY);
                }
                c.save();
                c.translate(r.centerX(), r.centerY() + 48f * contentScale);
                c.scale(contentScale, contentScale);
                p.setColor(Color.WHITE);
                p.setTypeface(bold);
                p.setTextSize(DesignTokens.TEXT_BODY);
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText(tile.coverLabel, 0f, 0f, p);
                c.restore();
            } else if (tile.kind == 1) {
                InputIconDrawable.drawInputTile(c, r, br, contentScale, tile.inputIcon, tile.label, 1f, 0f, 0f, p, ib, ip, bold);
            } else {
                icon(c, "\ue859", r.centerX(), r.centerY(), 112f * contentScale, Color.WHITE);
            }
            if (surfStrength > 0f) {
                Matrix sm = new Matrix();
                sm.setScale(bw, bh);
                surfaceGradient.setLocalMatrix(sm);
                p.setStyle(Paint.Style.FILL);
                p.setShader(surfaceGradient);
                p.setAlpha(Math.round(255f * surfStrength));
                c.drawRoundRect(r, br, br, p);
                float stroke = 1.1f;
                float inset = stroke * 0.55f;
                RectF rim = new RectF(inset, inset, bw - inset, bh - inset);
                rimGradient.setLocalMatrix(sm);
                p.setShader(rimGradient);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(stroke);
                p.setAlpha(Math.round(255f * surfStrength * 0.28f));
                c.drawRoundRect(rim, Math.max(0f, br - inset), Math.max(0f, br - inset), p);
            }
            roundedCardCache.put(key, bmp);
            return bmp;
        } catch (OutOfMemoryError ignored) {
            clearBannerCache();
            return null;
        }
    }

    private Bitmap ensureFocusedOverlay(float baseWidth, float baseHeight, float baseRadius, boolean sheenEnabled) {
        int bw = Math.max(60, Math.round(baseWidth));
        int bh = Math.max(40, Math.round(baseHeight));
        if (bw > 640 || bh > 420) return null;
        int br = Math.max(0, Math.round(Math.min(baseRadius, Math.min(bw, bh) * 0.5f)));
        long key = (((long) bw) << 33) | (((long) bh) << 17) | (((long) br) << 1) | (sheenEnabled ? 1L : 0L);
        Bitmap cached = focusedOverlayCache.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        try {
            Bitmap bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            RectF r = new RectF(0f, 0f, bw, bh);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
            Matrix sm = new Matrix();
            sm.setScale(bw, bh);
            if (sheenEnabled) {
                sheenGradient.setLocalMatrix(sm);
                p.setStyle(Paint.Style.FILL);
                p.setShader(sheenGradient);
                p.setAlpha(255);
                c.drawRoundRect(r, br, br, p);
            }
            float stroke = 2.25f;
            float inset = stroke * 0.55f;
            RectF rim = new RectF(inset, inset, bw - inset, bh - inset);
            rimGradient.setLocalMatrix(sm);
            p.setShader(rimGradient);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(stroke);
            p.setAlpha(Math.round(255f * 0.72f));
            c.drawRoundRect(rim, Math.max(0f, br - inset), Math.max(0f, br - inset), p);
            focusedOverlayCache.put(key, bmp);
            return bmp;
        } catch (OutOfMemoryError ignored) {
            for (Bitmap b : focusedOverlayCache.values()) {
                if (b != null && !b.isRecycled()) b.recycle();
            }
            focusedOverlayCache.clear();
            return null;
        }
    }

    void clearBannerCache() {
        for (Bitmap b : roundedCardCache.values()) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        roundedCardCache.clear();
        for (Bitmap b : focusedOverlayCache.values()) {
            if (b != null && !b.isRecycled()) b.recycle();
        }
        focusedOverlayCache.clear();
    }

    private void recycleShadows() {
        for (Bitmap[] pair : shadowCache.values()) {
            if (pair != null) {
                for (Bitmap b : pair) if (b != null && !b.isRecycled()) b.recycle();
            }
        }
        shadowCache.clear();
    }

    private String clippedLabel(String value, float width, float size) {
        paint.setTypeface(bold);
        paint.setTextSize(size);
        if (paint.measureText(value) <= width) return value;
        int end = value.length();
        while (end > 0 && paint.measureText(value.substring(0, end) + "…") > width)
                end = value.offsetByCodePoints(end, -1);
        return value.substring(0, end) + "…";
    }

    private void pressSelected(boolean down){
        for(int i=0;i<rows.size();i++){
            Row r=rows.get(i);
            for(int j=0;j<r.tiles.size();j++)r.tiles.get(j).press.target(down&&row==i&&r.selected==j?1:0);
        }
        animateFocus();
    }
    static boolean isConfirmKey(int code){
        return code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER
                ||code==KeyEvent.KEYCODE_NUMPAD_ENTER||code==KeyEvent.KEYCODE_BUTTON_A;
    }
    private void executeHeaderAction(HomeHeaderMenu.Action action) {
        animateFocus();
        describeFocus();
        switch (action) {
            case OPEN_SETTINGS:
                host.settings();
                break;
            case OPEN_CONNECT:
                host.phone.show();
                break;
            case OPEN_MAGIC_DESKTOP:
                host.navigator.personalization("cards");
                break;
            case OPEN_APP_MANAGER:
                host.drawer.show();
                break;
            case OPEN_WIFI:
                if (host.controlCenterEnabled()) host.openControlCenter();
                else host.network.show();
                break;
            default:
                break;
        }
    }
    ControlCenterModel.FocusSnapshot captureFocusSnapshot() {
        int tileSel = (row >= 0 && row < rows.size()) ? rows.get(row).selected : 0;
        return new ControlCenterModel.FocusSnapshot(row, tileSel, headerMenu.selected(), headerMenu.isExpanded());
    }
    void restoreFocusSnapshot(ControlCenterModel.FocusSnapshot snap) {
        if (snap == null) return;
        if (snap.row == -1) {
            row = -1;
            headerMenu.restore(snap.headerSlot, snap.headerExpanded);
        } else if (snap.row == -2 && host.playback != null && host.playback.item != null) {
            row = -2;
            headerMenu.onLeaveTopRow();
        } else if (!rows.isEmpty()) {
            row = Math.max(0, Math.min(snap.row, rows.size() - 1));
            Row r = rows.get(row);
            if (!r.tiles.isEmpty()) r.selected = Math.max(0, Math.min(snap.tileSelected, r.tiles.size() - 1));
            headerMenu.onLeaveTopRow();
        }
        ensureVisible();
        animateFocus();
        describeFocus();
        invalidate();
    }
    boolean focusRowByOrderKey(String orderKey) {
        if (orderKey == null) return false;
        for (int i = 0; i < rows.size(); i++) {
            if (orderKey.equals(rows.get(i).orderKey) && !rows.get(i).tiles.isEmpty()) {
                headerMenu.onLeaveTopRow();
                row = i;
                ensureVisible();
                animateFocus();
                describeFocus();
                invalidate();
                return true;
            }
        }
        return false;
    }
    @Override public boolean onKeyDown(int code, KeyEvent event) {
        if(host.recents.visible)return host.recents.key(code,event);
        if (launchTransition.expireDispatchWatchdogIfDue(android.os.SystemClock.uptimeMillis())) {
            cancelLaunchDispatchWatchdog();
            pendingLaunchAction = null;
            invalidate();
        }
        if (launchTransition.isActive()) {
            if (code == KeyEvent.KEYCODE_BACK && event.getRepeatCount() == 0 && !launchTransition.isDispatched()) {
                cancelLaunchTransition();
            }
            return true;
        }
        boolean navigation = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                || isConfirmKey(code)
                || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU;
        if (!navigation) return super.onKeyDown(code, event);
        if (idleMode) {
            keyWake.onWakeFromIdle(code);
            setIdle(false);
            return true;
        }
        if (keyWake.shouldIgnoreKeyDown(code, event.getRepeatCount())) {
            return true;
        }
        host.armIdle();
        if(mover.active())return mover.keyDown(code);
        if(edgeOpen){
            if (isConfirmKey(code)) {
                if (event.getRepeatCount() == 0) {
                    keyWake.onConfirmKeyDown();
                    event.startTracking();
                }
                return true;
            }
            int prevEdge = edgeSelected;
            boolean closedByRight = false;
            if(code==KeyEvent.KEYCODE_DPAD_RIGHT||code==KeyEvent.KEYCODE_BACK){
                closedByRight = code == KeyEvent.KEYCODE_DPAD_RIGHT;
                edge(false);
            }
            else if(code==KeyEvent.KEYCODE_DPAD_UP)edgeSelected=Math.max(0,edgeSelected-1);
            else if(code==KeyEvent.KEYCODE_DPAD_DOWN)edgeSelected=Math.min(edgeItems.length-1,edgeSelected+1);
            else if(code==KeyEvent.KEYCODE_MENU){
                edge(false);
                host.settings();
            }
            if (closedByRight || edgeSelected != prevEdge) {
                KeySoundPolicy.playNavigation(this, appearanceCache.keySoundEnabled, code);
            }
            if(edgeOpen)setContentDescription("分类操作栏，"+edgeItems[edgeSelected]);
            else describeFocus();
            invalidate();
            return true;
        }
        if (isConfirmKey(code)) {
            if (event.getRepeatCount() == 0) {
                keyWake.onConfirmKeyDown();
                event.startTracking();
                pressSelected(true);
            }
            else if ((event.isLongPress() || event.getRepeatCount() >= 3) && !keyWake.longPressed && row >= 0) {
                keyWake.onConfirmLongPress();
                pressSelected(false);
                host.tileOptions();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (!host.controlCenterEnabled()) {
                if (event.getRepeatCount() == 0) {
                    headerMenu.onLeaveTopRow();
                    animateFocus();
                    host.settings();
                }
                return true;
            }
            if (event.getRepeatCount() == 0) {
                keyWake.menuLongPressed = false;
                keyWake.menuDownTracking = true;
                event.startTracking();
            } else if ((event.isLongPress() || event.getRepeatCount() >= 3) && !keyWake.menuLongPressed) {
                keyWake.menuLongPressed = true;
                keyWake.menuDownTracking = false;
                host.openControlCenter();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_BACK) {
            if (row == -1 && headerMenu.onBack()) {
                animateFocus();
                describeFocus();
                return true;
            }
            if (row != 0) {
                headerMenu.onLeaveTopRow();
                row = 0;
                ensureVisible();
                animateFocus();
                describeFocus();
            } else setIdle(true);
            return true;
        }
        if (row == -1) {
            if (code == KeyEvent.KEYCODE_DPAD_UP
                    && ControlCenterModel.shouldOpenFromTopBarUp(host.controlCenterEnabled(), row, event.getRepeatCount())) {
                KeySoundPolicy.playNavigation(this, appearanceCache.keySoundEnabled, code);
                host.openControlCenter();
                return true;
            }
            boolean moved = false;
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
                headerMenu.onLeaveTopRow();
                if (!rows.isEmpty() || host.playback.item != null) {
                    row = host.playback.item == null ? 0 : -2;
                    moved = true;
                }
            }
            else if (code == KeyEvent.KEYCODE_DPAD_LEFT) moved = headerMenu.onLeft();
            else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) moved = headerMenu.onRight();
            if (moved) KeySoundPolicy.playNavigation(this, appearanceCache.keySoundEnabled, code);
            ensureVisible();
            animateFocus();
            describeFocus();
            invalidate();
            return true;
        }
        if (rows.isEmpty()) {
            if (code == KeyEvent.KEYCODE_DPAD_UP) {
                row = -1;
                KeySoundPolicy.playNavigation(this, appearanceCache.keySoundEnabled, code);
                animateFocus();
                describeFocus();
                invalidate();
            }
            return true;
        }
        if (row == -2) {
            int prevRow = row;
            if(code==KeyEvent.KEYCODE_DPAD_UP)row=-1;
            else if(code==KeyEvent.KEYCODE_DPAD_DOWN)row=0;
            else if (appearanceCache.nowPlayingStyle == NowPlaying.STYLE_CLOCK_CAPSULE
                    && code == KeyEvent.KEYCODE_DPAD_LEFT) {
                row = -1;
                headerMenu.restore(HomeHeaderMenu.SLOT_BRAND, false);
            } else if (appearanceCache.nowPlayingStyle == NowPlaying.STYLE_CLOCK_CAPSULE
                    && code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                row = -1;
                headerMenu.restore(HomeHeaderMenu.SLOT_WIFI, false);
            }
            if (row != prevRow) KeySoundPolicy.playNavigation(this, appearanceCache.keySoundEnabled, code);
            describeFocus();
            ensureVisible();
            animateFocus();
            invalidate();
            return true;
        }
        Row r = rows.get(row);
        int prevRow = row;
        int prevSelected = r.selected;
        if (code == KeyEvent.KEYCODE_DPAD_LEFT) {
            if(r.selected==0&&event.getRepeatCount()==0){
                if (appearanceCache.leftEdgeMenuEnabled) {
                    edgeSelected=0;
                    edge(true);
                    KeySoundPolicy.playNavigation(this, appearanceCache.keySoundEnabled, code);
                    setContentDescription("分类操作栏，"+edgeItems[0]);
                }
                return true;
            }
            r.selected=Math.max(0,r.selected-1);
            if (r.selected != prevSelected && appearanceCache.parallaxEnabled) focusParallax.impulse(-1, 0);
        }
        else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            r.selected = Math.max(0,Math.min(r.tiles.size() - 1, r.selected + 1));
            if (r.selected != prevSelected && appearanceCache.parallaxEnabled) focusParallax.impulse(1, 0);
        }
        else if (code == KeyEvent.KEYCODE_DPAD_UP) {
            row=row==0&&host.playback.item!=null?-2:row-1;
            if (row >= 0 && row != prevRow && appearanceCache.parallaxEnabled) focusParallax.impulse(0, -1);
        }
        else if (code == KeyEvent.KEYCODE_DPAD_DOWN) {
            row = Math.min(rows.size() - 1, row + 1);
            if (row != prevRow && appearanceCache.parallaxEnabled) focusParallax.impulse(0, 1);
        }
        if (row != prevRow || (row >= 0 && r.selected != prevSelected)) {
            KeySoundPolicy.playNavigation(this, appearanceCache.keySoundEnabled, code);
        }
        ensureVisible();
        animateFocus();
        describeFocus();
        if (row >= 0 && row < rows.size() && !rows.get(row).tiles.isEmpty()) {
            String label = rows.get(row).tiles.get(rows.get(row).selected).label;
            setContentDescription(rows.get(row).title + "，" + label);
            if (accessibilityManager != null && accessibilityManager.isTouchExplorationEnabled()) {
                announceForAccessibility(label);
            }
        }
        invalidate();
        return true;
    }

    @Override public boolean onKeyLongPress(int code, KeyEvent event) {
        if (keyWake.shouldIgnoreKeyLongPress(code)) {
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU && host.controlCenterEnabled() && !keyWake.menuLongPressed) {
            keyWake.menuLongPressed = true;
            keyWake.menuDownTracking = false;
            host.openControlCenter();
            return true;
        }
        return super.onKeyLongPress(code, event);
    }

    @Override public boolean onKeyUp(int code, KeyEvent event) {
        if(host.recents.visible)return host.recents.key(code,event);
        if (launchTransition.expireDispatchWatchdogIfDue(android.os.SystemClock.uptimeMillis())) {
            cancelLaunchDispatchWatchdog();
            pendingLaunchAction = null;
            invalidate();
        }
        if (launchTransition.isActive()) return true;
        if(mover.swallowKeyUp())return true;
        if (keyWake.consumeWakingKeyUp(code)) {
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (keyWake.menuLongPressed) {
                keyWake.menuLongPressed = false;
                keyWake.menuDownTracking = false;
                return true;
            }
            if (keyWake.menuDownTracking) {
                keyWake.menuDownTracking = false;
                headerMenu.onLeaveTopRow();
                animateFocus();
                host.settings();
                return true;
            }
            return true;
        }
        if (isConfirmKey(code)) {
            pressSelected(false);
            if (!keyWake.consumeConfirmKeyUp(event != null && event.isCanceled())) {
                return true;
            }
            if (edgeOpen) {
                KeySoundPolicy.playClick(this, appearanceCache.keySoundEnabled);
                edgeAction();
                return true;
            }
            if (row == -2) {
                KeySoundPolicy.playClick(this, appearanceCache.keySoundEnabled);
                host.playback.controls();
            }
            else if (row == -1) {
                KeySoundPolicy.playClick(this, appearanceCache.keySoundEnabled);
                executeHeaderAction(headerMenu.onConfirm());
            }
            else if (!rows.isEmpty()) {
                Row r = rows.get(row);
                if (!r.tiles.isEmpty()) {
                    KeySoundPolicy.playClick(this, appearanceCache.keySoundEnabled);
                    host.launch(r.tiles.get(r.selected));
                } else {
                    KeySoundPolicy.playClick(this, appearanceCache.keySoundEnabled);
                    if (r.orderKey != null && r.orderKey.startsWith(ShelfGroupModel.ORDER_PREFIX + ShelfGroupModel.CUSTOM_PREFIX)) {
                        String gid = r.orderKey.substring(ShelfGroupModel.ORDER_PREFIX.length());
                        host.navigator.configureGroupMembers(gid, 0);
                    } else {
                        host.navigator.shelfGroups();
                    }
                }
            }
            return true;
        }
        return super.onKeyUp(code, event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if(host.recents.visible){
            host.recents.touch(event.getAction(),(event.getX()-(getWidth()-1920*scale)/2)/scale,(event.getY()-offsetY)/scale);
            return true;
        }
        if (event.getAction() != MotionEvent.ACTION_UP) return true;
        if (idleMode) {
            setIdle(false);
            return true;
        }
        if(mover.active()){
            mover.finish(true);
            return true;
        }
        host.armIdle();
        float x = (event.getX() - (getWidth() - 1920 * scale) / 2) / scale;
        float y = (event.getY() - offsetY) / scale;
        if(edgeOpen){
            if(x>=88&&x<=420&&y>=425&&y<425+edgeItems.length*78){
                edgeSelected=Math.min(edgeItems.length-1,(int)((y-425)/78));
                edgeAction();
            }
            else edge(false);
            return true;
        }
        if (y < 205 && Math.abs(x-(clockScene.left(appearanceCache.snapshot())-70)) < 65) {
            row=-1;
            executeHeaderAction(headerMenu.activateSlot(HomeHeaderMenu.SLOT_WIFI));
            return true;
        }
        if(y<175&&x<clockScene.left(appearanceCache.snapshot())-112){
            float local=HEADER_ANCHOR_X+(x-HEADER_ANCHOR_X)/headerFit();
            if(!headerMenu.isExpanded()){
                if(local>=HEADER_ANCHOR_X-16f&&local<=headerCollapsedRight+18f){
                    row=-1;
                    executeHeaderAction(headerMenu.activateSlot(HomeHeaderMenu.SLOT_BRAND));
                    return true;
                }
            }else{
                int entry=-1;
                if(local>=HEADER_ANCHOR_X-16f&&local<headerDividerX){
                    entry=HomeHeaderMenu.SLOT_BRAND;
                }else{
                    for(int i=1;i<HomeHeaderMenu.LEFT_SLOT_COUNT;i++){
                        float leftBound=i==1?headerDividerX:(headerContentRight[i-1]+headerContentLeft[i])*.5f;
                        float rightBound=i==HomeHeaderMenu.LEFT_SLOT_COUNT-1?headerTotalRight+24f:(headerContentRight[i]+headerContentLeft[i+1])*.5f;
                        if(local>=leftBound&&local<rightBound){
                            entry=i;
                            break;
                        }
                    }
                }
                if(entry>=0){
                    row=-1;
                    executeHeaderAction(headerMenu.activateSlot(entry));
                    return true;
                }
                headerMenu.collapseToBrand();
                animateFocus();
                describeFocus();
                return true;
            }
        }else if(headerMenu.isExpanded()){
            headerMenu.collapseToBrand();
            animateFocus();
            describeFocus();
            return true;
        }
        if (host.playback.item != null) {
            currentPlaybackBounds(rect);
            boolean capsuleVisible = appearanceCache.nowPlayingStyle != NowPlaying.STYLE_CLOCK_CAPSULE
                    || HomeHierarchyPolicy.clockCapsuleVisibility(rect.width()) > 0.15f;
            if (capsuleVisible && x >= rect.left && x <= rect.right && y >= rect.top && y <= rect.bottom) {
                row = -2;
                describeFocus();
                host.playback.controls();
                return true;
            }
        }
        if (!rows.isEmpty() && inShelfTouchBand(y)) {
            Row r = rows.get(Math.max(0, row));
            int index = -1;
            float cursor = SHELF_START_X;
            for (int i = 0; i < r.tiles.size(); i++) {
                float tw = tileWidth(r.tiles.get(i));
                float cx = cursor + tw * 0.5f - r.scroll.value;
                cursor += tw + CARD_GAP;
                if (x >= cx - tw * 0.5f - CARD_GAP * 0.5f && x <= cx + tw * 0.5f + CARD_GAP * 0.5f) {
                    index = i;
                    break;
                }
            }
            if (index >= 0 && index < r.tiles.size()) {
                if (row >= 0 && index == r.selected) host.launch(r.tiles.get(index));
                else {
                    row = Math.max(0, row);
                    r.selected = index;
                    ensureVisible();
                    animateFocus();
                }
            }
        }
        return true;
    }
}
