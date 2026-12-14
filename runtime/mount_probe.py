"""Read-only ADB snapshots for the CPH2841. Optional inert, local MMRS marker ZIP."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import subprocess
import zipfile

from discovery import process_state, process_change, PROCESSES

BUILD = "CPH2841_17.0.1.200(EX01)"
STORE = "android.hardware.media.c2.IComponentStore/default9"
MARKER = "/vendor/etc/atmos_mmrs_probe.txt"
CONTENT = b"atmos_mmrs_probe v1\n"
PROPS = b"""id=atmos_mmrs_probe
name=Atmos vendor mount visibility test
version=1.0
versionCode=1
author=Local audio lab
description=One text marker under vendor/etc. No service, script, audio or policy changes.
"""


def marker_zip(output):
    with zipfile.ZipFile(output, "x") as archive:
        for name, data in [("module.prop", PROPS), ("system" + MARKER, CONTENT)]:
            info = zipfile.ZipInfo(name)
            info.create_system = 3
            info.external_attr = 0o100644 << 16
            archive.writestr(info, data)


def capture(serial):
    def shell(command):
        return subprocess.check_output(["adb", "-s", serial, "shell", command],
                                       text=True, timeout=25).strip()

    if (shell("getprop ro.build.display.id") != BUILD or shell("id -u") != "2000"
            or shell("getprop sys.boot_completed") != "1"):
        raise ValueError("Expected fully booted CPH2841 and ordinary ADB shell")
    before = process_state(shell)
    checks = {
        "manager": shell("dumpsys package me.weishu.kernelsu | sed -n 's/^ *versionName=//p'"),
        "vendor_target": shell("readlink /system/vendor"),
        "transport": shell("getprop media.c2.hal.selection"),
        "stock_hal": shell("getprop init.svc.vendor-qti-media-c2-hal-1-0"),
        "donor_init_state": shell("getprop init.svc.vendor-dolby-media-c2-hal") or None,
        "lab_init_state": shell("getprop init.svc.atmos-goldfish") or None,
        "context": shell("grep -F 'IComponentStore/default9 ' /odm/etc/selinux/precompiled_service_contexts"),
        "donor_executable_label": shell("grep -F 'c2-default-service-dax ' /vendor/etc/selinux/vendor_file_contexts"),
    }
    check = shell("service check " + STORE)
    if check not in ("Service " + STORE + ": found", "Service " + STORE + ": not found"):
        raise ValueError("Unexpected service check result")
    checks["default9_live"] = check.endswith(": found")
    paths = [MARKER, "/vendor/etc/media_codecs_canoe_v2.xml",
             "/vendor/etc/media_codecs_dolby_audio.xml",
             "/vendor/etc/init/vendor.dolby.media.c2-default-service-dax.rc",
             "/vendor/etc/vintf/manifest/vendor.dolby.media.c2-default-service-dax.xml",
             "/vendor/etc/seccomp_policy/android.hardware.media.c2-default-seccomp_policy"]
    files = {}
    for path in paths:
        value = shell(f"sha256sum {path} 2>&1 || true")
        if value.endswith("  " + path) and len(value.split()[0]) == 64:
            files[path] = value.split()[0]
        elif "No such file or directory" in value:
            files[path] = "absent"
        else:
            files[path] = "unknown"
    after = process_state(shell)
    if any(process_change(before, after, n) != "continuous" for n in PROCESSES):
        raise ValueError("Processes changed during collection. Retry once stable.")
    return {**after, "build": BUILD, "observed_utc": datetime.now(timezone.utc).isoformat(),
            "shell_view": checks, "files": files}


def compare(a, b):
    if a["build"] != BUILD or b["build"] != BUILD:
        raise ValueError("Wrong firmware")
    same = a["boot_hash"] == b["boot_hash"]
    if same and b["uptime_s"] <= a["uptime_s"]:
        raise ValueError("Expected distinct observations in chronological order")
    states = {name: process_change(a, b, name) for name in sorted(PROCESSES)}
    if not same:
        event = "different kernel boot"
    elif all(states[n] == "restarted" for n in ("zygote64", "system_server", "audioserver")):
        event = "framework and audio restarted on same kernel"
    elif all(s == "continuous" for s in states.values()):
        event = "no observed service restart"
    else:
        event = "partial or unknown restart"
    def marker(record):
        value = record.get("files", {}).get(MARKER, "unknown")
        if value == hashlib.sha256(CONTENT).hexdigest():
            return "visible"
        return value if value in ("unknown", "absent") else "unexpected content"
    def live(record):
        return record.get("shell_view", {}).get("default9_live", record.get("stores", {}).get("default9", {}).get("live"))
    return {"observation": event, "processes": states,
            "marker_in_shell": [marker(a), marker(b)],
            "default9_live_in_shell": [live(a), live(b)]}


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--serial")
    mode.add_argument("--compare", nargs=2, type=Path)
    mode.add_argument("--marker-zip", type=Path)
    args = parser.parse_args()
    if args.marker_zip:
        marker_zip(args.marker_zip)
    else:
        result = capture(args.serial) if args.serial else compare(
            *(json.loads(p.read_bytes()) for p in args.compare))
        print(json.dumps(result, indent=2, sort_keys=True))
