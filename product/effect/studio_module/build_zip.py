"""Build the local KernelSU ZIP from the pinned Atmos EQ Studio 0.26 library."""
import argparse
from pathlib import Path
import sys

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parents[2] / "module"))

from package import archive, compat_binary, sha
if __package__:
    from . import speaker
else:
    import speaker

LIB = "libatmoseqlab.so"
PIN = "c88e5933d7f6ddf51d1e6dd892fa1b6717a4064f47866806d311d11d3f2ea42e"
FILES = ("action.sh", "boot-completed.sh", "common.sh", "customize.sh", "module.prop")


SPATIAL_PIN = "cfc59907fa8a7f0e239784acc59de17f9cc11785cb14ff74054896ca61a190d5"
LFE_PIN = "b7111ebc83306f574d9f66c81ab3879c1529c23494f2fead07a15e24dad1ce1e"
LFE_PIN_V13 = "8475a8de2fadc9a3753663b302906bdbe62fcdef43ed5dd6d141915a02fa35a7"
LFE_PIN_V12 = "c4bc35a666b3c11458ee7fe667ac5c936ec387183fcc882d3aad7e144eb7feee"
LFE_PIN_V11 = "c95deff5f41961a428a96c08d34f03c1ef30b47886321906c90c6202965fd7c7"
LFE_PIN_V10 = "fbb7fd6ff725c2cc2aafba3dc6e9ce8ebd946eec181eca89355ca4450cd23863"
LFE_PIN_V9 = "2cf7bc8615d4536b6c0b4047b7aa41bf7b5787866db9a249c101d838ad3a6516"
LFE_PIN_V8 = "5e2a969cc3032d0b04cb0365a7add4c9aeec41e3289350f13bf50452f6fff85e"
LFE_PIN_V7 = "09a7fa2e73624031d42a219e8d5872bdabdac5cae2274b7a843a187ad49ac5f2"
LFE_LIB = "libstudiolfe.so"


def repin(script, old, new):
    if script.count(old.encode()) != 1:
        raise ValueError("Expected a single original payload digest")
    return script.replace(old.encode(), new.encode())


def build(library, output, spatial=None, speaker_dap=None, keep_virtualizer=False, lfe=None):
    entries = studio_entries(library, spatial, speaker_dap, keep_virtualizer, lfe)
    entries["compat"] = compat_binary(library.parent)
    entries["common.sh"] = repin(entries["common.sh"], "@COMPAT@", sha(entries["compat"]))
    archive(entries, output)


def studio_entries(library, spatial=None, speaker_dap=None, keep_virtualizer=False, lfe=None):
    if lfe is not None and (speaker_dap is None or keep_virtualizer):
        raise ValueError("--lfe requires --speaker-dap without --keep-virtualizer")
    if speaker_dap is not None and spatial is None:
        raise ValueError("--speaker-dap requires --spatial")
    if keep_virtualizer and speaker_dap is None:
        raise ValueError("--keep-virtualizer requires --speaker-dap")
    data = library.read_bytes()
    if sha(data) != PIN:
        raise ValueError("Supply the pinned Atmos EQ Studio 0.26 arm64 library")
    entries = {name: (HERE / name).read_bytes() for name in FILES}
    entries.update({LIB: data, "skip_mount": b"", "trial.sh": (HERE.parent / "trial.sh").read_bytes()})
    if spatial is not None:
        script = (HERE.parent / "spatial/oppo_spatializer_trial.sh").read_bytes()
        names = sorted(script.decode().split('needed="', 1)[1].split('"', 1)[0].split())
        files = {name: (spatial / name).read_bytes() for name in names}
        def manifest():
            return "".join(f"{sha(data)}  {name}\n" for name, data in files.items()).encode()

        if sha(manifest()) != SPATIAL_PIN:
            raise ValueError("Spatializer files differ from the tested local kit")
        if speaker_dap is not None:
            name = "dax-default-spatializer.xml"
            files[name] = speaker.transfer(files[name], speaker_dap.read_bytes(), keep_virtualizer)
            script = repin(script, speaker.BASE, sha(files[name]))
            if lfe is not None:
                files[LFE_LIB] = lfe.read_bytes()
                if sha(files[LFE_LIB]) not in (LFE_PIN, LFE_PIN_V13, LFE_PIN_V12, LFE_PIN_V11, LFE_PIN_V10, LFE_PIN_V9,
                                            LFE_PIN_V8, LFE_PIN_V7):
                    raise ValueError("Unexpected speaker LFE library")
                script = repin(script, "lib=libswspatializeraidl.so", "lib=" + LFE_LIB)
                script = repin(script, 'needed="libswspatializeraidl.so',
                               f'needed="{LFE_LIB} libswspatializeraidl.so')
            entries["common.sh"] = repin(entries["common.sh"], SPATIAL_PIN, sha(manifest()))
        entries.update({"spatial/" + name: data for name, data in files.items()})
        entries["spatial/SHA256SUMS"] = manifest()
        entries["spatial.sh"] = script
        for hook in ("route.sh", "monitor.sh"):
            entries[hook] = (HERE / hook).read_bytes()
        entries["module.prop"] = entries["module.prop"].replace(
            b"Studio session effect", b"Studio + system spatializer (lab)")
    return entries


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("library", type=Path)
    cli.add_argument("output", type=Path)
    cli.add_argument("--spatial", type=Path, help="Optional verified local spatializer kit")
    cli.add_argument("--speaker-dap", type=Path, help="Matching Xiaomi ODM dax-default.xml")
    cli.add_argument("--lfe", type=Path, help="Pinned speaker LFE adapter for the DAP build")
    cli.add_argument("--keep-virtualizer", action="store_true",
                     help="Retain spatialization and LFE in all transferred speaker profiles")
    args = cli.parse_args()
    try:
        build(args.library, args.output, args.spatial, args.speaker_dap, args.keep_virtualizer, args.lfe)
    except (OSError, ValueError) as error:
        cli.error(str(error))
