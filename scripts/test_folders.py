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
assert 'FolderModel.MERGE_HOLD_MS' in mover_src, 'CardMover must use 600ms FolderModel.MERGE_HOLD_MS dwell before merge-ready'
assert 'createFolder(' in mover_src and 'addToFolder(' in mover_src, 'CardMover must persist merged folders into CardStore'
assert 'mergeTimeout' not in mover_src and 'isReadyToMerge' not in mover_src, \
    'CardMover must never auto-merge on a timer'
key_down_block = mover_src[mover_src.index('boolean keyDown('):mover_src.index('boolean swallowKeyUp(')]
swap_pos = key_down_block.index('Collections.swap(movingRow.tiles, from, to)')
dwell_pos = key_down_block.index('startDwell(from, dir)')
assert swap_pos < dwell_pos, 'CardMover.keyDown must immediately swap tiles before starting 600ms dwell timer'
assert 'cancelHover();' in key_down_block, 'CardMover.keyDown must cancel dwell/merge-ready on subsequent keys'
assert 'hoverMerge.confirmMerge(' in mover_src and 'confirmMerge(now);' in key_down_block, \
    'CardMover must merge only on explicit confirm key while merge-ready'
assert 'hoverMerge.cancelMergeReady(now)' in key_down_block, \
    'CardMover BACK while merge-ready must cancel merge-ready without abandoning the move'

main_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/MainActivity.java').read_text(encoding='utf-8')
pause_block = main_src[main_src.index('protected void onPause()'):main_src.index('protected void onStop()')]
assert 'home.mover.reset()' in pause_block, 'MainActivity.onPause must call mover.reset() to cancel pending move/merge timers'

home_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeView.java').read_text(encoding='utf-8')
assert 'drawFolderTileContent(' in home_src, 'HomeView must draw 2x2 thumbnail grid for folder tiles'
assert 'focusedTileScreenRect()' in home_src, 'HomeView must provide anchor rect for in-place folder overlay'
assert 'mover.isMergeReady()' in home_src, 'HomeView must show merge progress UI only after entering merge-ready'
assert '确定合并为文件夹 · 方向键继续移动' in home_src and 'mover.mergeTargetLabel()' in home_src, \
    'HomeView merge-ready hint must include target card name and manual confirm prompt'

backup_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/BackupStore.java').read_text(encoding='utf-8')
assert 'validFolderMembers' in backup_src and 'validFolderId' in backup_src, 'BackupStore must validate folder backup payloads'
assert 'FolderModel.migrateAndSanitize' in backup_src, 'BackupStore must run folder migration/sanitization after restore'
assert '"folder_missing_state"' not in backup_src, 'BackupStore must never include device-local folder_missing_state in backup groups'

stage_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/DesktopStage.java').read_text(encoding='utf-8')
assert 'FolderOverlay' in stage_src, 'DesktopStage must host FolderOverlay for in-place expansion'

store_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/CardStore.java').read_text(encoding='utf-8')
assert 'synchronized (FolderModel.FOLDER_LOCK)' in store_src, 'CardStore folder ops must synchronize on FolderModel.FOLDER_LOCK'
assert 'synchronized (FolderModel.FOLDER_LOCK)' in mover_src, 'CardMover folder writes must synchronize on FolderModel.FOLDER_LOCK'
assert 'FolderModel.MISSING_STATE_PREFS' in store_src, 'CardStore must store missing counts in local MISSING_STATE_PREFS'
for method_sig, next_sig in [
    ('void pinFirst(String id)', 'void unpin(String id)'),
    ('void unpin(String id)', 'void syncPinOrder(List<Tile> tiles)'),
    ('void syncPinOrder(List<Tile> tiles)', 'private static String removeOrder('),
]:
    block = store_src[store_src.index(method_sig):store_src.index(next_sig)]
    assert 'synchronized (FolderModel.FOLDER_LOCK)' in block, \
        f'CardStore.{method_sig} must synchronize on FolderModel.FOLDER_LOCK'

catalog_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/AppCatalog.java').read_text(encoding='utf-8')
assert 'FolderModel.shouldDisplayAsFolder(children.size())' in catalog_src, \
    'AppCatalog must not display folders with fewer than 2 visible members'
assert 'pruneUninstalledFolderMembers(' in catalog_src, \
    'AppCatalog must prune uninstalled members from stored folders'
assert 'getExternalStorageState()' in catalog_src and 'FolderModel.isExternalStorageMounted(' in catalog_src, \
    'AppCatalog must check external storage MOUNTED state before pruning folder members'
assert 'ai.storageUuid' in catalog_src and 'StorageManager' in catalog_src \
    and 'getStorageVolumes()' in catalog_src and 'FolderModel.isMemberVolumeMounted(' in catalog_src, \
    'AppCatalog must check member app storage volume (ApplicationInfo.storageUuid / StorageManager) before counting missing'
assert 'HomeSetup.currentBootRoundKey(' in catalog_src and 'SystemClock.elapsedRealtime()' in catalog_src, \
    'AppCatalog must pass monotonic elapsed time and boot round key to enforce 10m interval / cold-boot gating'
assert 'tvInputListNonEmpty' in catalog_src, \
    'AppCatalog must track whether TvInputManager returned a non-empty list'
assert 'removeUninstalledMember(pkg)' in main_src, \
    'MainActivity package removal receiver must strip uninstalled members from folders'
print('PASS folder_source_wiring')
