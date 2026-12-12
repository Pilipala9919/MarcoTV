// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.Arrays;
import java.util.TimeZone;

/** Host-side offline checks for F5 Ken Burns Photo Slidesaver and HTTPS-only Bing Daily Wallpaper. */
public final class PhotoAndBingChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) throws Exception {
        // 1. PhotoSlideshowPolicy: 12s per photo, scale strictly in [1.0, 1.08], bounded pan, crossfade
        check("slideshow_constants_match_spec",
                PhotoSlideshowPolicy.SLIDE_DURATION_MS == 12_000L
                        && Math.abs(PhotoSlideshowPolicy.SCALE_MIN - 1.00f) < 0.0001f
                        && Math.abs(PhotoSlideshowPolicy.SCALE_MAX - 1.08f) < 0.0001f);

        PhotoSlideshowPolicy.Frame f0 = PhotoSlideshowPolicy.evaluate(0L, 3);
        PhotoSlideshowPolicy.Frame f0End = PhotoSlideshowPolicy.evaluate(11_999L, 3);
        PhotoSlideshowPolicy.Frame f1Start = PhotoSlideshowPolicy.evaluate(12_000L, 3);
        PhotoSlideshowPolicy.Frame f1Mid = PhotoSlideshowPolicy.evaluate(18_000L, 3);
        PhotoSlideshowPolicy.Frame f2 = PhotoSlideshowPolicy.evaluate(24_500L, 3);
        PhotoSlideshowPolicy.Frame fWrap = PhotoSlideshowPolicy.evaluate(36_500L, 3);
        check("slideshow_cycles_every_12s_and_wraps",
                f0.currentIndex == 0 && f0.previousIndex == -1
                        && f0End.currentIndex == 0
                        && f1Start.currentIndex == 1 && f1Start.previousIndex == 0 && f1Start.crossfadeAlpha == 0f
                        && f1Mid.currentIndex == 1 && f1Mid.previousIndex == -1 && f1Mid.crossfadeAlpha == 1f
                        && f2.currentIndex == 2 && f2.previousIndex == 1
                        && fWrap.currentIndex == 0 && fWrap.previousIndex == 2);

        boolean boundsOk = true;
        boolean sawZoomIn = false;
        boolean sawZoomOut = false;
        boolean sawPanMotion = false;
        for (long ms = 0; ms <= 48_000L; ms += 100L) {
            PhotoSlideshowPolicy.Frame f = PhotoSlideshowPolicy.evaluate(ms, 4);
            if (f.scale < 1.00f - 0.0001f || f.scale > 1.08f + 0.0001f) boundsOk = false;
            float maxSafePan = Math.max(0f, (f.scale - 1.0f) * 0.5f) + 0.0001f;
            if (Math.abs(f.panXFraction) > maxSafePan || Math.abs(f.panYFraction) > maxSafePan) boundsOk = false;
            if (f.crossfadeAlpha < 0f || f.crossfadeAlpha > 1f) boundsOk = false;
            if (ms == 11_000L && f.scale > 1.07f) sawZoomIn = true;
            if (ms == 13_000L && f.scale > 1.07f) sawZoomOut = true;
            if (Math.abs(f.panXFraction) > 0.01f && Math.abs(f.panYFraction) > 0.005f) sawPanMotion = true;
        }
        check("ken_burns_scale_strictly_1_0_to_1_08_and_pan_within_overscan",
                boundsOk && sawZoomIn && sawZoomOut && sawPanMotion);

        PhotoSlideshowPolicy.Frame single = PhotoSlideshowPolicy.evaluate(12_300L, 1);
        check("single_photo_has_no_crossfade_ghost",
                single.currentIndex == 0 && single.previousIndex == -1 && single.crossfadeAlpha == 1f);

        // 2. SettingsCatalog & SettingsTaxonomy sync for ambient_source
        check("ambient_source_allowlisted_and_registered",
                SettingsCatalog.allowed("home", PhotoSlideshowPolicy.PREF_AMBIENT_SOURCE)
                        && "i".equals(SettingsCatalog.expectedType("home", PhotoSlideshowPolicy.PREF_AMBIENT_SOURCE))
                        && Arrays.equals(SettingsCatalog.range(PhotoSlideshowPolicy.PREF_AMBIENT_SOURCE), new int[]{0, 1})
                        && SettingsCatalog.defaultValue(PhotoSlideshowPolicy.PREF_AMBIENT_SOURCE, -1) == 0
                        && SettingsTaxonomy.findItem("ambient_source") != null);

