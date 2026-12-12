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

        // 1b. Crossfade previous transform matches exact ending pose of previous cycle (no 1.04f jump)
        PhotoSlideshowPolicy.Frame c0End = PhotoSlideshowPolicy.evaluate(11_999L, 3);
        PhotoSlideshowPolicy.Frame c1Start = PhotoSlideshowPolicy.evaluate(12_000L, 3);
        PhotoSlideshowPolicy.Frame c1End = PhotoSlideshowPolicy.evaluate(23_999L, 3);
        PhotoSlideshowPolicy.Frame c2Start = PhotoSlideshowPolicy.evaluate(24_000L, 3);
        check("crossfade_prev_transform_matches_previous_cycle_end_without_104_jump",
                Math.abs(c1Start.prevScale - c0End.scale) < 0.001f
                        && Math.abs(c1Start.prevScale - 1.08f) < 0.001f
                        && Math.abs(c1Start.prevPanXFraction - c0End.panXFraction) < 0.001f
                        && Math.abs(c1Start.prevPanYFraction - c0End.panYFraction) < 0.001f
                        && Math.abs(c2Start.prevScale - c1End.scale) < 0.001f
                        && Math.abs(c2Start.prevScale - 1.00f) < 0.001f
                        && Math.abs(c2Start.prevPanXFraction - c1End.panXFraction) < 0.001f
                        && Math.abs(c2Start.prevPanYFraction - c1End.panYFraction) < 0.001f);

        // 1c. SlideDecodeState: discard resets loadingIndex without backoff penalty
        PhotoSlideshowPolicy.SlideDecodeState state = new PhotoSlideshowPolicy.SlideDecodeState();
        state.reset(3);
        int first = state.beginLoad(0, 1_000L);
        int dup = state.beginLoad(0, 1_010L);
        state.onTaskDiscarded(first);
        int afterDiscard = state.beginLoad(0, 1_020L);
        check("slide_decode_discard_resets_loading_index_without_backoff",
                first == 0 && dup == -1 && !state.isBackedOff(0, 1_020L) && afterDiscard == 0 && state.loadingIndex() == 0);
        state.onLoadSuccess(0);
        check("slide_decode_success_updates_loaded_and_clears_loading",
                state.loadedIndex() == 0 && state.loadingIndex() == -1 && state.beginLoad(0, 2_000L) == -1);

        // 1d. SlideDecodeState: bad photo skips to next valid photo with exponential backoff
        int tryBad = state.beginLoad(1, 12_000L);
        long backoff1 = state.onLoadFailure(1, 12_050L);
        int skippedTo = state.beginLoad(1, 12_060L);
        check("slide_decode_bad_photo_skips_to_next_and_backs_off",
                tryBad == 1
                        && backoff1 == PhotoSlideshowPolicy.FAIL_BACKOFF_BASE_MS
                        && state.isBackedOff(1, 12_060L)
                        && skippedTo == 2
                        && state.loadingIndex() == 2);
        state.onLoadSuccess(2);
        // After backoff expires, failure doubles delay up to cap
        int retryBad = state.beginLoad(1, 12_050L + backoff1 + 1L);
        long backoff2 = state.onLoadFailure(1, 12_050L + backoff1 + 10L);
        check("slide_decode_backoff_grows_exponentially_when_bad_photo_keeps_failing",
                retryBad == 1 && backoff2 == PhotoSlideshowPolicy.FAIL_BACKOFF_BASE_MS * 2L);

        // 1e. SlideDecodeState: when all photos are corrupt, returns -1 until backoff expires
        PhotoSlideshowPolicy.SlideDecodeState allBad = new PhotoSlideshowPolicy.SlideDecodeState();
        allBad.reset(2);
        int b0 = allBad.beginLoad(0, 100L);
        long d0 = allBad.onLoadFailure(0, 110L);
        int b1 = allBad.beginLoad(0, 120L);
        long d1 = allBad.onLoadFailure(1, 130L);
        int noneDuringBackoff = allBad.beginLoad(0, 500L);
        int retryAfterExpiry = allBad.beginLoad(0, 110L + d0 + 1L);
        check("slide_decode_stops_spinning_when_all_photos_fail_until_backoff_expires",
                b0 == 0 && b1 == 1 && d0 == PhotoSlideshowPolicy.FAIL_BACKOFF_BASE_MS && d1 == PhotoSlideshowPolicy.FAIL_BACKOFF_BASE_MS
                        && noneDuringBackoff == -1 && retryAfterExpiry == 0);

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

        // 4. Bing daily rate limit (max 3 attempts/day, stops after daily success, resets next day)
        TimeZone utc = TimeZone.getTimeZone("UTC");
        long tDay1 = 1797033600000L; // 2026-12-12T00:00:00Z
        String day1 = BingWallpaperPolicy.dayKey(tDay1, utc);
        String day1Later = BingWallpaperPolicy.dayKey(tDay1 + 12 * 3600_000L, utc);
        String day2 = BingWallpaperPolicy.dayKey(tDay1 + 24 * 3600_000L, utc);
        check("bing_daily_limit_allows_up_to_3_attempts_stops_after_success_and_resets_next_day",
                BingWallpaperPolicy.MAX_DAILY_ATTEMPTS == 3
                        && day1.equals(day1Later)
                        && !day1.equals(day2)
                        && BingWallpaperPolicy.shouldFetchToday("", "", 0, day1)
                        && BingWallpaperPolicy.shouldFetchToday("", day1, 1, day1Later)
                        && BingWallpaperPolicy.shouldFetchToday("", day1, 2, day1Later)
                        && !BingWallpaperPolicy.shouldFetchToday("", day1, 3, day1Later)
                        // Successful fetch today stops further fetches today even if < 3 attempts
                        && !BingWallpaperPolicy.shouldFetchToday(day1, day1, 1, day1Later)
                        // Next calendar day resets attempt count and allows fetching again
                        && BingWallpaperPolicy.attemptsForDay(day1, 3, day2) == 0
                        && BingWallpaperPolicy.shouldFetchToday(day1, day1, 3, day2));

        // 4b. Consecutive failure backoff: 5, 15, 60 minutes + clock-jump guard
        long min5 = 5L * 60_000L;
        long min15 = 15L * 60_000L;
        long min60 = 60L * 60_000L;
        check("bing_consecutive_failure_backoff_is_5_15_60_minutes",
                BingWallpaperPolicy.backoffDelayMs(0) == 0L
                        && BingWallpaperPolicy.backoffDelayMs(1) == min5
                        && BingWallpaperPolicy.backoffDelayMs(2) == min15
                        && BingWallpaperPolicy.backoffDelayMs(3) == min60
                        && BingWallpaperPolicy.backoffDelayMs(8) == min60
                        && BingWallpaperPolicy.isInBackoff(tDay1 + 1_000L, tDay1 + min5)
                        && !BingWallpaperPolicy.isInBackoff(tDay1 + min5, tDay1 + min5)
                        // Backward clock jump (> MAX_BACKOFF_MS remaining) must not lock out forever
                        && !BingWallpaperPolicy.isInBackoff(tDay1, tDay1 + min60 + 60_000L)
                        && !BingWallpaperPolicy.canFetchNow("", day1, 1, tDay1 + min5, day1, tDay1 + 60_000L)
                        && BingWallpaperPolicy.canFetchNow("", day1, 1, tDay1 + min5, day1, tDay1 + min5));

        // 4c. Single-flight gate allows strictly one request at a time
        BingWallpaperPolicy.SingleFlightGate gate = new BingWallpaperPolicy.SingleFlightGate();
        check("bing_single_flight_gate_allows_only_one_concurrent_request",
                !gate.isRunning()
                        && gate.tryAcquire()
                        && gate.isRunning()
                        && !gate.tryAcquire()
                        && gate.isRunning());
        gate.release();
        check("bing_single_flight_gate_allows_next_request_after_release",
                !gate.isRunning() && gate.tryAcquire());
        gate.release();

        check("bing_daily_attempt_recorded_only_when_online_and_request_sent",
                !BingWallpaperPolicy.shouldRecordDailyAttempt(false, false)
                        && !BingWallpaperPolicy.shouldRecordDailyAttempt(false, true)
                        && !BingWallpaperPolicy.shouldRecordDailyAttempt(true, false)
                        && BingWallpaperPolicy.shouldRecordDailyAttempt(true, true));

        // 4d. Every genuine attempt (DNS failure / connect timeout) counts toward the 3/day cap;
        // crossing into the next calendar day resets consecutive failure count and yesterday's backoff.
        BingWallpaperPolicy.DailyState daily = new BingWallpaperPolicy.DailyState();
        // Offline boot must not burn quota or increment consecutive failures
        boolean offlineBurned = daily.beginAttempt(false, day1);
        check("bing_offline_boot_does_not_burn_quota_or_failures",
                !offlineBurned && daily.dailyAttempts == 0 && daily.consecutiveFailures == 0);

        // Online DNS failure #1 -> recorded as attempt 1, 5m backoff
        long t1 = tDay1 + 23 * 3600_000L; // 23:00 on day 1
        boolean a1 = daily.canFetchNow(day1, t1) && daily.beginAttempt(true, day1);
        long delay1 = daily.recordFailure(day1, t1);
        // Online connect timeout #2 after 5m -> recorded as attempt 2, 15m backoff
        long t2 = t1 + min5;
        boolean a2 = daily.canFetchNow(day1, t2) && daily.beginAttempt(true, day1);
        long delay2 = daily.recordFailure(day1, t2);
        // Online DNS failure #3 after 15m (23:20 on day 1) -> recorded as attempt 3, 60m backoff (until 00:20 day 2)
        long t3 = t2 + min15;
        boolean a3 = daily.canFetchNow(day1, t3) && daily.beginAttempt(true, day1);
        long delay3 = daily.recordFailure(day1, t3);
        // 4th attempt on day 1 (even after 60m if still day 1) is blocked by 3/day cap
        boolean blocked4thSameDay = !daily.canFetchNow(day1, t3 + min60);
        check("bing_dns_and_timeout_attempts_all_count_toward_3_per_day_cap",
                a1 && delay1 == min5
                        && a2 && delay2 == min15
                        && a3 && delay3 == min60
                        && daily.dailyAttempts == 3
                        && daily.consecutiveFailures == 3
                        && blocked4thSameDay);

        // Crossing midnight into day 2 (00:05 on day 2, even though day 1's 60m backoff ran to 00:20):
        // consecutiveFailures resets to 0, dailyAttempts resets to 0, yesterday's backoff clears,
        // and a failure on day 2 starts back at consecutiveFailures == 1 with 5m backoff (NOT 60m).
        long tDay2Early = tDay1 + 24 * 3600_000L + 5 * 60_000L; // 00:05 on day 2
        boolean resetOnNewDay = BingWallpaperPolicy.consecutiveFailuresForDay(day1, daily.consecutiveFailures, day2) == 0
                && !BingWallpaperPolicy.isInBackoff(day1, day2, tDay2Early, daily.nextRetryAtMs)
                && daily.canFetchNow(day2, tDay2Early);
        boolean day2Attempt1 = daily.beginAttempt(true, day2);
        long day2Backoff1 = daily.recordFailure(day2, tDay2Early);
        check("bing_day_rollover_resets_consecutive_failures_and_starts_at_5m_backoff",
                resetOnNewDay
                        && day2Attempt1
                        && daily.dailyAttempts == 1
                        && daily.consecutiveFailures == 1
                        && day2Backoff1 == min5);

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
