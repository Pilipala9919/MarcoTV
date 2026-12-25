// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.app.Activity;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.*;
import android.os.*;
import android.view.*;
import android.widget.Toast;
import java.util.*;
import java.util.concurrent.*;

/** A small, offline Android TV launcher. All application artwork comes from installed packages. */
public final class MainActivity extends Activity {
    CardStore cards;
    NetworkPanel network;
    SettingsNavigator navigator;
    CoverManager cover;
    AppLibrary library;
    AllAppsDrawer drawer;
    DefaultHomePanel defaultHome;
    LocalFiles files;
    BackupPanel backups;
    HealthPanel health;
    UpdatePanel updates;
    WeatherRepository weather;
    PhoneManager phone;
    CastManager cast;
    PreviewPreferences previewPreferences;
    PreviewPreferences localPreview;
    AppearanceSession appearanceSession;
    SharedPreferences appearance(){
        return localPreview!=null?localPreview:previewPreferences==null?preferences:previewPreferences;
    }
    boolean canShowUpdateNotice(){
        return foreground&&!dialogs.open()&&(recents==null||!recents.visible)
                &&(folderOverlay==null||!folderOverlay.isOpen())
                &&(controlCenter==null||!controlCenter.isOpen());
    }
    RecentApps recents;
    FolderOverlay folderOverlay;
    ControlCenter controlCenter;
    boolean controlCenterEnabled(){
        return preferences!=null&&preferences.getBoolean("control_center_enabled",true);
    }
    boolean launchTransitionEnabled(){
        return preferences!=null
                &&preferences.getBoolean(LaunchTransitionModel.PREF_KEY,true)
                &&PerformanceTier.featuresFor(effectivePerformanceTier()).launchTransitionAllowed;
    }
    private int detectedPerformanceTier=PerformanceTier.TIER_QUALITY;
    private boolean pendingGlesPerformanceProbe;
    SharedPreferences performanceAutoPrefs(){
        return PerformanceTier.autoPrefs(this);
    }
    int performanceAutoTier(){
        return detectedPerformanceTier;
    }
    int effectivePerformanceTier(){
        return PerformanceTier.resolveFromPreferences(preferences,performanceAutoPrefs());
    }
    void openControlCenter(){
        if(!controlCenterEnabled()||controlCenter==null||home==null||dialogs.open())return;
        if(folderOverlay!=null)folderOverlay.closeImmediate();
        home.resetKeyTrackingState();
        controlCenter.open(home.captureFocusSnapshot());
    }
    void openFolder(Tile folder, RectF anchorRect){
        if(folder==null||!folder.isFolder()||folderOverlay==null||home==null||dialogs.open())return;
        if(controlCenter!=null&&controlCenter.isOpen())controlCenter.closeImmediate();
        folderOverlay.open(folder, anchorRect, () -> {
            if(home!=null){
                home.requestFocus();
                home.describeFocus();
                home.invalidate();
            }
        });
    }
    private final HomePressTracker homePressTracker=new HomePressTracker();
    String focusAfterLoad;
    NowPlaying playback;
    private final BroadcastReceiver playbackAccess = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            if(playback!=null)playback.refresh();
        }
    };
    final DialogStack dialogs = new DialogStack(this);
    private PanelWindow panels;
    PanelWindow panelWindow(){
        if(panels==null)panels=new PanelWindow(this);
        return panels;
    }
    int menuEpoch;
    final ArrayList<Tile> allTiles = new ArrayList<>();
    final AppCatalog catalog = new AppCatalog(this);
    private final WallpaperLoader wallpapers = new WallpaperLoader(this);
    private boolean ambientRequested;
    private String pendingHomeReturnSource;
    private long pendingHomeReturnAt = -1L;
    private boolean lastLiveWallpaperAllowed;
    private boolean liveWallpaperLoggedOnce;
    private AutoLaunchPolicy.Trigger pendingAutoLaunchTrigger = AutoLaunchPolicy.Trigger.NONE;
    private Runnable pendingAutoLaunchTask;
    private boolean desktopSessionActive;
    private final StabilityGuards.FirstFrameGuard firstFrameGuard = new StabilityGuards.FirstFrameGuard();
    private Runnable firstFrameWatchdog;
    private volatile boolean wallpaperFramesAllowed;
    private enum AppHandoff { NONE, RELEASING, DISPATCHED }
    private AppHandoff appHandoff = AppHandoff.NONE;
    private int appLaunchGeneration;
    final Handler handler = new Handler(Looper.getMainLooper());
    final ExecutorService loader = Executors.newSingleThreadExecutor();
    final LatestTaskQueue appReads=new LatestTaskQueue("Marco-apps");
    final LatestTaskQueue wallpaperReads=new LatestTaskQueue("Marco-wallpaper");
    final ExecutorService slideshowReads=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"Marco-slideshow");
        t.setDaemon(true);
        return t;
    });
    final LatestTaskQueue taskReads=new LatestTaskQueue("Marco-tasks");
    final LatestTaskQueue taskImages=new LatestTaskQueue("Marco-task-images");
    final ExecutorService taskCommands=Executors.newSingleThreadExecutor();
    SharedPreferences preferences;
    DesktopStage stage;
    HomeView home;
    private final SharedPreferences.OnSharedPreferenceChangeListener appearanceListener =
            (prefs, key) -> {
                if (this.home != null && !isDestroyed()) {
                    this.home.onPreferencesChanged();
                }
            };
    WallpaperLibrary wallpaperLibrary;
    BingWallpaperStore bingWallpapers;
    WallpaperCenterDialog activeWallpaperCenter;
    AppLockPanel appLock;
    boolean foreground;
    final HomeSetup.ArrivalGate arrivalGate = new HomeSetup.ArrivalGate();
    private boolean isPanelWindowFocused() {
        return panels != null && (panels.isShowing() || panels.isAnimatingClose()) && panels.getWindow() != null
                && panels.getWindow().getDecorView().hasWindowFocus();
    }
    boolean isDesktopVisible() {
        return arrivalGate.isDesktopVisible(hasWindowFocus(), isPanelWindowFocused(), isFinishing(), isDestroyed());
    }
    private boolean receiverRegistered;
    private boolean mediaReceiverRegistered;
    private boolean storageBudgetSwept;
    private final Runnable debouncedMediaRefresh = () -> {
        if (isDestroyed() || isFinishing()) return;
        loadApplications();
        if (activeWallpaperCenter != null) {
            activeWallpaperCenter.onExternalStorageChanged();
        }
    };
    private final BroadcastReceiver mediaStorageChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            handler.removeCallbacks(debouncedMediaRefresh);
            handler.postDelayed(debouncedMediaRefresh, 350L);
        }
    };
    final IdleController screensaver = new IdleController(this);
    void idleChanged(boolean idle) {
        screensaver.changed(idle);
        scheduleClock();
    }
    private static long nextClockDelay(boolean drifting) {
        long toMinute = 60000L - (System.currentTimeMillis() % 60000L) + 20L;
        return drifting ? Math.min(toMinute, 5000L) : toMinute;
    }
    void scheduleClock() {
        handler.removeCallbacks(clock);
        if (foreground) handler.postDelayed(clock, nextClockDelay(home != null && home.idleMode));
    }
    private final Runnable clock = new Runnable() {
        @Override public void run() {
            if (foreground) {
                home.invalidate();
                scheduleClock();
            }
        }
    };
    private final BroadcastReceiver timeChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (foreground && home != null) {
                home.invalidate();
                scheduleClock();
            }
        }
    };
    private final BroadcastReceiver packageChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent.getData() != null) {
                String pkg = intent.getData().getSchemeSpecificPart();
                ArtworkCache.invalidatePackage(pkg);
                if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())) {
                    boolean replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
                    if (!replacing && cards != null) {
                        cards.removeUninstalledMember(pkg);
                    }
                    if (!replacing && appLock != null) {
                        appLock.removeUninstalled(pkg);
                    }
                    if (AutoLaunchPolicy.clearIfPackageUninstalled(preferences, pkg, replacing)) {
                        cancelPendingAutoLaunch();
                        Diagnostics.event("AUTO_LAUNCH_CLEARED_UNINSTALL");
                    }
                }
            }
            SystemIntegration.syncTrackedHomeAfterPackageChange(MainActivity.this);
            loadApplications();
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        normalizeViewportMetrics();
        arrivalGate.onCreateIntent(getIntent(), getIntent().getBooleanExtra("recent_apps", false), state != null);
        boolean createExplicitHomeReturn = isExplicitHomeKeyReturn(getIntent());
        captureHomeReturnTrace(getIntent(), "on_create");
        SystemIntegration.clearStandbyWakeReturn(this);
        HomeSetup.markCompatResetIfInterrupted(this);
        Diagnostics.init(this);
        try {
            BackupStore.recoverInterrupted(this);
        } catch(Exception e){
            Diagnostics.event("RESTORE_ROLLBACK_FAILED");
        }
        boolean freshInstallForPerf = PerformanceTier.resolveAndPersistFreshInstall(
                performanceAutoPrefs(), getSharedPreferences("home", MODE_PRIVATE));
        try{
            MenuMigration.apply(this);
        }catch(RuntimeException e){
            Diagnostics.event("MENU_MIGRATION_FAILED");
        }
        boolean firstInstall=getSharedPreferences("home",0).getAll().isEmpty();
        SystemIntegration.rememberHome(this);
        SystemIntegration.ensureHomeKeyServiceComponentEnabled(this);
        SystemIntegration.refreshHomeService(this);
        SystemIntegration.startRecovery(this);
        preferences = getSharedPreferences("home", MODE_PRIVATE);
        if (DisplaySafetyGuard.rollbackPending(preferences, DisplaySafetyGuard.prefs(this)) >= 0) {
            Diagnostics.event("DISPLAY_SAFETY_BOOT_ROLLBACK");
        }
        preferences.registerOnSharedPreferenceChangeListener(appearanceListener);
        previewPreferences = new PreviewPreferences(preferences);
        if (!preferences.getBoolean("identity_v06", false)) {
            preferences.edit().putBoolean("identity_v06", true).putInt("card_radius", 32).putInt("focus_scale", 16)
                    .apply();
        }
        ambientRequested = getIntent().getBooleanExtra("ambient", false);
        if (!preferences.getBoolean("clock_style_v06", false)) preferences.edit().putBoolean("clock_style_v06",true)
                .putInt("clock_size",HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE).putInt("ambient_transition",3).apply();
        if (!preferences.getBoolean(HomeHierarchyPolicy.CLOCK_SIZE_MIGRATION_KEY, false)) {
            boolean hasClockSize = preferences.contains("clock_size");
            int currentClockSize = preferences.getInt("clock_size", HomeHierarchyPolicy.LEGACY_CLOCK_SIZE);
            SharedPreferences.Editor clockMigration = preferences.edit()
                    .putBoolean(HomeHierarchyPolicy.CLOCK_SIZE_MIGRATION_KEY, true);
            if (HomeHierarchyPolicy.shouldMigrateClockSize(false, hasClockSize, currentClockSize)) {
                clockMigration.putInt("clock_size", HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE);
            }
            clockMigration.apply();
        }
        AmbientIntegration.configure(this);
        cards = new CardStore(this);
        ArtworkCache.configure(this);
        network = new NetworkPanel(this, this::showDialog);
        navigator = new SettingsNavigator(this);
        cover = new CoverManager(this);
        library = new AppLibrary(this);
        drawer=new AllAppsDrawer(this);
        defaultHome=new DefaultHomePanel(this);
        files = new LocalFiles(this);
        backups=new BackupPanel(this);
        health=new HealthPanel(this);
        updates=new UpdatePanel(this);
        weather=new WeatherRepository(this);
        appLock=new AppLockPanel(this);
        recents=new RecentApps(this);
        playback = new NowPlaying(this);
        registerReceiver(playbackAccess, new IntentFilter(PlaybackListenerService.CHANGED));
        if (state != null) cover.pendingId = state.getString("pending_cover");
        fullscreen();
        wallpaperLibrary = new WallpaperLibrary(this);
        bingWallpapers = new BingWallpaperStore(this);
        detectedPerformanceTier = PerformanceTier.readCachedOrInitialFallback(this, freshInstallForPerf);
        pendingGlesPerformanceProbe = PerformanceTier.shouldProbeHardwareAutoTier(performanceAutoPrefs(), freshInstallForPerf);
        home = new HomeView(this);
        home.setFirstFrameListener(this::onHomeFirstFrameDrawn);
        stage = new DesktopStage(this, home);
        folderOverlay = stage.folderOverlay;
        controlCenter = stage.controlCenter;
        setContentView(stage);
        phone = new PhoneManager(this);
        cast = new CastManager(this);
        home.requestFocus();
        loadWallpaper();
        loadApplications();
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packageChanges, f);
        IntentFilter timeFilter = new IntentFilter();
        timeFilter.addAction(Intent.ACTION_TIME_CHANGED);
        timeFilter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        timeFilter.addAction(Intent.ACTION_TIME_TICK);
        registerReceiver(timeChanges, timeFilter);
        receiverRegistered = true;
        try {
            IntentFilter mediaFilter = new IntentFilter();
            mediaFilter.addAction(Intent.ACTION_MEDIA_MOUNTED);
            mediaFilter.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
            mediaFilter.addAction(Intent.ACTION_MEDIA_EJECT);
            mediaFilter.addAction(Intent.ACTION_MEDIA_REMOVED);
            mediaFilter.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
            mediaFilter.addDataScheme("file");
            registerReceiver(mediaStorageChanges, mediaFilter);
            mediaReceiverRegistered = true;
        } catch (RuntimeException ignored) {
        }
        if(getIntent().hasCategory(Intent.CATEGORY_HOME)&&recents.enabled())homePressTracker.press(SystemClock.elapsedRealtime(),preferences.getInt("recent_double_ms",
                400));
        stageAutoLaunchTrigger(getIntent(), false, createExplicitHomeReturn);
        if(getIntent().getBooleanExtra("recent_apps",false))handler.post(recents::show);
        SharedPreferences onboardingPrefs=getSharedPreferences("onboarding",0);
        boolean recentLaunch=getIntent().getBooleanExtra("recent_apps",false);
        boolean wakeLaunch=getIntent().getBooleanExtra("wake_recovery",false);
        if(ProjectInfo.shouldShowFirstLaunchNotice(onboardingPrefs.getBoolean("official_notice_seen",false),
                recentLaunch,wakeLaunch,ambientRequested)){
            final boolean offerGuideNext=firstInstall&&!onboardingPrefs.getBoolean("done",false);
            handler.post(()->{
                if(foreground&&!dialogs.open()&&(recents==null||!recents.visible))health.officialNotice(offerGuideNext);
            });
        }else if(firstInstall&&!onboardingPrefs.getBoolean("done",false))handler.post(()->{
            if(foreground&&!dialogs.open()&&(recents==null||!recents.visible))health.guide(0);
        });
    }

    private void normalizeViewportMetrics() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        if (dm == null || dm.widthPixels <= 0 || dm.heightPixels <= 0) return;
        int w = Math.max(dm.widthPixels, dm.heightPixels);
        int h = Math.min(dm.widthPixels, dm.heightPixels);
        float targetDensity = Math.max(0.75f, Math.min(6.0f, Math.min(w / 960f, h / 540f)));
        android.content.res.Configuration cfg = getResources().getConfiguration();
        float rawFontScale = cfg != null && cfg.fontScale > 0 ? cfg.fontScale : 1f;
        float clampedFontScale = Math.max(0.85f, Math.min(1.15f, rawFontScale));
        int targetDpi = Math.round(targetDensity * 160f);
        float targetScaledDensity = targetDensity * clampedFontScale;
        dm.density = targetDensity;
        dm.densityDpi = targetDpi;
        dm.scaledDensity = targetScaledDensity;
        Context app = getApplicationContext();
        if (app != null && app.getResources() != null) {
            android.util.DisplayMetrics appDm = app.getResources().getDisplayMetrics();
            if (appDm != null) {
                appDm.density = targetDensity;
                appDm.densityDpi = targetDpi;
                appDm.scaledDensity = targetScaledDensity;
            }
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        normalizeViewportMetrics();
        if (home != null) home.invalidate();
    }

    private void fullscreen() {
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override protected void onResume() {
        super.onResume();
        normalizeViewportMetrics();
        foreground = true;
        HomeSetup.resolvePendingPicker(this);
        HomeSetup.finishCompatibilityConsent(this);
        SystemIntegration.resumePendingHomeServiceRebind(this);
        HomeSetup.reconcile(this);
        arrivalGate.onResume(this, hasWindowFocus(), isPanelWindowFocused(), isFinishing(), isDestroyed());
        Diagnostics.foreground(true);
        fullscreen();
        TaskBridgeClient.sync(this);
        LocalHomeAuthorizer.ensureBridgeSilentAsync(this);
        if(getIntent().getBooleanExtra("wake_recovery",false)){
            getIntent().removeExtra("wake_recovery");
            Diagnostics.event("WAKE_HOME_RESTORED");
        }
        screensaver.resume();
        if (stage != null && home != null && stage.liveWallpaper.hasVideo() && !stage.liveWallpaper.isVideoReady()) {
            home.coverWithPosterImmediately();
        }
        if (home != null) {
            home.resetKeyTrackingState();
            home.setIdle(false);
            home.requestFocus();
        }
        if (home != null) {
            home.cancelLaunchTransition();
            if(dialogs.active()==null&&!ambientRequested)home.enter();
            else home.animateFocus();
            home.invalidate();
        }
        scheduleClock();
        armIdle();
        if (ambientRequested) {
            ambientRequested = false;
            screensaver.cancel();
            home.setIdle(true);
        }
        dialogs.resume();
        if (stage != null && home != null && StabilityGuards.shouldCoverWithPosterOnTransition(
                stage.liveWallpaper.hasVideo(), false, stage.liveWallpaper.isVideoReady())) {
            home.coverWithPosterImmediately();
        }
        syncLiveWallpaper();
        RemoteNoticeManager.get(this).onActivityForeground(this);
        armFirstFrameWatchdog();
        if(network!=null)network.resume();
        if(controlCenter!=null)controlCenter.resumeStatus();
        if(cast!=null)cast.resume();
        if(playback!=null)playback.refresh();
        if(home!=null&&!home.rows.isEmpty())sortCurrentApps();
        if(updates!=null)updates.resume();
        if(weather!=null){
            if(home!=null)home.setWeather(weather.current());
            weather.refresh(false);
        }
        maybeRefreshBingWallpaper();
        if(defaultHome!=null)defaultHome.resumed();
        FeedbackPanel.maybeOffer(this);
        schedulePendingAutoLaunch();
        if (pendingHomeReturnAt >= 0L) {
            long now = SystemClock.elapsedRealtime();
            android.util.Log.i("MarcoTVSystem", "HOME_TRACE focus=resumed source=" + pendingHomeReturnSource
                    + " sinceLaunchMs=" + (now - pendingHomeReturnAt)
                    + " hasWindowFocus=" + hasWindowFocus() + " elapsed=" + now);
            if (hasWindowFocus()) {
                android.util.Log.i("MarcoTVSystem", "HOME_TRACE focus=window_focused source=" + pendingHomeReturnSource
                        + " sinceLaunchMs=" + (now - pendingHomeReturnAt) + " elapsed=" + now);
                pendingHomeReturnAt = -1L;
                pendingHomeReturnSource = null;
            }
        }
    }

    private void captureHomeReturnTrace(Intent intent, String stageName) {
        if (intent == null) return;
        String source = intent.getStringExtra("home_return_source");
        long at = intent.getLongExtra("home_return_at", -1L);
        if (source == null && Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_HOME)) {
            source = "native_home";
            at = SystemClock.elapsedRealtime();
        }
        if (source != null && at >= 0L) {
            intent.removeExtra("home_return_source");
            intent.removeExtra("home_return_at");
            pendingHomeReturnSource = source;
            pendingHomeReturnAt = at;
            long now = SystemClock.elapsedRealtime();
            android.util.Log.i("MarcoTVSystem", "HOME_TRACE focus=" + stageName + " source=" + source
                    + " sinceLaunchMs=" + (now - at) + " elapsed=" + now);
        }
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        arrivalGate.onWindowFocusChanged(this, hasFocus, isPanelWindowFocused(), isFinishing(), isDestroyed());
        if (hasFocus) {
            if (pendingHomeReturnAt >= 0L) {
                long now = SystemClock.elapsedRealtime();
                android.util.Log.i("MarcoTVSystem", "HOME_TRACE focus=window_focused source=" + pendingHomeReturnSource
                        + " sinceLaunchMs=" + (now - pendingHomeReturnAt) + " elapsed=" + now);
                pendingHomeReturnAt = -1L;
                pendingHomeReturnSource = null;
            }
            if (foreground) {
                fullscreen();
                if (firstFrameWatchdog == null) armFirstFrameWatchdog();
                if (weather != null && weather.enabled() && weather.current() == null) {
                    weather.refresh(false);
                }
            }
        }
        syncLiveWallpaper();
    }

    @Override protected void onPause() {
        foreground = false;
        desktopSessionActive = true;
        appLaunchGeneration++;
        appHandoff = AppHandoff.NONE;
        cancelFirstFrameWatchdog();
        cancelPendingAutoLaunch();
        arrivalGate.onPause();
        if (stage != null && home != null && StabilityGuards.shouldCoverWithPosterOnTransition(
                stage.liveWallpaper.hasVideo(), true, stage.liveWallpaper.isVideoReady())) {
            home.coverWithPosterImmediately();
        }
        syncLiveWallpaper();
        if(phone!=null)phone.clearPreview();
        if(updates!=null)updates.pause();
        if(network!=null)network.pause();
        if(controlCenter!=null)controlCenter.pauseStatus();
        if(cast!=null)cast.pause();
        Diagnostics.foreground(false);
        if(playback!=null)playback.stop();
        handler.removeCallbacks(clock);
        screensaver.pause();
        if(recents!=null)recents.stop();
        if(folderOverlay!=null)folderOverlay.closeImmediate();
        if(controlCenter!=null)controlCenter.closeImmediate();
        if (home != null) {
            home.resetKeyTrackingState();
            home.mover.reset();
            home.stopMotion(true);
            if (home.fade != null) home.fade.cancel();
            if(home.previewFade!=null)home.previewFade.cancel();
        }
        super.onPause();
    }

    @Override protected void onStop() {
        if (home != null) home.cancelLaunchTransition();
        super.onStop();
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        Diagnostics.event("MEMORY_PRESSURE");
        ArtworkCache.clear();
        InputIconDrawable.clearTileCache();
        if (home != null) home.clearBannerCache();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_BACKGROUND) {
            ArtworkCache.clear();
            InputIconDrawable.clearTileCache();
            if (home != null) home.clearBannerCache();
        }
    }

    @Override protected void onDestroy() {
        foreground = false;
        wallpaperFramesAllowed = false;
        appLaunchGeneration++;
        cancelFirstFrameWatchdog();
        arrivalGate.onDestroy();
        if(defaultHome!=null)defaultHome.destroy();
        if(cast!=null)cast.destroy();
        if(stage!=null)stage.liveWallpaper.destroy();
        if(phone!=null)phone.destroy();
        handler.removeCallbacksAndMessages(null);
        if (network != null) network.close();
        if (playback != null) {
            playback.stop();
            unregisterReceiver(playbackAccess);
        }
        closeMenus(false);
        if (drawer != null) drawer.clearLowRamFallback();
        if(recents!=null&&home!=null)recents.close();
        appReads.close();
        wallpaperReads.close();
        slideshowReads.shutdownNow();
        taskReads.close();
        taskImages.close();
        taskCommands.shutdownNow();
        if (bingWallpapers != null) bingWallpapers.shutdown();
        loader.shutdownNow();
        if (receiverRegistered) {
            unregisterReceiver(packageChanges);
            unregisterReceiver(timeChanges);
        }
        if (mediaReceiverRegistered) {
            try {
                unregisterReceiver(mediaStorageChanges);
            } catch (RuntimeException ignored) {
            }
            mediaReceiverRegistered = false;
        }
        if (preferences != null) preferences.unregisterOnSharedPreferenceChangeListener(appearanceListener);
        if(weather!=null)weather.destroy();
        RemoteNoticeManager.get(this).onActivityDestroyed(this);
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        appLaunchGeneration++;
        appHandoff = AppHandoff.NONE;
        setIntent(intent);
        boolean recent=intent.getBooleanExtra("recent_apps",false);
        if(!intent.getBooleanExtra("home_press_handled",false)&&intent.hasCategory(Intent.CATEGORY_HOME)&&recents.enabled())recent=homePressTracker.press(SystemClock.elapsedRealtime(),
                preferences.getInt("recent_double_ms",400));
        else if(!intent.hasCategory(Intent.CATEGORY_HOME))homePressTracker.reset();
        arrivalGate.onNewIntent(intent, recent);
        boolean newIntentExplicitHomeReturn = isExplicitHomeKeyReturn(intent);
        captureHomeReturnTrace(intent, "new_intent");
        stageAutoLaunchTrigger(intent, true, newIntentExplicitHomeReturn);
        recents.close();
        if(folderOverlay!=null)folderOverlay.closeImmediate();
        if(controlCenter!=null)controlCenter.closeImmediate();
        if(cast!=null&&cast.isPlaying())cast.stopPlayback();
        closeMenus();
        ambientRequested = intent.getBooleanExtra("ambient", false);
        if (home != null) {
            home.setIdle(false);
            home.resetToApps();
            if (ambientRequested && foreground) {
                home.setIdle(true);
                ambientRequested=false;
            }
        }
        if(recent && !RemoteNoticeManager.get(this).isBlockingActive())recents.show();
        syncLiveWallpaper();
        RemoteNoticeManager.get(this).onActivityNewIntent(this);
    }

    void armIdle() {
        screensaver.arm();
    }

    void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    void loadWallpaper() {
        wallpapers.load();
    }

    void maybeRefreshBingWallpaper() {
        if (bingWallpapers == null || preferences == null) return;
        if (!BingWallpaperPolicy.UNIFIED_ID.equals(preferences.getString("wallpaper_id", ""))) return;
        if (!bingWallpapers.canFetchNow()) return;
        bingWallpapers.refreshAsync(MainActivity.this, res -> {
            if (res.updated && !isDestroyed()) {
                handler.post(MainActivity.this::loadWallpaper);
            }
        });
    }

    int wallpaperGeneration() {
        return wallpapers.currentGeneration();
    }

    void onWallpaperGenerationChanged(int generation) {
        if (controlCenter != null) controlCenter.onWallpaperGenerationChanged(generation);
        if (drawer != null) drawer.notifyWallpaperChanged(generation);
    }

    private void runStorageBudgetSweep() {
        try {
            java.io.File filesDir = getFilesDir();
            java.io.File cacheDir = getCacheDir();
            java.io.File onlineDir = new java.io.File(filesDir, "online-wallpapers");
            long usable = filesDir != null ? filesDir.getUsableSpace() : -1L;
            long budget = StorageBudgetPolicy.resolveOnlineCacheBudgetBytes(
                    effectivePerformanceTier(), ArtworkCache.lean(this), usable);
            String activeWallpaperId = WallpaperLibrary.activeId(preferences);
            java.util.Set<String> inFlight = activeWallpaperCenter != null
                    ? activeWallpaperCenter.activeOnlineDownloadIds()
                    : java.util.Collections.<String>emptySet();
            int tileTemps = ArtworkCache.sweepStaleTemps(StorageBudgetPolicy.STALE_TEMP_GRACE_MS);
            StorageBudgetPolicy.SweepReport report = StorageBudgetPolicy.sweep(
                    filesDir, cacheDir, onlineDir, null,
                    activeWallpaperId, inFlight, budget, System.currentTimeMillis(),
                    StorageBudgetPolicy.STALE_TEMP_GRACE_MS);
            if (report.reclaimedBytes > 0L || tileTemps > 0) {
                android.util.Log.i("MarcoTV", "Storage budget sweep reclaimed=" + report.reclaimedBytes
                        + " evictedCaches=" + report.evictedCacheFiles
                        + " deletedTemps=" + (report.deletedStaleTemps + tileTemps));
            }
        } catch (RuntimeException ignored) {
        }
    }

    private void onHomeFirstFrameDrawn() {
        firstFrameGuard.markFirstFrameDrawn();
        cancelFirstFrameWatchdog();
        if (!storageBudgetSwept) {
            storageBudgetSwept = true;
            Runnable startSweep = () -> {
                if (isDestroyed()) return;
                loader.execute(this::runStorageBudgetSweep);
            };
            if (home != null) home.postDelayed(startSweep, 1200L);
            else handler.postDelayed(startSweep, 1200L);
        }
        if (pendingGlesPerformanceProbe) {
            pendingGlesPerformanceProbe = false;
            Runnable startProbe = () -> {
                if (isDestroyed()) return;
                loader.execute(() -> {
                    String renderer = PerformanceTier.probeGlesRenderer();
                    int detected = PerformanceTier.detectAndPersistFirstLaunch(MainActivity.this, renderer);
                    handler.post(() -> {
                        detectedPerformanceTier = detected;
                        if (!isDestroyed() && home != null) {
                            home.onPreferencesChanged();
                        }
                    });
                });
            };
            if (home != null) home.post(startProbe);
            else handler.post(startProbe);
        }
    }

    private void cancelFirstFrameWatchdog() {
        if (firstFrameWatchdog != null) {
            handler.removeCallbacks(firstFrameWatchdog);
            firstFrameWatchdog = null;
        }
    }

    private boolean isScreenInteractive() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm == null) return true;
        try {
            return pm.isInteractive();
        } catch (RuntimeException ignored) {
            return true;
        }
    }

    private void armFirstFrameWatchdog() {
        cancelFirstFrameWatchdog();
        if (!firstFrameGuard.shouldArmWatchdog(isScreenInteractive())) return;
        firstFrameWatchdog = () -> {
            firstFrameWatchdog = null;
            SharedPreferences guardPrefs = getSharedPreferences(StabilityGuards.PREFS_NAME, MODE_PRIVATE);
            String bootKey = HomeSetup.currentBootRoundKey(this);
            String lastBoot = guardPrefs.getString(StabilityGuards.KEY_LAST_RECREATE_BOOT, "");
            StabilityGuards.TimeoutAction action = firstFrameGuard.evaluateTimeout(
                    foreground, isScreenInteractive(), isFinishing(), isDestroyed(), bootKey, lastBoot);
            if (action == StabilityGuards.TimeoutAction.NONE) return;
            Diagnostics.event(StabilityGuards.DIAG_COLD_START_FIRST_FRAME_TIMEOUT);
            if (action == StabilityGuards.TimeoutAction.LOG_AND_RECREATE) {
                guardPrefs.edit().putString(StabilityGuards.KEY_LAST_RECREATE_BOOT,
                        StabilityGuards.normalizeBootKey(bootKey)).apply();
                Diagnostics.event(StabilityGuards.DIAG_COLD_START_RECREATE);
                recreate();
            }
        };
        handler.postDelayed(firstFrameWatchdog, StabilityGuards.FIRST_FRAME_TIMEOUT_MS);
    }

    void syncLiveWallpaper() {
        if (stage == null) return;
        boolean opaqueDialog = dialogs.isOpaqueFullscreen();
        boolean animatingClose = panels != null && panels.isAnimatingClose();
        boolean castPlaying = cast != null && cast.isPlaying();
        boolean desktopFocused = hasWindowFocus() || isPanelWindowFocused();
        if (!desktopFocused && appHandoff == AppHandoff.DISPATCHED) appHandoff = AppHandoff.NONE;
        wallpaperFramesAllowed = foreground && desktopFocused && appHandoff == AppHandoff.NONE
                && !isDestroyed()
                && !isFinishing()
                && !screensaver.sleepReleased
                && !castPlaying;
        boolean allow = wallpaperFramesAllowed && !opaqueDialog && !animatingClose;
        if (stage.liveWallpaper.hasVideo() && (!liveWallpaperLoggedOnce || allow != lastLiveWallpaperAllowed)) {
            liveWallpaperLoggedOnce = true;
            lastLiveWallpaperAllowed = allow;
            android.util.Log.i("MarcoTV", "Live wallpaper sync allow=" + allow
                    + " fg=" + foreground + " focused=" + desktopFocused + " handoff=" + appHandoff
                    + " sleepReleased=" + screensaver.sleepReleased
                    + " cast=" + castPlaying + " opaqueDialog=" + opaqueDialog
                    + " closingPanel=" + animatingClose);
        }
        stage.liveWallpaper.setPreferHardwareOverlay(effectivePerformanceTier() != PerformanceTier.TIER_QUALITY);
        wallpapers.setVisible(wallpaperFramesAllowed);
        stage.liveWallpaper.setActive(allow);
    }

    boolean canDecodeWallpaperFrames() {
        return wallpaperFramesAllowed;
    }

    interface AppLaunch {
        void start(AppLaunchResult result);
    }

    interface AppLaunchResult {
        void finished(boolean dispatched);
    }

    // Tile launches, media-session intents and recent-task switches all share the decoder handoff.
    void launchAfterWallpaperRelease(AppLaunch launch) {
        final int request = ++appLaunchGeneration;
        appHandoff = AppHandoff.RELEASING;
        if (stage != null && home != null && stage.liveWallpaper.hasVideo()) {
            home.coverWithPosterImmediately();
        }
        syncLiveWallpaper();
        stage.liveWallpaper.afterPlayerReleased(() ->
                wallpaperLibrary.afterFrameReadersReleased(() -> dispatchAppLaunch(request, launch)));
    }

    private void dispatchAppLaunch(int request, AppLaunch launch) {
        if (request != appLaunchGeneration) return;
        if (!foreground || isFinishing() || isDestroyed() || !(hasWindowFocus() || isPanelWindowFocused())) {
            if (home != null) home.cancelLaunchTransition();
            appHandoff = AppHandoff.NONE;
            syncLiveWallpaper();
            return;
        }
        launch.start(dispatched -> {
            if (request != appLaunchGeneration) return;
            appHandoff = dispatched ? AppHandoff.DISPATCHED : AppHandoff.NONE;
            syncLiveWallpaper();
        });
    }

    void loadApplications() {
        catalog.load();
    }

    void sortCurrentApps() {
        catalog.sortCurrent();
    }

    @Override public void onUserInteraction() {
        super.onUserInteraction();
        HomeSetup.endNativeBootCover(this);
    }

    private SharedPreferences autoLaunchStatePrefs() {
        return getSharedPreferences("auto_launch_state", MODE_PRIVATE);
    }

    private static boolean isExplicitHomeKeyReturn(Intent intent) {
        if (intent == null) return false;
        if (intent.getBooleanExtra("home_press_handled", false)) return true;
        String source = intent.getStringExtra("home_return_source");
        return source != null && !source.isEmpty() && !"native_home".equals(source);
    }

    private void stageAutoLaunchTrigger(Intent intent, boolean fromNewIntent, boolean explicitHomeReturn) {
        if (intent == null) return;
        if (intent.getBooleanExtra("recent_apps", false) || intent.getBooleanExtra("ambient", false)) {
            cancelPendingAutoLaunch();
            return;
        }
        long elapsed = SystemClock.elapsedRealtime();
        String bootRound = HomeSetup.currentBootRoundKey(this);
        if (intent.getBooleanExtra(AutoLaunchPolicy.EXTRA_BOOT_LAUNCH, false)) {
            intent.removeExtra(AutoLaunchPolicy.EXTRA_BOOT_LAUNCH);
            if (AutoLaunchPolicy.consumeBootLaunchExtra(autoLaunchStatePrefs(), bootRound, elapsed)) {
                pendingAutoLaunchTrigger = AutoLaunchPolicy.Trigger.BOOT;
            }
            return;
        }
        if (intent.getBooleanExtra(AutoLaunchPolicy.EXTRA_WAKE_LAUNCH, false)) {
            pendingAutoLaunchTrigger = AutoLaunchPolicy.Trigger.WAKE;
            return;
        }
        if (Intent.ACTION_MAIN.equals(intent.getAction()) && intent.hasCategory(Intent.CATEGORY_HOME)) {
            boolean ordinaryHome = fromNewIntent || explicitHomeReturn || desktopSessionActive;
            if (AutoLaunchPolicy.consumePendingBoot(autoLaunchStatePrefs(), bootRound, elapsed, ordinaryHome)) {
                pendingAutoLaunchTrigger = AutoLaunchPolicy.Trigger.BOOT;
            }
        }
    }

    private void cancelPendingAutoLaunch() {
        pendingAutoLaunchTrigger = AutoLaunchPolicy.Trigger.NONE;
        if (pendingAutoLaunchTask != null) {
            handler.removeCallbacks(pendingAutoLaunchTask);
            pendingAutoLaunchTask = null;
        }
    }

    private void schedulePendingAutoLaunch() {
        final AutoLaunchPolicy.Trigger trigger = pendingAutoLaunchTrigger;
        if (trigger == AutoLaunchPolicy.Trigger.NONE) return;
        pendingAutoLaunchTrigger = AutoLaunchPolicy.Trigger.NONE;
        if (pendingAutoLaunchTask != null) {
            handler.removeCallbacks(pendingAutoLaunchTask);
            pendingAutoLaunchTask = null;
        }
        final AutoLaunchPolicy.Target target = AutoLaunchPolicy.read(preferences);
        boolean wakeOn = preferences != null && preferences.getBoolean("recent_wake", true);
        if (!AutoLaunchPolicy.shouldLaunch(target, trigger, wakeOn, foreground, dialogs.open(),
                controlCenter != null && controlCenter.isOpen(),
                recents != null && recents.visible, ambientRequested)) {
            return;
        }
        Runnable fire = () -> {
            pendingAutoLaunchTask = null;
            executeAutoLaunch(trigger);
        };
        pendingAutoLaunchTask = fire;
        Runnable armDelay = () -> {
            if (pendingAutoLaunchTask == fire && foreground && !isDestroyed()) {
                handler.postDelayed(fire, AutoLaunchPolicy.DELAY_MS);
            }
        };
        if (home != null) home.post(armDelay);
        else handler.post(armDelay);
    }

    private void executeAutoLaunch(AutoLaunchPolicy.Trigger trigger) {
        if (RemoteNoticeManager.get(this).isBlockingActive()) return;
        AutoLaunchPolicy.Target target = AutoLaunchPolicy.read(preferences);
        boolean wakeOn = preferences != null && preferences.getBoolean("recent_wake", true);
        if (!AutoLaunchPolicy.shouldLaunch(target, trigger, wakeOn, foreground, dialogs.open(),
                controlCenter != null && controlCenter.isOpen(),
                recents != null && recents.visible, ambientRequested)) {
            return;
        }
        Tile matched = null;
        for (Tile t : allTiles) {
            if (t != null && target.id.equals(t.id)) {
                matched = t;
                break;
            }
        }
        if (matched == null) {
            if (target.kind == AutoLaunchPolicy.KIND_APP) {
                String pkg = AutoLaunchPolicy.packageNameOf(target.id);
                try {
                    getPackageManager().getApplicationInfo(pkg, 0);
                } catch (PackageManager.NameNotFoundException missing) {
                    AutoLaunchPolicy.clear(preferences);
                    Diagnostics.event("AUTO_LAUNCH_CLEARED_MISSING");
                    return;
                } catch (RuntimeException ignored) {}
                Intent fallback = getPackageManager().getLaunchIntentForPackage(pkg);
                if (fallback == null) return;
                matched = new Tile();
                matched.id = target.id;
                matched.label = target.displayLabel();
                matched.kind = AutoLaunchPolicy.KIND_APP;
                matched.intent = fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            } else {
                matched = new Tile();
                matched.id = target.id;
                matched.label = target.displayLabel();
                matched.kind = AutoLaunchPolicy.KIND_INPUT;
                String[] fallbackComp = InputSourcePolicy.parseFallbackComponent(target.id);
                if (fallbackComp != null) {
                    matched.intent = new Intent(Intent.ACTION_MAIN)
                            .setComponent(new ComponentName(fallbackComp[0], fallbackComp[1]))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                } else {
                    matched.intent = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(target.id))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                }
            }
        }
        if (appLock != null && appLock.requiresPinForLaunch(matched.id, matched.isFolder())) {
            return;
        }
        Diagnostics.event("AUTO_LAUNCH_TRIGGERED");
        startTileActivity(matched, false);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (pendingAutoLaunchTask != null && event != null && event.getAction() == KeyEvent.ACTION_DOWN) {
            cancelPendingAutoLaunch();
        }
        return super.dispatchKeyEvent(event);
    }

    void launch(Tile tile) {
        if (tile == null) return;
        if (tile.isFolder()) {
            openFolder(tile, home != null ? home.focusedTileScreenRect() : null);
            return;
        }
        if (tile.intent == null) return;
        if (appLock != null && appLock.requiresPinForLaunch(tile.id, false)) {
            appLock.guardLaunch(tile.id, tile.label, false, () -> launchUnlocked(tile));
            return;
        }
        launchUnlocked(tile);
    }

    private void launchUnlocked(Tile tile) {
        if (tile == null || tile.intent == null) return;
        HomeSetup.endNativeBootCover(this);
        boolean animateFromHome = launchTransitionEnabled()
                && home != null
                && foreground
                && !dialogs.open()
                && (recents == null || !recents.visible)
                && (controlCenter == null || !controlCenter.isOpen())
                && home.isFocusedHomeTile(tile);
        if (animateFromHome && home.beginLaunchTransition(tile, () -> startTileActivity(tile, true))) {
            return;
        }
        startTileActivity(tile, false);
    }

    private void startTileActivity(Tile tile, boolean fromLaunchTransition) {
        HomeSetup.endNativeBootCover(this);
        if (stage != null && home != null && StabilityGuards.shouldCoverWithPosterOnTransition(
                stage.liveWallpaper.hasVideo(), true, stage.liveWallpaper.isVideoReady())) {
            home.coverWithPosterImmediately();
        }
        launchAfterWallpaperRelease(done -> {
            boolean dispatched = false;
            try {
                startActivity(tile.intent);
                dispatched = true;
                if (fromLaunchTransition) overridePendingTransition(0, 0);
                if(tile.kind==0)AppOrder.opened(preferences,tile.id);
            } catch (ActivityNotFoundException | SecurityException ex) {
                if (home != null) home.cancelLaunchTransition();
                Diagnostics.event("APP_OPEN_FAILED");
                toast("暂时无法打开「" + tile.label + "」");
            } finally {
                done.finished(dispatched);
            }
        });
    }

    // Entry points used by HomeView; the panels live in SettingsNavigator.
    void settings() {
        backups.autoSnapshot();
        Diagnostics.event("SETTINGS_OPENED");
        navigator.settings();
    }
    void exitMenus(){
        closeMenus();
        home.requestFocus();
        armIdle();
    }
    void tileOptions() {
        navigator.tileOptions();
    }
    void appearanceSettings() {
        navigator.appearanceSettings();
    }
    void ambientSettings() {
        navigator.ambientSettings();
    }

    void showDialog(TvDialog dialog) {
        dialogs.show(dialog);
    }

    DefaultHomePanel.DashboardSurface createDefaultHomeDashboard(DefaultHomePanel panel) {
        return new DefaultHomeSetupView(this, panel);
    }
    boolean isPage(String id){
        return dialogs.isPage(id);
    }
    void closeMenus(){
        closeMenus(true);
    }
    private void closeMenus(boolean resolvePending){
        if(resolvePending&&defaultHome!=null)defaultHome.cancelPending();
        if(backups!=null)backups.cancel();
        if(network!=null)network.cancelPending();
        menuEpoch++;
        if(panels!=null)panels.close();
        dialogs.close();
        if(folderOverlay!=null)folderOverlay.closeImmediate();
        if(controlCenter!=null)controlCenter.closeImmediate();
        if(home!=null)home.preview(null);
        if(resolvePending)RemoteNoticeManager.get(this).onMenusClosed(this);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == NetworkPanel.PERMISSION) {
            network.permissionResult(grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED);
            return;
        }
        if (request == LocalFiles.READ) {
            files.permission(grants);
            return;
        }
        if (request == WallpaperCenterDialog.REQ_STORAGE_PERM && activeWallpaperCenter != null) {
            activeWallpaperCenter.onStoragePermissionResult(grants);
            return;
        }
        if (request == CoverManager.READ_COVER) cover.onPermissionResult(grants);
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("pending_cover", cover.pendingForState());
        super.onSaveInstanceState(state);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request==812&&defaultHome!=null){defaultHome.onPickerResult(result);return;}
        if(updates!=null&&updates.result(request))return;
        if (files.result(request,result,data)) return;
        if (activeWallpaperCenter != null && activeWallpaperCenter.onLocalFileActivityResult(request, result, data)) return;
        if (network.onActivityResult(request)) return;
        cover.onActivityResult(request, result, data);
    }
}
