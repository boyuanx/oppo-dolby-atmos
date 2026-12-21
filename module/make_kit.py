"""Prepare the redistributable builder using only project-built artifacts."""
import argparse
from pathlib import Path

from package import HERE, HOOKS, PROBE, archive, sha


def make(project, output):
    pins = (HERE.parent / "evidence/oppo-live/files.sha256").read_bytes()
    entries = {name: (HERE / name).read_bytes() for name in
               ["package.py", "rom.py", "README.md", *("hooks/" + s for s in HOOKS)]}
    for name in ("LICENSE", "NOTICE.md"):
        entries[name] = (HERE.parent / name).read_bytes()
    entries["files.sha256"] = pins
    for name in ("mediaswcodec", "libdmshal.so"):
        data = (project / name).read_bytes()
        if not any(line.split() == [sha(data), "bin/mediaswcodec" if name == "mediaswcodec"
                                    else "lib64/libdmshal.so"] for line in pins.decode().splitlines()):
            raise ValueError("Unexpected build of " + name)
        entries[name] = data
    entries["probe.jar"] = (project / "probe.jar").read_bytes()
    if sha(entries["probe.jar"]) != PROBE:
        raise ValueError("Unexpected discovery probe")
    archive(entries, output)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("project", type=Path)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    make(args.project, args.output)
