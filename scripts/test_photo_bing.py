# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for F5 Ken Burns photo screensaver, HTTPS-only Bing Daily wallpaper, and privacy doc sync."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/photo-bing'
folder.mkdir(parents=True, exist_ok=True)
json_jar = ROOT / '.tools/test-libs/json-20240303.jar'
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/PhotoSlideshowPolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/BingWallpaperPolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'scripts/PhotoAndBingChecks.java',
]
cp = os.pathsep.join([str(folder), str(json_jar), str(ANDROID)])
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', cp, '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', cp, 'com.pilipala.tvhome.PhotoAndBingChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

nsc = (ROOT / 'app/src/main/res/xml/network_security_config.xml').read_text(encoding='utf-8')
assert 'cleartextTrafficPermitted="false"' in nsc, 'network_security_config must block cleartext for trusted domains'
assert '>bing.com<' in nsc and '>bing.net<' in nsc, 'network_security_config must enforce HTTPS for bing.com and bing.net'

bing_store = (ROOT / 'app/src/main/java/com/pilipala/tvhome/BingWallpaperStore.java').read_text(encoding='utf-8')
assert 'setInstanceFollowRedirects(false)' in bing_store, 'BingWallpaperStore must validate redirects manually'
assert 'BingWallpaperPolicy.isAllowedHttpsUrl' in bing_store, 'BingWallpaperStore must enforce HTTPS allowlist'
assert 'BingWallpaperPolicy.shouldFetchToday' in bing_store, 'BingWallpaperStore must enforce daily attempt cap'
assert 'BingWallpaperPolicy.SingleFlightGate' in bing_store and 'inFlight.tryAcquire()' in bing_store, \
    'BingWallpaperStore must enforce single in-flight request via SingleFlightGate'
assert 'BingWallpaperPolicy.backoffDelayMs(' in bing_store and 'BingWallpaperPolicy.isInBackoff(' in bing_store, \
    'BingWallpaperStore must apply 5/15/60 minute backoff on consecutive failures'
assert 'Marco-bing' in bing_store and 'void shutdown()' in bing_store, \
    'BingWallpaperStore must use its own dedicated Marco-bing worker thread'
assert 'part.delete()' in bing_store, 'BingWallpaperStore must clean only .part on failure and preserve previous image'
assert 'isNetworkAvailable()' in bing_store and 'BingWallpaperPolicy.shouldRecordDailyAttempt' in bing_store, \
    'BingWallpaperStore must check network availability and record attempt when initiated'
assert 'BingWallpaperPolicy.consecutiveFailuresForDay(' in bing_store, \
    'BingWallpaperStore must reset consecutive failure count across calendar day rollovers'
assert 'BingWallpaperPolicy.isInBackoff(lastAttemptDay, today,' in bing_store, \
    'BingWallpaperStore must clear yesterday backoff across calendar day rollovers'
open_https = bing_store[bing_store.index('private static HttpURLConnection openValidatedHttps('):]
assert open_https.index('onAttemptInitiated.run();') < open_https.index('conn.connect();'), \
    'BingWallpaperStore must record daily attempt before conn.connect() so DNS failures and connect timeouts count toward 3/day cap'

privacy = (ROOT / 'docs/隐私说明.md').read_text(encoding='utf-8')
for token in ['必应每日一图', 'bing.com', 'HTTPS', '每天最多', '保留上一张']:
    assert token in privacy, f'docs/隐私说明.md missing required Bing disclosure token: {token}'

home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert 'PhotoSlideshowPolicy.evaluate' in home_src, 'HomeView must drive Ken Burns photo slideshow in idle screensaver'
assert 'host.slideshowReads.execute' in home_src, 'HomeView slideshow must use dedicated slideshowReads executor'
assert 'slideshowDecode.onTaskDiscarded' in home_src, 'HomeView must reset slideshowLoadingIdx when decode task is discarded'
assert 'slideshowDecode.onLoadFailure' in home_src, 'HomeView must skip failed slideshow photos with backoff'
slide_start = home_src.index('private void startPhotoSlideshowIfConfigured()')
slide_end = home_src.index('private void loadSlideAt(') + 2800
slide_block = home_src[slide_start:slide_end]
assert 'wallpaperReads' not in slide_block, 'HomeView photo slideshow must not share wallpaperReads LatestTaskQueue'

main_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/MainActivity.java').read_text(encoding='utf-8')
assert 'slideshowReads' in main_src and 'Marco-slideshow' in main_src, 'MainActivity must provide dedicated slideshowReads executor'
assert 'slideshowReads.shutdownNow()' in main_src, 'MainActivity.onDestroy must shut down slideshowReads'
bing_fn = main_src[main_src.index('void maybeRefreshBingWallpaper()'):main_src.index('int wallpaperGeneration()')]
assert 'bingWallpapers.refreshAsync(' in bing_fn and 'loader.execute' not in bing_fn, \
    'MainActivity.maybeRefreshBingWallpaper must use BingWallpaperStore dedicated thread, not shared loader'
assert 'bingWallpapers.shutdown()' in main_src, 'MainActivity.onDestroy must shut down BingWallpaperStore executor'

dream_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/MarcoDreamService.java').read_text(encoding='utf-8')
assert 'PhotoSlideshowPolicy.evaluate' in dream_src, 'MarcoDreamService must support Ken Burns photo slideshow'
assert 'slideDecode.onLoadFailure' in dream_src, 'MarcoDreamService must skip corrupt slideshow photos with backoff'
assert '1.04f' not in dream_src, 'MarcoDreamService must not draw previous slide at hardcoded 1.04f scale'

wl_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/WallpaperLayerView.java').read_text(encoding='utf-8')
assert '1.04f' not in wl_src, 'WallpaperLayerView must not draw previous Ken Burns slide at hardcoded 1.04f scale'
print('PASS photo_bing_source_and_privacy_wiring')
