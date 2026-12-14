#!/usr/bin/env python3
"""Stage one locally supplied Codec2 donor for an isolated Android build."""

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path
from xml.parsers import expat


REPO = Path(__file__).resolve().parent.parent
INVENTORY = REPO / "evidence/store/results.log"
HAL = "android.hardware.media.c2"
DEMAND_OPTIONS = b"    disabled\n    interface aidl android.hardware.media.c2.IComponentStore/default9\n"
CROSS_SHA = "b18ccede821426ddddb4605656d84e023414da10c45e469a4bb6f2983ab57560"
AUDIO_SHA = "8693bdfaaf3aa320872ce9d28febb0e6f4c088f0ad6f35416c4f7f3033759f01"
MEDIA_POLICY = "android.hardware.media.c2-default-seccomp_policy"
SYSTEM_LIBRARIES = {"libc.so", "libdl.so", "libm.so"}


@dataclass(frozen=True)
class Donor:
    version: int
    init_service: str
    instance: str
    library_count: int
    service: str
    vintf: str
    codecs: str
    service_hash: str
    init_hash: str
    vintf_hash: str
    codecs_hash: str

    @property
    def init(self):
        return f"etc/init/{Path(self.service).name}.rc"

    @property
    def module_prefix(self):
        return f"atmos_os{self.version}_"

    def pins(self):
        return {self.service: self.service_hash, self.init: self.init_hash,
                self.vintf: self.vintf_hash, self.codecs: self.codecs_hash}


# The process-local store test pinned each library. These four additional pins
# identify the service executable, init, VINTF and codec XML from each donor.
DONORS = {
    3: Donor(
        3, "vendor-dolby-media-c2-hal", "IComponentStore/default9", 9,
        "bin/hw/vendor.dolby.media.c2-default-service-dax",
        "etc/vintf/manifest/vendor.dolby.media.c2-default-service-dax.xml",
        "etc/media_codecs_dolby_audio.xml",
        "bed1d28a4f5f892d9e0297cf3ae1fa6fdaa1412d562d5d0e8a99e1c25d5edc7b",
        "d2281e995ec4ea54ad5a6d2d98b4e690c78af9be5af2123259d1f1dfa2417288",
        "335e923efaedfb3069008ca8e59e0dfaa0e8fd12f4ce96ee5b7bafdcbeeaf313",
        "c495a53384d7fbb218653baa393dbf59fdabf650717639a4579ed65ae16ca516",
    ),
    4: Donor(
        4, "vendor-mi-media-c2-hal", "IComponentStore/vendor0_software", 15,
        "bin/hw/vendor.hardware.media.c2.custom",
        "etc/vintf/manifest/media_c2_mi.xml",
        "etc/media_codecs_mi_c2_audio.xml",
        "c8af34f7e384a1d4e1403571f7fc538ec20495cd61a342cbfca23d9354a9c672",
        "3802d2433c283b4db3d31b616aa8fa07b65b17f7208a87562c41b49ca0e9e5a3",
        "8192d04fb103b95f8f17614e4d35d9097c522079b0d3039bfacb0ea73bea5360",
        "4ef3ffadee386a4fda2840a8f45c35e348de2c04ee6a14b29a43fe6f44f33368",
    ),
}


def library_pins(inventory, donor):
    pins = {}
    pattern = rf"^([a-f0-9]{{64}})[ \t]+os{donor.version}/([\w.@\-]+\.so)$"
    for digest, filename in re.findall(pattern, inventory, re.MULTILINE):
        relative = f"lib64/{filename}"
        if relative in pins:
            raise ValueError(f"duplicate OS{donor.version} inventory entry: {filename}")
        pins[relative] = digest
    if len(pins) != donor.library_count:
        raise ValueError(f"expected {donor.library_count} pinned OS{donor.version} libraries, found {len(pins)}")
    return pins


def copy_verified(vendor_root, stage, relative, expected, executable):
    source = (vendor_root / relative).resolve(strict=True)
    if vendor_root not in source.parents or not source.is_file():
        raise ValueError(f"expected a file within the donor vendor tree: {relative}")
    dest = stage / "proprietary" / relative
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, dest)
    actual = hashlib.sha256(dest.read_bytes()).hexdigest()
    if actual != expected:
        raise ValueError(f"SHA-256 mismatch for {relative}: expected {expected}, got {actual}")
    dest.chmod(0o700 if executable else 0o600)
    return dest


