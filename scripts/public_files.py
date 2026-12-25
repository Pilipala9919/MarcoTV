# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Explicit public-source allowlist shared by packaging and release checks."""
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1]
ROOT_FILES=['README.md','LICENSE','NOTICE','assets-notes.md','.gitignore',
            'CONTRIBUTING.md','SECURITY.md','CHANGELOG.md','AGENTS.md']
SCRIPT_FILES=['bootstrap.py','build.py','setup_system.py','start_task_bridge.py','test_offline.py','test_ambient_weather.py','AmbientWeatherChecks.java','test_motion.py','test_core_consistency.py','CoreConsistencyChecks.java','test_motion_lifecycle.py','MotionLifecycleChecks.java',
              'test_restricted.py','test_home_auto.py','HomeAutoChecks.java','HomeSnapshotChecks.java','test_home_guide.py','HomeGuideChecks.java','test_home_brand_strategy.py','HomeBrandStrategyChecks.java',
              'LocalAdbWireChecks.java','test_feedback.py','FeedbackPolicyChecks.java','test_feedback_transport.py','FeedbackTransportChecks.java','FeedbackDeviceChecks.java',
              'MotionSpringChecks.java','public_files.py','check_release.py','package.py','measure_memory.py','test_release_tools.py','test_device_regressions.py','DeviceRegressionChecks.java','FeatureRegressionChecks.java','SettingsMigrationChecks.java','test_settings.py','test_updates.py','UpdatePolicyChecks.java','UpdateDeviceChecks.java','make_update_feed.py','package_mirror.py','AppearanceDeviceChecks.java','PhoneDeviceChecks.java','PhoneHttpChecks.java','test_phone_http.py',
              'CastProtocolChecks.java','test_cast_protocol.py','TaskBridgeCompatChecks.java','test_task_bridge.py','package_wallpapers.py','WallpaperCatalogChecks.java','test_wallpapers.py','DesignTokensChecks.java','test_design_tokens.py','perf_sample.py','RenderCacheChecks.java','test_render_cache.py','AotCompilerChecks.java','test_aot_compiler.py','ControlCenterChecks.java','test_control_center.py','HomeHierarchyChecks.java','test_home_hierarchy.py','TileComposerChecks.java','test_tile_composer.py','HomeShelfScrollChecks.java','test_shelf_scroll.py','AllAppsDrawerChecks.java','test_all_apps_drawer.py','FocusParallaxChecks.java','test_focus_parallax.py','LaunchTransitionChecks.java','test_launch_transition.py','AutoLaunchChecks.java','test_auto_launch.py','InputSourceChecks.java','test_input_source.py','CompatibilityMatrixChecks.java','test_compat_matrix.py','StabilityGuardsChecks.java','test_stability_guards.py','PerformanceTierChecks.java','test_performance_tier.py','FolderChecks.java','test_folders.py','ShelfGroupChecks.java','test_shelf_groups.py','PhotoAndBingChecks.java','test_photo_bing.py','KeySoundChecks.java','test_key_sound.py','NotificationReviveChecks.java','test_notification_revive.py','RemoteNoticePolicyChecks.java','test_remote_notice.py','FocusAndTlsChecks.java','test_focus_and_tls.py','UpgradePlanChecks.java','test_upgrade_plan.py','release_local.ps1']

def source_files():
    files=[ROOT/name for name in ROOT_FILES]
    files.extend(ROOT/'scripts'/name for name in SCRIPT_FILES)
    files.extend(ROOT/'scripts'/name for name in ['bootstrap_lite.py','build_lite.py','test_lite.py','test_lite_device.py','test_lite_stability.py','test_drawer_home.py','DrawerHomeChecks.java','MotionDeviceChecks.java','test_ui_motion.py','HomeSetupChecks.java','HomeFlowChecks.java','HomeKeyServiceChecks.java','HomeSetupDeviceChecks.java','test_home_setup.py','test_home_setup_device.py'])
    for folder in ['app','lite','docs','.github','licenses','feedback']:
        files.extend(p for p in (ROOT/folder).rglob('*') if p.is_file() and '__pycache__' not in p.parts)
    files.extend(p for p in (ROOT/'installer').rglob('*') if p.is_file()
                 and p.suffix in {'.cs','.java','.py','.xml','.md','.json'}
                 and '__pycache__' not in p.parts)
    return sorted(files)

if __name__=='__main__':
    print('\n'.join(p.relative_to(ROOT).as_posix() for p in source_files()))