        // 3. BingWallpaperPolicy HTTPS-only validation
        check("bing_allows_only_official_https_domains",
                BingWallpaperPolicy.isAllowedHttpsUrl(BingWallpaperPolicy.API_URL)
                        && BingWallpaperPolicy.isAllowedHttpsUrl("https://www.bing.com/th?id=OHR.Test_1920x1080.jpg")
                        && BingWallpaperPolicy.isAllowedHttpsUrl("https://cn.bing.com/th?id=OHR.Test_1920x1080.jpg")
                        && BingWallpaperPolicy.isAllowedHttpsUrl("https://s.cn.bing.net/th?id=OHR.Test_1920x1080.jpg"));

        check("bing_rejects_http_custom_port_userinfo_and_foreign_hosts",
                !BingWallpaperPolicy.isAllowedHttpsUrl("http://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1")
                        && !BingWallpaperPolicy.isAllowedHttpsUrl("http://cn.bing.com/th?id=OHR.Test.jpg")
                        && !BingWallpaperPolicy.isAllowedHttpsUrl("https://evil.example.com/bing.jpg")
                        && !BingWallpaperPolicy.isAllowedHttpsUrl("https://bing.com.evil.example/a.jpg")
                        && !BingWallpaperPolicy.isAllowedHttpsUrl("https://user:pw@www.bing.com/th?id=1")
                        && !BingWallpaperPolicy.isAllowedHttpsUrl("https://www.bing.com:8443/th?id=1")
                        && !BingWallpaperPolicy.isAllowedHttpsUrl("file:///sdcard/bing.jpg")
                        && !BingWallpaperPolicy.isAllowedHttpsUrl("")
                        && !BingWallpaperPolicy.isAllowedHttpsUrl(null));

        // 4. Bing daily rate limit (at most once per calendar day)
        TimeZone utc = TimeZone.getTimeZone("UTC");
        String day1 = BingWallpaperPolicy.dayKey(1797033600000L, utc); // 2026-12-12T00:00:00Z
        String day1Later = BingWallpaperPolicy.dayKey(1797033600000L + 12 * 3600_000L, utc);
        String day2 = BingWallpaperPolicy.dayKey(1797033600000L + 24 * 3600_000L, utc);
        check("bing_daily_limit_allows_once_per_day_and_resets_next_day",
                day1.equals(day1Later)
                        && !day1.equals(day2)
                        && BingWallpaperPolicy.shouldFetchToday("", day1)
                        && !BingWallpaperPolicy.shouldFetchToday(day1, day1Later)
                        && BingWallpaperPolicy.shouldFetchToday(day1, day2));

        // 5. Bing archive JSON parsing & HTTP URL rejection
        String sampleJson = "{\"images\":[{\"startdate\":\"20261212\",\"url\":\"/th?id=OHR.SnowPeak_ZH-CN1234_1920x1080.jpg\",\"title\":\"雪峰晨曦\",\"copyright\":\"雪峰晨曦 (© Sample)\"}]}";
        BingWallpaperPolicy.Entry parsed = BingWallpaperPolicy.parseArchiveJson(sampleJson);
        check("bing_json_parses_relative_url_to_https_entry",
                "https://www.bing.com/th?id=OHR.SnowPeak_ZH-CN1234_1920x1080.jpg".equals(parsed.imageUrl)
                        && "雪峰晨曦".equals(parsed.title)
                        && "20261212".equals(parsed.startDate));

        boolean rejectedHttpJson = false;
        try {
            BingWallpaperPolicy.parseArchiveJson("{\"images\":[{\"url\":\"http://www.bing.com/th?id=bad.jpg\"}]}");
        } catch (IllegalArgumentException expected) {
            rejectedHttpJson = true;
        }
        check("bing_json_rejects_cleartext_http_image_url", rejectedHttpJson);

        boolean rejectedForeignJson = false;
        try {
            BingWallpaperPolicy.parseArchiveJson("{\"images\":[{\"url\":\"https://untrusted.example/img.jpg\"}]}");
        } catch (IllegalArgumentException expected) {
            rejectedForeignJson = true;
        }
        check("bing_json_rejects_foreign_host_image_url", rejectedForeignJson);

        check("bing_local_state_excluded_from_backup_allowlist",
                !SettingsCatalog.allowed("home", BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY)
                        && !SettingsCatalog.allowed(BingWallpaperPolicy.STATE_PREFS, BingWallpaperPolicy.KEY_LAST_ATTEMPT_DAY));

        System.out.println("OK " + passed + " photo screensaver & bing wallpaper checks");
    }
}
