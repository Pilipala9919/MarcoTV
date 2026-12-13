# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for V2 TilePalette, ArtworkCache disk layer, backup isolation, and Lite sync."""
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/tile-composer'
stub_dir = folder / 'stubs'
stub_dir.mkdir(parents=True, exist_ok=True)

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
    public LruCache(int maxSize) { this.maxSize = Math.max(1, maxSize); }
    protected int sizeOf(K key, V value) { return 1; }
    protected void entryRemoved(boolean evicted, K key, V oldValue, V newValue) {}
    public synchronized int size() { return size; }
    public synchronized int maxSize() { return maxSize; }
    public synchronized void resize(int maxSize) {
        this.maxSize = Math.max(1, maxSize);
        trimToSize(this.maxSize);
    }
    public synchronized V get(K key) { return map.get(key); }
    public synchronized V put(K key, V value) {
        int added = sizeOf(key, value);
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
import java.nio.charset.StandardCharsets;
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
    public boolean compress(CompressFormat fmt, int quality, OutputStream out) {
        try {
            out.write(("PNG:" + width + "x" + height).getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
''',
    'android/graphics/BitmapFactory.java': '''package android.graphics;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
public class BitmapFactory {
    public static class Options { public boolean inMutable; }
    public static Bitmap decodeFile(String path) {
        return decodeFile(path, null);
    }
    public static Bitmap decodeFile(String path, Options opts) {
        try {
            String raw = new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
            if (!raw.startsWith("PNG:")) return null;
            String[] dims = raw.substring(4).split("x");
            return new Bitmap(Integer.parseInt(dims[0]), Integer.parseInt(dims[1]));
        } catch (Exception e) {
            return null;
        }
    }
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
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/TilePalette.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/ArtworkCache.java',
    ROOT / 'scripts/TileComposerChecks.java',
]
classes = folder / 'classes'
classes.mkdir(parents=True, exist_ok=True)
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(classes), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(classes), 'com.pilipala.tvhome.TileComposerChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

# Verify source integration across full edition and Lite sync boundaries.
src = ROOT / 'app/src/main/java/com/pilipala/tvhome'
composer_src = (src / 'TileComposer.java').read_text(encoding='utf-8')
catalog_src = (src / 'AppCatalog.java').read_text(encoding='utf-8')
panel_src = (src / 'PersonalizationPanel.java').read_text(encoding='utf-8')
lite_src = (ROOT / 'lite/src/main/java/com/pilipala/tvhome/LiteActivity.java').read_text(encoding='utf-8')
build_lite_src = (ROOT / 'scripts/build_lite.py').read_text(encoding='utf-8')

assert 'RICH_WIDTH = 640' in composer_src and 'RICH_HEIGHT = 360' in composer_src, 'TileComposer must output 16:9 bitmap'
assert 'ICON_HEIGHT_RATIO = 0.52f' in composer_src, 'TileComposer icon must be 52% of card height'
assert 'ICON_CENTER_X_RATIO = 1f / 3f' in composer_src, 'TileComposer icon must sit at left 1/3'
assert 'DesignTokens.TEXT_TITLE' in composer_src, 'TileComposer must use Title typography token'
assert 'blurTexture(' in composer_src, 'TileComposer must overlay zoomed blurred icon texture'
assert 'composeAsync(' in catalog_src, 'AppCatalog must invoke TileComposer asynchronously'
assert 'auto_compose_tiles' in catalog_src and 'ArtworkStyle.card(icon, lean)' in catalog_src, 'AppCatalog must allow reverting to original style'
assert 'if (hasCustomCover)' in catalog_src, 'AppCatalog must skip TileComposer when custom cover is set'
assert '"自动生成磁贴"' in panel_src and '"auto_compose_tiles", true' in panel_src, 'Magic Desktop must expose auto_compose_tiles toggle defaulting true'
assert "'TilePalette.java'" in build_lite_src, 'build_lite.py SHARED must include TilePalette.java'
assert 'TilePalette.extractDominantColor(' in lite_src and 'TilePalette.gradientColors(' in lite_src, 'LiteActivity must use TilePalette dominant color + vertical gradient'
assert 'TileComposer' not in lite_src and 'blurTexture' not in lite_src, 'Lite must NOT pull in TileComposer or blur texture'
print('PASS tile_composer_and_lite_source_wiring')
