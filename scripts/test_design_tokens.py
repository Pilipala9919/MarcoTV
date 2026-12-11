# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for DesignTokens, brand naming consistency, and hex literal reduction."""
import re
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/design-tokens'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/DesignTokens.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeHeaderMenu.java',
    ROOT / 'scripts/DesignTokensChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.DesignTokensChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

# Verify hardcoded 8-digit hex literal count in the 5 first-wave UI files dropped by >=70% (baseline: 114 lines).
HEX_RE = re.compile(r'0x[0-9A-Fa-f]{8}')
targets = ['HomeView.java', 'SettingsScreen.java', 'TvDialog.java', 'PanelWindow.java', 'AllAppsDrawer.java']
baseline_lines = 114
matching_lines = 0
for name in targets:
    text = (ROOT / 'app/src/main/java/com/pilipala/tvhome' / name).read_text(encoding='utf-8')
    matching_lines += sum(1 for line in text.splitlines() if HEX_RE.search(line))
reduction = (baseline_lines - matching_lines) / baseline_lines
assert reduction >= 0.70, f'Expected >=70% hex literal reduction, got {matching_lines}/{baseline_lines} ({reduction:.1%})'
print(f'PASS hardcoded_hex_reduction ({baseline_lines} -> {matching_lines}, -{reduction:.1%})')
