# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Exercise MarcoTV Protocol v1.0 framing, URI, state model, and real TLS loopback without Android."""
from pathlib import Path
import json
import os
import subprocess

ROOT = Path(__file__).resolve().parents[1]
CONFIG = ROOT / '.tools/toolchain.json'
JDK = Path(json.loads(CONFIG.read_text())['jdk'] if CONFIG.exists() else os.environ['JAVA_HOME'])
SUFFIX = '.exe' if os.name == 'nt' else ''
OUT = ROOT / 'build/remote-protocol-v1-checks'
OUT.mkdir(parents=True, exist_ok=True)

SOURCES = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsCatalog.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/SettingsTaxonomy.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/RemoteProtocolV1Codec.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/RemoteSelfSignedCert.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/RemoteSessionServer.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/RemoteTvStateModel.java',
    ROOT / 'scripts/RemoteProtocolV1Checks.java',
]

# RemoteControlManager.PREFS_NAME is referenced as a constant check; verify string match via tiny stub.
STUB = OUT / 'RemoteControlManager.java'
STUB.write_text(
    '// Copyright (C) 2026 Pilipala\n'
    '// SPDX-License-Identifier: GPL-3.0-only\n'
    'package com.pilipala.tvhome;\n'
    'final class RemoteControlManager {\n'
    '    static final String PREFS_NAME = "marco_remote_v1";\n'
    '}\n',
    encoding='utf-8',
)

subprocess.run(
    [str(JDK / ('bin/javac' + SUFFIX)), '-encoding', 'UTF-8', '--release', '8', '-Xlint:-options',
     '-d', str(OUT), str(STUB), *[str(p) for p in SOURCES]],
    check=True,
)
subprocess.run(
    [str(JDK / ('bin/java' + SUFFIX)), '-cp', str(OUT), 'com.pilipala.tvhome.RemoteProtocolV1Checks'],
    check=True,
)
