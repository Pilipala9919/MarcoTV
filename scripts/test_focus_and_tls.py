# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for focus-scale anti-clipping guards, Android 6-11 TLS compat, and persistent PhoneManager."""
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/focus-tls-checks'
folder.mkdir(parents=True, exist_ok=True)

sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/LegacyTlsCompat.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/TvFocusGuards.java',
    ROOT / 'scripts/FocusAndTlsChecks.java',
]

subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8',
     '-source', '8', '-target', '8', '-Xlint:-options',
     '-classpath', str(ANDROID), '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', f'{folder};{ANDROID}' if ';' in str(ANDROID) or ROOT.drive else f'{folder}:{ANDROID}',
     'com.pilipala.tvhome.FocusAndTlsChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
print(result.stdout, end='')

src_dir = ROOT / 'app/src/main/java/com/pilipala/tvhome'

# Guard 1: Focus-scaling UI containers must NEVER re-enable setClipChildren(true) or setClipToPadding(true).
NO_HARD_CLIP_FILES = [
    'SettingsScreen.java',
    'TvDialog.java',
    'WallpaperCenterDialog.java',
    'AllAppsDrawer.java',
    'AppLockPanel.java',
    'RemoteNoticeManager.java',
    'MotionScrollView.java',
    'ChristmasThanksView.java',
]
for name in NO_HARD_CLIP_FILES:
    content = (src_dir / name).read_text(encoding='utf-8')
    assert 'setClipChildren(true)' not in content, f'{name} must not enable setClipChildren(true)'
    assert 'setClipToPadding(true)' not in content, f'{name} must not enable setClipToPadding(true)'
print('PASS focus_containers_never_enable_hard_clipping')

# Guard 2: All HTTPS callers route through LegacyTlsCompat.configure(...) for Android 6-11 root CAs.
HTTPS_CALLERS = [
    'WeatherRepository.java',
    'RemoteNoticeManager.java',
    'BingWallpaperStore.java',
    'OnlineWallpaperStore.java',
    'UpdateManager.java',
    'FeedbackManager.java',
    'PhoneManager.java',
]
for name in HTTPS_CALLERS:
    content = (src_dir / name).read_text(encoding='utf-8')
    assert 'LegacyTlsCompat.configure(' in content, f'{name} must configure LegacyTlsCompat'
print('PASS all_https_callers_use_legacy_tls_compat')

# Guard 3: Marco Connect maintains persistent session (no 15-min idle cutoff) and cleans/restarts port cleanly.
phone_src = (src_dir / 'PhoneManager.java').read_text(encoding='utf-8')
idle_src = (src_dir / 'IdleController.java').read_text(encoding='utf-8')
assert '15 分钟未操作自动关闭' not in phone_src, 'PhoneManager must not auto-close after 15 minutes'
assert 'pairUntil' not in phone_src, 'PhoneManager must not passively expire active QR sessions'
assert 'authority="";' in phone_src.replace(' ', ''), 'PhoneManager.stop() must clear stale authority'
assert 'if(closed||server==null||authority.isEmpty())' in phone_src.replace(' ', ''), 'PhoneManager.qr() must auto-restart stopped server'
assert 'busyForIdle()' in phone_src and 'busyForIdle()' in idle_src, 'Persistent PhoneManager must not block TV idle screensaver when idle'
print('PASS persistent_marco_connect_and_idle_harmony')
