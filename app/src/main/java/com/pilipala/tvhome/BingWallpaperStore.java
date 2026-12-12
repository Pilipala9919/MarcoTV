// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.TimeZone;

/**
 * Fetches and caches Bing Daily Wallpaper strictly over HTTPS, at most once per calendar day.
 * Any network, redirect, JSON, or image decode failure leaves the previous cached wallpaper intact.
 */
final class BingWallpaperStore {
    static final class RefreshResult {
        final boolean fetched;
        final boolean skippedDailyLimit;
        final boolean updated;
        final String title;
        final String error;

        RefreshResult(boolean fetched, boolean skippedDailyLimit, boolean updated, String title, String error) {
            this.fetched = fetched;
            this.skippedDailyLimit = skippedDailyLimit;
            this.updated = updated;
            this.title = title == null ? BingWallpaperPolicy.DISPLAY_TITLE : title;
            this.error = error;
        }
    }

    private final Context context;

    BingWallpaperStore(Context context) {
        this.context = context.getApplicationContext();
    }

    SharedPreferences statePrefs() {
        return context.getSharedPreferences(BingWallpaperPolicy.STATE_PREFS, Context.MODE_PRIVATE);
    }

    File imageFile() {
        return new File(context.getFilesDir(), "bing-daily.jpg");
    }

    boolean hasCachedImage() {
        File f = imageFile();
        return f.isFile() && f.length() > 0;
    }

    String cachedTitle() {
        String title = statePrefs().getString(BingWallpaperPolicy.KEY_LAST_TITLE, "");
        return (title == null || title.isEmpty()) ? BingWallpaperPolicy.DISPLAY_TITLE : title;
    }

    String cachedDay() {
        return statePrefs().getString(BingWallpaperPolicy.KEY_LAST_IMAGE_DAY, "");
    }

