# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for M3 PerformanceTier auto-detection, manual override, rendering gates, and backup rules."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/performance-tier'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/PerformanceTier.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/PreviewPreferences.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeAppearanceCache.java',
    ROOT / 'scripts/PerformanceTierChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.PerformanceTierChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert 'appearanceCache.shadowLayers' in home_src, 'HomeView must gate shadow bitmaps on appearanceCache.shadowLayers'
assert 'appearanceCache.depthLayerEnabled' in home_src, 'HomeView must gate 3D thickness layer on appearanceCache.depthLayerEnabled'
assert 'appearanceCache.sheenEnabled' in home_src, 'HomeView must gate sheen on appearanceCache.sheenEnabled'
assert 'appearanceCache.parallaxEnabled' in home_src, 'HomeView must gate parallax on appearanceCache.parallaxEnabled'
assert 'appearanceCache.effectiveLaunchTransitionEnabled()' in home_src, 'HomeView must gate launch transition on performance tier'
assert 'appearanceCache.snapFocusScale' in home_src, 'HomeView must snap focus scale directly to target on smooth tier'

backup_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/BackupStore.java').read_text(encoding='utf-8')
assert 'performance_tier_auto' not in backup_src, 'BackupStore must never include auto-detected performance tier group'
assert 'PerformanceTier.PREF_OVERRIDE' in backup_src, 'BackupStore must skip non-overridden auto value when capturing'

main_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/MainActivity.java').read_text(encoding='utf-8')
resolve_idx = main_src.index('PerformanceTier.resolveAndPersistFreshInstall(')
identity_idx = main_src.index('"identity_v06"')
assert resolve_idx < identity_idx, \
    'MainActivity must persist fresh-install marker at start of onCreate before writing home preferences'
assert 'PerformanceTier.readCachedOrInitialFallback(this, freshInstallForPerf)' in main_src, \
    'MainActivity must preserve Quality-first auto tier on upgrade installs using persisted fresh flag'
assert 'PerformanceTier.shouldProbeHardwareAutoTier(performanceAutoPrefs(), freshInstallForPerf)' in main_src, \
    'MainActivity must probe GLES on fresh installs even after cold-start watchdog recreate()'
on_create_idx = main_src.index('void onCreate(')
first_frame_idx = main_src.index('void onHomeFirstFrameDrawn()')
probe_idx = main_src.index('PerformanceTier.probeGlesRenderer()')
assert resolve_idx > on_create_idx and probe_idx > first_frame_idx and first_frame_idx > on_create_idx, \
    'MainActivity must defer PerformanceTier.probeGlesRenderer() until after first frame (onHomeFirstFrameDrawn)'
assert 'PerformanceTier.detectAndPersistFirstLaunch' in main_src, 'MainActivity must persist first-launch auto detection'
print('PASS performance_tier_source_wiring')
