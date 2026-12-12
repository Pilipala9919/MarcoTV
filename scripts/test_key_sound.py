# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for F6 optional remote key sound effects (playSoundEffect + system touch sound gating)."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/key-sound'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/KeySoundPolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/PreviewPreferences.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeAppearanceCache.java',
    ROOT / 'scripts/KeySoundChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.KeySoundChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

policy_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/KeySoundPolicy.java').read_text(encoding='utf-8')
assert 'view.playSoundEffect(effect)' in policy_src, 'KeySoundPolicy must call view.playSoundEffect for navigation'
assert 'SoundEffectConstants.CLICK' in policy_src, 'KeySoundPolicy must use SoundEffectConstants.CLICK for confirm'
assert 'Settings.System.SOUND_EFFECTS_ENABLED' in policy_src, 'KeySoundPolicy must respect system touch sound setting'

home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert 'KeySoundPolicy.playNavigation(' in home_src, 'HomeView must play navigation key sounds on focus movement'
assert 'KeySoundPolicy.playClick(' in home_src, 'HomeView must play click key sounds on confirm'

cc_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/ControlCenter.java').read_text(encoding='utf-8')
assert 'KeySoundPolicy.playNavigation(' in cc_src, 'ControlCenter must play navigation key sounds on focus movement'
assert 'KeySoundPolicy.playClick(' in cc_src, 'ControlCenter must play click key sounds on confirm'

folder_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/FolderOverlay.java').read_text(encoding='utf-8')
assert 'KeySoundPolicy.playNavigation(' in folder_src, 'FolderOverlay must play navigation key sounds on focus movement'
assert 'KeySoundPolicy.playClick(' in folder_src, 'FolderOverlay must play click key sounds on confirm'
dispatch_block = folder_src[folder_src.index('public boolean dispatchKeyEvent('):folder_src.index('private final class FolderTileView')]
tile_block = folder_src[folder_src.index('private final class FolderTileView'):]
assert 'KeySoundPolicy.playNavigation(' not in dispatch_block, 'FolderOverlay.dispatchKeyEvent must not play navigation sound via findFocus diff'
assert 'setOnFocusChangeListener' in tile_block and 'KeySoundPolicy.playNavigation(' in tile_block, \
    'FolderTileView must play navigation key sound inside OnFocusChange callback'

settings_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsScreen.java').read_text(encoding='utf-8')
assert 'case "key_sound_enabled":' in settings_src, 'SettingsScreen must handle key_sound_enabled toggle'
print('PASS key_sound_source_wiring')
