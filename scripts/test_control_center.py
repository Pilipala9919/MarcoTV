# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for Marco Control Center grid navigation, focus restore, brightness gating, and volume readback."""
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/control-center'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeHeaderMenu.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/ControlCenterModel.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'scripts/ControlCenterChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.ControlCenterChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

cc_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/ControlCenter.java').read_text(encoding='utf-8')
key_down = cc_src[cc_src.index('public boolean onKeyDown('):cc_src.index('public boolean onKeyUp(')]
key_up = cc_src[cc_src.index('public boolean onKeyUp('):cc_src.index('public boolean onTouchEvent(')]
assert 'ControlCenterModel.shouldPassThroughToSystem(keyCode)' in key_down and 'return false;' in key_down, \
    'ControlCenter.onKeyDown must return false for volume/mute/media keys'
assert 'ControlCenterModel.shouldPassThroughToSystem(keyCode)' in key_up and 'return false;' in key_up, \
    'ControlCenter.onKeyUp must return false for volume/mute/media keys'
poll_fn = cc_src[cc_src.index('private void sampleLiveStatus('):cc_src.index('private void sampleNetwork(')]
assert 'model.syncVolumeFromBackend();' in poll_fn, \
    'ControlCenter.sampleLiveStatus must sync volume from backend during polling'

main_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/MainActivity.java').read_text(encoding='utf-8')
open_cc = main_src[main_src.index('void openControlCenter()'):main_src.index('void openFolder(')]
assert 'home.resetKeyTrackingState()' in open_cc, \
    'MainActivity.openControlCenter must reset wakingKey/longPressed/menu flags on HomeView'
home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert 'keyWake.onWakeFromIdle(code)' in home_src and 'keyWake.consumeWakingKeyUp(code)' in home_src, \
    'HomeView must record waking keyCode and clear wakingKey on key-up'
assert 'keyWake.shouldIgnoreKeyDown(code, event.getRepeatCount())' in home_src, \
    'HomeView.onKeyDown must ignore auto-repeat events of waking key before release'
assert 'keyWake.shouldIgnoreKeyLongPress(code)' in home_src, \
    'HomeView.onKeyLongPress must ignore long-press of waking key before release'
assert 'shouldOpenFromTopBarUp(host.controlCenterEnabled(), row, event.getRepeatCount())' in home_src, \
    'HomeView must pass event.getRepeatCount() so held DPAD_UP auto-repeat does not open ControlCenter'
assert 'host.controlCenter.drawStatus(canvas,x,y,alpha)' in home_src, \
    'HomeView.wifiIcon must render iPhoneDuo-style status icon via ControlCenter.drawStatus'
assert 'controlCenter.resumeStatus()' in main_src and 'controlCenter.pauseStatus()' in main_src, \
    'MainActivity must start and stop ControlCenter status badge polling on resume/pause'

duo_dir = ROOT / 'app/src/main/assets/duo'
duo_names = [
    'auth', 'cast', 'fail', 'lan-recv', 'limited', 'off', 'pair',
    'pending', 'recv', 'saved', 'update', 'wifi', 'wired-auth', 'wired-pair', 'wired',
]
for icon_name in duo_names:
    asset = duo_dir / f'{icon_name}.png'
    assert asset.is_file() and asset.read_bytes().startswith(b'\x89PNG\r\n\x1a\n'), f'Missing valid PNG duo asset: {asset}'
print('PASS control_center_source_wiring')
