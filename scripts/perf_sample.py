# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Read-only frame timing and memory sampler over ADB for three fixed Marco TV scenarios.

Device serials and local addresses are never written to the output report.
"""
import argparse
import json
import math
import re
import subprocess
import time
from datetime import datetime, timezone
from pathlib import Path

PACKAGE = "com.pilipala.tvhome"
JANK_THRESHOLD_MS = 16.6667


def percentile(sorted_values, pct):
    if not sorted_values:
        return None
    if len(sorted_values) == 1:
        return round(sorted_values[0], 3)
    rank = (pct / 100.0) * (len(sorted_values) - 1)
    lo = int(math.floor(rank))
    hi = int(math.ceil(rank))
    if lo == hi:
        return round(sorted_values[lo], 3)
    frac = rank - lo
    return round(sorted_values[lo] + (sorted_values[hi] - sorted_values[lo]) * frac, 3)


def parse_framestats(text):
    """Parse `dumpsys gfxinfo <pkg> framestats` CSV section with summary-line fallback."""
    durations_ms = []
    in_profile = False
    header_map = {}

    for raw in text.splitlines():
        line = raw.strip()
        if line == "---PROFILEDATA---":
            in_profile = not in_profile
            header_map = {}
            continue
        if not in_profile or not line:
            continue
        cols = [c.strip() for c in line.rstrip(",").split(",")]
        if not header_map:
            for idx, name in enumerate(cols):
                header_map[name] = idx
            continue
        if "Flags" not in header_map or "IntendedVsync" not in header_map or "FrameCompleted" not in header_map:
            continue
        try:
            flags = int(cols[header_map["Flags"]])
            intended = int(cols[header_map["IntendedVsync"]])
            completed = int(cols[header_map["FrameCompleted"]])
        except (ValueError, IndexError):
            continue
        # Flags == 0 denotes a complete, non-outlier frame sample.
        if flags != 0 or intended <= 0 or completed <= intended:
            continue
        dur_ms = (completed - intended) / 1_000_000.0
        if 0.0 < dur_ms < 5000.0:
            durations_ms.append(dur_ms)

    summary = {
        "frame_count": len(durations_ms),
        "p50_ms": None,
        "p90_ms": None,
        "p95_ms": None,
        "janky_percent": None,
    }

    if durations_ms:
        durations_ms.sort()
        janky = sum(1 for d in durations_ms if d > JANK_THRESHOLD_MS)
        summary["p50_ms"] = percentile(durations_ms, 50)
        summary["p90_ms"] = percentile(durations_ms, 90)
        summary["p95_ms"] = percentile(durations_ms, 95)
        summary["janky_percent"] = round(janky * 100.0 / len(durations_ms), 2)

    # Supplement or fall back to Android's aggregate summary lines when framestats CSV is sparse.
    total_match = re.search(r"Total frames rendered:\s*(\d+)", text)
    janky_match = re.search(r"Janky frames:\s*(\d+)\s*\(([\d.]+)%\)", text)
    if total_match:
        summary["reported_total_frames"] = int(total_match.group(1))
    if janky_match:
        summary["reported_janky_frames"] = int(janky_match.group(1))
        summary["reported_janky_percent"] = float(janky_match.group(2))
        if summary["janky_percent"] is None:
            summary["janky_percent"] = float(janky_match.group(2))

    for label, key in (("50th percentile", "p50_ms"), ("90th percentile", "p90_ms"), ("95th percentile", "p95_ms")):
        m = re.search(rf"{label}:\s*([\d.]+)ms", text)
        if m and summary[key] is None:
            summary[key] = round(float(m.group(1)), 3)

    return summary


def parse_meminfo(text):
    values = {}
    for line in text.splitlines():
        match = re.match(r"\s*(TOTAL|Native Heap|Dalvik Heap|Graphics)\s+(\d+)\s+(\d+)\s+(\d+)", line)
        if match:
            name = match.group(1).lower().replace(" ", "_")
            values[name + "_pss_kb"] = int(match.group(2))
            values[name + "_private_kb"] = int(match.group(3)) + int(match.group(4))
    summary = re.search(r"TOTAL PSS:\s*(\d+)", text)
    if summary:
        values["total_pss_kb"] = int(summary.group(1))
    if "total_pss_kb" not in values:
        raise ValueError("No TOTAL PSS found; process may have exited or meminfo format changed")
    return values


def build_comparison(current_scenarios, previous_scenarios):
    deltas = {}
    for name, cur in current_scenarios.items():
        prev = previous_scenarios.get(name)
        if not prev:
            continue
        item = {}
        for metric in ("p50_ms", "p90_ms", "p95_ms", "janky_percent"):
            c_val = cur["frames"].get(metric)
            p_val = prev["frames"].get(metric)
            if c_val is not None and p_val is not None:
                item[metric + "_delta"] = round(c_val - p_val, 3)
        c_pss = cur["memory"].get("total_pss_kb")
        p_pss = prev["memory"].get("total_pss_kb")
        if c_pss is not None and p_pss is not None:
            item["total_pss_kb_delta"] = c_pss - p_pss
        deltas[name] = item
    return deltas


def run_adb_shell(adb, serial, *command, timeout=45):
    result = subprocess.run(
        [adb, "-s", serial, "shell", *command],
        capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=timeout,
    )
    if result.returncode != 0:
        raise RuntimeError(f"ADB command failed ({command[0]}); check device connection and authorization")
    return result.stdout


def sample_scenario(adb, serial, pkg, name, action):
    run_adb_shell(adb, serial, "dumpsys", "gfxinfo", pkg, "reset")
    started = time.monotonic()
    action()
    elapsed = round(time.monotonic() - started, 2)
    gfx_raw = run_adb_shell(adb, serial, "dumpsys", "gfxinfo", pkg, "framestats")
    mem_raw = run_adb_shell(adb, serial, "dumpsys", "meminfo", pkg)
    return {
        "elapsed_seconds": elapsed,
        "frames": parse_framestats(gfx_raw),
        "memory": parse_meminfo(mem_raw),
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--adb", default="adb", help="ADB executable path, or adb on PATH")
    parser.add_argument("--serial", required=True, help="Connected device serial or host:port")
    parser.add_argument("--package", default=PACKAGE, help="Target package name (default: com.pilipala.tvhome)")
    parser.add_argument("--output", type=Path, default=Path("build/perf-sample.json"))
    parser.add_argument("--compare", type=Path, help="Earlier report from the same device and conditions")
    args = parser.parse_args()

    pkg = args.package
    pkg_dump = run_adb_shell(args.adb, args.serial, "dumpsys", "package", pkg)
    ver_match = re.search(r"versionName=([^\s]+)", pkg_dump)
    if not ver_match:
        raise RuntimeError(f"Package {pkg} is not installed")
    pid_before = run_adb_shell(args.adb, args.serial, "pidof", pkg).strip()
    if not pid_before:
        raise RuntimeError("Open Marco TV on the home screen before sampling")

    def keyevent(code, pause_s):
        run_adb_shell(args.adb, args.serial, "input", "keyevent", str(code))
        time.sleep(pause_s)

    def scenario_idle():
        time.sleep(30.0)

    def scenario_focus_sweep():
        # 20 rapid horizontal focus switches: 10 right + 10 left (KEYCODE_DPAD_RIGHT=22, LEFT=21).
        for _ in range(10):
            keyevent(22, 0.12)
        for _ in range(10):
            keyevent(21, 0.12)
        time.sleep(1.0)

    def scenario_settings_toggle():
        # 5 open/close settings cycles (KEYCODE_MENU=82, KEYCODE_BACK=4).
        for _ in range(5):
            keyevent(82, 0.70)
            keyevent(4, 0.70)
        time.sleep(1.0)

    scenarios = {}
    for name, fn in (
        ("idle_30s", scenario_idle),
        ("focus_sweep_20", scenario_focus_sweep),
        ("settings_toggle_5", scenario_settings_toggle),
    ):
        print(f"Sampling scenario: {name} ...", flush=True)
        scenarios[name] = sample_scenario(args.adb, args.serial, pkg, name, fn)
        pid_now = run_adb_shell(args.adb, args.serial, "pidof", pkg).strip()
        if pid_now != pid_before:
            raise RuntimeError(f"Process restarted during {name}; discard sample and investigate")
        f = scenarios[name]["frames"]
        m = scenarios[name]["memory"]
        print(
            f"  {name}: P50={f['p50_ms']}ms P90={f['p90_ms']}ms P95={f['p95_ms']}ms "
            f"Janky={f['janky_percent']}% PSS={m['total_pss_kb']}KB",
            flush=True,
        )

    report = {
        "package": pkg,
        "version": ver_match.group(1),
        "date": datetime.now(timezone.utc).isoformat(),
        "scenarios": scenarios,
        "scope": "Fixed 3-scenario ADB sample only; compare strictly on the same device, wallpaper, and app count.",
    }
    if args.compare:
        previous = json.loads(args.compare.read_text(encoding="utf-8"))
        report["comparison"] = {
            "previous_version": previous.get("version"),
            "same_device_requires_operator_confirmation": True,
            "deltas": build_comparison(scenarios, previous.get("scenarios", {})),
        }

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Saved report: {args.output}")


if __name__ == "__main__":
    main()
