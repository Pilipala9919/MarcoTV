// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Memory-bounded artwork cache plus cacheDir disk layer for synthesized tiles.
 * On television boxes with little RAM the memory cache is turned off entirely: keeping decoded
 * artwork around costs more than decoding it again, so those devices trade CPU for usable memory.
 * Composed tile PNGs live under cacheDir/composed-tiles so BackupStore never archives them and
 * they can be regenerated at any time.
 */
final class ArtworkCache {
    interface EvictionListener {
        void onKeyEvicted(String key);
        void onPackageInvalidated(String packageName);
        void onCacheCleared();
    }

    static final String COMPOSED_DISK_FOLDER = "composed-tiles";
    private static final int RICH_BUDGET_MB = 28;
    private static final int LEAN_BUDGET_MB = 9;
    private static final long MAX_DISK_BYTES = 16L * 1024 * 1024;
    private static boolean evaluated;
    private static boolean retain = true;
    private static volatile File diskDir;
    private static final Object DISK_LOCK = new Object();
    private static final CopyOnWriteArraySet<EvictionListener> EVICTION_LISTENERS = new CopyOnWriteArraySet<>();
    private static final LruCache<String, Bitmap> ENTRIES = new LruCache<String, Bitmap>(RICH_BUDGET_MB * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getAllocationByteCount());
        }

        @Override protected void entryRemoved(boolean evicted, String key, Bitmap oldValue, Bitmap newValue) {
            if (evicted && newValue == null && key != null) {
                notifyKeyEvicted(key);
            }
        }
    };

    private ArtworkCache() { }

    static void addEvictionListener(EvictionListener listener) {
        if (listener != null) EVICTION_LISTENERS.add(listener);
    }

    static void removeEvictionListener(EvictionListener listener) {
        if (listener != null) EVICTION_LISTENERS.remove(listener);
    }

    private static void notifyKeyEvicted(String key) {
        for (EvictionListener listener : EVICTION_LISTENERS) {
            listener.onKeyEvicted(key);
        }
    }

    private static void notifyPackageInvalidated(String packageName) {
        for (EvictionListener listener : EVICTION_LISTENERS) {
            listener.onPackageInvalidated(packageName);
        }
    }

    private static void notifyCacheCleared() {
        for (EvictionListener listener : EVICTION_LISTENERS) {
            listener.onCacheCleared();
        }
    }

    static void configure(Context context) {
        long maxHeap = Runtime.getRuntime().maxMemory();
        long totalMem = 0L;
        boolean lowRam = false;
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null) {
            lowRam = manager.isLowRamDevice();
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            totalMem = info.totalMem;
        }
        configure(totalMem, maxHeap, lowRam, context.getCacheDir());
    }

    static void configure(long totalMemBytes, long maxHeapBytes, boolean lowRamDevice, File cacheDir) {
        boolean severe = isSevereLowMemory(totalMemBytes, maxHeapBytes, lowRamDevice);
        boolean leanDevice = isLeanMemory(totalMemBytes, maxHeapBytes, lowRamDevice);
        retain = !severe;
        if (severe) {
            ENTRIES.evictAll();
            notifyCacheCleared();
        }
        ENTRIES.resize((severe ? 1 : leanDevice ? LEAN_BUDGET_MB : RICH_BUDGET_MB) * 1024 * 1024);
        if (cacheDir != null) diskDir = new File(cacheDir, COMPOSED_DISK_FOLDER);
        evaluated = true;
    }

    static void configureDiskDir(File dir) {
        diskDir = dir;
    }

    static File diskDir() {
        return diskDir;
    }

    /**
     * Deterministic cache filename for composed tiles. Starts with "tile-" and ends with ".png"
     * so it can never collide with SettingsCatalog.imageName() backup allowlist entries.
     */
    static String diskFileName(String packageName, String key) {
        return "tile-" + sha256Prefix(packageName == null ? "" : packageName, 12)
                + "-" + sha256Prefix(key == null ? "" : key, 16) + ".png";
    }

    static Bitmap getDisk(String packageName, String key) {
        File dir = diskDir;
        if (dir == null || key == null) return null;
        File file = new File(dir, diskFileName(packageName, key));
        if (!file.isFile()) return null;
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inMutable = true;
            Bitmap decoded = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
            if (decoded != null) {
                decoded.setHasMipMap(true);
                decoded.setHasAlpha(false);
                file.setLastModified(System.currentTimeMillis());
                return decoded;
            }
            file.delete();
        } catch (Exception | OutOfMemoryError ignored) {
            file.delete();
        }
        return null;
    }

    static void putDisk(String packageName, String key, Bitmap value) {
        File dir = diskDir;
        if (dir == null || key == null || value == null || value.isRecycled()) return;
        synchronized (DISK_LOCK) {
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            File target = new File(dir, diskFileName(packageName, key));
            File temp = new File(dir, target.getName() + "." + Thread.currentThread().getId() + ".tmp");
            boolean written = false;
            try (FileOutputStream out = new FileOutputStream(temp)) {
                written = value.compress(Bitmap.CompressFormat.PNG, 100, out);
                out.flush();
            } catch (Exception ignored) {
                written = false;
            }
            if (written) {
                if (!temp.renameTo(target)) {
                    target.delete();
                    if (!temp.renameTo(target)) temp.delete();
                }
                pruneDiskLocked(dir);
            } else {
                temp.delete();
            }
        }
    }

    static int sweepStaleTemps(long graceMs) {
        File dir = diskDir;
        if (dir == null || !dir.isDirectory()) return 0;
        long cutoff = System.currentTimeMillis() - Math.max(0L, graceMs);
        int deleted = 0;
        synchronized (DISK_LOCK) {
            File[] files = dir.listFiles();
            if (files == null) return 0;
            for (File f : files) {
                if (f.isFile() && f.getName().endsWith(".tmp") && f.lastModified() <= cutoff) {
                    if (f.delete()) deleted++;
                }
            }
        }
        return deleted;
    }

    static void clearDisk() {
        File dir = diskDir;
        if (dir == null || !dir.isDirectory()) return;
        synchronized (DISK_LOCK) {
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                String n = f.getName();
                if (f.isFile() && ((n.startsWith("tile-") && n.endsWith(".png")) || n.endsWith(".tmp"))) {
                    f.delete();
                }
            }
        }
    }

    private static void pruneDiskLocked(File dir) {
        File[] files = dir.listFiles((d, name) -> name.startsWith("tile-") && name.endsWith(".png"));
        if (files == null || files.length == 0) return;
        long total = 0;
        for (File f : files) total += f.length();
        if (total <= MAX_DISK_BYTES) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : files) {
            if (total <= MAX_DISK_BYTES) break;
            long len = f.length();
            if (f.delete()) total -= len;
        }
    }

    private static String sha256Prefix(String text, int hexChars) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hexChars);
            for (int i = 0; i < digest.length && sb.length() < hexChars; i++) {
                sb.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xFF));
            }
            return sb.length() > hexChars ? sb.substring(0, hexChars) : sb.toString();
        } catch (Exception e) {
            String fallback = Integer.toHexString(text.hashCode());
            return fallback.length() > hexChars ? fallback.substring(0, hexChars) : fallback;
        }
    }

    static boolean retainsMemory() {
        return !evaluated || retain;
    }

    static int currentMemoryBytes() {
        return ENTRIES.size();
    }

    static Bitmap get(String key) {
        return key == null ? null : ENTRIES.get(key);
    }

    static void put(String key, Bitmap value) {
        if (key == null || value == null || value.isRecycled()) return;
        if (evaluated && !retain) return;
        ENTRIES.put(key, value);
    }

    static void clear() {
        ENTRIES.evictAll();
        notifyCacheCleared();
    }

    static void remove(String key) {
        if (key != null) {
            ENTRIES.remove(key);
            if (key.startsWith("cover:")) {
                String prefix = key + ":";
                for (String existing : ENTRIES.snapshot().keySet()) {
                    if (existing.startsWith(prefix)) ENTRIES.remove(existing);
                }
            }
            notifyKeyEvicted(key);
        }
    }

    static void invalidatePackage(String packageName) {
        if (packageName == null) return;
        String prefix = "pkg:" + packageName + ":";
        for (String key : ENTRIES.snapshot().keySet()) if (key.startsWith(prefix)) ENTRIES.remove(key);
        notifyPackageInvalidated(packageName);
        File dir = diskDir;
        if (dir != null && dir.isDirectory()) {
            String filePrefix = "tile-" + sha256Prefix(packageName, 12) + "-";
            synchronized (DISK_LOCK) {
                File[] files = dir.listFiles((d, name) -> name.startsWith(filePrefix) && name.endsWith(".png"));
                if (files != null) for (File f : files) f.delete();
            }
        }
    }

    /** True when memory is so constrained (<=1 GB RAM or <=48 MB heap) that caching decoded bitmaps risks OOM. */
    static boolean isSevereLowMemory(long totalMemBytes, long maxHeapBytes, boolean lowRamDevice) {
        if (maxHeapBytes > 0L && maxHeapBytes <= 48L * 1024 * 1024) return true;
        if (totalMemBytes > 0L && totalMemBytes <= 1024L * 1024 * 1024) return true;
        return lowRamDevice && maxHeapBytes > 0L && maxHeapBytes <= 64L * 1024 * 1024;
    }

    /** True when the device should use a reduced artwork cache budget. */
    static boolean isLeanMemory(long totalMemBytes, long maxHeapBytes, boolean lowRamDevice) {
        if (lowRamDevice) return true;
        if (totalMemBytes > 0L && totalMemBytes <= 2L * 1024 * 1024 * 1024) return true;
        return maxHeapBytes > 0L && maxHeapBytes <= 64L * 1024 * 1024;
    }

    /** True when the device should use a reduced artwork cache budget. */
    static boolean lean(Context context) {
        long totalMem = 0L;
        boolean lowRam = false;
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null) {
            lowRam = manager.isLowRamDevice();
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            totalMem = info.totalMem;
        }
        return isLeanMemory(totalMem, Runtime.getRuntime().maxMemory(), lowRam);
    }
}
