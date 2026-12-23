"""Build both private CPH2841 modules from one verified donor ROM."""
import argparse
from pathlib import Path
import shutil
import subprocess
import tempfile

import package
import rom
from product.effect.spatial import patch_vendor
from product.effect.studio_module import build_zip

DECODER = "Atmos-Decoder-CPH2841.zip"
STUDIO = "Studio-bt13-CPH2841.zip"


def build(source, xml, output, root=package.HERE):
    if output.exists() or output.is_symlink():
        raise FileExistsError(f"Choose a new output directory: {output}")
    package.codec_xml(xml.read_bytes())
    if not shutil.which("patchelf"):
        raise ValueError("Install patchelf 0.19.3 to prepare the spatializer")
    eq, adapter = root / build_zip.LIB, root / build_zip.LFE_LIB
    if package.sha(eq.read_bytes()) != build_zip.PIN or package.sha(adapter.read_bytes()) != build_zip.LFE_PIN:
        raise ValueError("Expected the Studio 0.25 EQ and bt13 adapter from the release kit")
    output.parent.mkdir(parents=True, exist_ok=True)
    # Publish the pair only after both packagers finish their own ZIP verification.
    with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
        work = Path(tmp)
        stage, prepared, pair = work / "donor", work / "spatial", work / "modules"
        pair.mkdir(mode=0o700)
        print("Verifying donor partitions and audio files…", flush=True)
        rom.extract_studio(source, stage, include_decoder=True)
        patch_vendor.prepare(stage, prepared)
        package.build_decoder(stage, xml, pair / DECODER, root)
        build_zip.build(eq, pair / STUDIO, prepared, stage / "dax-default.xml", lfe=adapter)
        pair.rename(output)
    print(f"Both modules are in {output}. Keep these ZIPs private.")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("rom", type=Path, help="Xiaomi.eu NEZHA OS3.0.312.0 ZIP or extracted tree")
    cli.add_argument("stock_xml", type=Path, help="Original OPPO software codec XML")
    cli.add_argument("output", type=Path, help="New directory for the two KernelSU ZIPs")
    args = cli.parse_args()
    try:
        build(args.rom, args.stock_xml, args.output)
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        cli.error(str(error))
