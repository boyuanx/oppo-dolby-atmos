"""Prepare the redistributable builder using only project-built artifacts."""
import argparse
import sys
from pathlib import Path

from package import HERE, HOOKS, PROBE, archive, compat_binary, sha

sys.path.insert(0, str(HERE.parent))
from build_modules import COMBINED, build_zip


def make(project, output):
    pins = (HERE / "files.sha256").read_bytes()
    entries = {name: (HERE / name).read_bytes() for name in
               ["build_modules.py", "package.py", "rom.py", "README.md", "THIRD_PARTY.md",
                "Apache-2.0.txt", "LLVM-exceptions.txt", *("hooks/" + s for s in HOOKS),
                *("combined/" + s for s in COMBINED)]}
    for name in ("LICENSE", "NOTICE.md"):
        entries[name] = (HERE.parent / name).read_bytes()
    entries["files.sha256"] = pins
    entries["compat"] = compat_binary(project)
    for name in ("mediaswcodec", "libdmshal.so"):
        data = (project / name).read_bytes()
        if not any(line.split() == [sha(data), "bin/mediaswcodec" if name == "mediaswcodec"
                                    else "lib64/libdmshal.so"] for line in pins.decode().splitlines()):
            raise ValueError("Unexpected build of " + name)
        entries[name] = data
    entries["probe.jar"] = (project / "probe.jar").read_bytes()
    if sha(entries["probe.jar"]) != PROBE:
        raise ValueError("Unexpected discovery probe")
    for name, pin in ((build_zip.LIB, build_zip.PIN), (build_zip.LFE_LIB, build_zip.LFE_PIN)):
        data = (project / name).read_bytes()
        if sha(data) != pin:
            raise ValueError("Unexpected build of " + name)
        entries[name] = data
    # Explicit allowlist. Never recurse into local firmware or staging directories.
    for name in ("trial.sh", "spatial/oppo_spatializer_trial.sh", "spatial/patch_vendor.py",
                 *("studio_module/" + s for s in (*build_zip.FILES, "route.sh", "monitor.sh",
                                                 "build_zip.py", "speaker.py"))):
        path = "product/effect/" + name
        entries[path] = (HERE.parent / path).read_bytes()
    archive(entries, output)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("project", type=Path)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    make(args.project, args.output)
