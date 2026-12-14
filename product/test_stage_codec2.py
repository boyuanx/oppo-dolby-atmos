import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

from check_snapshot import validate_adapter
from stage_codec2 import identify_launcher, DONORS, INVENTORY, blueprint, library_pins, merge_codec_entrypoint, stage_package


class StagingTests(unittest.TestCase):
    def test_on_demand_requires_os3_source(self):
        for version, source in ((3, False), (4, True)):
            with self.assertRaisesRegex(ValueError, "OS3"):
                stage_package(DONORS[version], None, None, None, None, source=source, on_demand=True)

    def test_store_inventory_is_scoped_to_selected_donor(self):
        inventory = INVENTORY.read_text()
        os3 = library_pins(inventory, DONORS[3])
        os4 = library_pins(inventory, DONORS[4])
        self.assertEqual(len(os3), 9)
        self.assertEqual(len(os4), 15)
        self.assertIn("lib64/vendor.dolby.hardware.dms@2.0.so", os3)
        self.assertIn("lib64/libcodec2_soft_mihc_dec.so", os4)
        self.assertNotEqual(os3["lib64/libcodec2_soft_ddpdec.so"], os4["lib64/libcodec2_soft_ddpdec.so"])

    def test_duplicate_and_incomplete_inventory_are_rejected(self):
        entry = f"{'0' * 64}  os4/library.so\n"
        with self.assertRaisesRegex(ValueError, "duplicate OS4 inventory entry"):
            library_pins(entry * 2, DONORS[4])
        with self.assertRaisesRegex(ValueError, "expected 15 pinned OS4 libraries"):
            library_pins(entry, DONORS[4])

    def test_failed_hash_leaves_no_package_or_temporary_stage(self):
        donor = DONORS[4]
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            vendor = root / "vendor"
            service = vendor / donor.service
            service.parent.mkdir(parents=True)
            service.write_bytes(b"invalid donor")
            out = root / "out"
            with self.assertRaisesRegex(ValueError, "SHA-256 mismatch"):
                stage_package(donor, vendor, out, "unused", None)
            self.assertFalse(out.exists())
            self.assertEqual(list(root.iterdir()), [vendor])

    def test_existing_output_is_preserved(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            vendor = root / "vendor"
            vendor.mkdir()
            out = root / "out"
            out.mkdir()
            sentinel = out / "existing.txt"
            sentinel.write_text("keep")
            with self.assertRaisesRegex(ValueError, "output must be a new directory"):
                stage_package(DONORS[4], vendor, out, "unused", None)
            self.assertEqual(sentinel.read_text(), "keep")

    def test_merge_keeps_existing_entries_and_does_not_duplicate_include(self):
        with tempfile.TemporaryDirectory() as directory:
            entrypoint = Path(directory) / "media_codecs.xml"
            source = (b'<?xml version="1.0"?>\r\n<!-- preamble -->\r\n<MediaCodecs>\r\n'
                      b"<!-- keep --><Include href='media_codecs_base.xml'/>\r\n</MediaCodecs>\r\n"
                      b"<!-- trailing </MediaCodecs> marker -->\r\n")
            entrypoint.write_bytes(source)
            codecs = Path(DONORS[3].codecs).name
            merged = merge_codec_entrypoint(entrypoint, codecs)
            self.assertEqual(entrypoint.read_bytes(), source)
            root = ET.fromstring(merged)
            self.assertEqual([item.get("href") for item in root.findall("Include")], ["media_codecs_base.xml", codecs])
            inserted = f'    <Include href="{codecs}" />\r\n'.encode("ascii")
            self.assertEqual(merged.replace(inserted, b"", 1), source)
            entrypoint.write_bytes(merged)
            self.assertEqual(merge_codec_entrypoint(entrypoint, codecs), merged)

    def test_source_launcher_excludes_donor_binary(self):
        libs = {"lib64/libcodec2_store_dolby.so": {"needed": ["libc.so"]}}
        bp = blueprint(DONORS[3], libs, source=True)
        self.assertIn('defaults: ["libcodec2-aidl-defaults"]', bp)
        self.assertIn('srcs: ["aidl_service.cpp"]', bp)
        self.assertIn("android.hardware.media.c2-default-seccomp_policy", bp)
        self.assertNotIn("cc_prebuilt_binary", bp)
        self.assertNotIn("libcodec2_hidl", bp)
        with self.assertRaises(ValueError):
            blueprint(DONORS[4], libs, source=True)
        with self.assertRaises(ValueError):
            blueprint(DONORS[3], {**libs, DONORS[3].service: {}}, source=True)

    def test_adapter_must_use_v1(self):
        v1 = "android.hardware.media.c2-V1-ndk.so"
        v2 = "android.hardware.media.c2-V2-ndk.so"
        validate_adapter({v1, "libbase.so"})
        for deps in ({v2}, {v1, v2}, set()):
            with self.assertRaises(ValueError):
                validate_adapter(deps)

    def test_unknown_launcher_rejected(self):
        with self.assertRaises(ValueError):
            identify_launcher(Path(__file__))

    def test_cross_launcher_policy_and_dependencies(self):
        donor = DONORS[3]
        elf = {donor.service: {"needed": ["libcodec2_aidl_noisurface.so"]}}
        bp = blueprint(donor, elf, cross=True)
        self.assertIn('shared_libs: ["libcodec2_aidl_noisurface"]', bp)
        self.assertIn("android.hardware.media.c2-default-seccomp_policy",bp)
        self.assertNotIn("libbinder_rpc_unstable",bp)

    def test_blueprint_preserves_stems_and_routes_shared_dependencies(self):
        donor = DONORS[3]
        store = "libcodec2_store_dolby.so"
        elf = {
            donor.service: {"needed": [store, "android.hardware.media.c2@1.2.so", "libc.so"]},
            f"lib64/{store}": {"needed": ["libc.so"]},
        }
        generated = blueprint(donor, elf)
        self.assertIn('stem: "vendor.dolby.media.c2-default-service-dax"', generated)
        self.assertIn('shared_libs: ["atmos_os3_libcodec2_store_dolby", "android.hardware.media.c2@1.2"]', generated)
        self.assertIn('"atmos_os3_media_codecs"', generated)
        self.assertIn('init_rc: ["proprietary/' + donor.init + '"]', generated)
        self.assertIn('vintf_fragments: ["proprietary/' + donor.vintf + '"]', generated)
        self.assertEqual(generated.count("check_elf_files: true"), 2)


if __name__ == "__main__":
    unittest.main()
