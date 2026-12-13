# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for V4 fullscreen 6-column 16:9 All Apps drawer, low-memory byte cache, and DrawerHomeChecks sync."""
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/all-apps-drawer'
stub_dir = folder / 'stubs'
classes_dir = folder / 'classes'
stub_dir.mkdir(parents=True, exist_ok=True)
classes_dir.mkdir(parents=True, exist_ok=True)

STUBS = {
    'android/app/ActivityManager.java': '''package android.app;
public class ActivityManager {
    public static class MemoryInfo { public long totalMem = 4L * 1024 * 1024 * 1024; }
    public void getMemoryInfo(MemoryInfo out) {}
    public boolean isLowRamDevice() { return false; }
}
''',
    'android/content/Context.java': '''package android.content;
import java.io.File;
public class Context {
    public static final String ACTIVITY_SERVICE = "activity";
    public Object getSystemService(String name) { return null; }
    public File getCacheDir() { return null; }
}
''',
    'android/util/LruCache.java': '''package android.util;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
public class LruCache<K, V> {
    private final LinkedHashMap<K, V> map = new LinkedHashMap<>(0, 0.75f, true);
    private int maxSize;
    private int size;
    public LruCache(int maxSize) {
        if (maxSize <= 0) throw new IllegalArgumentException("maxSize <= 0");
        this.maxSize = maxSize;
    }
    protected int sizeOf(K key, V value) { return 1; }
    protected void entryRemoved(boolean evicted, K key, V oldValue, V newValue) {}
    public synchronized int size() { return size; }
    public synchronized int maxSize() { return maxSize; }
    public synchronized void resize(int maxSize) {
        if (maxSize <= 0) throw new IllegalArgumentException("maxSize <= 0");
        this.maxSize = maxSize;
        trimToSize(this.maxSize);
    }
    public synchronized V get(K key) { return map.get(key); }
    public synchronized V put(K key, V value) {
        int added = sizeOf(key, value);
        if (added <= 0) throw new IllegalStateException("sizeOf <= 0");
        size += added;
        V prev = map.put(key, value);
        if (prev != null) {
            size -= sizeOf(key, prev);
            entryRemoved(false, key, prev, value);
        }
        trimToSize(maxSize);
        return prev;
    }
    public synchronized V remove(K key) {
        V prev = map.remove(key);
        if (prev != null) {
            size -= sizeOf(key, prev);
            entryRemoved(false, key, prev, null);
        }
        return prev;
    }
    public synchronized void evictAll() { trimToSize(-1); }
    private void trimToSize(int limit) {
        while (size > limit && !map.isEmpty()) {
            Iterator<Map.Entry<K, V>> it = map.entrySet().iterator();
            Map.Entry<K, V> eldest = it.next();
            it.remove();
            size -= sizeOf(eldest.getKey(), eldest.getValue());
            entryRemoved(true, eldest.getKey(), eldest.getValue(), null);
        }
    }
    public synchronized Map<K, V> snapshot() { return new LinkedHashMap<>(map); }
}
''',
    'android/graphics/Bitmap.java': '''package android.graphics;
import java.io.OutputStream;
public class Bitmap {
    public enum Config { ARGB_8888, RGB_565 }
    public enum CompressFormat { PNG, JPEG }
    private final int width, height;
    private boolean recycled;
    private boolean mipMap;
    public Bitmap(int w, int h) { this.width = w; this.height = h; }
    public static Bitmap createBitmap(int w, int h, Config c) { return new Bitmap(w, h); }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getByteCount() { return width * height * 4; }
    public int getAllocationByteCount() { return width * height * 4; }
    public boolean isRecycled() { return recycled; }
    public void setHasMipMap(boolean m) { mipMap = m; }
    public boolean hasMipMap() { return mipMap; }
    public void setHasAlpha(boolean a) {}
    public boolean compress(CompressFormat fmt, int quality, OutputStream out) { return true; }
}
''',
    'android/graphics/BitmapFactory.java': '''package android.graphics;
public class BitmapFactory {
    public static class Options { public boolean inMutable; }
    public static Bitmap decodeFile(String path) { return null; }
    public static Bitmap decodeFile(String path, Options opts) { return null; }
}
''',
}

stub_files = []
for rel, content in STUBS.items():
    p = stub_dir / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding='utf-8')
    stub_files.append(p)

