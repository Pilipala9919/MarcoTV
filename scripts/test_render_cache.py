# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for HomeAppearanceCache invalidation, WallpaperLayerView gating, and drawScene purity."""
import os
import re
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/render-cache'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/PreviewPreferences.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeAppearanceCache.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/WallpaperLayerView.java',
    ROOT / 'scripts/RenderCacheChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.RenderCacheChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

# Verify HomeView.drawScene() makes zero SharedPreferences / host.appearance() reads and delegates static wallpaper.
home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
m = re.search(r'void drawScene\(Canvas canvas\)\s*\{(.*?)\n    \}\n', home_src, re.S)
assert m, 'Unable to locate HomeView.drawScene()'
draw_body = m.group(1)
assert 'host.appearance()' not in draw_body, 'drawScene() must not read host.appearance() per frame'
assert 'host.preferences' not in draw_body, 'drawScene() must not read host.preferences per frame'
assert 'canvas.drawBitmap(wallpaper' not in draw_body, 'drawScene() must delegate static wallpaper to WallpaperLayerView'
wl_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/WallpaperLayerView.java').read_text(encoding='utf-8')
assert 'LightingColorFilter' in wl_src and 'canApplyInlineDim(' in wl_src, \
    'WallpaperLayerView must fold static wallpaper dim into a single pass via LightingColorFilter'
stage_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/DesktopStage.java').read_text(encoding='utf-8')
assert 'setBackgroundColor(Color.TRANSPARENT);' in stage_src, \
    'DesktopStage must stay transparent at rest to avoid full-screen overdraw behind opaque wallpaper'
print('PASS home_draw_scene_zero_prefs_and_wallpaper_offloaded')

# Syntax-check scripts/perf_sample.py without executing it.
perf_path = ROOT / 'scripts/perf_sample.py'
compile(perf_path.read_text(encoding='utf-8'), str(perf_path), 'exec')
print('PASS perf_sample_syntax_valid_without_execution')
