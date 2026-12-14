"""Host-side decision tests. Synthetic successes are never saved as device output."""
import json
from pathlib import Path
import unittest
from accept import CODEC, REFERENCE, check

LOGS = Path(__file__).resolve().parents[1] / "evidence/integration"


class AcceptanceTests(unittest.TestCase):
    def setUp(self):
        self.rows = [json.loads(line) for line in (LOGS / "public.jsonl").read_text().splitlines()]
        self.remote = (LOGS / "remote.log").read_text()

    def simulate(self):
        self.remote = (self.remote.replace("store=default\n", "store=default9\n")
                       .replace("Dolby interface=no", "Dolby interface=yes")
                       .replace("create=2 owner=-", "create=0 owner=default9")
                       .replace("status=3", "JOC PCM matches short stereo reference\nstatus=0"))
        self.rows[1].update(status="available", decoder=CODEC)
        self.rows[4].update(status="success", decoder=CODEC, pcm_bytes=600572, nonzero_pcm_bytes=431013,
                            pcm_sha256=REFERENCE, input_access_units=100, output_eos=True,
                            output_format=self.rows[3]["output_format"].copy())
        self.rows[5].update(decoder_discovery="available", dolby_joc="success")

    def test_stock(self):
        self.assertEqual(check(self.remote, self.rows, "default9"), {
            "remote_aac": True, "public_aac": True, "remote_dolby": False,
            "public_discovery": False, "public_reference": False})

    def test_simulated_pass_and_owner(self):
        self.simulate()
        self.assertTrue(all(check(self.remote, self.rows, "default9").values()))
        self.assertFalse(check(self.remote, self.rows, "vendor0_software")["remote_dolby"])

    def test_corrupt_or_partial(self):
        self.simulate()
        for field, bad in dict(pcm_sha256="0"*64, output_eos=False, input_access_units=99,
                               pcm_bytes=4, nonzero_pcm_bytes=0, decoder="other").items():
            with self.subTest(field=field):
                rows = list(self.rows)
                rows[4] = {**rows[4], field: bad}
                self.assertFalse(check(self.remote, rows, "default9")["public_reference"])

    def test_mixed_run(self):
        self.simulate()
        self.rows[3]["run"] = "stale"
        with self.assertRaises(ValueError):
            check(self.remote, self.rows, "default9")

    def test_repeated_native(self):
        with self.assertRaises(ValueError):
            check(self.remote * 2, self.rows, "default9")


class GoldfishTests(unittest.TestCase):
    def read_result(self, length, mode):
        path = LOGS.parent / "isolated" / length / mode
        return [(path / "remote.log").read_text(),
                [json.loads(row) for row in (path / "public.jsonl").read_text().splitlines()],
                "default1", (path / "codec.log").read_text(), mode, length == "full"]

    def test_all_public_paths(self):
        for length in ("short", "full"):
            for mode in ("name", "mime"):
                with self.subTest(length=length, mode=mode):
                    args = self.read_result(length, mode)
                    self.assertTrue(all(check(*args).values()))
                    args[-1] = not args[-1]
                    self.assertFalse(check(*args)["public_reference"])

    def test_require_actual_component_and_path(self):
        for index, value in [(3, ""), (4, "name"), (0, "status=1")]:
            args = self.read_result("full", "mime")
            args[index] = value
            self.assertFalse(check(*args)["public_reference"])
        args = self.read_result("short", "mime")
        args[1][0]["sdk"] = 36
        self.assertFalse(check(*args)["public_reference"])
        args = self.read_result("short", "mime")
        args[3] = args[3].replace('"default1"', '"default2"')
        self.assertFalse(check(*args)["public_reference"])
        for field in ("actual_name", "canonical_name", "configured_mime"):
            args = self.read_result("short", "name")
            args[1][4][field] = "unrelated"
            self.assertFalse(check(*args)["public_reference"])
