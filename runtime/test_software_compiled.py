"""Check the recorded software-store trials, including rollback and negative controls."""
import json
import re
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
RUN = ROOT / "evidence/software-compiled"


class CompiledStoreEvidence(unittest.TestCase):
    def test_private_playback_and_module_failures(self):
        expected = (ROOT / "evidence/software-store/after.log").read_text().split()[0]
        for suffix, private, missing in [
                ("", "private-check.log", "libbinder.so"),
                ("4", "private4.log", "libjsoncpp.so")]:
            log = (RUN / f"compiled{suffix}.log").read_text()
            self.assertIn("explicit-test count=37 aac=1 joc=1 dolby_status=0 interface=1", log)
            self.assertIn("name-and-mime inventory = platform plus JOC", log)
            self.assertIn("stop=0 frames=2361 bytes=14492156", log)
            self.assertEqual((RUN / f"compiled{suffix}.sha256").read_text().split()[0], expected)
            failure = (RUN / private).read_text()
            self.assertIn("platform count=36 aac=1 joc=0", failure)
            self.assertIn("compiled-factories=37", failure)
            self.assertIn(f'dlopen failed: library "{missing}" not found', failure)
        self.assertEqual((RUN / "imports.log").read_text().count("@LIBBINDER\n"), 38)

    def test_stock_restart_and_rollback(self):
        processes = []
        hashes = []
        for stage in ("prexml", "xmlmounted", "xmlrestart", "xmlrestored",
                      "public-mounted", "public-restored"):
            log = (RUN / (stage + ".log")).read_text()
            views = [line.split()[0] for line in log.splitlines()[:3]]
            self.assertEqual(len(set(views)), 1)
            hashes.append(views[0])
            self.assertIn("running\nEnforcing", log)
            self.assertIn("AAC interface=yes Dolby interface=no", log)
            processes.append({name: pid for pid, name in
                              re.findall(r"^ *(\d+) ([a-z_.]+)$", log, re.M)})
        stock, mounted = hashes[:2]
        self.assertNotEqual(stock, mounted)
        self.assertEqual(hashes, [stock, mounted, mounted, stock, mounted, stock])
        ids = [p.pop("media.swcodec") for p in processes]
        self.assertEqual(ids[0], ids[1])
        self.assertEqual(len(set(ids)), 5)
        self.assertEqual(len(processes[0]), 5)
        self.assertTrue(all(p == processes[0] for p in processes))
        self.assertIn(stock, (RUN / "final-health.log").read_text())

    def test_app_controls(self):
        runs = set()
        hashes = set()
        for stage in ("before", "mounted", "restored"):
            events = [json.loads(line) for line in
                      (RUN / f"public-{stage}.jsonl").read_text().splitlines()]
            self.assertEqual(len({e["run"] for e in events}), 1)
            runs.add(events[-1]["run"])
            self.assertEqual(events[-1]["event"], "completed")
            self.assertEqual(events[-1]["dolby_joc"], "unavailable")
            self.assertEqual(events[-1]["decoder_discovery"], "unavailable")
            aac = next(e for e in events if e.get("sample") == "aac_control")
            self.assertTrue(aac["output_eos"] and aac["nonzero_pcm_bytes"] > 0)
            hashes.add(aac["pcm_sha256"])
        self.assertEqual(len(runs), 3)
        self.assertEqual(len(hashes), 1)
