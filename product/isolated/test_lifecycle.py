"""Replay the signed lab APEX experiment. These tests do not contact devices."""
import json
from pathlib import Path
import unittest

from test_playback import check, STORE, V1

BASE = Path(__file__).resolve().parents[2] / "evidence/registration9"
LAB = BASE / "lifecycle"
MOUNT = "335e923efaedfb3069008ca8e59e0dfaa0e8fd12f4ce96ee5b7bafdcbeeaf313"


def state(folder):
    lines = (folder / "state.log").read_text().splitlines()
    return lines, {s.split()[0]: s for s in lines[5:] if len(s.split()) == 3}


class LifecycleTest(unittest.TestCase):
    def test_mount_only(self):
        control = BASE / "reload/refresh"
        a, p = state(control / "mounted")
        b, q = state(control / "late")
        self.assertEqual(a[3], b[3])
        self.assertEqual(p["servicemanager"], q["servicemanager"])
        self.assertGreater(float(b[4].split()[0]) - float(a[4].split()[0]), 150)
        self.assertEqual(json.loads((control / "late/dm.json").read_text())["default9"], 1)
        self.assertIn("store default9 0 0", (control / "late/stores.log").read_text())

    def test_same_manager(self):
        for run in (LAB, LAB / "confirm", LAB / "reverse"):
            with self.subTest(run=run.name):
                positive = run.name != "reverse"
                first, original = state(run / "before")
                self.assertIn("androidboot.vbmeta.digest=" + (run / "identity.log").read_text().splitlines()[1],
                              (LAB / "VerifiedBootParams.textproto").read_text())
                self.assertIn("versionCode:1", (run / "initial-package.log").read_text())
                self.assertIn("versionCode:2", (run / "updated-package.log").read_text())
                self.assertIn("Success", (run / "update.log").read_text())
                pid = original["servicemanager"].split()[1]
                manager = (run / "manager.log").read_text().splitlines()
                self.assertTrue(any(row.split()[2] == pid and "getDeviceHalManifest: Reloading VINTF"
                                    in row for row in manager))
                for phase in (["before", "mounted", "updated", "media", "final"] if positive
                              else ["before", "updated", "mounted", "final"]):
                    folder = run / phase
                    rows, current = state(folder)
                    self.assertEqual(rows[:2], ["1", "Enforcing"])
                    self.assertEqual(rows[3], first[3])
                    for name in ("servicemanager", "vold", "zygote64", "system_server", "audioserver"):
                        self.assertEqual(original[name], current[name])
                    live = positive and phase in ("media", "final")
                    self.assertEqual(original["mediaserver"] != current["mediaserver"], live)
                    mounted = phase != "before" and (positive or phase != "updated")
                    self.assertEqual((folder / "views.log").read_text().count(MOUNT), 3 if mounted else 0)
                    self.assertEqual(json.loads((folder / "dm.json").read_text()).get("default9"),
                                     1 if mounted else None)
                    stores = (folder / "stores.log").read_text().splitlines()
                    declared = positive and phase in ("updated", "media", "final")
                    self.assertIn(f"store default9 {int(declared)} {int(live)}", stores)
                    self.assertEqual("declared default9" in stores, declared)
                    self.assertIn("Service vold: found", rows)
                self.assertIn("RUNNING_UNLOCKED", (run / "health.log").read_text())

    def test_late_playback(self):
        self.assertIn("store default9 1 1", (LAB / "request.log").read_text())
        self.assertIn("audio/eac3-joc decoder=null", (LAB / "request.log").read_text())
        for folder, full in ((LAB / "confirm/ck-short", False), (LAB / "ck-full", True)):
            self.assertIn(STORE + "default9 " + V1, (folder / "version.log").read_text())
            for mode in ("name", "mime"):
                data = folder / mode
                result = check((data / "remote.log").read_text(),
                               [json.loads(line) for line in (data / "public.jsonl").read_text().splitlines()],
                               "default9", (data / "codec.log").read_text(), mode, full, True, True)
                self.assertEqual(result, json.loads((data / "check.json").read_text()))
                self.assertTrue(all(result.values()))