sources = stub_files + [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/AllAppsDrawerModel.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/ArtworkCache.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DrawerFallbackCache.java',
    ROOT / 'scripts/AllAppsDrawerChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(classes_dir), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(classes_dir), 'com.pilipala.tvhome.AllAppsDrawerChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

drawer_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/AllAppsDrawer.java').read_text(encoding='utf-8')
fallback_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/DrawerFallbackCache.java').read_text(encoding='utf-8')
artwork_cache_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/ArtworkCache.java').read_text(encoding='utf-8')
home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')

assert 'case OPEN_APP_MANAGER:\n                host.drawer.show();' in home_src or (
    'case OPEN_APP_MANAGER:' in home_src
    and 'host.drawer.show();' in home_src[home_src.index('case OPEN_APP_MANAGER:'):home_src.index('case OPEN_WIFI:')]
), 'Collapsible header menu App Manager entry must open AllAppsDrawer'
assert '.fullscreen()' in drawer_src, 'AllAppsDrawer must render fullscreen, not card dialog'
assert 'drawGlassMask(c, glassMask, w, h)' in drawer_src and 'DRAWER_GLASS_GLAZE' in drawer_src, \
    'AllAppsDrawer must render 0.22.3 floating frosted-glass sheet over sharp wallpaper'
assert 'TileComposer.composeAsync' in drawer_src and 'TileComposer.cacheKey' in drawer_src, 'AllAppsDrawer must reuse V2 TileComposer tiles'
assert 'new ChoiceMenu(' in drawer_src and 'KeyEvent.KEYCODE_MENU' in drawer_src, 'AllAppsDrawer must open ChoiceMenu on Menu key'
assert 'setPositiveButton' not in drawer_src and 'setNeutralButton' not in drawer_src, \
    'AllAppsDrawer must keep 0.22.3 sleek pill footer instead of alert buttons'
assert 'host.navigator.managePackage(' in drawer_src, 'AllAppsDrawer must preserve long-press manage/uninstall/add-to-home flow'
entry_block = drawer_src[drawer_src.index('static final class Entry'):drawer_src.index('int dp(')]
assert 'Bitmap' not in entry_block, 'AllAppsDrawer.Entry must not hold per-entry Bitmap references'
cell_block = drawer_src[drawer_src.index('final class TileCellView'):]
assert 'BitmapShader' not in cell_block and 'shaderBitmap' not in cell_block, \
    'TileCellView must not retain strong BitmapShader/Bitmap copies per cell'
assert 'setClipToOutline(true)' in cell_block, 'TileCellView must use hardware rounded outline clipping'
assert 'ArtworkCache.get(' in drawer_src, 'AllAppsDrawer must reuse shared ArtworkCache'
assert 'DrawerFallbackCache' in drawer_src and 'AllAppsDrawerModel.lowMemoryFallbackCacheMaxBytes(' in drawer_src, \
    'AllAppsDrawer must bound low-memory fallback cache by byte cap min(4MB + visible*tileBytes, maxMemory/8)'
assert 'AllAppsDrawerModel.lowMemoryTileWidth(' in drawer_src and 'AllAppsDrawerModel.lowMemoryTileHeight(' in drawer_src, \
    'AllAppsDrawer must generate low-memory tiles at actual display size (~300x169)'
assert 'TileComposer.LEAN_WIDTH' not in drawer_src and 'TileComposer.LEAN_HEIGHT' not in drawer_src, \
    'AllAppsDrawer must not generate 512x288 LEAN tiles in low-memory mode'
assert 'getAllocationByteCount()' in fallback_src and 'ArtworkCache.EvictionListener' in fallback_src, \
    'DrawerFallbackCache must count bytes via getAllocationByteCount() and sync with ArtworkCache evictions'
assert 'if (ArtworkCache.retainsMemory())' in fallback_src, \
    'DrawerFallbackCache must not hold duplicate references when ArtworkCache retains memory'
assert 'entryRemoved(' in artwork_cache_src and 'EvictionListener' in artwork_cache_src, \
    'ArtworkCache must propagate evictions and clears to registered listeners'
assert 'AllAppsDrawerModel.isCellVisibleInViewport(' in drawer_src and 'AllAppsDrawerModel.canDispatchArtworkRequest(' in drawer_src, \
    'AllAppsDrawer must gate scrolling artwork requests to visible cells with bounded concurrency'
assert 'scrollView.setScrollListener(this::scheduleVisibleArtworkLoads)' in drawer_src, \
    'AllAppsDrawer must schedule visible artwork loads on scroll'
# Verify artworkKey is NEVER assigned inside background host.loader.execute lambdas
loader_block = drawer_src[drawer_src.index('host.loader.execute(() -> {', drawer_src.index('void requestArtworkIfNeeded(')):
                          drawer_src.index('private void rebuildGrid(')]
assert 'e.artworkKey =' not in loader_block, 'AllAppsDrawer must never write e.artworkKey on background loader thread'
scan_block = drawer_src[drawer_src.index('private void prepareEntryScanMetadata('):drawer_src.index('private int computeDisplayedTileWidthPx(')]
assert 'e.artworkKey =' not in scan_block, 'AllAppsDrawer initial background scan must not write e.artworkKey off main thread'
print('PASS all_apps_drawer_source_wiring')

checks_src = (ROOT / 'scripts/DrawerHomeChecks.java').read_text(encoding='utf-8')
assert 'drawer_has_five_columns' in checks_src and 'AllAppsDrawerModel.COLUMNS' in checks_src, \
    'DrawerHomeChecks must assert 5-column fullscreen drawer'
assert 'drawer_packages_unique' in checks_src and 'drawer_names_visible' in checks_src \
    and 'drawer_cells_focusable' in checks_src and 'drawer_right_navigation_points_to_next' in checks_src \
    and 'drawer_back_skips_loading_page' in checks_src, \
    'DrawerHomeChecks must retain and update all existing drawer assertions'
print('PASS drawer_home_checks_synchronized')
