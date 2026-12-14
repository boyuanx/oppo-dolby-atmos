"""Replay the physical Oppo manifest-only trial, including the rollback."""
import json
from pathlib import Path
import unittest

from mount_probe import compare
from vintf9_trial import HASH, NAME


class VintfTrial(unittest.TestCase):
    def test_live_round_trip(self):
        base = Path(__file__).resolve().parents[1] / "evidence/mmrs-vintf9"
        snapshots = []
        for phase in ("before", "mounted", "repeat", "restored"):
            root = base / phase
            mounted = phase in ("mounted", "repeat")
            snap = json.loads((root / "snapshot.json").read_text())
            snapshots.append(snap)
            self.assertEqual((root / "state.log").read_text().splitlines(),
                             ["1", "stopped", "Enforcing", "running"])
            path = "/vendor/etc/vintf/manifest/" + NAME
            self.assertEqual(snap["files"][path], HASH if mounted else "absent")
            pid = snap["processes"]["servicemanager"]["pid"]
            views = (root / "views.log").read_text().splitlines()
            for prefix in ("", f"/proc/{pid}/root", "/proc/1/root"):
                full = prefix + path
                self.assertIn(HASH + "  " + full if mounted else
                              f"sha256sum: {full}: No such file or directory", views)
            merged = json.loads((root / "merged.json").read_text())
            self.assertEqual(merged["device"], {"default": 1, "default9": 1} if mounted else {"default": 1})
            self.assertEqual(merged["framework"], {"software": 2})
            binder = (root / "stores.log").read_text().splitlines()
            self.assertEqual(sorted(row for row in binder if row.startswith("declared ")),
                             ["declared default", "declared software"])
            for line in ("store default 1 1", "store software 1 1", "store default9 0 0"):
                self.assertIn(line, binder)
        for start, end, report in ((0, 1, "change.json"), (2, 3, "recovery.json")):
            delta = compare(snapshots[start], snapshots[end])
            self.assertEqual(delta, json.loads((base / report).read_text()))
            self.assertEqual(delta["observation"], "framework and audio restarted on same kernel")
            self.assertEqual(delta["processes"]["servicemanager"], "continuous")
        self.assertEqual(snapshots[0]["files"], snapshots[-1]["files"])
        self.assertEqual(json.loads((base / "post-check.json").read_text())["changes"], {})
