"""Offline checks for the single-module release command."""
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


def decoder_files():
    files = {name: (package.HERE / "hooks" / name).read_bytes() for name in package.HOOKS}
    return {**files, "compat": b"compat", "module.prop": package.PROPS, "skip_mount": b"", "probe.jar": b"probe",
            package.PREFIX + "bin/mediaswcodec": b"service"}


def studio_files():
    files = {name: (build_zip.HERE / name).read_bytes() for name in build_zip.FILES}
    return {**files, "skip_mount": b"", build_zip.LIB: b"effect"}


class CombinedBuilder(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.output = self.root / "out"
        for name in (build_zip.LIB, build_zip.LFE_LIB):
            (self.root / name).write_bytes(name.encode())
        for override in (
            patch.object(builder.shutil, "which", return_value="patchelf"),
            patch.object(package, "COMPAT", package.sha(b"compat")),
            patch.object(build_zip, "PIN", package.sha(build_zip.LIB.encode())),
            patch.object(build_zip, "LFE_PIN", package.sha(build_zip.LFE_LIB.encode())),
        ):
            override.start()
            self.addCleanup(override.stop)

    def build(self):
        builder.build(self.root / "rom.zip", self.output, self.root)

    def test_fail_before_extraction(self):
        with patch.object(rom, "extract_studio") as extract:
            (self.root / build_zip.LFE_LIB).write_bytes(b"older adapter")
            with self.assertRaisesRegex(ValueError, "bt14"):
                self.build()
            self.assertFalse(self.output.exists())
            self.output.mkdir()
            with self.assertRaises(FileExistsError):
                self.build()
            extract.assert_not_called()

    def test_single_archive_or_no_output(self):
        def studio(eq, spatial, dap, lfe):
            self.assertEqual(lfe, self.root / build_zip.LFE_LIB)
            self.assertEqual(dap.name, "dax-default.xml")
            return studio_files()

        def donor(source, stage, include_decoder):
            stage.mkdir()
            for name in rom.LIBRARY_PINS:
                (stage / name).write_bytes(name.encode())

        (self.root / "hooks").symlink_to(package.HERE / "hooks")
        for name in ("mediaswcodec", "libdmshal.so", "compat", "probe.jar"):
            (self.root / name).write_bytes(name.encode())
        names = ["bin/mediaswcodec", "lib64/libdmshal.so", *("lib64/" + name for name in rom.LIBRARY_PINS)]
        (self.root / "files.sha256").write_text("".join(
            f"{package.sha(Path(name).name.encode())}  {name}\n" for name in names))
        with patch.object(rom, "extract_studio", side_effect=donor) as extract, \
                patch.object(builder.patch_vendor, "prepare"), \
                patch.object(package, "PROBE", package.sha(b"probe.jar")), \
                patch.object(build_zip, "studio_entries", side_effect=ValueError("bad spatializer")) as build:
            with self.assertRaisesRegex(ValueError, "bad spatializer"):
                self.build()
            self.assertFalse(self.output.exists())
            extract.reset_mock()
            build.side_effect = studio
            (self.root / "combined").symlink_to(package.HERE / "combined")
            self.build()
            extract.assert_called_once()
            self.assertTrue(extract.call_args.kwargs["include_decoder"])
            self.assertEqual(list(self.output.iterdir()), [self.output / builder.MODULE])
            with ZipFile(self.output / builder.MODULE) as module:
                self.assertIn(b"id=atmos_studio_eq\n", module.read("module.prop"))
                self.assertEqual(module.read("skip_mount"), b"")
                self.assertEqual(module.read(package.PREFIX + "bin/mediaswcodec"), b"mediaswcodec")
                self.assertFalse(any(n.startswith(package.PREFIX + "etc/") for n in module.namelist()))
                self.assertEqual(module.read("decoder.fragment"), package.decoder_fragment())
                self.assertEqual(module.read(build_zip.LIB), b"effect")
                self.assertFalse(any(name.endswith(".zip") for name in module.namelist()))
                for hook in ("compat", "action.sh", "boot-completed.sh", "post-fs-data.sh", "post-mount.sh"):
                    self.assertTrue(module.getinfo(hook).external_attr >> 16 & 0o111)

    def test_reject_unexpected_collision(self):
        studio = studio_files()
        studio["probe.jar"] = b"conflict"
        with self.assertRaisesRegex(ValueError, "collision"):
            builder.combine(decoder_files(), studio, package.HERE)

    def test_public_kit_allowlist(self):
        # Substitute only the project-built inputs, keeping the real kit file list.
        manifest = package.HERE / "files.sha256"
        pins = {Path(name).name: digest for digest, name in
                (line.split() for line in manifest.read_text().splitlines())}
        for name in ("compat", "mediaswcodec", "libdmshal.so", "probe.jar", "libswspatializeraidl.so", "donor.zip"):
            (self.root / name).write_bytes(name.encode())
        with patch.object(make_kit, "sha", side_effect=lambda data: pins.get(data.decode(), package.sha(data))), \
                patch.object(make_kit, "PROBE", package.sha(b"probe.jar")):
            make_kit.make(self.root, self.root / "kit.zip")
        with ZipFile(self.root / "kit.zip") as kit:
            names = set(kit.namelist())
            self.assertTrue({"combined/" + name for name in builder.COMBINED} <= names)
            self.assertEqual({n for n in names if n.endswith(".so")},
                             {"libdmshal.so", build_zip.LIB, build_zip.LFE_LIB})
            self.assertFalse(any(n.endswith((".zip", ".xml", ".img", ".p12")) for n in names))
            self.assertTrue({"LICENSE", "NOTICE.md", "THIRD_PARTY.md", "build_modules.py",
                             "product/effect/spatial/patch_vendor.py",
                             "product/effect/studio_module/build_zip.py"} <= names)
