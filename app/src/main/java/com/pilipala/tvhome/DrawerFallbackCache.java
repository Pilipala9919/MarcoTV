// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.Bitmap;
import android.util.LruCache;

/**
 * Byte-bounded low-memory fallback bitmap cache for {@link AllAppsDrawer}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Counts memory by real allocation bytes ({@link Bitmap#getAllocationByteCount()}).</li>
 *   <li>Only retains entries locally when {@link ArtworkCache#retainsMemory()} is {@code false};
 *       when {@link ArtworkCache} is active, entries live solely in {@link ArtworkCache} so
 *       evicted bitmaps are never kept pinned in a second fallback cache.</li>
 *   <li>Subscribes to {@link ArtworkCache.EvictionListener} while active so any eviction, removal,
 *       package invalidation, or global clear immediately purges matching fallback entries.</li>
 * </ul>
 */
final class DrawerFallbackCache implements ArtworkCache.EvictionListener {
    private final Object lock = new Object();
    private LruCache<String, Bitmap> cache;
    private int maxBytes;
    private boolean listening;

    DrawerFallbackCache(int initialMaxBytes) {
        this.maxBytes = Math.max(1, initialMaxBytes);
    }

    int maxBytes() {
        synchronized (lock) {
            return maxBytes;
        }
    }

    int currentBytes() {
        synchronized (lock) {
            return cache == null ? 0 : cache.size();
        }
    }

    void resize(int newMaxBytes) {
        int clamped = Math.max(1, newMaxBytes);
        boolean unregister = false;
        synchronized (lock) {
            maxBytes = clamped;
            if (ArtworkCache.retainsMemory()) {
                if (cache != null) {
                    cache.evictAll();
                    cache = null;
                }
                if (listening) {
                    listening = false;
                    unregister = true;
                }
            } else if (cache != null) {
                cache.resize(clamped);
            }
        }
        if (unregister) {
            ArtworkCache.removeEvictionListener(this);
        }
    }

    Bitmap get(String key) {
        if (key == null) return null;
        Bitmap shared = ArtworkCache.get(key);
        if (shared != null && !shared.isRecycled()) return shared;
        if (ArtworkCache.retainsMemory()) return null;
        synchronized (lock) {
            if (cache != null) {
                Bitmap local = cache.get(key);
                if (local != null && !local.isRecycled()) return local;
            }
        }
        return null;
    }

    void put(String key, Bitmap bmp) {
        if (key == null || bmp == null || bmp.isRecycled()) return;
        ArtworkCache.put(key, bmp);
        if (ArtworkCache.retainsMemory()) {
            clear();
            return;
        }
        int entryBytes = Math.max(1, bmp.getAllocationByteCount());
        boolean register = false;
        synchronized (lock) {
            if (entryBytes > maxBytes) {
                if (cache != null) cache.remove(key);
                return;
            }
            if (cache == null) {
                cache = new LruCache<String, Bitmap>(maxBytes) {
                    @Override protected int sizeOf(String k, Bitmap value) {
                        return Math.max(1, value.getAllocationByteCount());
                    }
                };
            }
            if (!listening) {
                listening = true;
                register = true;
            }
            cache.put(key, bmp);
        }
        if (register) {
            ArtworkCache.addEvictionListener(this);
        }
    }

    void remove(String key) {
        if (key == null) return;
        synchronized (lock) {
            if (cache != null) cache.remove(key);
        }
    }

    void clear() {
        boolean unregister = false;
        synchronized (lock) {
            if (cache != null) {
                cache.evictAll();
                cache = null;
            }
            if (listening) {
                listening = false;
                unregister = true;
            }
        }
        if (unregister) {
            ArtworkCache.removeEvictionListener(this);
        }
    }

    @Override public void onKeyEvicted(String key) {
        if (key == null) return;
        synchronized (lock) {
            if (cache == null) return;
            cache.remove(key);
            if (key.startsWith("cover:")) {
                String prefix = key + ":";
                for (String existing : cache.snapshot().keySet()) {
                    if (existing.startsWith(prefix)) cache.remove(existing);
                }
            }
        }
    }

    @Override public void onPackageInvalidated(String packageName) {
        if (packageName == null) return;
        String pkgPrefix = "pkg:" + packageName + ":";
        String coverExact = "cover:" + packageName;
        String coverPrefix = coverExact + ":";
        synchronized (lock) {
            if (cache == null) return;
            for (String key : cache.snapshot().keySet()) {
                if (key.startsWith(pkgPrefix) || key.equals(coverExact) || key.startsWith(coverPrefix)) {
                    cache.remove(key);
                }
            }
        }
    }

    @Override public void onCacheCleared() {
        synchronized (lock) {
            if (cache != null) cache.evictAll();
        }
    }
}
