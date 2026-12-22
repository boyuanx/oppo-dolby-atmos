from hashlib import sha256
from io import BytesIO
from pathlib import Path
from struct import pack
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from module import rom
from product.effect.spatial import patch_vendor
from product.effect.studio_module import speaker


class ExtractVendorTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.vendor = self.root / "unpacked" / "vendor"
        self.lib64 = self.vendor / "lib64"
        self.lib64.mkdir(parents=True)
        self.destination = self.root / "output"
        self.data = {name: name.encode() for name in rom.LIBRARY_PINS}
        for name, content in self.data.items():
            (self.lib64 / name).write_bytes(content)
        pins = {name: sha256(content).hexdigest() for name, content in self.data.items()}
        pin_patch = patch.object(rom, "LIBRARY_PINS", pins)
        pin_patch.start()
        self.addCleanup(pin_patch.stop)

    def test_writes_exactly_four_flat_libraries(self):
        (self.lib64 / "libdmshal.so").write_bytes(b"unrelated")
        rom.extract(self.vendor.parent, self.destination)
        self.assertEqual({p.name: p.read_bytes() for p in self.destination.iterdir()}, self.data)

    def test_rejects_bad_digest_before_writing(self):
        name = next(reversed(self.data))
        (self.lib64 / name).write_bytes(b"different release")
        with self.assertRaisesRegex(ValueError, f"SHA-256 mismatch.*{name}"):
            rom.extract(self.vendor, self.destination)
        self.assertFalse(self.destination.exists())

    def test_rejects_symlink_to_correct_bytes(self):
        name = next(iter(self.data))
        source = self.lib64 / name
        external = self.root / "external.so"
        source.rename(external)
        source.symlink_to(external)
        with self.assertRaisesRegex(ValueError, "symbolic link"):
            rom.extract(self.vendor, self.destination)
        self.assertFalse(self.destination.exists())

    def test_existing_destination_is_preserved(self):
        self.destination.mkdir()
        existing = self.destination / "existing"
        existing.write_bytes(b"user file")
        with self.assertRaisesRegex(ValueError, "fresh empty"):
            rom.extract(self.vendor, self.destination)
        self.assertEqual(list(self.destination.iterdir()), [existing])

    def test_rejects_unsafe_zip_member(self):
        archive = self.root / "rom.zip"
        with ZipFile(archive, "w") as zip_file:
            zip_file.writestr("images/../unexpected", b"data")
        with self.assertRaisesRegex(ValueError, "Unsafe or duplicate ROM ZIP member"):
            rom.extract(archive, self.destination)
        self.assertFalse(self.destination.exists())


class StudioTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.root = Path(temporary.name)
        self.tree = self.root / "tree"
        self.destination = self.root / "output"

    def test_studio_pins_match_spatializer_and_speaker_inputs(self):
        pins = {Path(path).name: digest for path, digest in rom.STUDIO_PINS.items()}
        self.assertEqual(set(pins), {patch_vendor.LIBRARY, patch_vendor.TUNING,
                                     *patch_vendor.DEPENDENCIES, "dax-default.xml"})
        self.assertEqual(patch_vendor.KNOWN_LIBRARIES[pins[patch_vendor.LIBRARY]], "HyperOS 3")
        self.assertEqual(pins[patch_vendor.TUNING], patch_vendor.KNOWN_TUNING)
        self.assertEqual(pins[patch_vendor.TUNING], speaker.BASE)
        self.assertEqual(pins["dax-default.xml"], speaker.DAP)

    def make_tree(self):
        pins = {}
        for relative in rom.STUDIO_PINS | rom.decoder_pins():
            path = self.tree / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(relative.encode())
            pins[relative] = sha256(relative.encode()).hexdigest()
        return pins

    def test_tree_stages_only_requested_files(self):
        pins = self.make_tree()
        studio = {path: pins[path] for path in rom.STUDIO_PINS}
        decoder = {Path(path).name: pins[path] for path in rom.decoder_pins()}
        with patch.multiple(rom, STUDIO_PINS=studio, LIBRARY_PINS=decoder):
            for include, paths in ((False, studio), (True, pins)):
                target = self.destination / str(include)
                rom.extract_studio(self.tree, target, include_decoder=include)
                self.assertEqual({p.name: p.read_bytes() for p in target.iterdir()},
                                 {Path(path).name: path.encode() for path in paths})

    def test_rejects_wrong_odm_xml_before_writing(self):
        pins = self.make_tree()
        (self.tree / "odm/etc/dolby/dax-default.xml").write_bytes(b"different firmware")
        with patch.object(rom, "STUDIO_PINS", {path: pins[path] for path in rom.STUDIO_PINS}):
            with self.assertRaisesRegex(ValueError, "SHA-256 mismatch.*dax-default.xml"):
                rom.extract_studio(self.tree, self.destination)
        self.assertFalse(self.destination.exists())

    def test_rejects_symlink_inside_odm_tree(self):
        self.make_tree()
        folder = self.tree / "odm/etc/dolby"
        folder.rename(self.root / "external")
        folder.symlink_to(self.root / "external")
        with self.assertRaisesRegex(ValueError, "symbolic link"):
            rom.extract_studio(self.tree, self.destination)
        self.assertFalse(self.destination.exists())

    def test_zip_checks_odm_before_opening_either_partition(self):
        block = rom.BLOCK_SIZE
        data = b"V" * block
        archive = self.root / "rom.zip"
        with ZipFile(archive, "w") as zip_file:
            zip_file.writestr("images/super.img.0", sparse(2, (rom.RAW, 2, bytes(block) + data)))
        with patch.multiple(rom, VENDOR_START=block, VENDOR_SIZE=block,
                            VENDOR_SHA256=sha256(data).hexdigest(),
                            ODM_START=0, ODM_SIZE=block, ODM_SHA256="wrong"), \
                patch.object(rom.shutil, "which", return_value="dump.erofs"), \
                patch.object(rom.subprocess, "run") as dump:
            with self.assertRaisesRegex(ValueError, "odm partition does not match"):
                rom.extract_studio(archive, self.destination)
            dump.assert_not_called()
        self.assertFalse(self.destination.exists())


