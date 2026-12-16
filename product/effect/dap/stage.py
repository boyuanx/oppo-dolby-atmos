"""Collect local dependencies for offline testing only."""
import os
import pathlib
import re
import shutil
import subprocess
import sys

vendor = pathlib.Path(sys.argv[1]) / "lib64"
output = pathlib.Path(sys.argv[2])
output.mkdir(parents=True, exist_ok=False)
platform = {"libc", "libm", "libdl", "liblog", "libbinder", "libbinder_ndk",
            "libc++", "libbase", "libutils", "libcutils", "libvndksupport"}
todo = [vendor / "soundfx" / "libswspatializeraidl.so"]
if sys.argv[3:] == ["--service"]:
    todo.append(vendor / "soundfx" / "libhwdapaidl.so")
    todo.append(vendor / "libqtigefar.so")
    todo.append(vendor.parent / "bin/hw/vendor.dolby.dms.service")
    if os.getenv("DAP_FACTORY") == "1":
        todo.append(vendor / "hw/libaudiocorehal.default.so")
seen = set()
while todo:
    path = todo.pop()
    if path.name in seen:
        continue
    seen.add(path.name)
    path.resolve(strict=True).relative_to(vendor.parent.resolve())
    shutil.copyfile(path, output / path.name)
    info = subprocess.check_output(["llvm-readelf", "-d", path], text=True)
    for name in re.findall(r"NEEDED.*?\[(.*?)\]", info):
        if not re.fullmatch(r"[a-zA-Z0-9_.@+-]+\.so", name):
            raise ValueError("Unexpected library name: " + name)
        if pathlib.Path(name).stem not in platform:
            todo.append(vendor / name)
shutil.copyfile(vendor.parent / "etc/dolby/dax-default-spatializer.xml",
                output / "dax-default-spatializer.xml")