def inspect_elf(readelf, file, executable):
    try:
        result = subprocess.run(
            [readelf, "-W", "-h", "-l", "-d", str(file)],
            check=True, text=True, capture_output=True, env={**os.environ, "LC_ALL": "C"},
        ).stdout
    except subprocess.CalledProcessError as exc:
        raise ValueError(f"llvm-readelf failed for {file.name}: {exc.stderr.strip()}") from exc

    for field in (r"Class:\s+ELF64$", r"Machine:\s+AArch64$", r"Type:\s+DYN\b"):
        if not re.search(field, result, re.MULTILINE):
            raise ValueError(f"expected an AArch64 ELF64 dynamic object: {file.name}")
    sonames = re.findall(r"\(SONAME\)[^\n]+\[([^\]]+)\]", result)
    interpreters = re.findall(r"Requesting program interpreter: ([^\]]+)\]", result)
    if executable and (interpreters != ["/system/bin/linker64"] or sonames):
        raise ValueError(f"expected an Android arm64 executable: {file.name}")
    if not executable and (sonames != [file.name] or interpreters):
        raise ValueError(f"library SONAME does not match its filename: {file.name}")
    load_alignments = [int(line.split()[-1], 16) for line in result.splitlines()
                       if line.lstrip().startswith("LOAD ")]
    if not load_alignments:
        raise ValueError(f"ELF has no loadable segments: {file.name}")
    needed = re.findall(r"\(NEEDED\)[^\n]+\[([\w.@+\-]+\.so)\]", result)
    if not needed or len(needed) != result.count("(NEEDED)"):
        raise ValueError(f"could not inspect DT_NEEDED for {file.name}")
    return {"needed": needed, "min_load_alignment_bytes": min(load_alignments)}


def validate_service_metadata(files, donor):
    service_line = f"service {donor.init_service} /vendor/{donor.service}"
    definitions = [line for line in files[donor.init].read_text().splitlines() if line.startswith("service ")]
    if definitions != [service_line]:
        raise ValueError("unexpected donor init service declaration")

    manifest = ET.parse(files[donor.vintf]).getroot()
    matching = manifest.findall(f"./hal[@format='aidl'][name='{HAL}'][fqname='{donor.instance}']")
    if manifest.tag != "manifest" or manifest.get("type") != "device" or len(matching) != 1:
        raise ValueError("missing donor AIDL Codec2 instance in device VINTF fragment")

    codecs = ET.parse(files[donor.codecs]).getroot()
    joc = codecs.find("./Decoders/MediaCodec[@name='c2.dolby.eac3.decoder']/Type[@name='audio/eac3-joc']")
    if codecs.tag != "Included" or joc is None or joc.find("Limit[@name='sample-rate'][@ranges='48000']") is None:
        raise ValueError("missing 48 kHz JOC decoder entry in donor media codec XML")


def merge_codec_entrypoint(entrypoint, codecs_file):
    source = entrypoint.read_bytes()
    root = ET.fromstring(source)
    if root.tag != "MediaCodecs":
        raise ValueError("codec entrypoint must have a MediaCodecs root")
    include_path = f"./Include[@href='{codecs_file}']"
    includes = root.findall(include_path)
    if len(includes) > 1:
        raise ValueError(f"codec entrypoint already includes {codecs_file} more than once")
    if includes:
        return source

    parser = expat.ParserCreate()
    closing = -1

    def record_end(tag):
        nonlocal closing
        if tag == "MediaCodecs":
            closing = parser.CurrentByteIndex

    parser.EndElementHandler = record_end
    parser.Parse(source, True)
    if closing < 0 or not source[closing:].startswith(b"</MediaCodecs"):
        raise ValueError("codec entrypoint must have an explicit ASCII-compatible MediaCodecs closing tag")

    newline = b"\r\n" if b"\r\n" in source else b"\n"
    line_start = source.rfind(b"\n", 0, closing) + 1
    include = f'    <Include href="{codecs_file}" />'.encode("ascii") + newline
    if source[line_start:closing].strip():
        candidate = source[:closing] + newline + include + source[closing:]
    else:
        candidate = source[:line_start] + include + source[line_start:]
    if len(ET.fromstring(candidate).findall(include_path)) != 1:
        raise ValueError("could not verify the added codec include")
    return candidate


