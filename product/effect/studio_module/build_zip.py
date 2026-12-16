"""Build the local KernelSU ZIP from the pinned Atmos EQ Studio 0.21 library."""
import argparse
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[2] / "module"))

from package import archive, sha

LIB = "libatmoseqlab.so"
PIN = "cfc48b01de730d3e3dfabd0b02f717a7336bd3035b4d243d14ca6368be06f4c7"
FILES = ("action.sh", "boot-completed.sh", "common.sh", "customize.sh", "module.prop")


SPATIAL_PIN = "cfc59907fa8a7f0e239784acc59de17f9cc11785cb14ff74054896ca61a190d5"


def build(library, output, spatial=None):
    data = library.read_bytes()
    if sha(data) != PIN:
        raise ValueError("Supply the pinned Atmos EQ Studio 0.21 arm64 library")
    entries = {name: (HERE / name).read_bytes() for name in FILES}
    entries.update({LIB: data, "skip_mount": b"", "trial.sh": (HERE.parent / "trial.sh").read_bytes()})
    if spatial is not None:
        script = (HERE.parent / "spatial/oppo_spatializer_trial.sh").read_bytes()
        names = sorted(script.decode().split('needed="', 1)[1].split('"', 1)[0].split())
        files = {name: (spatial / name).read_bytes() for name in names}
        manifest = "".join(f"{sha(data)}  {name}\n" for name, data in files.items()).encode()
        if sha(manifest) != SPATIAL_PIN:
            raise ValueError("Spatializer files differ from the tested local kit")
        entries.update({"spatial/" + name: data for name, data in files.items()})
        entries["spatial/SHA256SUMS"] = manifest
        entries["spatial.sh"] = script
        for hook in ("route.sh", "monitor.sh"):
            entries[hook] = (HERE / hook).read_bytes()
        entries["module.prop"] = entries["module.prop"].replace(
            b"Studio session effect", b"Studio + system spatializer (lab)")
    archive(entries, output)


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("library", type=Path)
    cli.add_argument("output", type=Path)
    cli.add_argument("--spatial", type=Path, help="Optional verified local spatializer kit")
    args = cli.parse_args()
    try:
        build(args.library, args.output, args.spatial)
    except (OSError, ValueError) as error:
        cli.error(str(error))
