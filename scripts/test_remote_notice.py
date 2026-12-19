#!/usr/bin/env python3
# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Run host JVM checks for MarcoTV RemoteNoticePolicy."""

from __future__ import annotations

import hashlib
import os
import pathlib
import shutil
import subprocess
import sys
import tempfile
import urllib.request


ROOT = pathlib.Path(__file__).resolve().parents[1]
POLICY_SRC = ROOT / "app" / "src" / "main" / "java" / "com" / "pilipala" / "tvhome" / "RemoteNoticePolicy.java"
TEST_SRC = ROOT / "scripts" / "RemoteNoticePolicyChecks.java"
AOSP_JSON_DIR = ROOT.parent / "MarcoMovie" / "android-tv" / "tests" / "lib" / "aosp-json"
JSON_JAR = ROOT / ".tools" / "test-libs" / "json-20240303.jar"
JSON_JAR_URL = "https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar"
JSON_JAR_SHA256 = "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed"


def find_json_classpath() -> tuple[list[str], list[str]]:
    """Returns (extra_java_sources, extra_classpath_jars) for org.json."""
    if JSON_JAR.is_file():
        return ([], [str(JSON_JAR)])
    if AOSP_JSON_DIR.is_dir():
        srcs = sorted(str(p) for p in AOSP_JSON_DIR.rglob("*.java") if p.is_file())
        if srcs:
            return (srcs, [])
    JSON_JAR.parent.mkdir(parents=True, exist_ok=True)
    data = urllib.request.urlopen(JSON_JAR_URL, timeout=30).read()
    digest = hashlib.sha256(data).hexdigest()
    if digest != JSON_JAR_SHA256:
        raise RuntimeError(f"Unexpected json-20240303.jar sha256: {digest}")
    JSON_JAR.write_bytes(data)
    return ([], [str(JSON_JAR)])


def resolve_jdk_tool(name: str) -> str:
    try:
        from build import JDK, executable
        cand = executable(JDK / "bin", name)
        if cand.exists():
            return str(cand)
    except Exception:
        pass
    java_home = os.environ.get("JAVA_HOME", "").strip()
    if java_home:
        suffix = ".exe" if os.name == "nt" else ""
        cand = pathlib.Path(java_home) / "bin" / (name + suffix)
        if cand.is_file():
            return str(cand)
    found = shutil.which(name)
    if found:
        return found
    raise RuntimeError(f"{name} not found via toolchain.json, JAVA_HOME, or PATH")


def main() -> int:
    javac = resolve_jdk_tool("javac")
    java = resolve_jdk_tool("java")

    extra_srcs, extra_jars = find_json_classpath()
    with tempfile.TemporaryDirectory(prefix="marcotv-remote-notice-") as tmp:
        out_dir = pathlib.Path(tmp)
        cp = os.pathsep.join([str(out_dir), *extra_jars])
        cmd = [
            javac,
            "-encoding",
            "UTF-8",
            "-source",
            "8",
            "-target",
            "8",
            "-Xlint:-options",
            "-d",
            str(out_dir),
        ]
        if extra_jars:
            cmd.extend(["-cp", os.pathsep.join(extra_jars)])
        cmd.extend([*extra_srcs, str(POLICY_SRC), str(TEST_SRC)])
        subprocess.run(cmd, check=True)
        subprocess.run(
            [java, "-cp", cp, "com.pilipala.tvhome.RemoteNoticePolicyChecks"],
            check=True,
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
