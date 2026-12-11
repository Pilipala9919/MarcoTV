# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for C1 compatibility matrix document integrity and diagnostic matrix row generator."""
import re
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/compat-matrix'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/CompatibilityMatrixFormatter.java',
    ROOT / 'scripts/CompatibilityMatrixChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.CompatibilityMatrixChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

# Parse docs/兼容性矩阵.md and enforce strict C1 matrix rules
matrix_path = ROOT / 'docs/兼容性矩阵.md'
assert matrix_path.is_file(), 'docs/兼容性矩阵.md must exist'
lines = [ln.strip() for ln in matrix_path.read_text(encoding='utf-8').splitlines() if ln.strip().startswith('|')]
assert len(lines) >= 4, 'Compatibility matrix must contain header, separator, MiTV-ASTP0 row, and placeholder rows'

def parse_cols(line):
    return [c.strip() for c in line.strip('|').split('|')]

header = parse_cols(lines[0])
expected_cols = ['安装', '默认桌面', 'Home 守护', '开机', '唤醒', '动态壁纸', '最近任务', '投屏', '控制中心音量/亮度']
assert len(header) == 10 and header[1:] == expected_cols, f'Unexpected matrix columns: {header}'

ALLOWED_PREFIXES = ('✅ 实测', '⚠️ 部分', '❌ 不可用', '— 未测')
VERSION_DATE_RE = re.compile(r'\(\d+\.\d+\.\d+,\s*\d{4}-\d{2}-\d{2}\)$')

astp0_rows = 0
other_rows = 0
for line in lines[2:]:
    cols = parse_cols(line)
    assert len(cols) == 10, f'Matrix row does not have 10 columns: {line}'
    device = cols[0]
    statuses = cols[1:]
    if 'MiTV-ASTP0' in device:
        astp0_rows += 1
        for cell in statuses:
            assert any(cell.startswith(p) for p in ALLOWED_PREFIXES), f'Invalid cell status: {cell}'
            if cell != '— 未测':
                assert VERSION_DATE_RE.search(cell), f'Tested cell must include (version, YYYY-MM-DD): {cell}'
        # Unverified items on MiTV-ASTP0 must stay untested
        assert statuses[7] == '— 未测', 'MiTV-ASTP0 投屏 must remain — 未测'
        assert statuses[8] == '— 未测', 'MiTV-ASTP0 控制中心音量/亮度 must remain — 未测'
    else:
        other_rows += 1
        for cell in statuses:
            assert cell == '— 未测', f'Non-MiTV-ASTP0 row must only contain "— 未测", got "{cell}" in {device}'

assert astp0_rows == 1 and other_rows >= 3, f'Expected 1 MiTV-ASTP0 row and >=3 untested rows, got {astp0_rows}/{other_rows}'
print(f'PASS docs_compat_matrix_strict_evidence ({astp0_rows} tested baseline row, {other_rows} untested rows)')

health_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HealthPanel.java').read_text(encoding='utf-8')
assert '"生成矩阵行"' in health_src and 'CompatibilityMatrixFormatter.formatSnippet' in health_src, \
    'HealthPanel must wire 生成矩阵行 button using CompatibilityMatrixFormatter'
print('PASS health_panel_matrix_row_wiring')
