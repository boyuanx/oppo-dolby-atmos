"""Synthetic tuning trees only. No firmware files required."""
import tempfile
import unittest
from pathlib import Path

from stage import tuning


class TuningTests(unittest.TestCase):
    def test_prefers_matching_odm_tuning(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            vendor = root / "vendor"
            odm = root / "odm"
            name = "dax-default-spatializer.xml"
            vendor_file = vendor / "etc/dolby" / name
            odm_file = odm / "etc/dolby" / name
            vendor_file.parent.mkdir(parents=True)
            odm_file.parent.mkdir(parents=True)
            vendor_file.write_text("vendor fallback")
            odm_file.write_text("ODM tuning")
            self.assertEqual(tuning(vendor, name), odm_file)
            self.assertEqual(tuning(vendor, name).read_text(), "ODM tuning")

    def test_falls_back_to_vendor_tuning(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            vendor = root / "vendor"
            name = "dax-default-spatializer.xml"
            vendor_file = vendor / "etc/dolby" / name
            vendor_file.parent.mkdir(parents=True)
            vendor_file.write_text("vendor fallback")
            self.assertFalse((root / "odm").exists())
            self.assertEqual(tuning(vendor, name), vendor_file)


if __name__ == "__main__":
    unittest.main()
