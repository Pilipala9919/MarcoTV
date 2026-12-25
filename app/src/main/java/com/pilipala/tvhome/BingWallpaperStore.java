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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/**
 * Fetches and caches Bing Daily Wallpaper strictly over HTTPS on its own dedicated background thread:
 * at most one in-flight request at a time, up to 3 attempts per calendar day, and 5/15/60 minute
 * backoff on consecutive failures. Any failure leaves the previous cached wallpaper intact.
 */
final class BingWallpaperStore {
    interface RefreshCallback {
        void onFinished(RefreshResult result);
    }

    static final class RefreshResult {
        final boolean fetched;
        final boolean skippedDailyLimit;
        final boolean skippedBackoff;
        final boolean skippedInFlight;
        final boolean updated;
        final String title;
        final String error;

        RefreshResult(boolean fetched, boolean skippedDailyLimit, boolean skippedBackoff,
                      boolean skippedInFlight, boolean updated, String title, String error) {
            this.fetched = fetched;
            this.skippedDailyLimit = skippedDailyLimit;
            this.skippedBackoff = skippedBackoff;
            this.skippedInFlight = skippedInFlight;
            this.updated = updated;
            this.title = title == null ? BingWallpaperPolicy.DISPLAY_TITLE : title;
            this.error = error;
        }
    }

