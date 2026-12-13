# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for M1 focus parallax, optional underdamped bounce, and persistence sync."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/focus-parallax'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/MotionSpring.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/FocusParallax.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/PreviewPreferences.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeAppearanceCache.java',
    ROOT / 'scripts/FocusParallaxChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.FocusParallaxChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert 'focusParallax.impulse(' in home_src and 'focusParallax.step(' in home_src, 'HomeView must wire FocusParallax'
assert 'float parallaxEmphasis = isSelectedTile ? emphasis : 0f;' in home_src, \
    'HomeView must apply focusParallax only to the selected tile so outgoing tiles never jump'
assert 'setDampingRatio(focusDampingRatio)' in home_src, 'HomeView must apply focus damping ratio to emphasis springs'
panel_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/PersonalizationPanel.java').read_text(encoding='utf-8')
assert '"焦点弹性"' in panel_src and '"focus_damping_mode"' in panel_src, 'Magic Desktop must expose focus damping ChoiceMenu'
print('PASS focus_parallax_and_damping_source_wiring')
