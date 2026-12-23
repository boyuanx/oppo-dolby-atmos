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

    STOCK = (b'<MediaCodecs><!-- audio/ac3 --><Decoders>\n'
             b'<MediaCodec type="audio/mp4a-latm"\n name="c2.android.aac.decoder" />\n'
             b'</Decoders><Encoders/></MediaCodecs>\n')

    def test_codec_updates(self):
        for settings in (b'', b'<Settings><Setting name="future" value="true"/></Settings>'):
            stock = self.STOCK.replace(b'<Decoders>', settings + b'<Decoders>')
            patched = package.codec_xml(stock)
            self.assertEqual(patched.replace(package.decoder_fragment() + b'    ', b''), stock)
            with self.assertRaises(ValueError):
                package.codec_xml(patched)

    def test_wrong_xml(self):
        for stock in (b"<MediaCodecs/>", self.STOCK[:-5],
                      self.STOCK.replace(b'aac.decoder', b'other.decoder'),
                      self.STOCK.replace(b'Encoders', b'Decoders'),
                      self.STOCK.replace(b'</Decoders>', b'<MediaCodec type="audio/eac3"/></Decoders>'),
                      self.STOCK.replace(b'</Decoders>', b'<Alias name="OMX.dolby.ac3.decoder"/></Decoders>')):
            with self.subTest(stock=stock), self.assertRaises(ValueError):
                package.codec_xml(stock)

    def test_pins(self):
        root = Path(__file__).resolve().parents[1] / "evidence"
        pins = (package.HERE / "files.sha256").read_bytes().splitlines(True)
        # The service changed. Only the supplied binaries retain fixed pins.
        original = (root / "oppo-live/files.sha256").read_bytes().splitlines(True)
        self.assertEqual(pins[1:], original[2:])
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
