#!/usr/bin/env python3
"""Prepare a local Xiaomi spatializer dependency set for the Oppo effect trial.

The generated files are private test inputs. The vendor library and tuning XML
stay out of Git. The script changes only a local copy of the vendor library:
its DlbGenClass2::propIsMatched entry returns true so the existing compatibility
check can pass in the test, and each added dependency gets RUNPATH=$ORIGIN.
"""
import hashlib
import pathlib
import shutil
import struct
import subprocess
import sys

LIBRARY = "libswspatializeraidl.so"
TUNING = "dax-default-spatializer.xml"
MANIFEST = "SHA256SUMS"
DEPENDENCIES = (
    "libdapparamstorage.so",
    "libspatializerparamstorage.so",
    "libdlbpreg.so",
    "libdmshal.so",
    "vendor.dolby.dms-V1-ndk.so",
    "vendor.dolby.hardware.dms@2.0.so",
)
KNOWN_LIBRARIES = {
    "3e548b860be17116f7e7ee803e3e975c37435070d40f29fea079fd27d4103421": "HyperOS 3",
    "2b70629e51f283355bc1514e189fe92859768582862e318f40c4864e25d5ac71": "HyperOS 4",
}
KNOWN_TUNING = "0120f9815b86b764628b7d0f90d60e9bf95464c76bb55e7a37c6b4f26e6164b2"


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def symbol_offset(data, wanted):
    if data[:4] != b"\x7fELF" or data[4] != 2 or data[5] != 1:
        raise ValueError("expected a little-endian ELF64 library")
    shoff = struct.unpack_from("<Q", data, 0x28)[0]
    shentsize = struct.unpack_from("<H", data, 0x3a)[0]
    shnum = struct.unpack_from("<H", data, 0x3c)[0]
    sections = [struct.unpack_from("<IIQQQQIIQQ", data, shoff + i * shentsize)
                for i in range(shnum)]
    dynsym = next(s for s in sections if s[1] == 11)
    strings = sections[dynsym[6]]
    for i in range(dynsym[5] // dynsym[9]):
        entry = struct.unpack_from("<IBBHQQ", data, dynsym[4] + i * dynsym[9])
        name_start = strings[4] + entry[0]
        name_end = data.index(b"\0", name_start)
        if data[name_start:name_end] == wanted:
            value = entry[4]
            break
    else:
        raise ValueError("missing symbol " + wanted.decode())
    phoff = struct.unpack_from("<Q", data, 0x20)[0]
    phentsize = struct.unpack_from("<H", data, 0x36)[0]
    phnum = struct.unpack_from("<H", data, 0x38)[0]
    for i in range(phnum):
        kind, _, offset, vaddr, _, filesz, _, _ = struct.unpack_from(
            "<IIQQQQQQ", data, phoff + i * phentsize)
        if kind == 1 and vaddr <= value < vaddr + filesz:
            return offset + value - vaddr
    raise ValueError("symbol is not in a loadable segment")


def patch_compatibility(path):
    symbol = b"_ZN5dolby12DlbGenClass213propIsMatchedEPKhmS2_m"
    data = bytearray(path.read_bytes())
    offset = symbol_offset(data, symbol)
    data[offset:offset + 8] = bytes.fromhex("20008052c0035fd6")
    path.write_bytes(data)


def main(argv):
    if len(argv) != 3:
        raise SystemExit("usage: patch_vendor.py STAGE OUT")
    stage, out = pathlib.Path(argv[1]), pathlib.Path(argv[2])
    prepare(stage, out)


def prepare(stage, out):
    library = stage / LIBRARY
    tuning = stage / TUNING
    library_digest = digest(library)
    if library_digest not in KNOWN_LIBRARIES:
        raise SystemExit("unknown spatializer library: " + library_digest)
    if digest(tuning) != KNOWN_TUNING:
        raise SystemExit("the staged tuning XML does not match the matched ODM file")
    if shutil.which("patchelf") is None:
        raise SystemExit("patchelf is required to set RUNPATH on the local library copies")
    for name in (LIBRARY, TUNING, *DEPENDENCIES):
        if not (stage / name).is_file():
            raise SystemExit("missing staged file: " + name)
    out.mkdir(parents=True, exist_ok=False)
    for name in (LIBRARY, TUNING, *DEPENDENCIES):
        shutil.copyfile(stage / name, out / name)
        (out / name).chmod(0o644)
    for name in (LIBRARY, *DEPENDENCIES):
        subprocess.run(["patchelf", "--set-rpath", "$ORIGIN", str(out / name)],
                       check=True)
    patch_compatibility(out / LIBRARY)
    # The trial script checks this manifest before use and again on its own copies.
    # The bytes match the manifest build_zip.py pins for the tested kit.
    (out / MANIFEST).write_text("".join(
        f"{digest(out / name)}  {name}\n" for name in sorted((LIBRARY, TUNING, *DEPENDENCIES))),
        encoding="utf-8")
    print("vendor:", KNOWN_LIBRARIES[library_digest])
    print("patched detail:", digest(out / LIBRARY))
    print("tuning:", digest(out / TUNING))


if __name__ == "__main__":
    main(sys.argv)
