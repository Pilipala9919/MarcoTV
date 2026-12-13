# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for customizable Home shelf groups (add, delete, configure members, reorder)."""
import subprocess
from build import ROOT, JDK, executable

folder = ROOT / 'build/shelf-groups'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/ShelfGroupModel.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'scripts/ShelfGroupChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder), 'com.pilipala.tvhome.ShelfGroupChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
catalog_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/AppCatalog.java').read_text(encoding='utf-8')
nav_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsNavigator.java').read_text(encoding='utf-8')
screen_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsScreen.java').read_text(encoding='utf-8')
backup_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/BackupStore.java').read_text(encoding='utf-8')

assert '{"添加应用","分组管理",' in home_src, 'HomeView left drawer must start with 添加应用 followed by 分组管理'
assert 'host.navigator.shelfGroups()' in home_src, 'HomeView edgeAction must wire 分组管理 to shelfGroups()'
assert 'orderKey.startsWith("order_group:")' in home_src, 'HomeView must render custom group shelf icon and empty hint'
assert 'host.cards.shelfOrder()' in catalog_src and 'host.cards.customGroupIds()' in catalog_src, 'AppCatalog must assemble shelves in saved order including custom groups'
assert 'ShelfGroupModel.PREF_TV_ADD' in catalog_src and 'ShelfGroupModel.PREF_TV_REMOVE' in catalog_src, 'AppCatalog must apply My Apps membership overrides'
assert 'void shelfGroups()' in nav_src and 'configureGroupMembers(' in nav_src and 'assignTileToGroups(' in nav_src, 'SettingsNavigator must expose full group CRUD, member picker, and tile assignment'
assert '"shelf_groups"' in screen_src, 'SettingsScreen must wire shelf_groups summary and click action'
assert 'ShelfGroupModel.validOrder' in backup_src and 'ShelfGroupModel.validMembers' in backup_src, 'BackupStore must validate custom shelf group keys on restore'
print('PASS shelf_groups_source_wiring')