    private final Context context;
    private final BingWallpaperPolicy.SingleFlightGate inFlight = new BingWallpaperPolicy.SingleFlightGate();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Marco-bing");
        t.setDaemon(true);
        return t;
    });

    BingWallpaperStore(Context context) {
        this.context = context.getApplicationContext();
    }

    void shutdown() {
        executor.shutdownNow();
    }

    boolean isRequestInFlight() {
        return inFlight.isRunning();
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
        SharedPreferences state = statePrefs();
        String today = BingWallpaperPolicy.dayKey(System.currentTimeMillis(), TimeZone.getDefault());
        return BingWallpaperPolicy.shouldFetchToday(
                state.getString(BingWallpaperPolicy.KEY_LAST_IMAGE_DAY, ""),
                state.getString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, ""),
                state.getInt(BingWallpaperPolicy.KEY_DAILY_ATTEMPTS, 0),
                today);
    }

    boolean isInBackoff() {
        SharedPreferences state = statePrefs();
        long now = System.currentTimeMillis();
        String today = BingWallpaperPolicy.dayKey(now, TimeZone.getDefault());
        String lastAttemptDay = state.getString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, "");
        long nextRetryAt = state.getLong(BingWallpaperPolicy.KEY_NEXT_RETRY_AT, 0L);
        return BingWallpaperPolicy.isInBackoff(lastAttemptDay, today, now, nextRetryAt);
    }

    boolean canFetchNow() {
        if (inFlight.isRunning()) return false;
        SharedPreferences state = statePrefs();
        long now = System.currentTimeMillis();
        String today = BingWallpaperPolicy.dayKey(now, TimeZone.getDefault());
        return BingWallpaperPolicy.canFetchNow(
                state.getString(BingWallpaperPolicy.KEY_LAST_IMAGE_DAY, ""),
                state.getString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, ""),
                state.getInt(BingWallpaperPolicy.KEY_DAILY_ATTEMPTS, 0),
                state.getLong(BingWallpaperPolicy.KEY_NEXT_RETRY_AT, 0L),
                today,
                now);
    }

    /** Schedules a single-flight Bing refresh on the dedicated Marco-bing thread (never using MainActivity.loader). */
    boolean refreshAsync(MainActivity host, RefreshCallback callback) {
        if (inFlight.isRunning()) return false;
        try {
            executor.execute(() -> {
                RefreshResult result = refreshIfDue(host);
                if (callback != null) callback.onFinished(result);
            });
            return true;
        } catch (RejectedExecutionException ignored) {
            return false;
        }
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
     * Refreshes Bing Daily Wallpaper over HTTPS with single-flight protection, at most 3 attempts
     * per calendar day, and 5/15/60 minute consecutive-failure backoff (reset across day boundaries).
     * Counts a daily attempt as soon as network is available and an HTTPS connection attempt is
     * initiated (so DNS failures and connect timeouts still count toward the 3/day cap).
     * On any failure, preserves the previous cached image and active wallpaper untouched.
     */
    RefreshResult refreshIfDue(MainActivity host) {
        if (!inFlight.tryAcquire()) {
            return new RefreshResult(false, false, false, true, false, cachedTitle(), null);
        }
        try {
            SharedPreferences state = statePrefs();
            long nowMs = System.currentTimeMillis();
            String today = BingWallpaperPolicy.dayKey(nowMs, TimeZone.getDefault());
            String lastImageDay = state.getString(BingWallpaperPolicy.KEY_LAST_IMAGE_DAY, "");
            String lastAttemptDay = state.getString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, "");
            int storedAttempts = state.getInt(BingWallpaperPolicy.KEY_DAILY_ATTEMPTS, 0);
            int storedFailures = Math.max(0, state.getInt(BingWallpaperPolicy.KEY_CONSECUTIVE_FAILURES, 0));
            long nextRetryAt = state.getLong(BingWallpaperPolicy.KEY_NEXT_RETRY_AT, 0L);

            int todayAttempts = BingWallpaperPolicy.attemptsForDay(lastAttemptDay, storedAttempts, today);
            int consecutiveFailures = BingWallpaperPolicy.consecutiveFailuresForDay(lastAttemptDay, storedFailures, today);
            if (!today.equals(lastAttemptDay) && (storedAttempts != 0 || storedFailures != 0 || nextRetryAt != 0L)) {
                nextRetryAt = 0L;
                state.edit()
                        .putInt(BingWallpaperPolicy.KEY_DAILY_ATTEMPTS, 0)
                        .putInt(BingWallpaperPolicy.KEY_CONSECUTIVE_FAILURES, 0)
                        .putLong(BingWallpaperPolicy.KEY_NEXT_RETRY_AT, 0L)
                        .apply();
            }

            if (!BingWallpaperPolicy.shouldFetchToday(lastImageDay, lastAttemptDay, storedAttempts, today)) {
                return new RefreshResult(false, true, false, false, false, cachedTitle(), null);
            }
            if (BingWallpaperPolicy.isInBackoff(lastAttemptDay, today, nowMs, nextRetryAt)) {
                return new RefreshResult(false, false, true, false, false, cachedTitle(), null);
            }
            final boolean networkAvailable = isNetworkAvailable();
            if (!networkAvailable) {
                return new RefreshResult(false, false, false, false, false, cachedTitle(), "网络未连接");
            }
            final int nextAttempts = todayAttempts + 1;
            final boolean[] attemptRecorded = {false};
            Runnable recordOnAttemptStart = () -> {
                if (!attemptRecorded[0] && BingWallpaperPolicy.shouldRecordDailyAttempt(networkAvailable, true)) {
                    attemptRecorded[0] = true;
                    state.edit()
                            .putString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, today)
                            .putInt(BingWallpaperPolicy.KEY_DAILY_ATTEMPTS, nextAttempts)
                            .apply();
                }
            };

            File part = new File(context.getFilesDir(), "bing-daily.jpg.part");
            try {
                byte[] jsonBytes = downloadHttpsBytes(BingWallpaperPolicy.API_URL, BingWallpaperPolicy.MAX_JSON_BYTES, recordOnAttemptStart);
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
                        .putInt(BingWallpaperPolicy.KEY_CONSECUTIVE_FAILURES, 0)
                        .putLong(BingWallpaperPolicy.KEY_NEXT_RETRY_AT, 0L)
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
                return new RefreshResult(true, false, false, false, true, entry.title, null);
            } catch (Exception error) {
                part.delete();
                int nextFailures = consecutiveFailures + 1;
                long backoffMs = BingWallpaperPolicy.backoffDelayMs(nextFailures);
                state.edit()
                        .putString(BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY, today)
                        .putInt(BingWallpaperPolicy.KEY_CONSECUTIVE_FAILURES, nextFailures)
                        .putLong(BingWallpaperPolicy.KEY_NEXT_RETRY_AT, System.currentTimeMillis() + backoffMs)
                        .apply();
                Diagnostics.event("BING_WALLPAPER_FETCH_FAILED");
                return new RefreshResult(attemptRecorded[0], false, false, false, false, cachedTitle(), error.getMessage());
            }
        } finally {
            inFlight.release();
        }
    }

    Bitmap loadThumb() {
        File f = imageFile();
        return f.isFile() ? WallpaperLibrary.loadFileThumb(f) : null;
    }

    private static byte[] downloadHttpsBytes(String startUrl, int maxBytes, Runnable onAttemptInitiated) throws IOException {
        HttpURLConnection conn = openValidatedHttps(startUrl, onAttemptInitiated);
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

    private static HttpURLConnection openValidatedHttps(String startUrl, Runnable onAttemptInitiated) throws IOException {
        String current = startUrl;
        for (int hops = 0; hops <= BingWallpaperPolicy.MAX_REDIRECTS; hops++) {
            if (!BingWallpaperPolicy.isAllowedHttpsUrl(current)) {
                throw new IOException("Blocked non-HTTPS or untrusted Bing URL");
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            LegacyTlsCompat.configure(conn);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", BingWallpaperPolicy.USER_AGENT);
            if (onAttemptInitiated != null) {
                onAttemptInitiated.run();
                onAttemptInitiated = null;
            }
            conn.connect();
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
