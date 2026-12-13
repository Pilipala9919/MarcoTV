# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for brand-driven fullscreen Default Home setup dashboard and Android 10+ cmd role support."""
import re
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/home-brand-strategy'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeSetupPolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/OemLauncherExperimentPolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeDeviceGuide.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeBrandStrategy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeShellSetup.java',
    ROOT / 'scripts/HomeBrandStrategyChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.HomeBrandStrategyChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

view_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/DefaultHomeSetupView.java').read_text(encoding='utf-8')
panel_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/DefaultHomePanel.java').read_text(encoding='utf-8')
strategy_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeBrandStrategy.java').read_text(encoding='utf-8')

assert not re.search(r'0x[0-9A-Fa-f]{8}', view_src), 'DefaultHomeSetupView must use DesignTokens, zero hardcoded hex colors'
assert 'drawGlassMask(' in view_src and 'BackdropVersionTracker' in view_src, 'DefaultHomeSetupView must render frosted-glass backdrop synced with wallpaper generation'
assert '.fullscreen()' in panel_src and 'createDefaultHomeDashboard(' in panel_src, 'DefaultHomePanel must present fullscreen inline dashboard'
assert 'rebindGuardLocal(' in panel_src and 'runAutomaticInline(' in panel_src, 'DefaultHomePanel must execute local guard rebind and auto-setup inline without popup loops'
for name, src in [('DefaultHomeSetupView', view_src), ('HomeBrandStrategy', strategy_src)]:
    assert '可保证蓝牙' not in src and '蓝牙长按正常' not in src, f'{name} must not overclaim Bluetooth guarantee'
    assert '绝不黑屏' not in src, f'{name} must not promise 绝不黑屏'
    assert '不闪原厂桌面' not in src and '避免闪出原厂桌面' not in src and '避免闪现原厂桌面' not in src, f'{name} must not overclaim zero-flash'
print('PASS default_home_dashboard_source_invariants')
