"""Run Studio's root hooks against a fake phone directory and stub trial scripts."""
import os
from pathlib import Path
import unittest

from module.fake_phone import Phone, lock, wait

HERE = Path(__file__).resolve().parent
ID = "atmos_studio_eq"
FACTS = """
compatible() { [ ! -e /data/incompatible ]; }
payload() { [ ! -e /data/bad-payload ]; }
"""
TRIAL = """
echo "trial $1" >> /data/calls
cat /data/trial
[ ! -e /data/trial-fails ]
"""
# The guard runs until a test writes the exit code it should finish with.
SPATIAL = """
echo "spatial $1" >> /data/calls
case "$1" in
    module-verify) cat /data/overlay; grep -q verified /data/overlay ;;
    module-activate)
        [ -e "${0%/*}/spatial.failed" ] || echo "no latch" >> /data/calls
        cat /data/activation
        grep -q running /data/activation || exit 1
        echo verified > /data/overlay ;;
    module-guard)
        while [ ! -e /data/guard ]; do sleep 1; done
        exit "$(cat /data/guard)" ;;
esac
"""


class Hooks(unittest.TestCase):
    def setUp(self):
        # The route gives its monitor five pauses to start.
        self.phone = Phone(self, pause=0.3)
        self.data = self.phone.root / "data"
        scripts = {name: (HERE / name).read_text() for name in
                   ("action.sh", "boot-completed.sh", "common.sh", "monitor.sh", "route.sh")}
        scripts["common.sh"] += FACTS
        scripts.update({"trial.sh": TRIAL, "spatial.sh": SPATIAL})
        self.module = self.phone.module(ID, scripts)
        (self.module / "spatial").mkdir()
        self.phone.prop("sys.boot_completed", "1")
        self.set(trial="already-active\n", overlay="", activation="checks\nrunning\n")
        self.addCleanup(self.stop_monitor)

    def set(self, **values):
        for name, text in values.items():
            (self.data / name.replace("_", "-")).write_text(text)

    def run_hook(self, name="action.sh"):
        (self.data / "calls").write_text("")
        result = self.phone.run(self.module / name)
        return result.returncode, self.status(), (self.data / "calls").read_text().splitlines()

    def boot(self):
        return self.run_hook("boot-completed.sh")

    def status(self):
        path = self.module / "status"
        return path.read_text().strip() if path.exists() else None

    def latched(self):
        return (self.module / "spatial.failed").exists()

    def monitor_done(self, folder=None):
        try:
            lock((folder or self.module) / ".monitor-lock").close()
        except BlockingIOError:
            return False
        return True

    def stop_monitor(self, code="0", folder=None):
        self.set(guard=code + "\n")
        folder = folder or self.module
        if folder.exists():
            wait(lambda: self.monitor_done(folder))

    def test_boot_activates_and_monitors(self):
        code, status, calls = self.boot()
        self.assertEqual((code, status), (0, "spatial-active"))
        # The latch exists during the attempt and clears once it is verified.
        self.assertEqual(calls[:4], ["spatial module-verify", "trial module-activate",
                                     "spatial module-activate", "spatial module-verify"])
        self.assertFalse(self.latched())
        # A second Action neither restarts anything nor waits on the first one's lock.
        self.assertEqual(self.run_hook(), (0, "spatial-active", ["spatial module-verify"]))
        self.stop_monitor()
        self.assertEqual(self.status(), "spatial-inactive")
        self.assertTrue(self.latched())

    def test_monitor_failure(self):
        self.boot()
        self.stop_monitor("1")
        self.assertEqual(self.status(), "check-recovery")
        self.assertTrue(self.latched())

    def test_old_monitor_leaves_a_replaced_module_alone(self):
        self.boot()
        old = self.module.with_name("old")
        os.rename(self.module, old)
        self.module.mkdir()
        (self.module / "status").write_text("staged\n")
        self.stop_monitor(folder=old)
        self.assertEqual(self.status(), "staged")
        self.assertFalse(self.latched())
        self.assertIn("module-replaced", (old / "monitor.log").read_text())

    def test_refusal_before_mount_is_retried_at_the_next_boot(self):
        for reason in ("audio-busy\n", "source-not-ready\n", "trial-busy\n", ""):
            with self.subTest(reason=reason):
                self.set(activation=reason + "refused-before-mount\n")
                code, status, calls = self.boot()
                self.assertEqual((code, status), (1, "studio-only-retry-required"))
                self.assertIn("spatial module-activate", calls)
                self.assertFalse(self.latched())
        self.set(activation="running\n")
        self.assertEqual(self.boot()[:2], (0, "spatial-active"))

    def test_failure_after_mount_stays_latched(self):
        # audio-busy here is the second idle check, after the tmpfs mount.
        for output in ("audio-busy\nstock-restored\n", "restart-failed\nstock-restored\n", ""):
            with self.subTest(output=output):
                self.set(activation=output)
                self.assertEqual(self.run_hook()[:2], (1, "studio-only-retry-required"))
                self.assertTrue(self.latched())
                code, status, calls = self.boot()
                self.assertEqual((code, status), (1, "studio-only-retry-required"))
                self.assertNotIn("spatial module-activate", calls)
        # A harmless refusal must not forget the earlier failure.
        self.set(activation="audio-busy\nrefused-before-mount\n")
        self.assertEqual(self.run_hook()[0], 1)
        self.assertTrue(self.latched())

    def test_failed_rollback_needs_a_reboot(self):
        self.set(activation="restart-failed\nstock-unverified\nrollback-failed\n")
        self.assertEqual(self.boot()[:2], (1, "reboot-required"))
        self.assertTrue(self.latched())

    def test_studio_failure_is_reported(self):
        self.set(trial_fails="")
        for output, expected in (("checks-passed\nrollback-failed\n", "reboot-required"),
                                 ("audio-busy\n", "audio-busy"), ("module-gate-closed\n", "inactive"),
                                 ("checks-passed\nstock-restored\n", "stock-restored"),
                                 ("", "studio-unavailable")):
            with self.subTest(expected=expected):
                self.set(trial=output)
                code, status, calls = self.boot()
                self.assertEqual((code, status), (1, expected))
                self.assertNotIn("spatial module-activate", calls)
                self.assertFalse(self.latched())

    def test_stale_overlay_is_reported_without_changes(self):
        self.set(overlay="stale-overlay\n")
        for held in (False, True):
            with self.subTest(monitor=held):
                handle = lock(self.module / ".monitor-lock") if held else None
                result = self.phone.run(self.module / "action.sh")
                self.assertEqual((result.returncode, self.status()), (1, "stale-overlay"))
                self.assertIn("spatial.sh rollback", result.stdout)
                self.assertEqual(set((self.data / "calls").read_text().splitlines()), {"spatial module-verify"})
                self.assertFalse(self.latched())
                if handle:
                    handle.close()

    def test_recovery_in_progress(self):
        with lock(self.module / ".monitor-lock"):
            self.assertEqual(self.run_hook(), (1, None, ["spatial module-verify"]))

    def test_older_monitor_outside_the_lock_blocks_activation(self):
        self.phone.stub("pgrep", "exit 0")
        self.assertEqual(self.run_hook(), (1, None, ["spatial module-verify"]))
        self.assertFalse(self.latched())

    def test_refused_before_any_trial(self):
        self.phone.prop("sys.boot_completed", "")
        self.assertEqual(self.boot(), (1, "too-early", []))
        with lock(self.module / ".activation-lock"):
            self.assertEqual(self.boot(), (1, "too-early", []))
        (self.data / "bad-payload").touch()
        self.assertEqual(self.boot(), (1, "check-failed", []))
        (self.module / "disable").touch()
        self.assertEqual(self.boot(), (1, "inactive", []))


