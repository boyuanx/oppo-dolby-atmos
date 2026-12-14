"""Replay the private Android 17 software-store comparison without device access."""
import json
from pathlib import Path
import unittest

EVIDENCE = Path(__file__).resolve().parents[1] / "evidence"
RUN = EVIDENCE / "software-store"


class SoftwareStoreEvidence(unittest.TestCase):
    def test_same_phone_libraries_and_process(self):
        phone = (RUN / "phone.log").read_text().splitlines()
        manifest = (RUN / "combined.sha256").read_text()
        for line in phone[:2]:
            digest, path = line.split()
            self.assertIn(f"{digest}  combined/{Path(path).name}\n", manifest)
        self.assertEqual(phone[2:], ["31356", "31356"])
        states = [json.loads((EVIDENCE / "mmrs-vintf9" / phase / "snapshot.json").read_text())
                  for phase in ("before", "mounted", "restored")]
        self.assertEqual(len({s["boot_hash"] for s in states}), 1)
        for state in states:
            process = state["processes"]["media.swcodec"]
            self.assertEqual((process["pid"], process["start_ticks"]), (31356, 2051494))

    def test_private_factory_and_system_separation(self):
        expected = "platform count=36 aac=1 joc=0 dolby_status=2 interface=0"
        self.assertIn(expected, (RUN / "baseline.log").read_text())
        for filename in ("full.log", "common.log", "combined.log"):
            log = (RUN / filename).read_text()
            self.assertIn(expected, log)
            self.assertIn("explicit-test count=37 aac=1 joc=1 dolby_status=0 interface=1", log)
            self.assertIn("name-and-mime inventory = platform plus JOC", log)
            self.assertIn(expected.replace("platform ", "platform-again "), log)
            self.assertIn("output_eos=1", log)
            self.assertIn("stop=0 frames=2361 bytes=14492156", log)
        after = (RUN / "after.log").read_text()
        self.assertTrue(after.endswith((RUN / "stock.log").read_text()))
        self.assertIn("AAC interface=yes Dolby interface=no", after)
        reference = next(line.split()[0] for line in (EVIDENCE / "store/results.log")
                         .read_text().splitlines() if line.endswith("  os3-joc.pcm"))
        for filename in ("hashes.log", "common-hashes.log", "after.log"):
            self.assertEqual((RUN / filename).read_text().split()[0], reference)

    def test_load_first_and_repeat(self):
        lines = (RUN / "load-first.log").read_text().splitlines()
        self.assertTrue(lines[1].endswith("/libcodec2_soft_ddpdec.so"))
        self.assertIn("count=36 aac=1 joc=0 dolby_status=2 interface=0", lines[2])
        live = (EVIDENCE / "registration9/oppo-stores/traits.log").read_text().splitlines()
        names = [row.split(" owner=")[0] for row in live if "owner=software" in row]
        self.assertEqual(len(names), 35)
        self.assertCountEqual(lines[3:], names + ["component=c2.android.xheaac.encoder mime=audio/mp4a-latm"])
        self.assertEqual((RUN / "combined.log").read_text(), (RUN / "repeat.log").read_text())
        repeat = (RUN / "repeat-health.log").read_text()
        self.assertTrue(repeat.endswith((RUN / "stock.log").read_text()))
        self.assertEqual(repeat.split()[0], (RUN / "after.log").read_text().split()[0])
