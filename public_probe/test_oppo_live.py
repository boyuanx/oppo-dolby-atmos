"""Replay the physical Oppo's public results independently of the emulator."""
import json
from pathlib import Path
import unittest

from accept import encrypted_playback, FULL_REFERENCE, REFERENCE
from test_mmrs_service import files

ROOT = Path(__file__).resolve().parents[1] / "evidence/oppo-live"


class OppoLive(unittest.TestCase):
    def test_installed_service(self):
        expected = files((ROOT / "files.sha256").read_text())
        self.assertEqual(len(expected), 7)
        self.assertEqual(files((ROOT / "install.log").read_text()), expected)
        before = files((ROOT / "before.log").read_text())
        stock = {k: v for k, v in before.items() if not k.startswith("/")}
        self.assertEqual(len(stock), 99)
        self.assertEqual(set(stock) & set(expected), {"bin/mediaswcodec", "etc/media_codecs.xml"})
        pids = []
        for phase in ("mounted", "live", "refreshed", "final"):
            data = (ROOT / (phase + ".log")).read_text()
            self.assertTrue(data.startswith("Enforcing\n1\nrunning\nrunning\n"))
            self.assertIn("Seccomp:\t2\nSeccomp_filters:\t1", data)
            self.assertIn("u:r:mediaswcodec:s0", data)
            self.assertIn("IComponentStore/software: found", data)
            hashes = files(data)
            self.assertEqual({k: v for k, v in hashes.items() if not k.startswith("/")},
                             {**stock, **expected})
            pid = data.splitlines()[6].split()[1]
            pids.append(pid)
            source = stock if phase == "mounted" else expected
            self.assertEqual(hashes[f"/proc/{pid}/exe"], source["bin/mediaswcodec"])
            if phase in ("live", "refreshed"):
                self.assertIn("platform=35 expanded=36 exact=1", data)
                self.assertIn("expanded=1 registration=0", data)
        self.assertEqual(len(set(pids[:3])), 3)
        self.assertEqual(pids[2], pids[3])

    def test_phone_playback(self):
        for phase in ("immediate", "retry", "short-clear", "short-ck", "full-clear", "full-ck"):
            rows = [json.loads(line) for line in (ROOT / phase / "public.jsonl").read_text().splitlines()]
            self.assertEqual(len({row["run"] for row in rows}), 1)
            start, discovery, direct, aac, joc, end = rows
            self.assertEqual(start["build"], "CPH2841_17.0.1.200(EX01)")
            self.assertEqual(end["aac_control"], "success")
            self.assertEqual(aac["pcm_sha256"], "a5fa49d4fa28f78734798acebdece0332e9c13b2d2cfdc0ac19e10d3cd807354")
            if phase in ("immediate", "retry"):
                self.assertEqual(end["decoder_discovery"], "unavailable")
                continue
            self.assertEqual(discovery["decoder"], "c2.dolby.eac3.decoder.eac3-joc")
            self.assertEqual(joc["actual_name"], discovery["decoder"])
            self.assertEqual(end["dolby_joc"], "success")
            self.assertTrue(joc["output_eos"])
            full = phase.startswith("full")
            self.assertEqual(joc["pcm_sha256"], FULL_REFERENCE if full else REFERENCE)
            self.assertEqual(joc["nominal_minus_output_frames"], 3457)
            if phase.endswith("-ck"):
                self.assertEqual(joc["creation"], "mime")
                self.assertTrue(encrypted_playback(aac, 95))
                self.assertTrue(encrypted_playback(joc, 2361 if full else 100))
            else:
                self.assertEqual(joc["creation"], "name")
                self.assertNotIn("drm_scheme", joc)
