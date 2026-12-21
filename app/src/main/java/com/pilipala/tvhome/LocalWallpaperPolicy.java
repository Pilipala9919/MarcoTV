// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure policy for local wallpaper directories: extension filtering, size bounds,
 * canonical root containment (anti-traversal / anti-symlink-escape), deterministic
 * sorting, and stable localdir unified IDs. Tested on host without Android.
 */
final class LocalWallpaperPolicy {
    static final String PREF_DIR_PATH = "local_wallpaper_dir";
    static final String UNIFIED_ID_PREFIX = "localdir:";
    static final int MAX_SCAN_ITEMS = 80;
    static final int MAX_BROWSE_ENTRIES = 300;

    static final class ScannedFile {
        final File file;
        final String title;
        final String unifiedId;
        final boolean video;
        final long size;
        final long lastModified;

        ScannedFile(File file, String title, String unifiedId, boolean video, long size, long lastModified) {
            this.file = file;
            this.title = title;
            this.unifiedId = unifiedId;
            this.video = video;
            this.size = size;
            this.lastModified = lastModified;
        }
    }

    private LocalWallpaperPolicy() {}

    static boolean isSafeFileName(String name) {
        if (name == null || name.isEmpty() || name.startsWith(".")) return false;
        return !name.contains("/") && !name.contains("\\") && !name.contains("..");
    }

    static boolean isImageFileName(String name) {
        if (!isSafeFileName(name)) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".png") || lower.endsWith(".webp");
    }

    static boolean isVideoFileName(String name) {
        if (!isSafeFileName(name)) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".mp4") || lower.endsWith(".webm");
    }

    static boolean isSupportedMediaFileName(String name) {
        return isImageFileName(name) || isVideoFileName(name);
    }

    static boolean validMediaSize(long bytes, boolean video) {
        long limit = video ? WallpaperCatalogPolicy.MAX_VIDEO_BYTES : WallpaperCatalogPolicy.MAX_WALLPAPER_BYTES;
        return bytes > 0L && bytes <= limit;
    }

    private static String normalizeCanonicalDir(String path) {
        if (path == null) return "";
        String p = path.trim();
        while (p.length() > 1 && (p.endsWith("/") || p.endsWith("\\"))) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    static boolean isPathWithinAllowedRoots(String canonicalPath, List<String> allowedCanonicalRoots) {
        if (canonicalPath == null || canonicalPath.isEmpty() || allowedCanonicalRoots == null || allowedCanonicalRoots.isEmpty()) {
            return false;
        }
        String normPath = normalizeCanonicalDir(canonicalPath);
        if (normPath.isEmpty()) return false;
        for (String rawRoot : allowedCanonicalRoots) {
            String root = normalizeCanonicalDir(rawRoot);
            if (root.isEmpty()) continue;
            if (normPath.equals(root)) return true;
            if (normPath.startsWith(root + File.separator)) return true;
            if (File.separatorChar != '/' && normPath.startsWith(root + "/")) return true;
        }
        return false;
    }

    static String unifiedIdForPath(String canonicalPath) {
        String input = canonicalPath == null ? "" : canonicalPath;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(UNIFIED_ID_PREFIX.length() + 16);
            sb.append(UNIFIED_ID_PREFIX);
            for (int i = 0; i < 8 && i < digest.length; i++) {
                sb.append(String.format(Locale.ROOT, "%02x", digest[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception ignored) {
            return UNIFIED_ID_PREFIX + Integer.toHexString(input.hashCode());
        }
    }

    static String cleanTitleFromFileName(String fileName, String fallback) {
        if (fileName == null) return fallback;
        String s = fileName.trim();
        int dot = s.lastIndexOf('.');
        if (dot > 0) {
            String ext = s.substring(dot).toLowerCase(Locale.ROOT);
            if (ext.equals(".jpg") || ext.equals(".jpeg") || ext.equals(".png") || ext.equals(".webp")
                    || ext.equals(".mp4") || ext.equals(".webm") || ext.equals(".mov") || ext.equals(".m4v")) {
                s = s.substring(0, dot).trim();
            }
        }
        s = s.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (s.length() > 28) s = s.substring(0, 28).trim();
        return s.isEmpty() ? fallback : s;
    }

    private static List<String> canonicalRoots(List<File> allowedRoots) {
        ArrayList<String> out = new ArrayList<>();
        if (allowedRoots == null) return out;
        for (File root : allowedRoots) {
            if (root == null) continue;
            try {
                out.add(root.getCanonicalPath());
            } catch (IOException ignored) {
            }
        }
        return out;
    }

    static boolean isDirectoryAllowed(File dir, List<File> allowedRoots) {
        if (dir == null || !dir.isDirectory()) return false;
        List<String> roots = canonicalRoots(allowedRoots);
        if (roots.isEmpty()) return false;
        try {
            return isPathWithinAllowedRoots(dir.getCanonicalPath(), roots);
        } catch (IOException ignored) {
            return false;
        }
    }

    static List<ScannedFile> scanDirectory(File dir, List<File> allowedRoots) {
        ArrayList<ScannedFile> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return out;
        List<String> roots = canonicalRoots(allowedRoots);
        if (roots.isEmpty()) return out;
        try {
            if (!isPathWithinAllowedRoots(dir.getCanonicalPath(), roots)) return out;
        } catch (IOException ignored) {
            return out;
        }
        File[] children = dir.listFiles();
        if (children == null || children.length == 0) return out;
        for (File f : children) {
            if (f == null || !f.isFile()) continue;
            String name = f.getName();
            if (!isSupportedMediaFileName(name)) continue;
            boolean video = isVideoFileName(name);
            long size = f.length();
            if (!validMediaSize(size, video)) continue;
            String canonical;
            try {
                canonical = f.getCanonicalPath();
            } catch (IOException ignored) {
                continue;
            }
            if (!isPathWithinAllowedRoots(canonical, roots)) continue;
            String title = cleanTitleFromFileName(name, video ? "本地动态壁纸" : "本地壁纸");
            out.add(new ScannedFile(f, title, unifiedIdForPath(canonical), video, size, f.lastModified()));
        }
        Collections.sort(out, (a, b) -> {
            int cmp = Long.compare(b.lastModified, a.lastModified);
            if (cmp != 0) return cmp;
            return a.file.getName().compareToIgnoreCase(b.file.getName());
        });
        if (out.size() > MAX_SCAN_ITEMS) {
            return new ArrayList<>(out.subList(0, MAX_SCAN_ITEMS));
        }
        return out;
    }

    static List<File> listBrowsableSubdirectories(File dir, List<File> allowedRoots) {
        ArrayList<File> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return out;
        List<String> roots = canonicalRoots(allowedRoots);
        if (roots.isEmpty()) return out;
        try {
            if (!isPathWithinAllowedRoots(dir.getCanonicalPath(), roots)) return out;
        } catch (IOException ignored) {
            return out;
        }
        File[] children = dir.listFiles();
        if (children == null) return out;
        for (File f : children) {
            if (f == null || !f.isDirectory() || !isSafeFileName(f.getName())) continue;
            try {
                if (!isPathWithinAllowedRoots(f.getCanonicalPath(), roots)) continue;
            } catch (IOException ignored) {
                continue;
            }
            out.add(f);
        }
        Collections.sort(out, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        if (out.size() > MAX_BROWSE_ENTRIES) {
            return new ArrayList<>(out.subList(0, MAX_BROWSE_ENTRIES));
        }
        return out;
    }
}
