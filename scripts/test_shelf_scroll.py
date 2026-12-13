# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for V3 next-row preview, continuous vertical shelf scroll, and 60px bottom fade mask."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/shelf-scroll'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/MotionSpring.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeAppearanceCache.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeShelfScrollPolicy.java',
    ROOT / 'scripts/HomeShelfScrollChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.HomeShelfScrollChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert '1068' not in home_src, 'HomeView must extend shelf clip bottom from 1068 to 1080'
assert 'Math.abs(distance) < 0.96f' not in home_src, 'HomeView must remove legacy 0.96 hard cutoff'
assert 'HomeShelfScrollPolicy.CLIP_BOTTOM' in home_src, 'HomeView must clip to HomeShelfScrollPolicy.CLIP_BOTTOM'
assert 'HomeShelfScrollPolicy.effectiveRowOpacity' in home_src, 'HomeView must compute per-row bottom fade via effectiveRowOpacity'
assert 'DST_OUT' not in home_src, 'HomeView must not use DST_OUT mask for shelf bottom fade'
assert 'canvas.saveLayer(' not in home_src, 'HomeView must not allocate offscreen saveLayer for shelf bottom fade'
shelf_block = home_src[home_src.index('int shelfClip = canvas.save();'):home_src.index('canvas.restoreToCount(shelfClip);')]
assert 'saveLayer' not in shelf_block, 'Shelf clipping block must not allocate saveLayer'
assert 'HomeShelfScrollPolicy.tileShadowAlphaScale(distance)' in home_src, 'HomeView must skip heavy shadow blits on preview rows'
assert 'HomeShelfScrollPolicy.tileDetailAlphaScale(distance)' in home_src, 'HomeView must skip heavy sheen/rim shaders on preview rows'
folder_draw = home_src[home_src.index('private void drawFolderTileContent('):home_src.index('private Bitmap[] ensureShadows(')]
assert 'clipPath(' not in folder_draw, 'drawFolderTileContent must not use per-frame rounded clipPath'
print('PASS home_view_continuous_scroll_wiring')