def blueprint(donor, elf, source=False, cross=False):
    modules = {Path(path).name: donor.module_prefix + Path(path).stem for path in elf if path.startswith("lib64/")}
    service_module = donor.module_prefix + "codec2_service"
    codecs_module = donor.module_prefix + "media_codecs"
    blocks = ["// Generated by stage_codec2.py. Built-in ELF checks stay enabled.\n"]
    if source:
        if donor.version != 3 or donor.service in elf:
            raise ValueError("AIDL source launcher requires the OS3 libraries only")
        store = modules["libcodec2_store_dolby.so"]
        required = [*sorted(modules.values()), codecs_module, MEDIA_POLICY]
        blocks.append(f"""cc_binary {{
    name: "{service_module}",
    stem: "{Path(donor.service).name}",
    defaults: ["libcodec2-aidl-defaults"],
    vendor: true,
    compile_multilib: "64",
    relative_install_path: "hw",
    srcs: ["aidl_service.cpp"],
    shared_libs: ["libavservices_minijail", "libbinder", "{store}"],
    init_rc: ["proprietary/{donor.init}"],
    vintf_fragments: ["proprietary/{donor.vintf}"],
    required: {json.dumps(required)},
}}
""")
    for path, metadata in elf.items():
        name = Path(path).name
        service = path == donor.service
        shared = [modules.get(dep, dep.removesuffix(".so")) for dep in metadata["needed"]
                  if dep not in SYSTEM_LIBRARIES]
        block = [
            "cc_prebuilt_binary {" if service else "cc_prebuilt_library_shared {",
            f"    name: {json.dumps(service_module if service else modules[name])},",
            f"    stem: {json.dumps(name if service else Path(path).stem)},",
            "    vendor: true,",
            "    compile_multilib: \"64\",",
            "    stl: \"none\",",
            "    strip: { none: true },",
            "    check_elf_files: true,",
            f"    srcs: {json.dumps(['proprietary/' + path])},",
            f"    shared_libs: {json.dumps(shared)},",
        ]
        if service:
            required = [*sorted(modules.values()), codecs_module]
            if cross:
                required.append(MEDIA_POLICY)
            block.extend([
                "    relative_install_path: \"hw\",",
                f"    init_rc: {json.dumps(['proprietary/' + donor.init])},",
                f"    vintf_fragments: {json.dumps(['proprietary/' + donor.vintf])},",
                "    required: [",
                *[f"        {json.dumps(module)}," for module in required],
                "    ],",
            ])
        blocks.append("\n".join([*block, "}", ""]))
    blocks.append(
        "prebuilt_etc {\n"
        f"    name: {json.dumps(codecs_module)},\n"
        "    vendor: true,\n"
        f"    src: {json.dumps('proprietary/' + donor.codecs)},\n"
        "    filename_from_src: true,\n"
        "}\n"
    )
    return "\n".join(blocks)


def identify_launcher(file):
    digest = hashlib.sha256(file.read_bytes()).hexdigest()
    if digest not in (CROSS_SHA, AUDIO_SHA):
        raise ValueError("Unverified AIDL launcher binary")
    return digest


