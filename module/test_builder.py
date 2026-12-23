"""Offline checks for the two-module release command."""
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import build_modules as builder
import make_kit
import package
import rom
from product.effect.studio_module import build_zip


class CombinedBuilder(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.xml = self.root / "stock.xml"
        self.xml.write_bytes(b"sample")
        self.output = self.root / "out"
        for name in (build_zip.LIB, build_zip.LFE_LIB):
            (self.root / name).write_bytes(name.encode())
        for override in (
            patch.object(builder.shutil, "which", return_value="patchelf"),
            patch.object(package, "STOCK_XML", package.sha(b"sample")),
            patch.object(build_zip, "PIN", package.sha(build_zip.LIB.encode())),
            patch.object(build_zip, "LFE_PIN", package.sha(build_zip.LFE_LIB.encode())),
        ):
            override.start()
            self.addCleanup(override.stop)

    def build(self):
        builder.build(self.root / "rom.zip", self.xml, self.output, self.root)

    def test_fail_before_extraction(self):
        with patch.object(rom, "extract_studio") as extract:
            self.xml.write_bytes(b"overlaid")
            with self.assertRaisesRegex(ValueError, "original"):
                self.build()
            self.xml.write_bytes(b"sample")
            (self.root / build_zip.LFE_LIB).write_bytes(b"older adapter")
            with self.assertRaisesRegex(ValueError, "bt13"):
                self.build()
            self.assertFalse(self.output.exists())
            self.output.mkdir()
            with self.assertRaises(FileExistsError):
                self.build()
            extract.assert_not_called()

    def test_pair_or_no_output(self):
        def decoder(stage, xml, path, root):
            package.archive({"module.prop": b"decoder"}, path)

        def studio(eq, path, spatial, dap, lfe):
            self.assertEqual(lfe, self.root / build_zip.LFE_LIB)
            self.assertEqual(dap.name, "dax-default.xml")
            package.archive({"module.prop": b"studio"}, path)

        with patch.object(rom, "extract_studio") as extract, \
                patch.object(builder.patch_vendor, "prepare"), \
                patch.object(package, "build_decoder", side_effect=decoder), \
                patch.object(build_zip, "build", side_effect=ValueError("bad spatializer")) as build:
            with self.assertRaisesRegex(ValueError, "bad spatializer"):
                self.build()
            self.assertFalse(self.output.exists())
            extract.reset_mock()
            build.side_effect = studio
            self.build()
            extract.assert_called_once()
            self.assertTrue(extract.call_args.kwargs["include_decoder"])
            self.assertEqual(sorted(p.name for p in self.output.iterdir()), [builder.DECODER, builder.STUDIO])

    def test_public_kit_allowlist(self):
        # Substitute only the project-built inputs, keeping the real kit file list.
        manifest = package.HERE.parent / "evidence/oppo-live/files.sha256"
        pins = {Path(name).name: digest for digest, name in
                (line.split() for line in manifest.read_text().splitlines())}
        for name in ("mediaswcodec", "libdmshal.so", "probe.jar", "libswspatializeraidl.so", "donor.zip"):
            (self.root / name).write_bytes(name.encode())
        with patch.object(make_kit, "sha", side_effect=lambda data: pins.get(data.decode(), package.sha(data))), \
                patch.object(make_kit, "PROBE", package.sha(b"probe.jar")):
            make_kit.make(self.root, self.root / "kit.zip")
        with ZipFile(self.root / "kit.zip") as kit:
            names = set(kit.namelist())
            self.assertEqual({n for n in names if n.endswith(".so")},
                             {"libdmshal.so", build_zip.LIB, build_zip.LFE_LIB})
            self.assertFalse(any(n.endswith((".zip", ".xml", ".img", ".p12")) for n in names))
            self.assertTrue({"LICENSE", "NOTICE.md", "THIRD_PARTY.md", "build_modules.py",
                             "product/effect/spatial/patch_vendor.py",
                             "product/effect/studio_module/build_zip.py"} <= names)
