"""Read-only, scoped OS3 AIDL preflight for the CPH2841 canoe build."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

from stage_codec2 import (AUDIO_SHA, CROSS_SHA, DONORS, HAL, INVENTORY, MEDIA_POLICY,
                          REPO, blueprint, library_pins, merge_codec_entrypoint,
                          validate_service_metadata, DEMAND_OPTIONS)

DONOR = DONORS[3]
INSTANCE = HAL + "." + DONOR.instance
BUILD = "CPH2841_17.0.1.200(EX01)"
ENTRY = "etc/media_codecs_canoe_v2.xml"
POLICY = "etc/seccomp_policy/" + MEDIA_POLICY
STOCK = "4042894974a64bc2bf6b0c1e1549369fb2cdc83b76cd9c2d1e9d8d168b3f5683"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def patterns(xml, level):
    root = ET.fromstring(xml)
    if (root.tag != "compatibility-matrix" or root.get("type") != "framework"
            or root.get("level") != level):
        raise ValueError("Unexpected framework matrix type or level")
    result = []
    for hal in root.findall(f"./hal[@format='aidl'][name='{HAL}']"):
        # AIDL defaults to V1. Only check coverage for this V1 launcher.
        versions = [v.text for v in hal.findall("version")] or ["1"]
        if not any(re.fullmatch(r"1(-[1-9][0-9]*)?", v) for v in versions):
            continue
        for iface in hal.findall("./interface[name='IComponentStore']"):
            result.extend(re.escape(v.text) for v in iface.findall("instance"))
            result.extend(v.text for v in iface.findall("regex-instance"))
    return sorted(set(result))


def capture(serial):
    def read(*args):
        return subprocess.run(["adb", "-s", serial, "shell", *args], check=True,
                              capture_output=True, timeout=15).stdout

    def prop(key):
        return read("getprop", key).decode().strip()

    if (prop("ro.build.display.id"), prop("ro.boot.product.vendor.sku"),
            prop("ro.media.xml_variant.codecs")) != (BUILD, "canoe", "_canoe_v2"):
        raise ValueError("Unexpected Oppo firmware, vendor SKU or codec variant")
    manifest = ET.fromstring(read("cat", "/vendor/etc/vintf/manifest_canoe.xml"))
    level = manifest.get("target-level")
    if manifest.get("type") != "device" or level != "202504":
        raise ValueError("Unexpected vendor manifest")
    matrix = "/system/etc/vintf/compatibility_matrix."
    entry = read("cat", "/vendor/" + ENTRY)
    if digest(entry) != STOCK:
        raise ValueError("Active codec XML differs from known stock input")
    files = {}
    for name in [POLICY, DONOR.init, DONOR.vintf, DONOR.codecs]:
        try:
            read("ls", "-d", "/vendor/" + name)
            files[name] = "present"
        except subprocess.CalledProcessError as exc:
            if b"No such file or directory" not in exc.stderr:
                raise
            files[name] = "absent"
    try:
        label = read("grep", "-F", INSTANCE, "/odm/etc/selinux/precompiled_service_contexts")
    except subprocess.CalledProcessError as exc:
        if exc.returncode != 1 or exc.stderr:
            raise
        label = b""
    labels = [line.split()[1] for line in label.decode().splitlines()
              if line.split()[0] == INSTANCE]
    status = read("service", "check", INSTANCE).decode().strip()
    if status not in (f"Service {INSTANCE}: found", f"Service {INSTANCE}: not found"):
        raise ValueError("Unknown service check result")
    includes = ET.fromstring(entry).findall(f"./Include[@href='{Path(DONOR.codecs).name}']")
    return dict(build=BUILD, level=level, selection=prop("media.c2.hal.selection"),
                stock_contains_include=len(includes) == 1,
                base=patterns(read("cat", matrix + level + ".xml"), level),
                extension=patterns(read("cat", matrix + "device.xml"), None),
                service_contexts=labels, live=status.endswith(": found"),
                entry_sha256=digest(entry), files=files)


def check_stage(stage):
    inv = json.loads((stage / "inventory.json").read_bytes())
    kind = inv["launcher"]
    if inv["donor_os"] != 3 or inv["instance"] != INSTANCE:
        raise ValueError("Expected OS3 default9")
    pins = {**DONOR.pins(), **library_pins(INVENTORY.read_text(), DONOR)}
    source = kind in ("aidl_source", "aidl_source_demand")
    if kind == "aidl_source_demand":
        rc = (stage / "proprietary" / DONOR.init).read_bytes()
        if not rc.endswith(DEMAND_OPTIONS) or digest(rc[:-len(DEMAND_OPTIONS)]) != DONOR.init_hash:
            raise ValueError("Unexpected on-demand init definition")
        pins[DONOR.init] = digest(rc)
    if source:
        del pins[DONOR.service]
        for name in ("aidl_service.cpp", "dolby_store.h"):
            if (stage / name).read_bytes() != Path(__file__).with_name(name).read_bytes():
                raise ValueError("Changed source " + name)
    else:
        pins[DONOR.service] = {"aidl_cross": CROSS_SHA, "aidl_cross_audio_v1": AUDIO_SHA}[kind]
    files = {name: stage / "proprietary" / name for name in pins}
    if pins != inv["files_sha256"] or any(digest(files[k].read_bytes()) != pins[k] for k in pins):
        raise ValueError("Unexpected staged inputs")
    validate_service_metadata(files, DONOR)
    # JSON sorts keys. Staging appends the cross launcher after the libraries.
    elf = inv["elf"]
    if not source:
        elf[DONOR.service] = elf.pop(DONOR.service)
    if set(elf) != {k for k in pins if k.startswith(("lib64/", "bin/"))}:
        raise ValueError("Inconsistent ELF inventory")
    if ((stage / "Android.bp").read_text() != blueprint(DONOR, elf, source, not source)
            or (stage / "product.mk").read_text() != "PRODUCT_PACKAGES += atmos_os3_codec2_service\n"):
        raise ValueError("Build rules differ from staged configuration")
    merged = (stage / "media_codecs.entrypoint.xml").read_bytes()
    include = f'    <Include href="{Path(DONOR.codecs).name}" />\n'.encode()
    if merged.count(include) != 1 or digest(merged.replace(include, b"")) != STOCK:
        raise ValueError("Expected only one include added to the stock canoe XML")
    if merge_codec_entrypoint(stage / "media_codecs.entrypoint.xml", Path(DONOR.codecs).name) != merged:
        raise ValueError("Missing top-level include")
    return kind, pins, digest(merged)


def compare(target, probe):
    if (target["build"] != BUILD or probe["build"] != BUILD or target["level"] != "202504"
            or target["entry_sha256"] != STOCK):
        raise ValueError("Inconsistent target inputs")
    declared = probe["stores"]["default9"]["declared"]
    if declared != ("default9" in probe["declared_instances"]):
        raise ValueError("Inconsistent discovery record")
    return {
        "aidl_selected": target["selection"] == "aidl",
        "matrix_covers_v1": any(re.fullmatch(p, "default9") for p in target["base"] + target["extension"]),
        "service_label": target["service_contexts"] == ["u:object_r:hal_codec2_service:s0"],
        "declared_at_discovery": declared,
        "live_at_capture": target["live"],
        "stock_contains_include": target["stock_contains_include"],
        **{k: target["files"][k] == "present" for k in (POLICY, DONOR.init, DONOR.vintf, DONOR.codecs)},
    }


def product_gaps(vendor, pins, merged):
    gaps = []
    for name, expected in {**pins, ENTRY: merged}.items():
        file = vendor / name
        if not file.is_file() or digest(file.read_bytes()) != expected:
            gaps.append(name)
    binary = vendor / DONOR.service
    if not binary.is_file() or not binary.stat().st_mode & 0o001 or not binary.stat().st_size:
        gaps.append("executable service")
    if not (vendor / POLICY).is_file() or not (vendor / POLICY).stat().st_size:
        gaps.append(POLICY)
    return sorted(gaps)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--capture", metavar="ADB_SERIAL")
    parser.add_argument("--stage", type=Path)
    parser.add_argument("--target", type=Path, default=REPO / "evidence/registration/target.json")
    parser.add_argument("--probe", type=Path, default=REPO / "evidence/discovery/validated.json")
    parser.add_argument("--vendor-out", type=Path)
    args = parser.parse_args()
    if args.capture:
        if args.stage or args.vendor_out:
            parser.error("capture runs separately from offline checks")
        print(json.dumps(capture(args.capture), indent=2, sort_keys=True))
        return 0
    if not args.stage:
        parser.error("supply --stage or --capture")
    kind, pins, merged = check_stage(args.stage)
    checks = compare(json.loads(args.target.read_bytes()), json.loads(args.probe.read_bytes()))
    result = dict(launcher=kind, merged_sha256=merged, stock=checks)
    if args.vendor_out:
        result["vendor_file_gaps"] = product_gaps(args.vendor_out, pins, merged)
    print(json.dumps(result, indent=2, sort_keys=True))
    if args.vendor_out:
        return 1 if result["vendor_file_gaps"] else 0
    return 0 if all(checks.values()) else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, KeyError, ET.ParseError, subprocess.SubprocessError) as exc:
        print(f"Invalid preflight input: {exc}", file=sys.stderr)
        sys.exit(2)
