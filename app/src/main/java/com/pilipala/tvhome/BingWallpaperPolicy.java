// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import org.json.JSONArray;
import org.json.JSONObject;
import java.net.URI;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure HTTPS-only validation, single-flight concurrency gate, daily attempt cap (3/day),
 * failure backoff (5/15/60 min), and JSON parsing policy for F5 Bing Daily Wallpaper.
 */
final class BingWallpaperPolicy {
    static final String UNIFIED_ID = "bing:daily";
    static final String DISPLAY_TITLE = "必应每日一图";
    static final String API_URL = "https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=zh-CN";
    static final String USER_AGENT = "MarcoTV/1.0";

    static final int MAX_JSON_BYTES = 64 * 1024;
    static final long MAX_IMAGE_BYTES = 16L * 1024L * 1024L;
    static final int MAX_REDIRECTS = 3;
    static final int MAX_DAILY_ATTEMPTS = 3;
    static final long[] FAILURE_BACKOFF_MS = {
            5L * 60_000L,
            15L * 60_000L,
            60L * 60_000L
    };
    static final long MAX_BACKOFF_MS = FAILURE_BACKOFF_MS[FAILURE_BACKOFF_MS.length - 1];

    /** Device-local state prefs (excluded from cross-device BackupStore). */
    static final String STATE_PREFS = "bing_wallpaper_state";
    static final String KEY_LAST_ATTEMPT_DAY = "last_attempt_day";
    static final String KEY_DAILY_ATTEMPTS = "daily_attempt_count";
    static final String KEY_CONSECUTIVE_FAILURES = "consecutive_failures";
    static final String KEY_NEXT_RETRY_AT = "next_retry_at_ms";
    static final String KEY_LAST_IMAGE_DAY = "last_image_day";
    static final String KEY_LAST_TITLE = "last_title";
    static final String KEY_LAST_COPYRIGHT = "last_copyright";

    /** Ensures at most one Bing network request executes at a time across all callers. */
    static final class SingleFlightGate {
        private final AtomicBoolean running = new AtomicBoolean(false);

        boolean tryAcquire() {
            return running.compareAndSet(false, true);
        }

        void release() {
            running.set(false);
        }

        boolean isRunning() {
            return running.get();
        }
    }

    static final class Entry {
        final String startDate;
        final String title;
        final String copyright;
        final String imageUrl;

        Entry(String startDate, String title, String copyright, String imageUrl) {
            this.startDate = startDate;
            this.title = title;
            this.copyright = copyright;
            this.imageUrl = imageUrl;
        }
    }

    private BingWallpaperPolicy() {}

    /** Enforces HTTPS-only requests to official Bing domains with no credentials or custom ports. */
    static boolean isAllowedHttpsUrl(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > 1024) return false;
        try {
            URI uri = new URI(raw);
            if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
            if (uri.getUserInfo() != null || uri.getPort() != -1) return false;
            String host = uri.getHost();
            if (host == null || host.isEmpty()) return false;
            String lower = host.toLowerCase(Locale.ROOT);
            return lower.equals("bing.com")
                    || lower.endsWith(".bing.com")
                    || lower.equals("bing.net")
                    || lower.endsWith(".bing.net");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Resolves a relative or absolute Bing image URL and rejects any non-HTTPS or foreign host. */
    static String resolveImageUrl(String rawUrlOrPath) {
        if (rawUrlOrPath == null) throw new IllegalArgumentException("Empty Bing image URL");
        String trimmed = rawUrlOrPath.trim();
        if (trimmed.isEmpty()) throw new IllegalArgumentException("Empty Bing image URL");
        String full;
        if (trimmed.startsWith("/")) {
            full = "https://www.bing.com" + trimmed;
        } else {
            full = trimmed;
        }
        if (!isAllowedHttpsUrl(full)) {
            throw new IllegalArgumentException("Bing image URL must be HTTPS on bing.com/bing.net");
        }
        return full;
    }

    /** Formats a deterministic YYYY-MM-DD local calendar day key for once-per-day gating. */
    static String dayKey(long epochMillis, TimeZone tz) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        fmt.setTimeZone(tz != null ? tz : TimeZone.getDefault());
        return fmt.format(new Date(epochMillis));
    }

    /** Returns attempts already made on todayKey (resets to 0 when the calendar day advances). */
    static int attemptsForDay(String lastAttemptDay, int storedCount, String todayKey) {
        if (todayKey == null || todayKey.trim().isEmpty()) return MAX_DAILY_ATTEMPTS;
        if (!todayKey.equals(lastAttemptDay)) return 0;
        return Math.max(0, storedCount);
    }

    /** Returns consecutive failure count for todayKey (resets to 0 when crossing to a new calendar day). */
    static int consecutiveFailuresForDay(String lastAttemptDay, int storedFailures, String todayKey) {
        if (todayKey == null || todayKey.trim().isEmpty()) return Math.max(0, storedFailures);
        if (!todayKey.equals(lastAttemptDay)) return 0;
        return Math.max(0, storedFailures);
    }

    /** Backoff schedule for consecutive failures: 5 min, 15 min, 60 min (capped at 60 min). */
    static long backoffDelayMs(int consecutiveFailures) {
        if (consecutiveFailures <= 0) return 0L;
        int idx = Math.min(consecutiveFailures - 1, FAILURE_BACKOFF_MS.length - 1);
        return FAILURE_BACKOFF_MS[idx];
    }

