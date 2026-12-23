"""Collect or compare non-root Codec2 observations for the Find X9 Ultra."""
import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
FIND_X9_ULTRA_MODELS = ("CPH2841", "PMA110")
PROCESSES = {"servicemanager", "vndservicemanager", "media.hwcodec", "media.swcodec",
             "mediaserver", "media.extractor", "audioserver", "system_server", "zygote64"}


def seconds(value):
    days, _, clock = value.rpartition("-")
    parts = list(map(int, clock.split(":")))
    if len(parts) not in (2, 3):
        raise ValueError(value)
    return int(days or 0)*86400 + sum(n * 60**i for i, n in enumerate(reversed(parts)))


def process_state(shell):
    # Linux stat field 22 is the process start time in ticks since kernel boot.
    # Remove PID and the parenthesized kernel name, which can contain spaces.
    choices = "|".join(sorted(PROCESSES))
    raw = shell(f"""
        cat /proc/uptime
        sha256sum /proc/sys/kernel/random/boot_id
        dumpsys audio | grep -A 10 "^[- ]*STREAM_MUSIC:" | grep "Devices:" | sed 's/^ *Devices: /route /'
        ps -A -o PID,ETIME,NAME -w | while read -r pid age name; do
            case "$name" in
                {choices})
                    start=$(sed 's/^.*) //' "/proc/$pid/stat" | cut -d " " -f20) || exit 1
                    echo "$name $pid $age $start" ;;
            esac
        done
    """)
    uptime, boot, *rows = raw.splitlines()
    processes = {}
    route = []
    for row in rows:
        if row.startswith("route "):
            route.extend(re.findall(r"([a-zA-Z0-9_]+)\([a-fA-F0-9x]+\)", row))
            continue
        name, pid, age, ticks = row.split()
        processes[name] = {"pid": int(pid), "age_s": seconds(age), "start_ticks": int(ticks)}
    if not re.fullmatch("[0-9a-f]{64}", boot.split()[0]) or not PROCESSES <= processes.keys():
        raise RuntimeError("Incomplete boot or process data. Retry after startup.")
    return {"boot_hash": boot.split()[0], "uptime_s": float(uptime.split()[0]),
            "processes": processes, "music_route": sorted(route) or None}


def collect(serial):
    def adb(*args):
        return subprocess.check_output(["adb", "-s", serial, *args], text=True, timeout=30).strip()

    def shell(cmd):
        return adb("shell", cmd)

    if shell("getprop ro.product.model") not in FIND_X9_ULTRA_MODELS or shell("id -u") != "2000":
        raise RuntimeError("Expected a Find X9 Ultra with an ordinary ADB shell")
    with tempfile.TemporaryDirectory() as build:
        subprocess.run(["bash", str(HERE / "build-discovery.sh"), build], check=True)
        before = process_state(shell)
        remote = shell("mktemp -d /data/local/tmp/audio-check.XXXXXXXX")
        if not re.fullmatch(r"/data/local/tmp/audio-check\.[a-zA-Z0-9]{8}", remote):
            raise RuntimeError("Unexpected temporary directory")
        try:
            adb("push", build+"/stores", build+"/probe.jar", remote+"/")
            raw = shell(f"cd {remote} && chmod 500 stores && chmod 400 probe.jar && "
                        "timeout 10 ./stores && CLASSPATH=$PWD/probe.jar timeout 12 app_process /system/bin Probe")
        finally:
            shell(f"rm -f {remote}/stores {remote}/probe.jar && rmdir {remote}")
        after = process_state(shell)
        if (before["boot_hash"] != after["boot_hash"] or before["music_route"] != after["music_route"]
                or any(process_change(before, after, name) != "continuous" for name in PROCESSES)):
            raise RuntimeError("Process or route changed during collection. Retry when stable.")
    declared, stores, decoders, direct = [], {}, {}, {}
    for line in raw.splitlines():
        if line.startswith("declared "):
            declared.append(line.split()[1])
        elif line.startswith("store "):
            _, name, known, live = line.split()
            stores[name] = {"declared": bool(int(known)), "live": bool(int(live))}
        elif " decoder=" in line:
            mime, codec = line.split(" decoder=", 1)
            decoders[mime] = None if codec == "null" else codec
        elif line.startswith("encoding "):
            _, encoding, support = line.split()
            direct[encoding] = {"direct=true": True, "direct=false": False}[support]
    if not decoders.get("audio/mp4a-latm") or "audio/eac3-joc" not in decoders or "18" not in direct:
        raise RuntimeError("Audio probe or AAC control failed")
    if len(stores) != 5 or not stores["default"]["live"] or not stores["default"]["declared"] or "default" not in declared:
        raise RuntimeError("Default Codec2 store control failed")
    return {**after, "observed_utc": datetime.now(timezone.utc).isoformat(),
            "build": shell("getprop ro.build.display.id"),
            "declared_instances": sorted(declared), "stores": stores, "decoders": decoders,
            "direct": direct, "apple_audio_check": bool(decoders["audio/eac3-joc"] or direct["18"])}


def process_change(before, after, name):
    old, new = (s["processes"].get(name) for s in (before, after))
    if not old or not new:
        return "observation missing"
    if before["boot_hash"] != after["boot_hash"]:
        return "different kernel boot"
    if old["pid"] != new["pid"]:
        return "restarted"
    if "start_ticks" not in old or "start_ticks" not in new:
        return "start time unknown"
    return "continuous" if old["start_ticks"] == new["start_ticks"] else "restarted"


def compare(before, after):
    same_boot = before["boot_hash"] == after["boot_hash"]
    elapsed = after["uptime_s"] - before["uptime_s"]
    if same_boot and elapsed < 0:
        raise ValueError("Snapshots are out of order")
    result = {"same_kernel_boot": same_boot, "processes": {}, "changes": {}}
    for name in sorted(before["processes"].keys() | after["processes"].keys()):
        result["processes"][name] = process_change(before, after, name)
    for key in ("build", "music_route", "declared_instances", "stores", "decoders", "direct", "apple_audio_check"):
        if before.get(key) != after.get(key):
            result["changes"][key] = {"before": before.get(key), "after": after.get(key)}
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--serial", help="explicit ADB serial for a new snapshot")
    mode.add_argument("--compare", nargs=2, type=Path, metavar=("BEFORE", "AFTER"))
    args = parser.parse_args()
    result = collect(args.serial) if args.serial else compare(*(json.loads(p.read_text()) for p in args.compare))
    print(json.dumps(result, indent=2, sort_keys=True))
