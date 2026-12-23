import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from zipfile import ZipFile

import package


class Packager(unittest.TestCase):
    def test_reproducible_and_no_overwrite(self):
        with tempfile.TemporaryDirectory() as tmp:
            a, b = Path(tmp) / "a.zip", Path(tmp) / "b.zip"
            files = {"module.prop": b"test", "action.sh": b"test"}
            package.archive(files, a)
            package.archive(dict(reversed(list(files.items()))), b)
            self.assertEqual(a.read_bytes(), b.read_bytes())
            with ZipFile(a) as z:
                self.assertEqual(z.namelist(), sorted(files))
            with self.assertRaises(FileExistsError):
                package.archive({}, a)
            self.assertEqual(a.read_bytes(), b.read_bytes())

    def test_wrong_xml(self):
        with self.assertRaises(ValueError):
            package.codec_xml(b"<MediaCodecs/>")

    def test_pins(self):
        root = Path(__file__).resolve().parents[1] / "evidence"
        pins = (package.HERE / "files.sha256").read_bytes().splitlines(True)
        # The service changed. All donor, adapter and XML pins remain identical.
        original = (root / "oppo-live/files.sha256").read_bytes().splitlines(True)
        self.assertEqual(pins[1:], original[1:])
        self.assertIn("TRIAL=" + pins[0][:64].decode(), (package.HERE / "hooks/common.sh").read_text())
        digest = hashlib.sha256(b"".join(sorted(pins))).hexdigest()
        self.assertIn(digest, (package.HERE / "hooks/common.sh").read_text())
        for name, value in package.rom.LIBRARY_PINS.items():
            self.assertIn(f"{value}  lib64/{name}\n".encode(), pins)
        rows = [json.loads(s) for s in (root / "oppo-auto/public.jsonl").read_text().splitlines()]
        self.assertEqual(rows[-1]["aac_control"], "success")
        self.assertEqual(rows[-1]["dolby_joc"], "success")
        self.assertEqual(rows[-2]["encrypted_access_units"], 100)
        self.assertEqual(rows[-2]["pcm_sha256"],
                         "f21ea12631252735125d207010e796d2fd1e5d5e9d3d6619c2b94506b2f11b0c")
        self.assertEqual(rows[-2]["playback"]["final_head_frames"], 150143)
