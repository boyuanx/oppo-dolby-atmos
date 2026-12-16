"""Collect local dependencies for offline testing only."""
import os
import pathlib
import re
import shutil
import subprocess
import sys


def tuning(root, name):
    """The stock spatializer prefers the ODM tuning over the vendor fallback."""
    odm = root.parent / "odm" / "etc" / "dolby" / name
    return odm if odm.is_file() else root / "etc" / "dolby" / name


def stage(root_arg, output_arg, service=False):
    root = pathlib.Path(root_arg)
    vendor = root / "lib64"
    output = pathlib.Path(output_arg)
    output.mkdir(parents=True, exist_ok=False)
    platform = {"libc", "libm", "libdl", "liblog", "libbinder", "libbinder_ndk",
                "libc++", "libbase", "libutils", "libcutils", "libvndksupport"}
    todo = [vendor / "soundfx" / "libswspatializeraidl.so"]
    if service:
        todo.append(vendor / "soundfx" / "libhwdapaidl.so")
        todo.append(vendor / "libqtigefar.so")
        todo.append(root / "bin/hw/vendor.dolby.dms.service")
        if os.getenv("DAP_FACTORY") == "1":
            todo.append(vendor / "hw/libaudiocorehal.default.so")
    seen = set()
    while todo:
        path = todo.pop()
        if path.name in seen:
            continue
        seen.add(path.name)
        path.resolve(strict=True).relative_to(root.resolve())
        shutil.copyfile(path, output / path.name)
        info = subprocess.check_output(["llvm-readelf", "-d", path], text=True)
        for name in re.findall(r"NEEDED.*?\[(.*?)\]", info):
            if not re.fullmatch(r"[a-zA-Z0-9_.@+-]+\.so", name):
                raise ValueError("Unexpected library name: " + name)
            if pathlib.Path(name).stem not in platform:
                todo.append(vendor / name)
    name = "dax-default-spatializer.xml"
    source = tuning(root, name)
    if not (root.parent / "odm" / "etc" / "dolby" / name).is_file():
        print("warning: ODM tuning missing; staging the vendor fallback", file=sys.stderr)
    shutil.copyfile(source, output / name)


def main(argv):
    if len(argv) not in (3, 4) or argv[3:] not in ([], ["--service"]):
        raise SystemExit("usage: stage.py VENDOR OUTPUT [--service]")
    stage(argv[1], argv[2], service=argv[3:] == ["--service"])


if __name__ == "__main__":
    main(sys.argv)
