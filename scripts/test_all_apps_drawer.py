# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for V4 fullscreen 6-column 16:9 All Apps drawer and DrawerHomeChecks sync."""
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/all-apps-drawer'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/AllAppsDrawerModel.java',
    ROOT / 'scripts/AllAppsDrawerChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.AllAppsDrawerChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

drawer_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/AllAppsDrawer.java').read_text(encoding='utf-8')
assert '.fullscreen()' in drawer_src, 'AllAppsDrawer must render fullscreen, not card dialog'
assert 'drawBackdrop(canvas, DesignTokens.DRAWER_BACKDROP_DIM)' in drawer_src, 'AllAppsDrawer must draw blurred wallpaper + 60% dim'
assert 'TileComposer.composeAsync' in drawer_src and 'TileComposer.cacheKey' in drawer_src, 'AllAppsDrawer must reuse V2 TileComposer tiles'
assert 'new ChoiceMenu(' in drawer_src and 'KeyEvent.KEYCODE_MENU' in drawer_src, 'AllAppsDrawer must open ChoiceMenu on Menu key'
assert 'setPositiveButton' not in drawer_src and 'setNeutralButton' not in drawer_src and 'setNegativeButton' not in drawer_src, \
    'AllAppsDrawer must remove bottom full-width buttons'
assert 'host.navigator.managePackage(' in drawer_src, 'AllAppsDrawer must preserve long-press manage/uninstall/add-to-home flow'
entry_block = drawer_src[drawer_src.index('static final class Entry'):drawer_src.index('int dp(')]
assert 'Bitmap' not in entry_block, 'AllAppsDrawer.Entry must not hold per-entry Bitmap references'
cell_block = drawer_src[drawer_src.index('final class TileCellView'):]
assert 'BitmapShader' not in cell_block and 'shaderBitmap' not in cell_block, \
    'TileCellView must not retain strong BitmapShader/Bitmap copies per cell'
assert 'ArtworkCache.get(' in drawer_src, 'AllAppsDrawer must reuse shared ArtworkCache'
assert 'AllAppsDrawerModel.lowMemoryTileCacheCapacity(' in drawer_src, \
    'AllAppsDrawer must size low-memory cache by tile slot count (>= 1 screen + prev/next row)'
assert '4 * 1024 * 1024' not in drawer_src, 'AllAppsDrawer must not use fixed 4MB byte cap for low-RAM fallback'
assert 'AllAppsDrawerModel.isCellVisibleInViewport(' in drawer_src and 'AllAppsDrawerModel.canDispatchArtworkRequest(' in drawer_src, \
    'AllAppsDrawer must gate scrolling artwork requests to visible cells with bounded concurrency'
assert 'scrollView.setScrollListener(this::scheduleVisibleArtworkLoads)' in drawer_src, \
    'AllAppsDrawer must schedule visible artwork loads on scroll'
# Verify artworkKey is NEVER assigned inside background host.loader.execute lambdas
loader_block = drawer_src[drawer_src.index('host.loader.execute(() -> {', drawer_src.index('void requestArtworkIfNeeded(')):
                          drawer_src.index('private void rebuildGrid(')]
# Only main-thread applyEntryKeysOnMainThread inside host.handler.post may write e.artworkKey
assert 'e.artworkKey =' not in loader_block, 'AllAppsDrawer must never write e.artworkKey on background loader thread'
scan_block = drawer_src[drawer_src.index('private void prepareEntryScanMetadata('):drawer_src.index('private void resolveEntryArtworkKeysOnMainThread(')]
assert 'e.artworkKey =' not in scan_block, 'AllAppsDrawer initial background scan must not write e.artworkKey off main thread'
print('PASS all_apps_drawer_source_wiring')

checks_src = (ROOT / 'scripts/DrawerHomeChecks.java').read_text(encoding='utf-8')
assert 'drawer_has_six_columns' in checks_src and 'AllAppsDrawerModel.COLUMNS' in checks_src, \
    'DrawerHomeChecks must assert 6-column fullscreen drawer'
assert 'drawer_packages_unique' in checks_src and 'drawer_names_visible' in checks_src \
    and 'drawer_cells_focusable' in checks_src and 'drawer_right_navigation_points_to_next' in checks_src \
    and 'drawer_back_skips_loading_page' in checks_src, \
    'DrawerHomeChecks must retain and update all existing drawer assertions'
print('PASS drawer_home_checks_synchronized')
