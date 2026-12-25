// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Unified disk-cache budget governor and stale temporary-file cleaner (P1 Storage Governance).
 *
 * <p>Design principles (adapted from bounded disk-LRU & atomic-staging patterns):
 * <ul>
 *   <li>Reconstructible online wallpaper caches ({@code filesDir/online-wallpapers}) are bounded
 *       by a tier-aware byte budget ({@link #BUDGET_STANDARD_BYTES} = 512 MiB on standard TVs,
 *       {@link #BUDGET_LEAN_BYTES} = 256 MiB on Smooth-tier / low-RAM / tight-storage TVs) and
 *       evicted oldest-unused-first ({@code lastModified} ascending).</li>
 *   <li>Protected files are NEVER evicted: {@code catalog.json}, in-flight {@code .part} files
 *       younger than the stale grace window, and every file belonging to the currently active
 *       online wallpaper ({@code online:<id>} -> {@code <id>.*}, {@code poster-<id>.jpg},
 *       {@code thumb-<id>.jpg}). User-imported wallpapers ({@code filesDir/wallpapers}) and
 *       received user files ({@code PhoneInbox}) are never touched.</li>
 *   <li>Interrupted staging artifacts ({@code phone-*.part}, {@code *.tmp}, {@code *.part},
 *       {@code wallpaper-online-*.img}) older than {@link #STALE_TEMP_GRACE_MS} are swept
 *       asynchronously after cold-start first frame.</li>
 * </ul>
 */
final class StorageBudgetPolicy {
    static final long BUDGET_STANDARD_BYTES = 512L * 1024L * 1024L;
    static final long BUDGET_LEAN_BYTES = 256L * 1024L * 1024L;
    static final long LOW_FREE_SPACE_THRESHOLD_BYTES = 1024L * 1024L * 1024L;
    static final long STALE_TEMP_GRACE_MS = 10L * 60L * 1000L;

    static final class SweepReport {
        final long budgetBytes;
        final long onlineBytesBefore;
        final long onlineBytesAfter;
        final int evictedCacheFiles;
        final int deletedStaleTemps;
        final long reclaimedBytes;

        SweepReport(long budgetBytes, long onlineBytesBefore, long onlineBytesAfter,
                    int evictedCacheFiles, int deletedStaleTemps, long reclaimedBytes) {
            this.budgetBytes = budgetBytes;
            this.onlineBytesBefore = onlineBytesBefore;
            this.onlineBytesAfter = onlineBytesAfter;
            this.evictedCacheFiles = evictedCacheFiles;
            this.deletedStaleTemps = deletedStaleTemps;
            this.reclaimedBytes = reclaimedBytes;
        }
    }

    private StorageBudgetPolicy() {}

    /**
     * Resolves the reconstructible online-wallpaper cache budget in bytes.
     * Pass {@code usableSpaceBytes < 0} when free disk space is unknown; {@code 0L} (full disk)
     * strictly selects {@link #BUDGET_LEAN_BYTES}.
     */
    static long resolveOnlineCacheBudgetBytes(int effectivePerformanceTier, boolean leanMemory,
                                              long usableSpaceBytes) {
        if (effectivePerformanceTier >= PerformanceTier.TIER_SMOOTH || leanMemory) {
            return BUDGET_LEAN_BYTES;
        }
        if (usableSpaceBytes >= 0L && usableSpaceBytes < LOW_FREE_SPACE_THRESHOLD_BYTES) {
            return BUDGET_LEAN_BYTES;
        }
        return BUDGET_STANDARD_BYTES;
    }

    /**
     * Extracts the online item id when {@code activeWallpaperId} has the form {@code "online:<id>"}.
     */
    static String activeOnlineItemId(String activeWallpaperId) {
        if (activeWallpaperId == null || !activeWallpaperId.startsWith("online:")) {
            return "";
        }
        return activeWallpaperId.substring("online:".length()).trim();
    }

    /**
     * Returns true if a file inside {@code online-wallpapers/} must never be evicted by LRU.
     */
    static boolean isProtectedOnlineFile(String fileName, String activeOnlineId) {
        if (activeOnlineId == null || activeOnlineId.isEmpty()) {
            return isProtectedOnlineFile(fileName, Collections.<String>emptySet());
        }
        return isProtectedOnlineFile(fileName, Collections.singleton(activeOnlineId));
    }

    static boolean isProtectedOnlineFile(String fileName, Set<String> protectedOnlineIds) {
        if (fileName == null || fileName.isEmpty()) return true;
        if ("catalog.json".equals(fileName) || fileName.startsWith("catalog.json")) return true;
        if (fileName.endsWith(".part") || fileName.endsWith(".tmp")) return true;
        if (protectedOnlineIds == null || protectedOnlineIds.isEmpty()) return false;
        for (String id : protectedOnlineIds) {
            if (id == null || id.isEmpty()) continue;
            if (fileName.equals("poster-" + id + ".jpg") || fileName.equals("thumb-" + id + ".jpg")) {
                return true;
            }
            int dot = fileName.lastIndexOf('.');
            String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
            if (id.equals(stem)) return true;
        }
        return false;
    }

    /**
     * Returns true if a file is an orphaned temporary/staging artifact eligible for startup cleanup.
     */
    static boolean isStaleTempFileName(String dirRole, String fileName) {
        if (fileName == null || fileName.isEmpty()) return false;
        String lower = fileName.toLowerCase(Locale.ROOT);
        if ("files".equals(dirRole)) {
            if ("bing-daily.jpg.part".equals(lower) || lower.endsWith(".tmp")) return true;
            return lower.endsWith(".img") && (lower.startsWith("wallpaper-online-")
                    || lower.startsWith("wallpaper-localimg-")
                    || lower.startsWith("wallpaper-localvid-")
                    || lower.startsWith("wallpaper-lib-")
                    || lower.startsWith("bing-apply-")
                    || lower.startsWith("bing-pub-"));
        }
        if ("cache".equals(dirRole)) {
            return (lower.startsWith("phone-") && (lower.endsWith(".part") || lower.endsWith(".zip")))
                    || lower.startsWith("local-import-")
                    || lower.startsWith("saf-wall-")
                    || lower.endsWith(".tmp")
                    || lower.endsWith(".part");
        }
        if ("online".equals(dirRole) || "tiles".equals(dirRole)) {
            return lower.endsWith(".part") || lower.endsWith(".tmp");
        }
        return false;
    }

    static void touchFile(File file, long nowMs) {
        if (file != null && file.isFile()) {
            // Best-effort LRU timestamp refresh on read/apply
            file.setLastModified(Math.max(1L, nowMs));
        }
    }

    /**
     * Sweeps stale temporary staging files across app directories and enforces the LRU byte budget
     * on {@code onlineWallpapersDir}. Safe to call on a background worker thread.
     */
    static SweepReport sweep(File filesDir, File cacheDir, File onlineWallpapersDir,
                             File composedTilesDir, String activeWallpaperId,
                             long budgetBytes, long nowMs, long staleGraceMs) {
        return sweep(filesDir, cacheDir, onlineWallpapersDir, composedTilesDir,
                activeWallpaperId, Collections.<String>emptySet(), budgetBytes, nowMs, staleGraceMs);
    }

    static SweepReport sweep(File filesDir, File cacheDir, File onlineWallpapersDir,
                             File composedTilesDir, String activeWallpaperId,
                             Set<String> extraProtectedOnlineIds,
                             long budgetBytes, long nowMs, long staleGraceMs) {
        long effectiveBudget = Math.max(16L * 1024L * 1024L, budgetBytes);
        long cutoffMs = nowMs - Math.max(0L, staleGraceMs);
        int deletedTemps = 0;
        long reclaimed = 0L;

        Object[][] tempTargets = new Object[][]{
                {"files", filesDir},
                {"cache", cacheDir},
                {"cache", cacheDir == null ? null : new File(cacheDir, "phone-transfer")},
                {"online", onlineWallpapersDir},
                {"tiles", composedTilesDir}
        };
        Set<String> visitedDirs = new HashSet<>();
        for (Object[] pair : tempTargets) {
            String role = (String) pair[0];
            File dir = (File) pair[1];
            if (dir == null || !dir.isDirectory()) continue;
            if (!visitedDirs.add(role + ":" + dir.getAbsolutePath())) continue;
            File[] list = dir.listFiles();
            if (list == null) continue;
            for (File f : list) {
                if (!f.isFile()) continue;
                if (!isStaleTempFileName(role, f.getName())) continue;
                if (f.lastModified() <= cutoffMs) {
                    long len = f.length();
                    if (f.delete()) {
                        deletedTemps++;
                        reclaimed += len;
                    }
                }
            }
        }

        long onlineBefore = 0L;
        long onlineAfter = 0L;
        int evictedCount = 0;
        if (onlineWallpapersDir != null && onlineWallpapersDir.isDirectory()) {
            Set<String> protectedIds = new HashSet<>();
            String activeOnlineId = activeOnlineItemId(activeWallpaperId);
            if (!activeOnlineId.isEmpty()) protectedIds.add(activeOnlineId);
            if (extraProtectedOnlineIds != null) {
                for (String id : extraProtectedOnlineIds) {
                    if (id != null && !id.trim().isEmpty()) protectedIds.add(id.trim());
                }
            }
            File[] all = onlineWallpapersDir.listFiles();
            if (all != null) {
                List<File> evictable = new ArrayList<>();
                for (File f : all) {
                    if (!f.isFile()) continue;
                    String name = f.getName();
                    if (name.endsWith(".part") || name.endsWith(".tmp") || "catalog.json".equals(name)) {
                        continue;
                    }
                    long len = f.length();
                    onlineBefore += len;
                    if (!isProtectedOnlineFile(name, protectedIds)) {
                        evictable.add(f);
                    }
                }
                onlineAfter = onlineBefore;
                if (onlineAfter > effectiveBudget && !evictable.isEmpty()) {
                    Collections.sort(evictable, (a, b) -> {
                        int cmp = Long.compare(a.lastModified(), b.lastModified());
                        return cmp != 0 ? cmp : a.getName().compareTo(b.getName());
                    });
                    for (File candidate : evictable) {
                        if (onlineAfter <= effectiveBudget) break;
                        long len = candidate.length();
                        if (candidate.delete()) {
                            onlineAfter -= len;
                            reclaimed += len;
                            evictedCount++;
                        }
                    }
                }
            }
        }

        return new SweepReport(effectiveBudget, onlineBefore, onlineAfter,
                evictedCount, deletedTemps, reclaimed);
    }
}