    boolean canFetchToday() {
        String today = BingWallpaperPolicy.dayKey(System.currentTimeMillis(), TimeZone.getDefault());
        return BingWallpaperPolicy.shouldFetchToday(
                statePrefs().getString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, ""), today);
    }

    /** Applies existing cached Bing image if present without disturbing previous wallpaper on cold start. */
    boolean selectAsActive(MainActivity host) {
        SharedPreferences.Editor ed = host.preferences.edit()
                .putString("wallpaper_id", BingWallpaperPolicy.UNIFIED_ID)
                .putString("wallpaper_label", BingWallpaperPolicy.DISPLAY_TITLE)
                .putString("wallpaper_video", "");
        File cached = imageFile();
        boolean appliedCached = false;
        if (cached.isFile() && cached.length() > 0) {
            try {
                File staged = File.createTempFile("bing-apply-", ".img", host.getFilesDir());
                try {
                    copyFile(cached, staged);
                    File published = WallpaperFile.publish(staged, host.getFilesDir());
                    ed.putString("wallpaper", Uri.fromFile(published).toString());
                    appliedCached = true;
                } catch (IOException error) {
                    staged.delete();
                }
            } catch (IOException ignored) {}
        }
        ed.apply();
        if (appliedCached) {
            host.handler.post(host::loadWallpaper);
        }
        return appliedCached;
    }

    boolean isNetworkAvailable() {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            NetworkInfo active = cm.getActiveNetworkInfo();
            return active != null && active.isConnected();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    /**
     * Refreshes Bing Daily Wallpaper over HTTPS at most once per calendar day.
     * Counts today's attempt ONLY when network is available and the HTTPS request is actually dispatched.
     * On any failure, preserves the previous cached image and active wallpaper untouched.
     */
    RefreshResult refreshIfDue(MainActivity host) {
        SharedPreferences state = statePrefs();
        String today = BingWallpaperPolicy.dayKey(System.currentTimeMillis(), TimeZone.getDefault());
        if (!BingWallpaperPolicy.shouldFetchToday(state.getString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, ""), today)) {
            return new RefreshResult(false, true, false, cachedTitle(), null);
        }
        final boolean networkAvailable = isNetworkAvailable();
        if (!networkAvailable) {
            return new RefreshResult(false, false, false, cachedTitle(), "网络未连接");
        }
        final boolean[] attemptRecorded = {false};
        Runnable recordOnDispatch = () -> {
            if (!attemptRecorded[0] && BingWallpaperPolicy.shouldRecordDailyAttempt(networkAvailable, true)) {
                attemptRecorded[0] = true;
                state.edit().putString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, today).apply();
            }
        };

        File part = new File(context.getFilesDir(), "bing-daily.jpg.part");
        try {
            byte[] jsonBytes = downloadHttpsBytes(BingWallpaperPolicy.API_URL, BingWallpaperPolicy.MAX_JSON_BYTES, recordOnDispatch);
            BingWallpaperPolicy.Entry entry = BingWallpaperPolicy.parseArchiveJson(
                    new String(jsonBytes, StandardCharsets.UTF_8));
            downloadHttpsToFile(entry.imageUrl, part, BingWallpaperPolicy.MAX_IMAGE_BYTES);

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(part.getPath(), bounds);
            if (!WallpaperCatalogPolicy.validDimensions(bounds.outWidth, bounds.outHeight)) {
                throw new IOException("Invalid Bing wallpaper dimensions");
            }

            // Atomically replace local Bing cache only after full download & dimension verification.
            File target = imageFile();
            if (!part.renameTo(target)) {
                copyFile(part, target);
                part.delete();
            }

            state.edit()
                    .putString(BingWallpaperPolicy.KEY_LAST_IMAGE_DAY, today)
                    .putString(BingWallpaperPolicy.KEY_LAST_TITLE, entry.title)
                    .putString(BingWallpaperPolicy.KEY_LAST_COPYRIGHT, entry.copyright)
                    .apply();

            if (host != null && BingWallpaperPolicy.UNIFIED_ID.equals(host.preferences.getString("wallpaper_id", ""))) {
                File staged = File.createTempFile("bing-pub-", ".img", host.getFilesDir());
                try {
                    copyFile(target, staged);
                    File published = WallpaperFile.publish(staged, host.getFilesDir());
                    host.preferences.edit()
                            .putString("wallpaper", Uri.fromFile(published).toString())
                            .putString("wallpaper_video", "")
                            .putString("wallpaper_label", BingWallpaperPolicy.DISPLAY_TITLE)
                            .apply();
                } catch (IOException error) {
                    staged.delete();
                    throw error;
                }
            }
            return new RefreshResult(true, false, true, entry.title, null);
        } catch (Exception error) {
            part.delete();
            Diagnostics.event("BING_WALLPAPER_FETCH_FAILED");
            return new RefreshResult(attemptRecorded[0], false, false, cachedTitle(), error.getMessage());
        }
    }

    Bitmap loadThumb() {
        File f = imageFile();
        return f.isFile() ? WallpaperLibrary.loadFileThumb(f) : null;
    }

    private static byte[] downloadHttpsBytes(String startUrl, int maxBytes, Runnable onRequestDispatched) throws IOException {
        HttpURLConnection conn = openValidatedHttps(startUrl, onRequestDispatched);
        try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) >= 0) {
                total += n;
                if (total > maxBytes) throw new IOException("Bing response too large");
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private static void downloadHttpsToFile(String startUrl, File part, long maxBytes) throws IOException {
        HttpURLConnection conn = openValidatedHttps(startUrl, null);
        try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[16384];
            long total = 0L;
            int n;
            while ((n = in.read(buf)) >= 0) {
                total += n;
                if (total > maxBytes) throw new IOException("Bing image too large");
                out.write(buf, 0, n);
            }
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openValidatedHttps(String startUrl, Runnable onRequestDispatched) throws IOException {
        String current = startUrl;
        for (int hops = 0; hops <= BingWallpaperPolicy.MAX_REDIRECTS; hops++) {
            if (!BingWallpaperPolicy.isAllowedHttpsUrl(current)) {
                throw new IOException("Blocked non-HTTPS or untrusted Bing URL");
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", BingWallpaperPolicy.USER_AGENT);
            conn.connect();
            if (onRequestDispatched != null) {
                onRequestDispatched.run();
                onRequestDispatched = null;
            }
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.isEmpty()) throw new IOException("Empty redirect");
                current = location.startsWith("/") ? BingWallpaperPolicy.resolveImageUrl(location) : location;
                continue;
            }
            if (code != 200) {
                conn.disconnect();
                throw new IOException("HTTP " + code);
            }
            return conn;
        }
        throw new IOException("Too many Bing redirects");
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        }
    }
}
