# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for F3 input source icons, backup allowlist, and documented OEM fallback Intents."""
import re
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/input-source'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/InputSourcePolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'scripts/InputSourceChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.InputSourceChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

policy_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/InputSourcePolicy.java').read_text(encoding='utf-8')
catalog_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/AppCatalog.java').read_text(encoding='utf-8')
guide_src = (ROOT / 'docs/使用说明.md').read_text(encoding='utf-8')
backup_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/BackupStore.java').read_text(encoding='utf-8')

components = re.findall(r'new FallbackCandidate\([^,]+,\s*"([^"]+)",\s*"([^"]+)"', policy_src)
assert len(components) >= 6, f'Expected OEM fallback candidates, found {len(components)}'
for pkg, cls in components:
    flat = f'{pkg}/{cls}'
    assert flat in catalog_src, f'AppCatalog comment missing OEM fallback Intent: {flat}'
    assert flat in guide_src, f'docs/使用说明.md missing OEM fallback Intent: {flat}'
assert '待实测' in catalog_src and '待实测' in policy_src and '待实测' in guide_src, \
    'OEM fallback Intents must be marked 待实测 in code comments and documentation'
assert 'if (inputs.tiles.isEmpty())' in catalog_src, 'OEM fallback probing must run only when TvInputManager list is empty'
assert 'InputSourcePolicy.isValidIconKey' in backup_src, 'BackupStore must validate backed up icon:<id> entries'
drawable_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/InputIconDrawable.java').read_text(encoding='utf-8')
draw_tile_fn = drawable_src[drawable_src.index('static void drawBadge('):drawable_src.index('static void drawGlyph(')]
assert 'new LinearGradient(' not in draw_tile_fn, 'InputIconDrawable must reuse cached unit gradients per frame'
assert 'drawPath(' not in drawable_src, 'InputIconDrawable must avoid per-frame PathCache misses'
assert 'TILE_CACHE' in drawable_src and 'new BitmapShader(' in drawable_src and 'setHasAlpha(false)' in drawable_src, \
    'InputIconDrawable must pre-render opaque cached input tile bitmaps to avoid per-frame vector/font GPU stalls'
print(f'PASS oem_fallback_intents_documented_and_marked_pending ({len(components)} intents)')