    /** Returns true while inside an active failure backoff window (guards against backward clock jumps). */
    static boolean isInBackoff(long nowMs, long nextRetryAtMs) {
        if (nextRetryAtMs <= 0L || nowMs <= 0L) return false;
        long remaining = nextRetryAtMs - nowMs;
        if (remaining <= 0L) return false;
        return remaining <= MAX_BACKOFF_MS;
    }

    /** Day-aware backoff check: crossing into a new calendar day clears yesterday's failure backoff. */
    static boolean isInBackoff(String lastAttemptDay, String todayKey, long nowMs, long nextRetryAtMs) {
        if (todayKey != null && !todayKey.trim().isEmpty() && !todayKey.equals(lastAttemptDay)) {
            return false;
        }
        return isInBackoff(nowMs, nextRetryAtMs);
    }

    /**
     * Allows fetching today only when today's image has not yet succeeded and fewer than
     * {@link #MAX_DAILY_ATTEMPTS} (3) attempts have been made today.
     */
    static boolean shouldFetchToday(String lastImageDay, String lastAttemptDay, int storedAttempts, String todayKey) {
        if (todayKey == null || todayKey.trim().isEmpty()) return false;
        if (todayKey.equals(lastImageDay)) return false;
        return attemptsForDay(lastAttemptDay, storedAttempts, todayKey) < MAX_DAILY_ATTEMPTS;
    }

    /** Combines daily success/3-attempt cap with the day-scoped 5/15/60 minute consecutive-failure backoff gate. */
    static boolean canFetchNow(String lastImageDay, String lastAttemptDay, int storedAttempts,
                               long nextRetryAtMs, String todayKey, long nowMs) {
        return shouldFetchToday(lastImageDay, lastAttemptDay, storedAttempts, todayKey)
                && !isInBackoff(lastAttemptDay, todayKey, nowMs, nextRetryAtMs);
    }

    /**
     * Marks a daily attempt as soon as network availability is confirmed and a real HTTPS
     * connection attempt is initiated (before connect() returns), so DNS failures and connect
     * timeouts count toward the 3/day cap while offline startup never burns quota.
     */
    static boolean shouldRecordDailyAttempt(boolean networkAvailable, boolean attemptInitiated) {
        return networkAvailable && attemptInitiated;
    }

    /** Pure daily quota and failure-backoff state mirror used for deterministic offline verification. */
    static final class DailyState {
        String lastImageDay = "";
        String lastAttemptDay = "";
        int dailyAttempts;
        int consecutiveFailures;
        long nextRetryAtMs;

        void resetIfNewDay(String todayKey) {
            if (todayKey == null || todayKey.trim().isEmpty()) return;
            if (!todayKey.equals(lastAttemptDay)) {
                dailyAttempts = 0;
                consecutiveFailures = 0;
                nextRetryAtMs = 0L;
            }
        }

        boolean canFetchNow(String todayKey, long nowMs) {
            return BingWallpaperPolicy.canFetchNow(
                    lastImageDay, lastAttemptDay, dailyAttempts, nextRetryAtMs, todayKey, nowMs);
        }

        boolean beginAttempt(boolean networkAvailable, String todayKey) {
            if (!shouldRecordDailyAttempt(networkAvailable, true)) return false;
            resetIfNewDay(todayKey);
            dailyAttempts = attemptsForDay(lastAttemptDay, dailyAttempts, todayKey) + 1;
            lastAttemptDay = todayKey;
            return true;
        }

        void recordSuccess(String todayKey) {
            lastImageDay = todayKey;
            consecutiveFailures = 0;
            nextRetryAtMs = 0L;
        }

        long recordFailure(String todayKey, long nowMs) {
            int baseFailures = consecutiveFailuresForDay(lastAttemptDay, consecutiveFailures, todayKey);
            consecutiveFailures = baseFailures + 1;
            lastAttemptDay = todayKey;
            long delay = backoffDelayMs(consecutiveFailures);
            nextRetryAtMs = nowMs + delay;
            return delay;
        }
    }

    /** Parses Bing HPImageArchive JSON payload into a validated HTTPS Entry. */
    static Entry parseArchiveJson(String json) throws Exception {
        if (json == null || json.trim().isEmpty()) {
            throw new IllegalArgumentException("Empty Bing response");
        }
        JSONObject root = new JSONObject(json);
        JSONArray images = root.getJSONArray("images");
        if (images.length() == 0) {
            throw new IllegalArgumentException("Bing archive contains no images");
        }
        JSONObject first = images.getJSONObject(0);
        String rawUrl = first.optString("url", "");
        String imageUrl = resolveImageUrl(rawUrl);
        String startDate = sanitizeText(first.optString("startdate", ""), 16);
        String title = sanitizeText(first.optString("title", ""), 64);
        String copyright = sanitizeText(first.optString("copyright", ""), 120);
        if (title.isEmpty()) {
            title = !copyright.isEmpty() ? shortCopyrightTitle(copyright) : DISPLAY_TITLE;
        }
        return new Entry(startDate, title, copyright, imageUrl);
    }

    private static String shortCopyrightTitle(String copyright) {
        int paren = copyright.indexOf('(');
        if (paren <= 0) paren = copyright.indexOf('（');
        String head = paren > 0 ? copyright.substring(0, paren).trim() : copyright;
        return head.isEmpty() ? DISPLAY_TITLE : (head.length() > 36 ? head.substring(0, 36).trim() : head);
    }

    static String sanitizeText(String raw, int maxLen) {
        if (raw == null) return "";
        String cleaned = raw.replace('\r', ' ').replace('\n', ' ').trim();
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen).trim() : cleaned;
    }
}
