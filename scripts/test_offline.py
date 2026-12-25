# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Unified offline verification runner for all host-side checks and release guards."""
from pathlib import Path
import subprocess
import sys
import time

ROOT = Path(__file__).resolve().parents[1]
SUITES = [
    'test_home_setup.py',
    'test_home_auto.py',
    'test_home_guide.py',
    'test_home_brand_strategy.py',
    'test_feedback.py',
    'test_feedback_transport.py',
    'test_motion.py',
    'test_motion_lifecycle.py',
    'test_core_consistency.py',
    'test_design_tokens.py',
    'test_render_cache.py',
    'test_aot_compiler.py',
    'test_control_center.py',
    'test_home_hierarchy.py',
    'test_tile_composer.py',
    'test_shelf_scroll.py',
    'test_all_apps_drawer.py',
    'test_focus_parallax.py',
    'test_launch_transition.py',
    'test_auto_launch.py',
    'test_input_source.py',
    'test_compat_matrix.py',
    'test_stability_guards.py',
    'test_performance_tier.py',
    'test_folders.py',
    'test_shelf_groups.py',
    'test_photo_bing.py',
    'test_key_sound.py',
    'test_notification_revive.py',
    'test_ambient_weather.py',
    'test_release_tools.py',
    'test_settings.py',
    'test_updates.py',
    'test_remote_notice.py',
    'test_focus_and_tls.py',
    'test_upgrade_plan.py',
    'test_wallpapers.py',
    'test_phone_http.py',
    'test_cast_protocol.py',
    'test_task_bridge.py',
    'test_restricted.py',
    'test_lite.py',
    'check_release.py',
]


def main():
    started = time.monotonic()
    for name in SUITES:
        t0 = time.monotonic()
        result = subprocess.run([sys.executable, str(ROOT / 'scripts' / name)], cwd=ROOT)
        elapsed = time.monotonic() - t0
        if result.returncode != 0:
            raise SystemExit(f'FAILED: {name} ({elapsed:.2f}s)')
        print(f'==> PASS {name} ({elapsed:.2f}s)', flush=True)
    total = time.monotonic() - started
    print(f'All {len(SUITES)} offline suites passed in {total:.2f}s.')


if __name__ == '__main__':
    main()
