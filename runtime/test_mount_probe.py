import copy
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
import zipfile

from mount_probe import CONTENT, MARKER, compare, marker_zip

ROOT = Path(__file__).resolve().parents[1]


class MountProbeTests(unittest.TestCase):
    def setUp(self):
        self.a = json.loads((ROOT / "evidence/default9/oppo.json").read_text())
        self.b = copy.deepcopy(self.a)
        self.b["uptime_s"] += 60

    def test_zip_is_inert_and_reproducible(self):
        with tempfile.TemporaryDirectory() as tmp:
            path, second = Path(tmp) / "probe.zip", Path(tmp) / "second.zip"
            marker_zip(path)
            marker_zip(second)
            self.assertEqual(path.read_bytes(), second.read_bytes())
            built = ROOT / "build/atmos_mmrs_probe.zip"
            if built.exists():
                self.assertEqual(path.read_bytes(), built.read_bytes())
            with zipfile.ZipFile(path) as z:
                self.assertEqual(z.namelist(), ["module.prop", "system" + MARKER])
                self.assertEqual(z.read("system" + MARKER), CONTENT)
                for info in z.infolist():
                    self.assertEqual(info.external_attr >> 16, 0o100644)
            with self.assertRaises(FileExistsError):
                marker_zip(path)

    def test_visible_marker_does_not_imply_registration(self):
        self.b["files"][MARKER] = hashlib.sha256(CONTENT).hexdigest()
        for name in ("system_server", "zygote64", "audioserver"):
            self.b["processes"][name]["start_ticks"] += 100
        delta = compare(self.a, self.b)
        self.assertEqual(delta["marker_in_shell"], ["absent", "visible"])
        self.assertEqual(delta["default9_live_in_shell"], [False, False])
        self.assertEqual(delta["processes"]["servicemanager"], "continuous")
        self.assertEqual(delta["observation"], "framework and audio restarted on same kernel")

    def test_kernel_restart_and_wrong_marker(self):
        self.b["boot_hash"] = "different"
        self.b["files"][MARKER] = "different"
        delta = compare(self.a, self.b)
        self.assertEqual(delta["observation"], "different kernel boot")
        self.assertEqual(delta["marker_in_shell"][-1], "unexpected content")

    def test_real_control(self):
        old = json.loads((ROOT / "evidence/discovery/validated.json").read_text())
        self.assertEqual(compare(old, self.a), json.loads((ROOT / "evidence/default9/continuity.json").read_text()))
        with self.assertRaises(ValueError):
            compare(self.a, old)
