"""Replay the live device transitions without issuing ADB commands."""
from pathlib import Path
import unittest
from unittest.mock import Mock, patch

from module.fake_phone import Phone, lock
from oppo_refresh import main, CHECK, JOC, decide, parse_snapshot, refresh, restart_script

ROOT = Path(__file__).resolve().parents[1]
LAB = ROOT / "evidence/oppo-live"


def state(phase):
    lines = (LAB / (phase + ".log")).read_text().splitlines()
    return int(lines[6].split()[1]), int(lines[5].split()[1]), "stock" if phase == "mounted" else "module"


def report(snapshot, joc=None):
    return {"stores": {"software": {"declared": True, "live": True}},
            "processes": {"media.swcodec": {"pid": snapshot[0]}, "mediaserver": {"pid": snapshot[1]}},
            "decoders": {"audio/mp4a-latm": "c2.android.aac.decoder", "audio/eac3-joc": joc}}


class RefreshTests(unittest.TestCase):
    def test_model_gate(self):
        for model in ("CPH2841", "PMA110", "PMA1100", "CPH9999", ""):
            with self.subTest(model=model), patch("sys.argv", ["oppo_refresh.py", "phone"]), \
                    patch("oppo_refresh.subprocess.check_output", return_value=model + "\n"), \
                    patch("oppo_refresh.refresh", return_value="ready") as run:
                if model in ("CPH2841", "PMA110"):
                    main()
                    run.assert_called_once()
                else:
                    with self.assertRaisesRegex(SystemExit, "Unexpected device"):
                        main()
                    run.assert_not_called()

    def test_replay(self):
        a, b, c = map(state, ("mounted", "live", "refreshed"))
        restart = Mock()
        result = refresh(Mock(side_effect=[a, b, c]),
                         Mock(side_effect=[report(a), report(b), report(c, JOC)]), restart, True)
        self.assertEqual(result, "ready")
        self.assertEqual([call.args[0] for call in restart.call_args_list], ["media.swcodec", "media"])

    def test_ready_and_dry_run(self):
        restart = Mock()
        for phase, joc, apply, expected in (("final", JOC, True, "ready"),
                                             ("mounted", None, False, "media.swcodec"),
                                             ("live", None, False, "media")):
            a = state(phase)
            self.assertEqual(refresh(lambda: a, lambda: report(a, joc), restart, apply), expected)
        restart.assert_not_called()

    def test_mismatch(self):
        a = state("mounted")
        for bad in ((a[0]+1, *a[1:]), (*a[:2], "unknown")):
            with self.assertRaises(ValueError):
                decide(bad, report(a))
        with self.assertRaises(ValueError):
            decide(a, report(a, JOC))
        with self.assertRaises(ValueError):
            decide(a, report(a, "different decoder"))

    def test_invalid_snapshot(self):
        for value in ("1 2 other", "1 2 stock extra", "0 2 stock", "1 -2 stock", "1 word module"):
            with self.subTest(value=value), self.assertRaises(ValueError):
                parse_snapshot(value)

    def test_unconfirmed_restart_stops(self):
        a = state("live")
        restart = Mock()
        with self.assertRaises(RuntimeError):
            refresh(lambda: a, lambda: report(a), restart, True)
        restart.assert_called_once_with("media", a)


class InstalledHookTests(unittest.TestCase):
    def setUp(self):
        self.phone = Phone(self)
        self.module = self.phone.module("atmos_studio_eq", {
            "module.prop": "id=atmos_studio_eq\nversionCode=123\n",
            "decoder-common.sh": """
TRIAL=any-module-digest
BASE_APEX="/apex/com.android.media.swcodec"
compatible() { [ ! -e /data/incompatible ]; }
mounted_payload() { [ ! -e /data/unmounted ]; }
digest() { /system/bin/cat /data/running-digest; }
""",
            "refresh.sh": (ROOT / "module/hooks/refresh.sh").read_text(),
        })
        (self.module / "skip_mount").touch()
        for name, value in {"sys.boot_completed": "1", "init.svc.media.swcodec": "running",
                            "init.svc.media": "running", "init.svc_debug_pid.media.swcodec": "10",
                            "init.svc_debug_pid.media": "20"}.items():
            self.phone.prop(name, value)
        self.phone.stub("pidof", 'cat "$ROOT/props/init.svc_debug_pid.media.swcodec"')
        self.phone.stub("dumpsys", 'cat "$ROOT/data/audio"')
        self.phone.stub("setprop", 'printf "%s %s\\n" "$1" "$2" >> "$ROOT/data/restarts"')
        self.data = self.phone.root / "data"
        (self.data / "running-digest").write_text("any-module-digest\n")
        (self.data / "audio").write_text("Output thread 1\n  0 Tracks\n")

    def run_script(self, script):
        path = self.phone.root / "host-script.sh"
        self.phone.write(path, self.phone.rewrite(script))
        return self.phone.run(path)

    def test_installed_checks_and_origin(self):
        self.assertEqual(self.run_script(CHECK).stdout, "10 20 module\n")
        (self.data / "running-digest").write_text("some-stock-digest\n")
        self.assertNotEqual(self.run_script(CHECK).returncode, 0)
        stock = self.phone.root / "apex/com.android.media.swcodec/bin/mediaswcodec"
        stock.parent.mkdir(parents=True)
        stock.touch()
        executable = self.phone.root / "proc/10/exe"
        executable.parent.mkdir()
        executable.symlink_to(stock)
        self.assertEqual(self.run_script(CHECK).stdout, "10 20 stock\n")
        for marker in (self.data / "unmounted", self.data / "incompatible", self.module / "disable",
                       self.data / "adb/modules_update/atmos_studio_eq"):
            marker.parent.mkdir(parents=True, exist_ok=True)
            marker.touch()
            self.assertNotEqual(self.run_script(CHECK).returncode, 0)
            marker.unlink()

    def test_legacy_probe_refused(self):
        common = self.module / "decoder-common.sh"
        common.write_text("".join(line for line in common.read_text().splitlines(keepends=True)
                                  if not line.startswith("mounted_payload()")))
        self.assertNotEqual(self.run_script(CHECK).returncode, 0)

    def test_restart_requires_matching_state_idle_and_lock(self):
        calls = self.data / "restarts"
        script = restart_script("media", (10, 20, "module"))
        for state in ((11, 20, "module"), (10, 21, "module"), (10, 20, "stock")):
            self.assertNotEqual(self.run_script(restart_script("media", state)).returncode, 0)
        (self.data / "audio").write_text("Output thread 1\n  0 Tracks\nRecord thread 2\n")
        self.assertNotEqual(self.run_script(script).returncode, 0)
        (self.data / "audio").write_text("Output thread 1\n  0 Tracks\n")
        with lock(self.module / ".activation-lock"):
            self.assertNotEqual(self.run_script(script).returncode, 0)
        self.assertFalse(calls.exists())
        self.assertEqual(self.run_script(script).returncode, 0)
        self.assertEqual(calls.read_text(), "ctl.restart media\n")
