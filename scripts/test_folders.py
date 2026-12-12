# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for F4 Home Folders: 600ms hover-merge, 2x2 thumbnails, in-place overlay, and backup migration."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/folders'
folder.mkdir(parents=True, exist_ok=True)
sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/FolderModel.java',
    ROOT / 'scripts/FolderChecks.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', str(ANDROID), '-d', str(folder),
     *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(folder) + os.pathsep + str(ANDROID),
     'com.pilipala.tvhome.FolderChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

mover_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/CardMover.java').read_text(encoding='utf-8')
assert 'FolderModel.MERGE_HOLD_MS' in mover_src, 'CardMover must use 600ms FolderModel.MERGE_HOLD_MS'
assert 'createFolder(' in mover_src and 'addToFolder(' in mover_src, 'CardMover must persist merged folders into CardStore'

home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert 'drawFolderTileContent(' in home_src, 'HomeView must draw 2x2 thumbnail grid for folder tiles'
assert 'focusedTileScreenRect()' in home_src, 'HomeView must provide anchor rect for in-place folder overlay'

backup_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/BackupStore.java').read_text(encoding='utf-8')
assert 'validFolderMembers' in backup_src and 'validFolderId' in backup_src, 'BackupStore must validate folder backup payloads'
assert 'FolderModel.migrateAndSanitize' in backup_src, 'BackupStore must run folder migration/sanitization after restore'

stage_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/DesktopStage.java').read_text(encoding='utf-8')
assert 'FolderOverlay' in stage_src, 'DesktopStage must host FolderOverlay for in-place expansion'
print('PASS folder_source_wiring')
