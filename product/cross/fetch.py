"""Fetch public AOSP inputs only, confined to a fresh private work directory."""
import base64
import json
from pathlib import Path
import shutil
import subprocess
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import aosp

BASE_TAG = "android-16.0.0_r4"
SUFFIXES = (".h", ".aidl", ".inl", ".hpp", ".hash")
FROZEN = [
    ("common", "common", 2), ("common/fmq", "common.fmq", 1), ("media/bufferpool", "media.bufferpool2", 2)
]
def snapshot(path, package, version):
    return f"{path}/aidl/aidl_api/android.hardware.{package}/{version}"

base = Path(sys.argv[1]).resolve()
goldfish = len(sys.argv) == 4 and sys.argv[2] == "--goldfish-v2"
if len(sys.argv) != 2 and not goldfish:
    sys.exit("Usage: fetch.py WORK [--goldfish-v2 BASE_CROSS_LAB]")
if goldfish:
    common = Path(sys.argv[3]).resolve()
    if common == base:
        sys.exit("Use a separate V2 directory")
    for folder in ("platform", "common", "common.fmq", "media.bufferpool2"):
        shutil.copytree(common / "api" / folder, base / "api" / folder, dirs_exist_ok=True)
    for frozen in FROZEN:
        aosp.verify(f"{BASE_TAG}/hardware/interfaces/{snapshot(*frozen)}", base / "api" / frozen[1])
tag = "android-17.0.0_r1" if goldfish else BASE_TAG
def tree(repo, directory, target):
    url = f"https://android.googlesource.com/platform/{repo}/+/refs/tags/{tag}/{directory}/"
    def get(endpoint):
        return subprocess.check_output(["curl", "-fsSL", "--retry", "2", "--max-time", "30", url + endpoint])
    for entry in json.loads(get("?format=JSON")[4:])["entries"]:
        name = entry["name"]
        if "/" in name or name in (".", ".."):
            raise ValueError(name)
        if entry["type"] == "tree":
            tree(repo, directory+"/"+name, target+"/"+name)
        elif name.endswith(SUFFIXES):
            path = base/target/name
            source = f"{tag}/{repo}/{directory}/{name}"
            if path.exists():
                aosp.check(source, path.read_bytes())
                continue
            data = aosp.check(source, base64.b64decode(get(name+"?format=TEXT"),validate=True))
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)

def fetch(repo, directory, target):
    url = f"https://android.googlesource.com/platform/{repo}/+archive/{tag}/{directory}.tar.gz"
    cache = base / "archives" / (repo+"-"+directory).replace("/", "_")
    cache.parent.mkdir(parents=True, exist_ok=True)
    if not cache.exists():
        try:
            data = subprocess.check_output(["curl", "-fsSL", "--retry", "2", "--max-time", "45", url])
        except subprocess.CalledProcessError:
            print("Using Gitiles for",directory,flush=True)
            tree(repo, directory, target)
            aosp.verify(f"{tag}/{repo}/{directory}", base/target)
            return
        cache.write_bytes(data)
    # Archives are rebuilt per request. Check the contents, cached or not.
    aosp.extract(f"{tag}/{repo}/{directory}", cache.read_bytes(), base/target, SUFFIXES)
    print(directory, "verified", flush=True)

for package in ([] if goldfish else FROZEN) + [("media/c2", "media.c2", 2 if goldfish else 1)]:
    fetch("hardware/interfaces", snapshot(*package), "api/"+package[1])
for repo, directory in [
    ("frameworks/av","media/codec2/core/include"),
    ("frameworks/av","media/codec2/vndk/include"),
    ("frameworks/av","media/codec2/hal/aidl/include"),
    ("frameworks/av","media/codec2/hal/common/include"),

    ("frameworks/native","libs/binder/ndk/include_cpp"),
    ("frameworks/native","libs/binder/ndk/include_platform"),
    ("frameworks/native","libs/binder/ndk/include_ndk"),

    ("frameworks/native","libs/binder/include_rpc_unstable"),
    ("system/libhidl","base/include"),
    ("system/libhwbinder","include"),
    ("hardware/libhardware","include_all")
]:
    # The V2 overlay uses the base cross lab for Binder and platform support headers.
    if not goldfish or repo == "frameworks/av":
        fetch(repo, directory, "include")

def single(repo, path, dest):
    out = base / dest
    source = f"{tag}/{repo}/{path}"
    if out.exists():
        aosp.check(source, out.read_bytes())
        return
    url = f"https://android.googlesource.com/platform/{repo}/+/refs/tags/{tag}/{path}?format=TEXT"
    out.parent.mkdir(parents=True,exist_ok=True)
    try:
        data = subprocess.check_output(["curl","-fsSL","--max-time","30",url.replace("refs/tags/","")])
    except subprocess.CalledProcessError:
        data = subprocess.check_output(["curl","-fsSL","--max-time","30",url])
    out.write_bytes(aosp.check(source, base64.b64decode(data,validate=True)))

if goldfish:
    for name in ("binder_api_level_utils", "binder_auto_utils", "binder_interface_utils"):
        single("frameworks/native", f"libs/binder/ndk/include_cpp/android/{name}.h",
               f"include/android/{name}.h")
    sys.exit(0)

single("frameworks/av","media/module/minijail/minijail.h","include/minijail.h")
single("frameworks/base","core/java/android/hardware/HardwareBuffer.aidl","api/platform/android/hardware/HardwareBuffer.aidl")
single("frameworks/native","aidl/gui/android/view/Surface.aidl","api/platform/android/view/Surface.aidl")
single("system/core","libcutils/include/cutils/native_handle.h","include/cutils/native_handle.h")
for name in ("graphics-sw.h", "graphics.h", "graphics-base.h", "graphics-base-v1.0.h", "graphics-base-v1.1.h", "graphics-base-v1.2.h"):
    single("system/core","libsystem/include/system/"+name,"include/system/"+name)
for name in ("Errors", "StrongPointer", "RefBase", "String16", "AllocatorTracker", "LightRefBase", "String8", "TypeHelpers", "Unicode"):
    single("system/core",f"libutils/binder/include/utils/{name}.h",f"include/utils/{name}.h")
