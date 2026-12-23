"""Build one private CPH2841 module from one verified donor ROM."""
import argparse
from pathlib import Path
import shutil
import subprocess
import tempfile

import package
import rom
from product.effect.spatial import patch_vendor
from product.effect.studio_module import build_zip

MODULE = "Dolby-Atmos-CPH2841.zip"
COMBINED = ("module.prop", "customize.sh", "action.sh")


def combine(decoder, studio, root):
    entries = {name: (root / "combined" / name).read_bytes() for name in COMBINED}
    # Keep both payloads at the module root. KernelSU flags, mounts and the
    # monitor must all refer to that same directory.
    for name in ("action.sh", "customize.sh", "post-fs-data.sh"):
        decoder[name] = build_zip.repin(decoder[name], '"$MOD/common.sh"', '"$MOD/decoder-common.sh"')
    decoder["decoder-common.sh"] = build_zip.repin(
        decoder.pop("common.sh"), "DECODER_STATUS=$MOD/status", "DECODER_STATUS=$MOD/decoder.status")
    for component, files in (("decoder", decoder), ("studio", studio)):
        files.pop("module.prop")
        for name in ("action.sh", "customize.sh"):
            files[component + "-" + name] = files.pop(name)
        if component == "studio":
            files.pop("boot-completed.sh")
        if files.pop("skip_mount") != b"" or entries.keys() & files.keys():
            raise ValueError("Unexpected module file collision or mount marker")
        entries.update(files)
    entries["skip_mount"] = b""
    entries["common.sh"] = build_zip.repin(entries["common.sh"], "@COMPAT@", package.sha(entries["compat"]))
    return entries


def build(source, xml, output, root=package.HERE):
    if output.exists() or output.is_symlink():
        raise FileExistsError(f"Choose a new output directory: {output}")
    package.codec_xml(xml.read_bytes())
    if not shutil.which("patchelf"):
        raise ValueError("Install patchelf 0.19.3 to prepare the spatializer")
    eq, adapter = root / build_zip.LIB, root / build_zip.LFE_LIB
    if package.sha(eq.read_bytes()) != build_zip.PIN or package.sha(adapter.read_bytes()) != build_zip.LFE_PIN:
        raise ValueError("Expected the Studio 0.26 EQ and bt14 adapter from the release kit")
    output.parent.mkdir(parents=True, exist_ok=True)
    # Only publish the output directory after verifying the complete archive.
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        work = Path(tmp)
        stage, prepared, modules = work / "donor", work / "spatial", work / "modules"
        modules.mkdir(mode=0o700)
        print("Verifying donor partitions and audio files…", flush=True)
        rom.extract_studio(source, stage, include_decoder=True)
        patch_vendor.prepare(stage, prepared)
        decoder = package.decoder_entries(stage, xml, root)
        studio = build_zip.studio_entries(eq, prepared, stage / "dax-default.xml", lfe=adapter)
        package.archive(combine(decoder, studio, root), modules / MODULE)
        modules.rename(output)
    print(f"Keep {output / MODULE} private.")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("rom", type=Path, help="Xiaomi.eu NEZHA OS3.0.312.0 ZIP or extracted tree")
    cli.add_argument("stock_xml", type=Path, help="Original OPPO software codec XML")
    cli.add_argument("output", type=Path, help="New directory for the KernelSU ZIP")
    args = cli.parse_args()
    try:
        build(args.rom, args.stock_xml, args.output)
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        cli.error(str(error))
