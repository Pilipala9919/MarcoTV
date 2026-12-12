# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for C2 preventive stability guards (cold-start watchdog, even video surfaces, backdrop generation sync)."""
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/stability-guards'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/StabilityGuards.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/LiveWallpaperPolicy.java',
    ROOT / 'scripts/StabilityGuardsChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.StabilityGuardsChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

java_root = ROOT / 'app/src/main/java/com/pilipala/tvhome'
main_src = (java_root / 'MainActivity.java').read_text(encoding='utf-8')
home_src = (java_root / 'HomeView.java').read_text(encoding='utf-8')
live_src = (java_root / 'LiveWallpaperView.java').read_text(encoding='utf-8')
loader_src = (java_root / 'WallpaperLoader.java').read_text(encoding='utf-8')
backdrop_src = (java_root / 'PreviewBackdrop.java').read_text(encoding='utf-8')
overview_src = (java_root / 'OverviewRenderer.java').read_text(encoding='utf-8')
cc_src = (java_root / 'ControlCenter.java').read_text(encoding='utf-8')
drawer_src = (java_root / 'AllAppsDrawer.java').read_text(encoding='utf-8')

# 1. Cold-start 5s first-frame watchdog wiring
assert 'setFirstFrameListener(this::onHomeFirstFrameDrawn)' in main_src, 'MainActivity must hook HomeView first-frame callback'
assert 'StabilityGuards.FIRST_FRAME_TIMEOUT_MS' in main_src and 'recreate();' in main_src, \
    'MainActivity must schedule 5s first-frame timeout with once-per-boot recreate'
assert 'Diagnostics.event(StabilityGuards.DIAG_COLD_START_FIRST_FRAME_TIMEOUT)' in main_src, \
    'MainActivity must log diagnostic event on first-frame timeout'
assert 'pm.isInteractive()' in main_src and 'firstFrameGuard.shouldArmWatchdog(isScreenInteractive())' in main_src, \
    'MainActivity watchdog must check PowerManager.isInteractive() before arming and recreating'
assert 'firstFrameNotified' in home_src and 'firstFrameListener' in home_src, \
    'HomeView.onDraw must notify first-frame completion'
print('PASS cold_start_first_frame_watchdog_wiring')

# 2. Video wallpaper poster transition & even-aligned Surface wiring
assert 'coverWithPosterImmediately()' in main_src and 'coverWithPosterImmediately()' in home_src, \
    'MainActivity and HomeView must snap poster opaque on app enter/exit transitions'
assert 'LiveWallpaperPolicy.evenAlignedSurfaceSize(' in live_src and 'LiveWallpaperPolicy.alignEven(' in live_src, \
    'LiveWallpaperView must align SurfaceView dimensions to even numbers matching video aspect ratio'
print('PASS live_wallpaper_poster_and_even_surface_wiring')

# 3. Frosted-glass wallpaperGeneration tracking wiring across Loader -> MainActivity -> ControlCenter & AllAppsDrawer
assert 'backdrop.prepare(ready,width,height,generation)' in loader_src \
    and 'host.onWallpaperGenerationChanged(generation)' in loader_src, \
    'WallpaperLoader must tag PreviewBackdrop with wallpaperGeneration and notify listeners'
assert 'controlCenter.onWallpaperGenerationChanged(generation)' in main_src \
    and 'drawer.notifyWallpaperChanged(generation)' in main_src, \
    'MainActivity must fan out wallpaperGeneration changes to ControlCenter and AllAppsDrawer'
assert 'versionTracker.needsRegeneration(wallpaperGeneration' in backdrop_src \
    and 'syncWallpaperGeneration(int wallpaperGeneration)' in backdrop_src, \
    'PreviewBackdrop must regenerate blurred bitmap whenever wallpaperGeneration changes'
assert 'syncWallpaperGeneration(int generation)' in overview_src, \
    'OverviewRenderer must propagate wallpaperGeneration to PreviewBackdrop'
assert 'backdropTracker.onGenerationChanged(wallpaperGeneration)' in cc_src \
    and 'backdropTracker.needsRegeneration(gen' in cc_src, \
    'ControlCenter must track wallpaperGeneration and regenerate blur on change'
assert 'backdropTracker.onGenerationChanged(wallpaperGeneration)' in drawer_src \
    and 'backdropTracker.needsRegeneration(gen' in drawer_src, \
    'AllAppsDrawer must track wallpaperGeneration and regenerate blur on change'
print('PASS frosted_glass_wallpaper_generation_wiring')
