# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for per-versionCode AOT speed compilation and status reporting."""
import os
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/aot-compiler'
folder.mkdir(parents=True, exist_ok=True)
stubs = {
    'com/pilipala/tvhome/Diagnostics.java': 'package com.pilipala.tvhome; final class Diagnostics { static void event(String e) {} }',
    'com/pilipala/tvhome/LocalAdbWire.java': '''package com.pilipala.tvhome;
import java.io.File;
import java.security.KeyPair;
final class LocalAdbWire {
    interface Status { void onStatus(String s); }
    static boolean hasKey(File f) { return false; }
    static KeyPair loadExistingKey(File f) throws Exception { return null; }
    static KeyPair key(File f) { return null; }
    void connect(String h, int p, KeyPair k, Status s) throws Exception {}
    void connectSilent(String h, int p, KeyPair k) throws Exception {}
    String shell(String cmd) throws Exception { return ""; }
    void close() {}
}''',
}
stub_files = []
for rel, content in stubs.items():
    p = folder / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(content, encoding='utf-8')
    stub_files.append(p)

sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/OemLauncherExperimentPolicy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/HomeShellSetup.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/AotCompiler.java',
    ROOT / 'scripts/AotCompilerChecks.java',
]
cp = os.pathsep.join([str(folder), str(ANDROID)])
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8', '-cp', cp, '-d', str(folder),
     *[str(s) for s in stub_files], *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', cp, 'com.pilipala.tvhome.AotCompilerChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
(folder / 'result.txt').write_text(result.stdout, encoding='utf-8')
print(result.stdout, end='')

aot_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/AotCompiler.java').read_text(encoding='utf-8')
assert 'LocalAdbWire.hasKey(' in aot_src, 'AotCompiler must require an existing home-setup key'
assert 'LocalAdbWire.loadExistingKey(' in aot_src and 'LocalAdbWire.key(' not in aot_src, \
    'AotCompiler must never generate a new ADB keypair in the background'
assert 'connectSilent(' in aot_src and 'wire.connect(' not in aot_src, \
    'AotCompiler must use connectSilent so signature rejection never pops up a public-key dialog'
assert 'store.localAdbAuthorized()' in aot_src, 'AotCompiler must require prior successful local ADB authorization'
update_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/UpdateManager.java').read_text(encoding='utf-8')
assert 'AotCompiler.triggerAsync(' in update_src, 'UpdateManager must trigger AOT through the gated AotCompiler.triggerAsync'
auth_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/LocalHomeAuthorizer.java').read_text(encoding='utf-8')
recent_src = (ROOT / 'app/src/main/java/com/pilipala/tvhome/RecentApps.java').read_text(encoding='utf-8')
assert 'AotCompiler.markLocalAdbAuthorized(' in auth_src and 'AotCompiler.markLocalAdbAuthorized(' in recent_src, \
    'LocalHomeAuthorizer and RecentApps must mark local ADB authorized only after shell authentication succeeds'
print('PASS aot_compiler_source_wiring')
