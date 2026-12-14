"""Replay the AVD test using the installed Oppo software APEX library set."""
import json
from pathlib import Path
import re
import unittest

from accept import check

LAB = Path(__file__).resolve().parents[1] / "evidence/oppo-software-lab"


def hashes(path):
    return {Path(name).name: digest for digest, name in
            (line.split() for line in path.read_text().splitlines())}


class OppoSoftware(unittest.TestCase):
    def test_inputs(self):
        phone = hashes(LAB / "phone.sha256")
        donor = hashes(LAB.parent / "software-dms/quiet.sha256")
        self.assertEqual((len(phone), len(donor)), (97, 5))
        self.assertFalse(phone.keys() & donor.keys())
        self.assertEqual(hashes(LAB / "live.sha256"), {**phone, **donor})
        self.assertIn("platform=35 expanded=36 exact=1", (LAB / "launch.log").read_text())
        self.assertIn("expanded=1 registration=0", (LAB / "launch.log").read_text())

    def test_registry_control(self):
        states = []
        for phase in ("before", "live", "refreshed", "final-live", "restored"):
            log = (LAB / (phase + ".log")).read_text()
            self.assertIn("Enforcing", log)
            self.assertIn("Seccomp_filters:\t1", log)
            states.append({name: pid for pid, name in
                           re.findall(r"^ *(\d+) ([a-z_.]+)$", log, re.M)})
        before, live, refreshed, final, restored = states
        self.assertNotEqual(before["media.swcodec"], live["media.swcodec"])
        self.assertEqual(before["mediaserver"], live["mediaserver"])
        self.assertNotEqual(live["mediaserver"], refreshed["mediaserver"])
        self.assertEqual(live["media.swcodec"], refreshed["media.swcodec"])
        self.assertEqual(refreshed, final)
        self.assertNotEqual(final["media.swcodec"], restored["media.swcodec"])
        for name in ("servicemanager", "vold", "system_server", "audioserver"):
            self.assertEqual(len({p[name] for p in (before, live, refreshed, final, restored)}), 1)
        for phase in ("baseline", "immediate", "retry", "rollback"):
            last = json.loads((LAB / phase / "public.jsonl").read_text().splitlines()[-1])
            self.assertEqual(last["aac_control"], "success")
            self.assertEqual(last["decoder_discovery"], "unavailable")
            self.assertEqual(last["dolby_joc"], "unavailable")

    def test_public_matrix(self):
        seen = set()
        for group in ("short", "full", "ck-short", "ck-full"):
            for mode in ("name", "mime"):
                folder = LAB / group / mode
                rows = [json.loads(s) for s in (folder / "public.jsonl").read_text().splitlines()]
                result = check((LAB / "remote.log").read_text(), rows, "software",
                               (folder / "codec.log").read_text(), mode,
                               group.endswith("full"), group.startswith("ck-"))
                self.assertTrue(all(result.values()), result)
                self.assertEqual(result, json.loads((folder / "check.json").read_text()))
                seen.add(rows[0]["run"])
        self.assertEqual(len(seen), 8)
