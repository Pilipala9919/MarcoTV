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

/**
 * Pure HTTPS-only validation, once-per-day rate limiting, and JSON parsing policy
 * for F5 Bing Daily Wallpaper.
 */
final class BingWallpaperPolicy {
    static final String UNIFIED_ID = "bing:daily";
    static final String DISPLAY_TITLE = "必应每日一图";
    static final String API_URL = "https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=zh-CN";
    static final String USER_AGENT = "MarcoTV/1.0";

    static final int MAX_JSON_BYTES = 64 * 1024;
    static final long MAX_IMAGE_BYTES = 16L * 1024L * 1024L;
    static final int MAX_REDIRECTS = 3;

    /** Device-local state prefs (excluded from cross-device BackupStore). */
    static final String STATE_PREFS = "bing_wallpaper_state";
    static final String KEY_LAST_ATTEMPT_DAY = "last_attempt_day";
    static final String KEY_LAST_IMAGE_DAY = "last_image_day";
    static final String KEY_LAST_TITLE = "last_title";
    static final String KEY_LAST_COPYRIGHT = "last_copyright";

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

    /** Strictly enforces at most one Bing network fetch attempt per calendar day. */
    static boolean shouldFetchToday(String lastAttemptDay, String todayKey) {
        if (todayKey == null || todayKey.trim().isEmpty()) return false;
        return !todayKey.equals(lastAttemptDay);
    }

    /** Only marks today's daily attempt after network availability is confirmed and an HTTP request is dispatched. */
    static boolean shouldRecordDailyAttempt(boolean networkAvailable, boolean requestDispatched) {
        return networkAvailable && requestDispatched;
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
