# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for C3 experimental NotificationListener quick-revive policy, zero new permissions, and eval doc."""
import os
import subprocess
import xml.etree.ElementTree as ET
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/notification-revive'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/NotificationRevivePolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'scripts/NotificationReviveChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.NotificationReviveChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

# Verify AndroidManifest.xml added zero new permissions and PlaybackListenerService kept its existing binding only.
ANDROID_NS = '{http://schemas.android.com/apk/res/android}'
manifest = ET.parse(ROOT / 'app/src/main/AndroidManifest.xml').getroot()
expected_permissions = {
    'android.permission.ACCESS_NETWORK_STATE',
    'android.permission.ACCESS_WIFI_STATE',
    'android.permission.CHANGE_WIFI_STATE',
    'android.permission.CHANGE_WIFI_MULTICAST_STATE',
    'android.permission.ACCESS_FINE_LOCATION',
    'android.permission.MODIFY_AUDIO_SETTINGS',
    'android.permission.INTERNET',
    'android.permission.READ_EXTERNAL_STORAGE',
    'android.permission.RECEIVE_BOOT_COMPLETED',
    'android.permission.WRITE_SECURE_SETTINGS',
    'android.permission.FOREGROUND_SERVICE',
    'android.permission.REQUEST_DELETE_PACKAGES',
    'android.permission.REQUEST_INSTALL_PACKAGES',
}
actual_permissions = {el.get(ANDROID_NS + 'name') for el in manifest.findall('uses-permission')}
assert actual_permissions == expected_permissions, (
    f'C3 must not add any permissions: diff={actual_permissions ^ expected_permissions}'
)
services = {el.get(ANDROID_NS + 'name'): el.get(ANDROID_NS + 'permission')
            for el in manifest.findall('./application/service')}
assert services.get('.PlaybackListenerService') == 'android.permission.BIND_NOTIFICATION_LISTENER_SERVICE', (
    'PlaybackListenerService must keep its existing BIND_NOTIFICATION_LISTENER_SERVICE declaration'
)
print('PASS manifest_zero_new_permissions')

# Verify PlaybackListenerService wiring preserves existing 1500ms standby recovery and never touches other apps.
pls_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/PlaybackListenerService.java').read_text(encoding='utf-8')
assert 'NotificationRevivePolicy.isEnabled(' in pls_src, 'PlaybackListenerService must gate quickRevive on opt-in flag'
assert 'NotificationRevivePolicy.shouldTriggerQuickRevive(' in pls_src, 'PlaybackListenerService must apply all policy gates'
assert 'handler.postDelayed(recover, 1500);' in pls_src, 'Existing 1500ms standby recovery path must stay intact'
assert 'SystemIntegration.startRecovery(this);' in pls_src, 'Quick-revive must reuse existing RecoveryService'
assert 'onNotificationPosted' not in pls_src, 'PlaybackListenerService must never read ordinary notifications'
assert 'ENABLED_ACCESSIBILITY_SERVICES' not in pls_src, 'PlaybackListenerService must not write accessibility settings directly'

settings_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsScreen.java').read_text(encoding='utf-8')
assert 'case "notification_quick_revive":' in settings_src, 'SettingsScreen must expose default-OFF toggle'

# Verify evaluation document exists with clear boundaries and untested status.
doc_path = ROOT / 'docs/通知监听快速复活评估.md'
assert doc_path.exists(), 'C3 evaluation document docs/通知监听快速复活评估.md must exist'
doc = doc_path.read_text(encoding='utf-8')
for token in ('默认关闭', '不新增', '不触碰其他应用', 'PlaybackListenerService', 'RecoveryService', '待实测'):
    assert token in doc, f'Evaluation doc missing required coverage: {token}'
print('PASS notification_revive_wiring_and_doc')
