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
