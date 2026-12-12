# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for M2 180ms app launch transition, failure fallback, and toggle sync."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/launch-transition'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/MotionSpring.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/LaunchTransitionModel.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/PreviewPreferences.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeAppearanceCache.java',
    ROOT / 'scripts/LaunchTransitionChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.LaunchTransitionChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

main_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/MainActivity.java').read_text(encoding='utf-8')
assert 'overridePendingTransition(0, 0)' in main_src, 'MainActivity must call overridePendingTransition(0, 0) on launch transition'
assert 'home.cancelLaunchTransition()' in main_src, 'MainActivity must restore state immediately on launch failure / lifecycle change'
assert 'protected void onStop()' in main_src and 'home.stopMotion(true);' in main_src, \
    'MainActivity must preserve dispatched launch transition in onPause and restore in onStop/onResume'
assert 'home.isFocusedHomeTile(tile)' in main_src, 'MainActivity must gate launch transition on exact focused home tile'
assert '暂时无法打开「' in main_src, 'MainActivity must retain existing launch failure error toast'
home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert 'entrance.snap(0);' in home_src and 'entrance.target(1);' in home_src, 'HomeView return entrance animation must remain intact'
assert 'launchTransition.isTarget(rowIndex, tileIndex)' in home_src and 'launchTransition.isTarget(tile.id)' not in home_src, \
    'HomeView must match launch transition target by (rowIndex, tileIndex) rather than tile.id'
assert 'LaunchTransitionModel.DISPATCH_WATCHDOG_TIMEOUT_MS' in home_src and 'armLaunchDispatchWatchdog()' in home_src, \
    'HomeView must arm 3s dispatch watchdog after launch transition dispatch'
assert 'launchTransition.expireDispatchWatchdogIfDue(' in home_src, \
    'HomeView must auto-restore dispatched launch transition after 3s timeout so keys never stay stuck'
print('PASS launch_transition_source_wiring')