class Installer(unittest.TestCase):
    def install(self, fact=None, ksu="true", failing="none"):
        phone = Phone(self)
        module = phone.module(ID, {"common.sh": (HERE / "common.sh").read_text() + FACTS,
                                   "customize.sh": (HERE / "customize.sh").read_text()})
        if fact:
            (phone.root / "data" / fact).touch()
        phone.write(phone.root / "installer", f"""
            MODPATH={module}
            KSU={ksu}
            set_perm() {{ echo "${{1##*/}} $2 $3 $4"; case "$1" in *{failing}) return 1 ;; esac; }}
            abort() {{ echo "abort: $1"; exit 1; }}
            . "$MODPATH/customize.sh"
        """)
        result = phone.run(phone.root / "installer")
        return result.returncode, result.stdout.splitlines(), (module / "status").exists()

    def test_staged(self):
        self.assertEqual(self.install(), (0, ["action.sh 0 0 0755", "boot-completed.sh 0 0 0755",
                                              "trial.sh 0 0 0755", "compat 0 0 0755",
                                              "libatmoseqlab.so 0 0 0444", "staged"], True))

    def test_refusals(self):
        for options, message in (({"fact": "incompatible"}, "Studio requires"), ({"ksu": "false"}, "Studio requires"),
                                 ({"fact": "bad-payload"}, "Studio library digest"),
                                 ({"failing": "trial.sh"}, "Studio hook permissions"),
                                 ({"failing": "compat"}, "Studio hook permissions")):
            with self.subTest(options=options):
                code, output, staged = self.install(**options)
                self.assertEqual((code, staged), (1, False))
                self.assertTrue(output[-1].startswith("abort: " + message), output)


if __name__ == "__main__":
    unittest.main()
