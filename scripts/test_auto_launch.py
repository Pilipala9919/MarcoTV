# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for F2 boot / wake auto-launch target policy and wiring."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/auto-launch'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/AutoLaunchPolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'scripts/AutoLaunchChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.AutoLaunchChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

boot_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/BootReceiver.java').read_text(encoding='utf-8')
assert 'AutoLaunchPolicy.EXTRA_BOOT_LAUNCH' in boot_src and 'AutoLaunchPolicy.markBootPending' in boot_src \
    and 'elapsedRealtime()' in boot_src, \
    'BootReceiver must tag boot auto-launch round with SystemClock.elapsedRealtime()'
main_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/MainActivity.java').read_text(encoding='utf-8')
assert 'AutoLaunchPolicy.DELAY_MS' in main_src and 'AutoLaunchPolicy.clearIfPackageUninstalled' in main_src, \
    'MainActivity must delay 1.5s after first frame and auto-clear on uninstall'
assert 'AutoLaunchPolicy.consumeBootLaunchExtra(' in main_src and 'AutoLaunchPolicy.consumePendingBoot(' in main_src, \
    'MainActivity must check CONSUMED_BOOT_ROUND before EXTRA_BOOT_LAUNCH and enforce 120s boot pending window'
backup_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/BackupStore.java').read_text(encoding='utf-8')
assert 'AutoLaunchPolicy.shouldExcludeFromBackup(' in backup_src and 'AutoLaunchPolicy.sanitizeRestoredTarget(' in backup_src, \
    'BackupStore must exclude KIND_INPUT auto_launch from backup and validate restored targets'
nav_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsNavigator.java').read_text(encoding='utf-8')
assert 'AutoLaunchPolicy.menuLabel(' in nav_src and 'void autoLaunchSettings()' in nav_src, \
    'SettingsNavigator must expose long-press menu item and settings cancellation page'
print('PASS auto_launch_source_wiring')
