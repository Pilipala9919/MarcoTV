# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline verification for Scheme A Pixar 3D Christmas stage & P1/P2 desktop upgrade plan."""
import json
import shutil
import subprocess
from pathlib import Path
from build import ROOT, JDK, ANDROID, executable


def main():
    # 1. Verify Scheme A Pixar Christmas WebP assets, Santa hat badge, & canonical brand lockups
    xmas_dir = ROOT / 'app/src/main/assets/christmas'
    expected_webp = [
        'pine.webp', 'cards.webp', 'santa.webp', 'bokeh.webp',
        'pocket.webp', 'flap.webp', 'seal.webp', 'paper.webp',
        'santa_hat.webp', 'clock_bells.webp', 'clock_snowman.webp',
    ]
    total_bytes = 0
    for name in expected_webp:
        p = xmas_dir / name
        assert p.is_file() and p.stat().st_size > 1024, f'Missing or empty Pixar asset: {p}'
        header = p.read_bytes()[:12]
        assert header[:4] == b'RIFF' and header[8:12] == b'WEBP', f'Invalid WebP header in {p}'
        total_bytes += p.stat().st_size
    assert total_bytes <= 350 * 1024, f'Christmas WebP footprint exceeded 350 KiB: {total_bytes}'
    for brand_png in ['tv-wordmark-white.png', 'tv-wordmark-ink.png']:
        bp = ROOT / 'app/src/main/assets/brand' / brand_png
        assert bp.is_file() and bp.read_bytes()[:8] == b'\x89PNG\r\n\x1a\n', f'Missing brand lockup: {bp}'
    xmas_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/ChristmasThanksView.java').read_text(encoding='utf-8')
    assert 'smoothstep(0.58, 0.06' not in xmas_src, 'GLSL ES 1.00 requires edge0 < edge1 in smoothstep'
    assert '1.0 - smoothstep(0.06, 0.58, dist)' in xmas_src
    assert 'onWindowVisibilityChanged' in xmas_src and 'assetLock' in xmas_src
    print(f'PASS scheme_a_pixar_webp_and_brand_assets_verified ({total_bytes} bytes)')

    # 2. Verify P2 Marco Connect PWA manifest & auto-reconnect wiring
    manifest_path = ROOT / 'app/src/main/assets/phone/manifest.json'
    manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    assert manifest.get('display') == 'standalone' and manifest.get('start_url') == '/'
    index_html = (ROOT / 'app/src/main/assets/phone/index.html').read_text(encoding='utf-8')
    assert 'rel="manifest" href="/manifest.json"' in index_html
    assert 'apple-mobile-web-app-capable' in index_html
    assert '二维码有效期 5 分钟' not in index_html
    phone_js = (ROOT / 'app/src/main/assets/phone/phone.js').read_text(encoding='utf-8')
    assert 'resumeConnection' in phone_js and 'marco_pair_nonce' in phone_js
    assert "sessionStorage.removeItem('marco_pair_code')" in phone_js
    phone_mgr = (ROOT / 'app/src/main/java/com/pilipala/tvhome/PhoneManager.java').read_text(encoding='utf-8')
    assert '"/manifest.json"' in phone_mgr and 'application/manifest+json' in phone_mgr
    assert 'Max-Age=604800' in phone_mgr
    print('PASS p2_marco_connect_pwa_and_seamless_reconnect_verified')

    # 3. Compile and run JVM policy checks
    out = ROOT / 'build/upgrade-plan-checks'
    shutil.rmtree(out, ignore_errors=True)
    out.mkdir(parents=True, exist_ok=True)

    pkg = ROOT / 'app/src/main/java/com/pilipala/tvhome'
    sources = list(pkg.glob('*.java')) + list((ROOT / 'app/src/main/java/io/nayuki/qrcodegen').glob('*.java'))
    subprocess.run(
        [
            str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8',
            '-source', '8', '-target', '8', '-Xlint:-options',
            '-classpath', str(ANDROID), '-d', str(out),
            *map(str, sources),
            str(ROOT / 'scripts/UpgradePlanChecks.java'),
        ],
        check=True,
    )
    subprocess.run(
        [
            str(executable(JDK / 'bin', 'java')),
            '-cp', f'{out}{";" if shutil.os.name == "nt" else ":"}{ANDROID}',
            'com.pilipala.tvhome.UpgradePlanChecks',
        ],
        check=True,
    )


if __name__ == '__main__':
    main()
