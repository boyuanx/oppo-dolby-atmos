"""Run Android 17's ELF checker on staged inputs and available direct dependencies."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from compare_codec import visible_libraries, inspect_elf

CHECKER_SHA = '3a56973b719aa01dec2c8b5f9a690535ac8f6ae9e9cd2d7364ea72f492a26bc9'


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def validate_adapter(needed):
    versions = {name for name in needed if name.startswith("android.hardware.media.c2-V")}
    if versions != {"android.hardware.media.c2-V1-ndk.so"}:
        raise ValueError("The launcher requires an adapter linked to Codec2 AIDL V1 only")


def check(stage, snapshot, checker, readobj):
    if digest(checker) != CHECKER_SHA:
        raise ValueError("Expected platform/build android-17.0.0_r1 tools/check_elf_file.py")
    inventory = json.loads((stage/'inventory.json').read_bytes())
    libraries = visible_libraries(snapshot)
    for name, expected in inventory['files_sha256'].items():
        path = stage/'proprietary'/name
        if digest(path) != expected:
            raise ValueError(f"Staged file changed: {name}")
        if name.startswith('lib64/'):
            libraries[path.name] = path
    if inventory.get("launcher") in ("aidl_cross", "aidl_cross_audio_v1"):
        adapter = ("libcodec2_aidl_noisurface.so" if inventory["launcher"] == "aidl_cross_audio_v1"
                   else "libcodec2_aidl.so")
        if adapter in libraries:
            needed, _, _ = inspect_elf(str(readobj.with_name("llvm-readelf")), libraries[adapter])
            validate_adapter(needed)
    passed = 0
    for name, meta in inventory['elf'].items():
        path = stage/'proprietary'/name
        unavailable = sorted(set(meta['needed']) - libraries.keys())
        if unavailable:
            print('INCOMPLETE', path.name, *unavailable)
            continue
        cmd = [sys.executable, str(checker), '--llvm-readobj', str(readobj), '--max-page-size', '16384']
        if name.startswith('lib64/'):
            cmd += ['--soname', path.name]
        for needed in meta['needed']:
            cmd += ['--shared-lib', str(libraries[needed])]
        result = subprocess.run([*cmd, str(path)])
        passed += int(result.returncode == 0)
        print('FAIL' if result.returncode else 'PASS', path.name)
    print('OS',inventory['donor_os'],'passed',passed,'of',len(inventory['elf']))
    return passed == len(inventory['elf'])


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ('stage','snapshot','checker','readobj'):
        parser.add_argument(name, type=Path)
    sys.exit(0 if check(**vars(parser.parse_args())) else 1)