def stage_package(donor, vendor_root, out, readelf, entrypoint, source=False, binary=None,
                  on_demand=False):
    if on_demand and not source:
        raise ValueError("On-demand startup requires the OS3 AIDL source launcher")
    if binary is not None and (source or donor.version != 3):
        raise ValueError("Use a single launcher for the OS3 product")
    if source and donor.version != 3:
        raise ValueError("AIDL source launcher is specific to OS3")
    vendor_root = vendor_root.resolve(strict=True)
    if out.is_symlink():
        raise ValueError("choose a new directory as output instead of an existing symlink")
    out = out.resolve()
    if out == REPO or REPO in out.parents or out == vendor_root or vendor_root in out.parents:
        raise ValueError("output must be outside the probe repository and donor vendor tree")
    if out.exists() or not out.parent.is_dir():
        raise ValueError("output must be a new directory with an existing parent")

    pins = {**donor.pins(), **library_pins(INVENTORY.read_text(), donor)}
    with tempfile.TemporaryDirectory(prefix=".atmos-stage-", dir=out.parent) as temporary:
        stage = Path(temporary) / "package"
        stage.mkdir(mode=0o700)
        if source:
            del pins[donor.service]
            for name in ("aidl_service.cpp", "dolby_store.h"):
                shutil.copyfile(Path(__file__).with_name(name), stage / name)
        if binary is not None:
            pins.pop(donor.service)
        files = {path: copy_verified(vendor_root, stage, path, digest, path == donor.service)
                 for path, digest in pins.items()}
        if binary is not None:
            launcher = stage / "proprietary" / donor.service
            launcher.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(binary, launcher)
            pins[donor.service] = identify_launcher(launcher)
            launcher.chmod(0o700)
            files[donor.service] = launcher
        validate_service_metadata(files, donor)
        if on_demand:
            rc = files[donor.init]
            original = rc.read_bytes()
            if not original.endswith(b"\n"):
                raise ValueError("Expected newline-terminated OS3 service")
            rc.write_bytes(original + DEMAND_OPTIONS)
            pins[donor.init] = hashlib.sha256(rc.read_bytes()).hexdigest()
        elf = {path: inspect_elf(readelf, file, path == donor.service) for path, file in files.items()
               if path == donor.service or path.startswith("lib64/")}
        bundled = {Path(path).name for path in elf if path.startswith("lib64/")}
        external = sorted({name for metadata in elf.values() for name in metadata["needed"]} - bundled)

        (stage / "Android.bp").write_text(blueprint(donor, elf, source, binary is not None))
        (stage / "product.mk").write_text(f"PRODUCT_PACKAGES += {donor.module_prefix}codec2_service\n")
        codecs_file = Path(donor.codecs).name
        (stage / "codec-include.xml").write_text(f'<Include href="{codecs_file}" />\n')
        if entrypoint is not None:
            (stage / "media_codecs.entrypoint.xml").write_bytes(merge_codec_entrypoint(entrypoint, codecs_file))
        kind = "aidl_source" if source else "prebuilt"
        if on_demand:
            kind = "aidl_source_demand"
        if binary is not None:
            kind = "aidl_cross_audio_v1" if pins[donor.service] == AUDIO_SHA else "aidl_cross"
        (stage / "inventory.json").write_text(json.dumps({
            "donor_os": donor.version,
            "launcher": kind,
            "instance": HAL + "." + donor.instance,
            "files_sha256": pins,
            "elf": elf,
            "target_shared_libraries": external,
        }, indent=2, sort_keys=True) + "\n")
        stage.rename(out)
    return external


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--os", type=int, choices=sorted(DONORS), default=4,
                        help="donor HyperOS version (default: 4)")
    parser.add_argument("--vendor-root", type=Path, required=True,
                        help="local vendor partition extracted from the pinned donor")
    parser.add_argument("--out", type=Path, required=True, help="new private output directory outside this repository")
    parser.add_argument("--readelf", default="llvm-readelf", help="path to the Android NDK's llvm-readelf")
    parser.add_argument("--codec-entrypoint", type=Path,
                        help="generate a candidate merge for the target's existing vendor MediaCodecs entrypoint")
    launcher = parser.add_mutually_exclusive_group()
    launcher.add_argument("--aidl-binary", type=Path,
                          help="use the tested OS3 ARM64 cross-built AIDL launcher")
    launcher.add_argument("--aidl-source", action="store_true",
                        help="build the OS3 launcher from source for Android 17 AIDL products")
    parser.add_argument("--on-demand", action="store_true",
                        help="declare init interface startup for the OS3 AIDL source product")
    args = parser.parse_args()
    donor = DONORS[args.os]
    try:
        external = stage_package(donor, args.vendor_root, args.out, args.readelf, args.codec_entrypoint,
                                 args.aidl_source, args.aidl_binary, args.on_demand)
    except (OSError, ValueError, ET.ParseError, expat.ExpatError) as exc:
        parser.error(str(exc))
    print(f"Staged {args.out.resolve()}")
    print(f"Staged ELFs require {len(external)} external library names.")


if __name__ == "__main__":
    main()