def sparse(total, *chunks):
    header = pack("<I4H4I", 0xED26FF3A, 1, 0, 28, 12, rom.BLOCK_SIZE, total, len(chunks), 0)
    return header + b"".join(pack("<2H2I", kind, 0, blocks, 12 + len(payload)) + payload
                             for kind, blocks, payload in chunks)


class SparseVendorTests(unittest.TestCase):
    def test_manifest_pins(self):
        manifest = Path(__file__).resolve().parents[1] / "evidence/oppo-live/files.sha256"
        hashes = {Path(name).name: digest for digest, name in
                  (line.split() for line in manifest.read_text().splitlines())}
        self.assertEqual(len(rom.LIBRARY_PINS), 4)
        self.assertNotIn("libdmshal.so", rom.LIBRARY_PINS)
        self.assertEqual(rom.LIBRARY_PINS, {name: hashes[name] for name in rom.LIBRARY_PINS})

    def test_partition_copy_spans_raw_and_fill_across_splits(self):
        block = rom.BLOCK_SIZE
        filled = b"abcd"
        members = {
            0: sparse(4, (rom.FILL, 1, bytes(4)), (rom.RAW, 1, b"A" * block), (rom.SKIP, 2, b"")),
            1: sparse(4, (rom.SKIP, 2, b""), (rom.FILL, 1, filled), (rom.RAW, 1, b"B" * block)),
        }
        expected = b"A" * block + filled * (block // 4) + b"B" * block
        with tempfile.TemporaryDirectory() as temporary, patch.multiple(
                rom, VENDOR_START=block, VENDOR_SIZE=3 * block, VENDOR_SHA256=sha256(expected).hexdigest()):
            image = Path(temporary) / "vendor.img"
            rom.build_vendor({index: len(data) for index, data in members.items()},
                             lambda index: BytesIO(members[index]), image)
            self.assertEqual(image.read_bytes(), expected)

    def test_rejects_an_incorrect_partition_before_using_erofs(self):
        block = rom.BLOCK_SIZE
        member = sparse(1, (rom.RAW, 1, b"A" * block))
        with patch.multiple(rom, VENDOR_START=0, VENDOR_SIZE=block, VENDOR_SHA256="wrong"), \
                patch.object(rom.shutil, "which", return_value="dump.erofs"), \
                patch.object(rom.subprocess, "run") as dump:
            with self.assertRaisesRegex(ValueError, "does not match the pinned HyperOS 3 ROM"):
                rom.libraries_from_parts({0: len(member)}, lambda _: BytesIO(member))
            dump.assert_not_called()


if __name__ == "__main__":
    unittest.main()
