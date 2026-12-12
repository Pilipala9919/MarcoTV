# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for V1 home visual hierarchy, clock default migration, and brand pill."""
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/home-hierarchy'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeHierarchyPolicy.java',
    ROOT / 'scripts/HomeHierarchyChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.HomeHierarchyChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

# Verify source integration points stay wired consistently across HomeView, ClockScene, MainActivity & Magic Desktop.
src = ROOT / 'app/src/main/java/com/pilipala/tvhome'
clock_src = (src / 'ClockScene.java').read_text(encoding='utf-8')
home_src = (src / 'HomeView.java').read_text(encoding='utf-8')
main_src = (src / 'MainActivity.java').read_text(encoding='utf-8')
panel_src = (src / 'PersonalizationPanel.java').read_text(encoding='utf-8')
phone_src = (src / 'PhoneManager.java').read_text(encoding='utf-8')

assert 'this(context,96);' in clock_src, 'ClockScene 1-arg constructor must keep Lite default 96'
assert 'prefs.getInt("clock_size",defaultClockSize)' in clock_src, 'ClockScene must read configurable defaultClockSize'
assert 'new ClockScene(host,HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE)' in home_src, 'HomeView must use V1 default clock size'
assert 'Typeface.create("sans-serif-medium", Typeface.NORMAL)' in home_src, 'HomeView must define Medium typeface for row titles'
assert 'HomeHierarchyPolicy.ROW_TITLE_SIZE, medium' in home_src, 'HomeView row titles must use 30px Medium'
assert 'HomeHierarchyPolicy.ROW_TITLE_OPACITY' in home_src, 'HomeView row titles must use 85% opacity'
assert 'HomeHierarchyPolicy.shouldDrawHeaderContainer(expand)' in home_src, 'HomeView must keep collapsed unfocused top-left brand transparent'
assert 'HomeHierarchyPolicy.collapsedBrandDarkInkWeight(brightHeader, expand)' in home_src, 'HomeView must adapt transparent brand ink on bright headers'
assert 'GLASS_BRAND_PILL_FILL' not in home_src, 'HomeView must not paint dark brand pill behind unfocused top-left button'
assert 'HomeHierarchyPolicy.CLOCK_SIZE_MIGRATION_KEY' in main_src, 'MainActivity must run one-time clock_size migration'
assert '"始终显示名称（55%）"' in panel_src, 'Magic Desktop must provide 55% label quick preset'
assert 'HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE' in panel_src, 'Magic Desktop clock_size slider must default to 68'
assert 'HomeHierarchyPolicy.DEFAULT_CLOCK_SIZE' in phone_src, 'PhoneManager DEFAULTS must match V1 clock default'
print('PASS home_hierarchy_source_wiring')
